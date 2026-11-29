package com.example.display

import com.example.model.AutomationDecision
import com.example.model.AutomationPreferences
import com.example.model.AutomationRuleSource
import com.example.model.DevicePowerContext
import com.example.model.PerAppRefreshRule
import com.example.model.RefreshTarget
import com.example.model.TargetAvailability
import java.util.Calendar
import java.util.Locale

/**
 * Pure, stateless automation precedence resolver with built-in thermal & battery hysteresis.
 *
 * Priority ladder (highest to lowest):
 * 1. Thermal Guard (safety ceiling with 2.0 °C cooldown hysteresis)
 * 2. Low Battery Saver (unplugged threshold with +3% recovery hysteresis)
 * 3. Charging Boost (when plugged in and below thermal threshold)
 * 4. Night Schedule (quiet-hours power-saving profile)
 * 5. Per-App Refresh Rate Rule (when foreground app matches a configured package)
 * 6. Global Baseline Profile (user's selected default)
 */
object AutomationPolicyEngine {

    const val THERMAL_HYSTERESIS_C = 2.0f
    const val LOW_BATTERY_HYSTERESIS_PCT = 3

    private val TRANSIENT_PACKAGES = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.honeyboard",
        "com.touchtype.swiftkey",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.google.android.gms"
    )

    fun isTransientOverlayPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        val lower = packageName.lowercase(Locale.US)
        if (lower in TRANSIENT_PACKAGES) return true
        return lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("systemui")
    }

    fun isWithinNightSchedule(
        currentHour: Int,
        startHour: Int,
        endHour: Int
    ): Boolean {
        val h = currentHour.coerceIn(0, 23)
        val start = startHour.coerceIn(0, 23)
        val end = endHour.coerceIn(0, 23)
        if (start == end) return false
        return if (start < end) {
            h in start until end
        } else {
            // Overnight wrap (e.g., 22:00 -> 07:00)
            h >= start || h < end
        }
    }

    fun formatHour24(hour: Int): String = String.format(Locale.US, "%02d:00", hour.coerceIn(0, 23))

    fun resolve(
        globalTarget: RefreshTarget,
        automation: AutomationPreferences,
        powerContext: DevicePowerContext,
        foregroundPackage: String?,
        prevThermalLatched: Boolean = false,
        prevLowBatteryLatched: Boolean = false,
        hardwareAvailability: Map<RefreshTarget, TargetAvailability> = emptyMap(),
        currentHour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): AutomationDecision {
        val tempC = powerContext.temperatureC
        val hasTemp = powerContext.hasValidReading && tempC > 0f
        val severeOsThermal = powerContext.isThermalStatusSevere
        val thermalLatched = if (!automation.thermalGuardEnabled || (!hasTemp && !severeOsThermal)) {
            false
        } else if (severeOsThermal) {
            true
        } else if (prevThermalLatched) {
            tempC > (automation.thermalThresholdC - THERMAL_HYSTERESIS_C)
        } else {
            tempC >= automation.thermalThresholdC
        }

        val hasBattery = powerContext.hasValidReading && powerContext.batteryPercent in 0..100
        val lowBatteryLatched = if (!automation.lowBatteryRuleEnabled || !hasBattery || powerContext.isCharging) {
            false
        } else if (prevLowBatteryLatched) {
            powerContext.batteryPercent < (automation.lowBatteryThresholdPct + LOW_BATTERY_HYSTERESIS_PCT)
        } else {
            powerContext.batteryPercent <= automation.lowBatteryThresholdPct
        }

        // 1. Thermal Guard (highest priority)
        if (thermalLatched) {
            val safeTarget = coerceSupportedTarget(automation.thermalTarget, hardwareAvailability)
            val reasonDetail = if (severeOsThermal && (!hasTemp || tempC < automation.thermalThresholdC)) {
                "Thermal Guard (OS ${powerContext.thermalStatusLabel}) → ${safeTarget.shortLabel}"
            } else {
                val tempStr = String.format(Locale.US, "%.1f", tempC)
                "Thermal Guard ($tempStr °C ≥ ${automation.thermalThresholdC.toInt()} °C) → ${safeTarget.shortLabel}"
            }
            return AutomationDecision(
                effectiveTarget = safeTarget,
                source = AutomationRuleSource.THERMAL_GUARD,
                reasonLabel = reasonDetail,
                activePackageName = foregroundPackage,
                thermalLatched = true,
                lowBatteryLatched = lowBatteryLatched
            )
        }

        // 2. Low Battery Saver
        if (lowBatteryLatched) {
            val safeTarget = coerceSupportedTarget(automation.lowBatteryTarget, hardwareAvailability)
            return AutomationDecision(
                effectiveTarget = safeTarget,
                source = AutomationRuleSource.LOW_BATTERY,
                reasonLabel = "Low Battery (${powerContext.batteryPercent}% ≤ ${automation.lowBatteryThresholdPct}%) → ${safeTarget.shortLabel}",
                activePackageName = foregroundPackage,
                thermalLatched = false,
                lowBatteryLatched = true
            )
        }

        // 3. Charging Boost
        if (automation.chargingBoostEnabled && powerContext.hasValidReading && powerContext.isCharging) {
            val safeTarget = coerceSupportedTarget(automation.chargingBoostTarget, hardwareAvailability)
            return AutomationDecision(
                effectiveTarget = safeTarget,
                source = AutomationRuleSource.CHARGING_BOOST,
                reasonLabel = "Charging Boost (${powerContext.batteryPercent}%) → ${safeTarget.shortLabel}",
                activePackageName = foregroundPackage,
                thermalLatched = false,
                lowBatteryLatched = false
            )
        }

        // 4. Night Schedule (quiet-hours step-down)
        if (automation.nightScheduleEnabled &&
            isWithinNightSchedule(currentHour, automation.nightStartHour, automation.nightEndHour)
        ) {
            val safeTarget = coerceSupportedTarget(automation.nightTarget, hardwareAvailability)
            val windowLabel = "${formatHour24(automation.nightStartHour)}–${formatHour24(automation.nightEndHour)}"
            return AutomationDecision(
                effectiveTarget = safeTarget,
                source = AutomationRuleSource.NIGHT_SCHEDULE,
                reasonLabel = "Night Schedule ($windowLabel) → ${safeTarget.shortLabel}",
                activePackageName = foregroundPackage,
                thermalLatched = false,
                lowBatteryLatched = false
            )
        }

        // 5. Per-App Rule
        if (automation.perAppRulesEnabled && !foregroundPackage.isNullOrBlank()) {
            val matchedRule = automation.perAppRules.firstOrNull {
                it.packageName.equals(foregroundPackage, ignoreCase = true)
            }
            if (matchedRule != null) {
                val safeTarget = coerceSupportedTarget(matchedRule.target, hardwareAvailability)
                val appName = matchedRule.appLabel.ifBlank { matchedRule.packageName }
                return AutomationDecision(
                    effectiveTarget = safeTarget,
                    source = AutomationRuleSource.PER_APP,
                    reasonLabel = "$appName → ${safeTarget.shortLabel}",
                    activePackageName = matchedRule.packageName,
                    activeAppLabel = appName,
                    thermalLatched = false,
                    lowBatteryLatched = false
                )
            }
        }

        // 5. Global Baseline
        val safeGlobal = coerceSupportedTarget(globalTarget, hardwareAvailability)
        return AutomationDecision(
            effectiveTarget = safeGlobal,
            source = AutomationRuleSource.GLOBAL,
            reasonLabel = "Global profile (${safeGlobal.label})",
            activePackageName = foregroundPackage,
            thermalLatched = false,
            lowBatteryLatched = false
        )
    }

    /**
     * Resolves the next hardware-supported profile when tapping the Quick Settings Tile.
     */
    fun resolveNextQuickTileTarget(
        currentTarget: RefreshTarget,
        configuredTargets: List<RefreshTarget>,
        hardwareAvailability: Map<RefreshTarget, TargetAvailability>
    ): RefreshTarget {
        val supported = configuredTargets
            .distinct()
            .filter { target -> isTargetAllowedByHardware(target, hardwareAvailability) }

        val effectiveCycle = if (supported.size >= 2) {
            supported
        } else {
            AutomationPreferences.DEFAULT_QUICK_TILE_TARGETS
                .filter { isTargetAllowedByHardware(it, hardwareAvailability) }
                .ifEmpty {
                    listOf(DisplayModeResolver.resolveFallbackSupportedTarget(hardwareAvailability))
                }
        }

        val currentIdx = effectiveCycle.indexOf(currentTarget)
        return if (currentIdx < 0) {
            effectiveCycle.first()
        } else {
            effectiveCycle[(currentIdx + 1) % effectiveCycle.size]
        }
    }

    private fun isTargetAllowedByHardware(
        target: RefreshTarget,
        availability: Map<RefreshTarget, TargetAvailability>
    ): Boolean {
        if (availability.isEmpty()) return true
        val entry = availability[target] ?: return !target.requiresHardwareSupportToEnable
        return if (target.requiresHardwareSupportToEnable) entry.isHardwareSupported else true
    }

    fun coerceSupportedTarget(
        target: RefreshTarget,
        availability: Map<RefreshTarget, TargetAvailability>
    ): RefreshTarget {
        if (isTargetAllowedByHardware(target, availability)) return target
        if (target == RefreshTarget.VRR_SUPPORTED && isTargetAllowedByHardware(RefreshTarget.ARR, availability)) {
            return RefreshTarget.ARR
        }
        return DisplayModeResolver.resolveFallbackSupportedTarget(availability)
    }

    fun serializePerAppRules(rules: List<PerAppRefreshRule>): String {
        return rules
            .distinctBy { it.packageName.lowercase(Locale.US) }
            .sortedBy { it.appLabel.lowercase(Locale.US) }
            .joinToString("\n") { rule ->
                val cleanPkg = rule.packageName.trim().replace("|", "").replace("\n", "")
                val cleanLabel = rule.appLabel.trim().replace("|", " ").replace("\n", " ")
                "$cleanPkg|$cleanLabel|${rule.target.id}"
            }
    }

    fun deserializePerAppRules(raw: String?): List<PerAppRefreshRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size < 3) return@mapNotNull null
                val pkg = parts[0].trim()
                if (pkg.isEmpty()) return@mapNotNull null
                val label = parts[1].trim().ifEmpty { pkg }
                val target = RefreshTarget.fromId(parts[2].trim())
                PerAppRefreshRule(packageName = pkg, appLabel = label, target = target)
            }
            .distinctBy { it.packageName.lowercase(Locale.US) }
            .toList()
    }

    fun serializeQuickTileTargets(targets: List<RefreshTarget>): String {
        val sanitized = targets.distinct()
        val effective = if (sanitized.size >= 2) sanitized else AutomationPreferences.DEFAULT_QUICK_TILE_TARGETS
        return effective.joinToString(",") { it.id }
    }

    fun deserializeQuickTileTargets(raw: String?): List<RefreshTarget> {
        if (raw.isNullOrBlank()) return AutomationPreferences.DEFAULT_QUICK_TILE_TARGETS
        val parsed = raw.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { id -> RefreshTarget.entries.firstOrNull { it.id == id } }
            .distinct()
        return if (parsed.size >= 2) parsed else AutomationPreferences.DEFAULT_QUICK_TILE_TARGETS
    }
}
