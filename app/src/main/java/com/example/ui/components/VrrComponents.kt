package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.VrrControlUiState
import com.example.model.VrrPreset
import kotlin.math.abs
import kotlin.math.roundToInt

private val QUICK_VRR_PRESETS = listOf(
    VrrPreset.FULL_RANGE,
    VrrPreset.BATTERY_SAVER,
    VrrPreset.ANTI_FLICKER
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VrrControlPanelCard(
    vrrState: VrrControlUiState,
    onSelectPreset: (VrrPreset) -> Unit,
    onSelectMinHz: (Float) -> Unit,
    onSelectMaxHz: (Float) -> Unit,
    onToggleTouchBoost: (Boolean) -> Unit,
    onTogglePowerBalanced: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val profile = vrrState.profile
    if (!profile.isSupported) return

    val tuning = vrrState.tuning
    val effectiveMin = profile.effectiveMinHz.roundToInt()
    val effectiveMax = profile.effectiveMaxHz.roundToInt()
    val hwMin = profile.hardwareMinHz.roundToInt()
    val hwMax = profile.hardwareMaxHz.roundToInt()
    val isAndroid15Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    val modeKindBadge = when {
        profile.isLtpoLikely -> "LTPO VRR"
        profile.isSeamlessVrr -> "SEAMLESS VRR"
        else -> "ARR HARDWARE"
    }

    val floorSteps = remember(profile.supportedStepsHz, effectiveMax) {
        profile.supportedStepsHz.filter { it <= effectiveMax }
    }
    val ceilingSteps = remember(profile.supportedStepsHz, effectiveMin) {
        profile.supportedStepsHz.filter { it >= effectiveMin }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("vrr_control_panel_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Column {
                        Text(
                            text = "VRR Tuning & Optimization",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Active window $effectiveMin–$effectiveMax Hz (panel $hwMin–$hwMax Hz • Mode #${profile.preferredModeId ?: "-"})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = modeKindBadge,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            // One-tap optimization presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "OPTIMIZATION PRESET",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QUICK_VRR_PRESETS.forEach { preset ->
                        val selected = vrrState.activePreset == preset
                        val onPresetClick = remember(preset, onSelectPreset) { { onSelectPreset(preset) } }
                        FilterChip(
                            selected = selected,
                            onClick = onPresetClick,
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("vrr_preset_${preset.id}")
                        )
                    }
                }
            }

            if (profile.supportedStepsHz.size >= 2) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // VRR Floor (Min Hz) Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "VRR FLOOR (MIN HZ)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (tuning.minHzOverride <= 0f) "Auto ($hwMin Hz)" else "$effectiveMin Hz",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isAutoMin = tuning.minHzOverride <= 0f
                        val onAutoMinClick = remember(onSelectMinHz) { { onSelectMinHz(0f) } }
                        FilterChip(
                            selected = isAutoMin,
                            onClick = onAutoMinClick,
                            label = { Text("Auto") },
                            modifier = Modifier.testTag("vrr_min_auto")
                        )
                        floorSteps.forEach { stepHz ->
                            val selected = !isAutoMin && abs(tuning.minHzOverride - stepHz) < 1.5f
                            val onStepClick = remember(stepHz, onSelectMinHz) { { onSelectMinHz(stepHz.toFloat()) } }
                            FilterChip(
                                selected = selected,
                                onClick = onStepClick,
                                label = { Text("$stepHz Hz") },
                                modifier = Modifier.testTag("vrr_min_$stepHz")
                            )
                        }
                    }
                }

                // VRR Ceiling (Max Hz) Selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "VRR CEILING (MAX HZ)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (tuning.maxHzOverride <= 0f) "Auto ($hwMax Hz)" else "$effectiveMax Hz",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isAutoMax = tuning.maxHzOverride <= 0f
                        val onAutoMaxClick = remember(onSelectMaxHz) { { onSelectMaxHz(0f) } }
                        FilterChip(
                            selected = isAutoMax,
                            onClick = onAutoMaxClick,
                            label = { Text("Auto") },
                            modifier = Modifier.testTag("vrr_max_auto")
                        )
                        ceilingSteps.forEach { stepHz ->
                            val selected = !isAutoMax && abs(tuning.maxHzOverride - stepHz) < 1.5f
                            val onStepClick = remember(stepHz, onSelectMaxHz) { { onSelectMaxHz(stepHz.toFloat()) } }
                            FilterChip(
                                selected = selected,
                                onClick = onStepClick,
                                label = { Text("$stepHz Hz") },
                                modifier = Modifier.testTag("vrr_max_$stepHz")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            // Android 15+ native ARR Window flags (seamless touch boost & power-savings balance)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Touch Boost on Interaction",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isAndroid15Plus) {
                                "Boosts VRR cadence on finger touch (Android 15+ ARR API)"
                            } else {
                                "Preferred VRR touch boost policy (enforced natively on Android 15+)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = tuning.touchBoostEnabled,
                    onCheckedChange = onToggleTouchBoost,
                    modifier = Modifier.testTag("vrr_touch_boost_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "ARR Power-Balanced Downscaling",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Allows seamless frame-rate step-down during slow scrolls & idle views",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = tuning.powerSavingsBalanced,
                    onCheckedChange = onTogglePowerBalanced,
                    modifier = Modifier.testTag("vrr_power_balanced_switch")
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(
                        text = if (profile.isSeamlessVrr) {
                            "Seamless VRR Engine Active: Uses CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS and skips redundant system writes during natural VRR refresh steps."
                        } else {
                            "Hardware ARR Active: Scales across ${profile.supportedStepsHz.joinToString("/") { "${it}Hz" }} with lightweight battery-safe drift auditing."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
        }
    }
}
