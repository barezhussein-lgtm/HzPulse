package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.ExperimentalVrrPhase
import com.example.model.ExperimentalVrrSlideSpeed
import com.example.model.ExperimentalVrrUiState
import com.example.model.MotionAdaptiveUiState
import kotlin.math.roundToLong

private val EXP_VRR_IDLE_PRESETS_MS = listOf(200L, 500L, 1_000L, 1_500L, 3_000L, 5_000L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExperimentalVrrPanelCard(
    state: ExperimentalVrrUiState,
    onSelectBounds: (minHz: Float, maxHz: Float) -> Unit,
    onSelectTopHz: (Float) -> Unit,
    onSelectBottomHz: (Float) -> Unit,
    onSelectSlideStepMs: (Long) -> Unit,
    onSelectIdleTimeoutMs: (Long) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val phaseContainer = when (state.phase) {
        ExperimentalVrrPhase.PEAK -> MaterialTheme.colorScheme.primaryContainer
        ExperimentalVrrPhase.SLIDING -> MaterialTheme.colorScheme.tertiaryContainer
        ExperimentalVrrPhase.STATIC_60 -> MaterialTheme.colorScheme.secondaryContainer
    }
    val phaseContent = when (state.phase) {
        ExperimentalVrrPhase.PEAK -> MaterialTheme.colorScheme.onPrimaryContainer
        ExperimentalVrrPhase.SLIDING -> MaterialTheme.colorScheme.onTertiaryContainer
        ExperimentalVrrPhase.STATIC_60 -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val phaseLabel = when (state.phase) {
        ExperimentalVrrPhase.PEAK -> "TOP ${state.currentCeilingHz} HZ"
        ExperimentalVrrPhase.SLIDING -> "SLIDING ${state.currentCeilingHz} HZ"
        ExperimentalVrrPhase.STATIC_60 -> "STATIC ${state.floorHz} HZ"
    }

    val availableDesc = state.availableRatesHz
    val panelPeak = availableDesc.firstOrNull() ?: state.effectiveMaxHz
    val panelMin = availableDesc.lastOrNull() ?: state.effectiveMinHz
    val topCandidates = remember(availableDesc, panelMin) {
        availableDesc.filter { it > panelMin }
    }
    val bottomCandidates = remember(availableDesc, state.effectiveMaxHz) {
        availableDesc.filter { it < state.effectiveMaxHz }.sorted()
    }
    val supports60 = remember(availableDesc) { availableDesc.contains(60) }
    val supports90 = remember(availableDesc) { availableDesc.contains(90) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("experimental_vrr_panel_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.22f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Experimental VRR Slide Engine",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Snaps to ${state.peakHz} Hz on use, slides down to ${state.floorHz} Hz when still",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = phaseLabel,
                    containerColor = phaseContainer,
                    contentColor = phaseContent
                )
            }

            // Live descending hardware step ladder visualizer
            if (state.ladderStepsHz.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Speed,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Hardware Slide-Down Ladder",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "${state.ladderStepsHz.size} steps • ${state.slideSpeed.detail}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.ladderStepsHz.forEachIndexed { index, stepHz ->
                                val isActiveStep = stepHz == state.currentCeilingHz
                                val stepBg = when {
                                    isActiveStep && stepHz == state.peakHz -> MaterialTheme.colorScheme.primary
                                    isActiveStep && stepHz == state.floorHz -> MaterialTheme.colorScheme.secondary
                                    isActiveStep -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                }
                                val stepFg = when {
                                    isActiveStep && stepHz == state.peakHz -> MaterialTheme.colorScheme.onPrimary
                                    isActiveStep && stepHz == state.floorHz -> MaterialTheme.colorScheme.onSecondary
                                    isActiveStep -> MaterialTheme.colorScheme.onTertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = stepBg,
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .testTag("exp_vrr_step_$stepHz")
                                ) {
                                    Text(
                                        text = "$stepHz Hz",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isActiveStep) FontWeight.Bold else FontWeight.Medium,
                                        color = stepFg,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                                if (index < state.ladderStepsHz.lastIndex) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Custom Top & Bottom Refresh Rate Pickers (panel-supported rates only)
            if (availableDesc.size >= 2) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // Quick range presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "QUICK SLIDE PRESETS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val onPeak60Click = remember(onSelectBounds) { { onSelectBounds(60f, 0f) } }
                    val on9060Click = remember(onSelectBounds) { { onSelectBounds(60f, 90f) } }
                    val onPeakMinClick = remember(onSelectBounds) { { onSelectBounds(0f, 0f) } }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (supports60 && panelPeak > 60) {
                            FilterChip(
                                selected = state.effectiveMaxHz == panelPeak && state.effectiveMinHz == 60,
                                onClick = onPeak60Click,
                                label = { Text("Peak ($panelPeak) → 60") },
                                modifier = Modifier.testTag("exp_vrr_preset_peak_60")
                            )
                        }
                        if (supports90 && supports60 && panelPeak != 90) {
                            FilterChip(
                                selected = state.effectiveMaxHz == 90 && state.effectiveMinHz == 60,
                                onClick = on9060Click,
                                label = { Text("90 → 60") },
                                modifier = Modifier.testTag("exp_vrr_preset_90_60")
                            )
                        }
                        if (panelMin < 60 || !supports60) {
                            FilterChip(
                                selected = state.effectiveMaxHz == panelPeak && state.effectiveMinHz == panelMin,
                                onClick = onPeakMinClick,
                                label = { Text("Peak ($panelPeak) → Min ($panelMin)") },
                                modifier = Modifier.testTag("exp_vrr_preset_peak_min")
                            )
                        }
                    }
                }

                // Top Refresh Rate (On Use)
                if (topCandidates.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Top Refresh Rate (On Use)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${state.effectiveMaxHz} Hz",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            topCandidates.forEach { hz ->
                                val isSelected = hz == state.effectiveMaxHz
                                val chipLabel = if (hz == panelPeak) "$hz Hz (Peak)" else "$hz Hz"
                                val onTopClick = remember(hz, panelPeak, onSelectTopHz) {
                                    {
                                        val overrideVal = if (hz == panelPeak) 0f else hz.toFloat()
                                        onSelectTopHz(overrideVal)
                                    }
                                }
                                FilterChip(
                                    selected = isSelected,
                                    onClick = onTopClick,
                                    label = { Text(chipLabel) },
                                    modifier = Modifier.testTag("exp_vrr_top_$hz")
                                )
                            }
                        }
                    }
                }

                // Bottom Refresh Rate (Static Floor)
                if (bottomCandidates.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Bottom Refresh Rate (Static Floor)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${state.effectiveMinHz} Hz",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            bottomCandidates.forEach { hz ->
                                val isSelected = hz == state.effectiveMinHz
                                val chipLabel = if (hz == panelMin) "$hz Hz (Min)" else "$hz Hz"
                                val onBottomClick = remember(hz, panelMin, onSelectBottomHz) {
                                    {
                                        val overrideVal = if (hz == panelMin) 0f else hz.toFloat()
                                        onSelectBottomHz(overrideVal)
                                    }
                                }
                                FilterChip(
                                    selected = isSelected,
                                    onClick = onBottomClick,
                                    label = { Text(chipLabel) },
                                    modifier = Modifier.testTag("exp_vrr_bottom_$hz")
                                )
                            }
                        }
                    }
                }

                // Slide-Down Glide Speed
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Slide-Down Speed",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = state.slideSpeed.detail,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ExperimentalVrrSlideSpeed.entries.forEach { speed ->
                            val onSpeedClick = remember(speed, onSelectSlideStepMs) {
                                { onSelectSlideStepMs(speed.stepIntervalMs) }
                            }
                            FilterChip(
                                selected = state.slideSpeed == speed,
                                onClick = onSpeedClick,
                                label = { Text(speed.label) },
                                modifier = Modifier.testTag("exp_vrr_speed_${speed.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Customizable idle slide-down delay (0.2s - 5.0s, 0.1s precision)
            var sliderMs by remember(state.idleTimeoutMs) {
                mutableFloatStateOf(
                    MotionAdaptiveUiState.normalizeIdleTimeoutMs(state.idleTimeoutMs).toFloat()
                )
            }
            val displayedTimeoutMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(sliderMs.roundToLong())

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Static Screen Slide-Down Delay",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Custom 0.2s – 5.0s hold before sliding to ${state.floorHz} Hz",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = MotionAdaptiveUiState.formatIdleTimeout(displayedTimeoutMs),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = {
                        val next = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                            displayedTimeoutMs - MotionAdaptiveUiState.IDLE_TIMEOUT_STEP_MS
                        )
                        sliderMs = next.toFloat()
                        onSelectIdleTimeoutMs(next)
                    },
                    enabled = displayedTimeoutMs > MotionAdaptiveUiState.MIN_IDLE_TIMEOUT_MS,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("exp_vrr_idle_minus_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Remove,
                        contentDescription = "Decrease Experimental VRR idle delay by 0.1 seconds"
                    )
                }
                Slider(
                    value = sliderMs,
                    onValueChange = { raw ->
                        sliderMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(raw.roundToLong()).toFloat()
                    },
                    onValueChangeFinished = {
                        val committed = MotionAdaptiveUiState.normalizeIdleTimeoutMs(sliderMs.roundToLong())
                        sliderMs = committed.toFloat()
                        onSelectIdleTimeoutMs(committed)
                    },
                    valueRange = MotionAdaptiveUiState.MIN_IDLE_TIMEOUT_MS.toFloat()..MotionAdaptiveUiState.MAX_IDLE_TIMEOUT_MS.toFloat(),
                    steps = 47,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("exp_vrr_idle_slider")
                )
                IconButton(
                    onClick = {
                        val next = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                            displayedTimeoutMs + MotionAdaptiveUiState.IDLE_TIMEOUT_STEP_MS
                        )
                        sliderMs = next.toFloat()
                        onSelectIdleTimeoutMs(next)
                    },
                    enabled = displayedTimeoutMs < MotionAdaptiveUiState.MAX_IDLE_TIMEOUT_MS,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("exp_vrr_idle_plus_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Increase Experimental VRR idle delay by 0.1 seconds"
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EXP_VRR_IDLE_PRESETS_MS.forEach { presetMs ->
                    val selected = displayedTimeoutMs == presetMs
                    val onPresetClick = remember(presetMs, onSelectIdleTimeoutMs) {
                        {
                            sliderMs = presetMs.toFloat()
                            onSelectIdleTimeoutMs(presetMs)
                        }
                    }
                    FilterChip(
                        selected = selected,
                        onClick = onPresetClick,
                        label = { Text(MotionAdaptiveUiState.formatIdleTimeout(presetMs)) },
                        modifier = Modifier.testTag("exp_vrr_idle_preset_$presetMs")
                    )
                }
            }

            // Cross-app listener status
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (state.isCrossAppConnected) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                },
                border = BorderStroke(
                    1.dp,
                    if (state.isCrossAppConnected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isCrossAppConnected) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = if (state.isCrossAppConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = if (state.isCrossAppConnected) "System-Wide Touch & Scroll Active" else "In-App Only (Enable System-Wide)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (state.isCrossAppConnected) {
                                    "Snaps to ${state.peakHz} Hz on touch/scroll across all apps and slides down to ${state.floorHz} Hz when idle."
                                } else {
                                    "Enable HzPulse Motion Detector in Accessibility for cross-app Experimental VRR."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (!state.isCrossAppConnected) {
                        Spacer(modifier = Modifier.size(8.dp))
                        OutlinedButton(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("exp_vrr_enable_accessibility_button")
                        ) {
                            Text("Enable")
                        }
                    }
                }
            }
        }
    }
}
