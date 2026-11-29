package com.example

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.example.data.PreferencesBackupCodec
import com.example.display.DisplayCapabilitiesScanner
import com.example.display.AutomationPolicyEngine
import com.example.display.DisplayModeResolver
import com.example.display.FrameTimingAnalyzer
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryAnalyticsEngine
import com.example.display.TelemetryHistorySample
import com.example.display.TrendTimeWindow
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.AppPreferences
import com.example.model.AutomationPreferences
import com.example.model.AutomationRuleSource
import com.example.model.DevicePowerContext
import com.example.model.DisplayModeInfo
import com.example.model.DisplayTelemetry
import com.example.model.ExperimentalVrrSlideSpeed
import com.example.model.MotionAdaptivePhase
import com.example.model.PerAppRefreshRule
import com.example.model.RefreshTarget
import com.example.model.TargetAvailability
import com.example.model.ThemePreference
import com.example.service.BatteryThermalMonitor
import com.example.ui.AdaptiveHeightClass
import com.example.ui.AdaptiveLayoutInfo
import com.example.ui.AdaptiveWidthClass
import com.example.ui.AppTab
import com.example.ui.controllers.HardwareModesKey
import com.example.ui.theme.AmoledColorScheme
import com.example.ui.theme.asPitchBlackAmoled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayModeResolutionTest {

    private fun sampleTelemetry(
        activeModeId: Int = 1,
        activeRefreshRate: Float = 60f,
        activeWidth: Int = 1440,
        activeHeight: Int = 3200,
        systemMinSetting: Float? = 0f,
        systemPeakSetting: Float? = 120f
    ): DisplayTelemetry {
        val modes = listOf(
            DisplayModeInfo(1, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = activeModeId == 1),
            DisplayModeInfo(2, 1440, 3200, 90f, emptyList(), isNativeResolution = true, isActive = activeModeId == 2),
            DisplayModeInfo(3, 1440, 3200, 120f, listOf(60f, 90f, 120f), isNativeResolution = true, isActive = activeModeId == 3),
            DisplayModeInfo(4, 1440, 3200, 144f, emptyList(), isNativeResolution = true, isActive = activeModeId == 4),
            DisplayModeInfo(5, 1440, 3200, 165f, emptyList(), isNativeResolution = true, isActive = activeModeId == 5),
            DisplayModeInfo(6, 1080, 2400, 165f, emptyList(), isNativeResolution = false, isActive = activeModeId == 6)
        )
        return DisplayTelemetry(
            displayName = "OLED Panel",
            activeModeId = activeModeId,
            activeRefreshRate = activeRefreshRate,
            nativeWidth = 1440,
            nativeHeight = 3200,
            activeWidth = activeWidth,
            activeHeight = activeHeight,
            supportsArr = true,
            peakHardwareHz = 165f,
            minHardwareHz = 60f,
            supportedModes = modes,
            systemPeakSetting = systemPeakSetting,
            systemMinSetting = systemMinSetting,
            secureUserRefreshRate = null
        )
    }

    @Test
    fun fixed_refresh_targets_preserve_native_resolution() {
        val telemetry = sampleTelemetry()

        val mode90 = HiddenDisplayApiBridge.resolveTargetMode(telemetry, RefreshTarget.HZ_90, preserveNativeResolution = true)
        val mode120 = HiddenDisplayApiBridge.resolveTargetMode(telemetry, RefreshTarget.HZ_120, preserveNativeResolution = true)
        val mode144 = HiddenDisplayApiBridge.resolveTargetMode(telemetry, RefreshTarget.HZ_144, preserveNativeResolution = true)
        val mode165 = HiddenDisplayApiBridge.resolveTargetMode(telemetry, RefreshTarget.HZ_165, preserveNativeResolution = true)

        assertEquals(2, mode90?.modeId)
        assertEquals(3, mode120?.modeId)
        assertEquals(4, mode144?.modeId)
        assertEquals(5, mode165?.modeId)
        assertTrue(mode165?.isNativeResolution == true)
    }

    @Test
    fun arr_target_selects_native_vrr_mode() {
        val telemetry = sampleTelemetry()

        val arrMode = HiddenDisplayApiBridge.resolveTargetMode(telemetry, RefreshTarget.ARR, preserveNativeResolution = true)
        assertNotNull(arrMode)
        assertEquals(3, arrMode?.modeId)
        assertTrue(arrMode?.isNativeResolution == true)
    }

    @Test
    fun adaptive_60_90_target_prefers_native_90hz_or_vrr_mode_and_bounds() {
        val telemetry = sampleTelemetry()
        val mode6090 = HiddenDisplayApiBridge.resolveTargetMode(
            telemetry,
            RefreshTarget.ADAPTIVE_60_90,
            preserveNativeResolution = true
        )

        assertNotNull(mode6090)
        assertEquals(2, mode6090?.modeId)
        assertTrue(mode6090?.isNativeResolution == true)
        assertEquals(60f, RefreshTarget.ADAPTIVE_60_90.effectiveMinHz())
        assertEquals(90f, RefreshTarget.ADAPTIVE_60_90.effectivePeakHz(telemetry.peakHardwareHz))

        val availability = HiddenDisplayApiBridge.computeTargetAvailability(telemetry, preserveNativeResolution = true)
        assertTrue(availability[RefreshTarget.ADAPTIVE_60_90]?.isHardwareSupported == true)
        assertEquals(2, availability[RefreshTarget.ADAPTIVE_60_90]?.matchedModeId)
    }

    @Test
    fun motion_adaptive_idle_phase_preserves_vrr_mode_when_60hz_supported_and_tracks_drift() {
        val vrrTelemetry = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 60f,
            systemMinSetting = 60f,
            systemPeakSetting = 60f
        )
        val resolvedIdleMode = HiddenDisplayApiBridge.resolveEffectiveMode(
            telemetry = vrrTelemetry,
            target = RefreshTarget.ADAPTIVE_60_90,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.STATIC_60.ceilingHz
        )
        assertEquals(3, resolvedIdleMode?.modeId)

        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = vrrTelemetry,
                target = RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true,
                motionPhase = MotionAdaptivePhase.STATIC_60
            )
        )

        val driftedAboveIdleCeiling = sampleTelemetry(
            activeModeId = 2,
            activeRefreshRate = 90f,
            systemMinSetting = 60f,
            systemPeakSetting = 90f
        )
        assertTrue(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = driftedAboveIdleCeiling,
                target = RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true,
                motionPhase = MotionAdaptivePhase.STATIC_60
            )
        )
    }

    @Test
    fun adaptive_60_90_drift_ignores_natural_60hz_static_step_down_but_catches_bound_drift() {
        val staticAt60 = sampleTelemetry(
            activeModeId = 2,
            activeRefreshRate = 60f,
            systemMinSetting = 60f,
            systemPeakSetting = 90f
        )
        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                staticAt60,
                RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true
            )
        )

        val motionAt90 = sampleTelemetry(
            activeModeId = 2,
            activeRefreshRate = 90f,
            systemMinSetting = 60f,
            systemPeakSetting = 90f
        )
        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                motionAt90,
                RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true
            )
        )

        val driftedPeak = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 120f,
            systemMinSetting = 60f,
            systemPeakSetting = 120f
        )
        assertTrue(
            HiddenDisplayApiBridge.detectDrift(
                driftedPeak,
                RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true
            )
        )
    }

    @Test
    fun arr_and_fixed_drift_detection_respects_bounds_and_power_saver() {
        val arrIdle = sampleTelemetry(
            activeModeId = 1,
            activeRefreshRate = 60f,
            systemMinSetting = 0f,
            systemPeakSetting = 165f
        )
        assertFalse(HiddenDisplayApiBridge.detectDrift(arrIdle, RefreshTarget.ARR, preserveNativeResolution = true))

        val fixedPowerSaver = sampleTelemetry(
            activeModeId = 1,
            activeRefreshRate = 60f,
            systemMinSetting = 60f,
            systemPeakSetting = 60f
        )
        assertTrue(HiddenDisplayApiBridge.detectDrift(fixedPowerSaver, RefreshTarget.HZ_120, preserveNativeResolution = true))
    }

    @Test
    fun panels_without_native_90hz_step_avoid_60hz_trap_during_motion_phase() {
        val no90PanelModes = listOf(
            DisplayModeInfo(1, 1220, 2712, 60.0f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1220, 2712, 120.00001f, emptyList(), isNativeResolution = true, isActive = true),
            DisplayModeInfo(3, 1220, 2712, 144.00002f, emptyList(), isNativeResolution = true, isActive = false)
        )
        val no90Telemetry = DisplayTelemetry(
            displayName = "144 Hz OLED",
            activeModeId = 2,
            activeRefreshRate = 120.00001f,
            nativeWidth = 1220,
            nativeHeight = 2712,
            activeWidth = 1220,
            activeHeight = 2712,
            supportsArr = true,
            peakHardwareHz = 144.00002f,
            minHardwareHz = 60.0f,
            supportedModes = no90PanelModes,
            systemPeakSetting = 120.0f,
            systemMinSetting = 60.0f,
            secureUserRefreshRate = null
        )

        assertEquals(90f, HiddenDisplayApiBridge.resolveMotion90CeilingHz(sampleTelemetry(), preserveNativeResolution = true))
        assertFalse(HiddenDisplayApiBridge.hasNative90HzStep(no90Telemetry, preserveNativeResolution = true))

        val ceiling = HiddenDisplayApiBridge.resolveMotion90CeilingHz(no90Telemetry, preserveNativeResolution = true)
        assertTrue(ceiling >= 119f && ceiling <= 121f)

        val resolvedMotionMode = HiddenDisplayApiBridge.resolveTargetMode(
            no90Telemetry,
            RefreshTarget.ADAPTIVE_60_90,
            preserveNativeResolution = true
        )
        assertEquals(2, resolvedMotionMode?.modeId)

        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = no90Telemetry,
                target = RefreshTarget.ADAPTIVE_60_90,
                preserveNativeResolution = true,
                motionPhase = MotionAdaptivePhase.MOTION_90
            )
        )
    }

    @Test
    fun sixty_and_thirty_hz_profiles_require_hardware_support_and_scanner_reports_them() {
        val telemetryWith60Only = sampleTelemetry()
        val availability60Only = HiddenDisplayApiBridge.computeTargetAvailability(
            telemetryWith60Only,
            preserveNativeResolution = true
        )
        assertTrue(RefreshTarget.HZ_60.requiresHardwareSupportToEnable)
        assertTrue(RefreshTarget.HZ_30.requiresHardwareSupportToEnable)
        assertTrue(RefreshTarget.HZ_120.requiresHardwareSupportToEnable)

        assertTrue(availability60Only[RefreshTarget.HZ_60]?.isHardwareSupported == true)
        assertFalse(availability60Only[RefreshTarget.HZ_30]?.isHardwareSupported == true)

        val scan60Only = HiddenDisplayApiBridge.scanHardwareRefreshSupport(
            telemetry = telemetryWith60Only,
            preserveNativeResolution = true,
            displayCount = 1
        )
        assertTrue(scan60Only.supports60Hz)
        assertFalse(scan60Only.supports30Hz)
        assertEquals(listOf(60, 90, 120, 144, 165), scan60Only.allSupportedRatesHz)

        val vrrWith30Modes = listOf(
            DisplayModeInfo(1, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1440, 3200, 120f, listOf(30f, 60f, 120f), isNativeResolution = true, isActive = true)
        )
        val vrr30Telemetry = telemetryWith60Only.copy(supportedModes = vrrWith30Modes)
        val availabilityWith30 = HiddenDisplayApiBridge.computeTargetAvailability(
            vrr30Telemetry,
            preserveNativeResolution = true
        )
        assertTrue(availabilityWith30[RefreshTarget.HZ_60]?.isHardwareSupported == true)
        assertTrue(availabilityWith30[RefreshTarget.HZ_30]?.isHardwareSupported == true)
        assertEquals(2, availabilityWith30[RefreshTarget.HZ_30]?.matchedModeId)

        val scanWith30 = HiddenDisplayApiBridge.scanHardwareRefreshSupport(
            telemetry = vrr30Telemetry,
            preserveNativeResolution = true,
            displayCount = 1
        )
        assertTrue(scanWith30.supports60Hz)
        assertTrue(scanWith30.supports30Hz)
        assertTrue(scanWith30.allSupportedRatesHz.containsAll(listOf(30, 60, 120)))
    }

    @Test
    fun motion_adaptive_effective_ceiling_and_resolution_scope_avoid_conflicts() {
        val mixedResModes = listOf(
            DisplayModeInfo(1, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1440, 3200, 120f, emptyList(), isNativeResolution = true, isActive = true),
            DisplayModeInfo(3, 1080, 2400, 30f, emptyList(), isNativeResolution = false, isActive = false)
        )
        val mixedTelemetry = DisplayTelemetry(
            displayName = "120 Hz Mixed Panel",
            activeModeId = 2,
            activeRefreshRate = 120f,
            nativeWidth = 1440,
            nativeHeight = 3200,
            activeWidth = 1440,
            activeHeight = 3200,
            supportsArr = false,
            peakHardwareHz = 120f,
            minHardwareHz = 60f,
            supportedModes = mixedResModes,
            systemPeakSetting = 120f,
            systemMinSetting = 60f,
            secureUserRefreshRate = null
        )

        val motionCeiling = HiddenDisplayApiBridge.effectiveTargetPeakHz(
            target = RefreshTarget.ADAPTIVE_60_90,
            telemetry = mixedTelemetry,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz
        )
        val idleCeiling = HiddenDisplayApiBridge.effectiveTargetPeakHz(
            target = RefreshTarget.ADAPTIVE_60_90,
            telemetry = mixedTelemetry,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.STATIC_60.ceilingHz
        )
        assertEquals(120f, motionCeiling)
        assertEquals(60f, idleCeiling)

        val nativeAvail = HiddenDisplayApiBridge.computeTargetAvailability(mixedTelemetry, preserveNativeResolution = true)
        val anyResAvail = HiddenDisplayApiBridge.computeTargetAvailability(mixedTelemetry, preserveNativeResolution = false)
        assertFalse(nativeAvail[RefreshTarget.HZ_30]?.isHardwareSupported == true)
        assertTrue(anyResAvail[RefreshTarget.HZ_30]?.isHardwareSupported == true)
    }

    @Test
    fun display_capabilities_scanner_detects_all_standard_tiers_and_discovered_modes() {
        val fullSpectrumModes = listOf(
            DisplayModeInfo(1, 1440, 3200, 30f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(3, 1440, 3200, 90f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(4, 1440, 3200, 120f, listOf(48f, 60f, 90f, 120f), isNativeResolution = true, isActive = true),
            DisplayModeInfo(5, 1440, 3200, 144f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(6, 1440, 3200, 165f, emptyList(), isNativeResolution = true, isActive = false)
        )
        val fullTelemetry = sampleTelemetry().copy(supportedModes = fullSpectrumModes)
        val report = DisplayCapabilitiesScanner.scanFromTelemetry(
            telemetry = fullTelemetry,
            preserveNativeResolution = true,
            displayCount = 1,
            windowBoundsSummary = "WindowMetrics 1440×3200"
        )

        assertEquals(6, report.discoveredModes.size)
        assertTrue(report.allSupportedRatesHz.containsAll(listOf(30, 48, 60, 90, 120, 144, 165)))
        assertEquals(6, report.standardRateSupport.size)
        assertTrue(report.standardRateSupport.all { it.isSupported })
        assertTrue(report.supports30Hz)
        assertTrue(report.supports60Hz)
        assertTrue(report.probeSummary.contains("WindowManager + Display.Mode"))
    }

    @Test
    fun diagnostics_export_contains_system_health_header_and_iae_tracking() {
        CrashLogger.clearLogs()
        CrashLogger.recordDiagnosticSelfTest()
        val report = CrashLogger.buildExportableReport()
        assertTrue(report.contains("HzPulse System Health & Diagnostics Report"))
        assertTrue(report.contains("Tracked IllegalArgumentException Count: 1"))
        CrashLogger.clearLogs()
    }

    @Test
    fun amoled_theme_preference_and_dynamic_color_defaults_resolve_correctly() {
        assertEquals(ThemePreference.AMOLED, ThemePreference.fromId("amoled"))
        assertEquals("AMOLED Black", ThemePreference.AMOLED.label)
        assertEquals(ThemePreference.SYSTEM, ThemePreference.fromId("unknown"))
        assertEquals(listOf(ThemePreference.SYSTEM, ThemePreference.LIGHT, ThemePreference.DARK, ThemePreference.AMOLED), ThemePreference.entries)
        assertTrue(AppPreferences().useDynamicColor)

        val customPrimary = Color(0xFFCC99FF)
        val dynamicBase = darkColorScheme(primary = customPrimary)
        val dynamicAmoled = dynamicBase.asPitchBlackAmoled()
        assertEquals(Color.Black, dynamicAmoled.background)
        assertEquals(Color.Black, dynamicAmoled.surface)
        assertEquals(Color.Black, dynamicAmoled.surfaceContainerLowest)
        assertEquals(Color.Black, dynamicAmoled.surfaceContainerLow)
        assertEquals(customPrimary, dynamicAmoled.primary)

        assertEquals(Color.Black, AmoledColorScheme.background)
        assertEquals(Color.Black, AmoledColorScheme.surface)
        assertEquals(Color.Black, AmoledColorScheme.surfaceContainerLow)
    }

    @Test
    fun frame_timing_analyzer_detects_smooth_jank_and_dropped_frames_accurately() {
        val analyzer = FrameTimingAnalyzer(maxSamples = 10)

        // Smooth 120 Hz frames (~8.33 ms budget)
        repeat(4) {
            val sample = analyzer.recordFrameInterval(frameDurationMs = 8.33f, targetHz = 120f)
            assertNotNull(sample)
            assertFalse(sample!!.isJank)
            assertEquals(0, sample.droppedFrames)
        }

        // Slight jank (> 1.35 * 8.33 = 11.25 ms, <= 1.85 * 8.33 = 15.4 ms)
        val jankSample = analyzer.recordFrameInterval(frameDurationMs = 13.0f, targetHz = 120f)
        assertNotNull(jankSample)
        assertTrue(jankSample!!.isJank)
        assertEquals(0, jankSample.droppedFrames)

        // Severe dropped frame (~25 ms at 120 Hz -> 2 dropped vsync intervals)
        val droppedSample = analyzer.recordFrameInterval(frameDurationMs = 25.0f, targetHz = 120f)
        assertNotNull(droppedSample)
        assertTrue(droppedSample!!.isJank)
        assertEquals(2, droppedSample.droppedFrames)

        val snap = analyzer.snapshot(fallbackTargetHz = 120f)
        assertEquals(6, snap.samples.size)
        assertEquals(2, snap.jankCount)
        assertEquals(2, snap.droppedFrameCount)
        assertTrue(snap.stabilityPercent in 1..95)
        assertTrue(snap.worstFrameTimeMs >= 25.0f)

        analyzer.reset()
        val cleared = analyzer.snapshot(fallbackTargetHz = 120f)
        assertTrue(cleared.samples.isEmpty())
        assertEquals(0, cleared.jankCount)
        assertEquals(0, cleared.droppedFrameCount)
    }

    @Test
    fun frame_timing_is_off_by_default_and_navigation_tabs_include_trends_settings_and_guide() {
        assertFalse(AppPreferences().frameTimingEnabled)
        assertEquals(
            listOf(AppTab.CONTROL, AppTab.TRENDS, AppTab.SETTINGS, AppTab.GUIDE, AppTab.LOGS),
            AppTab.entries
        )
    }

    @Test
    fun display_mode_resolver_matches_bridge_and_resolves_non90_panel_ceiling() {
        val no90Modes = listOf(
            DisplayModeInfo(1, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1440, 3200, 120f, emptyList(), isNativeResolution = true, isActive = true),
            DisplayModeInfo(3, 1440, 3200, 144f, emptyList(), isNativeResolution = true, isActive = false)
        )
        val telemetry = sampleTelemetry(activeModeId = 2, activeRefreshRate = 120f).copy(
            peakHardwareHz = 144f,
            supportedModes = no90Modes
        )

        val resolverMotionPeak = DisplayModeResolver.effectiveTargetPeakHz(
            target = RefreshTarget.ADAPTIVE_60_90,
            telemetry = telemetry,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz
        )
        val bridgeMotionPeak = HiddenDisplayApiBridge.effectiveTargetPeakHz(
            target = RefreshTarget.ADAPTIVE_60_90,
            telemetry = telemetry,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz
        )
        assertEquals(120f, resolverMotionPeak)
        assertEquals(resolverMotionPeak, bridgeMotionPeak)

        val resolverIdlePeak = DisplayModeResolver.effectiveTargetPeakHz(
            target = RefreshTarget.ADAPTIVE_60_90,
            telemetry = telemetry,
            preserveNativeResolution = true,
            ceilingHzOverride = MotionAdaptivePhase.STATIC_60.ceilingHz
        )
        assertEquals(60f, resolverIdlePeak)

        val resolvedMode = DisplayModeResolver.resolveTargetMode(
            telemetry = telemetry,
            target = RefreshTarget.ADAPTIVE_60_90,
            preserveNativeResolution = true
        )
        assertEquals(2, resolvedMode?.modeId)
    }

    @Test
    fun frame_timing_analyzer_ring_buffer_wraparound_computes_exact_metrics() {
        val analyzer = FrameTimingAnalyzer(maxSamples = 5)

        // Push 3 initial frames that will be evicted once 5 newer frames arrive
        repeat(3) {
            analyzer.recordFrameInterval(frameDurationMs = 50.0f, targetHz = 60f)
        }

        // Push 5 newer frames: 4 smooth (~16.67ms) + 1 jank (28.0ms)
        val newest = listOf(16.67f, 16.67f, 28.0f, 16.67f, 16.67f)
        newest.forEach { dt ->
            analyzer.recordFrameInterval(frameDurationMs = dt, targetHz = 60f)
        }

        val snap = analyzer.snapshot(fallbackTargetHz = 60f)
        assertEquals(5, snap.samples.size)
        // Old 50ms evicted frames must not pollute worst/p95/jank counts
        assertEquals(28.0f, snap.worstFrameTimeMs, 0.05f)
        assertEquals(28.0f, snap.p95FrameTimeMs, 0.05f)
        assertEquals(1, snap.jankCount)
        assertEquals(0, snap.droppedFrameCount)
        assertTrue(snap.stabilityPercent in 70..90)
        assertEquals(8L, snap.totalObservedFrames)
        assertEquals(16.67f, snap.samples.last().frameDurationMs, 0.05f)
        assertEquals(60f, snap.currentHz, 0.2f)
        assertTrue(snap.averageHz in 45f..60f)
    }

    @Test
    fun vrr_supported_profile_selects_widest_vrr_mode_and_gates_non_vrr_panels() {
        assertTrue(RefreshTarget.VRR_SUPPORTED.requiresHardwareSupportToEnable)
        assertTrue(RefreshTarget.VRR_SUPPORTED.isRangedAdaptive)
        assertEquals(RefreshTarget.VRR_SUPPORTED, RefreshTarget.fromId("vrr"))

        // Panel with VRR mode #3 supporting [60, 90, 120] Hz
        val vrrTelemetry = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 90f,
            systemMinSetting = 60f,
            systemPeakSetting = 120f
        )

        val resolvedMode = DisplayModeResolver.resolveTargetMode(
            telemetry = vrrTelemetry,
            target = RefreshTarget.VRR_SUPPORTED,
            preserveNativeResolution = true
        )
        assertNotNull(resolvedMode)
        assertEquals(3, resolvedMode?.modeId)
        assertTrue(resolvedMode?.isNativeResolution == true)

        val range = HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
            telemetry = vrrTelemetry,
            preserveNativeResolution = true
        )
        assertNotNull(range)
        assertEquals(60f, range!!.first, 0.1f)
        assertEquals(120f, range.second, 0.1f)
        assertEquals(
            60f,
            HiddenDisplayApiBridge.effectiveTargetMinHz(
                RefreshTarget.VRR_SUPPORTED,
                vrrTelemetry,
                preserveNativeResolution = true
            ),
            0.1f
        )
        assertEquals(
            120f,
            HiddenDisplayApiBridge.effectiveTargetPeakHz(
                RefreshTarget.VRR_SUPPORTED,
                vrrTelemetry,
                preserveNativeResolution = true
            ),
            0.1f
        )

        val availability = HiddenDisplayApiBridge.computeTargetAvailability(
            telemetry = vrrTelemetry,
            preserveNativeResolution = true
        )
        val vrrAvailability = availability[RefreshTarget.VRR_SUPPORTED]
        assertNotNull(vrrAvailability)
        assertTrue(vrrAvailability!!.isHardwareSupported)
        assertEquals(3, vrrAvailability.matchedModeId)
        assertTrue(vrrAvailability.detailBadge?.contains("VRR 60–120 Hz") == true)

        // Fixed 60 Hz non-VRR panel must report VRR_SUPPORTED as unavailable
        val fixed60Telemetry = DisplayTelemetry(
            displayName = "Fixed 60 Hz LCD",
            activeModeId = 1,
            activeRefreshRate = 60f,
            nativeWidth = 1080,
            nativeHeight = 2400,
            activeWidth = 1080,
            activeHeight = 2400,
            supportsArr = false,
            peakHardwareHz = 60f,
            minHardwareHz = 60f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, emptyList(), isNativeResolution = true, isActive = true)
            ),
            systemPeakSetting = 60f,
            systemMinSetting = 60f,
            secureUserRefreshRate = null
        )
        assertEquals(
            null,
            HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
                telemetry = fixed60Telemetry,
                preserveNativeResolution = true
            )
        )
        val fixedAvailability = HiddenDisplayApiBridge.computeTargetAvailability(
            telemetry = fixed60Telemetry,
            preserveNativeResolution = true
        )[RefreshTarget.VRR_SUPPORTED]
        assertNotNull(fixedAvailability)
        assertFalse(fixedAvailability!!.isHardwareSupported)
        assertEquals(null, fixedAvailability.matchedModeId)
    }

    @Test
    fun vrr_supported_drift_allows_in_range_scaling_and_flags_ceiling_or_bound_drift() {
        val inRangeAt60 = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 60f,
            systemMinSetting = 60f,
            systemPeakSetting = 120f
        )
        val inRangeAt120 = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 120f,
            systemMinSetting = 60f,
            systemPeakSetting = 120f
        )
        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = inRangeAt60,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true
            )
        )
        assertFalse(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = inRangeAt120,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true
            )
        )

        val driftedPeakSetting = sampleTelemetry(
            activeModeId = 3,
            activeRefreshRate = 60f,
            systemMinSetting = 60f,
            systemPeakSetting = 60f
        )
        assertTrue(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = driftedPeakSetting,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true
            )
        )

        val overshotCeiling = sampleTelemetry(
            activeModeId = 5,
            activeRefreshRate = 165f,
            systemMinSetting = 60f,
            systemPeakSetting = 120f
        )
        assertTrue(
            HiddenDisplayApiBridge.detectDrift(
                telemetry = overshotCeiling,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true
            )
        )
    }

    @Test
    fun vrr_optimizer_filters_degenerate_single_rate_modes_and_analyzes_ltpo_presets() {
        // Degenerate OEM mode listing only its own rate [60f] must NOT trigger false VRR support
        val degenerateFixedTelemetry = DisplayTelemetry(
            displayName = "Echo-60 Panel",
            activeModeId = 1,
            activeRefreshRate = 60f,
            nativeWidth = 1080,
            nativeHeight = 2400,
            activeWidth = 1080,
            activeHeight = 2400,
            supportsArr = false,
            peakHardwareHz = 60f,
            minHardwareHz = 60f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, listOf(60f), isNativeResolution = true, isActive = true)
            ),
            systemPeakSetting = 60f,
            systemMinSetting = 60f,
            secureUserRefreshRate = null
        )
        assertFalse(DisplayModeResolver.hasDistinctVrrRates(degenerateFixedTelemetry.supportedModes.first()))
        val degenerateProfile = DisplayModeResolver.analyzeVrrProfile(degenerateFixedTelemetry, preserveNativeResolution = true)
        assertFalse(degenerateProfile.isSupported)
        assertFalse(
            DisplayModeResolver.computeTargetAvailability(degenerateFixedTelemetry, true)[RefreshTarget.VRR_SUPPORTED]
                ?.isHardwareSupported == true
        )

        // LTPO VRR panel supporting 24 / 30 / 48 / 60 / 90 / 120 Hz
        val ltpoMode = DisplayModeInfo(
            modeId = 4,
            width = 1440,
            height = 3120,
            refreshRate = 120f,
            alternativeRefreshRates = listOf(24f, 30f, 48f, 60f, 90f, 120f),
            isNativeResolution = true,
            isActive = true
        )
        val ltpoTelemetry = sampleTelemetry(
            activeModeId = 4,
            activeRefreshRate = 60f,
            systemMinSetting = 24f,
            systemPeakSetting = 90f
        ).copy(
            nativeWidth = 1440,
            nativeHeight = 3120,
            activeWidth = 1440,
            activeHeight = 3120,
            minHardwareHz = 24f,
            peakHardwareHz = 120f,
            supportedModes = listOf(ltpoMode)
        )

        val fullProfile = DisplayModeResolver.analyzeVrrProfile(ltpoTelemetry, preserveNativeResolution = true)
        assertTrue(fullProfile.isSupported)
        assertTrue(fullProfile.isSeamlessVrr)
        assertTrue(fullProfile.isLtpoLikely)
        assertEquals(listOf(24, 30, 48, 60, 90, 120), fullProfile.supportedStepsHz)
        assertEquals(24f, fullProfile.effectiveMinHz, 0.1f)
        assertEquals(120f, fullProfile.effectiveMaxHz, 0.1f)

        // Battery Saver preset caps ceiling at 90 Hz while preserving 24 Hz floor
        val batteryBounds = DisplayModeResolver.resolveVrrPresetBounds(fullProfile, com.example.model.VrrPreset.BATTERY_SAVER)
        assertEquals(0f, batteryBounds.first, 0.1f)
        assertEquals(90f, batteryBounds.second, 0.1f)

        // Anti-Flicker preset raises floor to 60 Hz while keeping full 120 Hz peak
        val antiFlickerBounds = DisplayModeResolver.resolveVrrPresetBounds(fullProfile, com.example.model.VrrPreset.ANTI_FLICKER)
        assertEquals(60f, antiFlickerBounds.first, 0.1f)
        assertEquals(0f, antiFlickerBounds.second, 0.1f)

        val batteryProfile = DisplayModeResolver.analyzeVrrProfile(
            telemetry = ltpoTelemetry,
            preserveNativeResolution = true,
            vrrMinHzOverride = batteryBounds.first,
            vrrMaxHzOverride = batteryBounds.second
        )
        assertEquals(24f, batteryProfile.effectiveMinHz, 0.1f)
        assertEquals(90f, batteryProfile.effectiveMaxHz, 0.1f)

        // Drift detection respects custom 24–90 Hz battery bounds
        assertFalse(
            DisplayModeResolver.detectDrift(
                telemetry = ltpoTelemetry,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true,
                vrrMinHzOverride = 0f,
                vrrMaxHzOverride = 90f
            )
        )
        val overshotCustomCap = ltpoTelemetry.copy(activeRefreshRate = 120f)
        assertTrue(
            DisplayModeResolver.detectDrift(
                telemetry = overshotCustomCap,
                target = RefreshTarget.VRR_SUPPORTED,
                preserveNativeResolution = true,
                vrrMinHzOverride = 0f,
                vrrMaxHzOverride = 90f
            )
        )
    }

    @Test
    fun telemetry_analytics_engine_computes_vrr_power_comparison_and_excludes_charging_spikes() {
        val now = 10_000_000L
        val samples = listOf(
            // Older sample outside 15m window (should be excluded for LAST_15_MIN)
            TelemetryHistorySample(
                timestampMillis = now - 30L * 60_000L,
                refreshRateHz = 120f,
                targetId = RefreshTarget.HZ_120.id,
                targetLabel = RefreshTarget.HZ_120.label,
                batteryPercent = 90,
                powerDrawMw = 4200f,
                currentMa = 1050f,
                temperatureC = 36.0f,
                isCharging = false
            ),
            // Fixed 120 Hz discharging samples (~3000 mW)
            TelemetryHistorySample(
                timestampMillis = now - 10L * 60_000L,
                refreshRateHz = 120f,
                targetId = RefreshTarget.HZ_120.id,
                targetLabel = RefreshTarget.HZ_120.label,
                batteryPercent = 85,
                powerDrawMw = 3000f,
                currentMa = 750f,
                temperatureC = 35.5f,
                isCharging = false
            ),
            // Fixed 120 Hz charging spike (must not inflate discharge average)
            TelemetryHistorySample(
                timestampMillis = now - 8L * 60_000L,
                refreshRateHz = 120f,
                targetId = RefreshTarget.HZ_120.id,
                targetLabel = RefreshTarget.HZ_120.label,
                batteryPercent = 86,
                powerDrawMw = 9500f,
                currentMa = 2200f,
                temperatureC = 38.0f,
                isCharging = true
            ),
            // VRR Supported discharging samples (~1800 mW -> 40% savings vs 3000 mW)
            TelemetryHistorySample(
                timestampMillis = now - 4L * 60_000L,
                refreshRateHz = 48f,
                targetId = RefreshTarget.VRR_SUPPORTED.id,
                targetLabel = RefreshTarget.VRR_SUPPORTED.label,
                batteryPercent = 84,
                powerDrawMw = 1600f,
                currentMa = 410f,
                temperatureC = 33.0f,
                isCharging = false
            ),
            TelemetryHistorySample(
                timestampMillis = now - 2L * 60_000L,
                refreshRateHz = 96f,
                targetId = RefreshTarget.VRR_SUPPORTED.id,
                targetLabel = RefreshTarget.VRR_SUPPORTED.label,
                batteryPercent = 83,
                powerDrawMw = 2000f,
                currentMa = 510f,
                temperatureC = 33.4f,
                isCharging = false
            )
        )

        val snap15m = TelemetryAnalyticsEngine.buildSnapshot(
            allSamples = samples,
            window = TrendTimeWindow.LAST_15_MIN,
            nowMillis = now
        )
        assertEquals(4, snap15m.samples.size)
        assertEquals(5, snap15m.totalRecordedCount)
        assertEquals(2, snap15m.profileSummaries.size)

        // Most efficient profile first: VRR Supported (1800 mW vs 3000 mW = -40%)
        val best = snap15m.profileSummaries.first()
        assertEquals(RefreshTarget.VRR_SUPPORTED.id, best.targetId)
        assertEquals(1800f, best.avgPowerMw, 1f)
        assertEquals(72f, best.avgRefreshHz, 0.5f)
        assertEquals(48f, best.minRefreshHz, 0.1f)
        assertEquals(96f, best.maxRefreshHz, 0.1f)
        assertEquals(-40, best.deltaVsPeakPercent)

        val peak = snap15m.profileSummaries.last()
        assertEquals(RefreshTarget.HZ_120.id, peak.targetId)
        assertEquals(3000f, peak.avgPowerMw, 1f)
        assertEquals(0, peak.deltaVsPeakPercent)

        assertEquals(RefreshTarget.VRR_SUPPORTED.label, snap15m.mostEfficientProfileLabel)
        assertEquals(40, snap15m.estimatedSavingsPercent)

        val emptySnap = TelemetryAnalyticsEngine.buildSnapshot(emptyList(), TrendTimeWindow.ALL, now)
        assertTrue(emptySnap.samples.isEmpty())
        assertTrue(emptySnap.profileSummaries.isEmpty())
        assertEquals(null, emptySnap.mostEfficientProfileLabel)
    }

    @Test
    fun crash_logger_export_includes_context_header_and_storage_stats_reflect_logged_entries() {
        CrashLogger.clearLogs()
        CrashLogger.log(
            category = LogCategory.CRASH,
            severity = LogSeverity.ERROR,
            title = "Test Crash Capture",
            message = "Simulated crash capture for export verification"
        )
        val stats = CrashLogger.computeStorageStats()
        assertTrue(stats.eventEntryCount >= 1)

        val export = CrashLogger.buildExportableReport(
            extraContextHeader = "Active Profile: VRR Supported\nVRR Window: 24–120 Hz"
        )
        assertTrue(export.contains("Active Profile: VRR Supported"))
        assertTrue(export.contains("VRR Window: 24–120 Hz"))
        assertTrue(export.contains("Test Crash Capture"))

        CrashLogger.clearLogs()
        assertEquals(0, CrashLogger.computeStorageStats().eventEntryCount)
    }

    @Test
    fun automation_policy_engine_enforces_precedence_and_hysteresis_correctly() {
        val prefs = AutomationPreferences(
            perAppRulesEnabled = true,
            perAppRules = listOf(
                PerAppRefreshRule("com.example.game", "Hyper Racer", RefreshTarget.HZ_120),
                PerAppRefreshRule("com.example.video", "StreamTube", RefreshTarget.HZ_60)
            ),
            lowBatteryRuleEnabled = true,
            lowBatteryThresholdPct = 20,
            lowBatteryTarget = RefreshTarget.HZ_60,
            chargingBoostEnabled = true,
            chargingBoostTarget = RefreshTarget.VRR_SUPPORTED,
            thermalGuardEnabled = true,
            thermalThresholdC = 40f,
            thermalTarget = RefreshTarget.HZ_60
        )

        // 1. Per-app rule wins under normal power & thermal conditions
        val perApp = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.ARR,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 70, isCharging = false, temperatureC = 33f, hasValidReading = true),
            foregroundPackage = "com.example.game"
        )
        assertEquals(AutomationRuleSource.PER_APP, perApp.source)
        assertEquals(RefreshTarget.HZ_120, perApp.effectiveTarget)

        // 2. Charging boost overrides per-app rule when plugged in below thermal threshold
        val charging = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.ARR,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 70, isCharging = true, temperatureC = 34f, hasValidReading = true),
            foregroundPackage = "com.example.video"
        )
        assertEquals(AutomationRuleSource.CHARGING_BOOST, charging.source)
        assertEquals(RefreshTarget.VRR_SUPPORTED, charging.effectiveTarget)

        // 3. Low battery engages at <= 20% and stays latched at 22% (hysteresis +3%), releases at 23%
        val lowEngaged = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 20, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game"
        )
        assertEquals(AutomationRuleSource.LOW_BATTERY, lowEngaged.source)
        assertTrue(lowEngaged.lowBatteryLatched)
        assertEquals(RefreshTarget.HZ_60, lowEngaged.effectiveTarget)

        val lowStillLatched = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 22, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            prevLowBatteryLatched = true
        )
        assertEquals(AutomationRuleSource.LOW_BATTERY, lowStillLatched.source)
        assertTrue(lowStillLatched.lowBatteryLatched)

        val lowReleased = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 23, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            prevLowBatteryLatched = true
        )
        assertEquals(AutomationRuleSource.PER_APP, lowReleased.source)
        assertFalse(lowReleased.lowBatteryLatched)

        // 4. Thermal guard beats even charging boost at >= 40°C, stays latched at 38.5°C, releases at 38.0°C
        val thermalHot = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = true, temperatureC = 40.5f, hasValidReading = true),
            foregroundPackage = "com.example.game"
        )
        assertEquals(AutomationRuleSource.THERMAL_GUARD, thermalHot.source)
        assertTrue(thermalHot.thermalLatched)
        assertEquals(RefreshTarget.HZ_60, thermalHot.effectiveTarget)

        val thermalLatched = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = true, temperatureC = 38.5f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            prevThermalLatched = true
        )
        assertEquals(AutomationRuleSource.THERMAL_GUARD, thermalLatched.source)
        assertTrue(thermalLatched.thermalLatched)

        val thermalCooled = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = true, temperatureC = 38.0f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            prevThermalLatched = true
        )
        assertEquals(AutomationRuleSource.CHARGING_BOOST, thermalCooled.source)
        assertFalse(thermalCooled.thermalLatched)
    }

    @Test
    fun quick_tile_cycle_filters_unsupported_hardware_and_rules_round_trip_cleanly() {
        assertTrue(AutomationPolicyEngine.isTransientOverlayPackage("com.android.systemui"))
        assertTrue(AutomationPolicyEngine.isTransientOverlayPackage("com.google.android.inputmethod.latin"))
        assertFalse(AutomationPolicyEngine.isTransientOverlayPackage("com.google.android.youtube"))

        val availability = mapOf(
            RefreshTarget.VRR_SUPPORTED to TargetAvailability(null, isHardwareSupported = false),
            RefreshTarget.ARR to TargetAvailability(1, isHardwareSupported = true),
            RefreshTarget.HZ_120 to TargetAvailability(2, isHardwareSupported = true),
            RefreshTarget.HZ_60 to TargetAvailability(3, isHardwareSupported = true)
        )
        val configured = listOf(RefreshTarget.VRR_SUPPORTED, RefreshTarget.ARR, RefreshTarget.HZ_120, RefreshTarget.HZ_60)
        // VRR_SUPPORTED is unsupported, so cycling from ARR -> HZ_120 -> HZ_60 -> ARR
        assertEquals(
            RefreshTarget.HZ_120,
            AutomationPolicyEngine.resolveNextQuickTileTarget(RefreshTarget.ARR, configured, availability)
        )
        assertEquals(
            RefreshTarget.HZ_60,
            AutomationPolicyEngine.resolveNextQuickTileTarget(RefreshTarget.HZ_120, configured, availability)
        )
        assertEquals(
            RefreshTarget.ARR,
            AutomationPolicyEngine.resolveNextQuickTileTarget(RefreshTarget.HZ_60, configured, availability)
        )

        val rules = listOf(
            PerAppRefreshRule("com.google.android.youtube", "YouTube", RefreshTarget.HZ_60),
            PerAppRefreshRule("com.mojang.minecraftpe", "Minecraft", RefreshTarget.HZ_120)
        )
        val encoded = AutomationPolicyEngine.serializePerAppRules(rules)
        val decoded = AutomationPolicyEngine.deserializePerAppRules(encoded)
        assertEquals(2, decoded.size)
        assertEquals(RefreshTarget.HZ_120, decoded.first { it.packageName == "com.mojang.minecraftpe" }.target)
        assertEquals(RefreshTarget.HZ_60, decoded.first { it.packageName == "com.google.android.youtube" }.target)
    }

    @Test
    fun battery_thermal_sensor_fusion_and_severe_os_thermal_fail_safe() {
        // Sensor fallback when battery thermistor reports 0°C
        assertEquals(
            41.5f,
            BatteryThermalMonitor.fuseEffectiveTemperature(
                batteryTempC = 0f,
                sensorTempC = 41.5f,
                isDeviceSensor = false
            ),
            0.05f
        )
        // Device temperature sensor takes max against battery pack temperature
        assertEquals(
            43.2f,
            BatteryThermalMonitor.fuseEffectiveTemperature(
                batteryTempC = 39.0f,
                sensorTempC = 43.2f,
                isDeviceSensor = true
            ),
            0.05f
        )
        // Ambient sensor does not override valid battery pack thermistor
        assertEquals(
            39.0f,
            BatteryThermalMonitor.fuseEffectiveTemperature(
                batteryTempC = 39.0f,
                sensorTempC = 22.0f,
                isDeviceSensor = false
            ),
            0.05f
        )

        // Severe OS thermal status triggers Thermal Guard even when battery thermistor hasn't reached threshold yet
        val prefs = AutomationPreferences(
            thermalGuardEnabled = true,
            thermalThresholdC = 42f,
            thermalTarget = RefreshTarget.HZ_60
        )
        val decision = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(
                batteryPercent = 75,
                isCharging = false,
                temperatureC = 37.5f,
                hasValidReading = true,
                thermalStatusLabel = "Severe",
                isThermalStatusSevere = true
            ),
            foregroundPackage = null
        )
        assertEquals(AutomationRuleSource.THERMAL_GUARD, decision.source)
        assertEquals(RefreshTarget.HZ_60, decision.effectiveTarget)
        assertTrue(decision.thermalLatched)
        assertTrue(decision.reasonLabel.contains("OS Severe"))
    }

    @Test
    fun all_unsupported_profiles_are_locked_per_panel_with_safe_fallback_and_exotic_guard() {
        // Every profile must require screen-panel hardware support to enable
        assertTrue(RefreshTarget.entries.all { it.requiresHardwareSupportToEnable })

        // 1. Fixed 60 Hz LCD: only HZ_60 is unlocked; all higher/adaptive/VRR/30Hz profiles locked
        val fixed60Telemetry = DisplayTelemetry(
            displayName = "Fixed 60 Hz LCD",
            activeModeId = 1,
            activeRefreshRate = 60f,
            nativeWidth = 1080,
            nativeHeight = 2400,
            activeWidth = 1080,
            activeHeight = 2400,
            supportsArr = false,
            peakHardwareHz = 60f,
            minHardwareHz = 60f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, emptyList(), isNativeResolution = true, isActive = true)
            ),
            systemPeakSetting = 60f,
            systemMinSetting = 60f,
            secureUserRefreshRate = null
        )
        val avail60 = DisplayModeResolver.computeTargetAvailability(fixed60Telemetry, preserveNativeResolution = true)
        assertTrue(avail60[RefreshTarget.HZ_60]?.isHardwareSupported == true)
        RefreshTarget.entries.filter { it != RefreshTarget.HZ_60 }.forEach { lockedTarget ->
            assertFalse(
                "Expected ${lockedTarget.label} to be locked on a 60 Hz panel",
                avail60[lockedTarget]?.isHardwareSupported == true
            )
        }
        assertEquals(RefreshTarget.HZ_60, DisplayModeResolver.resolveFallbackSupportedTarget(avail60))

        // Automation policy engine must coerce locked 144 Hz / ARR requests down to supported 60 Hz
        val coercedDecision = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.ARR,
            automation = AutomationPreferences(
                perAppRulesEnabled = true,
                perAppRules = listOf(PerAppRefreshRule("com.example.game", "Game", RefreshTarget.HZ_144))
            ),
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            hardwareAvailability = avail60
        )
        assertEquals(RefreshTarget.HZ_60, coercedDecision.effectiveTarget)

        // 2. Discrete 60/120 Hz panel (no ARR/VRR, no 90/144/165/30 Hz)
        val dual60120Telemetry = fixed60Telemetry.copy(
            displayName = "Dual 60/120 Hz OLED",
            peakHardwareHz = 120f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, emptyList(), isNativeResolution = true, isActive = false),
                DisplayModeInfo(2, 1080, 2400, 120f, emptyList(), isNativeResolution = true, isActive = true)
            )
        )
        val avail60120 = DisplayModeResolver.computeTargetAvailability(dual60120Telemetry, preserveNativeResolution = true)
        assertTrue(avail60120[RefreshTarget.HZ_60]?.isHardwareSupported == true)
        assertTrue(avail60120[RefreshTarget.HZ_120]?.isHardwareSupported == true)
        assertTrue(avail60120[RefreshTarget.ADAPTIVE_60_90]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.ARR]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.VRR_SUPPORTED]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.HZ_30]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.HZ_90]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.HZ_144]?.isHardwareSupported == true)
        assertFalse(avail60120[RefreshTarget.HZ_165]?.isHardwareSupported == true)
        assertEquals(RefreshTarget.HZ_120, DisplayModeResolver.resolveFallbackSupportedTarget(avail60120))

        // 3. Exotic single-mode 75 Hz panel safeguard: ARR stays unlocked so user is never left with 0 profiles
        val exotic75Telemetry = fixed60Telemetry.copy(
            displayName = "Exotic 75 Hz Panel",
            activeRefreshRate = 75f,
            minHardwareHz = 75f,
            peakHardwareHz = 75f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 75f, emptyList(), isNativeResolution = true, isActive = true)
            )
        )
        val avail75 = DisplayModeResolver.computeTargetAvailability(exotic75Telemetry, preserveNativeResolution = true)
        assertTrue(avail75.values.any { it.isHardwareSupported })
        assertTrue(avail75[RefreshTarget.ARR]?.isHardwareSupported == true)
        assertEquals(RefreshTarget.ARR, DisplayModeResolver.resolveFallbackSupportedTarget(avail75))
    }

    @Test
    fun motion_adaptive_custom_idle_step_down_supports_0_2s_to_5_0s_range_and_scales_pulse_throttle() {
        // Lower bound clamps at 0.2s (200ms) and upper bound clamps at 5.0s (5000ms)
        assertEquals(200L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(50L))
        assertEquals(200L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(200L))
        assertEquals(700L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(720L))
        assertEquals(1_300L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(1_260L))
        assertEquals(5_000L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(5_000L))
        assertEquals(5_000L, com.example.model.MotionAdaptiveUiState.normalizeIdleTimeoutMs(9_000L))

        assertEquals("0.2s", com.example.model.MotionAdaptiveUiState.formatIdleTimeout(200L))
        assertEquals("1.4s", com.example.model.MotionAdaptiveUiState.formatIdleTimeout(1_400L))
        assertEquals("5.0s", com.example.model.MotionAdaptiveUiState.formatIdleTimeout(5_000L))

        // Dynamic pulse throttle stays strictly below half the idle step-down so scrolling doesn't drop at 0.2s
        assertEquals(100L, com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(200L, maxThrottleMs = 650L))
        assertEquals(250L, com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(500L, maxThrottleMs = 650L))
        assertEquals(250L, com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(3_000L, maxThrottleMs = 250L))
        assertEquals(650L, com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(3_000L, maxThrottleMs = 650L))
    }

    @Test
    fun charging_boost_detects_plugged_state_even_when_battery_status_is_not_charging() {
        // Android BatteryManager: status=4 (NOT_CHARGING), plugged=1 (AC) or 2 (USB) -> still plugged in!
        assertTrue(BatteryThermalMonitor.isPluggedOrCharging(status = 4, plugged = 1))
        assertTrue(BatteryThermalMonitor.isPluggedOrCharging(status = 4, plugged = 2))
        assertTrue(BatteryThermalMonitor.isPluggedOrCharging(status = 2, plugged = 0)) // CHARGING
        assertTrue(BatteryThermalMonitor.isPluggedOrCharging(status = 5, plugged = 0)) // FULL
        assertFalse(BatteryThermalMonitor.isPluggedOrCharging(status = 3, plugged = 0)) // DISCHARGING & unplugged

        // Coercing unsupported Charging Boost default (VRR) on a 60/120 Hz discrete panel yields 120 Hz
        val avail60120 = mapOf(
            RefreshTarget.VRR_SUPPORTED to TargetAvailability(null, isHardwareSupported = false),
            RefreshTarget.ARR to TargetAvailability(null, isHardwareSupported = false),
            RefreshTarget.HZ_120 to TargetAvailability(2, isHardwareSupported = true),
            RefreshTarget.HZ_60 to TargetAvailability(1, isHardwareSupported = true)
        )
        assertEquals(
            RefreshTarget.HZ_120,
            AutomationPolicyEngine.coerceSupportedTarget(RefreshTarget.VRR_SUPPORTED, avail60120)
        )
    }

    @Test
    fun experimental_vrr_builds_peak_to_60_slide_ladder_and_locks_on_60hz_only_panels() {
        // 1. Multi-step discrete 60/90/120/144 Hz panel (no ARR / no native VRR) unlocks Experimental VRR
        val discrete144Telemetry = DisplayTelemetry(
            displayName = "144 Hz Discrete Panel",
            activeModeId = 4,
            activeRefreshRate = 144f,
            nativeWidth = 1080,
            nativeHeight = 2400,
            activeWidth = 1080,
            activeHeight = 2400,
            supportsArr = false,
            peakHardwareHz = 144f,
            minHardwareHz = 60f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, emptyList(), isNativeResolution = true, isActive = false),
                DisplayModeInfo(2, 1080, 2400, 90f, emptyList(), isNativeResolution = true, isActive = false),
                DisplayModeInfo(3, 1080, 2400, 120f, emptyList(), isNativeResolution = true, isActive = false),
                DisplayModeInfo(4, 1080, 2400, 144f, emptyList(), isNativeResolution = true, isActive = true)
            ),
            systemPeakSetting = 144f,
            systemMinSetting = 60f,
            secureUserRefreshRate = null
        )

        val ladder = DisplayModeResolver.resolveExperimentalVrrLadder(discrete144Telemetry, preserveNativeResolution = true)
        assertEquals(listOf(144, 120, 90, 60), ladder)

        val availability = DisplayModeResolver.computeTargetAvailability(discrete144Telemetry, preserveNativeResolution = true)
        assertFalse(availability[RefreshTarget.VRR_SUPPORTED]?.isHardwareSupported == true)
        assertTrue(availability[RefreshTarget.EXPERIMENTAL_VRR]?.isHardwareSupported == true)
        assertEquals("EXP • 144→120→90→60 Hz", availability[RefreshTarget.EXPERIMENTAL_VRR]?.detailBadge)

        // Peak on use, intermediate slide at 90 Hz, static floor at 60 Hz
        assertEquals(
            144f,
            DisplayModeResolver.effectiveTargetPeakHz(
                target = RefreshTarget.EXPERIMENTAL_VRR,
                telemetry = discrete144Telemetry,
                preserveNativeResolution = true,
                ceilingHzOverride = null
            ),
            0.1f
        )
        assertEquals(
            90f,
            DisplayModeResolver.effectiveTargetPeakHz(
                target = RefreshTarget.EXPERIMENTAL_VRR,
                telemetry = discrete144Telemetry,
                preserveNativeResolution = true,
                ceilingHzOverride = 90f
            ),
            0.1f
        )
        assertEquals(
            2,
            DisplayModeResolver.resolveEffectiveMode(
                telemetry = discrete144Telemetry,
                target = RefreshTarget.EXPERIMENTAL_VRR,
                preserveNativeResolution = true,
                ceilingHzOverride = 90f
            )?.modeId
        )
        assertEquals(
            1,
            DisplayModeResolver.resolveEffectiveMode(
                telemetry = discrete144Telemetry,
                target = RefreshTarget.EXPERIMENTAL_VRR,
                preserveNativeResolution = true,
                ceilingHzOverride = 60f
            )?.modeId
        )

        // Drift detection respects intermediate slide ceiling (90 Hz) and static floor (60 Hz)
        val slidingAt90 = discrete144Telemetry.copy(
            activeModeId = 2,
            activeRefreshRate = 90f,
            systemMinSetting = 60f,
            systemPeakSetting = 90f
        )
        assertFalse(
            DisplayModeResolver.detectDrift(
                telemetry = slidingAt90,
                target = RefreshTarget.EXPERIMENTAL_VRR,
                preserveNativeResolution = true,
                experimentalCeilingHz = 90f
            )
        )
        val overshotAt120WhileStatic60 = discrete144Telemetry.copy(
            activeModeId = 3,
            activeRefreshRate = 120f,
            systemMinSetting = 60f,
            systemPeakSetting = 60f
        )
        assertTrue(
            DisplayModeResolver.detectDrift(
                telemetry = overshotAt120WhileStatic60,
                target = RefreshTarget.EXPERIMENTAL_VRR,
                preserveNativeResolution = true,
                experimentalCeilingHz = 60f
            )
        )

        // 2. Pure 60 Hz panel locks Experimental VRR
        val fixed60Only = discrete144Telemetry.copy(
            activeModeId = 1,
            activeRefreshRate = 60f,
            peakHardwareHz = 60f,
            supportedModes = listOf(
                DisplayModeInfo(1, 1080, 2400, 60f, emptyList(), isNativeResolution = true, isActive = true)
            )
        )
        assertTrue(DisplayModeResolver.resolveExperimentalVrrLadder(fixed60Only, preserveNativeResolution = true).isEmpty())
        assertFalse(
            DisplayModeResolver.computeTargetAvailability(fixed60Only, preserveNativeResolution = true)[RefreshTarget.EXPERIMENTAL_VRR]
                ?.isHardwareSupported == true
        )
    }

    @Test
    fun experimental_vrr_supports_custom_top_and_bottom_bounds_and_snaps_invalid_ranges() {
        val ltpo144Modes = listOf(
            DisplayModeInfo(1, 1440, 3200, 30f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(2, 1440, 3200, 60f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(3, 1440, 3200, 90f, emptyList(), isNativeResolution = true, isActive = false),
            DisplayModeInfo(4, 1440, 3200, 120f, listOf(24f, 30f, 60f, 90f, 120f), isNativeResolution = true, isActive = false),
            DisplayModeInfo(5, 1440, 3200, 144f, emptyList(), isNativeResolution = true, isActive = true)
        )
        val telemetry = sampleTelemetry(activeModeId = 5, activeRefreshRate = 144f).copy(
            minHardwareHz = 24f,
            peakHardwareHz = 144f,
            supportedModes = ltpo144Modes
        )

        // All panel-supported rates sorted descending
        val available = DisplayModeResolver.resolveExperimentalVrrAvailableRates(telemetry, preserveNativeResolution = true)
        assertEquals(listOf(144, 120, 90, 60, 30, 24), available)

        // Custom top 120 Hz, bottom 30 Hz
        val ladder120to30 = DisplayModeResolver.resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = true,
            minHzOverride = 30f,
            maxHzOverride = 120f
        )
        assertEquals(listOf(120, 90, 60, 30), ladder120to30)

        // Custom top 144 Hz (0f = peak), bottom 90 Hz
        val ladder144to90 = DisplayModeResolver.resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = true,
            minHzOverride = 90f,
            maxHzOverride = 0f
        )
        assertEquals(listOf(144, 120, 90), ladder144to90)

        // Auto panel min (0f) to peak (0f)
        val ladderFull = DisplayModeResolver.resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = true,
            minHzOverride = 0f,
            maxHzOverride = 0f
        )
        assertEquals(listOf(144, 120, 90, 60, 30, 24), ladderFull)

        // Invalid inverted bounds (min 120 >= max 90) must still produce a valid descending ladder (top > bottom)
        val snapped = DisplayModeResolver.resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = true,
            minHzOverride = 120f,
            maxHzOverride = 90f
        )
        assertTrue(snapped.size >= 2)
        assertTrue(snapped.first() > snapped.last())

        // Availability detail badge and effective min/peak reflect custom bounds
        val avail = DisplayModeResolver.computeTargetAvailability(
            telemetry = telemetry,
            preserveNativeResolution = true,
            expVrrMinHzOverride = 30f,
            expVrrMaxHzOverride = 120f
        )
        assertTrue(avail[RefreshTarget.EXPERIMENTAL_VRR]?.isHardwareSupported == true)
        assertEquals("EXP • 120→90→60→30 Hz", avail[RefreshTarget.EXPERIMENTAL_VRR]?.detailBadge)
        assertEquals(
            30f,
            DisplayModeResolver.effectiveTargetMinHz(
                RefreshTarget.EXPERIMENTAL_VRR,
                telemetry,
                preserveNativeResolution = true,
                expVrrMinHzOverride = 30f,
                expVrrMaxHzOverride = 120f
            ),
            0.1f
        )
        assertEquals(
            120f,
            DisplayModeResolver.effectiveTargetPeakHz(
                RefreshTarget.EXPERIMENTAL_VRR,
                telemetry,
                preserveNativeResolution = true,
                expVrrMinHzOverride = 30f,
                expVrrMaxHzOverride = 120f
            ),
            0.1f
        )

        // Slide speed normalization
        assertEquals(ExperimentalVrrSlideSpeed.INSTANT, ExperimentalVrrSlideSpeed.fromStepMs(0L))
        assertEquals(ExperimentalVrrSlideSpeed.FAST, ExperimentalVrrSlideSpeed.fromStepMs(150L))
        assertEquals(ExperimentalVrrSlideSpeed.BALANCED, ExperimentalVrrSlideSpeed.fromStepMs(280L))
        assertEquals(ExperimentalVrrSlideSpeed.SMOOTH, ExperimentalVrrSlideSpeed.fromStepMs(450L))
    }

    @Test
    fun night_schedule_handles_overnight_wrap_and_respects_policy_precedence() {
        // Overnight 22:00 -> 07:00 window
        assertTrue(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 22, startHour = 22, endHour = 7))
        assertTrue(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 23, startHour = 22, endHour = 7))
        assertTrue(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 0, startHour = 22, endHour = 7))
        assertTrue(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 6, startHour = 22, endHour = 7))
        assertFalse(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 7, startHour = 22, endHour = 7))
        assertFalse(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 14, startHour = 22, endHour = 7))

        // Daytime window 13:00 -> 17:00
        assertTrue(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 13, startHour = 13, endHour = 17))
        assertFalse(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 17, startHour = 13, endHour = 17))
        assertFalse(AutomationPolicyEngine.isWithinNightSchedule(currentHour = 12, startHour = 13, endHour = 17))

        val prefs = AutomationPreferences(
            perAppRulesEnabled = true,
            perAppRules = listOf(PerAppRefreshRule("com.example.game", "Game", RefreshTarget.HZ_120)),
            chargingBoostEnabled = true,
            chargingBoostTarget = RefreshTarget.HZ_120,
            nightScheduleEnabled = true,
            nightStartHour = 22,
            nightEndHour = 7,
            nightTarget = RefreshTarget.HZ_60
        )

        // Night schedule overrides Per-App at 23:00 while discharging
        val nightWins = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            currentHour = 23
        )
        assertEquals(AutomationRuleSource.NIGHT_SCHEDULE, nightWins.source)
        assertEquals(RefreshTarget.HZ_60, nightWins.effectiveTarget)

        // Charging Boost beats Night Schedule when plugged in at 23:00
        val chargingBeatsNight = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.HZ_120,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = true, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            currentHour = 23
        )
        assertEquals(AutomationRuleSource.CHARGING_BOOST, chargingBeatsNight.source)

        // Outside night window (10:00), Per-App rule takes effect
        val daytimePerApp = AutomationPolicyEngine.resolve(
            globalTarget = RefreshTarget.ARR,
            automation = prefs,
            powerContext = DevicePowerContext(batteryPercent = 80, isCharging = false, temperatureC = 32f, hasValidReading = true),
            foregroundPackage = "com.example.game",
            currentHour = 10
        )
        assertEquals(AutomationRuleSource.PER_APP, daytimePerApp.source)
        assertEquals(RefreshTarget.HZ_120, daytimePerApp.effectiveTarget)
    }

    @Test
    fun preferences_backup_codec_round_trips_all_settings_and_rejects_corrupt_json() {
        val original = AppPreferences(
            target = RefreshTarget.EXPERIMENTAL_VRR,
            serviceEnabled = true,
            restoreOnBoot = false,
            reapplyOnDisplayChange = true,
            reapplyOnPowerSaveChange = false,
            preserveNativeResolution = true,
            motionAdaptiveEnabled = true,
            motionIdleTimeoutMs = 1_200L,
            vrrMinHzOverride = 24f,
            vrrMaxHzOverride = 90f,
            vrrTouchBoostEnabled = false,
            vrrPowerBalanced = true,
            expVrrMinHzOverride = 30f,
            expVrrMaxHzOverride = 120f,
            expVrrSlideStepMs = 150L,
            liveHzNotificationIcon = false,
            hapticFeedbackEnabled = false,
            themePreference = ThemePreference.AMOLED,
            useDynamicColor = false,
            frameTimingEnabled = true,
            automation = AutomationPreferences(
                perAppRulesEnabled = true,
                perAppRules = listOf(
                    PerAppRefreshRule("com.example.game", "Hyper \"Racer\"", RefreshTarget.HZ_144),
                    PerAppRefreshRule("com.example.reader", "Book Reader", RefreshTarget.HZ_60)
                ),
                lowBatteryRuleEnabled = true,
                lowBatteryThresholdPct = 15,
                lowBatteryTarget = RefreshTarget.HZ_30,
                chargingBoostEnabled = true,
                chargingBoostTarget = RefreshTarget.HZ_120,
                thermalGuardEnabled = true,
                thermalThresholdC = 43f,
                thermalTarget = RefreshTarget.HZ_60,
                nightScheduleEnabled = true,
                nightStartHour = 23,
                nightEndHour = 6,
                nightTarget = RefreshTarget.HZ_60,
                quickTileTargets = listOf(RefreshTarget.EXPERIMENTAL_VRR, RefreshTarget.HZ_120, RefreshTarget.HZ_60)
            )
        )

        val encoded = PreferencesBackupCodec.encode(original)
        val decodedResult = PreferencesBackupCodec.decode(encoded)
        assertTrue("Expected valid JSON decode, got: ${decodedResult.exceptionOrNull()}", decodedResult.isSuccess)
        val decoded = decodedResult.getOrThrow()

        assertEquals(original.target, decoded.target)
        assertEquals(original.restoreOnBoot, decoded.restoreOnBoot)
        assertEquals(original.reapplyOnPowerSaveChange, decoded.reapplyOnPowerSaveChange)
        assertEquals(original.motionIdleTimeoutMs, decoded.motionIdleTimeoutMs)
        assertEquals(original.expVrrMinHzOverride, decoded.expVrrMinHzOverride, 0.1f)
        assertEquals(original.expVrrMaxHzOverride, decoded.expVrrMaxHzOverride, 0.1f)
        assertEquals(original.expVrrSlideStepMs, decoded.expVrrSlideStepMs)
        assertEquals(original.liveHzNotificationIcon, decoded.liveHzNotificationIcon)
        assertEquals(original.hapticFeedbackEnabled, decoded.hapticFeedbackEnabled)
        assertEquals(original.themePreference, decoded.themePreference)
        assertEquals(original.useDynamicColor, decoded.useDynamicColor)
        assertEquals(original.frameTimingEnabled, decoded.frameTimingEnabled)
        assertEquals(original.automation.nightScheduleEnabled, decoded.automation.nightScheduleEnabled)
        assertEquals(original.automation.nightStartHour, decoded.automation.nightStartHour)
        assertEquals(original.automation.nightEndHour, decoded.automation.nightEndHour)
        assertEquals(original.automation.nightTarget, decoded.automation.nightTarget)
        assertEquals(original.automation.thermalThresholdC, decoded.automation.thermalThresholdC, 0.1f)
        assertEquals(original.automation.lowBatteryThresholdPct, decoded.automation.lowBatteryThresholdPct)
        assertEquals(2, decoded.automation.perAppRules.size)
        assertEquals(
            "Hyper \"Racer\"",
            decoded.automation.perAppRules.first { it.packageName == "com.example.game" }.appLabel
        )
        assertEquals(original.automation.quickTileTargets, decoded.automation.quickTileTargets)

        assertTrue(PreferencesBackupCodec.decode("not json at all").isFailure)
        assertTrue(PreferencesBackupCodec.decode("{}").isFailure)
    }

    @Test
    fun settings_route_cache_memorizes_tables_and_invalidates_on_grant_change() {
        HiddenDisplayApiBridge.clearCachesForTest()
        HiddenDisplayApiBridge.invalidateCachesIfGrantsChanged(canWriteSystem = true, hasSecure = false)
        assertNull(HiddenDisplayApiBridge.resolveCachedSettingsRoute("peak_refresh_rate"))

        HiddenDisplayApiBridge.cacheSettingsRoute("peak_refresh_rate", HiddenDisplayApiBridge.SettingsTableRoute.SYSTEM)
        HiddenDisplayApiBridge.cacheSettingsRoute("min_refresh_rate", HiddenDisplayApiBridge.SettingsTableRoute.SECURE)
        assertEquals(
            HiddenDisplayApiBridge.SettingsTableRoute.SYSTEM,
            HiddenDisplayApiBridge.resolveCachedSettingsRoute("peak_refresh_rate")
        )
        assertEquals(
            HiddenDisplayApiBridge.SettingsTableRoute.SECURE,
            HiddenDisplayApiBridge.resolveCachedSettingsRoute("min_refresh_rate")
        )

        // Same grants must keep the route cache warm
        HiddenDisplayApiBridge.invalidateCachesIfGrantsChanged(canWriteSystem = true, hasSecure = false)
        assertEquals(
            HiddenDisplayApiBridge.SettingsTableRoute.SYSTEM,
            HiddenDisplayApiBridge.resolveCachedSettingsRoute("peak_refresh_rate")
        )

        // Changing grants (e.g. ADB WRITE_SECURE_SETTINGS granted) must invalidate stale routes
        HiddenDisplayApiBridge.invalidateCachesIfGrantsChanged(canWriteSystem = true, hasSecure = true)
        assertNull(HiddenDisplayApiBridge.resolveCachedSettingsRoute("peak_refresh_rate"))
        assertNull(HiddenDisplayApiBridge.resolveCachedSettingsRoute("min_refresh_rate"))
    }

    @Test
    fun crash_logger_ring_buffer_bounds_memory_and_respects_persist_to_disk_flag() {
        CrashLogger.clearLogs()
        assertEquals(0, CrashLogger.pendingDiskCountForTest())

        // Memory-only log (persistToDisk = false) should not enqueue disk writes
        CrashLogger.log(
            category = LogCategory.DISPLAY_CHANGE,
            severity = LogSeverity.INFO,
            title = "Transient Slide Step",
            message = "Memory only",
            persistToDisk = false
        )
        assertEquals(1, CrashLogger.logsFlow.value.size)
        assertEquals(0, CrashLogger.pendingDiskCountForTest())

        // Routine INFO logs enqueue for coalesced disk flush and flush cleanly on sync
        CrashLogger.log(
            category = LogCategory.SERVICE,
            severity = LogSeverity.INFO,
            title = "Queued Entry",
            message = "Should queue for batch flush",
            persistToDisk = true
        )
        assertTrue(CrashLogger.logsFlow.value.size >= 2)
        CrashLogger.flushPendingWritesSync()
        assertEquals(0, CrashLogger.pendingDiskCountForTest())

        // Ring buffer caps in-memory log list to MAX_IN_MEMORY_LOGS (200)
        repeat(225) { i ->
            CrashLogger.log(
                category = LogCategory.SERVICE,
                severity = LogSeverity.INFO,
                title = "Burst #$i",
                message = "Entry $i",
                persistToDisk = false
            )
        }
        assertEquals(200, CrashLogger.logsFlow.value.size)
        assertEquals("Burst #224", CrashLogger.logsFlow.value.first().title)

        CrashLogger.clearLogs()
        assertEquals(0, CrashLogger.logsFlow.value.size)
    }

    @Test
    fun hardware_modes_key_ignores_live_hz_ticks_and_reacts_to_mode_or_bound_changes() {
        val baseTel = sampleTelemetry(activeModeId = 1, activeRefreshRate = 60f, systemMinSetting = 60f, systemPeakSetting = 120f)
        val tickedTel = baseTel.copy(
            activeModeId = 3,
            activeRefreshRate = 120f,
            systemMinSetting = 24f,
            systemPeakSetting = 165f
        )

        val keyBase = HardwareModesKey.from(
            telemetry = baseTel,
            preserveNativeResolution = true,
            vrrMinHzOverride = 0f,
            vrrMaxHzOverride = 0f,
            expVrrMinHzOverride = 60f,
            expVrrMaxHzOverride = 0f
        )
        val keyTicked = HardwareModesKey.from(
            telemetry = tickedTel,
            preserveNativeResolution = true,
            vrrMinHzOverride = 0f,
            vrrMaxHzOverride = 0f,
            expVrrMinHzOverride = 60f,
            expVrrMaxHzOverride = 0f
        )
        // Live Hz & settings changes must produce equal keys (zero downstream recomputation)
        assertEquals(keyBase, keyTicked)

        // Changing Experimental VRR bounds or preserveNativeResolution must produce a distinct key
        val keyNewExpBounds = HardwareModesKey.from(
            telemetry = tickedTel,
            preserveNativeResolution = true,
            vrrMinHzOverride = 0f,
            vrrMaxHzOverride = 0f,
            expVrrMinHzOverride = 48f,
            expVrrMaxHzOverride = 120f
        )
        assertNotEquals(keyBase, keyNewExpBounds)

        val keyNonNative = HardwareModesKey.from(
            telemetry = tickedTel,
            preserveNativeResolution = false,
            vrrMinHzOverride = 0f,
            vrrMaxHzOverride = 0f,
            expVrrMinHzOverride = 60f,
            expVrrMaxHzOverride = 0f
        )
        assertNotEquals(keyBase, keyNonNative)
    }

    @Test
    fun adaptive_layout_info_adapts_for_foldable_cover_portrait_landscape_unfolded_and_tablet() {
        // 1. Narrow foldable outer cover screen (e.g. 340 x 840 dp)
        val cover = AdaptiveLayoutInfo.fromDimensions(widthDp = 340, heightDp = 840)
        assertEquals(AdaptiveWidthClass.COMPACT, cover.widthClass)
        assertTrue(cover.isNarrowCoverScreen)
        assertFalse(cover.useNavRail)
        assertFalse(cover.useTwoPaneControl)
        assertEquals(12, cover.horizontalPaddingDp)
        assertEquals(2, cover.fixedProfileColumns)

        // 2. Standard portrait phone (412 x 915 dp)
        val portraitPhone = AdaptiveLayoutInfo.fromDimensions(widthDp = 412, heightDp = 915)
        assertEquals(AdaptiveWidthClass.COMPACT, portraitPhone.widthClass)
        assertEquals(AdaptiveHeightClass.EXPANDED, portraitPhone.heightClass)
        assertFalse(portraitPhone.isNarrowCoverScreen)
        assertFalse(portraitPhone.useNavRail)
        assertFalse(portraitPhone.useTwoPaneControl)
        assertEquals(16, portraitPhone.horizontalPaddingDp)
        assertEquals(2, portraitPhone.fixedProfileColumns)

        // 3. Rotated landscape phone (915 x 412 dp) -> compact height, side nav rail, two-pane Control
        val landscapePhone = AdaptiveLayoutInfo.fromDimensions(widthDp = 915, heightDp = 412)
        assertEquals(AdaptiveWidthClass.EXPANDED, landscapePhone.widthClass)
        assertEquals(AdaptiveHeightClass.COMPACT, landscapePhone.heightClass)
        assertTrue(landscapePhone.isLandscape)
        assertTrue(landscapePhone.isCompactHeight)
        assertTrue(landscapePhone.useNavRail)
        assertTrue(landscapePhone.useTwoPaneControl)

        // 4. Unfolded book-style foldable (700 x 840 dp) -> side nav rail + two-pane canonical layout
        val unfoldedFoldable = AdaptiveLayoutInfo.fromDimensions(widthDp = 700, heightDp = 840)
        assertEquals(AdaptiveWidthClass.MEDIUM, unfoldedFoldable.widthClass)
        assertEquals(AdaptiveHeightClass.MEDIUM, unfoldedFoldable.heightClass)
        assertTrue(unfoldedFoldable.useNavRail)
        assertTrue(unfoldedFoldable.useTwoPaneControl)
        assertEquals(2, unfoldedFoldable.fixedProfileColumns)

        // 5. Large tablet / wide unfolded foldable (1100 x 820 dp) -> 3 columns in right pane + wider gutter
        val tablet = AdaptiveLayoutInfo.fromDimensions(widthDp = 1100, heightDp = 820)
        assertEquals(AdaptiveWidthClass.EXPANDED, tablet.widthClass)
        assertTrue(tablet.useNavRail)
        assertTrue(tablet.useTwoPaneControl)
        assertEquals(20, tablet.horizontalPaddingDp)
        assertEquals(20, tablet.paneGutterDp)
        assertEquals(3, tablet.fixedProfileColumns)
    }
}



