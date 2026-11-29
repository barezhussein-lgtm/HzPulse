package com.example.display

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.UserManager
import androidx.compose.runtime.Immutable
import com.example.model.DevicePowerContext
import com.example.model.RefreshTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
enum class TrendTimeWindow(val id: String, val label: String, val durationMs: Long?) {
    LAST_15_MIN("15m", "15m", 15L * 60_000L),
    LAST_1_HOUR("1h", "1h", 60L * 60_000L),
    LAST_24_HOURS("24h", "24h", 24L * 60L * 60_000L),
    ALL("all", "All", null)
}

@Immutable
data class TelemetryHistorySample(
    val timestampMillis: Long,
    val refreshRateHz: Float,
    val targetId: String,
    val targetLabel: String,
    val batteryPercent: Int,
    val powerDrawMw: Float,
    val currentMa: Float,
    val temperatureC: Float,
    val isCharging: Boolean
)

@Immutable
data class ProfilePowerSummary(
    val targetId: String,
    val targetLabel: String,
    val sampleCount: Int,
    val avgRefreshHz: Float,
    val minRefreshHz: Float,
    val maxRefreshHz: Float,
    val avgPowerMw: Float,
    val avgTempC: Float,
    val estimatedDrainPctPerHour: Float,
    val deltaVsPeakPercent: Int? = null
)

@Immutable
data class TelemetryTrendSnapshot(
    val window: TrendTimeWindow = TrendTimeWindow.ALL,
    val samples: List<TelemetryHistorySample> = emptyList(),
    val profileSummaries: List<ProfilePowerSummary> = emptyList(),
    val totalRecordedCount: Int = 0,
    val overallAvgHz: Float = 0f,
    val overallAvgPowerMw: Float = 0f,
    val latestBatteryPercent: Int = 0,
    val latestPowerMw: Float = 0f,
    val latestTempC: Float = 0f,
    val isCharging: Boolean = false,
    val mostEfficientProfileLabel: String? = null,
    val estimatedSavingsPercent: Int? = null
)

/**
 * Pure, stateless analytics engine aggregating historical refresh rate and battery telemetry
 * into dual-axis trend points and per-profile power cost comparisons.
 */
object TelemetryAnalyticsEngine {

    private const val TYPICAL_BATTERY_ENERGY_MWH = 17_500f // ~4500 mAh @ 3.88V baseline for %/hr estimate

    fun buildSnapshot(
        allSamples: List<TelemetryHistorySample>,
        window: TrendTimeWindow,
        nowMillis: Long = System.currentTimeMillis()
    ): TelemetryTrendSnapshot {
        val cutoff = window.durationMs?.let { nowMillis - it }
        val filtered = if (cutoff != null) {
            allSamples.filter { it.timestampMillis >= cutoff }
        } else {
            allSamples
        }

        val latest = filtered.lastOrNull() ?: allSamples.lastOrNull()
        if (filtered.isEmpty()) {
            return TelemetryTrendSnapshot(
                window = window,
                samples = emptyList(),
                profileSummaries = emptyList(),
                totalRecordedCount = allSamples.size,
                latestBatteryPercent = latest?.batteryPercent ?: 0,
                latestPowerMw = latest?.powerDrawMw ?: 0f,
                latestTempC = latest?.temperatureC ?: 0f,
                isCharging = latest?.isCharging ?: false
            )
        }

        var totalHzSum = 0.0
        var disPowerSum = 0.0
        var disPowerCount = 0
        var anyPowerSum = 0.0
        var anyPowerCount = 0

        class ProfileAcc(
            val targetId: String,
            var targetLabel: String
        ) {
            var count = 0
            var hzSum = 0.0
            var hzMin = Float.MAX_VALUE
            var hzMax = Float.MIN_VALUE
            var tempSum = 0.0
            var disPowerSum = 0.0
            var disPowerCount = 0
            var anyPowerSum = 0.0
            var anyPowerCount = 0
        }

        val grouped = LinkedHashMap<String, ProfileAcc>(8)
        for (i in filtered.indices) {
            val s = filtered[i]
            totalHzSum += s.refreshRateHz
            if (s.powerDrawMw > 0f) {
                anyPowerSum += s.powerDrawMw
                anyPowerCount++
                if (!s.isCharging) {
                    disPowerSum += s.powerDrawMw
                    disPowerCount++
                }
            }
            val acc = grouped.getOrPut(s.targetId) {
                ProfileAcc(s.targetId, s.targetLabel.ifBlank { RefreshTarget.fromId(s.targetId).label })
            }
            if (s.targetLabel.isNotBlank()) acc.targetLabel = s.targetLabel
            acc.count++
            acc.hzSum += s.refreshRateHz
            if (s.refreshRateHz < acc.hzMin) acc.hzMin = s.refreshRateHz
            if (s.refreshRateHz > acc.hzMax) acc.hzMax = s.refreshRateHz
            acc.tempSum += s.temperatureC
            if (s.powerDrawMw > 0f) {
                acc.anyPowerSum += s.powerDrawMw
                acc.anyPowerCount++
                if (!s.isCharging) {
                    acc.disPowerSum += s.powerDrawMw
                    acc.disPowerCount++
                }
            }
        }

        val avgHz = (totalHzSum / filtered.size).toFloat()
        val avgPower = when {
            disPowerCount > 0 -> (disPowerSum / disPowerCount).toFloat()
            anyPowerCount > 0 -> (anyPowerSum / anyPowerCount).toFloat()
            else -> 0f
        }

        val rawSummaries = ArrayList<ProfilePowerSummary>(grouped.size)
        var maxProfilePower = 0f
        for (acc in grouped.values) {
            val groupPowerMw = when {
                acc.disPowerCount > 0 -> (acc.disPowerSum / acc.disPowerCount).toFloat()
                acc.anyPowerCount > 0 -> (acc.anyPowerSum / acc.anyPowerCount).toFloat()
                else -> 0f
            }
            if (groupPowerMw > maxProfilePower) maxProfilePower = groupPowerMw
            val drainPctPerHr = if (groupPowerMw > 0f) {
                (groupPowerMw / TYPICAL_BATTERY_ENERGY_MWH) * 100f
            } else {
                0f
            }
            rawSummaries.add(
                ProfilePowerSummary(
                    targetId = acc.targetId,
                    targetLabel = acc.targetLabel,
                    sampleCount = acc.count,
                    avgRefreshHz = (acc.hzSum / acc.count).toFloat(),
                    minRefreshHz = acc.hzMin,
                    maxRefreshHz = acc.hzMax,
                    avgPowerMw = groupPowerMw,
                    avgTempC = (acc.tempSum / acc.count).toFloat(),
                    estimatedDrainPctPerHour = drainPctPerHr
                )
            )
        }

        val summariesWithDelta = rawSummaries.map { summary ->
            val delta = if (maxProfilePower > 1f && summary.avgPowerMw > 0f && rawSummaries.size >= 2) {
                (((summary.avgPowerMw - maxProfilePower) / maxProfilePower) * 100f).roundToInt()
            } else {
                null
            }
            summary.copy(deltaVsPeakPercent = delta)
        }.sortedWith(
            compareBy<ProfilePowerSummary> { if (it.avgPowerMw > 0f) it.avgPowerMw else Float.MAX_VALUE }
                .thenBy { it.avgRefreshHz }
        )

        var mostEfficient: ProfilePowerSummary? = null
        var highestCost: ProfilePowerSummary? = null
        for (s in summariesWithDelta) {
            if (s.avgPowerMw > 0f) {
                if (mostEfficient == null) mostEfficient = s
                highestCost = s
            }
        }
        val savingsPct = if (mostEfficient != null &&
            highestCost != null &&
            mostEfficient.targetId != highestCost.targetId &&
            highestCost.avgPowerMw > 1f
        ) {
            (((highestCost.avgPowerMw - mostEfficient.avgPowerMw) / highestCost.avgPowerMw) * 100f)
                .roundToInt()
                .coerceIn(0, 99)
        } else {
            null
        }

        return TelemetryTrendSnapshot(
            window = window,
            samples = filtered,
            profileSummaries = summariesWithDelta,
            totalRecordedCount = allSamples.size,
            overallAvgHz = avgHz,
            overallAvgPowerMw = avgPower,
            latestBatteryPercent = latest?.batteryPercent ?: 0,
            latestPowerMw = latest?.powerDrawMw ?: 0f,
            latestTempC = latest?.temperatureC ?: 0f,
            isCharging = latest?.isCharging ?: false,
            mostEfficientProfileLabel = mostEfficient?.targetLabel,
            estimatedSavingsPercent = savingsPct
        )
    }
}

/**
 * Local rolling persistence repository for real hardware refresh rate & BatteryManager telemetry.
 * Uses a bounded ring buffer and coalesced disk flushes to eliminate per-sample flash writes.
 */
class TelemetryHistoryRepository private constructor(private val appContext: Context) {

    private val lock = Any()
    private val fileLock = Any()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val batteryManager: BatteryManager? =
        appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    private val sampleRing = ArrayDeque<TelemetryHistorySample>(MAX_SAMPLES + 1)
    private val pendingDiskSamples = ArrayDeque<TelemetryHistorySample>(FLUSH_BATCH_SIZE * 2)
    private var flushJob: Job? = null

    private val _samplesFlow = MutableStateFlow<List<TelemetryHistorySample>>(emptyList())
    val samplesFlow: StateFlow<List<TelemetryHistorySample>> = _samplesFlow.asStateFlow()

    @Volatile
    private var lastRecordedTimestampMs = 0L

    @Volatile
    private var lastRecordedTargetId: String? = null

    @Volatile
    private var cachedVoltageMv: Float = 3_880f

    @Volatile
    private var lastVoltageReadMs: Long = 0L

    init {
        if (isCredentialStorageUnlocked()) {
            ioScope.launch {
                loadFromDisk()
            }
        }
    }

    /**
     * Reads live Android BatteryManager sensors and records a real hardware telemetry sample.
     * Respects [minIntervalMs] unless [force] is true or the active [target] changed.
     * When [cachedPowerContext] already has fresh percent/temp/charging data, skips redundant
     * sticky ACTION_BATTERY_CHANGED Binder IPCs between voltage refresh windows.
     */
    fun recordHardwareSample(
        refreshRateHz: Float,
        target: RefreshTarget,
        minIntervalMs: Long = DEFAULT_MIN_SAMPLE_INTERVAL_MS,
        force: Boolean = false,
        cachedPowerContext: DevicePowerContext? = null
    ): TelemetryHistorySample? {
        val now = System.currentTimeMillis()
        val targetChanged = lastRecordedTargetId != null && lastRecordedTargetId != target.id
        if (!force && !targetChanged && (now - lastRecordedTimestampMs) < minIntervalMs) {
            return null
        }

        val batteryReading = readRealBatteryMetrics(now, cachedPowerContext)
        val sample = TelemetryHistorySample(
            timestampMillis = now,
            refreshRateHz = refreshRateHz.coerceIn(1f, 360f),
            targetId = target.id,
            targetLabel = target.label,
            batteryPercent = batteryReading.percent,
            powerDrawMw = batteryReading.powerMw,
            currentMa = batteryReading.currentMa,
            temperatureC = batteryReading.tempC,
            isCharging = batteryReading.isCharging
        )

        val shouldFlushNow: Boolean
        val shouldScheduleFlush: Boolean
        synchronized(lock) {
            lastRecordedTimestampMs = now
            lastRecordedTargetId = target.id
            sampleRing.addLast(sample)
            while (sampleRing.size > MAX_SAMPLES) {
                sampleRing.removeFirst()
            }
            _samplesFlow.value = ArrayList(sampleRing)

            pendingDiskSamples.addLast(sample)
            shouldFlushNow = pendingDiskSamples.size >= FLUSH_BATCH_SIZE
            shouldScheduleFlush = !shouldFlushNow && flushJob?.isActive != true
        }

        if (shouldFlushNow) {
            flushJob?.cancel()
            flushJob = null
            ioScope.launch { flushPendingWritesSync() }
        } else if (shouldScheduleFlush) {
            flushJob = ioScope.launch {
                delay(FLUSH_DEBOUNCE_MS)
                flushPendingWritesSync()
            }
        }
        return sample
    }

    fun flushPendingWritesSync() {
        val batch: List<TelemetryHistorySample>
        synchronized(lock) {
            if (pendingDiskSamples.isEmpty()) return
            batch = ArrayList(pendingDiskSamples)
            pendingDiskSamples.clear()
        }
        appendBatchToDisk(batch)
    }

    fun clearHistory() {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            pendingDiskSamples.clear()
            sampleRing.clear()
            _samplesFlow.value = emptyList()
            lastRecordedTimestampMs = 0L
            lastRecordedTargetId = null
        }
        ioScope.launch {
            synchronized(fileLock) {
                if (isCredentialStorageUnlocked()) {
                    File(appContext.filesDir, HISTORY_FILE_NAME).delete()
                }
            }
        }
    }

    private data class BatteryReading(
        val percent: Int,
        val currentMa: Float,
        val powerMw: Float,
        val tempC: Float,
        val isCharging: Boolean
    )

    private fun readRealBatteryMetrics(
        nowMillis: Long,
        cachedPowerContext: DevicePowerContext?
    ): BatteryReading {
        val useCachedContext = cachedPowerContext != null &&
            cachedPowerContext.hasValidReading &&
            (nowMillis - lastVoltageReadMs) < VOLTAGE_CACHE_TTL_MS &&
            lastVoltageReadMs > 0L

        val batteryIntent = if (!useCachedContext) {
            runCatching {
                appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
        } else {
            null
        }

        val isCharging: Boolean
        val percent: Int
        val tempC: Float
        val voltageMv: Float

        if (useCachedContext && cachedPowerContext != null) {
            isCharging = cachedPowerContext.isCharging
            percent = cachedPowerContext.batteryPercent
            tempC = cachedPowerContext.temperatureC
            voltageMv = cachedVoltageMv
        } else {
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val intentPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt() else -1
            val bmPct = runCatching {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            }.getOrDefault(-1)
            percent = when {
                bmPct in 0..100 -> bmPct
                intentPct in 0..100 -> intentPct
                cachedPowerContext?.hasValidReading == true -> cachedPowerContext.batteryPercent
                else -> 0
            }

            val voltageMvRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            voltageMv = when {
                voltageMvRaw in 2_500..12_000 -> voltageMvRaw.toFloat()
                voltageMvRaw in 1..20 -> voltageMvRaw * 1000f
                else -> cachedVoltageMv
            }
            cachedVoltageMv = voltageMv
            lastVoltageReadMs = nowMillis

            val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            tempC = if (tempTenths > 0) {
                tempTenths / 10f
            } else {
                cachedPowerContext?.temperatureC ?: 0f
            }
        }

        val rawCurrentNow = runCatching {
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
        }.getOrDefault(Int.MIN_VALUE)
        val rawCurrentAvg = if (rawCurrentNow == Int.MIN_VALUE || rawCurrentNow == 0) {
            runCatching {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE) ?: Int.MIN_VALUE
            }.getOrDefault(Int.MIN_VALUE)
        } else {
            Int.MIN_VALUE
        }

        val chosenRaw = when {
            rawCurrentNow != Int.MIN_VALUE && rawCurrentNow != 0 -> rawCurrentNow
            rawCurrentAvg != Int.MIN_VALUE && rawCurrentAvg != 0 -> rawCurrentAvg
            else -> 0
        }

        // Normalize microamperes vs milliamperes across Android HALs (some OEM HALs report mA directly)
        val absCurrentMa = if (chosenRaw == 0) {
            0f
        } else {
            val mag = abs(chosenRaw).toFloat()
            if (mag > 15_000f) mag / 1_000f else mag
        }
        val powerMw = (absCurrentMa * (voltageMv / 1_000f)).coerceIn(0f, 35_000f)

        return BatteryReading(
            percent = percent,
            currentMa = absCurrentMa,
            powerMw = powerMw,
            tempC = tempC,
            isCharging = isCharging
        )
    }

    private fun isCredentialStorageUnlocked(): Boolean = runCatching {
        val um = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
        um?.isUserUnlocked != false
    }.getOrDefault(true)

    private fun appendBatchToDisk(samples: List<TelemetryHistorySample>) {
        if (samples.isEmpty() || !isCredentialStorageUnlocked()) return
        synchronized(fileLock) {
            runCatching {
                val file = File(appContext.filesDir, HISTORY_FILE_NAME)
                val payload = buildString(samples.size * 72) {
                    for (sample in samples) {
                        val safeLabel = sample.targetLabel.replace(",", " ")
                        append(sample.timestampMillis).append(',')
                            .append(sample.refreshRateHz).append(',')
                            .append(sample.targetId).append(',')
                            .append(safeLabel).append(',')
                            .append(sample.batteryPercent).append(',')
                            .append(sample.powerDrawMw).append(',')
                            .append(sample.currentMa).append(',')
                            .append(sample.temperatureC).append(',')
                            .append(sample.isCharging).append('\n')
                    }
                }
                file.appendText(payload)
                if (file.length() > MAX_FILE_BYTES) {
                    compactHistoryFileStreaming(file)
                }
            }
        }
    }

    private fun compactHistoryFileStreaming(file: File) {
        val tail = ArrayDeque<String>(MAX_SAMPLES + 1)
        file.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isNotEmpty()) {
                    if (tail.size >= MAX_SAMPLES) tail.removeFirst()
                    tail.addLast(line)
                }
            }
        }
        val tmpFile = File(file.parentFile, "$HISTORY_FILE_NAME.tmp")
        tmpFile.bufferedWriter().use { writer ->
            for (entryLine in tail) {
                writer.write(entryLine)
                writer.newLine()
            }
        }
        if (!tmpFile.renameTo(file)) {
            tmpFile.copyTo(file, overwrite = true)
            tmpFile.delete()
        }
    }

    private fun loadFromDisk() {
        val loaded = ArrayDeque<TelemetryHistorySample>(MAX_SAMPLES + 1)
        synchronized(fileLock) {
            val file = File(appContext.filesDir, HISTORY_FILE_NAME)
            if (!file.exists()) return
            runCatching {
                file.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val parts = line.split(",")
                        if (parts.size >= 9) {
                            val ts = parts[0].toLongOrNull() ?: return@forEach
                            val hz = parts[1].toFloatOrNull() ?: return@forEach
                            val targetId = parts[2]
                            val label = parts[3].ifBlank { RefreshTarget.fromId(targetId).label }
                            val pct = parts[4].toIntOrNull() ?: 0
                            val mw = parts[5].toFloatOrNull() ?: 0f
                            val ma = parts[6].toFloatOrNull() ?: 0f
                            val temp = parts[7].toFloatOrNull() ?: 0f
                            val charging = parts[8].toBooleanStrictOrNull() ?: false
                            if (loaded.size >= MAX_SAMPLES) loaded.removeFirst()
                            loaded.addLast(
                                TelemetryHistorySample(
                                    timestampMillis = ts,
                                    refreshRateHz = hz,
                                    targetId = targetId,
                                    targetLabel = label,
                                    batteryPercent = pct,
                                    powerDrawMw = mw,
                                    currentMa = ma,
                                    temperatureC = temp,
                                    isCharging = charging
                                )
                            )
                        }
                    }
                }
            }
        }
        if (loaded.isEmpty()) return
        synchronized(lock) {
            val merged = (loaded + sampleRing)
                .distinctBy { it.timestampMillis }
                .sortedBy { it.timestampMillis }
                .takeLast(MAX_SAMPLES)
            sampleRing.clear()
            sampleRing.addAll(merged)
            _samplesFlow.value = ArrayList(sampleRing)
            merged.lastOrNull()?.let { last ->
                lastRecordedTimestampMs = last.timestampMillis
                lastRecordedTargetId = last.targetId
            }
        }
    }

    companion object {
        private const val HISTORY_FILE_NAME = "telemetry_history.csv"
        private const val MAX_SAMPLES = 360
        private const val MAX_FILE_BYTES = 48_000L
        private const val FLUSH_DEBOUNCE_MS = 5_000L
        private const val FLUSH_BATCH_SIZE = 6
        private const val VOLTAGE_CACHE_TTL_MS = 60_000L
        const val DEFAULT_MIN_SAMPLE_INTERVAL_MS = 10_000L

        @Volatile
        private var instance: TelemetryHistoryRepository? = null

        fun getInstance(context: Context): TelemetryHistoryRepository {
            return instance ?: synchronized(this) {
                instance ?: TelemetryHistoryRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
