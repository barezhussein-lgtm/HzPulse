package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.example.display.AutomationPolicyEngine
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional event-driven AccessibilityService (zero polling, canRetrieveWindowContent=false)
 * that detects:
 * 1. Touch & scroll motion across third-party apps for Motion Adaptive (90 <-> 60 Hz)
 * 2. Foreground package transitions (TYPE_WINDOW_STATE_CHANGED) for Per-App Refresh Rate Rules
 *    while ignoring transient system overlays (notification shade, keyboards, permission dialogs).
 *
 * Fast-path gated and throttled locally so rapid third-party scrolling incurs near-zero overhead.
 */
class MotionAccessibilityService : AccessibilityService() {

    private var lastMotionPulseElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        CrashLogger.log(
            category = LogCategory.SERVICE,
            severity = LogSeverity.INFO,
            title = "Cross-App Motion & App Listener Connected",
            message = "Zero-polling touch/scroll and foreground package listener active across apps."
        )
        if (DisplayMonitorService.isMotionAdaptiveActive) {
            DisplayMonitorService.onCrossAppMotionPulse(applicationContext)
        }
        val existingPkg = _foregroundPackage.value
        if (existingPkg != null && DisplayMonitorService.isPerAppRulesActive) {
            DisplayMonitorService.onForegroundPackageChanged(applicationContext, existingPkg)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return

        if (DisplayMonitorService.isPerAppRulesActive &&
            (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                type == AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        ) {
            val pkg = event.packageName?.toString()
            if (pkg != null && _foregroundPackage.value != pkg) {
                val className = event.className?.toString().orEmpty()
                val isTransientClass = className.contains("Toast", ignoreCase = true) ||
                    className.contains("InputMethod", ignoreCase = true) ||
                    className.contains("PopupWindow", ignoreCase = true)
                if (!isTransientClass && !AutomationPolicyEngine.isTransientOverlayPackage(pkg)) {
                    _foregroundPackage.value = pkg
                    DisplayMonitorService.onForegroundPackageChanged(applicationContext, pkg)
                }
            }
        }

        // Fast-path exit when Motion Adaptive is off: avoid any dispatch on third-party scrolls
        if (!DisplayMonitorService.isMotionAdaptiveActive) return

        if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            val nowMs = SystemClock.elapsedRealtime()
            val isReducedRate = DisplayMonitorService.motionPhase.value ==
                com.example.model.MotionAdaptivePhase.STATIC_60 ||
                DisplayMonitorService.experimentalVrrPhase.value !=
                com.example.model.ExperimentalVrrPhase.PEAK
            val throttleMs = com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(
                idleTimeoutMs = DisplayMonitorService.activeMotionIdleTimeoutMs,
                maxThrottleMs = LOCAL_MOTION_THROTTLE_MS
            )
            if (isReducedRate || nowMs - lastMotionPulseElapsedMs >= throttleMs) {
                lastMotionPulseElapsedMs = nowMs
                DisplayMonitorService.onCrossAppMotionPulse(applicationContext)
            }
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        _isConnected.value = false
        _foregroundPackage.value = null
        super.onDestroy()
    }

    companion object {
        private const val LOCAL_MOTION_THROTTLE_MS = 300L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _foregroundPackage = MutableStateFlow<String?>(null)
        val foregroundPackage: StateFlow<String?> = _foregroundPackage.asStateFlow()

        fun isEnabledInSystem(context: Context): Boolean {
            if (_isConnected.value) return true
            val expected = ComponentName(context, MotionAccessibilityService::class.java).flattenToString()
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull().orEmpty()
            return enabledServices.split(':').any {
                it.equals(expected, ignoreCase = true) ||
                    it.endsWith("/${MotionAccessibilityService::class.java.name}", ignoreCase = true)
            }
        }
    }
}
