package com.example.ui.controllers

import android.content.Context
import android.net.Uri
import android.view.Surface
import android.view.Window
import com.example.data.PreferencesBackupCodec
import com.example.data.PreferencesRepository
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryHistoryRepository
import com.example.logging.DiagnosticsManager
import com.example.model.ExperimentalVrrPhase
import com.example.model.MotionAdaptivePhase
import com.example.service.DisplayMonitorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class DiagnosticsBackupController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val prefsRepo: PreferencesRepository,
    private val diagnosticsManager: DiagnosticsManager,
    private val telemetryHistoryRepo: TelemetryHistoryRepository,
    private val apiBridge: HiddenDisplayApiBridge,
    private val hardware: TelemetryHardwareCoordinator,
    private val motionVrr: MotionVrrController,
    private val automation: AutomationCoordinator,
    private val onStatusBanner: (String) -> Unit
) {
    fun suggestedSettingsBackupFileName(): String = "hzpulse_settings_backup.json"

    fun exportSettingsBackupToUri(uri: Uri) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val snapshot = prefsRepo.getSnapshot()
                    val json = PreferencesBackupCodec.encode(snapshot)
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Unable to open destination file")
                }
            }
            result.onSuccess {
                onStatusBanner("Settings & automation rules exported to JSON")
            }.onFailure { err ->
                diagnosticsManager.captureRuntimeException("SettingsExport", err)
                onStatusBanner("Backup export failed: ${err.localizedMessage ?: err::class.java.simpleName}")
            }
        }
    }

    fun importSettingsBackupFromUri(
        uri: Uri,
        window: Window? = null,
        surface: Surface? = null
    ) {
        motionVrr.updateMotionTargetRefs(window, surface)
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        input.bufferedReader(Charsets.UTF_8).readText()
                    } ?: error("Unable to open backup file")
                    PreferencesBackupCodec.decode(raw).getOrThrow()
                }
            }
            decoded.onSuccess { imported ->
                prefsRepo.applyImportedPreferences(imported)
                val telemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry() }
                hardware.reconcileTargetWithPanelCapabilities(telemetry)
                val finalPrefs = prefsRepo.getSnapshot()
                automation.evaluateAutomationPolicyLocallyAndSync("BackupImported")
                motionVrr.applyTarget(finalPrefs.target, window = window, surface = surface)
                onStatusBanner("Settings & automation rules restored from backup")
            }.onFailure { err ->
                diagnosticsManager.captureRuntimeException("SettingsImport", err)
                onStatusBanner("Restore failed: ${err.localizedMessage ?: "Invalid backup JSON"}")
            }
        }
    }

    fun resetSettingsToDefaults(
        window: Window? = null,
        surface: Surface? = null
    ) {
        motionVrr.updateMotionTargetRefs(window, surface)
        motionVrr.cancelActiveOverrideJob()
        scope.launch {
            motionVrr.cancelMotionIdleJob()
            prefsRepo.resetToDefaults()
            val telemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry() }
            hardware.reconcileTargetWithPanelCapabilities(telemetry)
            val defaults = prefsRepo.getSnapshot()
            DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
            DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)
            automation.evaluateAutomationPolicyLocallyAndSync("ResetDefaults")
            motionVrr.applyOverrideForReset(defaults, window = window, surface = surface)
            onStatusBanner("All HzPulse settings reset to defaults")
        }
    }

    fun triggerDiagnosticSelfTest() {
        diagnosticsManager.runDiagnosticSelfTest()
        onStatusBanner("Diagnostic IllegalArgumentException test logged")
    }

    fun clearLogs() {
        diagnosticsManager.clearLogs()
        onStatusBanner("System Health & crash logs cleared")
    }

    fun buildDiagnosticContextHeader(): String {
        val tel = hardware.telemetry.value
        val prefs = prefsRepo.currentSnapshot
        val perms = hardware.permissions.value
        val vrrRange = HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
            telemetry = tel,
            preserveNativeResolution = prefs.preserveNativeResolution,
            vrrMinHzOverride = prefs.vrrMinHzOverride,
            vrrMaxHzOverride = prefs.vrrMaxHzOverride
        )
        val latestTrend = telemetryHistoryRepo.samplesFlow.value.lastOrNull()
        return buildString {
            appendLine("Active Display: ${tel.displayName} (${tel.activeWidth}x${tel.activeHeight} @ ${tel.activeRefreshRate.roundToInt()} Hz)")
            appendLine("Native Panel: ${tel.nativeWidth}x${tel.nativeHeight} (Min ${tel.minHardwareHz.roundToInt()} Hz / Peak ${tel.peakHardwareHz.roundToInt()} Hz)")
            appendLine("Active Profile: ${prefs.target.label} (Motion Adaptive: ${prefs.motionAdaptiveEnabled})")
            if (vrrRange != null) {
                appendLine("VRR Window: ${vrrRange.first.roundToInt()}–${vrrRange.second.roundToInt()} Hz (TouchBoost=${prefs.vrrTouchBoostEnabled}, PowerBalanced=${prefs.vrrPowerBalanced})")
            }
            if (latestTrend != null) {
                val powerDesc = if (latestTrend.isCharging) "Charging" else "${latestTrend.powerDrawMw.roundToInt()} mW"
                appendLine("Latest Battery Telemetry: ${latestTrend.batteryPercent}% • $powerDesc • ${String.format(Locale.US, "%.1f", latestTrend.temperatureC)} °C")
            }
            append("Permissions: WRITE_SETTINGS=${perms.canWriteSettings}, WRITE_SECURE_SETTINGS=${perms.hasWriteSecureSettings}")
        }
    }

    fun buildExportText(): String = diagnosticsManager.exportLogsAsText(buildDiagnosticContextHeader())

    fun suggestedExportFileName(): String = diagnosticsManager.suggestedTxtFileName()

    fun exportLogsToTxtUri(uri: Uri) {
        scope.launch {
            val contextHeader = buildDiagnosticContextHeader()
            val entryCount = diagnosticsManager.healthSnapshot.value.logs.size
            val result = withContext(Dispatchers.IO) {
                diagnosticsManager.exportLogsToTxtUri(uri, extraContextHeader = contextHeader)
            }
            result.onSuccess {
                onStatusBanner("Exported $entryCount diagnostic log entries to .txt file")
            }.onFailure { err ->
                diagnosticsManager.captureRuntimeException("TxtExport", err)
                onStatusBanner("Export failed: ${err.localizedMessage ?: err::class.java.simpleName}")
            }
        }
    }

    fun shareLogs() {
        diagnosticsManager.shareLogs(extraContextHeader = buildDiagnosticContextHeader())
    }
}
