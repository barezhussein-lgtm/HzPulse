package com.example.display

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class FrameTimingSample(
    val index: Long,
    val timestampMs: Long,
    val frameDurationMs: Float,
    val renderDurationMs: Float?,
    val effectiveHz: Float,
    val targetHz: Float,
    val isJank: Boolean,
    val droppedFrames: Int
)

@Immutable
data class FrameTimingSnapshot(
    val samples: List<FrameTimingSample> = emptyList(),
    val currentHz: Float = 0f,
    val averageHz: Float = 0f,
    val targetHz: Float = 60f,
    val expectedBudgetMs: Float = 16.67f,
    val stabilityPercent: Int = 100,
    val jankCount: Int = 0,
    val droppedFrameCount: Int = 0,
    val p95FrameTimeMs: Float = 0f,
    val worstFrameTimeMs: Float = 0f,
    val totalObservedFrames: Long = 0L
)

/**
 * Pure frame-interval & jank classifier backed by real Android Choreographer vsync deltas
 * and Window.FrameMetrics render durations.
 */
class FrameTimingAnalyzer(
    private val maxSamples: Int = 64
) {
    private val ringBuffer = ArrayDeque<FrameTimingSample>(maxSamples)
    private val durationScratch = FloatArray(maxSamples.coerceAtLeast(1))
    private var sampleSequence: Long = 0L
    private var lastTargetHz: Float = 60f

    @Synchronized
    fun recordFrameInterval(
        frameDurationMs: Float,
        targetHz: Float,
        timestampMs: Long = System.currentTimeMillis(),
        renderDurationMs: Float? = null
    ): FrameTimingSample? {
        if (!frameDurationMs.isFinite() || frameDurationMs <= 0.5f || frameDurationMs > 500f) {
            return null
        }

        val safeTargetHz = targetHz.coerceIn(24f, 240f)
        lastTargetHz = safeTargetHz
        val budgetMs = 1_000f / safeTargetHz
        val safeRenderMs = renderDurationMs?.takeIf { it.isFinite() && it >= 0f && it <= 500f }
        val effectiveDurationMs = maxOf(frameDurationMs, safeRenderMs ?: 0f)

        val droppedFrames = if (effectiveDurationMs > budgetMs * 1.85f) {
            ((effectiveDurationMs / budgetMs) - 1f).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val isJank = effectiveDurationMs > budgetMs * 1.35f || droppedFrames > 0
        val effectiveHz = (1_000f / frameDurationMs).coerceIn(1f, 240f)

        val sample = FrameTimingSample(
            index = ++sampleSequence,
            timestampMs = timestampMs,
            frameDurationMs = effectiveDurationMs,
            renderDurationMs = safeRenderMs,
            effectiveHz = effectiveHz,
            targetHz = safeTargetHz,
            isJank = isJank,
            droppedFrames = droppedFrames
        )

        if (ringBuffer.size >= maxSamples) {
            ringBuffer.removeFirst()
        }
        ringBuffer.addLast(sample)
        return sample
    }

    @Synchronized
    fun snapshot(fallbackTargetHz: Float = lastTargetHz): FrameTimingSnapshot {
        val count = ringBuffer.size
        val refHz = (ringBuffer.lastOrNull()?.targetHz ?: fallbackTargetHz).coerceIn(24f, 240f)
        val budgetMs = 1_000f / refHz

        if (count == 0) {
            return FrameTimingSnapshot(
                samples = emptyList(),
                currentHz = refHz,
                averageHz = refHz,
                targetHz = refHz,
                expectedBudgetMs = budgetMs,
                stabilityPercent = 100,
                jankCount = 0,
                droppedFrameCount = 0,
                p95FrameTimeMs = 0f,
                worstFrameTimeMs = 0f,
                totalObservedFrames = sampleSequence
            )
        }

        val currentList = ArrayList<FrameTimingSample>(count)
        var hzSum = 0.0
        var jankCount = 0
        var droppedCount = 0
        for (i in 0 until count) {
            val s = ringBuffer[i]
            currentList.add(s)
            hzSum += s.effectiveHz
            if (s.isJank) jankCount++
            droppedCount += s.droppedFrames
            durationScratch[i] = s.frameDurationMs
        }

        java.util.Arrays.sort(durationScratch, 0, count)
        val currentHz = currentList[count - 1].effectiveHz
        val avgHz = (hzSum / count).toFloat()
        val p95Index = ((count - 1) * 0.95f).roundToInt().coerceIn(0, count - 1)
        val p95Ms = durationScratch[p95Index]
        val worstMs = durationScratch[count - 1]

        var deviationSum = 0.0
        for (i in 0 until count) {
            deviationSum += abs(currentList[i].effectiveHz - avgHz) / refHz
        }
        val smoothRatio = 1f - (jankCount.toFloat() / count.toFloat())
        val meanDeviation = (deviationSum / count).toFloat()
        val stabilityScore = ((smoothRatio * 82f) + ((1f - meanDeviation.coerceIn(0f, 1f)) * 18f))
            .roundToInt()
            .coerceIn(0, 100)

        return FrameTimingSnapshot(
            samples = currentList,
            currentHz = currentHz,
            averageHz = avgHz,
            targetHz = refHz,
            expectedBudgetMs = budgetMs,
            stabilityPercent = stabilityScore,
            jankCount = jankCount,
            droppedFrameCount = droppedCount,
            p95FrameTimeMs = p95Ms,
            worstFrameTimeMs = worstMs,
            totalObservedFrames = sampleSequence
        )
    }

    @Synchronized
    fun reset() {
        ringBuffer.clear()
        sampleSequence = 0L
    }
}
