package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.display.AutomationPolicyEngine
import com.example.model.AppPreferences
import com.example.model.AutomationPreferences
import com.example.model.ExperimentalVrrSlideSpeed
import com.example.model.ExperimentalVrrUiState
import com.example.model.MotionAdaptiveUiState
import com.example.model.PerAppRefreshRule
import com.example.model.RefreshTarget
import com.example.model.ThemePreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

private val Context.hzPulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "hzpulse_prefs")

class PreferencesRepository(context: Context) {

    private val appContext: Context = context.applicationContext
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isHydrated: Boolean = false

    private object Keys {
        val TARGET_MODE = stringPreferencesKey("target_mode")
        val MOTION_ADAPTIVE_ENABLED = booleanPreferencesKey("motion_adaptive_enabled")
        val MOTION_IDLE_TIMEOUT_MS = longPreferencesKey("motion_idle_timeout_ms")
        val EXP_VRR_MIN_HZ_OVERRIDE = floatPreferencesKey("exp_vrr_min_hz_override")
        val EXP_VRR_MAX_HZ_OVERRIDE = floatPreferencesKey("exp_vrr_max_hz_override")
        val EXP_VRR_SLIDE_STEP_MS = longPreferencesKey("exp_vrr_slide_step_ms")
        val VRR_MIN_HZ_OVERRIDE = floatPreferencesKey("vrr_min_hz_override")
        val VRR_MAX_HZ_OVERRIDE = floatPreferencesKey("vrr_max_hz_override")
        val VRR_TOUCH_BOOST_ENABLED = booleanPreferencesKey("vrr_touch_boost_enabled")
        val VRR_POWER_BALANCED = booleanPreferencesKey("vrr_power_balanced")
        val SERVICE_ENABLED = booleanPreferencesKey("service_enabled")
        val RESTORE_ON_BOOT = booleanPreferencesKey("restore_on_boot")
        val REAPPLY_ON_DISPLAY_CHANGE = booleanPreferencesKey("reapply_on_display_change")
        val REAPPLY_ON_POWER_SAVE = booleanPreferencesKey("reapply_on_power_save")
        val PRESERVE_NATIVE_RES = booleanPreferencesKey("preserve_native_resolution")
        val LIVE_HZ_NOTIFICATION_ICON = booleanPreferencesKey("live_hz_notification_icon")
        val HAPTIC_FEEDBACK_ENABLED = booleanPreferencesKey("haptic_feedback_enabled")
        val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val FRAME_TIMING_ENABLED = booleanPreferencesKey("frame_timing_enabled")
        val LAST_BOOT_RESTORE = longPreferencesKey("last_boot_restore_millis")
        val LAST_AUTO_APPLY = longPreferencesKey("last_auto_apply_millis")
        val PER_APP_RULES_ENABLED = booleanPreferencesKey("per_app_rules_enabled")
        val PER_APP_RULES_SERIALIZED = stringPreferencesKey("per_app_rules_serialized")
        val LOW_BATTERY_ENABLED = booleanPreferencesKey("low_battery_rule_enabled")
        val LOW_BATTERY_THRESHOLD_PCT = intPreferencesKey("low_battery_threshold_pct")
        val LOW_BATTERY_TARGET = stringPreferencesKey("low_battery_target")
        val CHARGING_BOOST_ENABLED = booleanPreferencesKey("charging_boost_enabled")
        val CHARGING_BOOST_TARGET = stringPreferencesKey("charging_boost_target")
        val THERMAL_GUARD_ENABLED = booleanPreferencesKey("thermal_guard_enabled")
        val THERMAL_THRESHOLD_C = floatPreferencesKey("thermal_threshold_c")
        val THERMAL_TARGET = stringPreferencesKey("thermal_target")
        val NIGHT_SCHEDULE_ENABLED = booleanPreferencesKey("night_schedule_enabled")
        val NIGHT_START_HOUR = intPreferencesKey("night_start_hour")
        val NIGHT_END_HOUR = intPreferencesKey("night_end_hour")
        val NIGHT_TARGET = stringPreferencesKey("night_target")
        val QUICK_TILE_TARGETS = stringPreferencesKey("quick_tile_targets")
    }

    private fun mapPreferences(prefs: Preferences): AppPreferences = AppPreferences(
        target = RefreshTarget.fromId(prefs[Keys.TARGET_MODE]),
        motionAdaptiveEnabled = prefs[Keys.MOTION_ADAPTIVE_ENABLED] ?: false,
        motionIdleTimeoutMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
            prefs[Keys.MOTION_IDLE_TIMEOUT_MS] ?: MotionAdaptiveUiState.DEFAULT_IDLE_TIMEOUT_MS
        ),
        expVrrMinHzOverride = (prefs[Keys.EXP_VRR_MIN_HZ_OVERRIDE] ?: 60f).coerceAtLeast(0f),
        expVrrMaxHzOverride = (prefs[Keys.EXP_VRR_MAX_HZ_OVERRIDE] ?: 0f).coerceAtLeast(0f),
        expVrrSlideStepMs = ExperimentalVrrSlideSpeed.normalizeStepMs(
            prefs[Keys.EXP_VRR_SLIDE_STEP_MS] ?: ExperimentalVrrUiState.SLIDE_STEP_INTERVAL_MS
        ),
        vrrMinHzOverride = (prefs[Keys.VRR_MIN_HZ_OVERRIDE] ?: 0f).coerceAtLeast(0f),
        vrrMaxHzOverride = (prefs[Keys.VRR_MAX_HZ_OVERRIDE] ?: 0f).coerceAtLeast(0f),
        vrrTouchBoostEnabled = prefs[Keys.VRR_TOUCH_BOOST_ENABLED] ?: true,
        vrrPowerBalanced = prefs[Keys.VRR_POWER_BALANCED] ?: true,
        serviceEnabled = prefs[Keys.SERVICE_ENABLED] ?: true,
        restoreOnBoot = prefs[Keys.RESTORE_ON_BOOT] ?: true,
        reapplyOnDisplayChange = prefs[Keys.REAPPLY_ON_DISPLAY_CHANGE] ?: true,
        reapplyOnPowerSaveChange = prefs[Keys.REAPPLY_ON_POWER_SAVE] ?: true,
        preserveNativeResolution = prefs[Keys.PRESERVE_NATIVE_RES] ?: true,
        liveHzNotificationIcon = prefs[Keys.LIVE_HZ_NOTIFICATION_ICON] ?: true,
        hapticFeedbackEnabled = prefs[Keys.HAPTIC_FEEDBACK_ENABLED] ?: true,
        themePreference = ThemePreference.fromId(prefs[Keys.THEME_PREFERENCE]),
        useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: true,
        frameTimingEnabled = prefs[Keys.FRAME_TIMING_ENABLED] ?: false,
        lastBootRestoreMillis = prefs[Keys.LAST_BOOT_RESTORE] ?: 0L,
        lastAutoApplyMillis = prefs[Keys.LAST_AUTO_APPLY] ?: 0L,
        automation = AutomationPreferences(
            perAppRulesEnabled = prefs[Keys.PER_APP_RULES_ENABLED] ?: true,
            perAppRules = AutomationPolicyEngine.deserializePerAppRules(prefs[Keys.PER_APP_RULES_SERIALIZED]),
            lowBatteryRuleEnabled = prefs[Keys.LOW_BATTERY_ENABLED] ?: false,
            lowBatteryThresholdPct = (prefs[Keys.LOW_BATTERY_THRESHOLD_PCT] ?: 20).coerceIn(5, 50),
            lowBatteryTarget = prefs[Keys.LOW_BATTERY_TARGET]?.let { RefreshTarget.fromId(it) } ?: RefreshTarget.HZ_60,
            chargingBoostEnabled = prefs[Keys.CHARGING_BOOST_ENABLED] ?: false,
            chargingBoostTarget = prefs[Keys.CHARGING_BOOST_TARGET]?.let { RefreshTarget.fromId(it) } ?: RefreshTarget.VRR_SUPPORTED,
            thermalGuardEnabled = prefs[Keys.THERMAL_GUARD_ENABLED] ?: false,
            thermalThresholdC = (prefs[Keys.THERMAL_THRESHOLD_C] ?: 40f).coerceIn(35f, 50f),
            thermalTarget = prefs[Keys.THERMAL_TARGET]?.let { RefreshTarget.fromId(it) } ?: RefreshTarget.HZ_60,
            nightScheduleEnabled = prefs[Keys.NIGHT_SCHEDULE_ENABLED] ?: false,
            nightStartHour = (prefs[Keys.NIGHT_START_HOUR] ?: 22).coerceIn(0, 23),
            nightEndHour = (prefs[Keys.NIGHT_END_HOUR] ?: 7).coerceIn(0, 23),
            nightTarget = prefs[Keys.NIGHT_TARGET]?.let { RefreshTarget.fromId(it) } ?: RefreshTarget.HZ_60,
            quickTileTargets = AutomationPolicyEngine.deserializeQuickTileTargets(prefs[Keys.QUICK_TILE_TARGETS])
        )
    )

    private val rawPreferencesFlow: Flow<AppPreferences> = appContext.hzPulseDataStore.data
        .map(::mapPreferences)
        .catch { emit(AppPreferences()) }
        .distinctUntilChanged()

    /**
     * Single shared process-wide StateFlow so all UI screens, DisplayMonitorService, and
     * HzPulseTileService share one deserialized AppPreferences instance per DataStore update.
     */
    val preferencesState: StateFlow<AppPreferences> = rawPreferencesFlow
        .onEach { isHydrated = true }
        .stateIn(
            scope = repoScope,
            started = SharingStarted.Eagerly,
            initialValue = AppPreferences()
        )

    val preferencesFlow: Flow<AppPreferences> = preferencesState

    /** Non-suspending read of the latest cached preferences for hot paths (e.g. touch events). */
    val currentSnapshot: AppPreferences
        get() = preferencesState.value

    suspend fun getSnapshot(): AppPreferences {
        if (isHydrated) {
            return preferencesState.value
        }
        return rawPreferencesFlow.first().also { isHydrated = true }
    }

    private suspend inline fun editAndSync(
        crossinline block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit
    ): AppPreferences {
        val updatedRaw = appContext.hzPulseDataStore.edit { block(it) }
        isHydrated = true
        return mapPreferences(updatedRaw)
    }

    suspend fun setTarget(target: RefreshTarget): AppPreferences =
        editAndSync { it[Keys.TARGET_MODE] = target.id }

    suspend fun setMotionAdaptiveEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.MOTION_ADAPTIVE_ENABLED] = enabled }

    suspend fun setTargetAndMotionAdaptive(target: RefreshTarget, motionAdaptiveEnabled: Boolean): AppPreferences =
        editAndSync {
            it[Keys.TARGET_MODE] = target.id
            it[Keys.MOTION_ADAPTIVE_ENABLED] = motionAdaptiveEnabled
        }

    suspend fun setMotionIdleTimeoutMs(timeoutMs: Long): AppPreferences =
        editAndSync {
            it[Keys.MOTION_IDLE_TIMEOUT_MS] = MotionAdaptiveUiState.normalizeIdleTimeoutMs(timeoutMs)
        }

    suspend fun setExperimentalVrrBounds(minHzOverride: Float, maxHzOverride: Float): AppPreferences =
        editAndSync {
            it[Keys.EXP_VRR_MIN_HZ_OVERRIDE] = minHzOverride.coerceAtLeast(0f)
            it[Keys.EXP_VRR_MAX_HZ_OVERRIDE] = maxHzOverride.coerceAtLeast(0f)
        }

    suspend fun setExperimentalVrrSlideStepMs(stepMs: Long): AppPreferences =
        editAndSync {
            it[Keys.EXP_VRR_SLIDE_STEP_MS] = ExperimentalVrrSlideSpeed.normalizeStepMs(stepMs)
        }

    suspend fun setVrrBounds(minHzOverride: Float, maxHzOverride: Float): AppPreferences =
        editAndSync {
            it[Keys.VRR_MIN_HZ_OVERRIDE] = minHzOverride.coerceAtLeast(0f)
            it[Keys.VRR_MAX_HZ_OVERRIDE] = maxHzOverride.coerceAtLeast(0f)
        }

    suspend fun setVrrTouchBoostEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.VRR_TOUCH_BOOST_ENABLED] = enabled }

    suspend fun setVrrPowerBalanced(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.VRR_POWER_BALANCED] = enabled }

    suspend fun setServiceEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.SERVICE_ENABLED] = enabled }

    suspend fun setRestoreOnBoot(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.RESTORE_ON_BOOT] = enabled }

    suspend fun setReapplyOnDisplayChange(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.REAPPLY_ON_DISPLAY_CHANGE] = enabled }

    suspend fun setReapplyOnPowerSaveChange(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.REAPPLY_ON_POWER_SAVE] = enabled }

    suspend fun setPreserveNativeResolution(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.PRESERVE_NATIVE_RES] = enabled }

    suspend fun setLiveHzNotificationIcon(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.LIVE_HZ_NOTIFICATION_ICON] = enabled }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.HAPTIC_FEEDBACK_ENABLED] = enabled }

    suspend fun setThemePreference(preference: ThemePreference): AppPreferences =
        editAndSync { it[Keys.THEME_PREFERENCE] = preference.id }

    suspend fun setUseDynamicColor(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.USE_DYNAMIC_COLOR] = enabled }

    suspend fun setFrameTimingEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.FRAME_TIMING_ENABLED] = enabled }

    suspend fun markBootRestored(timestampMillis: Long): AppPreferences =
        editAndSync { it[Keys.LAST_BOOT_RESTORE] = timestampMillis }

    suspend fun markAutoApplied(timestampMillis: Long): AppPreferences =
        editAndSync { it[Keys.LAST_AUTO_APPLY] = timestampMillis }

    suspend fun setPerAppRulesEnabled(enabled: Boolean): AppPreferences =
        editAndSync { it[Keys.PER_APP_RULES_ENABLED] = enabled }

    suspend fun upsertPerAppRule(rule: PerAppRefreshRule): AppPreferences =
        editAndSync { prefs ->
            val current = AutomationPolicyEngine.deserializePerAppRules(prefs[Keys.PER_APP_RULES_SERIALIZED])
            val updated = current.filterNot { it.packageName.equals(rule.packageName, ignoreCase = true) } + rule
            prefs[Keys.PER_APP_RULES_SERIALIZED] = AutomationPolicyEngine.serializePerAppRules(updated)
        }

    suspend fun removePerAppRule(packageName: String): AppPreferences =
        editAndSync { prefs ->
            val current = AutomationPolicyEngine.deserializePerAppRules(prefs[Keys.PER_APP_RULES_SERIALIZED])
            val updated = current.filterNot { it.packageName.equals(packageName, ignoreCase = true) }
            prefs[Keys.PER_APP_RULES_SERIALIZED] = AutomationPolicyEngine.serializePerAppRules(updated)
        }

    suspend fun setLowBatteryRule(
        enabled: Boolean? = null,
        thresholdPct: Int? = null,
        target: RefreshTarget? = null
    ): AppPreferences = editAndSync { prefs ->
        if (enabled != null) prefs[Keys.LOW_BATTERY_ENABLED] = enabled
        if (thresholdPct != null) prefs[Keys.LOW_BATTERY_THRESHOLD_PCT] = thresholdPct.coerceIn(5, 50)
        if (target != null) prefs[Keys.LOW_BATTERY_TARGET] = target.id
    }

    suspend fun setChargingBoostRule(
        enabled: Boolean? = null,
        target: RefreshTarget? = null
    ): AppPreferences = editAndSync { prefs ->
        if (enabled != null) prefs[Keys.CHARGING_BOOST_ENABLED] = enabled
        if (target != null) prefs[Keys.CHARGING_BOOST_TARGET] = target.id
    }

    suspend fun setThermalGuardRule(
        enabled: Boolean? = null,
        thresholdC: Float? = null,
        target: RefreshTarget? = null
    ): AppPreferences = editAndSync { prefs ->
        if (enabled != null) prefs[Keys.THERMAL_GUARD_ENABLED] = enabled
        if (thresholdC != null) prefs[Keys.THERMAL_THRESHOLD_C] = thresholdC.coerceIn(35f, 50f)
        if (target != null) prefs[Keys.THERMAL_TARGET] = target.id
    }

    suspend fun setNightScheduleRule(
        enabled: Boolean? = null,
        startHour: Int? = null,
        endHour: Int? = null,
        target: RefreshTarget? = null
    ): AppPreferences = editAndSync { prefs ->
        if (enabled != null) prefs[Keys.NIGHT_SCHEDULE_ENABLED] = enabled
        if (startHour != null) prefs[Keys.NIGHT_START_HOUR] = startHour.coerceIn(0, 23)
        if (endHour != null) prefs[Keys.NIGHT_END_HOUR] = endHour.coerceIn(0, 23)
        if (target != null) prefs[Keys.NIGHT_TARGET] = target.id
    }

    suspend fun setQuickTileTargets(targets: List<RefreshTarget>): AppPreferences =
        editAndSync { prefs ->
            prefs[Keys.QUICK_TILE_TARGETS] = AutomationPolicyEngine.serializeQuickTileTargets(targets)
        }

    suspend fun applyImportedPreferences(imported: AppPreferences): AppPreferences =
        editAndSync { prefs ->
            prefs[Keys.TARGET_MODE] = imported.target.id
            prefs[Keys.MOTION_ADAPTIVE_ENABLED] = imported.motionAdaptiveEnabled
            prefs[Keys.MOTION_IDLE_TIMEOUT_MS] = MotionAdaptiveUiState.normalizeIdleTimeoutMs(imported.motionIdleTimeoutMs)
            prefs[Keys.EXP_VRR_MIN_HZ_OVERRIDE] = imported.expVrrMinHzOverride.coerceAtLeast(0f)
            prefs[Keys.EXP_VRR_MAX_HZ_OVERRIDE] = imported.expVrrMaxHzOverride.coerceAtLeast(0f)
            prefs[Keys.EXP_VRR_SLIDE_STEP_MS] = ExperimentalVrrSlideSpeed.normalizeStepMs(imported.expVrrSlideStepMs)
            prefs[Keys.VRR_MIN_HZ_OVERRIDE] = imported.vrrMinHzOverride.coerceAtLeast(0f)
            prefs[Keys.VRR_MAX_HZ_OVERRIDE] = imported.vrrMaxHzOverride.coerceAtLeast(0f)
            prefs[Keys.VRR_TOUCH_BOOST_ENABLED] = imported.vrrTouchBoostEnabled
            prefs[Keys.VRR_POWER_BALANCED] = imported.vrrPowerBalanced
            prefs[Keys.SERVICE_ENABLED] = imported.serviceEnabled
            prefs[Keys.RESTORE_ON_BOOT] = imported.restoreOnBoot
            prefs[Keys.REAPPLY_ON_DISPLAY_CHANGE] = imported.reapplyOnDisplayChange
            prefs[Keys.REAPPLY_ON_POWER_SAVE] = imported.reapplyOnPowerSaveChange
            prefs[Keys.PRESERVE_NATIVE_RES] = imported.preserveNativeResolution
            prefs[Keys.LIVE_HZ_NOTIFICATION_ICON] = imported.liveHzNotificationIcon
            prefs[Keys.HAPTIC_FEEDBACK_ENABLED] = imported.hapticFeedbackEnabled
            prefs[Keys.THEME_PREFERENCE] = imported.themePreference.id
            prefs[Keys.USE_DYNAMIC_COLOR] = imported.useDynamicColor
            prefs[Keys.FRAME_TIMING_ENABLED] = imported.frameTimingEnabled
            prefs[Keys.PER_APP_RULES_ENABLED] = imported.automation.perAppRulesEnabled
            prefs[Keys.PER_APP_RULES_SERIALIZED] = AutomationPolicyEngine.serializePerAppRules(imported.automation.perAppRules)
            prefs[Keys.LOW_BATTERY_ENABLED] = imported.automation.lowBatteryRuleEnabled
            prefs[Keys.LOW_BATTERY_THRESHOLD_PCT] = imported.automation.lowBatteryThresholdPct.coerceIn(5, 50)
            prefs[Keys.LOW_BATTERY_TARGET] = imported.automation.lowBatteryTarget.id
            prefs[Keys.CHARGING_BOOST_ENABLED] = imported.automation.chargingBoostEnabled
            prefs[Keys.CHARGING_BOOST_TARGET] = imported.automation.chargingBoostTarget.id
            prefs[Keys.THERMAL_GUARD_ENABLED] = imported.automation.thermalGuardEnabled
            prefs[Keys.THERMAL_THRESHOLD_C] = imported.automation.thermalThresholdC.coerceIn(35f, 50f)
            prefs[Keys.THERMAL_TARGET] = imported.automation.thermalTarget.id
            prefs[Keys.NIGHT_SCHEDULE_ENABLED] = imported.automation.nightScheduleEnabled
            prefs[Keys.NIGHT_START_HOUR] = imported.automation.nightStartHour.coerceIn(0, 23)
            prefs[Keys.NIGHT_END_HOUR] = imported.automation.nightEndHour.coerceIn(0, 23)
            prefs[Keys.NIGHT_TARGET] = imported.automation.nightTarget.id
            prefs[Keys.QUICK_TILE_TARGETS] = AutomationPolicyEngine.serializeQuickTileTargets(imported.automation.quickTileTargets)
        }

    suspend fun resetToDefaults(): AppPreferences =
        editAndSync { it.clear() }

    companion object {
        @Volatile
        private var instance: PreferencesRepository? = null

        fun getInstance(context: Context): PreferencesRepository {
            return instance ?: synchronized(this) {
                instance ?: PreferencesRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
