package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.example.data.PreferencesRepository
import com.example.display.HiddenDisplayApiBridge
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.ExperimentalVrrPhase
import com.example.model.MotionAdaptivePhase
import com.example.model.RefreshTarget
import com.example.service.DisplayMonitorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked == false) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                CrashLogger.install(context.applicationContext)
                val repo = PreferencesRepository.getInstance(context.applicationContext)
                val prefs = repo.getSnapshot()

                if (!prefs.restoreOnBoot) {
                    CrashLogger.log(
                        category = LogCategory.BOOT,
                        severity = LogSeverity.INFO,
                        title = "Boot Restore Skipped",
                        message = "Received $action, but reboot persistence is disabled in settings."
                    )
                    return@launch
                }

                val ceilingOverride = when (prefs.target) {
                    RefreshTarget.ADAPTIVE_60_90 -> {
                        DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                        MotionAdaptivePhase.MOTION_90.ceilingHz
                    }
                    RefreshTarget.EXPERIMENTAL_VRR -> {
                        DisplayMonitorService.setSharedMotionPhase(MotionAdaptivePhase.MOTION_90)
                        DisplayMonitorService.setSharedExperimentalVrrState(ExperimentalVrrPhase.PEAK, null)
                        null
                    }
                    else -> null
                }

                val bridge = HiddenDisplayApiBridge(context.applicationContext)
                bridge.applyRefreshOverride(
                    target = prefs.target,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    sourceLabel = "Boot:$action",
                    ceilingHzOverride = ceilingOverride,
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                    vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                    vrrPowerBalanced = prefs.vrrPowerBalanced,
                    expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                    expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
                )
                repo.markBootRestored(System.currentTimeMillis())

                if (prefs.serviceEnabled) {
                    runCatching {
                        DisplayMonitorService.start(
                            context.applicationContext,
                            DisplayMonitorService.ACTION_SYNC_NOTIFICATION
                        )
                    }.onFailure { err ->
                        CrashLogger.recordHandledException(
                            category = LogCategory.BOOT,
                            title = "Foreground Monitor Boot Start Restricted",
                            throwable = err
                        )
                    }
                }

                CrashLogger.log(
                    category = LogCategory.BOOT,
                    severity = LogSeverity.INFO,
                    title = "Reboot Persistence Restored",
                    message = "Restored ${prefs.target.label} (Native Res: ${prefs.preserveNativeResolution}) on $action."
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                CrashLogger.recordHandledException(
                    category = LogCategory.BOOT,
                    title = "Boot Restore Failed",
                    throwable = t
                )
            } finally {
                CrashLogger.flushPendingWritesSync()
                pendingResult.finish()
            }
        }
    }
}
