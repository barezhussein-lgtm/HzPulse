package com.example.logging

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
enum class SystemHealthStatus(val label: String) {
    HEALTHY("Healthy"),
    ELEVATION_NEEDED("ADB Elevation Needed"),
    ATTENTION("Exceptions Detected")
}

@Immutable
data class SystemHealthSnapshot(
    val status: SystemHealthStatus = SystemHealthStatus.HEALTHY,
    val totalLogCount: Int = 0,
    val totalExceptionCount: Int = 0,
    val illegalArgumentExceptionCount: Int = 0,
    val crashCount: Int = 0,
    val bridgeAutoRoutedCount: Int = 0,
    val lastIllegalArgumentMessage: String? = null,
    val storageStats: DiagnosticStorageStats = DiagnosticStorageStats(),
    val logs: List<DiagnosticLogEntry> = emptyList()
)

class DiagnosticsManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _bridgeRoutedCount = MutableStateFlow(0)

    /**
     * Subscribes lazily while the System Health screen is active so background display/VRR events
     * never trigger filesystem stat scans or log list reductions while the tab is closed.
     */
    val healthSnapshot: StateFlow<SystemHealthSnapshot> = combine(
        CrashLogger.logsFlow,
        _bridgeRoutedCount
    ) { entries, routedCount ->
        var iaeCount = 0
        var crashCount = 0
        var totalExceptions = 0
        var lastIaeMessage: String? = null

        for (i in entries.indices) {
            val entry = entries[i]
            val isIae = entry.exceptionClass == IllegalArgumentException::class.java.name
            if (isIae) {
                iaeCount++
                if (lastIaeMessage == null) {
                    lastIaeMessage = entry.message
                }
            }
            if (entry.severity == LogSeverity.FATAL || entry.category == LogCategory.CRASH) {
                crashCount++
            }
            if (!entry.exceptionClass.isNullOrBlank() ||
                entry.severity == LogSeverity.ERROR ||
                entry.severity == LogSeverity.FATAL
            ) {
                totalExceptions++
            }
        }

        val status = when {
            crashCount > 0 -> SystemHealthStatus.ATTENTION
            iaeCount > 0 -> SystemHealthStatus.ELEVATION_NEEDED
            totalExceptions > 0 -> SystemHealthStatus.ATTENTION
            else -> SystemHealthStatus.HEALTHY
        }

        SystemHealthSnapshot(
            status = status,
            totalLogCount = entries.size,
            totalExceptionCount = totalExceptions,
            illegalArgumentExceptionCount = iaeCount,
            crashCount = crashCount,
            bridgeAutoRoutedCount = routedCount,
            lastIllegalArgumentMessage = lastIaeMessage,
            storageStats = CrashLogger.computeStorageStats(),
            logs = entries
        )
    }.flowOn(Dispatchers.IO).stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SystemHealthSnapshot(logs = CrashLogger.logsFlow.value)
    )

    init {
        CrashLogger.install(appContext)
    }

    /**
     * Tracks java.lang.IllegalArgumentException events thrown in HiddenDisplayApiBridge
     * (such as SettingsProvider rejecting writes moved to Settings.Secure).
     */
    fun captureDisplayBridgeIllegalArgument(
        settingKey: String,
        attemptedTable: String,
        exception: IllegalArgumentException,
        routedTable: String? = null
    ) {
        if (routedTable != null) {
            _bridgeRoutedCount.update { it + 1 }
        }
        val routeNote = if (routedTable != null) {
            "Auto-routed '$settingKey' from Settings.$attemptedTable to Settings.$routedTable."
        } else {
            "Settings.$attemptedTable rejected '$settingKey': ${exception.message ?: "IllegalArgumentException"}."
        }
        CrashLogger.log(
            category = LogCategory.HIDDEN_API,
            severity = if (routedTable != null) LogSeverity.WARN else LogSeverity.ERROR,
            title = "Display Bridge IllegalArgumentException ($settingKey)",
            message = routeNote,
            throwable = exception,
            exceptionClassOverride = IllegalArgumentException::class.java.name
        )
    }

    fun captureRuntimeException(
        source: String,
        throwable: Throwable,
        category: LogCategory = LogCategory.HIDDEN_API,
        severity: LogSeverity = LogSeverity.ERROR
    ) {
        CrashLogger.log(
            category = category,
            severity = severity,
            title = "$source (${throwable::class.java.simpleName})",
            message = throwable.message ?: throwable::class.java.name,
            throwable = throwable,
            exceptionClassOverride = throwable::class.java.name
        )
    }

    fun recordBridgeSuccess(title: String, detail: String) {
        CrashLogger.log(
            category = LogCategory.HIDDEN_API,
            severity = LogSeverity.INFO,
            title = title,
            message = detail
        )
    }

    fun runDiagnosticSelfTest() {
        CrashLogger.recordDiagnosticSelfTest()
    }

    fun clearLogs() {
        _bridgeRoutedCount.value = 0
        CrashLogger.clearLogs()
    }

    fun exportLogsAsText(extraContextHeader: String? = null): String {
        CrashLogger.flushPendingWritesSync()
        return CrashLogger.buildExportableReport(extraContextHeader)
    }

    fun suggestedTxtFileName(): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "hzpulse_crash_diagnostics_${formatter.format(Date())}.txt"
    }

    fun exportLogsToTxtUri(uri: Uri, extraContextHeader: String? = null): Result<String> = runCatching {
        val text = exportLogsAsText(extraContextHeader)
        val outputStream = appContext.contentResolver.openOutputStream(uri)
            ?: error("Unable to open destination file stream")
        outputStream.use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        suggestedTxtFileName()
    }

    fun shareLogs(extraContextHeader: String? = null) {
        CrashLogger.flushPendingWritesSync()
        CrashLogger.shareReport(appContext, extraContextHeader)
    }

    companion object {
        @Volatile
        private var instance: DiagnosticsManager? = null

        fun getInstance(context: Context): DiagnosticsManager {
            return instance ?: synchronized(this) {
                instance ?: DiagnosticsManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
