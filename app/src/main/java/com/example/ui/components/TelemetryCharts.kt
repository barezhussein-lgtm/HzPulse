package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.display.ProfilePowerSummary
import com.example.display.TelemetryHistorySample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

@Immutable
enum class BatteryOverlayMetric(val label: String, val unit: String) {
    POWER_MW("Power (mW)", "mW"),
    BATTERY_PCT("Battery (%)", "%")
}

private val OVERLAY_METRICS = BatteryOverlayMetric.entries

/**
 * Interactive dual-axis Composed Area + Line chart correlating historical refresh rate (Hz)
 * with real Android BatteryManager power draw (mW) or battery level (%).
 */
@Composable
fun RefreshBatteryComposedChart(
    samples: List<TelemetryHistorySample>,
    peakPanelHz: Float,
    modifier: Modifier = Modifier
) {
    var overlayMetric by remember { mutableStateOf(BatteryOverlayMetric.POWER_MW) }
    var inspectedIndex by remember(samples.size) { mutableIntStateOf(-1) }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val inspectedSample by remember(samples) {
        derivedStateOf {
            if (inspectedIndex in samples.indices) samples[inspectedIndex] else null
        }
    }

    val maxHz = remember(samples, peakPanelHz) {
        val peakSampleHz = samples.maxOfOrNull { it.refreshRateHz } ?: 60f
        val raw = maxOf(peakPanelHz, peakSampleHz, 60f)
        (ceil(raw / 30f) * 30f).coerceAtLeast(60f)
    }

    val maxSecondary = remember(samples, overlayMetric) {
        if (overlayMetric == BatteryOverlayMetric.BATTERY_PCT) {
            100f
        } else {
            val peakMw = samples.maxOfOrNull { it.powerDrawMw } ?: 0f
            if (peakMw <= 10f) 1000f else (ceil((peakMw * 1.18f) / 250f) * 250f).coerceAtLeast(500f)
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryLineColor = if (overlayMetric == BatteryOverlayMetric.POWER_MW) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.secondary
    }
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val crosshairColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val surfaceColor = MaterialTheme.colorScheme.background

    val latestSamples by rememberUpdatedState(samples)
    val latestInspected by rememberUpdatedState(inspectedIndex)

    val hzLinePath = remember { Path() }
    val hzAreaPath = remember { Path() }
    val batteryLinePath = remember { Path() }
    val hzPoints = remember { ArrayList<Offset>(128) }
    val batteryPoints = remember { ArrayList<Offset>(128) }
    val gridFractions = remember { floatArrayOf(0.25f, 0.5f, 0.75f) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f) }
    val areaColors = remember(primaryColor) { listOf(primaryColor.copy(alpha = 0.30f), Color.Transparent) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("refresh_battery_composed_chart_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ShowChart,
                        contentDescription = null,
                        tint = primaryColor
                    )
                    Column {
                        Text(
                            text = "Refresh Rate vs Battery Trend",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tap or drag across chart to inspect exact samples",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OVERLAY_METRICS.forEach { metric ->
                    val onClick = remember(metric) { { overlayMetric = metric } }
                    FilterChip(
                        selected = overlayMetric == metric,
                        onClick = onClick,
                        label = { Text(metric.label) },
                        modifier = Modifier.testTag("trend_overlay_${metric.name.lowercase()}")
                    )
                }
            }

            if (inspectedSample != null) {
                TrendTooltipCard(
                    sample = inspectedSample!!,
                    formattedTime = remember(inspectedSample!!.timestampMillis) {
                        timeFormat.format(Date(inspectedSample!!.timestampMillis))
                    },
                    onDismiss = { inspectedIndex = -1 }
                )
            }

            if (samples.size < 2) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = surfaceColor,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trend_chart_empty_state")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp)
                        )
                        Text(
                            text = if (samples.isEmpty()) "Collecting Hardware Telemetry" else "1 Sample Recorded — Capturing Trend",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Real BatteryManager power draw and active display Hz are sampled automatically every few seconds and whenever you switch VRR profiles.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = surfaceColor,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("trend_composed_canvas")
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        // Top dual-axis peak labels
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${maxHz.roundToInt()} Hz",
                                style = MaterialTheme.typography.labelSmall,
                                color = primaryColor
                            )
                            Text(
                                text = if (overlayMetric == BatteryOverlayMetric.BATTERY_PCT) {
                                    "100%"
                                } else {
                                    "${maxSecondary.roundToInt()} mW"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = secondaryLineColor
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(186.dp)
                                .semantics {
                                    contentDescription = "Dual axis refresh rate and battery chart with ${samples.size} recorded points"
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures { offset ->
                                        val list = latestSamples
                                        if (list.size >= 2 && size.width > 0) {
                                            val idx = ((offset.x / size.width.toFloat()) * (list.size - 1))
                                                .roundToInt()
                                                .coerceIn(0, list.lastIndex)
                                            inspectedIndex = if (idx == latestInspected) -1 else idx
                                        }
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures { change, _ ->
                                        val list = latestSamples
                                        if (list.size >= 2 && size.width > 0) {
                                            val idx = ((change.position.x / size.width.toFloat()) * (list.size - 1))
                                                .roundToInt()
                                                .coerceIn(0, list.lastIndex)
                                            inspectedIndex = idx
                                        }
                                    }
                                }
                                .drawWithCache {
                                    val w = size.width
                                    val h = size.height
                                    val verticalPad = 8.dp.toPx()
                                    val usableH = (h - verticalPad * 2f).coerceAtLeast(1f)
                                    val gridStrokePx = 1.dp.toPx()
                                    val dotR = 2.6.dp.toPx()
                                    val crosshairStrokePx = 1.5.dp.toPx()
                                    val outerRingR = 6.dp.toPx()
                                    val innerRingR = 4.2.dp.toPx()

                                    val hzAreaBrush = Brush.verticalGradient(
                                        colors = areaColors,
                                        startY = 0f,
                                        endY = h
                                    )
                                    val hzStroke = Stroke(
                                        width = 2.6.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                    val batteryStroke = Stroke(
                                        width = 2.2.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )

                                    hzLinePath.reset()
                                    hzAreaPath.reset()
                                    batteryLinePath.reset()
                                    hzPoints.clear()
                                    batteryPoints.clear()

                                    val hasSeries = samples.size >= 2
                                    if (hasSeries) {
                                        val stepX = w / (samples.size - 1).toFloat()
                                        for (idx in samples.indices) {
                                            val s = samples[idx]
                                            val x = idx * stepX
                                            val hzFrac = (s.refreshRateHz / maxHz).coerceIn(0f, 1f)
                                            val hzY = h - verticalPad - (hzFrac * usableH)
                                            hzPoints.add(Offset(x, hzY))

                                            val secVal = if (overlayMetric == BatteryOverlayMetric.BATTERY_PCT) {
                                                s.batteryPercent.toFloat()
                                            } else {
                                                s.powerDrawMw
                                            }
                                            val secFrac = (secVal / maxSecondary).coerceIn(0f, 1f)
                                            val secY = h - verticalPad - (secFrac * usableH)
                                            batteryPoints.add(Offset(x, secY))
                                        }

                                        for (idx in hzPoints.indices) {
                                            val pt = hzPoints[idx]
                                            if (idx == 0) {
                                                hzLinePath.moveTo(pt.x, pt.y)
                                                hzAreaPath.moveTo(pt.x, h)
                                                hzAreaPath.lineTo(pt.x, pt.y)
                                            } else {
                                                val prev = hzPoints[idx - 1]
                                                val midX = (prev.x + pt.x) / 2f
                                                hzLinePath.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                                hzAreaPath.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                            }
                                        }
                                        hzAreaPath.lineTo(hzPoints.last().x, h)
                                        hzAreaPath.close()

                                        for (idx in batteryPoints.indices) {
                                            val pt = batteryPoints[idx]
                                            if (idx == 0) {
                                                batteryLinePath.moveTo(pt.x, pt.y)
                                            } else {
                                                val prev = batteryPoints[idx - 1]
                                                val midX = (prev.x + pt.x) / 2f
                                                batteryLinePath.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                            }
                                        }
                                    }

                                    onDrawBehind {
                                        for (fraction in gridFractions) {
                                            val y = verticalPad + usableH * fraction
                                            drawLine(
                                                color = gridColor,
                                                start = Offset(0f, y),
                                                end = Offset(w, y),
                                                strokeWidth = gridStrokePx,
                                                pathEffect = dashEffect
                                            )
                                        }

                                        if (!hasSeries) return@onDrawBehind

                                        drawPath(path = hzAreaPath, brush = hzAreaBrush)
                                        drawPath(path = hzLinePath, color = primaryColor, style = hzStroke)
                                        drawPath(path = batteryLinePath, color = secondaryLineColor, style = batteryStroke)

                                        if (hzPoints.size <= 36) {
                                            for (i in hzPoints.indices) {
                                                drawCircle(color = primaryColor, radius = dotR, center = hzPoints[i])
                                                drawCircle(color = secondaryLineColor, radius = dotR, center = batteryPoints[i])
                                            }
                                        }

                                        val activeIdx = inspectedIndex
                                        if (activeIdx in hzPoints.indices) {
                                            val hzPt = hzPoints[activeIdx]
                                            val batPt = batteryPoints[activeIdx]
                                            drawLine(
                                                color = crosshairColor,
                                                start = Offset(hzPt.x, 0f),
                                                end = Offset(hzPt.x, h),
                                                strokeWidth = crosshairStrokePx,
                                                pathEffect = dashEffect
                                            )
                                            drawCircle(color = surfaceColor, radius = outerRingR, center = hzPt)
                                            drawCircle(color = primaryColor, radius = innerRingR, center = hzPt)
                                            drawCircle(color = surfaceColor, radius = outerRingR, center = batPt)
                                            drawCircle(color = secondaryLineColor, radius = innerRingR, center = batPt)
                                        }
                                    }
                                }
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        // Bottom X-axis time ticks (start, mid, end)
                        val startLabel = remember(samples.first().timestampMillis) {
                            timeFormat.format(Date(samples.first().timestampMillis))
                        }
                        val midSample = samples[samples.size / 2]
                        val midLabel = remember(midSample.timestampMillis) {
                            timeFormat.format(Date(midSample.timestampMillis))
                        }
                        val endLabel = remember(samples.last().timestampMillis) {
                            timeFormat.format(Date(samples.last().timestampMillis))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(startLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(midLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(endLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // Legend row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ChartLegendDot(color = primaryColor, label = "Refresh Rate (Hz)")
                    ChartLegendDot(color = secondaryLineColor, label = overlayMetric.label)
                }
                Text(
                    text = "${samples.size} pts",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TrendTooltipCard(
    sample: TelemetryHistorySample,
    formattedTime: String,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trend_inspected_tooltip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = sample.targetLabel.uppercase(),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                val powerLabel = if (sample.isCharging) {
                    "Charging (${sample.powerDrawMw.roundToInt()} mW)"
                } else {
                    "${sample.powerDrawMw.roundToInt()} mW"
                }
                Text(
                    text = "${sample.refreshRateHz.roundToInt()} Hz • $powerLabel • ${sample.batteryPercent}% • ${String.format(Locale.US, "%.1f", sample.temperatureC)}°C",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Dismiss sample tooltip",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Interactive Bar Chart comparing measured average power draw (mW) and average refresh rate (Hz)
 * across VRR & fixed refresh profiles.
 */
@Composable
fun ProfilePowerComparisonChart(
    summaries: List<ProfilePowerSummary>,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)

    val maxPower = remember(summaries) {
        (summaries.maxOfOrNull { it.avgPowerMw } ?: 0f).coerceAtLeast(1f)
    }
    val maxHz = remember(summaries) {
        (summaries.maxOfOrNull { it.avgRefreshHz } ?: 60f).coerceAtLeast(60f)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("profile_power_comparison_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.BarChart,
                    contentDescription = null,
                    tint = tertiaryColor
                )
                Column {
                    Text(
                        text = "VRR & Profile Power Cost",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Average battery draw (mW) vs refresh rate per recorded profile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (summaries.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Switch between VRR Supported, Adaptive ARR, 90–60 Hz, and fixed Hz modes to compare their real power footprint here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    summaries.forEach { summary ->
                        val powerFraction = if (summary.avgPowerMw > 0f) {
                            (summary.avgPowerMw / maxPower).coerceIn(0.06f, 1f)
                        } else {
                            0.04f
                        }
                        val hzFraction = (summary.avgRefreshHz / maxHz).coerceIn(0.08f, 1f)
                        val delta = summary.deltaVsPeakPercent

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_power_row_${summary.targetId}"),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = summary.targetLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (delta != null) {
                                        val isSavings = delta < 0
                                        StatusPill(
                                            text = if (delta == 0) "PEAK" else "${delta}%",
                                            containerColor = if (isSavings) {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.tertiaryContainer
                                            },
                                            contentColor = if (isSavings) {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            }
                                        )
                                    }
                                }
                                Text(
                                    text = if (summary.avgPowerMw > 0f) {
                                        "${summary.avgPowerMw.roundToInt()} mW • ${summary.avgRefreshHz.roundToInt()} Hz"
                                    } else {
                                        "${summary.avgRefreshHz.roundToInt()} Hz • n=${summary.sampleCount}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Paired Power (top bar) & Avg Hz (slim lower bar) Canvas
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .drawWithCache {
                                        val powerBrush = Brush.horizontalGradient(
                                            colors = listOf(
                                                tertiaryColor.copy(alpha = 0.85f),
                                                if ((delta ?: 0) < 0) secondaryColor else tertiaryColor
                                            )
                                        )
                                        val hzBrush = Brush.horizontalGradient(
                                            colors = listOf(primaryColor.copy(alpha = 0.7f), primaryColor)
                                        )
                                        onDrawBehind {
                                            val w = size.width
                                            val topBarH = 11.dp.toPx()
                                            val gap = 3.dp.toPx()
                                            val bottomBarH = 6.dp.toPx()
                                            val topRadius = CornerRadius(topBarH / 2f, topBarH / 2f)
                                            val botRadius = CornerRadius(bottomBarH / 2f, bottomBarH / 2f)

                                            // Power bar track + fill
                                            drawRoundRect(
                                                color = trackColor,
                                                topLeft = Offset(0f, 0f),
                                                size = Size(w, topBarH),
                                                cornerRadius = topRadius
                                            )
                                            drawRoundRect(
                                                brush = powerBrush,
                                                topLeft = Offset(0f, 0f),
                                                size = Size(w * powerFraction, topBarH),
                                                cornerRadius = topRadius
                                            )

                                            // Hz bar track + fill
                                            val botY = topBarH + gap
                                            drawRoundRect(
                                                color = trackColor,
                                                topLeft = Offset(0f, botY),
                                                size = Size(w, bottomBarH),
                                                cornerRadius = botRadius
                                            )
                                            drawRoundRect(
                                                brush = hzBrush,
                                                topLeft = Offset(0f, botY),
                                                size = Size(w * hzFraction, bottomBarH),
                                                cornerRadius = botRadius
                                            )
                                        }
                                    }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Range ${summary.minRefreshHz.roundToInt()}–${summary.maxRefreshHz.roundToInt()} Hz • ${summary.sampleCount} samples",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (summary.estimatedDrainPctPerHour > 0f) {
                                    Text(
                                        text = "~${String.format(Locale.US, "%.1f", summary.estimatedDrainPctPerHour)}%/hr • ${String.format(Locale.US, "%.1f", summary.avgTempC)}°C",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ChartLegendDot(color = tertiaryColor, label = "Avg Power (mW)")
                    ChartLegendDot(color = primaryColor, label = "Avg Refresh (Hz)")
                }
            }
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
