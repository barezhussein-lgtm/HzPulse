package com.example.model

import androidx.compose.runtime.Immutable

@Immutable
enum class AutomationRuleSource(val label: String, val badge: String) {
    GLOBAL("Global Profile", "MANUAL"),
    PER_APP("Per-App Rule", "PER-APP"),
    NIGHT_SCHEDULE("Night Schedule", "NIGHT"),
    CHARGING_BOOST("Charging Boost", "CHARGING"),
    LOW_BATTERY("Low Battery Saver", "LOW BATT"),
    THERMAL_GUARD("Thermal Guard", "THERMAL")
}

@Immutable
data class PerAppRefreshRule(
    val packageName: String,
    val appLabel: String,
    val target: RefreshTarget
)

@Immutable
data class InstalledAppOption(
    val packageName: String,
    val appLabel: String
)

@Immutable
data class DevicePowerContext(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val temperatureC: Float = 0f,
    val hasValidReading: Boolean = false,
    val sensorTemperatureC: Float? = null,
    val temperatureSource: String = "Battery Thermistor",
    val thermalStatusLabel: String = "Nominal",
    val isThermalStatusSevere: Boolean = false
)

@Immutable
data class AutomationPreferences(
    val perAppRulesEnabled: Boolean = true,
    val perAppRules: List<PerAppRefreshRule> = emptyList(),
    val lowBatteryRuleEnabled: Boolean = false,
    val lowBatteryThresholdPct: Int = 20,
    val lowBatteryTarget: RefreshTarget = RefreshTarget.HZ_60,
    val chargingBoostEnabled: Boolean = false,
    val chargingBoostTarget: RefreshTarget = RefreshTarget.VRR_SUPPORTED,
    val thermalGuardEnabled: Boolean = false,
    val thermalThresholdC: Float = 40f,
    val thermalTarget: RefreshTarget = RefreshTarget.HZ_60,
    val nightScheduleEnabled: Boolean = false,
    val nightStartHour: Int = 22,
    val nightEndHour: Int = 7,
    val nightTarget: RefreshTarget = RefreshTarget.HZ_60,
    val quickTileTargets: List<RefreshTarget> = DEFAULT_QUICK_TILE_TARGETS
) {
    val activeRuleFeatureCount: Int
        get() {
            var count = 0
            if (thermalGuardEnabled) count++
            if (lowBatteryRuleEnabled) count++
            if (chargingBoostEnabled) count++
            if (nightScheduleEnabled) count++
            if (perAppRulesEnabled && perAppRules.isNotEmpty()) count += perAppRules.size
            return count
        }

    companion object {
        val DEFAULT_QUICK_TILE_TARGETS: List<RefreshTarget> = listOf(
            RefreshTarget.VRR_SUPPORTED,
            RefreshTarget.EXPERIMENTAL_VRR,
            RefreshTarget.ARR,
            RefreshTarget.HZ_120,
            RefreshTarget.HZ_60
        )
    }
}

@Immutable
data class AutomationDecision(
    val effectiveTarget: RefreshTarget = RefreshTarget.ARR,
    val source: AutomationRuleSource = AutomationRuleSource.GLOBAL,
    val reasonLabel: String = "Global profile active",
    val activePackageName: String? = null,
    val activeAppLabel: String? = null,
    val thermalLatched: Boolean = false,
    val lowBatteryLatched: Boolean = false
) {
    val isOverrideActive: Boolean
        get() = source != AutomationRuleSource.GLOBAL
}
