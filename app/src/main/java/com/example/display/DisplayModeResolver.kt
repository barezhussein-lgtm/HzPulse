package com.example.display

import com.example.model.DisplayModeInfo
import com.example.model.DisplayTelemetry
import com.example.model.MotionAdaptivePhase
import com.example.model.RefreshTarget
import com.example.model.TargetAvailability
import com.example.model.VrrHardwareProfile
import com.example.model.VrrPreset
import com.example.model.VrrTuningPreferences
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, stateless display mode resolution, target availability, VRR hardware profiling,
 * VRR ceiling safety, and drift detection engine used by [HiddenDisplayApiBridge] and background services.
 */
object DisplayModeResolver {

    const val RATE_TOLERANCE_HZ = 1.5f
    const val MODE_MATCH_TOLERANCE_HZ = 2.0f

    fun filterCandidateModes(
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean
    ): List<DisplayModeInfo> = if (preserveNativeResolution) {
        telemetry.supportedModes.filter { it.isNativeResolution }.ifEmpty { telemetry.supportedModes }
    } else {
        telemetry.supportedModes
    }

    /**
     * Returns true only when [mode] exposes at least two genuinely distinct refresh rates
     * (preventing false positives on OEM drivers that echo the base rate inside alternativeRefreshRates).
     */
    fun hasDistinctVrrRates(mode: DisplayModeInfo): Boolean {
        if (mode.alternativeRefreshRates.isEmpty()) return false
        var minHz = mode.refreshRate
        var maxHz = mode.refreshRate
        for (alt in mode.alternativeRefreshRates) {
            if (alt > 0f) {
                if (alt < minHz) minHz = alt
                if (alt > maxHz) maxHz = alt
            }
        }
        return (maxHz - minHz) >= RATE_TOLERANCE_HZ
    }

    private fun modeRateBounds(mode: DisplayModeInfo): Pair<Float, Float> {
        var minHz = mode.refreshRate
        var maxHz = mode.refreshRate
        for (alt in mode.alternativeRefreshRates) {
            if (alt > 0f) {
                if (alt < minHz) minHz = alt
                if (alt > maxHz) maxHz = alt
            }
        }
        return minHz to maxHz
    }

    /**
     * Analyzes the display's hardware VRR capabilities, picks the optimal seamless VRR base mode,
     * and resolves clamped effective min/max bounds against any user-selected VRR overrides.
     */
    fun analyzeVrrProfile(
        telemetry: DisplayTelemetry?,
        preserveNativeResolution: Boolean,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f
    ): VrrHardwareProfile {
        if (telemetry == null) return VrrHardwareProfile()
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        if (candidates.isEmpty()) return VrrHardwareProfile()

        val seamlessVrrModes = candidates.filter(::hasDistinctVrrRates)
        val hasSeamless = seamlessVrrModes.isNotEmpty()
        val hasArrSpan = telemetry.supportsArr &&
            (telemetry.peakHardwareHz - telemetry.minHardwareHz) >= RATE_TOLERANCE_HZ

        if (!hasSeamless && !hasArrSpan) {
            val activeHz = telemetry.activeRefreshRate
            return VrrHardwareProfile(
                isSupported = false,
                isSeamlessVrr = false,
                isArrCapable = telemetry.supportsArr,
                isLtpoLikely = false,
                preferredModeId = null,
                preferredModeBaseHz = null,
                hardwareMinHz = telemetry.minHardwareHz,
                hardwareMaxHz = telemetry.peakHardwareHz,
                effectiveMinHz = activeHz,
                effectiveMaxHz = activeHz,
                supportedStepsHz = listOf(activeHz.roundToInt()).filter { it > 0 },
                activeModeSupportsVrr = false,
                vrrModeCount = 0
            )
        }

        val preferredMode = if (hasSeamless) {
            selectBestVrrMode(
                vrrModes = seamlessVrrModes,
                desiredMinHz = vrrMinHzOverride,
                desiredMaxHz = vrrMaxHzOverride
            )
        } else {
            candidates.maxByOrNull { it.refreshRate }
        }

        val (hwMin, hwMax) = if (preferredMode != null && hasDistinctVrrRates(preferredMode)) {
            modeRateBounds(preferredMode)
        } else {
            telemetry.minHardwareHz to telemetry.peakHardwareHz
        }

        val stepsSet = linkedSetOf<Int>()
        if (preferredMode != null && hasDistinctVrrRates(preferredMode)) {
            val baseRounded = preferredMode.refreshRate.roundToInt()
            if (baseRounded > 0) stepsSet += baseRounded
            for (alt in preferredMode.alternativeRefreshRates) {
                val r = alt.roundToInt()
                if (r > 0) stepsSet += r
            }
        } else {
            for (mode in candidates) {
                val r = mode.refreshRate.roundToInt()
                if (r > 0) stepsSet += r
                for (alt in mode.alternativeRefreshRates) {
                    val ar = alt.roundToInt()
                    if (ar > 0) stepsSet += ar
                }
            }
        }
        val sortedSteps = stepsSet.sorted()

        val rawMax = if (vrrMaxHzOverride > 0f) {
            vrrMaxHzOverride.coerceIn(hwMin, hwMax)
        } else {
            hwMax
        }
        val rawMin = if (vrrMinHzOverride > 0f) {
            vrrMinHzOverride.coerceIn(hwMin, rawMax)
        } else {
            hwMin
        }
        val effectiveMin = minOf(rawMin, rawMax)
        val effectiveMax = maxOf(rawMin, rawMax)

        val activeMode = candidates.firstOrNull { it.modeId == telemetry.activeModeId }
        val activeModeIsVrr = (activeMode != null && hasDistinctVrrRates(activeMode)) ||
            (!hasSeamless && hasArrSpan)

        return VrrHardwareProfile(
            isSupported = true,
            isSeamlessVrr = hasSeamless,
            isArrCapable = telemetry.supportsArr,
            isLtpoLikely = hwMin <= 30.5f && (hwMax - hwMin) >= 55f,
            preferredModeId = preferredMode?.modeId,
            preferredModeBaseHz = preferredMode?.refreshRate,
            hardwareMinHz = hwMin,
            hardwareMaxHz = hwMax,
            effectiveMinHz = effectiveMin,
            effectiveMaxHz = effectiveMax,
            supportedStepsHz = sortedSteps,
            activeModeSupportsVrr = activeModeIsVrr,
            vrrModeCount = seamlessVrrModes.size
        )
    }

    private fun selectBestVrrMode(
        vrrModes: List<DisplayModeInfo>,
        desiredMinHz: Float,
        desiredMaxHz: Float
    ): DisplayModeInfo? {
        return vrrModes.sortedWith(
            compareByDescending<DisplayModeInfo> { mode ->
                val (minHz, maxHz) = modeRateBounds(mode)
                val coversMin = desiredMinHz <= 0f || minHz <= desiredMinHz + RATE_TOLERANCE_HZ
                val coversMax = desiredMaxHz <= 0f || maxHz >= desiredMaxHz - RATE_TOLERANCE_HZ
                coversMin && coversMax
            }
                .thenByDescending { mode ->
                    val (minHz, maxHz) = modeRateBounds(mode)
                    maxHz - minHz
                }
                .thenByDescending { mode ->
                    val uniqueCount = buildSet {
                        add(mode.refreshRate.roundToInt())
                        mode.alternativeRefreshRates.forEach { add(it.roundToInt()) }
                    }.size
                    uniqueCount
                }
                .thenByDescending { it.refreshRate }
        ).firstOrNull()
    }

    /**
     * Resolves recommended (minHzOverride, maxHzOverride) pairs for quick VRR optimization presets.
     * Returning 0f for either bound indicates "Auto / panel hardware boundary".
     */
    fun resolveVrrPresetBounds(
        profile: VrrHardwareProfile,
        preset: VrrPreset
    ): Pair<Float, Float> {
        if (!profile.isSupported) return 0f to 0f
        val steps = profile.supportedStepsHz
        return when (preset) {
            VrrPreset.FULL_RANGE, VrrPreset.CUSTOM -> 0f to 0f
            VrrPreset.BATTERY_SAVER -> {
                // Keep full hardware floor (0f = Auto lowest VRR step) and cap ceiling at 90 Hz
                // (or the highest step <= 90 Hz, falling back to the second-highest step if > 90 Hz).
                val capStep = steps.lastOrNull { it in 60..90 }
                    ?: steps.firstOrNull { it >= 90 && it < profile.hardwareMaxHz.roundToInt() }
                    ?: steps.dropLast(1).lastOrNull()
                val capHz = capStep?.toFloat() ?: 0f
                val normalizedCap = if (abs(capHz - profile.hardwareMaxHz) < RATE_TOLERANCE_HZ) 0f else capHz
                0f to normalizedCap
            }
            VrrPreset.ANTI_FLICKER -> {
                // Raise VRR floor to ~60 Hz (prevents OLED LTPO gamma flicker at 10-30 Hz) while keeping full peak.
                val floorStep = steps.firstOrNull { it >= 59 }
                val floorHz = floorStep?.toFloat() ?: 60f
                val normalizedFloor = if (abs(floorHz - profile.hardwareMinHz) < RATE_TOLERANCE_HZ) {
                    0f
                } else {
                    floorHz.coerceIn(profile.hardwareMinHz, profile.hardwareMaxHz)
                }
                normalizedFloor to 0f
            }
        }
    }

    fun classifyVrrPreset(
        profile: VrrHardwareProfile,
        tuning: VrrTuningPreferences
    ): VrrPreset {
        if (!profile.isSupported) return VrrPreset.FULL_RANGE
        val isAutoMin = tuning.minHzOverride <= 0f || abs(tuning.minHzOverride - profile.hardwareMinHz) < RATE_TOLERANCE_HZ
        val isAutoMax = tuning.maxHzOverride <= 0f || abs(tuning.maxHzOverride - profile.hardwareMaxHz) < RATE_TOLERANCE_HZ
        if (isAutoMin && isAutoMax) return VrrPreset.FULL_RANGE

        val (batMin, batMax) = resolveVrrPresetBounds(profile, VrrPreset.BATTERY_SAVER)
        if (batMax > 0f &&
            (tuning.minHzOverride <= 0f || abs(tuning.minHzOverride - batMin) < RATE_TOLERANCE_HZ) &&
            abs(tuning.maxHzOverride - batMax) < RATE_TOLERANCE_HZ
        ) {
            return VrrPreset.BATTERY_SAVER
        }

        val (afMin, afMax) = resolveVrrPresetBounds(profile, VrrPreset.ANTI_FLICKER)
        if (afMin > 0f &&
            abs(tuning.minHzOverride - afMin) < RATE_TOLERANCE_HZ &&
            (tuning.maxHzOverride <= 0f || abs(tuning.maxHzOverride - afMax) < RATE_TOLERANCE_HZ)
        ) {
            return VrrPreset.ANTI_FLICKER
        }

        return VrrPreset.CUSTOM
    }

    fun resolveTargetMode(
        telemetry: DisplayTelemetry,
        target: RefreshTarget,
        preserveNativeResolution: Boolean,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): DisplayModeInfo? {
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        if (candidates.isEmpty()) return null

        return when (target) {
            RefreshTarget.ARR -> {
                candidates
                    .sortedWith(
                        compareByDescending<DisplayModeInfo> { hasDistinctVrrRates(it) }
                            .thenByDescending { it.refreshRate }
                    )
                    .firstOrNull()
            }
            RefreshTarget.VRR_SUPPORTED -> {
                val vrrModes = candidates.filter(::hasDistinctVrrRates)
                if (vrrModes.isNotEmpty()) {
                    selectBestVrrMode(vrrModes, vrrMinHzOverride, vrrMaxHzOverride)
                } else if (telemetry.supportsArr &&
                    (telemetry.peakHardwareHz - telemetry.minHardwareHz) >= RATE_TOLERANCE_HZ
                ) {
                    candidates.maxByOrNull { it.refreshRate }
                } else {
                    null
                }
            }
            RefreshTarget.EXPERIMENTAL_VRR -> {
                val ladder = resolveExperimentalVrrLadder(
                    telemetry = telemetry,
                    preserveNativeResolution = preserveNativeResolution,
                    minHzOverride = expVrrMinHzOverride,
                    maxHzOverride = expVrrMaxHzOverride
                )
                val desiredTop = ladder.firstOrNull()?.toFloat() ?: telemetry.peakHardwareHz
                val desiredBottom = ladder.lastOrNull()?.toFloat() ?: 60f
                // Prefer a native mode matching the configured top Hz that can seamlessly transition to the bottom floor.
                candidates.sortedWith(
                    compareByDescending<DisplayModeInfo> { abs(it.refreshRate - desiredTop) < MODE_MATCH_TOLERANCE_HZ }
                        .thenByDescending { mode ->
                            mode.alternativeRefreshRates.any { abs(it - desiredBottom) < MODE_MATCH_TOLERANCE_HZ }
                        }
                        .thenBy { abs(it.refreshRate - desiredTop) }
                        .thenByDescending { hasDistinctVrrRates(it) }
                ).firstOrNull()
            }
            RefreshTarget.ADAPTIVE_60_90 -> {
                // Prefer a native ~90 Hz mode, otherwise the lowest high-refresh mode >= 88 Hz
                // (e.g., 120 Hz on 60/120/144 panels) so DisplayModeDirector never traps at 60 Hz.
                val highModes = candidates.filter { it.refreshRate >= 88f }
                val pool = highModes.ifEmpty { candidates }
                pool.sortedWith(
                    compareByDescending<DisplayModeInfo> { abs(it.refreshRate - 90f) < MODE_MATCH_TOLERANCE_HZ }
                        .thenByDescending { mode ->
                            val has90 = abs(mode.refreshRate - 90f) < MODE_MATCH_TOLERANCE_HZ ||
                                mode.alternativeRefreshRates.any { abs(it - 90f) < MODE_MATCH_TOLERANCE_HZ }
                            val has60 = abs(mode.refreshRate - 60f) < MODE_MATCH_TOLERANCE_HZ ||
                                mode.alternativeRefreshRates.any { abs(it - 60f) < MODE_MATCH_TOLERANCE_HZ }
                            has90 && has60
                        }
                        .thenBy { abs(it.refreshRate - 90f) }
                ).firstOrNull()
            }
            else -> {
                val desired = target.targetHz ?: telemetry.peakHardwareHz
                candidates.minByOrNull { mode ->
                    val directDelta = abs(mode.refreshRate - desired)
                    val altDelta = mode.alternativeRefreshRates.minOfOrNull { abs(it - desired) } ?: Float.MAX_VALUE
                    minOf(directDelta, altDelta)
                }
            }
        }
    }

    fun hasNative90HzStep(
        telemetry: DisplayTelemetry?,
        preserveNativeResolution: Boolean
    ): Boolean {
        if (telemetry == null) return true
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        return candidates.any { mode ->
            abs(mode.refreshRate - 90f) < MODE_MATCH_TOLERANCE_HZ ||
                (telemetry.supportsArr && mode.alternativeRefreshRates.any { abs(it - 90f) < MODE_MATCH_TOLERANCE_HZ })
        }
    }

    /**
     * Computes the safe MOTION_90 peak_refresh_rate ceiling for this panel.
     * If the panel exposes a 90 Hz mode (or ARR alternative rate), returns 90f.
     * On 60/120/144 Hz panels without a 90 Hz mode, setting peak_refresh_rate=90f causes
     * AOSP DisplayModeDirector to filter out 120/144 Hz and trap the display at 60 Hz;
     * in that case return the lowest mode >= 88 Hz (e.g. 120f).
     */
    fun resolveMotion90CeilingHz(
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean
    ): Float {
        if (hasNative90HzStep(telemetry, preserveNativeResolution)) {
            return 90f
        }
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        val lowestHighRate = candidates
            .asSequence()
            .map { it.refreshRate }
            .filter { it >= 88f }
            .minOrNull()
        return lowestHighRate ?: 90f
    }

    fun resolveVrrSupportedRangeHz(
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f
    ): Pair<Float, Float>? {
        val profile = analyzeVrrProfile(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride
        )
        return if (profile.isSupported) {
            profile.effectiveMinHz to profile.effectiveMaxHz
        } else {
            null
        }
    }

    /**
     * Returns all distinct hardware-supported refresh rates on the panel sorted descending
     * (e.g. [144, 120, 90, 60, 48, 30]) that can serve as top or bottom bounds for Experimental VRR.
     */
    fun resolveExperimentalVrrAvailableRates(
        telemetry: DisplayTelemetry?,
        preserveNativeResolution: Boolean
    ): List<Int> {
        if (telemetry == null || telemetry.supportedModes.isEmpty()) return emptyList()
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        if (candidates.isEmpty()) return emptyList()

        val rawRates = buildList {
            for (mode in candidates) {
                if (mode.refreshRate >= 10f) add(mode.refreshRate)
                for (alt in mode.alternativeRefreshRates) {
                    if (alt >= 10f) add(alt)
                }
            }
        }
        val distinctDesc = mutableListOf<Int>()
        rawRates
            .asSequence()
            .map { rate ->
                when {
                    abs(rate - 60f) < MODE_MATCH_TOLERANCE_HZ -> 60
                    abs(rate - 30f) < MODE_MATCH_TOLERANCE_HZ -> 30
                    else -> rate.roundToInt()
                }
            }
            .sortedDescending()
            .forEach { hz ->
                if (distinctDesc.none { abs(it - hz) <= 1 }) {
                    distinctDesc += hz
                }
            }
        return distinctDesc.sortedDescending()
    }

    /**
     * Builds the descending hardware-supported step-down ladder for Experimental VRR between
     * configurable top ([maxHzOverride], 0f = panel peak) and bottom ([minHzOverride], default 60f,
     * 0f = panel lowest rate) bounds. Guarantees at least two distinct steps (top > bottom)
     * whenever the panel exposes two or more distinct refresh rates.
     */
    fun resolveExperimentalVrrLadder(
        telemetry: DisplayTelemetry?,
        preserveNativeResolution: Boolean,
        minHzOverride: Float = 60f,
        maxHzOverride: Float = 0f
    ): List<Int> {
        val available = resolveExperimentalVrrAvailableRates(telemetry, preserveNativeResolution)
        if (available.size < 2) return emptyList()

        val panelPeak = available.first()
        val panelMin = available.last()

        // Snap desired top to nearest available rate (0f = Auto panel peak), ensuring it stays > panelMin.
        val resolvedTop = if (maxHzOverride > 0f) {
            available.filter { it > panelMin }
                .minByOrNull { abs(it - maxHzOverride) }
                ?: panelPeak
        } else {
            panelPeak
        }

        // Snap desired bottom to nearest available rate strictly below resolvedTop.
        val validFloors = available.filter { it < resolvedTop }
        if (validFloors.isEmpty()) return emptyList()

        val resolvedBottom = when {
            minHzOverride <= 0f -> validFloors.last() // 0f = Auto panel lowest supported step
            else -> validFloors.minByOrNull { abs(it - minHzOverride) } ?: validFloors.last()
        }

        val ladder = available.filter { it in resolvedBottom..resolvedTop }.sortedDescending()
        return if (ladder.size >= 2 && ladder.first() > ladder.last()) ladder else emptyList()
    }

    fun effectiveTargetMinHz(
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): Float {
        if (target == RefreshTarget.VRR_SUPPORTED) {
            return resolveVrrSupportedRangeHz(
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride
            )?.first ?: telemetry.minHardwareHz
        }
        if (target == RefreshTarget.EXPERIMENTAL_VRR) {
            return resolveExperimentalVrrLadder(
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                minHzOverride = expVrrMinHzOverride,
                maxHzOverride = expVrrMaxHzOverride
            ).lastOrNull()?.toFloat() ?: 60f
        }
        return target.effectiveMinHz()
    }

    fun effectiveTargetPeakHz(
        target: RefreshTarget,
        telemetry: DisplayTelemetry,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): Float {
        if (target == RefreshTarget.ADAPTIVE_60_90) {
            return if (ceilingHzOverride != null && ceilingHzOverride <= 61f) {
                60f
            } else {
                resolveMotion90CeilingHz(telemetry, preserveNativeResolution)
            }
        }
        if (target == RefreshTarget.EXPERIMENTAL_VRR) {
            val ladder = resolveExperimentalVrrLadder(
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                minHzOverride = expVrrMinHzOverride,
                maxHzOverride = expVrrMaxHzOverride
            )
            val ladderPeak = ladder.firstOrNull()?.toFloat() ?: telemetry.peakHardwareHz.coerceAtLeast(60f)
            val ladderFloor = ladder.lastOrNull()?.toFloat() ?: 60f.coerceAtMost(ladderPeak)
            return if (ceilingHzOverride != null) {
                ceilingHzOverride.coerceIn(ladderFloor, ladderPeak)
            } else {
                ladderPeak
            }
        }
        if (target == RefreshTarget.VRR_SUPPORTED) {
            val vrrMax = resolveVrrSupportedRangeHz(
                telemetry = telemetry,
                preserveNativeResolution = preserveNativeResolution,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride
            )?.second ?: telemetry.peakHardwareHz
            return ceilingHzOverride ?: vrrMax
        }
        return ceilingHzOverride ?: target.effectivePeakHz(telemetry.peakHardwareHz)
    }

    fun computeTargetAvailability(
        telemetry: DisplayTelemetry?,
        preserveNativeResolution: Boolean,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): Map<RefreshTarget, TargetAvailability> {
        if (telemetry == null || telemetry.supportedModes.isEmpty()) {
            return RefreshTarget.entries.associateWith {
                TargetAvailability(
                    matchedModeId = null,
                    isHardwareSupported = it == RefreshTarget.ARR || it == RefreshTarget.HZ_60
                )
            }
        }

        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        val vrrProfile = analyzeVrrProfile(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride
        )

        val experimentalLadder = resolveExperimentalVrrLadder(
            telemetry = telemetry,
            preserveNativeResolution = preserveNativeResolution,
            minHzOverride = expVrrMinHzOverride,
            maxHzOverride = expVrrMaxHzOverride
        )

        val computed = RefreshTarget.entries.associateWith { target ->
            val matchedMode = resolveTargetMode(
                telemetry = telemetry,
                target = target,
                preserveNativeResolution = preserveNativeResolution,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
            val supported = when (target) {
                RefreshTarget.ARR -> telemetry.supportsArr
                RefreshTarget.VRR_SUPPORTED -> vrrProfile.isSupported
                RefreshTarget.EXPERIMENTAL_VRR -> experimentalLadder.size >= 2
                RefreshTarget.ADAPTIVE_60_90 -> {
                    val allCandidateRates = candidates.flatMap { mode ->
                        buildList {
                            add(mode.refreshRate)
                            addAll(mode.alternativeRefreshRates)
                        }
                    }
                    val has90 = allCandidateRates.any { abs(it - 90f) < MODE_MATCH_TOLERANCE_HZ }
                    val has60 = allCandidateRates.any { abs(it - 60f) < MODE_MATCH_TOLERANCE_HZ }
                    val candidateMax = allCandidateRates.maxOrNull() ?: 0f
                    val candidateMin = allCandidateRates.minOrNull() ?: Float.MAX_VALUE
                    (has90 && has60) || (candidateMax >= 88f && candidateMin <= 62f)
                }
                else -> {
                    val desired = target.targetHz ?: 60f
                    candidates.any { mode ->
                        abs(mode.refreshRate - desired) < MODE_MATCH_TOLERANCE_HZ ||
                            mode.alternativeRefreshRates.any { abs(it - desired) < MODE_MATCH_TOLERANCE_HZ }
                    }
                }
            }
            val badge = when {
                target == RefreshTarget.VRR_SUPPORTED && supported -> {
                    val minR = vrrProfile.effectiveMinHz.roundToInt()
                    val maxR = vrrProfile.effectiveMaxHz.roundToInt()
                    val prefix = if (vrrProfile.isLtpoLikely) "LTPO" else "VRR"
                    val modeSuffix = matchedMode?.modeId?.let { " • #$it" }.orEmpty()
                    "$prefix $minR–$maxR Hz$modeSuffix"
                }
                target == RefreshTarget.EXPERIMENTAL_VRR && supported -> {
                    "EXP • ${experimentalLadder.joinToString("→")} Hz"
                }
                else -> null
            }
            TargetAvailability(
                matchedModeId = matchedMode?.modeId,
                isHardwareSupported = supported,
                detailBadge = badge
            )
        }

        // Exotic-panel safeguard (e.g. single-mode 75 Hz display): never strand the user with 0 unlocked profiles
        if (computed.values.none { it.isHardwareSupported }) {
            return computed.toMutableMap().apply {
                val currentArr = this[RefreshTarget.ARR]
                this[RefreshTarget.ARR] = TargetAvailability(
                    matchedModeId = currentArr?.matchedModeId ?: candidates.firstOrNull()?.modeId,
                    isHardwareSupported = true,
                    detailBadge = currentArr?.detailBadge
                )
            }
        }
        return computed
    }

    /**
     * Selects the highest-priority profile verified as supported by the screen panel,
     * used when migrating away from a locked/unsupported profile.
     */
    fun resolveFallbackSupportedTarget(
        availability: Map<RefreshTarget, TargetAvailability>
    ): RefreshTarget {
        if (availability.isEmpty()) return RefreshTarget.ARR
        val priority = listOf(
            RefreshTarget.VRR_SUPPORTED,
            RefreshTarget.ARR,
            RefreshTarget.HZ_165,
            RefreshTarget.HZ_144,
            RefreshTarget.HZ_120,
            RefreshTarget.HZ_90,
            RefreshTarget.HZ_60,
            RefreshTarget.HZ_30,
            RefreshTarget.EXPERIMENTAL_VRR,
            RefreshTarget.ADAPTIVE_60_90
        )
        return priority.firstOrNull { availability[it]?.isHardwareSupported == true }
            ?: RefreshTarget.ARR
    }

    /**
     * Resolves the optimal native-resolution mode when Motion Adaptive or Experimental VRR
     * steps between active high refresh and lower/static ceilings. If an active VRR mode already
     * exposes the desired ceiling in alternativeRefreshRates, keeping it avoids mode-switch flicker.
     */
    fun resolveEffectiveMode(
        telemetry: DisplayTelemetry,
        target: RefreshTarget,
        preserveNativeResolution: Boolean,
        ceilingHzOverride: Float? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): DisplayModeInfo? {
        if (ceilingHzOverride == null || !target.isMotionDriven) {
            return resolveTargetMode(
                telemetry = telemetry,
                target = target,
                preserveNativeResolution = preserveNativeResolution,
                vrrMinHzOverride = vrrMinHzOverride,
                vrrMaxHzOverride = vrrMaxHzOverride,
                expVrrMinHzOverride = expVrrMinHzOverride,
                expVrrMaxHzOverride = expVrrMaxHzOverride
            )
        }
        val candidates = filterCandidateModes(telemetry, preserveNativeResolution)
        if (candidates.isEmpty()) return null

        if (target == RefreshTarget.EXPERIMENTAL_VRR) {
            val activeSeamless = candidates.firstOrNull { mode ->
                mode.isActive && (
                    abs(mode.refreshRate - ceilingHzOverride) < MODE_MATCH_TOLERANCE_HZ ||
                        mode.alternativeRefreshRates.any { abs(it - ceilingHzOverride) < MODE_MATCH_TOLERANCE_HZ }
                    )
            }
            if (activeSeamless != null) return activeSeamless

            return candidates.minByOrNull { mode ->
                val directDelta = abs(mode.refreshRate - ceilingHzOverride)
                val altDelta = mode.alternativeRefreshRates.minOfOrNull { abs(it - ceilingHzOverride) } ?: Float.MAX_VALUE
                minOf(directDelta, altDelta)
            }
        }

        if (ceilingHzOverride <= 61f) {
            val activeVrrSupporting60 = candidates.firstOrNull { mode ->
                mode.isActive && (
                    abs(mode.refreshRate - 60f) < MODE_MATCH_TOLERANCE_HZ ||
                        mode.alternativeRefreshRates.any { abs(it - 60f) < MODE_MATCH_TOLERANCE_HZ }
                    )
            }
            if (activeVrrSupporting60 != null) return activeVrrSupporting60

            return candidates.minByOrNull { mode ->
                val directDelta = abs(mode.refreshRate - 60f)
                val altDelta = mode.alternativeRefreshRates.minOfOrNull { abs(it - 60f) } ?: Float.MAX_VALUE
                minOf(directDelta, altDelta)
            }
        }
        return resolveTargetMode(
            telemetry = telemetry,
            target = target,
            preserveNativeResolution = preserveNativeResolution,
            vrrMinHzOverride = vrrMinHzOverride,
            vrrMaxHzOverride = vrrMaxHzOverride,
            expVrrMinHzOverride = expVrrMinHzOverride,
            expVrrMaxHzOverride = expVrrMaxHzOverride
        )
    }

    /**
     * Determines whether display configuration has drifted from the requested [target].
     * For ranged adaptive profiles (ARR, VRR Supported, Experimental VRR, and 90-60 Hz), naturally
     * down-scaling between configured bounds on static content does NOT count as drift.
     */
    fun detectDrift(
        telemetry: DisplayTelemetry,
        target: RefreshTarget,
        preserveNativeResolution: Boolean,
        motionPhase: MotionAdaptivePhase? = null,
        vrrMinHzOverride: Float = 0f,
        vrrMaxHzOverride: Float = 0f,
        experimentalCeilingHz: Float? = null,
        expVrrMinHzOverride: Float = 60f,
        expVrrMaxHzOverride: Float = 0f
    ): Boolean {
        if (preserveNativeResolution && !telemetry.isNativeResolutionActive) {
            return true
        }

        return when (target) {
            RefreshTarget.ARR -> {
                val minDrifted = (telemetry.systemMinSetting ?: 0f) > 1f
                val peakDrifted = telemetry.systemPeakSetting != null &&
                    telemetry.systemPeakSetting < (telemetry.peakHardwareHz - RATE_TOLERANCE_HZ)
                minDrifted || peakDrifted
            }
            RefreshTarget.VRR_SUPPORTED -> {
                val range = resolveVrrSupportedRangeHz(
                    telemetry = telemetry,
                    preserveNativeResolution = preserveNativeResolution,
                    vrrMinHzOverride = vrrMinHzOverride,
                    vrrMaxHzOverride = vrrMaxHzOverride
                )
                val expectedMin = range?.first ?: telemetry.minHardwareHz
                val expectedMax = range?.second ?: telemetry.peakHardwareHz
                val minDrifted = telemetry.systemMinSetting != null &&
                    abs(telemetry.systemMinSetting - expectedMin) > RATE_TOLERANCE_HZ
                val peakDrifted = telemetry.systemPeakSetting != null &&
                    abs(telemetry.systemPeakSetting - expectedMax) > RATE_TOLERANCE_HZ
                val overshotCeiling = telemetry.activeRefreshRate > expectedMax + RATE_TOLERANCE_HZ
                minDrifted || peakDrifted || overshotCeiling
            }
            RefreshTarget.EXPERIMENTAL_VRR -> {
                val expectedFloor = effectiveTargetMinHz(
                    target = RefreshTarget.EXPERIMENTAL_VRR,
                    telemetry = telemetry,
                    preserveNativeResolution = preserveNativeResolution,
                    expVrrMinHzOverride = expVrrMinHzOverride,
                    expVrrMaxHzOverride = expVrrMaxHzOverride
                )
                val expectedPeak = effectiveTargetPeakHz(
                    target = RefreshTarget.EXPERIMENTAL_VRR,
                    telemetry = telemetry,
                    preserveNativeResolution = preserveNativeResolution,
                    ceilingHzOverride = experimentalCeilingHz
                        ?: if (motionPhase == MotionAdaptivePhase.STATIC_60) expectedFloor else null,
                    expVrrMinHzOverride = expVrrMinHzOverride,
                    expVrrMaxHzOverride = expVrrMaxHzOverride
                )
                val minDrifted = telemetry.systemMinSetting != null &&
                    abs(telemetry.systemMinSetting - expectedFloor) > RATE_TOLERANCE_HZ
                val peakDrifted = telemetry.systemPeakSetting != null &&
                    abs(telemetry.systemPeakSetting - expectedPeak) > RATE_TOLERANCE_HZ
                val overshotCeiling = telemetry.activeRefreshRate > expectedPeak + RATE_TOLERANCE_HZ
                minDrifted || peakDrifted || overshotCeiling
            }
            RefreshTarget.ADAPTIVE_60_90 -> {
                val expectedPeak = if (motionPhase == MotionAdaptivePhase.STATIC_60) {
                    60f
                } else {
                    resolveMotion90CeilingHz(telemetry, preserveNativeResolution)
                }
                val minDrifted = telemetry.systemMinSetting != null &&
                    abs(telemetry.systemMinSetting - 60f) > RATE_TOLERANCE_HZ
                val peakDrifted = telemetry.systemPeakSetting != null &&
                    abs(telemetry.systemPeakSetting - expectedPeak) > RATE_TOLERANCE_HZ
                val overshotCeiling = telemetry.activeRefreshRate > expectedPeak + RATE_TOLERANCE_HZ
                minDrifted || peakDrifted || overshotCeiling
            }
            else -> {
                val expectedHz = target.targetHz ?: telemetry.peakHardwareHz
                val minSetting = telemetry.systemMinSetting
                val peakSetting = telemetry.systemPeakSetting
                val settingsDrifted = (minSetting != null && abs(minSetting - expectedHz) > RATE_TOLERANCE_HZ) ||
                    (peakSetting != null && abs(peakSetting - expectedHz) > RATE_TOLERANCE_HZ)
                val matchedMode = resolveTargetMode(telemetry, target, preserveNativeResolution)
                val modeChanged = matchedMode != null && telemetry.activeModeId != matchedMode.modeId
                val rateDrifted = abs(telemetry.activeRefreshRate - expectedHz) > RATE_TOLERANCE_HZ
                settingsDrifted || (modeChanged && rateDrifted)
            }
        }
    }
}
