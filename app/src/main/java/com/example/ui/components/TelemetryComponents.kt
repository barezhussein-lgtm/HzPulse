package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ApiInvocationResult
import com.example.model.ApiStatus
import com.example.model.DisplayTelemetry
import com.example.model.RefreshTarget
import com.example.model.VrrHardwareProfile
import kotlin.math.roundToInt

private val GAUGE_TICK_RATES = floatArrayOf(30f, 60f, 90f, 120f, 144f, 165f)
private val GAUGE_TICK_LABELS = listOf("30", "60", "90", "120", "144", "165 Hz")

@Immutable
data class HeroTelemetrySlice(
    val telemetry: DisplayTelemetry?,
    val selectedTarget: RefreshTarget,
    val isServiceRunning: Boolean,
    val preserveNativeRes: Boolean,
    val vrrProfile: VrrHardwareProfile = VrrHardwareProfile(),
    val vrrMinHzOverride: Float = 0f,
    val vrrMaxHzOverride: Float = 0f,
    val expVrrMinHz: Int = 60,
    val expVrrMaxHz: Int = 120,
    val motion90CeilingHz: Int = 90
)

@Immutable
private data class OperatingBandRange(
    val minHz: Float,
    val maxHz: Float
)

@Immutable
private data class CapabilityBadgeState(
    val text: String,
    val highlighted: Boolean
)

@Immutable
private data class TargetModeSummary(
    val target: RefreshTarget,
    val activeModeId: Int?
)

@Immutable
private data class HeroMetricsSummary(
    val resLabel: String,
    val resValue: String,
    val minPeakValue: String
)

@Composable
fun SharedLiveRatePill(
    activeHz: Int,
    targetLabel: String,
    modifier: Modifier = Modifier
) {
    StatusPill(
        text = "$activeHz Hz • $targetLabel",
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.testTag("shared_live_rate_pill")
    )
}

@Composable
fun DisplayTelemetryHeroCard(
    heroState: State<HeroTelemetrySlice>,
    isCompactWidth: Boolean = false,
    modifier: Modifier = Modifier
) {
    val activeHzState = remember(heroState) {
        derivedStateOf { heroState.value.telemetry?.activeRefreshRate ?: 60f }
    }
    val gaugeMaxHzState = remember(heroState) {
        derivedStateOf {
            val peakHz = (heroState.value.telemetry?.peakHardwareHz ?: 165f).coerceAtLeast(60f)
            maxOf(peakHz, 165f)
        }
    }

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val secondaryGlow = MaterialTheme.colorScheme.secondary.copy(alpha = 0.06f)
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("telemetry_hero_card"),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = surfaceColor)
    ) {
        Column(
            modifier = Modifier
                .drawWithCache {
                    val accentBrush = Brush.linearGradient(
                        colors = listOf(primaryGlow, Color.Transparent, secondaryGlow),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )
                    onDrawBehind {
                        drawRect(brush = accentBrush)
                    }
                }
                .padding(if (isCompactWidth) 16.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCompactWidth) 12.dp else 14.dp)
        ) {
            HeroStatusHeaderRow(heroState = heroState)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                ActiveRefreshRateReadout(
                    activeHzState = activeHzState,
                    isCompactWidth = isCompactWidth
                )
                Spacer(modifier = Modifier.width(8.dp))
                HeroTargetModeReadout(
                    heroState = heroState,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }

            val operatingBandState = remember(heroState) {
                derivedStateOf {
                    val s = heroState.value
                    val t = s.telemetry ?: return@derivedStateOf null
                    when (s.selectedTarget) {
                        RefreshTarget.VRR_SUPPORTED -> {
                            if (s.vrrProfile.isSupported) {
                                OperatingBandRange(s.vrrProfile.effectiveMinHz, s.vrrProfile.effectiveMaxHz)
                            } else {
                                null
                            }
                        }
                        RefreshTarget.EXPERIMENTAL_VRR -> {
                            OperatingBandRange(s.expVrrMinHz.toFloat(), s.expVrrMaxHz.toFloat())
                        }
                        RefreshTarget.ADAPTIVE_60_90 -> {
                            OperatingBandRange(60f, s.motion90CeilingHz.toFloat())
                        }
                        RefreshTarget.ARR -> {
                            OperatingBandRange(t.minHardwareHz, t.peakHardwareHz)
                        }
                        else -> null
                    }
                }
            }

            RefreshSpectrumGaugeBar(
                activeHzState = activeHzState,
                gaugeMaxHzState = gaugeMaxHzState,
                operatingBandState = operatingBandState
            )

            HeroMetricsRow(heroState = heroState)
        }
    }
}

@Composable
private fun HeroStatusHeaderRow(
    heroState: State<HeroTelemetrySlice>
) {
    val isServiceRunning by remember(heroState) {
        derivedStateOf { heroState.value.isServiceRunning }
    }
    val capabilityBadge by remember(heroState) {
        derivedStateOf {
            val s = heroState.value
            val text = when {
                s.selectedTarget == RefreshTarget.VRR_SUPPORTED -> {
                    val profile = s.vrrProfile
                    if (profile.isSupported) {
                        val prefix = if (profile.isLtpoLikely) "LTPO" else "VRR"
                        "$prefix ${profile.effectiveMinHz.roundToInt()}–${profile.effectiveMaxHz.roundToInt()} HZ"
                    } else {
                        "VRR PROFILE"
                    }
                }
                s.selectedTarget == RefreshTarget.EXPERIMENTAL_VRR -> {
                    "EXP VRR ${s.expVrrMinHz}–${s.expVrrMaxHz} HZ"
                }
                s.selectedTarget == RefreshTarget.ADAPTIVE_60_90 -> "60–90 VRR"
                s.telemetry?.supportsArr == true -> "ARR CAPABLE"
                else -> "FIXED VSYNC"
            }
            val highlighted = s.telemetry?.supportsArr == true ||
                s.selectedTarget == RefreshTarget.VRR_SUPPORTED ||
                s.selectedTarget == RefreshTarget.EXPERIMENTAL_VRR ||
                s.selectedTarget == RefreshTarget.ADAPTIVE_60_90
            CapabilityBadgeState(text = text, highlighted = highlighted)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(
                        if (isServiceRunning) MaterialTheme.colorScheme.secondary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    )
            )
            Text(
                text = if (isServiceRunning) "MONITOR ACTIVE" else "MONITOR PAUSED",
                style = MaterialTheme.typography.labelMedium,
                color = if (isServiceRunning) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        StatusPill(
            text = capabilityBadge.text,
            containerColor = if (capabilityBadge.highlighted) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            contentColor = if (capabilityBadge.highlighted) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun ActiveRefreshRateReadout(
    activeHzState: State<Float>,
    isCompactWidth: Boolean = false
) {
    val targetHzInt by remember(activeHzState) {
        derivedStateOf { activeHzState.value.roundToInt() }
    }
    val animatedHz by animateIntAsState(
        targetValue = targetHzInt,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "hz_number_anim"
    )
    Column {
        Text(
            text = "ACTIVE PANEL RATE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "$animatedHz",
                style = if (isCompactWidth) {
                    MaterialTheme.typography.displayMedium
                } else {
                    MaterialTheme.typography.displayLarge
                },
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Hz",
                style = if (isCompactWidth) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineSmall
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = if (isCompactWidth) 6.dp else 8.dp)
            )
        }
    }
}

@Composable
private fun HeroTargetModeReadout(
    heroState: State<HeroTelemetrySlice>,
    modifier: Modifier = Modifier
) {
    val summary by remember(heroState) {
        derivedStateOf {
            val s = heroState.value
            TargetModeSummary(
                target = s.selectedTarget,
                activeModeId = s.telemetry?.activeModeId
            )
        }
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End
    ) {
        Text(
            text = "TARGET PROFILE",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = summary.target.label,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "Mode #${summary.activeModeId ?: "-"}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RefreshSpectrumGaugeBar(
    activeHzState: State<Float>,
    gaugeMaxHzState: State<Float>,
    operatingBandState: State<OperatingBandRange?>
) {
    val targetFraction by remember(activeHzState, gaugeMaxHzState) {
        derivedStateOf { (activeHzState.value / gaugeMaxHzState.value).coerceIn(0.08f, 1f) }
    }
    val animatedFractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "hz_gauge_fraction"
    )
    val gaugeMaxHz by gaugeMaxHzState

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val bandTrackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)
    val bandBoundColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f)
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val dotOutlineColor = MaterialTheme.colorScheme.surfaceContainerLow
    val barBrush = remember(primaryColor, secondaryColor) {
        Brush.horizontalGradient(listOf(primaryColor, secondaryColor))
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .semantics {
                    contentDescription = "Refresh rate gauge showing ${activeHzState.value.roundToInt()} Hz"
                }
        ) {
            val fraction = animatedFractionState.value
            val band = operatingBandState.value
            val barHeight = 8.dp.toPx()
            val topOffset = (size.height - barHeight) / 2f
            val radius = CornerRadius(barHeight / 2f, barHeight / 2f)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, topOffset),
                size = Size(size.width, barHeight),
                cornerRadius = radius
            )
            // Highlight configured VRR operating window directly in draw phase (zero extra recompositions)
            if (band != null && band.maxHz > band.minHz) {
                val startX = (band.minHz / gaugeMaxHz).coerceIn(0f, 1f) * size.width
                val endX = (band.maxHz / gaugeMaxHz).coerceIn(0f, 1f) * size.width
                val bandWidth = (endX - startX).coerceAtLeast(barHeight)
                drawRoundRect(
                    color = bandTrackColor,
                    topLeft = Offset(startX, topOffset),
                    size = Size(bandWidth, barHeight),
                    cornerRadius = radius
                )
            }
            for (hz in GAUGE_TICK_RATES) {
                val x = (hz / gaugeMaxHz).coerceIn(0f, 1f) * size.width
                drawLine(
                    color = tickColor,
                    start = Offset(x, topOffset + 1.dp.toPx()),
                    end = Offset(x, topOffset + barHeight - 1.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
            val fillWidth = (size.width * fraction).coerceAtLeast(barHeight)
            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(0f, topOffset),
                size = Size(fillWidth, barHeight),
                cornerRadius = radius
            )
            if (band != null && band.maxHz > band.minHz) {
                val minX = (band.minHz / gaugeMaxHz).coerceIn(0.01f, 0.99f) * size.width
                val maxX = (band.maxHz / gaugeMaxHz).coerceIn(0.01f, 0.99f) * size.width
                drawLine(
                    color = bandBoundColor,
                    start = Offset(minX, 1.dp.toPx()),
                    end = Offset(minX, size.height - 1.dp.toPx()),
                    strokeWidth = 2.dp.toPx()
                )
                drawLine(
                    color = bandBoundColor,
                    start = Offset(maxX, 1.dp.toPx()),
                    end = Offset(maxX, size.height - 1.dp.toPx()),
                    strokeWidth = 2.dp.toPx()
                )
            }
            val dotX = (size.width * fraction).coerceIn(barHeight / 2f, size.width - barHeight / 2f)
            drawCircle(
                color = dotOutlineColor,
                radius = 6.5.dp.toPx(),
                center = Offset(dotX, size.height / 2f)
            )
            drawCircle(
                color = secondaryColor,
                radius = 4.5.dp.toPx(),
                center = Offset(dotX, size.height / 2f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            GAUGE_TICK_LABELS.forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }
    }
}

@Composable
private fun HeroMetricsRow(
    heroState: State<HeroTelemetrySlice>
) {
    val metrics by remember(heroState) {
        derivedStateOf {
            val s = heroState.value
            val t = s.telemetry
            HeroMetricsSummary(
                resLabel = if (s.preserveNativeRes) "NATIVE RES LOCKED" else "RESOLUTION",
                resValue = "${t?.activeWidth ?: 0}×${t?.activeHeight ?: 0}",
                minPeakValue = "${t?.systemMinSetting?.roundToInt() ?: "--"} / ${t?.systemPeakSetting?.roundToInt() ?: "--"} Hz"
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TelemetryMetricPill(
            label = metrics.resLabel,
            value = metrics.resValue,
            modifier = Modifier.weight(1f)
        )
        TelemetryMetricPill(
            label = "SYS MIN / PEAK",
            value = metrics.minPeakValue,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun TelemetryMetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun RefreshProfileCard(
    target: RefreshTarget,
    isSelected: Boolean,
    isHardwareSupported: Boolean,
    matchedModeId: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    detailBadge: String? = null
) {
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_card_${target.id}"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(if (isSelected && enabled) 1.5.dp else 1.dp, borderColor),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            disabledContainerColor = containerColor
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = when {
                    !enabled -> MaterialTheme.colorScheme.surfaceVariant
                    isSelected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = when {
                            !enabled -> Icons.Filled.Lock
                            target.isRangedAdaptive -> Icons.Filled.Bolt
                            else -> Icons.Filled.Speed
                        },
                        contentDescription = null,
                        tint = when {
                            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                            isSelected -> MaterialTheme.colorScheme.onPrimary
                            else -> MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = target.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (enabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!enabled) {
                        StatusPill(
                            text = "LOCKED",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (!detailBadge.isNullOrBlank()) {
                        val isExperimental = target == RefreshTarget.EXPERIMENTAL_VRR
                        StatusPill(
                            text = detailBadge,
                            containerColor = if (isExperimental) MaterialTheme.colorScheme.tertiaryContainer
                            else MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = if (isExperimental) MaterialTheme.colorScheme.onTertiaryContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    } else if (matchedModeId != null) {
                        StatusPill(
                            text = "HARDWARE OK • #$matchedModeId",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    } else {
                        StatusPill(
                            text = if (target == RefreshTarget.ARR) "ARR OK" else "VRR STEP",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        !enabled && target == RefreshTarget.ARR ->
                            "Locked • Screen panel does not support Adaptive Refresh Rate (ARR)"
                        !enabled && target == RefreshTarget.VRR_SUPPORTED ->
                            "Locked • Screen panel does not advertise VRR / ARR steps"
                        !enabled && target == RefreshTarget.EXPERIMENTAL_VRR ->
                            "Locked • Screen panel requires at least 2 distinct refresh rates"
                        !enabled && target == RefreshTarget.ADAPTIVE_60_90 ->
                            "Locked • Screen panel requires 90+ Hz & 60 Hz steps for Motion Adaptive"
                        !enabled -> "Locked • ${target.shortLabel} not supported by this screen panel"
                        else -> target.subtitle
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isSelected && enabled) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "${target.label} selected",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun RefreshProfileTile(
    target: RefreshTarget,
    isSelected: Boolean,
    isHardwareSupported: Boolean,
    matchedModeId: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 104.dp)
            .testTag("profile_card_${target.id}"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(if (isSelected && enabled) 1.5.dp else 1.dp, borderColor),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            disabledContainerColor = containerColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${target.targetHz?.roundToInt() ?: 60}",
                        style = MaterialTheme.typography.headlineMedium,
                        color = when {
                            !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                            isSelected -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "Hz",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                when {
                    !enabled -> Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = "${target.label} unsupported",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    isSelected -> Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "${target.label} selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            val badgeText = when {
                !enabled -> "LOCKED"
                matchedModeId != null -> "HW • #$matchedModeId"
                isHardwareSupported -> "VRR STEP"
                else -> "LOCKED"
            }
            StatusPill(
                text = badgeText,
                containerColor = when {
                    !enabled -> MaterialTheme.colorScheme.surfaceVariant
                    isSelected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = when {
                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    isSelected -> MaterialTheme.colorScheme.onPrimary
                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                }
            )

            Text(
                text = if (!enabled) "Not supported by panel" else target.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ApiResultRow(
    result: ApiInvocationResult,
    modifier: Modifier = Modifier
) {
    val style = when (result.status) {
        ApiStatus.APPLIED -> ApiBadgeStyle(
            "APPLIED",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Filled.CheckCircle
        )
        ApiStatus.FALLBACK_APPLIED -> ApiBadgeStyle(
            "BRIDGED",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Outlined.SettingsSuggest
        )
        ApiStatus.PERMISSION_REQUIRED -> ApiBadgeStyle(
            "PERM REQ",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            Icons.Filled.Lock
        )
        ApiStatus.RESTRICTED_BY_OS -> ApiBadgeStyle(
            "OS GATE",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Filled.Shield
        )
        ApiStatus.UNSUPPORTED -> ApiBadgeStyle(
            "N/A",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Outlined.Info
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = style.icon,
            contentDescription = null,
            tint = style.contentColor,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = result.apiName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatusPill(
                    text = style.label,
                    containerColor = style.containerColor,
                    contentColor = style.contentColor
                )
            }
            Text(
                text = result.targetDetail,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = result.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Immutable
private data class ApiBadgeStyle(
    val label: String,
    val containerColor: Color,
    val contentColor: Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)
