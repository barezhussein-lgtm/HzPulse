package com.example.display

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.DiscoveredRateSupport
import com.example.model.DisplayModeInfo
import com.example.model.DisplayTelemetry
import com.example.model.HardwareRefreshScanReport
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Queries Android's [WindowManager] and [Display.Mode] list (plus [DisplayManager] fallback)
 * to discover all discrete and VRR refresh rates supported by the current panel—including
 * 30 Hz, 60 Hz, 90 Hz, 120 Hz, 144 Hz, 165 Hz, and any OEM intermediate steps.
 */
class DisplayCapabilitiesScanner(private val context: Context) {

    private val windowManager: WindowManager? =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private val displayManager: DisplayManager? =
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    fun scan(preserveNativeResolution: Boolean = true): HardwareRefreshScanReport {
        val display = resolvePrimaryDisplay()
        val displayCount = runCatching { displayManager?.displays?.size ?: 1 }
            .getOrDefault(1)
            .coerceAtLeast(1)
        val windowBoundsSummary = queryWindowBoundsSummary(display)
        val telemetry = collectWindowDisplayTelemetry(display)

        val report = scanFromTelemetry(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            displayCount = displayCount,
            windowBoundsSummary = windowBoundsSummary,
            querySource = "WindowManager + Display.Mode"
        )

        CrashLogger.log(
            category = LogCategory.DISPLAY_CHANGE,
            severity = LogSeverity.INFO,
            title = "DisplayCapabilitiesScanner Completed",
            message = "${report.displayName} ($windowBoundsSummary): " +
                "rates=${report.allSupportedRatesHz.joinToString("/") { "${it}Hz" }}, " +
                "modes=${report.discoveredModes.size}, ARR=${report.arrSupported}."
        )
        return report
    }

    fun queryDisplayModes(): List<DisplayModeInfo> {
        val display = resolvePrimaryDisplay() ?: return emptyList()
        return extractModes(display)
    }

    private fun resolvePrimaryDisplay(): Display? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ctxDisplay = runCatching { context.display }.getOrNull()
            if (ctxDisplay != null) return ctxDisplay
        }
        @Suppress("DEPRECATION")
        val wmDisplay = runCatching { windowManager?.defaultDisplay }.getOrNull()
        if (wmDisplay != null) return wmDisplay

        return runCatching { displayManager?.getDisplay(Display.DEFAULT_DISPLAY) }.getOrNull()
    }

    private fun queryWindowBoundsSummary(display: Display?): String {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = runCatching { wm.currentWindowMetrics.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return "WindowMetrics ${bounds.width()}×${bounds.height()}"
            }
        }
        if (display != null) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            runCatching { display.getRealMetrics(metrics) }
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                return "WindowDisplay ${metrics.widthPixels}×${metrics.heightPixels}"
            }
        }
        return "WindowManager.defaultDisplay"
    }

    private fun collectWindowDisplayTelemetry(display: Display?): DisplayTelemetry {
        if (display == null) {
            return DisplayTelemetry(
                displayName = "Default Display (Unavailable)",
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
                systemPeakSetting = null,
                systemMinSetting = null,
                secureUserRefreshRate = null
            )
        }

        val activeMode = display.mode
        val modes = extractModes(display)
        val nativeMode = modes.firstOrNull { it.isNativeResolution }
        val nativeW = nativeMode?.width ?: activeMode.physicalWidth
        val nativeH = nativeMode?.height ?: activeMode.physicalHeight

        val nativePool = modes.filter { it.isNativeResolution }.ifEmpty { modes }
        var peakHz = activeMode.refreshRate
        var minHz = activeMode.refreshRate
        var initialized = false
        for (mode in nativePool) {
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
        val supportsArr = detectArrSupport(display, modes)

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
            supportedModes = modes,
            systemPeakSetting = null,
            systemMinSetting = null,
            secureUserRefreshRate = null
        )
    }

    companion object {
        private const val RATE_MATCH_TOLERANCE_HZ = 2.0f
        val STANDARD_REFRESH_TIERS_HZ = listOf(30, 60, 90, 120, 144, 165)

        private val displayHasArrSupportMethod: Method? by lazy {
            runCatching { Display::class.java.getMethod("hasArrSupport") }.getOrNull()
        }

        internal fun extractModes(display: Display): List<DisplayModeInfo> {
            val activeMode = display.mode
            val rawModes = display.supportedModes.orEmpty()
            val nativeMode = rawModes.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }
                ?: activeMode
            val nativeW = nativeMode.physicalWidth
            val nativeH = nativeMode.physicalHeight

            return rawModes.map { mode ->
                val altRates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    mode.alternativeRefreshRates.toList().sorted()
                } else {
                    emptyList()
                }
                DisplayModeInfo(
                    modeId = mode.modeId,
                    width = mode.physicalWidth,
                    height = mode.physicalHeight,
                    refreshRate = mode.refreshRate,
                    alternativeRefreshRates = altRates,
                    isNativeResolution = (mode.physicalWidth == nativeW && mode.physicalHeight == nativeH),
                    isActive = (mode.modeId == activeMode.modeId)
                )
            }.sortedWith(
                compareByDescending<DisplayModeInfo> { it.isNativeResolution }
                    .thenByDescending { it.refreshRate }
                    .thenBy { it.modeId }
            )
        }

        internal fun detectArrSupport(display: Display, modes: List<DisplayModeInfo>): Boolean {
            val apiArr = runCatching {
                displayHasArrSupportMethod?.invoke(display) as? Boolean
            }.getOrNull()
            if (apiArr != null) return apiArr

            return modes.any { it.alternativeRefreshRates.size > 1 } ||
                modes.filter { it.isNativeResolution }.map { it.refreshRate }.distinct().size > 1
        }

        fun scanFromTelemetry(
            telemetry: DisplayTelemetry,
            preserveNativeResolution: Boolean = true,
            displayCount: Int = 1,
            windowBoundsSummary: String = "WindowMetrics ${telemetry.nativeWidth}×${telemetry.nativeHeight}",
            querySource: String = "WindowManager + Display.Mode"
        ): HardwareRefreshScanReport {
            val candidates = if (preserveNativeResolution) {
                telemetry.supportedModes.filter { it.isNativeResolution }.ifEmpty { telemetry.supportedModes }
            } else {
                telemetry.supportedModes
            }

            val discreteRates = candidates
                .map { it.refreshRate.roundToInt() }
                .filter { it > 0 }
                .distinct()
                .sorted()

            val vrrAltRates = candidates
                .flatMap { it.alternativeRefreshRates }
                .map { it.roundToInt() }
                .filter { it > 0 }
                .distinct()
                .sorted()

            val allRates = (discreteRates + vrrAltRates)
                .distinct()
                .sorted()

            val standardSupport = STANDARD_REFRESH_TIERS_HZ.map { tierHz ->
                val directMatch = candidates.firstOrNull { mode ->
                    abs(mode.refreshRate - tierHz) < RATE_MATCH_TOLERANCE_HZ
                }
                val vrrMatch = directMatch ?: candidates.firstOrNull { mode ->
                    mode.alternativeRefreshRates.any { abs(it - tierHz) < RATE_MATCH_TOLERANCE_HZ }
                }
                DiscoveredRateSupport(
                    hz = tierHz,
                    isSupported = vrrMatch != null,
                    matchedModeId = vrrMatch?.modeId
                )
            }

            val supports60 = standardSupport.firstOrNull { it.hz == 60 }?.isSupported == true
            val supports30 = standardSupport.firstOrNull { it.hz == 30 }?.isSupported == true
            val isVrrCapable = telemetry.supportsArr || vrrAltRates.size > 1
            val minHz = allRates.minOrNull()?.toFloat() ?: telemetry.minHardwareHz
            val maxHz = allRates.maxOrNull()?.toFloat() ?: telemetry.peakHardwareHz
            val scopeLabel = if (preserveNativeResolution) "native-res" else "all-res"
            val summary = "Queried $querySource ($windowBoundsSummary): ${candidates.size} $scopeLabel mode(s) across $displayCount display(s)."

            return HardwareRefreshScanReport(
                scannedAtMillis = System.currentTimeMillis(),
                displayName = telemetry.displayName,
                nativeResolution = "${telemetry.nativeWidth}×${telemetry.nativeHeight}",
                windowBoundsSummary = windowBoundsSummary,
                querySource = querySource,
                displayCount = displayCount,
                modeCount = candidates.size,
                arrSupported = telemetry.supportsArr,
                isVrrCapable = isVrrCapable,
                minSupportedHz = minHz,
                maxSupportedHz = maxHz,
                discreteModeRatesHz = discreteRates,
                vrrAlternativeRatesHz = vrrAltRates,
                allSupportedRatesHz = allRates,
                standardRateSupport = standardSupport,
                discoveredModes = candidates,
                supports60Hz = supports60,
                supports30Hz = supports30,
                probeSummary = summary
            )
        }
    }
}
