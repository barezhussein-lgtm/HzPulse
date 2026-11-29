package com.example.ui.controllers

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import android.view.Window
import com.example.data.PreferencesRepository
import com.example.display.AutomationPolicyEngine
import com.example.display.DisplayCapabilitiesScanner
import com.example.display.DisplayModeResolver
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryHistoryRepository
import com.example.model.AppPreferences
import com.example.model.DisplayTelemetry
import com.example.model.ExperimentalVrrPhase
import com.example.model.ExperimentalVrrSlideSpeed
import com.example.model.MotionAdaptivePhase
import com.example.model.MotionAdaptiveUiState
import com.example.model.OverrideReport
import com.example.model.RefreshTarget
import com.example.model.VrrPreset
import com.example.service.DisplayMonitorService
import com.example.service.MotionAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

class MotionVrrController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefsRepo: PreferencesRepository,
    private val apiBridge: HiddenDisplayApiBridge,
    private val telemetryHistoryRepo: TelemetryHistoryRepository,
    private val hardware: TelemetryHardwareCoordinator,
    private val onStatusBanner: (String) -> Unit
) {
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val _lastReport = MutableStateFlow<OverrideReport?>(null)
    val lastReport: StateFlow<OverrideReport?> = _lastReport.asStateFlow()

    private var motionIdleJob: Job? = null
    private var activeOverrideJob: Job? = null
    private var lastMotionWindowRef: WeakReference<Window>? = null
    private var lastMotionSurfaceRef: WeakReference<Surface>? = null
    private var isAppInForeground = false
    private var lastUiMotionPulseMs = 0L
    @Volatile
    private var lastMotionElapsedMs = 0L
    @Volatile
    private var scheduledIdleTimeoutMs = 0L

    fun currentWindow(): Window? = lastMotionWindowRef?.get()
    fun currentSurface(): Surface? = lastMotionSurfaceRef?.get()

    fun updateMotionTargetRefs(window: Window?, surface: Surface?) {
        if (window != null && lastMotionWindowRef?.get() !== window) {
            lastMotionWindowRef = WeakReference(window)
        }
        if (surface != null && lastMotionSurfaceRef?.get() !== surface) {
            lastMotionSurfaceRef = WeakReference(surface)
        }
    }

    fun cancelMotionIdleJob() {
        motionIdleJob?.cancel()
    }

    fun cancelActiveOverrideJob() {
        activeOverrideJob?.cancel()
    }

    fun onInitialSync(prefs: AppPreferences) {
        if (prefs.motionAdaptiveEnabled || prefs.target.isMotionDriven) {
            if (MotionAccessibilityService.isConnected.value) {
                DisplayMonitorService.onCrossAppMotionPulse(appContext)
            } else if (isAppInForeground) {
                scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
            }
        }
    }

    fun onAccessibilityConnectionChanged(connected: Boolean) {
        val prefs = prefsRepo.currentSnapshot
        val activeTarget = resolveEffectiveMotionTarget(prefs) ?: return
        if (connected) {
            motionIdleJob?.cancel()
            DisplayMonitorService.onCrossAppMotionPulse(appContext)
        } else if (!isAppInForeground) {
            val needsWake = when (activeTarget) {
                RefreshTarget.EXPERIMENTAL_VRR ->
                    DisplayMonitorService.experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK
                RefreshTarget.ADAPTIVE_60_90 ->
                    DisplayMonitorService.motionPhase.value == MotionAdaptivePhase.STATIC_60
                else -> false
            }
            if (needsWake) {
                scope.launch {
                    restoreActiveMotionCeiling(prefs, activeTarget, "CrossAppListenerDisconnected")
                }
            }
        }
    }

    fun setMotionAdaptiveEnabled(
        enabled: Boolean,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)

        if (enabled && hardware.isTargetLockedByPanel(RefreshTarget.ADAPTIVE_60_90)) {
            onStatusBanner("${RefreshTarget.ADAPTIVE_60_90.label} is locked — not supported by this screen panel")
            return
        }

        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            if (enabled) {
                val prefs = prefsRepo.setTargetAndMotionAdaptive(RefreshTarget.ADAPTIVE_60_90, true)
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)

                val report = apiBridge.applyRefreshOverrideAsync(
                    target = RefreshTarget.ADAPTIVE_60_90,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    window = window ?: lastMotionWindowRef?.get(),
                    surface = surface ?: lastMotionSurfaceRef?.get(),
                    sourceLabel = "MotionAdaptive:Enable",
                    ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz
                )
                _lastReport.value = report
                val freshTelemetry = syncTelemetryAndNotifyService(prefs)
                if (MotionAccessibilityService.isConnected.value) {
                    DisplayMonitorService.onCrossAppMotionPulse(appContext)
                } else if (isAppInForeground) {
                    scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
                }
                val ceilingHz = HiddenDisplayApiBridge.resolveMotion90CeilingHz(
                    freshTelemetry,
                    prefs.preserveNativeResolution
                ).roundToInt()
                onStatusBanner("Motion Adaptive enabled ($ceilingHz Hz motion ↔ 60 Hz idle)")
            } else {
                motionIdleJob?.cancel()
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                val currentPrefs = prefsRepo.getSnapshot()
                val nextTarget = if (currentPrefs.target == RefreshTarget.ADAPTIVE_60_90) {
                    val nonMotionAvailability = hardware.targetAvailabilityFlow.value
                        .asMap()
                        .filterKeys { it != RefreshTarget.ADAPTIVE_60_90 }
                    DisplayModeResolver.resolveFallbackSupportedTarget(nonMotionAvailability)
                } else {
                    currentPrefs.target
                }
                val prefs = prefsRepo.setTargetAndMotionAdaptive(nextTarget, false)

                val report = apiBridge.applyRefreshOverrideAsync(
                    target = prefs.target,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    window = window ?: lastMotionWindowRef?.get(),
                    surface = surface ?: lastMotionSurfaceRef?.get(),
                    sourceLabel = "MotionAdaptive:Disable"
                )
                _lastReport.value = report
                syncTelemetryAndNotifyService(prefs)
                onStatusBanner("Motion Adaptive disabled (${prefs.target.label} active)")
            }
        }
    }

    fun setMotionIdleTimeoutMs(timeoutMs: Long) {
        val normalized = MotionAdaptiveUiState.normalizeIdleTimeoutMs(timeoutMs)
        scope.launch {
            val prefs = prefsRepo.setMotionIdleTimeoutMs(normalized)
            if (prefs.motionAdaptiveEnabled || prefs.target.isMotionDriven) {
                if (MotionAccessibilityService.isConnected.value) {
                    DisplayMonitorService.onCrossAppMotionPulse(appContext)
                } else if (isAppInForeground) {
                    scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
                }
                onStatusBanner(
                    "Idle step-down delay set to ${MotionAdaptiveUiState.formatIdleTimeout(prefs.motionIdleTimeoutMs)}"
                )
            }
        }
    }

    fun onAppForegroundChanged(
        inForeground: Boolean,
        window: Window? = null,
        surface: Surface? = null
    ) {
        isAppInForeground = inForeground
        if (window != null) lastMotionWindowRef = WeakReference(window)
        if (surface != null) lastMotionSurfaceRef = WeakReference(surface)

        val prefs = prefsRepo.currentSnapshot
        val activeTarget = resolveEffectiveMotionTarget(prefs) ?: return

        if (MotionAccessibilityService.isConnected.value) {
            motionIdleJob?.cancel()
            if (inForeground) {
                DisplayMonitorService.onCrossAppMotionPulse(appContext)
            }
        } else {
            if (inForeground) {
                onUserMotionDetected(window = window, surface = surface)
            } else {
                motionIdleJob?.cancel()
                val screenInteractive = powerManager?.isInteractive != false
                val needsWake = when (activeTarget) {
                    RefreshTarget.EXPERIMENTAL_VRR ->
                        DisplayMonitorService.experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK
                    RefreshTarget.ADAPTIVE_60_90 ->
                        DisplayMonitorService.motionPhase.value != MotionAdaptivePhase.MOTION_90
                    else -> false
                }
                if (screenInteractive && needsWake) {
                    activeOverrideJob?.cancel()
                    activeOverrideJob = scope.launch {
                        restoreActiveMotionCeiling(prefs, activeTarget, "ForegroundExit")
                    }
                }
            }
        }
    }

    private fun resolveEffectiveMotionTarget(prefs: AppPreferences): RefreshTarget? {
        val decision = DisplayMonitorService.activeAutomationDecision.value
        val effectiveTarget = if (decision.isOverrideActive) decision.effectiveTarget else prefs.target
        return when {
            effectiveTarget == RefreshTarget.EXPERIMENTAL_VRR -> RefreshTarget.EXPERIMENTAL_VRR
            effectiveTarget == RefreshTarget.ADAPTIVE_60_90 &&
                (decision.isOverrideActive || prefs.motionAdaptiveEnabled) -> RefreshTarget.ADAPTIVE_60_90
            else -> null
        }
    }

    fun onUserMotionDetected(
        window: Window? = null,
        surface: Surface? = null
    ) {
        val prefs = prefsRepo.currentSnapshot
        val activeTarget = resolveEffectiveMotionTarget(prefs) ?: return

        val now = SystemClock.elapsedRealtime()
        val isReducedRate = when (activeTarget) {
            RefreshTarget.EXPERIMENTAL_VRR ->
                DisplayMonitorService.experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK
            else ->
                DisplayMonitorService.motionPhase.value == MotionAdaptivePhase.STATIC_60
        }
        val pulseThrottleMs = MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(
            idleTimeoutMs = prefs.motionIdleTimeoutMs,
            maxThrottleMs = 650L
        )
        if (!isReducedRate && now - lastUiMotionPulseMs < pulseThrottleMs) {
            return
        }

        updateMotionTargetRefs(window, surface)

        if (MotionAccessibilityService.isConnected.value) {
            motionIdleJob?.cancel()
            lastUiMotionPulseMs = now
            DisplayMonitorService.onCrossAppMotionPulse(appContext)
            return
        }

        if (isReducedRate) {
            lastUiMotionPulseMs = now
            lastMotionElapsedMs = now
            motionIdleJob?.cancel()
            activeOverrideJob?.cancel()
            activeOverrideJob = scope.launch {
                restoreActiveMotionCeiling(prefs, activeTarget, "MotionWake")
            }
            if (isAppInForeground) {
                scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
            }
        } else if (isAppInForeground) {
            lastUiMotionPulseMs = now
            lastMotionElapsedMs = now
            // Extend existing idle timer deadline in O(1) without cancelling/relaunching a coroutine mid-scroll
            if (motionIdleJob?.isActive != true || scheduledIdleTimeoutMs != prefs.motionIdleTimeoutMs) {
                scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
            }
        }
    }

    private suspend fun restoreActiveMotionCeiling(
        prefs: AppPreferences,
        target: RefreshTarget,
        sourceLabel: String
    ) {
        DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
        val ceilingOverride = if (target == RefreshTarget.EXPERIMENTAL_VRR) {
            DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)
            null
        } else {
            MotionAdaptivePhase.MOTION_90.ceilingHz
        }
        val report = apiBridge.applyRefreshOverrideAsync(
            target = target,
            preserveNativeResolution = prefs.preserveNativeResolution,
            window = lastMotionWindowRef?.get(),
            surface = lastMotionSurfaceRef?.get(),
            sourceLabel = sourceLabel,
            ceilingHzOverride = ceilingOverride,
            expVrrMinHzOverride = prefs.expVrrMinHzOverride,
            expVrrMaxHzOverride = prefs.expVrrMaxHzOverride,
            isTransientStep = true
        )
        _lastReport.value = report
        if (sourceLabel == "MotionWake") {
            // Avoid synchronous Binder telemetry collection + Compose recomposition on frame 1 of a scroll fling;
            // DisplayManager.DisplayListener delivers the settled panel Hz cleanly.
            DisplayMonitorService.notifyExternalOverrideApplied(
                context = appContext,
                prefs = prefs,
                telemetry = hardware.telemetry.value,
                isTransientStep = true
            )
        } else {
            syncTelemetryAndNotifyService(prefs, isTransientStep = true)
        }
    }

    private fun scheduleIdleStepDownTimer(timeoutMs: Long) {
        motionIdleJob?.cancel()
        if (!isAppInForeground || MotionAccessibilityService.isConnected.value) return
        lastMotionElapsedMs = SystemClock.elapsedRealtime()
        scheduledIdleTimeoutMs = timeoutMs
        motionIdleJob = scope.launch {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - lastMotionElapsedMs
                val remaining = timeoutMs - elapsed
                if (remaining <= 0L) break
                delay(remaining)
            }
            val prefs = prefsRepo.currentSnapshot
            val activeTarget = resolveEffectiveMotionTarget(prefs) ?: return@launch
            if (!isAppInForeground || MotionAccessibilityService.isConnected.value) {
                return@launch
            }
            if (powerManager?.isInteractive == false) return@launch

            if (activeTarget == RefreshTarget.EXPERIMENTAL_VRR) {
                val ladder = HiddenDisplayApiBridge.resolveExperimentalVrrLadder(
                    telemetry = hardware.telemetry.value,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    minHzOverride = prefs.expVrrMinHzOverride,
                    maxHzOverride = prefs.expVrrMaxHzOverride
                )
                val floorHz = ladder.lastOrNull() ?: 60
                val stepDelayMs = prefs.expVrrSlideStepMs
                val slideSteps = if (stepDelayMs <= 0L) {
                    listOf(floorHz)
                } else {
                    ladder.drop(1).ifEmpty { listOf(floorHz) }
                }
                for ((index, stepHz) in slideSteps.withIndex()) {
                    if (!isAppInForeground || powerManager?.isInteractive == false) return@launch
                    val isFinalStatic = index == slideSteps.lastIndex || stepHz <= floorHz
                    val phase = if (isFinalStatic) ExperimentalVrrPhase.STATIC_60 else ExperimentalVrrPhase.SLIDING
                    DisplayMonitorService.setSharedExperimentalVrrState(phase, stepHz.toFloat())
                    if (isFinalStatic) {
                        DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.STATIC_60)
                    }
                    val report = apiBridge.applyRefreshOverrideAsync(
                        target = RefreshTarget.EXPERIMENTAL_VRR,
                        preserveNativeResolution = prefs.preserveNativeResolution,
                        window = lastMotionWindowRef?.get(),
                        surface = lastMotionSurfaceRef?.get(),
                        sourceLabel = if (isFinalStatic) "ExpVrrStatic(${stepHz}Hz)" else "ExpVrrSlide(${stepHz}Hz)",
                        ceilingHzOverride = stepHz.toFloat(),
                        expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                        expVrrMaxHzOverride = prefs.expVrrMaxHzOverride,
                        isTransientStep = true
                    )
                    _lastReport.value = report
                    syncTelemetryAndNotifyService(
                        prefs = prefs,
                        isTransientStep = true,
                        skipHistorySample = !isFinalStatic
                    )
                    if (!isFinalStatic && stepDelayMs > 0L) {
                        delay(stepDelayMs)
                    }
                }
            } else if (DisplayMonitorService.motionPhase.value != MotionAdaptivePhase.STATIC_60) {
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.STATIC_60)
                val report = apiBridge.applyRefreshOverrideAsync(
                    target = RefreshTarget.ADAPTIVE_60_90,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    window = lastMotionWindowRef?.get(),
                    surface = lastMotionSurfaceRef?.get(),
                    sourceLabel = "MotionIdle(${timeoutMs}ms)",
                    ceilingHzOverride = MotionAdaptivePhase.STATIC_60.ceilingHz,
                    isTransientStep = true
                )
                _lastReport.value = report
                syncTelemetryAndNotifyService(prefs, isTransientStep = true)
            }
        }
    }

    fun applyTarget(
        target: RefreshTarget,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)

        if (hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }

        if (target == RefreshTarget.ADAPTIVE_60_90) {
            setMotionAdaptiveEnabled(enabled = true, window = window, surface = surface)
            return
        }

        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            motionIdleJob?.cancel()
            DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
            DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)

            val prefs = if (target == RefreshTarget.EXPERIMENTAL_VRR) {
                prefsRepo.setTargetAndMotionAdaptive(RefreshTarget.EXPERIMENTAL_VRR, true)
            } else {
                val currentPrefs = prefsRepo.getSnapshot()
                if (currentPrefs.motionAdaptiveEnabled) {
                    prefsRepo.setTargetAndMotionAdaptive(target, false)
                } else {
                    prefsRepo.setTarget(target)
                }
            }

            val prevDecision = DisplayMonitorService.activeAutomationDecision.value
            val resolvedDecision = AutomationPolicyEngine.resolve(
                globalTarget = prefs.target,
                automation = prefs.automation,
                powerContext = DisplayMonitorService.powerContext.value,
                foregroundPackage = MotionAccessibilityService.foregroundPackage.value,
                prevThermalLatched = prevDecision.thermalLatched,
                prevLowBatteryLatched = prevDecision.lowBatteryLatched,
                hardwareAvailability = hardware.targetAvailabilityFlow.value.asMap()
            )
            DisplayMonitorService.updateExternalDecision(resolvedDecision)
            val effectiveTarget = resolvedDecision.effectiveTarget

            val report = apiBridge.applyRefreshOverrideAsync(
                target = effectiveTarget,
                preserveNativeResolution = prefs.preserveNativeResolution,
                window = window ?: lastMotionWindowRef?.get(),
                surface = surface ?: lastMotionSurfaceRef?.get(),
                sourceLabel = if (resolvedDecision.isOverrideActive) "Auto:${resolvedDecision.source.badge}" else "Dashboard",
                vrrMinHzOverride = prefs.vrrMinHzOverride,
                vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                vrrPowerBalanced = prefs.vrrPowerBalanced,
                expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
            )
            _lastReport.value = report
            val freshTelemetry = syncTelemetryAndNotifyService(prefs)

            if (effectiveTarget == RefreshTarget.EXPERIMENTAL_VRR) {
                if (MotionAccessibilityService.isConnected.value) {
                    DisplayMonitorService.onCrossAppMotionPulse(appContext)
                } else if (isAppInForeground) {
                    scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
                }
            }

            if (resolvedDecision.isOverrideActive) {
                onStatusBanner(
                    "Global baseline saved (${target.label}) • ${resolvedDecision.source.label} active (${effectiveTarget.shortLabel})"
                )
                return@launch
            }

            val modeDesc = when (effectiveTarget) {
                RefreshTarget.VRR_SUPPORTED -> {
                    val range = HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
                        telemetry = freshTelemetry,
                        preserveNativeResolution = prefs.preserveNativeResolution,
                        vrrMinHzOverride = prefs.vrrMinHzOverride,
                        vrrMaxHzOverride = prefs.vrrMaxHzOverride
                    )
                    if (range != null) {
                        "${range.first.roundToInt()}–${range.second.roundToInt()} Hz"
                    } else {
                        report.matchedModeId?.let { "Mode #$it" } ?: "VRR policy"
                    }
                }
                RefreshTarget.EXPERIMENTAL_VRR -> {
                    val ladder = HiddenDisplayApiBridge.resolveExperimentalVrrLadder(
                        telemetry = freshTelemetry,
                        preserveNativeResolution = prefs.preserveNativeResolution,
                        minHzOverride = prefs.expVrrMinHzOverride,
                        maxHzOverride = prefs.expVrrMaxHzOverride
                    )
                    if (ladder.isNotEmpty()) "${ladder.joinToString("→")} Hz slide" else "Custom VRR slide"
                }
                else -> report.matchedModeId?.let { "Mode #$it" } ?: "System policy"
            }
            onStatusBanner("${effectiveTarget.label} applied ($modeDesc)")
        }
    }

    fun setExperimentalVrrBounds(
        minHzOverride: Float,
        maxHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            val currentPrefs = prefsRepo.getSnapshot()
            val available = HiddenDisplayApiBridge.resolveExperimentalVrrAvailableRates(
                telemetry = hardware.telemetry.value,
                preserveNativeResolution = currentPrefs.preserveNativeResolution
            )
            if (available.size < 2) {
                onStatusBanner("Screen panel requires at least 2 distinct refresh rates for Experimental VRR")
                return@launch
            }
            val panelPeak = available.first().toFloat()
            val panelMin = available.last().toFloat()

            var sanitizedMax = if (maxHzOverride <= 0f || abs(maxHzOverride - panelPeak) <= 1.5f) 0f else maxHzOverride
            val effectiveMax = if (sanitizedMax <= 0f) panelPeak else sanitizedMax
            var sanitizedMin = if (minHzOverride <= 0f) 0f else minHzOverride
            val effectiveMin = if (sanitizedMin <= 0f) panelMin else sanitizedMin

            if (effectiveMin >= effectiveMax) {
                val lowerStep = available.firstOrNull { it < effectiveMax.roundToInt() }
                if (lowerStep != null) {
                    sanitizedMin = lowerStep.toFloat()
                } else {
                    val higherStep = available.lastOrNull { it > effectiveMin.roundToInt() }
                    sanitizedMax = if (higherStep == null || higherStep == available.first()) 0f else higherStep.toFloat()
                }
            }

            var prefs = prefsRepo.setExperimentalVrrBounds(sanitizedMin, sanitizedMax)
            if (currentPrefs.target != RefreshTarget.EXPERIMENTAL_VRR || !currentPrefs.motionAdaptiveEnabled) {
                prefs = prefsRepo.setTargetAndMotionAdaptive(RefreshTarget.EXPERIMENTAL_VRR, true)
            }
            motionIdleJob?.cancel()
            DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
            DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)

            val report = apiBridge.applyRefreshOverrideAsync(
                target = RefreshTarget.EXPERIMENTAL_VRR,
                preserveNativeResolution = prefs.preserveNativeResolution,
                window = window ?: lastMotionWindowRef?.get(),
                surface = surface ?: lastMotionSurfaceRef?.get(),
                sourceLabel = "ExpVrrBounds",
                expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
            )
            _lastReport.value = report
            val freshTelemetry = syncTelemetryAndNotifyService(prefs)
            if (MotionAccessibilityService.isConnected.value) {
                DisplayMonitorService.onCrossAppMotionPulse(appContext)
            } else if (isAppInForeground) {
                scheduleIdleStepDownTimer(prefs.motionIdleTimeoutMs)
            }
            val ladder = HiddenDisplayApiBridge.resolveExperimentalVrrLadder(
                telemetry = freshTelemetry,
                preserveNativeResolution = prefs.preserveNativeResolution,
                minHzOverride = prefs.expVrrMinHzOverride,
                maxHzOverride = prefs.expVrrMaxHzOverride
            )
            val ladderText = if (ladder.isNotEmpty()) "${ladder.joinToString("→")} Hz" else "Updated"
            onStatusBanner("Experimental VRR slide set to $ladderText")
        }
    }

    fun setExperimentalVrrTopHz(
        topHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) {
        val currentMin = prefsRepo.currentSnapshot.expVrrMinHzOverride
        setExperimentalVrrBounds(
            minHzOverride = currentMin,
            maxHzOverride = topHzOverride,
            window = window,
            surface = surface
        )
    }

    fun setExperimentalVrrBottomHz(
        bottomHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) {
        val currentMax = prefsRepo.currentSnapshot.expVrrMaxHzOverride
        setExperimentalVrrBounds(
            minHzOverride = bottomHzOverride,
            maxHzOverride = currentMax,
            window = window,
            surface = surface
        )
    }

    fun setExperimentalVrrSlideStepMs(stepMs: Long) {
        val speed = ExperimentalVrrSlideSpeed.fromStepMs(stepMs)
        scope.launch {
            prefsRepo.setExperimentalVrrSlideStepMs(speed.stepIntervalMs)
            onStatusBanner("Slide speed set to ${speed.label} (${speed.detail})")
        }
    }

    fun selectVrrPreset(
        preset: VrrPreset,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        val profile = hardware.vrrControlStateFlow.value.profile
        if (!profile.isSupported) return
        val (minOverride, maxOverride) = HiddenDisplayApiBridge.resolveVrrPresetBounds(profile, preset)
        applyVrrTuningUpdate(
            minHzOverride = minOverride,
            maxHzOverride = maxOverride,
            window = window,
            surface = surface,
            bannerPrefix = "VRR ${preset.label}"
        )
    }

    fun setVrrMinHzOverride(
        minHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        val current = hardware.vrrControlStateFlow.value.tuning
        val adjustedMax = if (current.maxHzOverride > 0f && minHzOverride > current.maxHzOverride) {
            minHzOverride
        } else {
            current.maxHzOverride
        }
        applyVrrTuningUpdate(
            minHzOverride = minHzOverride,
            maxHzOverride = adjustedMax,
            window = window,
            surface = surface,
            bannerPrefix = "VRR range updated"
        )
    }

    fun setVrrMaxHzOverride(
        maxHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        val current = hardware.vrrControlStateFlow.value.tuning
        val adjustedMin = if (maxHzOverride > 0f && current.minHzOverride > maxHzOverride) {
            maxHzOverride
        } else {
            current.minHzOverride
        }
        applyVrrTuningUpdate(
            minHzOverride = adjustedMin,
            maxHzOverride = maxHzOverride,
            window = window,
            surface = surface,
            bannerPrefix = "VRR range updated"
        )
    }

    fun setVrrTouchBoostEnabled(
        enabled: Boolean,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            val prefs = prefsRepo.setVrrTouchBoostEnabled(enabled)
            if (prefs.target == RefreshTarget.VRR_SUPPORTED) {
                val report = apiBridge.applyRefreshOverrideAsync(
                    target = RefreshTarget.VRR_SUPPORTED,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    window = window ?: lastMotionWindowRef?.get(),
                    surface = surface ?: lastMotionSurfaceRef?.get(),
                    sourceLabel = "VrrTouchBoost",
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                    vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                    vrrPowerBalanced = prefs.vrrPowerBalanced,
                    skipRedundantSystemWrites = true
                )
                _lastReport.value = report
                syncTelemetryAndNotifyService(prefs)
            }
            onStatusBanner(if (enabled) "VRR touch boost enabled" else "VRR touch boost disabled")
        }
    }

    fun setVrrPowerBalanced(
        enabled: Boolean,
        window: Window? = null,
        surface: Surface? = null
    ) {
        updateMotionTargetRefs(window, surface)
        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            val prefs = prefsRepo.setVrrPowerBalanced(enabled)
            if (prefs.target == RefreshTarget.VRR_SUPPORTED) {
                val report = apiBridge.applyRefreshOverrideAsync(
                    target = RefreshTarget.VRR_SUPPORTED,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    window = window ?: lastMotionWindowRef?.get(),
                    surface = surface ?: lastMotionSurfaceRef?.get(),
                    sourceLabel = "VrrPowerBalance",
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                    vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                    vrrPowerBalanced = prefs.vrrPowerBalanced,
                    skipRedundantSystemWrites = true
                )
                _lastReport.value = report
                syncTelemetryAndNotifyService(prefs)
            }
            onStatusBanner(
                if (enabled) "ARR power-balanced scaling enabled" else "ARR power-balanced scaling disabled"
            )
        }
    }

    private fun applyVrrTuningUpdate(
        minHzOverride: Float,
        maxHzOverride: Float,
        window: Window?,
        surface: Surface?,
        bannerPrefix: String
    ) {
        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            var prefs = prefsRepo.setVrrBounds(minHzOverride, maxHzOverride)
            if (prefs.target != RefreshTarget.VRR_SUPPORTED || prefs.motionAdaptiveEnabled) {
                motionIdleJob?.cancel()
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                prefs = prefsRepo.setTargetAndMotionAdaptive(RefreshTarget.VRR_SUPPORTED, false)
            }

            val report = apiBridge.applyRefreshOverrideAsync(
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = prefs.preserveNativeResolution,
                window = window ?: lastMotionWindowRef?.get(),
                surface = surface ?: lastMotionSurfaceRef?.get(),
                sourceLabel = "VrrTuning",
                vrrMinHzOverride = prefs.vrrMinHzOverride,
                vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                vrrPowerBalanced = prefs.vrrPowerBalanced
            )
            _lastReport.value = report
            val freshTelemetry = syncTelemetryAndNotifyService(prefs)
            val range = HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
                telemetry = freshTelemetry,
                preserveNativeResolution = prefs.preserveNativeResolution,
                vrrMinHzOverride = prefs.vrrMinHzOverride,
                vrrMaxHzOverride = prefs.vrrMaxHzOverride
            )
            val rangeDesc = range?.let { "${it.first.roundToInt()}–${it.second.roundToInt()} Hz" } ?: "Auto"
            onStatusBanner("$bannerPrefix ($rangeDesc)")
        }
    }

    fun setPreserveNativeResolution(enabled: Boolean) {
        activeOverrideJob?.cancel()
        activeOverrideJob = scope.launch {
            val currentPrefs = prefsRepo.setPreserveNativeResolution(enabled)
            val freshTelemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry() }
            val updatedAvailability = HiddenDisplayApiBridge.computeTargetAvailability(
                telemetry = freshTelemetry,
                preserveNativeResolution = enabled,
                vrrMinHzOverride = currentPrefs.vrrMinHzOverride,
                vrrMaxHzOverride = currentPrefs.vrrMaxHzOverride,
                expVrrMinHzOverride = currentPrefs.expVrrMinHzOverride,
                expVrrMaxHzOverride = currentPrefs.expVrrMaxHzOverride
            )
            hardware.updateScanReport(
                DisplayCapabilitiesScanner.scanFromTelemetry(
                    telemetry = freshTelemetry,
                    preserveNativeResolution = enabled
                )
            )
            var effectivePrefs = currentPrefs
            var fallbackNotice: String? = null
            if (updatedAvailability[currentPrefs.target]?.isHardwareSupported == false) {
                val fallback = DisplayModeResolver.resolveFallbackSupportedTarget(updatedAvailability)
                motionIdleJob?.cancel()
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)
                effectivePrefs = prefsRepo.setTargetAndMotionAdaptive(fallback, fallback.isMotionDriven)
                fallbackNotice = "${currentPrefs.target.label} requires non-native resolution; switched to ${fallback.label}"
            }

            val ceilingOverride = when (effectivePrefs.target) {
                RefreshTarget.ADAPTIVE_60_90 -> DisplayMonitorService.motionPhase.value.ceilingHz
                RefreshTarget.EXPERIMENTAL_VRR -> DisplayMonitorService.experimentalVrrCeilingHz.value
                else -> null
            }
            _lastReport.value = apiBridge.applyRefreshOverrideAsync(
                target = effectivePrefs.target,
                preserveNativeResolution = enabled,
                sourceLabel = "ResolutionToggle",
                ceilingHzOverride = ceilingOverride,
                vrrMinHzOverride = effectivePrefs.vrrMinHzOverride,
                vrrMaxHzOverride = effectivePrefs.vrrMaxHzOverride,
                vrrTouchBoostEnabled = effectivePrefs.vrrTouchBoostEnabled,
                vrrPowerBalanced = effectivePrefs.vrrPowerBalanced,
                expVrrMinHzOverride = effectivePrefs.expVrrMinHzOverride,
                expVrrMaxHzOverride = effectivePrefs.expVrrMaxHzOverride
            )
            syncTelemetryAndNotifyService(effectivePrefs)
            if (fallbackNotice != null) {
                onStatusBanner(fallbackNotice)
            }
        }
    }

    suspend fun applyOverrideForReset(
        defaults: AppPreferences,
        window: Window?,
        surface: Surface?
    ) {
        _lastReport.value = apiBridge.applyRefreshOverrideAsync(
            target = defaults.target,
            preserveNativeResolution = defaults.preserveNativeResolution,
            window = window ?: lastMotionWindowRef?.get(),
            surface = surface ?: lastMotionSurfaceRef?.get(),
            sourceLabel = "ResetDefaults",
            vrrMinHzOverride = defaults.vrrMinHzOverride,
            vrrMaxHzOverride = defaults.vrrMaxHzOverride,
            expVrrMinHzOverride = defaults.expVrrMinHzOverride,
            expVrrMaxHzOverride = defaults.expVrrMaxHzOverride
        )
        syncTelemetryAndNotifyService(defaults)
    }

    suspend fun syncTelemetryAndNotifyService(
        prefs: AppPreferences,
        isTransientStep: Boolean = false,
        skipHistorySample: Boolean = false
    ): DisplayTelemetry {
        val (telemetry, perms) = withContext(Dispatchers.IO) {
            if (isTransientStep) {
                val prev = hardware.telemetry.value
                val light = apiBridge.collectTelemetry(includeSettings = false).copy(
                    systemPeakSetting = prev.systemPeakSetting,
                    systemMinSetting = prev.systemMinSetting,
                    secureUserRefreshRate = prev.secureUserRefreshRate
                )
                light to null
            } else {
                apiBridge.collectTelemetry() to apiBridge.readPermissionStatus()
            }
        }
        hardware.applyTelemetrySnapshot(
            telemetry = telemetry,
            permissions = perms,
            preserveNativeResolution = prefs.preserveNativeResolution
        )
        if (!skipHistorySample) {
            val cachedPower = DisplayMonitorService.powerContext.value
            withContext(Dispatchers.IO) {
                telemetryHistoryRepo.recordHardwareSample(
                    refreshRateHz = telemetry.activeRefreshRate,
                    target = prefs.target,
                    force = !isTransientStep,
                    cachedPowerContext = cachedPower
                )
            }
        }
        DisplayMonitorService.notifyExternalOverrideApplied(
            context = appContext,
            prefs = prefs,
            telemetry = telemetry,
            isTransientStep = isTransientStep
        )
        return telemetry
    }

    fun dispose() {
        motionIdleJob?.cancel()
        activeOverrideJob?.cancel()
    }
}
