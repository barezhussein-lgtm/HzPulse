package com.example.data

import com.example.display.AutomationPolicyEngine
import com.example.model.AppPreferences
import com.example.model.AutomationPreferences
import com.example.model.ExperimentalVrrSlideSpeed
import com.example.model.MotionAdaptiveUiState
import com.example.model.RefreshTarget
import com.example.model.ThemePreference
import java.util.Locale

/**
 * Pure-Kotlin JSON backup & restore codec for [AppPreferences].
 * Works identically on Android runtime and plain JVM unit tests without external dependencies.
 */
object PreferencesBackupCodec {

    private const val SCHEMA_VERSION = 2

    fun encode(prefs: AppPreferences): String {
        val entries = linkedMapOf<String, String>(
            "schemaVersion" to SCHEMA_VERSION.toString(),
            "target" to quote(prefs.target.id),
            "motionAdaptiveEnabled" to prefs.motionAdaptiveEnabled.toString(),
            "motionIdleTimeoutMs" to prefs.motionIdleTimeoutMs.toString(),
            "expVrrMinHzOverride" to formatFloat(prefs.expVrrMinHzOverride),
            "expVrrMaxHzOverride" to formatFloat(prefs.expVrrMaxHzOverride),
            "expVrrSlideStepMs" to prefs.expVrrSlideStepMs.toString(),
            "vrrMinHzOverride" to formatFloat(prefs.vrrMinHzOverride),
            "vrrMaxHzOverride" to formatFloat(prefs.vrrMaxHzOverride),
            "vrrTouchBoostEnabled" to prefs.vrrTouchBoostEnabled.toString(),
            "vrrPowerBalanced" to prefs.vrrPowerBalanced.toString(),
            "serviceEnabled" to prefs.serviceEnabled.toString(),
            "restoreOnBoot" to prefs.restoreOnBoot.toString(),
            "reapplyOnDisplayChange" to prefs.reapplyOnDisplayChange.toString(),
            "reapplyOnPowerSaveChange" to prefs.reapplyOnPowerSaveChange.toString(),
            "preserveNativeResolution" to prefs.preserveNativeResolution.toString(),
            "liveHzNotificationIcon" to prefs.liveHzNotificationIcon.toString(),
            "hapticFeedbackEnabled" to prefs.hapticFeedbackEnabled.toString(),
            "themePreference" to quote(prefs.themePreference.id),
            "useDynamicColor" to prefs.useDynamicColor.toString(),
            "frameTimingEnabled" to prefs.frameTimingEnabled.toString(),
            "perAppRulesEnabled" to prefs.automation.perAppRulesEnabled.toString(),
            "perAppRules" to quote(AutomationPolicyEngine.serializePerAppRules(prefs.automation.perAppRules)),
            "lowBatteryRuleEnabled" to prefs.automation.lowBatteryRuleEnabled.toString(),
            "lowBatteryThresholdPct" to prefs.automation.lowBatteryThresholdPct.toString(),
            "lowBatteryTarget" to quote(prefs.automation.lowBatteryTarget.id),
            "chargingBoostEnabled" to prefs.automation.chargingBoostEnabled.toString(),
            "chargingBoostTarget" to quote(prefs.automation.chargingBoostTarget.id),
            "thermalGuardEnabled" to prefs.automation.thermalGuardEnabled.toString(),
            "thermalThresholdC" to formatFloat(prefs.automation.thermalThresholdC),
            "thermalTarget" to quote(prefs.automation.thermalTarget.id),
            "nightScheduleEnabled" to prefs.automation.nightScheduleEnabled.toString(),
            "nightStartHour" to prefs.automation.nightStartHour.toString(),
            "nightEndHour" to prefs.automation.nightEndHour.toString(),
            "nightTarget" to quote(prefs.automation.nightTarget.id),
            "quickTileTargets" to quote(AutomationPolicyEngine.serializeQuickTileTargets(prefs.automation.quickTileTargets))
        )
        return buildString {
            appendLine("{")
            val list = entries.entries.toList()
            list.forEachIndexed { idx, (k, v) ->
                val comma = if (idx < list.lastIndex) "," else ""
                appendLine("  ${quote(k)}: $v$comma")
            }
            append("}")
        }
    }

    fun decode(json: String): Result<AppPreferences> = runCatching {
        val trimmed = json.trim()
        require(trimmed.startsWith("{") && trimmed.endsWith("}")) {
            "Invalid backup file: expected a JSON object"
        }
        val map = parseFlatJsonObject(trimmed)
        require(map.containsKey("target") || map.containsKey("schemaVersion")) {
            "Unrecognized HzPulse backup format"
        }

        val defaults = AppPreferences()
        val autoDefaults = defaults.automation

        val target = map["target"]?.let { RefreshTarget.fromId(it) } ?: defaults.target
        val motionAdaptive = map["motionAdaptiveEnabled"]?.toBooleanStrictOrNull() ?: target.isMotionDriven
        val idleTimeout = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
            map["motionIdleTimeoutMs"]?.toLongOrNull() ?: defaults.motionIdleTimeoutMs
        )

        AppPreferences(
            target = target,
            motionAdaptiveEnabled = motionAdaptive,
            motionIdleTimeoutMs = idleTimeout,
            expVrrMinHzOverride = (map["expVrrMinHzOverride"]?.toFloatOrNull() ?: defaults.expVrrMinHzOverride).coerceAtLeast(0f),
            expVrrMaxHzOverride = (map["expVrrMaxHzOverride"]?.toFloatOrNull() ?: defaults.expVrrMaxHzOverride).coerceAtLeast(0f),
            expVrrSlideStepMs = ExperimentalVrrSlideSpeed.normalizeStepMs(
                map["expVrrSlideStepMs"]?.toLongOrNull() ?: defaults.expVrrSlideStepMs
            ),
            vrrMinHzOverride = (map["vrrMinHzOverride"]?.toFloatOrNull() ?: defaults.vrrMinHzOverride).coerceAtLeast(0f),
            vrrMaxHzOverride = (map["vrrMaxHzOverride"]?.toFloatOrNull() ?: defaults.vrrMaxHzOverride).coerceAtLeast(0f),
            vrrTouchBoostEnabled = map["vrrTouchBoostEnabled"]?.toBooleanStrictOrNull() ?: defaults.vrrTouchBoostEnabled,
            vrrPowerBalanced = map["vrrPowerBalanced"]?.toBooleanStrictOrNull() ?: defaults.vrrPowerBalanced,
            serviceEnabled = map["serviceEnabled"]?.toBooleanStrictOrNull() ?: defaults.serviceEnabled,
            restoreOnBoot = map["restoreOnBoot"]?.toBooleanStrictOrNull() ?: defaults.restoreOnBoot,
            reapplyOnDisplayChange = map["reapplyOnDisplayChange"]?.toBooleanStrictOrNull() ?: defaults.reapplyOnDisplayChange,
            reapplyOnPowerSaveChange = map["reapplyOnPowerSaveChange"]?.toBooleanStrictOrNull() ?: defaults.reapplyOnPowerSaveChange,
            preserveNativeResolution = map["preserveNativeResolution"]?.toBooleanStrictOrNull() ?: defaults.preserveNativeResolution,
            liveHzNotificationIcon = map["liveHzNotificationIcon"]?.toBooleanStrictOrNull() ?: defaults.liveHzNotificationIcon,
            hapticFeedbackEnabled = map["hapticFeedbackEnabled"]?.toBooleanStrictOrNull() ?: defaults.hapticFeedbackEnabled,
            themePreference = ThemePreference.fromId(map["themePreference"]),
            useDynamicColor = map["useDynamicColor"]?.toBooleanStrictOrNull() ?: defaults.useDynamicColor,
            frameTimingEnabled = map["frameTimingEnabled"]?.toBooleanStrictOrNull() ?: defaults.frameTimingEnabled,
            automation = AutomationPreferences(
                perAppRulesEnabled = map["perAppRulesEnabled"]?.toBooleanStrictOrNull() ?: autoDefaults.perAppRulesEnabled,
                perAppRules = AutomationPolicyEngine.deserializePerAppRules(map["perAppRules"]),
                lowBatteryRuleEnabled = map["lowBatteryRuleEnabled"]?.toBooleanStrictOrNull() ?: autoDefaults.lowBatteryRuleEnabled,
                lowBatteryThresholdPct = (map["lowBatteryThresholdPct"]?.toIntOrNull() ?: autoDefaults.lowBatteryThresholdPct).coerceIn(5, 50),
                lowBatteryTarget = map["lowBatteryTarget"]?.let { RefreshTarget.fromId(it) } ?: autoDefaults.lowBatteryTarget,
                chargingBoostEnabled = map["chargingBoostEnabled"]?.toBooleanStrictOrNull() ?: autoDefaults.chargingBoostEnabled,
                chargingBoostTarget = map["chargingBoostTarget"]?.let { RefreshTarget.fromId(it) } ?: autoDefaults.chargingBoostTarget,
                thermalGuardEnabled = map["thermalGuardEnabled"]?.toBooleanStrictOrNull() ?: autoDefaults.thermalGuardEnabled,
                thermalThresholdC = (map["thermalThresholdC"]?.toFloatOrNull() ?: autoDefaults.thermalThresholdC).coerceIn(35f, 50f),
                thermalTarget = map["thermalTarget"]?.let { RefreshTarget.fromId(it) } ?: autoDefaults.thermalTarget,
                nightScheduleEnabled = map["nightScheduleEnabled"]?.toBooleanStrictOrNull() ?: autoDefaults.nightScheduleEnabled,
                nightStartHour = (map["nightStartHour"]?.toIntOrNull() ?: autoDefaults.nightStartHour).coerceIn(0, 23),
                nightEndHour = (map["nightEndHour"]?.toIntOrNull() ?: autoDefaults.nightEndHour).coerceIn(0, 23),
                nightTarget = map["nightTarget"]?.let { RefreshTarget.fromId(it) } ?: autoDefaults.nightTarget,
                quickTileTargets = AutomationPolicyEngine.deserializeQuickTileTargets(map["quickTileTargets"])
            )
        )
    }

    private fun formatFloat(v: Float): String = String.format(Locale.US, "%.2f", v)

    private fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun parseFlatJsonObject(src: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var i = 1
        val len = src.length - 1

        fun skipWs() {
            while (i < len && src[i].isWhitespace()) i++
        }

        fun readJsonString(): String {
            require(i < len && src[i] == '"') { "Expected opening quote at $i" }
            i++
            val sb = StringBuilder()
            while (i < len) {
                val c = src[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < len) {
                    when (val esc = src[i++]) {
                        '\\' -> sb.append('\\')
                        '"' -> sb.append('"')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            error("Unterminated JSON string")
        }

        while (i < len) {
            skipWs()
            if (i >= len || src[i] == '}') break
            if (src[i] == ',') {
                i++
                continue
            }
            val key = readJsonString()
            skipWs()
            require(i < len && src[i] == ':') { "Expected ':' after key '$key'" }
            i++
            skipWs()
            val value = if (i < len && src[i] == '"') {
                readJsonString()
            } else {
                val start = i
                while (i < len && src[i] != ',' && src[i] != '}' && !src[i].isWhitespace()) i++
                src.substring(start, i)
            }
            result[key] = value
        }
        return result
    }
}
