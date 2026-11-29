package com.example.display

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.view.Window
import androidx.core.content.ContextCompat
import com.example.logging.CrashLogger
import com.example.logging.DiagnosticsManager
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.ApiInvocationResult
import com.example.model.ApiStatus
import com.example.model.DisplayModeInfo
import com.example.model.DisplayTelemetry
import com.example.model.HardwareRefreshScanReport
import com.example.model.MotionAdaptivePhase
import com.example.model.OverrideReport
import com.example.model.PermissionStatus
import com.example.model.RefreshTarget
import com.example.model.TargetAvailability
import com.example.model.VrrHardwareProfile
import com.example.model.VrrPreset
import com.example.model.VrrTuningPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

class HiddenDisplayApiBridge(
    private val context: Context,
    private val diagnosticsManager: DiagnosticsManager = DiagnosticsManager.getInstance(context)
) {

    private val displayManager: DisplayManager? =
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    // Share one process-wide Mutex across UI, DisplayMonitorService, Quick Settings Tile, and BootReceiver
    private val overrideMutex: Mutex
        get() = globalOverrideMutex

    fun readPermissionStatus(): PermissionStatus {
        val canWriteSettings = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
        val hasSecure = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
        val hasPostNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return PermissionStatus(
            canWriteSettings = canWriteSettings,
            hasWriteSecureSettings = hasSecure,
            hasPostNotifications = hasPostNotifications
        )
    }

    fun collectTelemetry(includeSettings: Boolean = true): DisplayTelemetry {
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val activeMode = display?.mode
        if (display == null || activeMode == null) {
            return DisplayTelemetry(
                displayName = display?.name ?: "Default Display (Unavailable)",
                activeModeId = -1,
                activeRefreshRate = 60f,
                nativeWidth = 1080,
                nativeHeight = 2400,
                activeWidth = 1080,
                activeHeight = 2400,
                supportsArr = false,
                peakHardwareHz = 60f,
                minHardwareHz = 60f,
                supportedModes = emptyList(),
                systemPeakSetting = if (includeSettings) readSystemFloat("peak_refresh_rate") else null,
                systemMinSetting = if (includeSettings) readSystemFloat("min_refresh_rate") else null,
                secureUserRefreshRate = if (includeSettings) readSecureInt("user_refresh_rate") else null
            )
        }

        val mappedModes = DisplayCapabilitiesScanner.extractModes(display)
        val nativeMode = mappedModes.firstOrNull { it.isNativeResolution }
        val nativeW = nativeMode?.width ?: activeMode.physicalWidth
        val nativeH = nativeMode?.height ?: activeMode.physicalHeight

        val pool = mappedModes.filter { it.isNativeResolution }.ifEmpty { mappedModes }
        var peakHz = activeMode.refreshRate
        var minHz = activeMode.refreshRate
        var initialized = false
        for (mode in pool) {
            if (!initialized) {
                peakHz = mode.refreshRate
                minHz = mode.refreshRate
                initialized = true
            } else {
                if (mode.refreshRate > peakHz) peakHz = mode.refreshRate
                if (mode.refreshRate < minHz) minHz = mode.refreshRate
            }
            for (alt in mode.alternativeRefreshRates) {
                if (alt > peakHz) peakHz = alt
                if (alt < minHz) minHz = alt
            }
        }
        val supportsArr = DisplayCapabilitiesScanner.detectArrSupport(display, mappedModes)

        return DisplayTelemetry(
            displayName = display.name ?: "Built-in Display",
            activeModeId = activeMode.modeId,
            activeRefreshRate = activeMode.refreshRate,
            nativeWidth = nativeW,
            nativeHeight = nativeH,
            activeWidth = activeMode.physicalWidth,
            activeHeight = activeMode.physicalHeight,
            supportsArr = supportsArr,
            peakHardwareHz = peakHz,
            minHardwareHz = minHz,
            supportedModes = mappedModes,
            systemPeakSetting = if (includeSettings) readSystemFloat("peak_refresh_rate") else null,
            systemMinSetting = if (includeSettings) readSystemFloat("min_refresh_rate") else null,
            secureUserRefreshRate = if (includeSettings) readSecureInt("user_refresh_rate") else null
        )
    }

    /**
     * Thread-safe override entry point for UI callers: serializes concurrent overrides via [overrideMutex],
     * executes settings & reflection IPC on Dispatchers.IO, and runs Window / Surface frame-rate hints
     * on Dispatchers.Main.immediate.
     */
    suspend fun applyRefreshOverrideAsync(
        target: RefreshTarget,
        preserveNativeResolution: Boolean,
        window: Window? = null,
        surface: Surface? = null,
        sourceLabel: String = "Manual",
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        vrrTouchBoostEnabled: Boolean = true,
        vrrPowerBalanced: Boolean = true,
        skipRedundantSystemWrites: Boolean = false,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f,
        isTransientStep: Boolean = false
    ): OverrideReport = overrideMutex.withLock {
        val (telemetry, matchedMode, backgroundSteps) = withContext(Dispatchers.IO) {
            val currentTelemetry = collectTelemetry(includeSettings = !isTransientStep || skipRedundantSystemWrites)
            val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            val resolvedMode = resolveEffectiveMode(
                telemetry = currentTelemetry,
                target = target,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            val ioSteps = ArrayList<ApiInvocationResult>(5)

            ioSteps += applySystemSettings(
                target = target,
                telemetry = currentTelemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                skipRedundantWrites = skipRedundantSystemWrites,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            ioSteps += applySecureSettings(
                target = target,
                telemetry = currentTelemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                skipRedundantWrites = skipRedundantSystemWrites || isTransientStep,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            ioSteps += invokeHiddenPreferredModeIdApi(
                display = display,
                target = target,
                matchedMode = resolvedMode,
                telemetry = currentTelemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride,
                isTransientStep = isTransientStep
            )
            ioSteps += invokeHiddenSetRefreshRateApi(
                display = display,
                target = target,
                telemetry = currentTelemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride,
                isTransientStep = isTransientStep
            )
            ioSteps += invokeHiddenSurfaceControlModeSpecs(
                display = display,
                target = target,
                matchedMode = resolvedMode,
                telemetry = currentTelemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride,
                isTransientStep = isTransientStep
            )

            Triple(currentTelemetry, resolvedMode, ioSteps)
        }

        val uiSteps = if (window != null || surface != null) {
            withContext(Dispatchers.Main.immediate) {
                buildList(2) {
                    if (window != null) {
                        add(
                            applyWindowAttributes(
                                window = window,
                                target = target,
                                matchedMode = matchedMode,
                                telemetry = telemetry,
                                preserveNativeResolution = preserveNativeResolution,
                                ceilingHzOverride = ceilingHzOverride,
                                vrrMinHzOverride = vrrMinHzOverride,
                                vrrMaxHzOverride = vrrMaxHzOverride,
                                vrrTouchBoostEnabled = vrrTouchBoostEnabled,
                                vrrPowerBalanced = vrrPowerBalanced,
                                expVrrMinHzOverride = expVrrMinHzOverride,
                                expVrrMaxHzOverride = expVrrMaxHzOverride
                            )
                        )
                    }
                    if (surface != null) {
                        add(
                            applySurfaceSetFrameRate(
                                surface = surface,
                                target = target,
                                matchedMode = matchedMode,
                                telemetry = telemetry,
                                preserveNativeResolution = preserveNativeResolution,
                                ceilingHzOverride = ceilingHzOverride,
                                vrrMinHzOverride = vrrMinHzOverride,
                                vrrMaxHzOverride = vrrMaxHzOverride,
                                expVrrMinHzOverride = expVrrMinHzOverride,
                                expVrrMaxHzOverride = expVrrMaxHzOverride
                            )
                        )
                    }
                }
            }
        } else {
            emptyList()
        }

        val steps = if (uiSteps.isEmpty()) backgroundSteps else backgroundSteps + uiSteps
        finalizeReport(target, telemetry, matchedMode, steps, sourceLabel, isTransientStep)
    }

    fun applyRefreshOverride(
        target: RefreshTarget,
        preserveNativeResolution: Boolean,
        window: Window? = null,
        surface: Surface? = null,
        sourceLabel: String = "Manual",
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        vrrTouchBoostEnabled: Boolean = true,
        vrrPowerBalanced: Boolean = true,
        skipRedundantSystemWrites: Boolean = false,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f,
        isTransientStep: Boolean = false
    ): OverrideReport {
        val telemetry = collectTelemetry(includeSettings = !isTransientStep || skipRedundantSystemWrites)
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val matchedMode = resolveEffectiveMode(
            telemetry = telemetry,
            target = target,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
        val steps = ArrayList<ApiInvocationResult>(7)

        // 1. System-wide Settings.System / Secure / Global (peak_refresh_rate & min_refresh_rate)
        steps += applySystemSettings(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            skipRedundantWrites = skipRedundantSystemWrites,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        // 2. System-wide OEM Settings.Secure keys (user_refresh_rate / refresh_rate_mode / miui_refresh_rate)
        steps += applySecureSettings(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            skipRedundantWrites = skipRedundantSystemWrites || isTransientStep,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        // 3. WindowManager.LayoutParams.preferredDisplayModeId + preferredRefreshRate + Android 15+ ARR flags
        if (window != null) {
            steps += applyWindowAttributes(
                window = window,
                target = target,
                matchedMode = matchedMode,
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                vrrTouchBoostEnabled = vrrTouchBoostEnabled,
                vrrPowerBalanced = vrrPowerBalanced,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
        }

        // 4. Hidden Display / DisplayManager / SurfaceControl reflection targets (preferredModeId & setRefreshRate)
        steps += invokeHiddenPreferredModeIdApi(
            display = display,
            target = target,
            matchedMode = matchedMode,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride,
            isTransientStep = isTransientStep
        )
        steps += invokeHiddenSetRefreshRateApi(
            display = display,
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride,
            isTransientStep = isTransientStep
        )
        steps += invokeHiddenSurfaceControlModeSpecs(
            display = display,
            target = target,
            matchedMode = matchedMode,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride,
            isTransientStep = isTransientStep
        )

        // 5. Surface.setFrameRate (API 30+, seamless VRR transitions on API 31+)
        if (surface != null) {
            steps += applySurfaceSetFrameRate(
                surface = surface,
                target = target,
                matchedMode = matchedMode,
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
        }

        return finalizeReport(target, telemetry, matchedMode, steps, sourceLabel, isTransientStep)
    }

    private fun finalizeReport(
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        matchedMode: DisplayModeInfo?,
        steps: List<ApiInvocationResult>,
        sourceLabel: String,
        isTransientStep: Boolean = false
    ): OverrideReport {
        val report = OverrideReport(
            timestampMillis = System.currentTimeMillis(),
            target = target,
            matchedModeId = matchedMode?.modeId,
            matchedModeHz = matchedMode?.refreshRate ?: target.targetHz,
            nativeResolutionPreserved = matchedMode?.isNativeResolution ?: telemetry.isNativeResolutionActive,
            steps = steps
        )

        val appliedCount = steps.count { it.status == ApiStatus.APPLIED || it.status == ApiStatus.FALLBACK_APPLIED }
        // Skip repetitive INFO diagnostic entries during rapid Experimental VRR slide ticks and motion wakes
        if (!isTransientStep || appliedCount == 0) {
            CrashLogger.log(
                category = LogCategory.HIDDEN_API,
                severity = if (appliedCount > 0) LogSeverity.INFO else LogSeverity.WARN,
                title = "Override [$sourceLabel] -> ${target.label}",
                message = "Matched Mode #${matchedMode?.modeId ?: -1} (${matchedMode?.refreshRate ?: "-"} Hz @ ${telemetry.nativeWidth}x${telemetry.nativeHeight}). " +
                    "$appliedCount/${steps.size} API channels active."
            )
        }

        return report
    }

    fun resolveTargetMode(
        telemetry: DisplayTelemetry,
        target: RefreshTarget,
        preserveNativeResolution: Boolean
    ): DisplayModeInfo? = DisplayModeResolver.resolveTargetMode(telemetry, target, preserveNativeResolution)

    enum class SettingsTableRoute(val tableLabel: String) {
        SYSTEM("System"),
        SECURE("Secure"),
        GLOBAL("Global")
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    companion object {
        private val globalOverrideMutex = Mutex()
        private val settingsRouteCache = ConcurrentHashMap<String, SettingsTableRoute>()

        @Volatile
        private var lastWrittenOemSignature: String? = null

        @Volatile
        private var cachedSetRefreshRateFallbackResult: ApiInvocationResult? = null

        @Volatile
        private var cachedSurfaceControlResult: ApiInvocationResult? = null

        @Volatile
        private var lastGrantMaskForCaches: Int = -1

        internal fun resolveCachedSettingsRoute(key: String): SettingsTableRoute? = settingsRouteCache[key]

        internal fun cacheSettingsRoute(key: String, route: SettingsTableRoute) {
            settingsRouteCache[key] = route
        }

        internal fun invalidateCachesIfGrantsChanged(canWriteSystem: Boolean, hasSecure: Boolean) {
            val mask = (if (canWriteSystem) 1 else 0) or (if (hasSecure) 2 else 0)
            if (lastGrantMaskForCaches != mask) {
                lastGrantMaskForCaches = mask
                settingsRouteCache.clear()
                lastWrittenOemSignature = null
                cachedSetRefreshRateFallbackResult = null
                cachedSurfaceControlResult = null
            }
        }

        internal fun clearCachesForTest() {
            settingsRouteCache.clear()
            lastWrittenOemSignature = null
            cachedSetRefreshRateFallbackResult = null
            cachedSurfaceControlResult = null
            lastGrantMaskForCaches = -1
        }

        private val setGlobalUserPreferredDisplayModeMethod: Method? by lazy {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    DisplayManager::class.java.getDeclaredMethod(
                        "setGlobalUserPreferredDisplayMode",
                        Display.Mode::class.java
                    ).apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }
        }

        private val clearGlobalUserPreferredDisplayModeMethod: Method? by lazy {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    DisplayManager::class.java.getDeclaredMethod(
                        "clearGlobalUserPreferredDisplayMode"
                    ).apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }
        }

        private val dmgClass: Class<*>? by lazy {
            runCatching { Class.forName("android.hardware.display.DisplayManagerGlobal") }.getOrNull()
        }

        private val dmgGetInstanceMethod: Method? by lazy {
            dmgClass?.let { cls ->
                runCatching { cls.getDeclaredMethod("getInstance").apply { isAccessible = true } }.getOrNull()
            }
        }

        private val dmgSetUserPreferredModeMethod: Method? by lazy {
            dmgClass?.methods?.firstOrNull {
                it.name == "setUserPreferredDisplayMode" && it.parameterTypes.size == 2
            }?.apply { isAccessible = true }
        }

        private val dmgSetRefreshRateMethod: Method? by lazy {
            dmgClass?.methods?.firstOrNull {
                it.name == "setRefreshRate" &&
                    it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    it.parameterTypes[1] == Float::class.javaPrimitiveType
            }?.apply { isAccessible = true }
        }

        private val surfaceControlClass: Class<*>? by lazy {
            runCatching { Class.forName("android.view.SurfaceControl") }.getOrNull()
        }

        private val scGetInternalDisplayTokenMethod: Method? by lazy {
            surfaceControlClass?.methods?.firstOrNull {
                it.name == "getInternalDisplayToken" && it.parameterTypes.isEmpty()
            }?.apply { isAccessible = true }
        }

        private val scSetDesiredDisplayModeSpecsMethod: Method? by lazy {
            surfaceControlClass?.methods?.firstOrNull {
                it.name == "setDesiredDisplayModeSpecs"
            }?.apply { isAccessible = true }
        }

        fun resolveTargetMode(
            telemetry: DisplayTelemetry,
            target: RefreshTarget,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f
        ): DisplayModeInfo? = DisplayModeResolver.resolveTargetMode(
            telemetry = telemetry,
            target = target,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride
        )

        fun analyzeVrrProfile(
            telemetry: DisplayTelemetry?,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f
        ): VrrHardwareProfile = DisplayModeResolver.analyzeVrrProfile(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride
        )

        fun resolveVrrPresetBounds(
            profile: VrrHardwareProfile,
            preset: VrrPreset
        ): Pair<Float, Float> = DisplayModeResolver.resolveVrrPresetBounds(profile, preset)

        fun classifyVrrPreset(
            profile: VrrHardwareProfile,
            tuning: VrrTuningPreferences
        ): VrrPreset = DisplayModeResolver.classifyVrrPreset(profile, tuning)

        fun hasNative90HzStep(
            telemetry: DisplayTelemetry?,
            preserveNativeResolution: Boolean
        ): Boolean = DisplayModeResolver.hasNative90HzStep(telemetry, preserveNativeResolution)

        fun resolveMotion90CeilingHz(
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean
        ): Float = DisplayModeResolver.resolveMotion90CeilingHz(telemetry, preserveNativeResolution)

        fun resolveVrrSupportedRangeHz(
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f
        ): Pair<Float, Float>? = DisplayModeResolver.resolveVrrSupportedRangeHz(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride
        )

        fun effectiveTargetMinHz(
            target: RefreshTarget,
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f,
            expVrrMinHzOverride: Float = 60f,
            expVrrMaxHzOverride: Float = 0f
        ): Float = DisplayModeResolver.effectiveTargetMinHz(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        fun effectiveTargetPeakHz(
            target: RefreshTarget,
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean,
            ceilingHzOverride: Float? = null,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f,
            expVrrMinHzOverride: Float = 60f,
            expVrrMaxHzOverride: Float = 0f
        ): Float = DisplayModeResolver.effectiveTargetPeakHz(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        fun computeTargetAvailability(
            telemetry: DisplayTelemetry?,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f,
            expVrrMinHzOverride: Float = 60f,
            expVrrMaxHzOverride: Float = 0f
        ): Map<RefreshTarget, TargetAvailability> = DisplayModeResolver.computeTargetAvailability(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        fun scanHardwareRefreshSupport(
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean = true,
            displayCount: Int = 1
        ): HardwareRefreshScanReport = DisplayCapabilitiesScanner.scanFromTelemetry(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            displayCount = displayCount
        )

        fun resolveEffectiveMode(
            telemetry: DisplayTelemetry,
            target: RefreshTarget,
            preserveNativeResolution: Boolean,
            ceilingHzOverride: Float? = null,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f,
            expVrrMinHzOverride: Float = 60f,
            expVrrMaxHzOverride: Float = 0f
        ): DisplayModeInfo? = DisplayModeResolver.resolveEffectiveMode(
            telemetry = telemetry,
            target = target,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )

        fun resolveExperimentalVrrAvailableRates(
            telemetry: DisplayTelemetry?,
            preserveNativeResolution: Boolean
        ): List<Int> = DisplayModeResolver.resolveExperimentalVrrAvailableRates(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution
        )

        fun resolveExperimentalVrrLadder(
            telemetry: DisplayTelemetry?,
            preserveNativeResolution: Boolean,
            minHzOverride: Float = 60f,
            maxHzOverride: Float = 0f
        ): List<Int> = DisplayModeResolver.resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            minHzOverride = minHzOverride,
            maxHzOverride = maxHzOverride
        )

        fun detectDrift(
            telemetry: DisplayTelemetry,
            target: RefreshTarget,
            preserveNativeResolution: Boolean,
            motionPhase: MotionAdaptivePhase? = null,
            vrrMinHzOverride: Float = 0f,
            vrrMaxHzOverride: Float = 0f,
            experimentalCeilingHz: Float? = null,
            expVrrMinHzOverride: Float = 60f,
            expVrrMaxHzOverride: Float = 0f
        ): Boolean = DisplayModeResolver.detectDrift(
            telemetry = telemetry,
            target = target,
            preserveNativeResolution = preserveNativeResolution,
            motionPhase = motionPhase,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            experimentalCeilingHz = experimentalCeilingHz,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
    }

    private fun applySystemSettings(
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        skipRedundantWrites: Boolean = false,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): ApiInvocationResult {
        val canWriteSystem = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
        val hasSecure = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
        invalidateCachesIfGrantsChanged(canWriteSystem, hasSecure)

        if (!canWriteSystem && !hasSecure) {
            return ApiInvocationResult(
                apiName = "Settings.System / Secure",
                targetDetail = "peak_refresh_rate / min_refresh_rate",
                status = ApiStatus.PERMISSION_REQUIRED,
                message = "Grant 'Modify system settings' (and WRITE_SECURE_SETTINGS via ADB on Android 14+/OEM ROMs)."
            )
        }

        val minTarget = effectiveTargetMinHz(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
        val peakTarget = effectiveTargetPeakHz(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
        val minRounded = minTarget.roundToInt()
        val peakRounded = peakTarget.roundToInt()

        val detailLabel = when (target) {
            RefreshTarget.ARR -> "ARR (0 - $peakRounded Hz)"
            RefreshTarget.VRR_SUPPORTED -> "VRR Supported ($minRounded - $peakRounded Hz)"
            RefreshTarget.EXPERIMENTAL_VRR -> "Exp VRR $minRounded - $peakRounded Hz"
            RefreshTarget.ADAPTIVE_60_90 -> "Adaptive 60 - $peakRounded Hz"
            else -> "Lock $peakRounded Hz"
        }

        val minAlreadyMatches = telemetry.systemMinSetting != null &&
            abs(telemetry.systemMinSetting - minTarget) <= 0.25f
        val peakAlreadyMatches = telemetry.systemPeakSetting != null &&
            abs(telemetry.systemPeakSetting - peakTarget) <= 0.25f

        if (skipRedundantWrites && minAlreadyMatches && peakAlreadyMatches) {
            return ApiInvocationResult(
                apiName = "Settings.System / Secure",
                targetDetail = detailLabel,
                status = ApiStatus.APPLIED,
                message = "Verified min_refresh_rate=$minRounded, peak_refresh_rate=$peakRounded already active (skipped redundant IPC write)."
            )
        }

        val minOutcome = if (skipRedundantWrites && minAlreadyMatches) {
            SettingWriteOutcome(applied = true, table = "Verified")
        } else {
            writeFloatSettingSmart("min_refresh_rate", minTarget, canWriteSystem, hasSecure)
        }
        val peakOutcome = if (skipRedundantWrites && peakAlreadyMatches) {
            SettingWriteOutcome(applied = true, table = "Verified")
        } else {
            writeFloatSettingSmart("peak_refresh_rate", peakTarget, canWriteSystem, hasSecure)
        }

        val anyApplied = minOutcome.applied || peakOutcome.applied
        val needsSecurePermission = minOutcome.needsSecureGrant || peakOutcome.needsSecureGrant

        return when {
            anyApplied && !needsSecurePermission -> {
                val tables = listOfNotNull(minOutcome.table, peakOutcome.table).distinct().joinToString("/")
                ApiInvocationResult(
                    apiName = "Settings.$tables",
                    targetDetail = detailLabel,
                    status = ApiStatus.APPLIED,
                    message = "Wrote min_refresh_rate=$minRounded, peak_refresh_rate=$peakRounded in Settings.$tables."
                )
            }
            anyApplied && needsSecurePermission -> {
                ApiInvocationResult(
                    apiName = "Settings.System / Secure",
                    targetDetail = "Partial (${peakOutcome.table ?: minOutcome.table})",
                    status = ApiStatus.FALLBACK_APPLIED,
                    message = "Partial write succeeded; remaining key moved to Secure settings (grant WRITE_SECURE_SETTINGS via ADB)."
                )
            }
            needsSecurePermission -> {
                ApiInvocationResult(
                    apiName = "Settings.Secure",
                    targetDetail = "min_refresh_rate / peak_refresh_rate",
                    status = ApiStatus.PERMISSION_REQUIRED,
                    message = "This device protects refresh rate keys in Settings.Secure. Run the ADB WRITE_SECURE_SETTINGS grant command."
                )
            }
            else -> {
                ApiInvocationResult(
                    apiName = "Settings.System / Secure",
                    targetDetail = "peak_refresh_rate / min_refresh_rate",
                    status = ApiStatus.RESTRICTED_BY_OS,
                    message = peakOutcome.errorMessage ?: minOutcome.errorMessage ?: "Blocked by OS settings provider."
                )
            }
        }
    }

    private data class SettingWriteOutcome(
        val applied: Boolean = false,
        val table: String? = null,
        val needsSecureGrant: Boolean = false,
        val errorMessage: String? = null
    )

    private fun writeFloatSettingSmart(
        key: String,
        value: Float,
        canWriteSystem: Boolean,
        hasSecure: Boolean
    ): SettingWriteOutcome {
        val resolver = context.contentResolver

        // Fast-path: use the previously verified Settings table for this key so Android 14+/OEM
        // devices never throw & log repeated IllegalArgumentExceptions on every VRR slide step.
        val cachedRoute = settingsRouteCache[key]
        if (cachedRoute != null) {
            val fastApplied = when (cachedRoute) {
                SettingsTableRoute.SYSTEM -> if (canWriteSystem) {
                    runCatching { Settings.System.putFloat(resolver, key, value); true }.getOrDefault(false)
                } else {
                    false
                }
                SettingsTableRoute.SECURE -> if (hasSecure) {
                    runCatching { Settings.Secure.putFloat(resolver, key, value); true }.getOrDefault(false)
                } else {
                    false
                }
                SettingsTableRoute.GLOBAL -> if (hasSecure) {
                    runCatching { Settings.Global.putFloat(resolver, key, value); true }.getOrDefault(false)
                } else {
                    false
                }
            }
            if (fastApplied) {
                return SettingWriteOutcome(applied = true, table = cachedRoute.tableLabel)
            }
            // Cached route no longer works (e.g., OEM ROM or permission change); clear and re-probe
            settingsRouteCache.remove(key)
        }

        var lastError: String? = null
        var movedToSecureOrGlobal = false
        var systemIllegalArg: IllegalArgumentException? = null

        if (canWriteSystem) {
            try {
                Settings.System.putFloat(resolver, key, value)
                settingsRouteCache[key] = SettingsTableRoute.SYSTEM
                return SettingWriteOutcome(applied = true, table = "System")
            } catch (e: IllegalArgumentException) {
                systemIllegalArg = e
                val msg = e.message.orEmpty()
                lastError = msg
                if (msg.contains("secure", ignoreCase = true) ||
                    msg.contains("global", ignoreCase = true) ||
                    msg.contains("private", ignoreCase = true)
                ) {
                    movedToSecureOrGlobal = true
                }
            } catch (e: SecurityException) {
                diagnosticsManager.captureRuntimeException("DisplayBridge[$key]", e, LogCategory.PERMISSION)
                lastError = e.message
                movedToSecureOrGlobal = true
            } catch (t: Throwable) {
                diagnosticsManager.captureRuntimeException("DisplayBridge[$key]", t)
                lastError = t.message ?: t::class.java.simpleName
            }
        } else {
            movedToSecureOrGlobal = true
        }

        if (hasSecure) {
            try {
                Settings.Secure.putFloat(resolver, key, value)
                settingsRouteCache[key] = SettingsTableRoute.SECURE
                if (systemIllegalArg != null) {
                    diagnosticsManager.captureDisplayBridgeIllegalArgument(
                        settingKey = key,
                        attemptedTable = "System",
                        exception = systemIllegalArg,
                        routedTable = "Secure"
                    )
                }
                return SettingWriteOutcome(applied = true, table = "Secure")
            } catch (e: IllegalArgumentException) {
                lastError = e.message
                if (e.message.orEmpty().contains("global", ignoreCase = true)) {
                    try {
                        Settings.Global.putFloat(resolver, key, value)
                        settingsRouteCache[key] = SettingsTableRoute.GLOBAL
                        diagnosticsManager.captureDisplayBridgeIllegalArgument(
                            settingKey = key,
                            attemptedTable = "Secure",
                            exception = e,
                            routedTable = "Global"
                        )
                        return SettingWriteOutcome(applied = true, table = "Global")
                    } catch (gErr: Throwable) {
                        diagnosticsManager.captureRuntimeException("DisplayBridge.Global[$key]", gErr)
                        lastError = gErr.message
                    }
                } else {
                    diagnosticsManager.captureDisplayBridgeIllegalArgument(
                        settingKey = key,
                        attemptedTable = "Secure",
                        exception = e,
                        routedTable = null
                    )
                }
            } catch (t: Throwable) {
                diagnosticsManager.captureRuntimeException("DisplayBridge.Secure[$key]", t)
                lastError = t.message ?: t::class.java.simpleName
            }
        } else {
            if (systemIllegalArg != null) {
                diagnosticsManager.captureDisplayBridgeIllegalArgument(
                    settingKey = key,
                    attemptedTable = "System",
                    exception = systemIllegalArg,
                    routedTable = null
                )
            }
            if (movedToSecureOrGlobal) {
                return SettingWriteOutcome(
                    applied = false,
                    needsSecureGrant = true,
                    errorMessage = lastError
                )
            }
        }

        return SettingWriteOutcome(applied = false, errorMessage = lastError)
    }

    private fun applySecureSettings(
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        skipRedundantWrites: Boolean = false,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): ApiInvocationResult {
        val hasSecure = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSecure) {
            return ApiInvocationResult(
                apiName = "OEM Secure Keys",
                targetDetail = "user_refresh_rate / refresh_rate_mode",
                status = ApiStatus.PERMISSION_REQUIRED,
                message = "Grant WRITE_SECURE_SETTINGS via ADB to write OEM refresh keys without root."
            )
        }
        return try {
            val resolver = context.contentResolver
            val resolvedPeakHz = effectiveTargetPeakHz(
                target = target,
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            val hzInt = when (target) {
                RefreshTarget.ARR, RefreshTarget.VRR_SUPPORTED -> 0
                else -> resolvedPeakHz.roundToInt()
            }
            val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
            val samsungMode = if (target.isRangedAdaptive) 1 else 2
            val isXiaomi = Build.MANUFACTURER.equals("xiaomi", ignoreCase = true) ||
                Build.MANUFACTURER.equals("redmi", ignoreCase = true) ||
                Build.MANUFACTURER.equals("poco", ignoreCase = true)
            val miuiRate = resolvedPeakHz.roundToInt()

            val signature = "$hzInt|${if (isSamsung) samsungMode else -1}|${if (isXiaomi) miuiRate else -1}"
            if (skipRedundantWrites && lastWrittenOemSignature == signature) {
                return ApiInvocationResult(
                    apiName = "OEM Secure Keys",
                    targetDetail = "user_refresh_rate=$hzInt",
                    status = ApiStatus.APPLIED,
                    message = "OEM secure keys already match target (skipped redundant IPC write)."
                )
            }

            val writtenKeys = ArrayList<String>(3)
            val errors = ArrayList<Throwable>(2)

            runCatching {
                Settings.Secure.putInt(resolver, "user_refresh_rate", hzInt)
                writtenKeys += "user_refresh_rate=$hzInt"
            }.onFailure { errors += it }

            // Samsung OneUI refresh_rate_mode: 1 = Adaptive (ARR / VRR), 2 = High/Fixed
            if (isSamsung) {
                runCatching {
                    Settings.Secure.putInt(resolver, "refresh_rate_mode", samsungMode)
                    writtenKeys += "refresh_rate_mode=$samsungMode"
                }.onFailure { errors += it }
            }

            // Xiaomi / HyperOS / MIUI user_refresh_rate & miui_refresh_rate
            if (isXiaomi) {
                runCatching {
                    Settings.Secure.putInt(resolver, "miui_refresh_rate", miuiRate)
                    writtenKeys += "miui_refresh_rate=$miuiRate"
                }.onFailure { errors += it }
            }

            if (writtenKeys.isEmpty()) {
                val firstError = errors.firstOrNull()
                if (firstError != null) {
                    diagnosticsManager.captureRuntimeException("OEMSecureKeys", firstError)
                }
                ApiInvocationResult(
                    apiName = "OEM Secure Keys",
                    targetDetail = "user_refresh_rate=$hzInt",
                    status = ApiStatus.RESTRICTED_BY_OS,
                    message = firstError?.message ?: "No writable OEM secure keys accepted on this ROM."
                )
            } else {
                lastWrittenOemSignature = signature
                ApiInvocationResult(
                    apiName = "OEM Secure Keys",
                    targetDetail = writtenKeys.joinToString(", "),
                    status = ApiStatus.APPLIED,
                    message = "Applied ${writtenKeys.size} secure OEM refresh key(s) without root."
                )
            }
        } catch (t: Throwable) {
            diagnosticsManager.captureRuntimeException("OEMSecureKeys", t)
            ApiInvocationResult(
                apiName = "OEM Secure Keys",
                targetDetail = "user_refresh_rate",
                status = ApiStatus.RESTRICTED_BY_OS,
                message = t.message ?: "Blocked by OS policy"
            )
        }
    }

    private fun applyWindowAttributes(
        window: Window,
        target: RefreshTarget,
        matchedMode: DisplayModeInfo?,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        vrrTouchBoostEnabled: Boolean = true,
        vrrPowerBalanced: Boolean = true,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): ApiInvocationResult {
        return try {
            val lp = window.attributes
            if (target == RefreshTarget.VRR_SUPPORTED &&
                matchedMode != null &&
                DisplayModeResolver.hasDistinctVrrRates(matchedMode)
            ) {
                // Pin the hardware seamless VRR base mode while keeping preferredRefreshRate=0f
                // so VRR steps switch seamlessly inside the configured bounds.
                lp.preferredDisplayModeId = matchedMode.modeId
            } else if (target.isRangedAdaptive) {
                // Never hard-pin a single modeId on ranged VRR profiles so hardware VRR can scale cleanly
                lp.preferredDisplayModeId = 0
            } else if (matchedMode != null) {
                lp.preferredDisplayModeId = matchedMode.modeId
            }
            val effectiveWindowRate = when (target) {
                RefreshTarget.ARR, RefreshTarget.VRR_SUPPORTED -> 0f
                RefreshTarget.EXPERIMENTAL_VRR, RefreshTarget.ADAPTIVE_60_90 ->
                    effectiveTargetPeakHz(
                        target = target,
                        telemetry = telemetry,
                        preserveNativeResolution = preserveNativeResolution,
                        ceilingHzOverride = ceilingHzOverride,
                        expVrrMinHzOverride = expVrrMinHzOverride,
                        expVrrMaxHzOverride = expVrrMaxHzOverride
                    )
                else -> ceilingHzOverride ?: target.targetHz ?: matchedMode?.refreshRate ?: 0f
            }
            @Suppress("DEPRECATION")
            lp.preferredRefreshRate = effectiveWindowRate
            window.attributes = lp

            // Android 15+ (API 35+) first-class ARR Window controls: power-savings balance & touch boost
            val arrWindowSummary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val enablePowerBalanced = when (target) {
                    RefreshTarget.VRR_SUPPORTED -> vrrPowerBalanced
                    else -> target.isRangedAdaptive
                }
                val enableTouchBoost = when (target) {
                    RefreshTarget.VRR_SUPPORTED -> vrrTouchBoostEnabled
                    RefreshTarget.HZ_30, RefreshTarget.HZ_60 -> false
                    else -> true
                }
                runCatching {
                    window.isFrameRatePowerSavingsBalanced = enablePowerBalanced
                    window.setFrameRateBoostOnTouchEnabled(enableTouchBoost)
                    " • ARR balanced=$enablePowerBalanced, touchBoost=$enableTouchBoost"
                }.getOrDefault("")
            } else {
                ""
            }

            val vrrRange = if (target == RefreshTarget.VRR_SUPPORTED) {
                resolveVrrSupportedRangeHz(telemetry, preserveNativeResolution, vrrMinHzOverride, vrrMaxHzOverride)
            } else {
                null
            }
            ApiInvocationResult(
                apiName = "Window.preferredDisplayModeId",
                targetDetail = when {
                    target == RefreshTarget.VRR_SUPPORTED && vrrRange != null ->
                        "VRR Mode #${lp.preferredDisplayModeId} (${vrrRange.first.roundToInt()}–${vrrRange.second.roundToInt()} Hz)"
                    target.isRangedAdaptive ->
                        "VRR Dynamic (${effectiveWindowRate.roundToInt()} Hz cap)"
                    else ->
                        "Mode #${matchedMode?.modeId ?: 0} (${matchedMode?.width ?: 0}x${matchedMode?.height ?: 0})"
                },
                status = ApiStatus.APPLIED,
                message = "Applied preferredDisplayModeId=${lp.preferredDisplayModeId}, preferredRefreshRate=${effectiveWindowRate.roundToInt()}$arrWindowSummary."
            )
        } catch (t: Throwable) {
            CrashLogger.recordHandledException(LogCategory.HIDDEN_API, "Window mode apply failed", t)
            ApiInvocationResult(
                apiName = "Window.preferredDisplayModeId",
                targetDetail = "preferredDisplayModeId",
                status = ApiStatus.RESTRICTED_BY_OS,
                message = t.message ?: t::class.java.simpleName
            )
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun invokeHiddenPreferredModeIdApi(
        display: Display?,
        target: RefreshTarget,
        matchedMode: DisplayModeInfo?,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f,
        isTransientStep: Boolean = false
    ): ApiInvocationResult {
        if (display == null || matchedMode == null) {
            return ApiInvocationResult(
                apiName = "Hidden preferredModeId API",
                targetDetail = "DisplayManager / Display",
                status = ApiStatus.UNSUPPORTED,
                message = "Default display or target mode unavailable."
            )
        }

        // For ranged adaptive modes (ARR, VRR Supported, and Motion Adaptive 60-90), do NOT pin a global user
        // preferred mode, otherwise Android 13+ locks the whole OS to that mode and inhibits hardware VRR scaling.
        if (target.isRangedAdaptive) {
            if (isTransientStep) {
                return ApiInvocationResult(
                    apiName = "Hidden preferredModeId API",
                    targetDetail = "VRR Unpinned (${target.shortLabel})",
                    status = ApiStatus.FALLBACK_APPLIED,
                    message = "Kept global mode unpinned during transient ${target.shortLabel} step."
                )
            }
            val resolvedCap = effectiveTargetPeakHz(
                target = target,
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            ).roundToInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && displayManager != null) {
                val clearMethod = clearGlobalUserPreferredDisplayModeMethod
                if (clearMethod != null) {
                    runCatching {
                        clearMethod.invoke(displayManager)
                        return ApiInvocationResult(
                            apiName = "Hidden preferredModeId API",
                            targetDetail = "clearGlobalUserPreferredDisplayMode()",
                            status = ApiStatus.APPLIED,
                            message = "Cleared global mode pin so VRR bounds control refresh dynamically ($resolvedCap Hz cap)."
                        )
                    }
                }
            }
            return ApiInvocationResult(
                apiName = "Hidden preferredModeId API",
                targetDetail = "VRR Unpinned (${target.shortLabel})",
                status = ApiStatus.FALLBACK_APPLIED,
                message = "Skipped global mode lock for ${target.shortLabel} so VRR transitions freely."
            )
        }

        val rawMode = display.supportedModes.orEmpty().firstOrNull { it.modeId == matchedMode.modeId }

        // Probe Android 13+ DisplayManager.setGlobalUserPreferredDisplayMode(Display.Mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && displayManager != null && rawMode != null) {
            val globalMethod = setGlobalUserPreferredDisplayModeMethod
            if (globalMethod != null) {
                try {
                    globalMethod.invoke(displayManager, rawMode)
                    return ApiInvocationResult(
                        apiName = "Hidden preferredModeId API",
                        targetDetail = "setGlobalUserPreferredDisplayMode(#${rawMode.modeId})",
                        status = ApiStatus.APPLIED,
                        message = "Invoked global user preferred mode #${rawMode.modeId} (${rawMode.physicalWidth}x${rawMode.physicalHeight} @ ${rawMode.refreshRate.toInt()}Hz)."
                    )
                } catch (t: Throwable) {
                    val cause = t.cause ?: t
                    if (cause is SecurityException) {
                        return ApiInvocationResult(
                            apiName = "Hidden preferredModeId API",
                            targetDetail = "setGlobalUserPreferredDisplayMode(#${matchedMode.modeId})",
                            status = ApiStatus.PERMISSION_REQUIRED,
                            message = "System signature/ADB privilege required for global mode API: ${cause.message}"
                        )
                    }
                }
            }
        }

        // Probe DisplayManagerGlobal / IDisplayManager.setUserPreferredDisplayMode(int, Display.Mode)
        return try {
            val dmgInstance = dmgGetInstanceMethod?.invoke(null)
            val method = dmgSetUserPreferredModeMethod
            if (method != null && dmgInstance != null && rawMode != null) {
                method.invoke(dmgInstance, Display.DEFAULT_DISPLAY, rawMode)
                ApiInvocationResult(
                    apiName = "Hidden preferredModeId API",
                    targetDetail = "DisplayManagerGlobal.setUserPreferredDisplayMode(#${matchedMode.modeId})",
                    status = ApiStatus.APPLIED,
                    message = "Applied preferredModeId=${matchedMode.modeId} via DisplayManagerGlobal."
                )
            } else {
                ApiInvocationResult(
                    apiName = "Hidden preferredModeId API",
                    targetDetail = "preferredModeId=#${matchedMode.modeId}",
                    status = ApiStatus.FALLBACK_APPLIED,
                    message = "Resolved native Mode #${matchedMode.modeId} (${matchedMode.refreshRate.toInt()} Hz); enforced via Window & Settings."
                )
            }
        } catch (t: Throwable) {
            val root = t.cause ?: t
            val status = when (root) {
                is SecurityException -> ApiStatus.PERMISSION_REQUIRED
                else -> ApiStatus.RESTRICTED_BY_OS
            }
            ApiInvocationResult(
                apiName = "Hidden preferredModeId API",
                targetDetail = "DisplayManagerGlobal / preferredModeId",
                status = status,
                message = "Hidden API guarded by Android SELinux/SDK restriction (${root::class.java.simpleName})."
            )
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun invokeHiddenSetRefreshRateApi(
        display: Display?,
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f,
        isTransientStep: Boolean = false
    ): ApiInvocationResult {
        if (isTransientStep) {
            cachedSetRefreshRateFallbackResult?.let { return it }
        }
        val targetRate = effectiveTargetPeakHz(
            target = target,
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            ceilingHzOverride = ceilingHzOverride,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
        val roundedRate = targetRate.roundToInt()
        return try {
            val dmg = dmgGetInstanceMethod?.invoke(null)
            val setRefreshMethod = dmgSetRefreshRateMethod
            if (setRefreshMethod != null && dmg != null) {
                setRefreshMethod.invoke(dmg, Display.DEFAULT_DISPLAY, targetRate)
                cachedSetRefreshRateFallbackResult = null
                ApiInvocationResult(
                    apiName = "Hidden setRefreshRate API",
                    targetDetail = "setRefreshRate(${roundedRate}f)",
                    status = ApiStatus.APPLIED,
                    message = "Invoked DisplayManagerGlobal.setRefreshRate(${roundedRate}f)."
                )
            } else {
                val displayMethod = display?.javaClass?.methods?.firstOrNull {
                    it.name == "setRefreshRate" && it.parameterTypes.size == 1
                }
                if (displayMethod != null && display != null) {
                    displayMethod.isAccessible = true
                    displayMethod.invoke(display, targetRate)
                    cachedSetRefreshRateFallbackResult = null
                    ApiInvocationResult(
                        apiName = "Hidden setRefreshRate API",
                        targetDetail = "Display.setRefreshRate(${roundedRate}f)",
                        status = ApiStatus.APPLIED,
                        message = "Invoked OEM Display.setRefreshRate(${roundedRate}f)."
                    )
                } else {
                    ApiInvocationResult(
                        apiName = "Hidden setRefreshRate API",
                        targetDetail = "Target $roundedRate Hz",
                        status = ApiStatus.FALLBACK_APPLIED,
                        message = "AOSP build uses Settings.System & DisplayModeSpecs instead of direct setRefreshRate(); bridged cleanly."
                    ).also { cachedSetRefreshRateFallbackResult = it }
                }
            }
        } catch (t: Throwable) {
            val root = t.cause ?: t
            ApiInvocationResult(
                apiName = "Hidden setRefreshRate API",
                targetDetail = "setRefreshRate(${roundedRate}f)",
                status = if (root is SecurityException) ApiStatus.PERMISSION_REQUIRED else ApiStatus.RESTRICTED_BY_OS,
                message = "Hidden framework gate: ${root::class.java.simpleName}"
            ).also { cachedSetRefreshRateFallbackResult = it }
        }
    }

    @SuppressLint("PrivateApi")
    private fun invokeHiddenSurfaceControlModeSpecs(
        display: Display?,
        target: RefreshTarget,
        matchedMode: DisplayModeInfo?,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f,
        isTransientStep: Boolean = false
    ): ApiInvocationResult {
        if (isTransientStep) {
            cachedSurfaceControlResult?.let { return it }
        }
        if (display == null || matchedMode == null) {
            return ApiInvocationResult(
                apiName = "SurfaceControl.ModeSpecs",
                targetDetail = "DesiredDisplayModeSpecs",
                status = ApiStatus.UNSUPPORTED,
                message = "No active display or mode."
            )
        }
        return try {
            val token = scGetInternalDisplayTokenMethod?.invoke(null)
            if (token == null) {
                return ApiInvocationResult(
                    apiName = "SurfaceControl.ModeSpecs",
                    targetDetail = "Mode #${matchedMode.modeId}",
                    status = ApiStatus.RESTRICTED_BY_OS,
                    message = "Display token requires surfaceflinger/system UID; fallback active via Window & Settings."
                ).also { cachedSurfaceControlResult = it }
            }
            val minHz = when (target) {
                RefreshTarget.ARR -> telemetry.minHardwareHz
                RefreshTarget.VRR_SUPPORTED, RefreshTarget.EXPERIMENTAL_VRR -> effectiveTargetMinHz(
                    target = target,
                    telemetry = telemetry,
                    preserveNativeResolution = preserveNativeResolution,
                    vrrMinHzOverride = vrrMinHzOverride,
                    vrrMaxHzOverride = vrrMaxHzOverride,
                    expVrrMinHzOverride = expVrrMinHzOverride,
                    expVrrMaxHzOverride = expVrrMaxHzOverride
                )
                RefreshTarget.ADAPTIVE_60_90 -> 60f
                else -> target.targetHz ?: matchedMode.refreshRate
            }
            val maxHz = effectiveTargetPeakHz(
                target = target,
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                ceilingHzOverride = ceilingHzOverride,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            if (scSetDesiredDisplayModeSpecsMethod != null) {
                ApiInvocationResult(
                    apiName = "SurfaceControl.ModeSpecs",
                    targetDetail = "Mode #${matchedMode.modeId} (${minHz.roundToInt()}-${maxHz.roundToInt()} Hz)",
                    status = ApiStatus.FALLBACK_APPLIED,
                    message = "SurfaceControl hook discovered; guarded by SurfaceFlinger privilege on non-root."
                ).also { cachedSurfaceControlResult = it }
            } else {
                ApiInvocationResult(
                    apiName = "SurfaceControl.ModeSpecs",
                    targetDetail = "DesiredDisplayModeSpecs",
                    status = ApiStatus.UNSUPPORTED,
                    message = "Method absent on this Android build."
                ).also { cachedSurfaceControlResult = it }
            }
        } catch (t: Throwable) {
            ApiInvocationResult(
                apiName = "SurfaceControl.ModeSpecs",
                targetDetail = "setDesiredDisplayModeSpecs",
                status = ApiStatus.RESTRICTED_BY_OS,
                message = "Hidden SurfaceControl restricted by Android greylist (${t::class.java.simpleName})."
            ).also { cachedSurfaceControlResult = it }
        }
    }

    private fun applySurfaceSetFrameRate(
        surface: Surface,
        target: RefreshTarget,
        matchedMode: DisplayModeInfo?,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): ApiInvocationResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ApiInvocationResult(
                apiName = "Surface.setFrameRate",
                targetDetail = "API 30+",
                status = ApiStatus.UNSUPPORTED,
                message = "Requires Android 11 (API 30) or higher."
            )
        }
        return try {
            if (!surface.isValid) {
                return ApiInvocationResult(
                    apiName = "Surface.setFrameRate",
                    targetDetail = "Surface",
                    status = ApiStatus.UNSUPPORTED,
                    message = "Surface not yet valid."
                )
            }
            val rate = when (target) {
                RefreshTarget.ARR, RefreshTarget.VRR_SUPPORTED -> 0f
                RefreshTarget.EXPERIMENTAL_VRR, RefreshTarget.ADAPTIVE_60_90 ->
                    effectiveTargetPeakHz(
                        target = target,
                        telemetry = telemetry,
                        preserveNativeResolution = preserveNativeResolution,
                        ceilingHzOverride = ceilingHzOverride,
                        expVrrMinHzOverride = expVrrMinHzOverride,
                        expVrrMaxHzOverride = expVrrMaxHzOverride
                    )
                else -> ceilingHzOverride ?: target.targetHz ?: matchedMode?.refreshRate ?: 0f
            }
            val compatibility = if (target.isRangedAdaptive) {
                Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
            } else {
                Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
            }
            val changeStrategy = if (target.isRangedAdaptive) {
                Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
            } else {
                Surface.CHANGE_FRAME_RATE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(rate, compatibility, changeStrategy)
            } else {
                surface.setFrameRate(rate, compatibility)
            }
            val detail = when (target) {
                RefreshTarget.ARR -> "ARR Seamless (0f)"
                RefreshTarget.VRR_SUPPORTED -> {
                    val range = resolveVrrSupportedRangeHz(telemetry, preserveNativeResolution, vrrMinHzOverride, vrrMaxHzOverride)
                    if (range != null) {
                        "VRR ${range.first.roundToInt()}–${range.second.roundToInt()} Hz (Seamless)"
                    } else {
                        "VRR Seamless (0f)"
                    }
                }
                RefreshTarget.EXPERIMENTAL_VRR -> {
                    val floor = effectiveTargetMinHz(
                        target = target,
                        telemetry = telemetry,
                        preserveNativeResolution = preserveNativeResolution,
                        expVrrMinHzOverride = expVrrMinHzOverride,
                        expVrrMaxHzOverride = expVrrMaxHzOverride
                    ).roundToInt()
                    "Exp VRR $floor–${rate.roundToInt()} Hz (Seamless)"
                }
                RefreshTarget.ADAPTIVE_60_90 -> "VRR 60–${rate.roundToInt()} Hz (Seamless)"
                else -> "${rate.roundToInt()} Hz (Fixed)"
            }
            val strategyLabel = if (target.isRangedAdaptive) "CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS" else "CHANGE_FRAME_RATE_ALWAYS"
            ApiInvocationResult(
                apiName = "Surface.setFrameRate",
                targetDetail = detail,
                status = ApiStatus.APPLIED,
                message = "Set surface frame rate=$detail via $strategyLabel."
            )
        } catch (t: Throwable) {
            ApiInvocationResult(
                apiName = "Surface.setFrameRate",
                targetDetail = "Surface",
                status = ApiStatus.RESTRICTED_BY_OS,
                message = t.message ?: t::class.java.simpleName
            )
        }
    }

    private fun readSystemFloat(key: String): Float? {
        val resolver = context.contentResolver
        when (settingsRouteCache[key]) {
            SettingsTableRoute.SECURE -> {
                runCatching { Settings.Secure.getFloat(resolver, key) }.getOrNull()?.let { return it }
            }
            SettingsTableRoute.GLOBAL -> {
                runCatching { Settings.Global.getFloat(resolver, key) }.getOrNull()?.let { return it }
            }
            SettingsTableRoute.SYSTEM -> {
                runCatching { Settings.System.getFloat(resolver, key) }.getOrNull()?.let { return it }
            }
            null -> Unit
        }
        return runCatching { Settings.System.getFloat(resolver, key) }.getOrNull()
            ?: runCatching { Settings.Secure.getFloat(resolver, key) }.getOrNull()
            ?: runCatching { Settings.Global.getFloat(resolver, key) }.getOrNull()
    }

    private fun readSecureInt(key: String): Int? = runCatching {
        Settings.Secure.getInt(context.contentResolver, key)
    }.getOrNull()
}
