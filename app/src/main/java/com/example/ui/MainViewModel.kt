package com.example.ui

import android.app.Application
import android.net.Uri
import android.view.Surface
import android.view.Window
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PreferencesRepository
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryAnalyticsEngine
import com.example.display.TelemetryHistoryRepository
import com.example.display.TelemetryTrendSnapshot
import com.example.display.TrendTimeWindow
import com.example.logging.CrashLogger
import com.example.logging.DiagnosticsManager
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.logging.SystemHealthSnapshot
import com.example.model.AppPreferences
import com.example.model.AutomationDecision
import com.example.model.AutomationPreferences
import com.example.model.DevicePowerContext
import com.example.model.DisplayTelemetry
import com.example.model.ExperimentalVrrUiState
import com.example.model.HardwareRefreshScanReport
import com.example.model.InstalledAppOption
import com.example.model.MotionAdaptivePhase
import com.example.model.MotionAdaptiveUiState
import com.example.model.OverrideReport
import com.example.model.PermissionStatus
import com.example.model.RefreshTarget
import com.example.model.TargetAvailabilityState
import com.example.model.ThemePreference
import com.example.model.VrrControlUiState
import com.example.model.VrrPreset
import com.example.service.DisplayMonitorService
import com.example.service.MotionAccessibilityService
import com.example.ui.controllers.AutomationCoordinator
import com.example.ui.controllers.DiagnosticsBackupController
import com.example.ui.controllers.MotionVrrController
import com.example.ui.controllers.TelemetryHardwareCoordinator
import kotlinx.coroutines.Dispatchers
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
import kotlin.math.roundToInt

@Immutable
enum class AppTab {
    CONTROL,
    TRENDS,
    SETTINGS,
    GUIDE,
    LOGS
}

@Immutable
data class ControlScreenUiState(
    val target: RefreshTarget = RefreshTarget.ARR,
    val preserveNativeResolution: Boolean = true,
    val serviceEnabled: Boolean = true,
    val telemetry: DisplayTelemetry? = null,
    val targetAvailability: TargetAvailabilityState = TargetAvailabilityState(),
    val motionState: MotionAdaptiveUiState = MotionAdaptiveUiState(),
    val vrrControlState: VrrControlUiState = VrrControlUiState(),
    val experimentalVrrState: ExperimentalVrrUiState = ExperimentalVrrUiState(),
    val permissions: PermissionStatus = PermissionStatus(
        canWriteSettings = false,
        hasWriteSecureSettings = false,
        hasPostNotifications = true
    ),
    val isServiceRunning: Boolean = false,
    val lastReport: OverrideReport? = null,
    val hardwareScanReport: HardwareRefreshScanReport? = null,
    val isScanningHardware: Boolean = false,
    val automationDecision: AutomationDecision = AutomationDecision(),
    val activeAutomationRuleCount: Int = 0,
    val hapticFeedbackEnabled: Boolean = true
)

@Immutable
data class AutomationScreenUiState(
    val automation: AutomationPreferences = AutomationPreferences(),
    val decision: AutomationDecision = AutomationDecision(),
    val powerContext: DevicePowerContext = DevicePowerContext(),
    val activeHz: Int = 60,
    val globalTarget: RefreshTarget = RefreshTarget.ARR,
    val targetAvailability: TargetAvailabilityState = TargetAvailabilityState(),
    val isCrossAppConnected: Boolean = false,
    val isServiceRunning: Boolean = false,
    val installedApps: List<InstalledAppOption> = emptyList(),
    val isLoadingApps: Boolean = false
)

@Immutable
data class MonitorScreenUiState(
    val preferences: AppPreferences = AppPreferences(),
    val telemetry: DisplayTelemetry? = null,
    val motionPhase: MotionAdaptivePhase = MotionAdaptivePhase.MOTION_90,
    val isMotionAdaptiveSupported: Boolean = true,
    val permissions: PermissionStatus = PermissionStatus(
        canWriteSettings = false,
        hasWriteSecureSettings = false,
        hasPostNotifications = true
    ),
    val isServiceRunning: Boolean = false
)

@Immutable
data class GuideScreenUiState(
    val target: RefreshTarget = RefreshTarget.ARR,
    val telemetry: DisplayTelemetry? = null,
    val permissions: PermissionStatus = PermissionStatus(
        canWriteSettings = false,
        hasWriteSecureSettings = false,
        hasPostNotifications = true
    ),
    val motionState: MotionAdaptiveUiState = MotionAdaptiveUiState(),
    val isServiceRunning: Boolean = false
)

@Immutable
data class TrendsScreenUiState(
    val snapshot: TelemetryTrendSnapshot = TelemetryTrendSnapshot(),
    val selectedWindow: TrendTimeWindow = TrendTimeWindow.ALL,
    val activeHz: Int = 60,
    val peakHardwareHz: Float = 120f,
    val targetLabel: String = RefreshTarget.ARR.shortLabel,
    val currentTarget: RefreshTarget = RefreshTarget.ARR,
    val isVrrSupported: Boolean = false
)

@Immutable
data class SystemHealthUiState(
    val healthSnapshot: SystemHealthSnapshot = SystemHealthSnapshot(),
    val hasWriteSecureSettings: Boolean = false,
    val activeHz: Int = 60,
    val targetLabel: String = RefreshTarget.ARR.shortLabel
)

@Immutable
data class ThemeConfig(
    val preference: ThemePreference = ThemePreference.DARK,
    val useDynamicColor: Boolean = true
)

@Immutable
private data class ControlCoreSlice(
    val target: RefreshTarget,
    val preserveNativeResolution: Boolean,
    val serviceEnabled: Boolean,
    val telemetry: DisplayTelemetry,
    val targetAvailability: TargetAvailabilityState,
    val motionState: MotionAdaptiveUiState,
    val vrrControlState: VrrControlUiState
)

@Immutable
private data class ControlAuxSlice(
    val permissions: PermissionStatus,
    val isServiceRunning: Boolean,
    val lastReport: OverrideReport?,
    val hardwareScanReport: HardwareRefreshScanReport?,
    val isScanningHardware: Boolean
)

@Immutable
private data class ExpVrrPrefsSlice(
    val isSelected: Boolean,
    val idleTimeoutMs: Long,
    val minHzOverride: Float,
    val maxHzOverride: Float,
    val slideStepMs: Long
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = PreferencesRepository.getInstance(appContext)
    private val diagnosticsManager = DiagnosticsManager.getInstance(appContext)
    private val telemetryHistoryRepo = TelemetryHistoryRepository.getInstance(appContext)
    private val apiBridge = HiddenDisplayApiBridge(appContext, diagnosticsManager)

    private val _selectedTab = MutableStateFlow(AppTab.CONTROL)
    private val _showAutomationScreen = MutableStateFlow(false)
    private val _selectedTrendWindow = MutableStateFlow(TrendTimeWindow.ALL)
    private val _statusBanner = MutableStateFlow<String?>(null)

    private lateinit var motionVrrController: MotionVrrController

    private val hardwareCoordinator = TelemetryHardwareCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        prefsRepo = prefsRepo,
        apiBridge = apiBridge,
        telemetryHistoryRepo = telemetryHistoryRepo,
        onStatusBanner = { _statusBanner.value = it },
        onCancelMotionIdle = {
            if (::motionVrrController.isInitialized) {
                motionVrrController.cancelMotionIdleJob()
            }
        }
    )

    private val automationCoordinator: AutomationCoordinator
    private val diagnosticsBackupController: DiagnosticsBackupController

    init {
        motionVrrController = MotionVrrController(
            appContext = appContext,
            scope = viewModelScope,
            prefsRepo = prefsRepo,
            apiBridge = apiBridge,
            telemetryHistoryRepo = telemetryHistoryRepo,
            hardware = hardwareCoordinator,
            onStatusBanner = { _statusBanner.value = it }
        )
        automationCoordinator = AutomationCoordinator(
            appContext = appContext,
            scope = viewModelScope,
            prefsRepo = prefsRepo,
            apiBridge = apiBridge,
            hardware = hardwareCoordinator,
            motionVrr = motionVrrController,
            onStatusBanner = { _statusBanner.value = it }
        )
        diagnosticsBackupController = DiagnosticsBackupController(
            appContext = appContext,
            scope = viewModelScope,
            prefsRepo = prefsRepo,
            diagnosticsManager = diagnosticsManager,
            telemetryHistoryRepo = telemetryHistoryRepo,
            apiBridge = apiBridge,
            hardware = hardwareCoordinator,
            motionVrr = motionVrrController,
            automation = automationCoordinator,
            onStatusBanner = { _statusBanner.value = it }
        )

        hardwareCoordinator.startListening()

        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            if (prefs.serviceEnabled && !DisplayMonitorService.isRunning.value) {
                runCatching {
                    DisplayMonitorService.start(appContext)
                }.onFailure { err ->
                    prefsRepo.setServiceEnabled(false)
                    CrashLogger.recordHandledException(
                        LogCategory.SERVICE,
                        "Monitor service auto-start blocked",
                        err
                    )
                }
            }
            motionVrrController.onInitialSync(prefs)
        }

        viewModelScope.launch {
            MotionAccessibilityService.isConnected.collect { connected ->
                motionVrrController.onAccessibilityConnectionChanged(connected)
            }
        }
    }

    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()
    val showAutomationScreen: StateFlow<Boolean> = _showAutomationScreen.asStateFlow()
    val statusBannerMessage: StateFlow<String?> = _statusBanner.asStateFlow()

    val themeConfig: StateFlow<ThemeConfig> = prefsRepo.preferencesFlow
        .map { ThemeConfig(preference = it.themePreference, useDynamicColor = it.useDynamicColor) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ThemeConfig()
        )

    val isMotionAdaptiveEnabled: StateFlow<Boolean> = combine(
        prefsRepo.preferencesFlow
            .map { it.motionAdaptiveEnabled || it.target.isMotionDriven }
            .distinctUntilChanged(),
        DisplayMonitorService.activeAutomationDecision
            .map { if (it.isOverrideActive) it.effectiveTarget.isMotionDriven else null }
            .distinctUntilChanged()
    ) { localMotion, overrideMotion ->
        overrideMotion ?: localMotion
    }.distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false
        )

    val motionIdleTimeoutMs: StateFlow<Long> = prefsRepo.preferencesFlow
        .map { it.motionIdleTimeoutMs }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = MotionAdaptiveUiState.DEFAULT_IDLE_TIMEOUT_MS
        )

    private val motionAdaptiveStateFlow: StateFlow<MotionAdaptiveUiState> = combine(
        prefsRepo.preferencesFlow
            .map { Triple(it.motionAdaptiveEnabled, it.target == RefreshTarget.ADAPTIVE_60_90, it.motionIdleTimeoutMs) }
            .distinctUntilChanged(),
        DisplayMonitorService.motionPhase,
        MotionAccessibilityService.isConnected,
        hardwareCoordinator.panel90CapabilityFlow,
        hardwareCoordinator.targetAvailabilityFlow
            .map { it[RefreshTarget.ADAPTIVE_60_90]?.isHardwareSupported != false }
            .distinctUntilChanged()
    ) { (enabled, is90Target, timeoutMs), phase, crossAppConnected, (has90, ceilingHz), isSupportedByPanel ->
        MotionAdaptiveUiState(
            enabled = enabled && is90Target && isSupportedByPanel,
            idleTimeoutMs = timeoutMs,
            phase = phase,
            isCrossAppConnected = crossAppConnected,
            isPanelTrue90HzSupported = has90,
            isSupportedByPanel = isSupportedByPanel,
            resolvedCeilingHz = ceilingHz
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MotionAdaptiveUiState(
            phase = DisplayMonitorService.motionPhase.value,
            isCrossAppConnected = MotionAccessibilityService.isConnected.value,
            isPanelTrue90HzSupported = HiddenDisplayApiBridge.hasNative90HzStep(hardwareCoordinator.telemetry.value, true),
            isSupportedByPanel = hardwareCoordinator.targetAvailabilityFlow.value[RefreshTarget.ADAPTIVE_60_90]?.isHardwareSupported != false,
            resolvedCeilingHz = HiddenDisplayApiBridge.resolveMotion90CeilingHz(hardwareCoordinator.telemetry.value, true).roundToInt()
        )
    )

    private val expVrrPrefsFlow = prefsRepo.preferencesFlow
        .map {
            ExpVrrPrefsSlice(
                isSelected = it.target == RefreshTarget.EXPERIMENTAL_VRR,
                idleTimeoutMs = it.motionIdleTimeoutMs,
                minHzOverride = it.expVrrMinHzOverride,
                maxHzOverride = it.expVrrMaxHzOverride,
                slideStepMs = it.expVrrSlideStepMs
            )
        }
        .distinctUntilChanged()

    private val experimentalVrrStateFlow: StateFlow<ExperimentalVrrUiState> = combine(
        expVrrPrefsFlow,
        hardwareCoordinator.experimentalVrrRatesAndLadderFlow,
        combine(
            DisplayMonitorService.experimentalVrrPhase,
            DisplayMonitorService.experimentalVrrCeilingHz
        ) { phase, ceiling -> phase to ceiling }.distinctUntilChanged(),
        MotionAccessibilityService.isConnected,
        hardwareCoordinator.targetAvailabilityFlow
            .map { it[RefreshTarget.EXPERIMENTAL_VRR]?.isHardwareSupported == true }
            .distinctUntilChanged()
    ) { expPrefs, (availableRates, ladder), (phase, ceilingHz), crossAppConnected, isSupported ->
        val effectiveMax = ladder.firstOrNull()
            ?: availableRates.firstOrNull()
            ?: hardwareCoordinator.telemetry.value.peakHardwareHz.roundToInt().coerceAtLeast(60)
        val effectiveMin = ladder.lastOrNull()
            ?: availableRates.lastOrNull()?.coerceAtMost(effectiveMax)
            ?: 60.coerceAtMost(effectiveMax)
        val resolvedCeiling = (ceilingHz?.roundToInt() ?: effectiveMax).coerceIn(effectiveMin, effectiveMax)
        ExperimentalVrrUiState(
            isSelected = expPrefs.isSelected && isSupported,
            isSupportedByPanel = isSupported,
            availableRatesHz = availableRates,
            ladderStepsHz = ladder,
            currentCeilingHz = resolvedCeiling,
            minHzOverride = expPrefs.minHzOverride,
            maxHzOverride = expPrefs.maxHzOverride,
            effectiveMinHz = effectiveMin,
            effectiveMaxHz = effectiveMax,
            slideStepMs = expPrefs.slideStepMs,
            phase = phase,
            idleTimeoutMs = expPrefs.idleTimeoutMs,
            isCrossAppConnected = crossAppConnected
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExperimentalVrrUiState()
    )

    private val controlCoreSliceFlow = combine(
        prefsRepo.preferencesFlow
            .map { Triple(it.target, it.preserveNativeResolution, it.serviceEnabled) }
            .distinctUntilChanged(),
        hardwareCoordinator.telemetry,
        hardwareCoordinator.targetAvailabilityFlow,
        motionAdaptiveStateFlow,
        hardwareCoordinator.vrrControlStateFlow
    ) { (target, preserveNative, serviceEnabled), telemetry, availability, motionState, vrrControl ->
        ControlCoreSlice(
            target = target,
            preserveNativeResolution = preserveNative,
            serviceEnabled = serviceEnabled,
            telemetry = telemetry,
            targetAvailability = availability,
            motionState = motionState,
            vrrControlState = vrrControl
        )
    }

    private val controlAuxSliceFlow = combine(
        hardwareCoordinator.permissions,
        DisplayMonitorService.isRunning,
        motionVrrController.lastReport,
        hardwareCoordinator.scanReport,
        hardwareCoordinator.isScanningHardware
    ) { perms, running, report, scanReport, scanning ->
        ControlAuxSlice(
            permissions = perms,
            isServiceRunning = running,
            lastReport = report,
            hardwareScanReport = scanReport,
            isScanningHardware = scanning
        )
    }

    val controlScreenState: StateFlow<ControlScreenUiState> = combine(
        controlCoreSliceFlow,
        controlAuxSliceFlow,
        experimentalVrrStateFlow,
        DisplayMonitorService.activeAutomationDecision,
        prefsRepo.preferencesFlow
            .map { it.automation.activeRuleFeatureCount to it.hapticFeedbackEnabled }
            .distinctUntilChanged()
    ) { core, aux, expVrrState, decision, (ruleCount, hapticEnabled) ->
        ControlScreenUiState(
            target = core.target,
            preserveNativeResolution = core.preserveNativeResolution,
            serviceEnabled = core.serviceEnabled,
            telemetry = core.telemetry,
            targetAvailability = core.targetAvailability,
            motionState = core.motionState,
            vrrControlState = core.vrrControlState,
            experimentalVrrState = expVrrState,
            permissions = aux.permissions,
            isServiceRunning = aux.isServiceRunning,
            lastReport = aux.lastReport,
            hardwareScanReport = aux.hardwareScanReport,
            isScanningHardware = aux.isScanningHardware,
            automationDecision = decision,
            activeAutomationRuleCount = ruleCount,
            hapticFeedbackEnabled = hapticEnabled
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ControlScreenUiState(
            telemetry = hardwareCoordinator.telemetry.value,
            targetAvailability = hardwareCoordinator.targetAvailabilityFlow.value,
            motionState = motionAdaptiveStateFlow.value,
            vrrControlState = hardwareCoordinator.vrrControlStateFlow.value,
            experimentalVrrState = experimentalVrrStateFlow.value,
            permissions = hardwareCoordinator.permissions.value,
            isServiceRunning = DisplayMonitorService.isRunning.value,
            hardwareScanReport = hardwareCoordinator.scanReport.value,
            automationDecision = DisplayMonitorService.activeAutomationDecision.value
        )
    )

    private val automationBaseFlow = combine(
        prefsRepo.preferencesFlow.map { it.automation to it.target }.distinctUntilChanged(),
        DisplayMonitorService.activeAutomationDecision,
        DisplayMonitorService.powerContext,
        hardwareCoordinator.telemetry.map { it.activeRefreshRate.roundToInt() }.distinctUntilChanged(),
        hardwareCoordinator.targetAvailabilityFlow
    ) { (automation, globalTarget), decision, powerCtx, activeHz, availability ->
        AutomationScreenUiState(
            automation = automation,
            decision = decision,
            powerContext = powerCtx,
            activeHz = activeHz,
            globalTarget = globalTarget,
            targetAvailability = availability
        )
    }

    val automationScreenState: StateFlow<AutomationScreenUiState> = combine(
        automationBaseFlow,
        MotionAccessibilityService.isConnected,
        DisplayMonitorService.isRunning,
        automationCoordinator.installedApps,
        automationCoordinator.isLoadingApps
    ) { base, crossApp, serviceRunning, apps, loadingApps ->
        base.copy(
            isCrossAppConnected = crossApp,
            isServiceRunning = serviceRunning,
            installedApps = apps,
            isLoadingApps = loadingApps
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AutomationScreenUiState(
            decision = DisplayMonitorService.activeAutomationDecision.value,
            powerContext = DisplayMonitorService.powerContext.value,
            activeHz = hardwareCoordinator.telemetry.value.activeRefreshRate.roundToInt(),
            targetAvailability = hardwareCoordinator.targetAvailabilityFlow.value,
            isCrossAppConnected = MotionAccessibilityService.isConnected.value,
            isServiceRunning = DisplayMonitorService.isRunning.value
        )
    )

    val monitorScreenState: StateFlow<MonitorScreenUiState> = combine(
        // Normalize lastAutoApplyMillis so background enforcements never trigger Settings UI recompositions
        prefsRepo.preferencesFlow.map { it.copy(lastAutoApplyMillis = 0L) }.distinctUntilChanged(),
        hardwareCoordinator.telemetry,
        motionAdaptiveStateFlow,
        hardwareCoordinator.permissions,
        DisplayMonitorService.isRunning
    ) { prefs, telemetry, motionState, perms, running ->
        MonitorScreenUiState(
            preferences = prefs,
            telemetry = telemetry,
            motionPhase = motionState.phase,
            isMotionAdaptiveSupported = motionState.isSupportedByPanel,
            permissions = perms,
            isServiceRunning = running
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MonitorScreenUiState(
            telemetry = hardwareCoordinator.telemetry.value,
            motionPhase = DisplayMonitorService.motionPhase.value,
            isMotionAdaptiveSupported = motionAdaptiveStateFlow.value.isSupportedByPanel,
            permissions = hardwareCoordinator.permissions.value,
            isServiceRunning = DisplayMonitorService.isRunning.value
        )
    )

    val guideScreenState: StateFlow<GuideScreenUiState> = combine(
        prefsRepo.preferencesFlow.map { it.target }.distinctUntilChanged(),
        hardwareCoordinator.telemetry,
        hardwareCoordinator.permissions,
        motionAdaptiveStateFlow,
        DisplayMonitorService.isRunning
    ) { target, telemetry, perms, motionState, running ->
        GuideScreenUiState(
            target = target,
            telemetry = telemetry,
            permissions = perms,
            motionState = motionState,
            isServiceRunning = running
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GuideScreenUiState(
            telemetry = hardwareCoordinator.telemetry.value,
            permissions = hardwareCoordinator.permissions.value,
            motionState = motionAdaptiveStateFlow.value,
            isServiceRunning = DisplayMonitorService.isRunning.value
        )
    )

    val trendsScreenState: StateFlow<TrendsScreenUiState> = combine(
        telemetryHistoryRepo.samplesFlow,
        _selectedTrendWindow,
        hardwareCoordinator.telemetry.map { it.activeRefreshRate.roundToInt() to it.peakHardwareHz }.distinctUntilChanged(),
        prefsRepo.preferencesFlow.map { it.target }.distinctUntilChanged(),
        hardwareCoordinator.vrrControlStateFlow.map { it.profile.isSupported }.distinctUntilChanged()
    ) { samples, window, (activeHz, peakHz), target, vrrSupported ->
        TrendsScreenUiState(
            snapshot = TelemetryAnalyticsEngine.buildSnapshot(
                allSamples = samples,
                window = window
            ),
            selectedWindow = window,
            activeHz = activeHz,
            peakHardwareHz = peakHz,
            targetLabel = target.shortLabel,
            currentTarget = target,
            isVrrSupported = vrrSupported
        )
    }.distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TrendsScreenUiState(
            snapshot = TelemetryAnalyticsEngine.buildSnapshot(
                allSamples = telemetryHistoryRepo.samplesFlow.value,
                window = TrendTimeWindow.ALL
            ),
            selectedWindow = TrendTimeWindow.ALL,
            activeHz = hardwareCoordinator.telemetry.value.activeRefreshRate.roundToInt(),
            peakHardwareHz = hardwareCoordinator.telemetry.value.peakHardwareHz,
            targetLabel = RefreshTarget.ARR.shortLabel,
            currentTarget = RefreshTarget.ARR,
            isVrrSupported = hardwareCoordinator.vrrControlStateFlow.value.profile.isSupported
        )
    )

    val systemHealthState: StateFlow<SystemHealthUiState> = combine(
        diagnosticsManager.healthSnapshot,
        hardwareCoordinator.permissions.map { it.hasWriteSecureSettings }.distinctUntilChanged(),
        hardwareCoordinator.telemetry.map { it.activeRefreshRate.roundToInt() }.distinctUntilChanged(),
        prefsRepo.preferencesFlow.map { it.target }.distinctUntilChanged()
    ) { snapshot, hasSecure, activeHz, target ->
        SystemHealthUiState(
            healthSnapshot = snapshot,
            hasWriteSecureSettings = hasSecure,
            activeHz = activeHz,
            targetLabel = target.shortLabel
        )
    }.distinctUntilChanged().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SystemHealthUiState(
            healthSnapshot = diagnosticsManager.healthSnapshot.value,
            hasWriteSecureSettings = hardwareCoordinator.permissions.value.hasWriteSecureSettings,
            activeHz = hardwareCoordinator.telemetry.value.activeRefreshRate.roundToInt(),
            targetLabel = RefreshTarget.ARR.shortLabel
        )
    )

    // --- Navigation & Banner ---

    fun selectTab(tab: AppTab) {
        _showAutomationScreen.value = false
        _selectedTab.value = tab
    }

    fun openAutomationScreen() {
        _showAutomationScreen.value = true
        automationCoordinator.refreshLivePowerContext()
        automationCoordinator.loadInstalledAppsIfNeeded()
    }

    fun closeAutomationScreen() {
        _showAutomationScreen.value = false
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun notifyMessage(message: String) {
        _statusBanner.value = message
    }

    fun openSetupGuide() {
        _showAutomationScreen.value = false
        _selectedTab.value = AppTab.GUIDE
    }

    fun selectTrendWindow(window: TrendTimeWindow) {
        _selectedTrendWindow.value = window
    }

    // --- Hardware & Telemetry Delegates ---

    fun scanHardwareRefreshSupport() = hardwareCoordinator.scanHardwareRefreshSupport()

    fun refreshTelemetry(debounceMs: Long = 0L, lightweight: Boolean = false) =
        hardwareCoordinator.refreshTelemetry(debounceMs, lightweight)

    fun captureTrendSample(force: Boolean = false) = hardwareCoordinator.captureTrendSample(force)

    fun clearTrendHistory() = hardwareCoordinator.clearTrendHistory()

    // --- Motion, Experimental VRR, VRR Tuning & Target Delegates ---

    fun setMotionAdaptiveEnabled(enabled: Boolean, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setMotionAdaptiveEnabled(enabled, window, surface)

    fun setMotionIdleTimeoutMs(timeoutMs: Long) = motionVrrController.setMotionIdleTimeoutMs(timeoutMs)

    fun onAppForegroundChanged(inForeground: Boolean, window: Window? = null, surface: Surface? = null) =
        motionVrrController.onAppForegroundChanged(inForeground, window, surface)

    fun onUserMotionDetected(window: Window? = null, surface: Surface? = null) =
        motionVrrController.onUserMotionDetected(window, surface)

    fun applyTarget(target: RefreshTarget, window: Window? = null, surface: Surface? = null) =
        motionVrrController.applyTarget(target, window, surface)

    fun setExperimentalVrrBounds(
        minHzOverride: Float,
        maxHzOverride: Float,
        window: Window? = null,
        surface: Surface? = null
    ) = motionVrrController.setExperimentalVrrBounds(minHzOverride, maxHzOverride, window, surface)

    fun setExperimentalVrrTopHz(topHzOverride: Float, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setExperimentalVrrTopHz(topHzOverride, window, surface)

    fun setExperimentalVrrBottomHz(bottomHzOverride: Float, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setExperimentalVrrBottomHz(bottomHzOverride, window, surface)

    fun setExperimentalVrrSlideStepMs(stepMs: Long) = motionVrrController.setExperimentalVrrSlideStepMs(stepMs)

    fun selectVrrPreset(preset: VrrPreset, window: Window? = null, surface: Surface? = null) =
        motionVrrController.selectVrrPreset(preset, window, surface)

    fun setVrrMinHzOverride(minHzOverride: Float, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setVrrMinHzOverride(minHzOverride, window, surface)

    fun setVrrMaxHzOverride(maxHzOverride: Float, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setVrrMaxHzOverride(maxHzOverride, window, surface)

    fun setVrrTouchBoostEnabled(enabled: Boolean, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setVrrTouchBoostEnabled(enabled, window, surface)

    fun setVrrPowerBalanced(enabled: Boolean, window: Window? = null, surface: Surface? = null) =
        motionVrrController.setVrrPowerBalanced(enabled, window, surface)

    fun setPreserveNativeResolution(enabled: Boolean) = motionVrrController.setPreserveNativeResolution(enabled)

    // --- Automation Delegates ---

    fun loadInstalledAppsIfNeeded(force: Boolean = false) = automationCoordinator.loadInstalledAppsIfNeeded(force)

    fun refreshLivePowerContext() = automationCoordinator.refreshLivePowerContext()

    fun syncWindowWithAutomationDecision(decision: AutomationDecision, window: Window?) =
        automationCoordinator.syncWindowWithAutomationDecision(decision, window)

    fun setPerAppRulesEnabled(enabled: Boolean) = automationCoordinator.setPerAppRulesEnabled(enabled)

    fun upsertPerAppRule(packageName: String, appLabel: String, target: RefreshTarget) =
        automationCoordinator.upsertPerAppRule(packageName, appLabel, target)

    fun removePerAppRule(packageName: String) = automationCoordinator.removePerAppRule(packageName)

    fun setLowBatteryRule(enabled: Boolean? = null, thresholdPct: Int? = null, target: RefreshTarget? = null) =
        automationCoordinator.setLowBatteryRule(enabled, thresholdPct, target)

    fun setChargingBoostRule(enabled: Boolean? = null, target: RefreshTarget? = null) =
        automationCoordinator.setChargingBoostRule(enabled, target)

    fun setThermalGuardRule(enabled: Boolean? = null, thresholdC: Float? = null, target: RefreshTarget? = null) =
        automationCoordinator.setThermalGuardRule(enabled, thresholdC, target)

    fun setNightScheduleRule(
        enabled: Boolean? = null,
        startHour: Int? = null,
        endHour: Int? = null,
        target: RefreshTarget? = null
    ) = automationCoordinator.setNightScheduleRule(enabled, startHour, endHour, target)

    fun toggleQuickTileTarget(target: RefreshTarget) = automationCoordinator.toggleQuickTileTarget(target)

    // --- Simple Service & UI Preferences ---

    fun setServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setServiceEnabled(enabled)
            if (enabled) {
                runCatching {
                    DisplayMonitorService.start(appContext)
                    _statusBanner.value = "Display monitor service enabled"
                }.onFailure { err ->
                    prefsRepo.setServiceEnabled(false)
                    CrashLogger.recordHandledException(
                        LogCategory.SERVICE,
                        "Unable to start monitor service",
                        err
                    )
                    _statusBanner.value = "Service start blocked: ${err.localizedMessage ?: err::class.java.simpleName}"
                }
            } else {
                DisplayMonitorService.stop(appContext)
                CrashLogger.log(
                    category = LogCategory.SERVICE,
                    severity = LogSeverity.INFO,
                    title = "Monitor Service Disabled",
                    message = "User disabled persistent background display monitor from settings."
                )
                _statusBanner.value = "Display monitor service disabled"
            }
        }
    }

    fun setRestoreOnBoot(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setRestoreOnBoot(enabled)
            CrashLogger.log(
                category = LogCategory.BOOT,
                severity = LogSeverity.INFO,
                title = "Boot Persistence Updated",
                message = "Restore on device reboot set to $enabled."
            )
        }
    }

    fun setReapplyOnDisplayChange(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReapplyOnDisplayChange(enabled) }
    }

    fun setReapplyOnPowerSaveChange(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReapplyOnPowerSaveChange(enabled) }
    }

    fun setLiveHzNotificationIcon(enabled: Boolean) {
        viewModelScope.launch {
            val prefs = prefsRepo.setLiveHzNotificationIcon(enabled)
            if (prefs.serviceEnabled && DisplayMonitorService.isRunning.value) {
                DisplayMonitorService.start(appContext, DisplayMonitorService.ACTION_SYNC_NOTIFICATION)
            }
            _statusBanner.value = if (enabled) {
                "Live Hz status-bar icon enabled"
            } else {
                "Standard app notification icon enabled"
            }
        }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setHapticFeedbackEnabled(enabled)
            _statusBanner.value = if (enabled) {
                "Tactile haptic feedback enabled"
            } else {
                "Tactile haptic feedback muted"
            }
        }
    }

    fun setThemePreference(preference: ThemePreference) {
        viewModelScope.launch { prefsRepo.setThemePreference(preference) }
    }

    fun cycleThemePreference() {
        viewModelScope.launch {
            val entries = ThemePreference.entries
            val current = prefsRepo.getSnapshot().themePreference
            val next = entries[(entries.indexOf(current) + 1) % entries.size]
            prefsRepo.setThemePreference(next)
            _statusBanner.value = "Theme switched to ${next.label}"
        }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setUseDynamicColor(enabled)
            _statusBanner.value = if (enabled) {
                "Material You dynamic color enabled"
            } else {
                "HzPulse signature palette enabled"
            }
        }
    }

    fun setFrameTimingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setFrameTimingEnabled(enabled)
            _statusBanner.value = if (enabled) {
                "Real-time frame timing monitor enabled"
            } else {
                "Frame timing monitor paused & hidden"
            }
        }
    }

    // --- Diagnostics & Backup Delegates ---

    fun suggestedSettingsBackupFileName(): String = diagnosticsBackupController.suggestedSettingsBackupFileName()

    fun exportSettingsBackupToUri(uri: Uri) = diagnosticsBackupController.exportSettingsBackupToUri(uri)

    fun importSettingsBackupFromUri(uri: Uri, window: Window? = null, surface: Surface? = null) =
        diagnosticsBackupController.importSettingsBackupFromUri(uri, window, surface)

    fun resetSettingsToDefaults(window: Window? = null, surface: Surface? = null) =
        diagnosticsBackupController.resetSettingsToDefaults(window, surface)

    fun triggerDiagnosticSelfTest() = diagnosticsBackupController.triggerDiagnosticSelfTest()

    fun clearLogs() = diagnosticsBackupController.clearLogs()

    fun buildExportText(): String = diagnosticsBackupController.buildExportText()

    fun suggestedExportFileName(): String = diagnosticsBackupController.suggestedExportFileName()

    fun exportLogsToTxtUri(uri: Uri) = diagnosticsBackupController.exportLogsToTxtUri(uri)

    fun shareLogs() = diagnosticsBackupController.shareLogs()

    override fun onCleared() {
        motionVrrController.dispose()
        hardwareCoordinator.dispose()
        super.onCleared()
    }
}
