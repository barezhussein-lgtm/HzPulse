package com.example.ui.components

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Window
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.display.FrameTimingAnalyzer
import com.example.display.FrameTimingSample
import com.example.display.FrameTimingSnapshot
import java.util.Locale
import kotlin.math.roundToInt

@Immutable
enum class FrameChartMode(val label: String) {
    HZ_STABILITY("Hz Stability"),
    FRAME_TIME("Frame Time (ms)")
}

@Immutable
private data class FrameStatusPresentation(
    val text: String,
    val hasDropped: Boolean,
    val hasJank: Boolean,
    val isLive: Boolean
)

@Composable
fun FrameTimingVisualizationCard(
    referenceTargetHz: Float,
    peakPanelHz: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activityWindow = (context as? Activity)?.window
    val lifecycleOwner = LocalLifecycleOwner.current

    val analyzer = remember { FrameTimingAnalyzer(maxSamples = 60) }
    var isLive by remember { mutableStateOf(true) }
    var chartMode by remember { mutableStateOf(FrameChartMode.HZ_STABILITY) }
    var snapshot by remember { mutableStateOf(analyzer.snapshot(referenceTargetHz)) }
    var inspectedSampleIndex by remember { mutableIntStateOf(-1) }

    val latestTargetHz by rememberUpdatedState(referenceTargetHz.coerceIn(24f, 240f))

    DisposableEffect(lifecycleOwner, activityWindow, isLive) {
        if (!isLive) {
            return@DisposableEffect onDispose {}
        }

        val choreographer = Choreographer.getInstance()
        val mainHandler = Handler(Looper.getMainLooper())
        var isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        var lastFrameTimeNanos = 0L
        var lastEmitUptimeMs = 0L
        var pendingRenderDurationMs: Float? = null
        var callbackPosted = false

        val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                callbackPosted = false
                if (!isResumed) {
                    lastFrameTimeNanos = 0L
                    return
                }

                if (lastFrameTimeNanos > 0L && frameTimeNanos > lastFrameTimeNanos) {
                    val deltaMs = (frameTimeNanos - lastFrameTimeNanos) / 1_000_000f
                    val renderMs = pendingRenderDurationMs
                    pendingRenderDurationMs = null
                    analyzer.recordFrameInterval(
                        frameDurationMs = deltaMs,
                        targetHz = latestTargetHz,
                        renderDurationMs = renderMs
                    )
                }
                lastFrameTimeNanos = frameTimeNanos

                val nowMs = SystemClock.uptimeMillis()
                if (nowMs - lastEmitUptimeMs >= 180L) {
                    lastEmitUptimeMs = nowMs
                    snapshot = analyzer.snapshot(latestTargetHz)
                }

                if (isResumed) {
                    callbackPosted = true
                    choreographer.postFrameCallback(this)
                }
            }
        }

        val frameMetricsListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activityWindow != null) {
            Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                if (!isResumed) return@OnFrameMetricsAvailableListener
                val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
                if (totalNs > 0L) {
                    val totalMs = totalNs / 1_000_000f
                    pendingRenderDurationMs = maxOf(pendingRenderDurationMs ?: 0f, totalMs)
                }
            }
        } else {
            null
        }

        fun syncCallbacks() {
            if (isResumed && !callbackPosted) {
                lastFrameTimeNanos = 0L
                callbackPosted = true
                choreographer.postFrameCallback(frameCallback)
            } else if (!isResumed && callbackPosted) {
                choreographer.removeFrameCallback(frameCallback)
                callbackPosted = false
                lastFrameTimeNanos = 0L
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activityWindow != null && frameMetricsListener != null) {
            runCatching { activityWindow.addOnFrameMetricsAvailableListener(frameMetricsListener, mainHandler) }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    syncCallbacks()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                    syncCallbacks()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        syncCallbacks()

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (callbackPosted) {
                choreographer.removeFrameCallback(frameCallback)
                callbackPosted = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activityWindow != null && frameMetricsListener != null) {
                runCatching { activityWindow.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
            }
        }
    }

    val inspectedSample by remember {
        derivedStateOf {
            val s = snapshot.samples
            if (inspectedSampleIndex in s.indices) s[inspectedSampleIndex] else null
        }
    }
    val statusPresentation by remember {
        derivedStateOf {
            val snap = snapshot
            val text = when {
                !isLive -> "PAUSED"
                snap.droppedFrameCount > 0 -> "DROPPED ${snap.droppedFrameCount}F"
                snap.jankCount > 0 -> "${snap.jankCount} JANK"
                else -> "SMOOTH ${snap.stabilityPercent}%"
            }
            FrameStatusPresentation(
                text = text,
                hasDropped = snap.droppedFrameCount > 0,
                hasJank = snap.jankCount > 0,
                isLive = isLive
            )
        }
    }
    val hasRecentJank = statusPresentation.hasJank || statusPresentation.hasDropped
    val statusText = statusPresentation.text
    val statusBg = when {
        !statusPresentation.isLive -> MaterialTheme.colorScheme.surfaceVariant
        statusPresentation.hasDropped -> MaterialTheme.colorScheme.errorContainer
        statusPresentation.hasJank -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val statusFg = when {
        !statusPresentation.isLive -> MaterialTheme.colorScheme.onSurfaceVariant
        statusPresentation.hasDropped -> MaterialTheme.colorScheme.onErrorContainer
        statusPresentation.hasJank -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("frame_timing_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (hasRecentJank && isLive) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Card Header + Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Frame Timing & Jank Monitor",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Live vsync history • Budget ${String.format(Locale.US, "%.1f", snapshot.expectedBudgetMs)} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        text = statusText,
                        containerColor = statusBg,
                        contentColor = statusFg,
                        modifier = Modifier.testTag("frame_timing_status_pill")
                    )
                    IconButton(
                        onClick = { isLive = !isLive },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("frame_timing_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isLive) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isLive) "Pause frame timing monitor" else "Resume frame timing monitor",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = {
                            analyzer.reset()
                            inspectedSampleIndex = -1
                            snapshot = analyzer.snapshot(latestTargetHz)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("frame_timing_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RestartAlt,
                            contentDescription = "Reset frame timing history",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Rolling Stability & Jank Metrics Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FrameStatTile(
                    label = "STABILITY",
                    value = "${snapshot.stabilityPercent}%",
                    accentColor = when {
                        snapshot.stabilityPercent >= 90 -> MaterialTheme.colorScheme.secondary
                        snapshot.stabilityPercent >= 70 -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.weight(1f)
                )
                FrameStatTile(
                    label = "JANK FRAMES",
                    value = "${snapshot.jankCount}",
                    accentColor = if (snapshot.jankCount > 0) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                FrameStatTile(
                    label = "DROPPED / P95",
                    value = "${snapshot.droppedFrameCount} • ${String.format(Locale.US, "%.1f", snapshot.p95FrameTimeMs)}ms",
                    accentColor = if (snapshot.droppedFrameCount > 0) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1.25f)
                )
            }

            // Chart Mode Selector + Inspected Tooltip Readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FrameChartMode.entries.forEach { mode ->
                        FilterChip(
                            selected = chartMode == mode,
                            onClick = { chartMode = mode },
                            label = { Text(mode.label, maxLines = 1) },
                            modifier = Modifier.testTag("frame_chart_mode_${mode.name.lowercase()}")
                        )
                    }
                }
            }

            if (inspectedSample != null) {
                InspectedFrameBanner(
                    sample = inspectedSample!!,
                    onClear = { inspectedSampleIndex = -1 }
                )
            }

            // Real-Time Interactive Compose Canvas Chart
            FrameTimingChartCanvas(
                snapshot = snapshot,
                chartMode = chartMode,
                peakPanelHz = maxOf(peakPanelHz, snapshot.targetHz, 120f),
                inspectedIndex = inspectedSampleIndex,
                onInspectIndexChange = { inspectedSampleIndex = it }
            )

            // Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LegendDotItem(color = MaterialTheme.colorScheme.primary, label = "Smooth")
                    LegendDotItem(color = MaterialTheme.colorScheme.tertiary, label = "Jank")
                    LegendDotItem(color = MaterialTheme.colorScheme.error, label = "Dropped")
                }
                Text(
                    text = if (snapshot.samples.isEmpty()) "Waiting for vsync..." else "Avg ${snapshot.averageHz.roundToInt()} Hz • Max ${String.format(Locale.US, "%.1f", snapshot.worstFrameTimeMs)} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FrameStatTile(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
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
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun InspectedFrameBanner(
    sample: FrameTimingSample,
    onClear: () -> Unit
) {
    val stateLabel = when {
        sample.droppedFrames > 0 -> "Dropped ${sample.droppedFrames}f"
        sample.isJank -> "Jank spike"
        else -> "On-time vsync"
    }
    val accent = when {
        sample.droppedFrames > 0 -> MaterialTheme.colorScheme.error
        sample.isJank -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.secondary
    }
    Surface(
        onClick = onClear,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Frame #${sample.index} • ${sample.effectiveHz.roundToInt()} Hz (${String.format(Locale.US, "%.1f", sample.frameDurationMs)} ms)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            StatusPill(
                text = stateLabel.uppercase(),
                containerColor = accent.copy(alpha = 0.18f),
                contentColor = accent
            )
        }
    }
}

@Composable
private fun FrameTimingChartCanvas(
    snapshot: FrameTimingSnapshot,
    chartMode: FrameChartMode,
    peakPanelHz: Float,
    inspectedIndex: Int,
    onInspectIndexChange: (Int) -> Unit
) {
    val samples = snapshot.samples
    val targetHz = snapshot.targetHz
    val expectedBudgetMs = snapshot.expectedBudgetMs

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val errorColor = MaterialTheme.colorScheme.error
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val crosshairColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val chartBgColor = MaterialTheme.colorScheme.background

    val maxY = remember(chartMode, peakPanelHz, expectedBudgetMs, snapshot.worstFrameTimeMs) {
        if (chartMode == FrameChartMode.HZ_STABILITY) {
            maxOf(peakPanelHz, targetHz, 120f)
        } else {
            maxOf(expectedBudgetMs * 2.5f, snapshot.worstFrameTimeMs * 1.15f, 34f)
        }
    }

    val topAxisLabel = if (chartMode == FrameChartMode.HZ_STABILITY) "${maxY.roundToInt()} Hz" else "${maxY.roundToInt()} ms"
    val refAxisLabel = if (chartMode == FrameChartMode.HZ_STABILITY) "Target ${targetHz.roundToInt()} Hz" else "Budget ${String.format(Locale.US, "%.1f", expectedBudgetMs)} ms"

    val latestSamples by rememberUpdatedState(samples)
    val latestInspectedIndex by rememberUpdatedState(inspectedIndex)
    val linePath = remember { Path() }
    val areaPath = remember { Path() }
    val pointsBuffer = remember { ArrayList<Offset>(64) }
    val gridFractions = remember { floatArrayOf(0.25f, 0.5f, 0.75f) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f) }
    val areaGradientColors = remember(primaryColor) { listOf(primaryColor.copy(alpha = 0.32f), Color.Transparent) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = chartBgColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("frame_timing_chart_canvas")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = topAxisLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = refAxisLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = secondaryColor
                )
            }
            Spacer(modifier = Modifier.height(4.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .semantics {
                        contentDescription = "Real-time frame timing chart showing ${samples.size} samples"
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val current = latestSamples
                            if (current.isNotEmpty() && size.width > 0) {
                                val idx = ((offset.x / size.width.toFloat()) * (current.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, current.lastIndex)
                                onInspectIndexChange(if (idx == latestInspectedIndex) -1 else idx)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            val current = latestSamples
                            if (current.isNotEmpty() && size.width > 0) {
                                val idx = ((change.position.x / size.width.toFloat()) * (current.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, current.lastIndex)
                                onInspectIndexChange(idx)
                            }
                        }
                    }
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val gridStrokePx = 1.dp.toPx()
                        val refStrokePx = 1.4.dp.toPx()
                        val markerStrokePx = 2.dp.toPx()
                        val markerRadiusPx = 3.5.dp.toPx()
                        val crosshairStrokePx = 1.5.dp.toPx()
                        val verticalPad = 4.dp.toPx()
                        val barMinWidthPx = 2.dp.toPx()
                        val barMaxWidthPx = 12.dp.toPx()
                        val barPadPx = 6.dp.toPx()

                        val areaBrush = Brush.verticalGradient(
                            colors = areaGradientColors,
                            startY = 0f,
                            endY = h
                        )
                        val strokeStyle = Stroke(
                            width = 2.4.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )

                        val refValue = if (chartMode == FrameChartMode.HZ_STABILITY) targetHz else expectedBudgetMs
                        val refY = (h - ((refValue / maxY).coerceIn(0.05f, 0.95f) * h))
                        val stepX = if (samples.size > 1) w / (samples.size - 1).toFloat() else w

                        linePath.reset()
                        areaPath.reset()
                        pointsBuffer.clear()
                        if (samples.isNotEmpty() && chartMode == FrameChartMode.HZ_STABILITY) {
                            val usableHeight = (h - verticalPad * 2f).coerceAtLeast(1f)
                            for (idx in samples.indices) {
                                val sample = samples[idx]
                                val x = idx * stepX
                                val y = h - ((sample.effectiveHz / maxY).coerceIn(0f, 1f) * usableHeight) - verticalPad
                                pointsBuffer.add(Offset(x, y))
                            }
                            for (idx in pointsBuffer.indices) {
                                val pt = pointsBuffer[idx]
                                if (idx == 0) {
                                    linePath.moveTo(pt.x, pt.y)
                                    areaPath.moveTo(pt.x, h)
                                    areaPath.lineTo(pt.x, pt.y)
                                } else {
                                    val prev = pointsBuffer[idx - 1]
                                    val midX = (prev.x + pt.x) / 2f
                                    linePath.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                    areaPath.cubicTo(midX, prev.y, midX, pt.y, pt.x, pt.y)
                                }
                            }
                            areaPath.lineTo(pointsBuffer.last().x, h)
                            areaPath.close()
                        }

                        onDrawBehind {
                            for (fraction in gridFractions) {
                                val y = h * fraction
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, y),
                                    end = Offset(w, y),
                                    strokeWidth = gridStrokePx
                                )
                            }

                            drawLine(
                                color = secondaryColor.copy(alpha = 0.85f),
                                start = Offset(0f, refY),
                                end = Offset(w, refY),
                                strokeWidth = refStrokePx,
                                pathEffect = dashEffect
                            )

                            if (samples.isEmpty()) return@onDrawBehind

                            if (chartMode == FrameChartMode.HZ_STABILITY) {
                                drawPath(path = areaPath, brush = areaBrush)
                                drawPath(
                                    path = linePath,
                                    color = primaryColor,
                                    style = strokeStyle
                                )

                                for (idx in samples.indices) {
                                    val sample = samples[idx]
                                    if ((sample.isJank || sample.droppedFrames > 0) && idx < pointsBuffer.size) {
                                        val pt = pointsBuffer[idx]
                                        val markerColor = if (sample.droppedFrames > 0) errorColor else tertiaryColor
                                        drawLine(
                                            color = markerColor.copy(alpha = 0.55f),
                                            start = Offset(pt.x, pt.y),
                                            end = Offset(pt.x, h),
                                            strokeWidth = markerStrokePx
                                        )
                                        drawCircle(
                                            color = markerColor,
                                            radius = markerRadiusPx,
                                            center = pt
                                        )
                                    }
                                }
                            } else {
                                val slotWidth = w / samples.size.coerceAtLeast(1).toFloat()
                                val barWidth = (slotWidth * 0.68f).coerceIn(barMinWidthPx, barMaxWidthPx)
                                val usableBarH = (h - barPadPx).coerceAtLeast(1f)
                                for (idx in samples.indices) {
                                    val sample = samples[idx]
                                    val barHeight = ((sample.frameDurationMs / maxY).coerceIn(0.04f, 1f) * usableBarH)
                                    val left = (idx * slotWidth) + ((slotWidth - barWidth) / 2f)
                                    val barColor = when {
                                        sample.droppedFrames > 0 -> errorColor
                                        sample.isJank -> tertiaryColor
                                        else -> primaryColor
                                    }
                                    drawRoundRect(
                                        color = barColor,
                                        topLeft = Offset(left, h - barHeight),
                                        size = Size(barWidth, barHeight),
                                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                    )
                                }
                            }

                            if (inspectedIndex in samples.indices) {
                                val x = if (chartMode == FrameChartMode.HZ_STABILITY) {
                                    inspectedIndex * stepX
                                } else {
                                    val slotW = w / samples.size.toFloat()
                                    inspectedIndex * slotW + slotW / 2f
                                }
                                drawLine(
                                    color = crosshairColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, h),
                                    strokeWidth = crosshairStrokePx,
                                    pathEffect = dashEffect
                                )
                            }
                        }
                    }
            )
        }
    }
}

@Composable
private fun LegendDotItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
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
