package com.example.ui.controllers

import android.content.Context
import android.view.Window
import com.example.data.PreferencesRepository
import com.example.display.AutomationPolicyEngine
import com.example.display.HiddenDisplayApiBridge
import com.example.display.InstalledAppsLoader
import com.example.model.AutomationDecision
import com.example.model.InstalledAppOption
import com.example.model.PerAppRefreshRule
import com.example.model.RefreshTarget
import com.example.service.BatteryThermalMonitor
import com.example.service.DisplayMonitorService
import com.example.service.HzPulseTileService
import com.example.service.MotionAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AutomationCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefsRepo: PreferencesRepository,
    private val apiBridge: HiddenDisplayApiBridge,
    private val hardware: TelemetryHardwareCoordinator,
    private val motionVrr: MotionVrrController,
    private val onStatusBanner: (String) -> Unit
) {
    private val _installedApps = MutableStateFlow<List<InstalledAppOption>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppOption>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    fun loadInstalledAppsIfNeeded(force: Boolean = false) {
        if (_isLoadingApps.value) return
        if (!force && _installedApps.value.isNotEmpty()) return
        scope.launch {
            _isLoadingApps.value = true
            try {
                _installedApps.value = InstalledAppsLoader.loadLaunchableApps(appContext)
            } finally {
                _isLoadingApps.value = false
            }
        }
    }

    fun refreshLivePowerContext() {
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                BatteryThermalMonitor.readOneShotSnapshot(
                    context = appContext,
                    previous = DisplayMonitorService.powerContext.value
                )
            }
            DisplayMonitorService.updateExternalPowerContext(snapshot)
            evaluateAutomationPolicyLocallyAndSync("PowerContextSync")
        }
    }

    suspend fun evaluateAutomationPolicyLocallyAndSync(reason: String) {
        val prefs = prefsRepo.getSnapshot()
        val prevDecision = DisplayMonitorService.activeAutomationDecision.value
        val decision = AutomationPolicyEngine.resolve(
            globalTarget = prefs.target,
            automation = prefs.automation,
            powerContext = DisplayMonitorService.powerContext.value,
            foregroundPackage = MotionAccessibilityService.foregroundPackage.value,
            prevThermalLatched = prevDecision.thermalLatched,
            prevLowBatteryLatched = prevDecision.lowBatteryLatched,
            hardwareAvailability = hardware.targetAvailabilityFlow.value.asMap()
        )
        DisplayMonitorService.updateExternalDecision(decision)
        if (prefs.serviceEnabled) {
            DisplayMonitorService.evaluateAutomationNow(appContext, reason)
        } else if (prevDecision.effectiveTarget != decision.effectiveTarget ||
            prevDecision.source != decision.source
        ) {
            applyEffectiveAutomationDecisionToWindow(
                decision = decision,
                window = motionVrr.currentWindow(),
                skipSystemWrites = false
            )
        }
    }

    fun syncWindowWithAutomationDecision(
        decision: AutomationDecision,
        window: Window?
    ) {
        if (window != null) {
            motionVrr.updateMotionTargetRefs(window, null)
        }
        val targetWindow = window ?: motionVrr.currentWindow() ?: return
        scope.launch {
            applyEffectiveAutomationDecisionToWindow(
                decision = decision,
                window = targetWindow,
                skipSystemWrites = true
            )
            hardware.refreshTelemetry(debounceMs = 150L, lightweight = true)
        }
    }

    private suspend fun applyEffectiveAutomationDecisionToWindow(
        decision: AutomationDecision,
        window: Window?,
        skipSystemWrites: Boolean
    ) {
        val prefs = prefsRepo.getSnapshot()
        val target = if (decision.isOverrideActive) decision.effectiveTarget else prefs.target
        val ceilingOverride = when (target) {
            RefreshTarget.ADAPTIVE_60_90 -> DisplayMonitorService.motionPhase.value.ceilingHz
            RefreshTarget.EXPERIMENTAL_VRR -> DisplayMonitorService.experimentalVrrCeilingHz.value
            else -> null
        }
        apiBridge.applyRefreshOverrideAsync(
            target = target,
            preserveNativeResolution = prefs.preserveNativeResolution,
            window = window,
            surface = motionVrr.currentSurface(),
            sourceLabel = "AutoSync:${decision.source.badge}",
            ceilingHzOverride = ceilingOverride,
            vrrMinHzOverride = prefs.vrrMinHzOverride,
            vrrMaxHzOverride = prefs.vrrMaxHzOverride,
            vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
            vrrPowerBalanced = prefs.vrrPowerBalanced,
            skipRedundantSystemWrites = skipSystemWrites,
            expVrrMinHzOverride = prefs.expVrrMinHzOverride,
            expVrrMaxHzOverride = prefs.expVrrMaxHzOverride,
            isTransientStep = skipSystemWrites
        )
    }

    private suspend fun ensureBackgroundMonitorRunning(): Boolean {
        val current = prefsRepo.getSnapshot()
        if (!current.serviceEnabled) {
            prefsRepo.setServiceEnabled(true)
            DisplayMonitorService.start(appContext)
            return true
        }
        if (!DisplayMonitorService.isRunning.value) {
            DisplayMonitorService.start(appContext)
            return true
        }
        return false
    }

    fun setPerAppRulesEnabled(enabled: Boolean) {
        scope.launch {
            prefsRepo.setPerAppRulesEnabled(enabled)
            if (enabled) ensureBackgroundMonitorRunning()
            evaluateAutomationPolicyLocallyAndSync("PerAppToggle")
            onStatusBanner(if (enabled) "Per-app refresh rules enabled" else "Per-app refresh rules paused")
        }
    }

    fun upsertPerAppRule(packageName: String, appLabel: String, target: RefreshTarget) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return
        if (hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }
        scope.launch {
            val label = appLabel.trim().ifEmpty { cleanPkg }
            prefsRepo.upsertPerAppRule(PerAppRefreshRule(cleanPkg, label, target))
            ensureBackgroundMonitorRunning()
            evaluateAutomationPolicyLocallyAndSync("PerAppRuleUpdated")
            onStatusBanner("$label → ${target.label}")
        }
    }

    fun removePerAppRule(packageName: String) {
        scope.launch {
            prefsRepo.removePerAppRule(packageName)
            evaluateAutomationPolicyLocallyAndSync("PerAppRuleRemoved")
            onStatusBanner("Removed per-app rule")
        }
    }

    fun setLowBatteryRule(
        enabled: Boolean? = null,
        thresholdPct: Int? = null,
        target: RefreshTarget? = null
    ) {
        if (target != null && hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }
        scope.launch {
            val currentAuto = prefsRepo.getSnapshot().automation
            val coercedTarget = if (target == null && enabled == true) {
                val avail = hardware.targetAvailabilityFlow.value.asMap()
                AutomationPolicyEngine.coerceSupportedTarget(currentAuto.lowBatteryTarget, avail)
                    .takeIf { it != currentAuto.lowBatteryTarget }
            } else {
                target
            }
            prefsRepo.setLowBatteryRule(enabled = enabled, thresholdPct = thresholdPct, target = coercedTarget)
            val startedService = if (enabled == true) ensureBackgroundMonitorRunning() else false
            evaluateAutomationPolicyLocallyAndSync("LowBatteryRuleUpdated")
            if (enabled != null) {
                onStatusBanner(
                    when {
                        enabled && startedService -> "Low Battery Saver enabled • background monitor started"
                        enabled -> "Low Battery Saver enabled"
                        else -> "Low Battery Saver disabled"
                    }
                )
            }
        }
    }

    fun setChargingBoostRule(
        enabled: Boolean? = null,
        target: RefreshTarget? = null
    ) {
        if (target != null && hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }
        scope.launch {
            val currentAuto = prefsRepo.getSnapshot().automation
            val coercedTarget = if (target == null && enabled == true) {
                val avail = hardware.targetAvailabilityFlow.value.asMap()
                AutomationPolicyEngine.coerceSupportedTarget(currentAuto.chargingBoostTarget, avail)
                    .takeIf { it != currentAuto.chargingBoostTarget }
            } else {
                target
            }
            prefsRepo.setChargingBoostRule(enabled = enabled, target = coercedTarget)
            val startedService = if (enabled == true) ensureBackgroundMonitorRunning() else false
            evaluateAutomationPolicyLocallyAndSync("ChargingBoostUpdated")
            if (enabled != null) {
                onStatusBanner(
                    when {
                        enabled && startedService -> "Charging Boost enabled • background monitor started"
                        enabled -> "Charging Boost enabled"
                        else -> "Charging Boost disabled"
                    }
                )
            }
        }
    }

    fun setThermalGuardRule(
        enabled: Boolean? = null,
        thresholdC: Float? = null,
        target: RefreshTarget? = null
    ) {
        if (target != null && hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }
        scope.launch {
            val currentAuto = prefsRepo.getSnapshot().automation
            val coercedTarget = if (target == null && enabled == true) {
                val avail = hardware.targetAvailabilityFlow.value.asMap()
                AutomationPolicyEngine.coerceSupportedTarget(currentAuto.thermalTarget, avail)
                    .takeIf { it != currentAuto.thermalTarget }
            } else {
                target
            }
            prefsRepo.setThermalGuardRule(enabled = enabled, thresholdC = thresholdC, target = coercedTarget)
            val startedService = if (enabled == true) ensureBackgroundMonitorRunning() else false
            evaluateAutomationPolicyLocallyAndSync("ThermalGuardUpdated")
            if (enabled != null) {
                onStatusBanner(
                    when {
                        enabled && startedService -> "Thermal Guard enabled • background monitor started"
                        enabled -> "Thermal Guard enabled"
                        else -> "Thermal Guard disabled"
                    }
                )
            }
        }
    }

    fun setNightScheduleRule(
        enabled: Boolean? = null,
        startHour: Int? = null,
        endHour: Int? = null,
        target: RefreshTarget? = null
    ) {
        if (target != null && hardware.isTargetLockedByPanel(target)) {
            onStatusBanner("${target.label} is locked — not supported by this screen panel")
            return
        }
        scope.launch {
            val currentAuto = prefsRepo.getSnapshot().automation
            val coercedTarget = if (target == null && enabled == true) {
                val avail = hardware.targetAvailabilityFlow.value.asMap()
                AutomationPolicyEngine.coerceSupportedTarget(currentAuto.nightTarget, avail)
                    .takeIf { it != currentAuto.nightTarget }
            } else {
                target
            }
            prefsRepo.setNightScheduleRule(
                enabled = enabled,
                startHour = startHour,
                endHour = endHour,
                target = coercedTarget
            )
            val startedService = if (enabled == true) ensureBackgroundMonitorRunning() else false
            evaluateAutomationPolicyLocallyAndSync("NightScheduleUpdated")
            if (enabled != null) {
                onStatusBanner(
                    when {
                        enabled && startedService -> "Night Schedule enabled • background monitor started"
                        enabled -> "Night Schedule enabled"
                        else -> "Night Schedule disabled"
                    }
                )
            }
        }
    }

    fun toggleQuickTileTarget(target: RefreshTarget) {
        scope.launch {
            val current = prefsRepo.getSnapshot().automation.quickTileTargets
            val next = if (target in current) {
                if (current.size <= 2) {
                    onStatusBanner("Keep at least 2 profiles in the Quick Tile cycle")
                    return@launch
                }
                current - target
            } else {
                if (hardware.isTargetLockedByPanel(target)) {
                    onStatusBanner("${target.label} is locked — not supported by this screen panel")
                    return@launch
                }
                current + target
            }
            prefsRepo.setQuickTileTargets(next)
            HzPulseTileService.requestTileUpdate(appContext)
        }
    }
}
