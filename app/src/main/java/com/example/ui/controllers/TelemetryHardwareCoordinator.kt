package com.example.ui.controllers

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import com.example.data.PreferencesRepository
import com.example.display.DisplayCapabilitiesScanner
import com.example.display.DisplayModeResolver
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryHistoryRepository
import com.example.model.DisplayModeInfo
import com.example.model.DisplayTelemetry
import com.example.model.HardwareRefreshScanReport
import com.example.model.MotionAdaptivePhase
import com.example.model.PermissionStatus
import com.example.model.RefreshTarget
import com.example.model.TargetAvailabilityState
import com.example.model.VrrControlUiState
import com.example.model.VrrTuningPreferences
import com.example.service.DisplayMonitorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Memoization key for hardware capability computations. Deliberately omits live
 * `activeRefreshRate`, `activeModeId`, and system settings values so routine Hz ticks
 * never trigger redundant target availability, VRR profile, or ladder recomputations.
 */
data class HardwareModesKey(
    val supportedModes: List<DisplayModeInfo>,
    val supportsArr: Boolean,
    val nativeWidth: Int,
    val nativeHeight: Int,
    val peakHardwareHz: Float,
    val minHardwareHz: Float,
    val preserveNativeResolution: Boolean,
    val vrrMinHzOverride: Float,
    val vrrMaxHzOverride: Float,
    val expVrrMinHzOverride: Float,
    val expVrrMaxHzOverride: Float
) {
    companion object {
        fun from(
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean,
            vrrMinHzOverride: Float,
            vrrMaxHzOverride: Float,
            expVrrMinHzOverride: Float,
            expVrrMaxHzOverride: Float
        ): HardwareModesKey = HardwareModesKey(
            supportedModes = telemetry.supportedModes,
            supportsArr = telemetry.supportsArr,
            nativeWidth = telemetry.nativeWidth,
            nativeHeight = telemetry.nativeHeight,
            peakHardwareHz = telemetry.peakHardwareHz,
            minHardwareHz = telemetry.minHardwareHz,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
    }
}

class TelemetryHardwareCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefsRepo: PreferencesRepository,
    private val apiBridge: HiddenDisplayApiBridge,
    private val telemetryHistoryRepo: TelemetryHistoryRepository,
    private val onStatusBanner: (String) -> Unit,
    private val onCancelMotionIdle: () -> Unit
) {
    private val capabilitiesScanner by lazy { DisplayCapabilitiesScanner(appContext) }
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    private val _telemetry = MutableStateFlow(DisplayTelemetry.initialPlaceholder())
    val telemetry: StateFlow<DisplayTelemetry> = _telemetry.asStateFlow()

    private val _permissions = MutableStateFlow(
        PermissionStatus(
            canWriteSettings = false,
            hasWriteSecureSettings = false,
            hasPostNotifications = true
        )
    )
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private val _scanReport = MutableStateFlow(HardwareRefreshScanReport.initialPlaceholder())
    val scanReport: StateFlow<HardwareRefreshScanReport> = _scanReport.asStateFlow()

    private val _isScanningHardware = MutableStateFlow(false)
    val isScanningHardware: StateFlow<Boolean> = _isScanningHardware.asStateFlow()

    private var telemetryRefreshJob: Job? = null

    private val uiDisplayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshTelemetry(debounceMs = 0L)
        override fun onDisplayRemoved(displayId: Int) = refreshTelemetry(debounceMs = 0L)
        override fun onDisplayChanged(displayId: Int) = refreshTelemetry(debounceMs = 350L, lightweight = true)
    }

    val preserveNativeFlow: Flow<Boolean> = prefsRepo.preferencesFlow
        .map { it.preserveNativeResolution }
        .distinctUntilChanged()

    val vrrTuningFlow: Flow<VrrTuningPreferences> = prefsRepo.preferencesFlow
        .map {
            VrrTuningPreferences(
                minHzOverride = it.vrrMinHzOverride,
                maxHzOverride = it.vrrMaxHzOverride,
                touchBoostEnabled = it.vrrTouchBoostEnabled,
                powerSavingsBalanced = it.vrrPowerBalanced
            )
        }
        .distinctUntilChanged()

    val expVrrBoundsFlow: Flow<Pair<Float, Float>> = prefsRepo.preferencesFlow
        .map { it.expVrrMinHzOverride to it.expVrrMaxHzOverride }
        .distinctUntilChanged()

    private val hardwareModesKeyFlow: Flow<HardwareModesKey> = combine(
        _telemetry,
        preserveNativeFlow,
        vrrTuningFlow,
        expVrrBoundsFlow
    ) { telemetry, preserveNative, vrrTuning, (expMin, expMax) ->
        HardwareModesKey.from(
            telemetry = telemetry,
            preserveNativeResolution = preserveNative,
            vrrMinHzOverride = vrrTuning.minHzOverride,
            vrrMaxHzOverride = vrrTuning.maxHzOverride,
            expVrrMinHzOverride = expMin,
            expVrrMaxHzOverride = expMax
        )
    }.distinctUntilChanged()

    val targetAvailabilityFlow: StateFlow<TargetAvailabilityState> = hardwareModesKeyFlow
        .map { key ->
            TargetAvailabilityState(
                HiddenDisplayApiBridge.computeTargetAvailability(
                    telemetry = _telemetry.value,
                    preserveNativeResolution = key.preserveNativeResolution,
                    vrrMinHzOverride = key.vrrMinHzOverride,
                    vrrMaxHzOverride = key.vrrMaxHzOverride,
                    expVrrMinHzOverride = key.expVrrMinHzOverride,
                    expVrrMaxHzOverride = key.expVrrMaxHzOverride
                )
            )
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = TargetAvailabilityState(
                HiddenDisplayApiBridge.computeTargetAvailability(
                    telemetry = _telemetry.value,
                    preserveNativeResolution = true
                )
            )
        )

    private val vrrHardwareProfileFlow = hardwareModesKeyFlow
        .map { key ->
            HiddenDisplayApiBridge.analyzeVrrProfile(
                telemetry = _telemetry.value,
                preserveNativeResolution = key.preserveNativeResolution,
                vrrMinHzOverride = key.vrrMinHzOverride,
                vrrMaxHzOverride = key.vrrMaxHzOverride
            )
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val vrrControlStateFlow: StateFlow<VrrControlUiState> = combine(
        vrrHardwareProfileFlow,
        vrrTuningFlow,
        prefsRepo.preferencesFlow.map { it.target == RefreshTarget.VRR_SUPPORTED }.distinctUntilChanged()
    ) { profile, tuning, isVrrSelected ->
        val preset = HiddenDisplayApiBridge.classifyVrrPreset(profile, tuning)
        VrrControlUiState(
            profile = profile,
            tuning = tuning,
            activePreset = preset,
            isVrrTargetSelected = isVrrSelected
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = VrrControlUiState(
            profile = HiddenDisplayApiBridge.analyzeVrrProfile(_telemetry.value, true)
        )
    )

    val panel90CapabilityFlow: Flow<Pair<Boolean, Int>> = hardwareModesKeyFlow
        .map { Triple(it.supportedModes, it.supportsArr, it.preserveNativeResolution) }
        .distinctUntilChanged()
        .map { (_, _, preserveNative) ->
            val telemetry = _telemetry.value
            val has90 = HiddenDisplayApiBridge.hasNative90HzStep(telemetry, preserveNative)
            val ceilingHz = HiddenDisplayApiBridge.resolveMotion90CeilingHz(telemetry, preserveNative).roundToInt()
            has90 to ceilingHz
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val experimentalVrrRatesAndLadderFlow: Flow<Pair<List<Int>, List<Int>>> = hardwareModesKeyFlow
        .map { key ->
            val telemetry = _telemetry.value
            val available = HiddenDisplayApiBridge.resolveExperimentalVrrAvailableRates(
                telemetry,
                key.preserveNativeResolution
            )
            val ladder = HiddenDisplayApiBridge.resolveExperimentalVrrLadder(
                telemetry = telemetry,
                preserveNativeResolution = key.preserveNativeResolution,
                minHzOverride = key.expVrrMinHzOverride,
                maxHzOverride = key.expVrrMaxHzOverride
            )
            available to ladder
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    fun startListening() {
        displayManager?.registerDisplayListener(uiDisplayListener, Handler(Looper.getMainLooper()))
        refreshTelemetry(debounceMs = 0L)
    }

    fun isTargetLockedByPanel(target: RefreshTarget): Boolean {
        return targetAvailabilityFlow.value[target]?.isHardwareSupported == false
    }

    fun updateScanReport(report: HardwareRefreshScanReport) {
        _scanReport.value = report
    }

    fun applyTelemetrySnapshot(
        telemetry: DisplayTelemetry,
        permissions: PermissionStatus?,
        preserveNativeResolution: Boolean
    ) {
        val prevTelemetry = _telemetry.value
        if (prevTelemetry != telemetry) {
            _telemetry.value = telemetry
        }
        if (permissions != null && _permissions.value != permissions) {
            _permissions.value = permissions
        }
        if (prevTelemetry.supportedModes != telemetry.supportedModes) {
            _scanReport.value = DisplayCapabilitiesScanner.scanFromTelemetry(
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution
            )
        }
    }

    fun scanHardwareRefreshSupport() {
        if (_isScanningHardware.value) return
        scope.launch {
            _isScanningHardware.value = true
            try {
                val preserveNative = prefsRepo.currentSnapshot.preserveNativeResolution
                val (report, telemetry, perms) = withContext(Dispatchers.IO) {
                    val scan = capabilitiesScanner.scan(preserveNative)
                    val tel = apiBridge.collectTelemetry()
                    val perm = apiBridge.readPermissionStatus()
                    Triple(scan, tel, perm)
                }
                _scanReport.value = report
                if (_telemetry.value != telemetry) {
                    _telemetry.value = telemetry
                }
                if (_permissions.value != perms) {
                    _permissions.value = perms
                }
                reconcileTargetWithPanelCapabilities(telemetry)
                val ratesSummary = report.allSupportedRatesHz.joinToString("/") { "${it}Hz" }
                onStatusBanner(
                    "DisplayCapabilitiesScanner: ${ratesSummary.ifBlank { "No rates" }} (${report.discoveredModes.size} modes)"
                )
            } finally {
                _isScanningHardware.value = false
            }
        }
    }

    fun refreshTelemetry(debounceMs: Long = 0L, lightweight: Boolean = false) {
        telemetryRefreshJob?.cancel()
        telemetryRefreshJob = scope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            if (lightweight) {
                val prev = _telemetry.value
                val freshLight = withContext(Dispatchers.IO) {
                    apiBridge.collectTelemetry(includeSettings = false)
                }
                val merged = freshLight.copy(
                    systemPeakSetting = prev.systemPeakSetting,
                    systemMinSetting = prev.systemMinSetting,
                    secureUserRefreshRate = prev.secureUserRefreshRate
                )
                val significantRateChange = abs(prev.activeRefreshRate - merged.activeRefreshRate) >= 0.5f
                if (significantRateChange ||
                    prev.activeModeId != merged.activeModeId ||
                    prev.activeWidth != merged.activeWidth ||
                    prev.activeHeight != merged.activeHeight ||
                    prev.supportedModes != merged.supportedModes
                ) {
                    _telemetry.value = merged
                    if (prev.supportedModes != merged.supportedModes) {
                        val preserveNative = prefsRepo.currentSnapshot.preserveNativeResolution
                        _scanReport.value = withContext(Dispatchers.Default) {
                            DisplayCapabilitiesScanner.scanFromTelemetry(
                                telemetry = merged,
                                preserveNativeResolution = preserveNative
                            )
                        }
                    }
                }
                return@launch
            }

            val (telemetry, perms) = withContext(Dispatchers.IO) {
                apiBridge.collectTelemetry() to apiBridge.readPermissionStatus()
            }
            val prevTelemetry = _telemetry.value
            val currentPrefs = prefsRepo.currentSnapshot
            val preserveNative = currentPrefs.preserveNativeResolution
            if (prevTelemetry != telemetry) {
                _telemetry.value = telemetry
            }
            if (_permissions.value != perms) {
                _permissions.value = perms
            }
            if (prevTelemetry.supportedModes != telemetry.supportedModes) {
                _scanReport.value = withContext(Dispatchers.Default) {
                    DisplayCapabilitiesScanner.scanFromTelemetry(
                        telemetry = telemetry,
                        preserveNativeResolution = preserveNative
                    )
                }
                reconcileTargetWithPanelCapabilities(telemetry)
            }
            val cachedPower = DisplayMonitorService.powerContext.value
            withContext(Dispatchers.IO) {
                telemetryHistoryRepo.recordHardwareSample(
                    refreshRateHz = telemetry.activeRefreshRate,
                    target = prefsRepo.currentSnapshot.target,
                    cachedPowerContext = cachedPower
                )
            }
        }
    }

    suspend fun reconcileTargetWithPanelCapabilities(telemetry: DisplayTelemetry) {
        if (telemetry.supportedModes.isEmpty()) return
        val prefs = prefsRepo.getSnapshot()
        val availability = HiddenDisplayApiBridge.computeTargetAvailability(
            telemetry = telemetry,
            preserveNativeResolution = prefs.preserveNativeResolution,
            vrrMinHzOverride = prefs.vrrMinHzOverride,
            vrrMaxHzOverride = prefs.vrrMaxHzOverride,
            expVrrMinHzOverride = prefs.expVrrMinHzOverride,
            expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
        )
        if (availability[prefs.target]?.isHardwareSupported == false) {
            val fallback = DisplayModeResolver.resolveFallbackSupportedTarget(availability)
            if (fallback != prefs.target) {
                onCancelMotionIdle()
                DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                prefsRepo.setTargetAndMotionAdaptive(fallback, fallback.isMotionDriven)
            }
        }
    }

    fun captureTrendSample(force: Boolean = false) {
        scope.launch {
            val cachedPower = DisplayMonitorService.powerContext.value
            val fresh = withContext(Dispatchers.IO) {
                val tel = apiBridge.collectTelemetry(includeSettings = false)
                telemetryHistoryRepo.recordHardwareSample(
                    refreshRateHz = tel.activeRefreshRate,
                    target = prefsRepo.currentSnapshot.target,
                    minIntervalMs = if (force) 0L else 4_500L,
                    force = force,
                    cachedPowerContext = cachedPower
                )
                tel
            }
            if (_telemetry.value != fresh) {
                _telemetry.value = fresh
            }
        }
    }

    fun clearTrendHistory() {
        telemetryHistoryRepo.clearHistory()
        onStatusBanner("Telemetry trend history cleared")
    }

    fun dispose() {
        telemetryRefreshJob?.cancel()
        displayManager?.unregisterDisplayListener(uiDisplayListener)
    }
}
