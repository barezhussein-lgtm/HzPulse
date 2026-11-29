package com.example.logging

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.example.BuildConfig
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
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@androidx.compose.runtime.Immutable
enum class LogCategory(val label: String) {
    CRASH("Crash"),
    HIDDEN_API("Hidden API"),
    DISPLAY_CHANGE("Display"),
    SERVICE("Service"),
    BOOT("Boot"),
    PERMISSION("Permission")
}

@androidx.compose.runtime.Immutable
enum class LogSeverity(val label: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR"),
    FATAL("FATAL")
}

@androidx.compose.runtime.Immutable
data class DiagnosticLogEntry(
    val id: String,
    val timestampMillis: Long,
    val category: LogCategory,
    val severity: LogSeverity,
    val title: String,
    val message: String,
    val exceptionClass: String? = null,
    val stackTrace: String? = null
)

@androidx.compose.runtime.Immutable
data class DiagnosticStorageStats(
    val crashFileCount: Int = 0,
    val eventEntryCount: Int = 0,
    val totalStorageBytes: Long = 0L,
    val lastCrashTimestampMillis: Long? = null
)

object CrashLogger {
    private const val TAG = "HzPulseCrashLogger"
    private const val CRASH_DIR = "crash_logs"
    private const val EVENT_LOG_FILE = "diagnostic_events.log"
    private const val MAX_IN_MEMORY_LOGS = 200
    private const val MAX_EVENT_LINES = 300
    private const val TRIM_THRESHOLD_LINES = 360
    private const val MAX_CRASH_FILES = 25
    private const val FLUSH_DEBOUNCE_MS = 2_000L
    private const val FLUSH_BATCH_SIZE = 12

    private val lock = Any()
    private val fileLock = Any()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val logIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private var appContext: Context? = null
    private var installed = false
    private var persistedLogsLoaded = false
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var persistedEventLineCount = 0

    // Bounded ring buffer (newest at index 0) avoids repeated O(N) list prepends
    private val inMemoryRing = ArrayDeque<DiagnosticLogEntry>(MAX_IN_MEMORY_LOGS + 1)
    private val pendingDiskEntries = ArrayDeque<DiagnosticLogEntry>(FLUSH_BATCH_SIZE * 2)
    private var scheduledFlushJob: Job? = null

    @Volatile
    private var storageStatsDirty = true
    @Volatile
    private var cachedCrashFileCount = 0
    @Volatile
    private var cachedTotalStorageBytes = 0L

    private val _logsFlow = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val logsFlow: StateFlow<List<DiagnosticLogEntry>> = _logsFlow.asStateFlow()

    fun install(context: Context) {
        val ctx = context.applicationContext
        var shouldLoadPersisted = false
        synchronized(lock) {
            appContext = ctx
            if (!installed) {
                previousHandler = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    try {
                        flushPendingWritesSync()
                        writeCrashReport(thread.name, throwable)
                    } catch (e: Throwable) {
                        runCatching { Log.e(TAG, "Failed writing crash report", e) }
                    } finally {
                        previousHandler?.uncaughtException(thread, throwable)
                    }
                }
                installed = true
            }
            if (!persistedLogsLoaded && isCredentialStorageUnlocked(ctx)) {
                persistedLogsLoaded = true
                shouldLoadPersisted = true
            }
        }
        if (shouldLoadPersisted) {
            logIoScope.launch {
                loadPersistedLogsAsync(ctx)
            }
        }
    }

    private fun isCredentialStorageUnlocked(ctx: Context): Boolean = runCatching {
        val um = ctx.getSystemService(Context.USER_SERVICE) as? UserManager
        um?.isUserUnlocked != false
    }.getOrDefault(true)

    fun log(
        category: LogCategory,
        severity: LogSeverity,
        title: String,
        message: String,
        throwable: Throwable? = null,
        exceptionClassOverride: String? = null,
        persistToDisk: Boolean = true
    ) {
        val stack = throwable?.let { formatStackTrace(it) }
        val exceptionName = exceptionClassOverride ?: throwable?.javaClass?.name
        val entry = DiagnosticLogEntry(
            id = UUID.randomUUID().toString(),
            timestampMillis = System.currentTimeMillis(),
            category = category,
            severity = severity,
            title = title,
            message = message,
            exceptionClass = exceptionName,
            stackTrace = stack
        )
        val shouldFlushImmediately: Boolean
        val shouldScheduleBatch: Boolean
        synchronized(lock) {
            inMemoryRing.addFirst(entry)
            while (inMemoryRing.size > MAX_IN_MEMORY_LOGS) {
                inMemoryRing.removeLast()
            }
            _logsFlow.value = ArrayList(inMemoryRing)

            if (persistToDisk && appContext != null) {
                pendingDiskEntries.addLast(entry)
                val highPriority = severity == LogSeverity.ERROR || severity == LogSeverity.FATAL
                shouldFlushImmediately = highPriority || pendingDiskEntries.size >= FLUSH_BATCH_SIZE
                shouldScheduleBatch = !shouldFlushImmediately && scheduledFlushJob?.isActive != true
            } else {
                shouldFlushImmediately = false
                shouldScheduleBatch = false
            }
        }

        if (shouldFlushImmediately) {
            scheduledFlushJob?.cancel()
            scheduledFlushJob = null
            logIoScope.launch { flushPendingWritesSync() }
        } else if (shouldScheduleBatch) {
            scheduledFlushJob = logIoScope.launch {
                delay(FLUSH_DEBOUNCE_MS)
                flushPendingWritesSync()
            }
        }

        runCatching {
            when (severity) {
                LogSeverity.FATAL, LogSeverity.ERROR -> Log.e(TAG, "[$category] $title: $message", throwable)
                LogSeverity.WARN -> Log.w(TAG, "[$category] $title: $message", throwable)
                LogSeverity.INFO -> Log.i(TAG, "[$category] $title: $message")
            }
        }
    }

    /**
     * Flushes all coalesced in-memory log entries to disk in a single file append operation.
     * Safe to invoke from IO threads or right before exporting diagnostics / process exit.
     */
    fun flushPendingWritesSync() {
        val ctx: Context
        val batch: List<DiagnosticLogEntry>
        synchronized(lock) {
            ctx = appContext ?: return
            if (pendingDiskEntries.isEmpty()) return
            batch = ArrayList(pendingDiskEntries)
            pendingDiskEntries.clear()
        }
        persistEventBatch(ctx, batch)
    }

    internal fun pendingDiskCountForTest(): Int = synchronized(lock) { pendingDiskEntries.size }

    fun recordHandledException(
        category: LogCategory,
        title: String,
        throwable: Throwable
    ) {
        log(
            category = category,
            severity = LogSeverity.ERROR,
            title = title,
            message = throwable.message ?: throwable::class.java.simpleName,
            throwable = throwable,
            exceptionClassOverride = throwable::class.java.name
        )
    }

    fun recordDiagnosticSelfTest() {
        val syntheticTrace = IllegalArgumentException(
            "Self-test: Simulated Display API bridge IllegalArgumentException (non-fatal)"
        )
        log(
            category = LogCategory.HIDDEN_API,
            severity = LogSeverity.WARN,
            title = "DiagnosticsManager Self-Test",
            message = "Verified IllegalArgumentException tracking, stack capture, and .txt export readiness.",
            throwable = syntheticTrace,
            exceptionClassOverride = IllegalArgumentException::class.java.name
        )
    }

    fun clearLogs() {
        val ctx: Context?
        synchronized(lock) {
            ctx = appContext
            scheduledFlushJob?.cancel()
            scheduledFlushJob = null
            pendingDiskEntries.clear()
            inMemoryRing.clear()
            _logsFlow.value = emptyList()
            cachedCrashFileCount = 0
            cachedTotalStorageBytes = 0L
            storageStatsDirty = false
        }
        if (ctx != null) {
            logIoScope.launch {
                synchronized(fileLock) {
                    if (isCredentialStorageUnlocked(ctx)) {
                        File(ctx.filesDir, EVENT_LOG_FILE).delete()
                        File(ctx.filesDir, CRASH_DIR).listFiles()?.forEach { it.delete() }
                    }
                    persistedEventLineCount = 0
                    cachedCrashFileCount = 0
                    cachedTotalStorageBytes = 0L
                    storageStatsDirty = false
                }
            }
        }
    }

    fun computeStorageStats(): DiagnosticStorageStats {
        flushPendingWritesSync()
        val entries = _logsFlow.value
        val lastCrashTs = entries.firstOrNull {
            it.category == LogCategory.CRASH || it.severity == LogSeverity.FATAL
        }?.timestampMillis
        val ctx = synchronized(lock) { appContext }
        if (ctx == null || !isCredentialStorageUnlocked(ctx)) {
            return DiagnosticStorageStats(
                crashFileCount = entries.count { it.category == LogCategory.CRASH || it.severity == LogSeverity.FATAL },
                eventEntryCount = entries.size,
                totalStorageBytes = 0L,
                lastCrashTimestampMillis = lastCrashTs
            )
        }
        if (!storageStatsDirty) {
            return DiagnosticStorageStats(
                crashFileCount = cachedCrashFileCount,
                eventEntryCount = entries.size,
                totalStorageBytes = cachedTotalStorageBytes,
                lastCrashTimestampMillis = lastCrashTs
            )
        }
        return synchronized(fileLock) {
            val crashDir = File(ctx.filesDir, CRASH_DIR)
            val crashFiles = crashDir.listFiles()?.filter { it.isFile }.orEmpty()
            val eventFile = File(ctx.filesDir, EVENT_LOG_FILE)
            val totalBytes = crashFiles.sumOf { it.length() } + if (eventFile.exists()) eventFile.length() else 0L
            cachedCrashFileCount = crashFiles.size
            cachedTotalStorageBytes = totalBytes
            storageStatsDirty = false
            DiagnosticStorageStats(
                crashFileCount = crashFiles.size,
                eventEntryCount = entries.size,
                totalStorageBytes = totalBytes,
                lastCrashTimestampMillis = lastCrashTs
            )
        }
    }

    fun buildExportableReport(extraContextHeader: String? = null): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val entries = _logsFlow.value
        val iaeCount = entries.count {
            it.exceptionClass == IllegalArgumentException::class.java.name
        }
        val crashCount = entries.count {
            it.category == LogCategory.CRASH || it.severity == LogSeverity.FATAL
        }
        val header = buildString {
            appendLine("=== HzPulse System Health & Diagnostics Report ===")
            appendLine("Generated: ${formatter.format(Date())}")
            appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("App ID: ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android OS: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Build Fingerprint: ${Build.FINGERPRINT}")
            if (!extraContextHeader.isNullOrBlank()) {
                appendLine(extraContextHeader.trim())
            }
            appendLine("Total Log Entries: ${entries.size}")
            appendLine("Crash Entries: $crashCount")
            appendLine("Tracked IllegalArgumentException Count: $iaeCount")
            appendLine("==================================================")
            appendLine()
        }
        if (entries.isEmpty()) {
            return header + "No crash or diagnostic entries recorded."
        }
        return header + entries.joinToString("\n\n") { entry ->
            buildString {
                append("[${formatter.format(Date(entry.timestampMillis))}] ")
                append("[${entry.severity.label}] [${entry.category.label}] ${entry.title}\n")
                if (!entry.exceptionClass.isNullOrBlank()) {
                    append("Exception: ${entry.exceptionClass}\n")
                }
                append(entry.message)
                if (!entry.stackTrace.isNullOrBlank()) {
                    append("\n--- Stack Trace ---\n")
                    append(entry.stackTrace.trim())
                }
            }
        }
    }

    fun shareReport(context: Context, extraContextHeader: String? = null) {
        val reportText = buildExportableReport(extraContextHeader)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "HzPulse System Health & Crash Diagnostics")
            putExtra(Intent.EXTRA_TEXT, reportText)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Export HzPulse System Health Logs").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun writeCrashReport(threadName: String, throwable: Throwable) {
        val ctx = appContext ?: return
        if (!isCredentialStorageUnlocked(ctx)) return
        val dir = File(ctx.filesDir, CRASH_DIR).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val formatter = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        val file = File(dir, "crash_${formatter.format(Date(now))}_$now.txt")
        val stack = formatStackTrace(throwable)
        val report = buildString {
            appendLine("TIMESTAMP=$now")
            appendLine("THREAD=$threadName")
            appendLine("EXCEPTION=${throwable::class.java.name}")
            appendLine("DEVICE=${Build.MANUFACTURER} ${Build.MODEL} SDK=${Build.VERSION.SDK_INT}")
            appendLine("APP=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("TITLE=Uncaught Exception on $threadName")
            appendLine("MESSAGE=${throwable::class.java.name}: ${throwable.message ?: "No message"}")
            appendLine("---STACK---")
            append(stack)
        }
        file.writeText(report)
        storageStatsDirty = true

        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        files.drop(MAX_CRASH_FILES).forEach { it.delete() }
    }

    private fun persistEventBatch(ctx: Context, entries: List<DiagnosticLogEntry>) {
        if (entries.isEmpty() || !isCredentialStorageUnlocked(ctx)) return
        synchronized(fileLock) {
            try {
                val file = File(ctx.filesDir, EVENT_LOG_FILE)
                val payload = buildString(entries.size * 128) {
                    for (entry in entries) {
                        val encodedStack = entry.stackTrace
                            ?.replace("\r", "")
                            ?.replace("\n", "\\n")
                            ?: ""
                        val sanitizedTitle = entry.title.replace("|", "/").replace("\n", " ")
                        val sanitizedMessage = entry.message.replace("|", "/").replace("\n", " ")
                        val exc = entry.exceptionClass.orEmpty().replace("|", "/")
                        append(entry.id).append('|')
                            .append(entry.timestampMillis).append('|')
                            .append(entry.category.name).append('|')
                            .append(entry.severity.name).append('|')
                            .append(sanitizedTitle).append('|')
                            .append(sanitizedMessage).append('|')
                            .append(exc).append('|')
                            .append(encodedStack).append('\n')
                    }
                }
                file.appendText(payload)
                persistedEventLineCount += entries.size
                storageStatsDirty = true

                if (persistedEventLineCount > TRIM_THRESHOLD_LINES) {
                    val tail = ArrayDeque<String>(MAX_EVENT_LINES + 1)
                    file.bufferedReader().useLines { lines ->
                        lines.forEach { entryLine ->
                            if (entryLine.isNotEmpty()) {
                                if (tail.size >= MAX_EVENT_LINES) tail.removeFirst()
                                tail.addLast(entryLine)
                            }
                        }
                    }
                    val tmpFile = File(ctx.filesDir, "$EVENT_LOG_FILE.tmp")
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
                    persistedEventLineCount = tail.size
                }
            } catch (e: Throwable) {
                runCatching { Log.w(TAG, "Unable to persist event log batch", e) }
            }
        }
    }

    private fun loadPersistedLogsAsync(ctx: Context) {
        if (!isCredentialStorageUnlocked(ctx)) return
        val loaded = mutableListOf<DiagnosticLogEntry>()

        synchronized(fileLock) {
            val crashDir = File(ctx.filesDir, CRASH_DIR)
            if (crashDir.exists()) {
                crashDir.listFiles()?.forEach { file ->
                    runCatching {
                        val content = file.readText()
                        val splitIndex = content.indexOf("---STACK---\n")
                        val headerLines = (if (splitIndex >= 0) content.substring(0, splitIndex) else content).lines()
                        val stack = if (splitIndex >= 0) content.substring(splitIndex + "---STACK---\n".length) else null
                        val map = headerLines.mapNotNull { line ->
                            val idx = line.indexOf('=')
                            if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
                        }.toMap()
                        loaded += DiagnosticLogEntry(
                            id = file.name,
                            timestampMillis = map["TIMESTAMP"]?.toLongOrNull() ?: file.lastModified(),
                            category = LogCategory.CRASH,
                            severity = LogSeverity.FATAL,
                            title = map["TITLE"] ?: "Uncaught App Crash",
                            message = map["MESSAGE"] ?: "Process terminated due to unhandled exception.",
                            exceptionClass = map["EXCEPTION"],
                            stackTrace = stack
                        )
                    }
                }
            }

            val eventFile = File(ctx.filesDir, EVENT_LOG_FILE)
            if (eventFile.exists()) {
                runCatching {
                    var lineCount = 0
                    eventFile.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            lineCount++
                            val parts = line.split("|", limit = 8)
                            if (parts.size >= 6) {
                                val category = runCatching { LogCategory.valueOf(parts[2]) }.getOrDefault(LogCategory.SERVICE)
                                val severity = runCatching { LogSeverity.valueOf(parts[3]) }.getOrDefault(LogSeverity.INFO)
                                val exc = if (parts.size >= 8) parts[6].takeIf { it.isNotBlank() } else null
                                val stackRaw = if (parts.size >= 8) parts[7] else parts.getOrNull(6)
                                val stack = stackRaw?.takeIf { it.isNotBlank() }?.replace("\\n", "\n")
                                loaded += DiagnosticLogEntry(
                                    id = parts[0],
                                    timestampMillis = parts[1].toLongOrNull() ?: 0L,
                                    category = category,
                                    severity = severity,
                                    title = parts[4],
                                    message = parts[5],
                                    exceptionClass = exc,
                                    stackTrace = stack
                                )
                            }
                        }
                    }
                    persistedEventLineCount = lineCount
                }
            }
            storageStatsDirty = true
        }

        if (loaded.isEmpty()) return
        synchronized(lock) {
            val merged = LinkedHashMap<String, DiagnosticLogEntry>(inMemoryRing.size + loaded.size)
            for (entry in inMemoryRing) merged[entry.id] = entry
            for (entry in loaded) merged.putIfAbsent(entry.id, entry)
            val sorted = merged.values
                .sortedByDescending { it.timestampMillis }
                .take(MAX_IN_MEMORY_LOGS)
            inMemoryRing.clear()
            inMemoryRing.addAll(sorted)
            _logsFlow.value = ArrayList(inMemoryRing)
        }
    }

    private fun formatStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}
