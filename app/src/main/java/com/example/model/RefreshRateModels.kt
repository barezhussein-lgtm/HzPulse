package com.example.model

import androidx.compose.runtime.Immutable

@Immutable
enum class RefreshTarget(
    val id: String,
    val label: String,
    val shortLabel: String,
    val minTargetHz: Float?,
    val targetHz: Float?,
    val subtitle: String
) {
    ARR(
        id = "arr",
        label = "Adaptive (ARR)",
        shortLabel = "ARR",
        minTargetHz = 0f,
        targetHz = null,
        subtitle = "Dynamic VRR scaling up to panel peak"
    ),
    VRR_SUPPORTED(
        id = "vrr",
        label = "VRR Supported",
        shortLabel = "VRR",
        minTargetHz = null,
        targetHz = null,
        subtitle = "Hardware-verified native VRR scaling across panel VRR steps"
    ),
    EXPERIMENTAL_VRR(
        id = "exp_vrr",
        label = "Experimental VRR",
        shortLabel = "Exp VRR",
        minTargetHz = 60f,
        targetHz = null,
        subtitle = "Custom top Hz on use, slides down to bottom floor when static"
    ),
    ADAPTIVE_60_90(
        id = "60_90",
        label = "90–60 Hz",
        shortLabel = "90–60 Hz",
        minTargetHz = 60f,
        targetHz = 90f,
        subtitle = "90 Hz during motion, steps down to 60 Hz when static"
    ),
    HZ_90(
        id = "90",
        label = "90 Hz",
        shortLabel = "90 Hz",
        minTargetHz = 90f,
        targetHz = 90f,
        subtitle = "Balanced high-refresh smoothness"
    ),
    HZ_120(
        id = "120",
        label = "120 Hz",
        shortLabel = "120 Hz",
        minTargetHz = 120f,
        targetHz = 120f,
        subtitle = "Fluid flagship 120fps system lock"
    ),
    HZ_144(
        id = "144",
        label = "144 Hz",
        shortLabel = "144 Hz",
        minTargetHz = 144f,
        targetHz = 144f,
        subtitle = "Ultra-responsive gaming cadence"
    ),
    HZ_165(
        id = "165",
        label = "165 Hz",
        shortLabel = "165 Hz",
        minTargetHz = 165f,
        targetHz = 165f,
        subtitle = "Maximum panel frequency lock"
    ),
    HZ_60(
        id = "60",
        label = "60 Hz",
        shortLabel = "60 Hz",
        minTargetHz = 60f,
        targetHz = 60f,
        subtitle = "Power-saving standard 60fps system lock"
    ),
    HZ_30(
        id = "30",
        label = "30 Hz",
        shortLabel = "30 Hz",
        minTargetHz = 30f,
        targetHz = 30f,
        subtitle = "Ultra-low 30fps static reading & battery lock"
    );

    val isRangedAdaptive: Boolean
        get() = this == ARR || this == VRR_SUPPORTED || this == EXPERIMENTAL_VRR || this == ADAPTIVE_60_90

    val isMotionDriven: Boolean
        get() = this == ADAPTIVE_60_90 || this == EXPERIMENTAL_VRR

    val requiresHardwareSupportToEnable: Boolean
        get() = true

    fun effectiveMinHz(): Float = minTargetHz ?: 0f

    fun effectivePeakHz(peakHardwareHz: Float): Float = targetHz ?: peakHardwareHz

    companion object {
        fun fromId(id: String?): RefreshTarget =
            entries.firstOrNull { it.id == id } ?: ARR
    }
}

@Immutable
enum class ThemePreference(val id: String, val label: String) {
    SYSTEM("system", "Auto"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    AMOLED("amoled", "AMOLED Black");

    companion object {
        fun fromId(id: String?): ThemePreference =
            entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

@Immutable
data class DisplayModeInfo(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val alternativeRefreshRates: List<Float>,
    val isNativeResolution: Boolean,
    val isActive: Boolean
)

@Immutable
data class DisplayTelemetry(
    val displayName: String,
    val activeModeId: Int,
    val activeRefreshRate: Float,
    val nativeWidth: Int,
    val nativeHeight: Int,
    val activeWidth: Int,
    val activeHeight: Int,
    val supportsArr: Boolean,
    val peakHardwareHz: Float,
    val minHardwareHz: Float,
    val supportedModes: List<DisplayModeInfo>,
    val systemPeakSetting: Float?,
    val systemMinSetting: Float?,
    val secureUserRefreshRate: Int?
) {
    val isNativeResolutionActive: Boolean
        get() = activeWidth == nativeWidth && activeHeight == nativeHeight

    companion object {
        fun initialPlaceholder(): DisplayTelemetry = DisplayTelemetry(
            displayName = "Primary Display",
            activeModeId = 0,
            activeRefreshRate = 60f,
            nativeWidth = 0,
            nativeHeight = 0,
            activeWidth = 0,
            activeHeight = 0,
            supportsArr = false,
            peakHardwareHz = 60f,
            minHardwareHz = 60f,
            supportedModes = emptyList(),
            systemPeakSetting = null,
            systemMinSetting = null,
            secureUserRefreshRate = null
        )
    }
}

@Immutable
data class TargetAvailability(
    val matchedModeId: Int?,
    val isHardwareSupported: Boolean,
    val detailBadge: String? = null
)

@Immutable
data class TargetAvailabilityState(
    private val entries: Map<RefreshTarget, TargetAvailability> = emptyMap()
) {
    operator fun get(target: RefreshTarget): TargetAvailability? = entries[target]
    fun asMap(): Map<RefreshTarget, TargetAvailability> = entries
}

@Immutable
enum class ApiStatus {
    APPLIED,
    FALLBACK_APPLIED,
    PERMISSION_REQUIRED,
    RESTRICTED_BY_OS,
    UNSUPPORTED
}

@Immutable
data class ApiInvocationResult(
    val apiName: String,
    val targetDetail: String,
    val status: ApiStatus,
    val message: String
)

@Immutable
data class OverrideReport(
    val timestampMillis: Long,
    val target: RefreshTarget,
    val matchedModeId: Int?,
    val matchedModeHz: Float?,
    val nativeResolutionPreserved: Boolean,
    val steps: List<ApiInvocationResult>
)

@Immutable
data class PermissionStatus(
    val canWriteSettings: Boolean,
    val hasWriteSecureSettings: Boolean,
    val hasPostNotifications: Boolean
) {
    val hasAllCriticalPermissions: Boolean
        get() = canWriteSettings && hasWriteSecureSettings && hasPostNotifications
}

@Immutable
enum class MotionAdaptivePhase(val label: String, val ceilingHz: Float) {
    MOTION_90("90 HZ MOTION (VRR)", 90f),
    STATIC_60("60 HZ STATIC (IDLE)", 60f)
}

@Immutable
data class MotionAdaptiveUiState(
    val enabled: Boolean = false,
    val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    val phase: MotionAdaptivePhase = MotionAdaptivePhase.MOTION_90,
    val isCrossAppConnected: Boolean = false,
    val isPanelTrue90HzSupported: Boolean = true,
    val isSupportedByPanel: Boolean = true,
    val resolvedCeilingHz: Int = 90
) {
    companion object {
        const val MIN_IDLE_TIMEOUT_MS = 200L
        const val MAX_IDLE_TIMEOUT_MS = 5_000L
        const val IDLE_TIMEOUT_STEP_MS = 100L
        const val DEFAULT_IDLE_TIMEOUT_MS = 3_000L

        fun normalizeIdleTimeoutMs(timeoutMs: Long): Long {
            val clamped = timeoutMs.coerceIn(MIN_IDLE_TIMEOUT_MS, MAX_IDLE_TIMEOUT_MS)
            val rounded = ((clamped + IDLE_TIMEOUT_STEP_MS / 2L) / IDLE_TIMEOUT_STEP_MS) * IDLE_TIMEOUT_STEP_MS
            return rounded.coerceIn(MIN_IDLE_TIMEOUT_MS, MAX_IDLE_TIMEOUT_MS)
        }

        fun formatIdleTimeout(timeoutMs: Long): String {
            val normalized = normalizeIdleTimeoutMs(timeoutMs)
            return String.format(java.util.Locale.US, "%.1fs", normalized / 1_000f)
        }

        /**
         * Keeps motion-pulse throttling strictly below half the configured idle delay so continuous
         * scrolling never drops prematurely to 60 Hz even at 0.2s.
         */
        fun effectiveMotionPulseThrottleMs(idleTimeoutMs: Long, maxThrottleMs: Long): Long {
            val normalized = normalizeIdleTimeoutMs(idleTimeoutMs)
            return minOf(maxThrottleMs, (normalized / 2L).coerceAtLeast(80L))
        }
    }
}

@Immutable
enum class ExperimentalVrrPhase(val badge: String) {
    PEAK("TOP ACTIVE"),
    SLIDING("SLIDING DOWN"),
    STATIC_60("STATIC FLOOR")
}

@Immutable
enum class ExperimentalVrrSlideSpeed(
    val stepIntervalMs: Long,
    val label: String,
    val detail: String
) {
    INSTANT(0L, "Instant", "Direct drop"),
    FAST(150L, "Fast", "150ms glide"),
    BALANCED(280L, "Balanced", "280ms glide"),
    SMOOTH(450L, "Smooth", "450ms glide");

    companion object {
        fun fromStepMs(ms: Long): ExperimentalVrrSlideSpeed = when {
            ms <= 0L -> INSTANT
            ms <= 200L -> FAST
            ms <= 360L -> BALANCED
            else -> SMOOTH
        }

        fun normalizeStepMs(ms: Long): Long = fromStepMs(ms).stepIntervalMs
    }
}

@Immutable
data class ExperimentalVrrUiState(
    val isSelected: Boolean = false,
    val isSupportedByPanel: Boolean = false,
    val availableRatesHz: List<Int> = emptyList(),
    val ladderStepsHz: List<Int> = emptyList(),
    val currentCeilingHz: Int = 60,
    val minHzOverride: Float = 60f,
    val maxHzOverride: Float = 0f,
    val effectiveMinHz: Int = 60,
    val effectiveMaxHz: Int = 120,
    val slideStepMs: Long = SLIDE_STEP_INTERVAL_MS,
    val phase: ExperimentalVrrPhase = ExperimentalVrrPhase.PEAK,
    val idleTimeoutMs: Long = MotionAdaptiveUiState.DEFAULT_IDLE_TIMEOUT_MS,
    val isCrossAppConnected: Boolean = false
) {
    val peakHz: Int
        get() = ladderStepsHz.firstOrNull() ?: effectiveMaxHz

    val floorHz: Int
        get() = ladderStepsHz.lastOrNull() ?: effectiveMinHz

    val slideSpeed: ExperimentalVrrSlideSpeed
        get() = ExperimentalVrrSlideSpeed.fromStepMs(slideStepMs)

    companion object {
        const val SLIDE_STEP_INTERVAL_MS = 280L
    }
}

@Immutable
enum class VrrPreset(val id: String, val label: String) {
    FULL_RANGE("full", "Full Range"),
    BATTERY_SAVER("battery", "Battery Saver"),
    ANTI_FLICKER("anti_flicker", "Anti-Flicker"),
    CUSTOM("custom", "Custom")
}

@Immutable
data class VrrTuningPreferences(
    val minHzOverride: Float = 0f,
    val maxHzOverride: Float = 0f,
    val touchBoostEnabled: Boolean = true,
    val powerSavingsBalanced: Boolean = true
)

@Immutable
data class VrrHardwareProfile(
    val isSupported: Boolean = false,
    val isSeamlessVrr: Boolean = false,
    val isArrCapable: Boolean = false,
    val isLtpoLikely: Boolean = false,
    val preferredModeId: Int? = null,
    val preferredModeBaseHz: Float? = null,
    val hardwareMinHz: Float = 60f,
    val hardwareMaxHz: Float = 60f,
    val effectiveMinHz: Float = 60f,
    val effectiveMaxHz: Float = 60f,
    val supportedStepsHz: List<Int> = emptyList(),
    val activeModeSupportsVrr: Boolean = false,
    val vrrModeCount: Int = 0
)

@Immutable
data class VrrControlUiState(
    val profile: VrrHardwareProfile = VrrHardwareProfile(),
    val tuning: VrrTuningPreferences = VrrTuningPreferences(),
    val activePreset: VrrPreset = VrrPreset.FULL_RANGE,
    val isVrrTargetSelected: Boolean = false
)

@Immutable
data class AppPreferences(
    val target: RefreshTarget = RefreshTarget.ARR,
    val motionAdaptiveEnabled: Boolean = false,
    val motionIdleTimeoutMs: Long = 3_000L,
    val expVrrMinHzOverride: Float = 60f,
    val expVrrMaxHzOverride: Float = 0f,
    val expVrrSlideStepMs: Long = ExperimentalVrrUiState.SLIDE_STEP_INTERVAL_MS,
    val vrrMinHzOverride: Float = 0f,
    val vrrMaxHzOverride: Float = 0f,
    val vrrTouchBoostEnabled: Boolean = true,
    val vrrPowerBalanced: Boolean = true,
    val serviceEnabled: Boolean = true,
    val restoreOnBoot: Boolean = true,
    val reapplyOnDisplayChange: Boolean = true,
    val reapplyOnPowerSaveChange: Boolean = true,
    val preserveNativeResolution: Boolean = true,
    val liveHzNotificationIcon: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val useDynamicColor: Boolean = true,
    val frameTimingEnabled: Boolean = false,
    val lastBootRestoreMillis: Long = 0L,
    val lastAutoApplyMillis: Long = 0L,
    val automation: AutomationPreferences = AutomationPreferences()
)

@Immutable
data class DiscoveredRateSupport(
    val hz: Int,
    val isSupported: Boolean,
    val matchedModeId: Int? = null
)

@Immutable
data class HardwareRefreshScanReport(
    val scannedAtMillis: Long,
    val displayName: String,
    val nativeResolution: String,
    val windowBoundsSummary: String = "",
    val querySource: String = "WindowManager + Display.Mode",
    val displayCount: Int,
    val modeCount: Int,
    val arrSupported: Boolean,
    val isVrrCapable: Boolean,
    val minSupportedHz: Float,
    val maxSupportedHz: Float,
    val discreteModeRatesHz: List<Int>,
    val vrrAlternativeRatesHz: List<Int>,
    val allSupportedRatesHz: List<Int>,
    val standardRateSupport: List<DiscoveredRateSupport> = emptyList(),
    val discoveredModes: List<DisplayModeInfo> = emptyList(),
    val supports60Hz: Boolean,
    val supports30Hz: Boolean,
    val probeSummary: String
) {
    companion object {
        fun initialPlaceholder(): HardwareRefreshScanReport = HardwareRefreshScanReport(
            scannedAtMillis = 0L,
            displayName = "Primary Display",
            nativeResolution = "—",
            displayCount = 1,
            modeCount = 0,
            arrSupported = false,
            isVrrCapable = false,
            minSupportedHz = 60f,
            maxSupportedHz = 60f,
            discreteModeRatesHz = emptyList(),
            vrrAlternativeRatesHz = emptyList(),
            allSupportedRatesHz = emptyList(),
            supports60Hz = true,
            supports30Hz = false,
            probeSummary = "Scanning display capabilities…"
        )
    }
}
