package com.example.service

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R
import com.example.data.PreferencesRepository
import com.example.display.AutomationPolicyEngine
import com.example.display.HiddenDisplayApiBridge
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.ExperimentalVrrPhase
import com.example.model.MotionAdaptivePhase
import com.example.model.RefreshTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Android Quick Settings TileService for one-tap cycling across hardware-supported
 * global refresh rate and VRR profiles directly from the Quick Settings shade.
 *
 * Long-pressing the tile invokes [TileService.ACTION_QS_TILE_PREFERENCES] handled by
 * MainActivity to open the Quick Tile & Automation configuration screen.
 */
class HzPulseTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val isCycling = AtomicBoolean(false)
    private var syncJob: Job? = null
    private val prefsRepo by lazy { PreferencesRepository.getInstance(applicationContext) }
    private val apiBridge by lazy { HiddenDisplayApiBridge(applicationContext) }

    override fun onTileAdded() {
        super.onTileAdded()
        CrashLogger.log(
            category = LogCategory.SERVICE,
            severity = LogSeverity.INFO,
            title = "Quick Settings Tile Added",
            message = "HzPulse Quick Settings tile was added to the notification shade."
        )
        syncTileUi()
    }

    override fun onTileRemoved() {
        syncJob?.cancel()
        CrashLogger.log(
            category = LogCategory.SERVICE,
            severity = LogSeverity.INFO,
            title = "Quick Settings Tile Removed",
            message = "HzPulse Quick Settings tile was removed from the notification shade."
        )
        super.onTileRemoved()
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onStopListening() {
        syncJob?.cancel()
        syncJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (!isCycling.compareAndSet(false, true)) return

        syncJob?.cancel()
        tileScope.launch {
            try {
                try {
                    val appCtx = applicationContext
                    val currentPrefs = prefsRepo.getSnapshot()
                    val telemetry = withContext(Dispatchers.IO) {
                        apiBridge.collectTelemetry(includeSettings = false)
                    }
                    val availability = withContext(Dispatchers.Default) {
                        HiddenDisplayApiBridge.computeTargetAvailability(
                            telemetry = telemetry,
                            preserveNativeResolution = currentPrefs.preserveNativeResolution,
                            vrrMinHzOverride = currentPrefs.vrrMinHzOverride,
                            vrrMaxHzOverride = currentPrefs.vrrMaxHzOverride,
                            expVrrMinHzOverride = currentPrefs.expVrrMinHzOverride,
                            expVrrMaxHzOverride = currentPrefs.expVrrMaxHzOverride
                        )
                    }

                    val nextTarget = AutomationPolicyEngine.resolveNextQuickTileTarget(
                        currentTarget = currentPrefs.target,
                        configuredTargets = currentPrefs.automation.quickTileTargets,
                        hardwareAvailability = availability
                    )

                    val enableMotion = nextTarget.isMotionDriven
                    val updatedPrefs = prefsRepo.setTargetAndMotionAdaptive(nextTarget, enableMotion)
                    if (enableMotion) {
                        DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                        if (nextTarget == RefreshTarget.EXPERIMENTAL_VRR) {
                            DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)
                        }
                    }

                    val ceilingForTile = when (nextTarget) {
                        RefreshTarget.ADAPTIVE_60_90 -> MotionAdaptivePhase.MOTION_90.ceilingHz
                        else -> null
                    }
                    val freshTelemetry = withContext(Dispatchers.IO) {
                        apiBridge.applyRefreshOverride(
                            target = nextTarget,
                            preserveNativeResolution = updatedPrefs.preserveNativeResolution,
                            sourceLabel = "QuickSettingsTile",
                            ceilingHzOverride = ceilingForTile,
                            vrrMinHzOverride = updatedPrefs.vrrMinHzOverride,
                            vrrMaxHzOverride = updatedPrefs.vrrMaxHzOverride,
                            vrrTouchBoostEnabled = updatedPrefs.vrrTouchBoostEnabled,
                            vrrPowerBalanced = updatedPrefs.vrrPowerBalanced,
                            expVrrMinHzOverride = updatedPrefs.expVrrMinHzOverride,
                            expVrrMaxHzOverride = updatedPrefs.expVrrMaxHzOverride
                        )
                        apiBridge.collectTelemetry(includeSettings = false)
                    }

                    DisplayMonitorService.notifyExternalOverrideApplied(appCtx, updatedPrefs, freshTelemetry)
                    CrashLogger.log(
                        category = LogCategory.DISPLAY_CHANGE,
                        severity = LogSeverity.INFO,
                        title = "Quick Settings Tile Switch",
                        message = "Cycled global refresh profile to ${nextTarget.label} (live ${freshTelemetry.activeRefreshRate.roundToInt()} Hz)."
                    )
                    val decision = DisplayMonitorService.activeAutomationDecision.value
                    updateTileDisplay(
                        target = nextTarget,
                        liveHz = freshTelemetry.activeRefreshRate.roundToInt(),
                        overrideBadge = decision.takeIf { it.isOverrideActive }?.source?.badge
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    CrashLogger.recordHandledException(
                        category = LogCategory.SERVICE,
                        title = "Quick Settings Tile Error",
                        throwable = err
                    )
                }
            } finally {
                isCycling.set(false)
            }
        }
    }

    private fun syncTileUi() {
        syncJob?.cancel()
        syncJob = tileScope.launch {
            try {
                val prefs = prefsRepo.getSnapshot()
                val telemetry = withContext(Dispatchers.IO) {
                    apiBridge.collectTelemetry(includeSettings = false)
                }
                val decision = DisplayMonitorService.activeAutomationDecision.value
                val effectiveTarget = if (decision.isOverrideActive) {
                    decision.effectiveTarget
                } else {
                    prefs.target
                }
                updateTileDisplay(
                    target = effectiveTarget,
                    liveHz = telemetry.activeRefreshRate.roundToInt(),
                    overrideBadge = decision.takeIf { it.isOverrideActive }?.source?.badge
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Best-effort Quick Settings tile refresh
            }
        }
    }

    private fun updateTileDisplay(
        target: RefreshTarget,
        liveHz: Int,
        overrideBadge: String?
    ) {
        val tile = qsTile ?: return
        val targetLabel = target.shortLabel
        // Highlight tile as active for high-Hz / adaptive / VRR profiles; inactive for 30/60 Hz power-saving locks
        tile.state = when (target) {
            RefreshTarget.HZ_30, RefreshTarget.HZ_60 -> Tile.STATE_INACTIVE
            else -> Tile.STATE_ACTIVE
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_hzpulse)

        val stateSummary = if (!overrideBadge.isNullOrBlank()) {
            "$overrideBadge • $targetLabel ($liveHz Hz)"
        } else {
            "$targetLabel • $liveHz Hz"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.qs_tile_label)
            tile.subtitle = stateSummary
        } else {
            tile.label = "$targetLabel ($liveHz Hz)"
        }

        tile.contentDescription = "${getString(R.string.qs_tile_label)}, ${target.label}, live $liveHz Hz"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = "${target.label}, $liveHz Hz"
        }

        tile.updateTile()
    }

    override fun onDestroy() {
        syncJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, HzPulseTileService::class.java)
                )
            }
        }

        fun requestPinTile(context: Context, onFeedback: (String) -> Unit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val statusBarManager = context.getSystemService(StatusBarManager::class.java)
                if (statusBarManager == null) {
                    onFeedback("Swipe down Quick Settings, tap Edit, and drag \"HzPulse Hz\" into your tiles.")
                    return
                }
                runCatching {
                    statusBarManager.requestAddTileService(
                        ComponentName(context.applicationContext, HzPulseTileService::class.java),
                        context.getString(R.string.qs_tile_label),
                        Icon.createWithResource(context, R.drawable.ic_qs_hzpulse),
                        context.mainExecutor
                    ) { resultCode ->
                        val msg = when (resultCode) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                "Added HzPulse Quick Settings tile to your shade"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                "HzPulse Quick Settings tile is already added"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                                "Quick Settings tile request dismissed"
                            else ->
                                "Open Quick Settings Edit to drag \"HzPulse Hz\" into your shade"
                        }
                        onFeedback(msg)
                    }
                }.onFailure {
                    onFeedback("Swipe down Quick Settings, tap Edit, and drag \"HzPulse Hz\" into your tiles.")
                }
            } else {
                onFeedback("Swipe down Quick Settings, tap Edit, and drag \"HzPulse Hz\" into your tiles.")
            }
        }
    }
}
