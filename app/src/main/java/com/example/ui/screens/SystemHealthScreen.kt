package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.logging.DiagnosticLogEntry
import com.example.logging.DiagnosticStorageStats
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.logging.SystemHealthStatus
import com.example.ui.SystemHealthUiState
import com.example.ui.components.SharedLiveRatePill
import com.example.ui.components.StatusPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
private enum class HealthFilter(val label: String) {
    ALL("All"),
    ILLEGAL_ARG("IllegalArgument"),
    CRASHES("Crashes"),
    API("Hidden APIs"),
    DISPLAY("Display & Boot")
}

@Immutable
private data class HealthSummarySlice(
    val illegalArgumentExceptionCount: Int,
    val totalExceptionCount: Int,
    val bridgeAutoRoutedCount: Int,
    val lastIllegalArgumentMessage: String?
)

private val HEALTH_FILTERS = HealthFilter.entries

@Composable
fun SystemHealthScreen(
    healthState: State<SystemHealthUiState>,
    onExportText: () -> String,
    onExportTxtFile: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onRunSelfTest: () -> Unit,
    onOpenSetupGuide: () -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf(HealthFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var previewReportText by remember { mutableStateOf<String?>(null) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
    val dateTimeFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val adbCmd = remember {
        "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS"
    }

    val hasWriteSecureSettings by remember(healthState) {
        derivedStateOf { healthState.value.hasWriteSecureSettings }
    }

    // Isolate logs reference so live activeHz updates never trigger log filtering recomputation
    val logs by remember(healthState) {
        derivedStateOf { healthState.value.healthSnapshot.logs }
    }

    val filteredLogs by remember(logs) {
        derivedStateOf {
            val byCategory = when (selectedFilter) {
                HealthFilter.ALL -> logs
                HealthFilter.ILLEGAL_ARG -> logs.filter {
                    it.exceptionClass == IllegalArgumentException::class.java.name ||
                        it.title.contains("IllegalArgumentException", ignoreCase = true)
                }
                HealthFilter.CRASHES -> logs.filter {
                    it.category == LogCategory.CRASH || it.severity == LogSeverity.FATAL || it.severity == LogSeverity.ERROR
                }
                HealthFilter.API -> logs.filter {
                    it.category == LogCategory.HIDDEN_API || it.category == LogCategory.PERMISSION
                }
                HealthFilter.DISPLAY -> logs.filter {
                    it.category == LogCategory.DISPLAY_CHANGE || it.category == LogCategory.SERVICE || it.category == LogCategory.BOOT
                }
            }
            val query = searchQuery.trim()
            if (query.isEmpty()) {
                byCategory
            } else {
                byCategory.filter { entry ->
                    entry.title.contains(query, ignoreCase = true) ||
                        entry.message.contains(query, ignoreCase = true) ||
                        (entry.exceptionClass?.contains(query, ignoreCase = true) == true) ||
                        entry.category.label.contains(query, ignoreCase = true)
                }
            }
        }
    }

    if (previewReportText != null) {
        AlertDialog(
            onDismissRequest = { previewReportText = null },
            title = { Text("Diagnostic Export Preview (.txt)") },
            text = {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    Text(
                        text = previewReportText.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                            .testTag("export_preview_text")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        previewReportText = null
                        onExportTxtFile()
                    },
                    modifier = Modifier.testTag("preview_save_txt_button")
                ) {
                    Text("Save .txt")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(previewReportText.orEmpty()))
                            onNotifyMessage("Copied diagnostic report text")
                        }
                    ) {
                        Text("Copy")
                    }
                    TextButton(onClick = { previewReportText = null }) {
                        Text("Close")
                    }
                }
            }
        )
    }

    if (showClearConfirmDialog) {
        val storageStats by remember(healthState) {
            derivedStateOf { healthState.value.healthSnapshot.storageStats }
        }
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text("Clear Stored Diagnostic Data?") },
            text = {
                Text(
                    "This permanently deletes ${storageStats.eventEntryCount} diagnostic log entries and ${storageStats.crashFileCount} stored crash log files (${formatStorageBytes(storageStats.totalStorageBytes)}) from local storage."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearLogs()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_clear_logs_button")
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "health_header", contentType = "header") {
            val activeHz by remember(healthState) { derivedStateOf { healthState.value.activeHz } }
            val targetLabel by remember(healthState) { derivedStateOf { healthState.value.targetLabel } }
            val healthStatus by remember(healthState) { derivedStateOf { healthState.value.healthSnapshot.status } }
            val (statusBg, statusFg) = when (healthStatus) {
                SystemHealthStatus.HEALTHY -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                SystemHealthStatus.ELEVATION_NEEDED -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                SystemHealthStatus.ATTENTION -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "System Health",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "DiagnosticsManager exception telemetry & display bridge audit",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SharedLiveRatePill(
                        activeHz = activeHz,
                        targetLabel = targetLabel
                    )
                    StatusPill(
                        text = healthStatus.label.uppercase(),
                        containerColor = statusBg,
                        contentColor = statusFg
                    )
                }
            }
        }

        // System Health Telemetry Summary Card
        item(key = "health_summary", contentType = "summary_card") {
            val summary by remember(healthState) {
                derivedStateOf {
                    val snap = healthState.value.healthSnapshot
                    HealthSummarySlice(
                        illegalArgumentExceptionCount = snap.illegalArgumentExceptionCount,
                        totalExceptionCount = snap.totalExceptionCount,
                        bridgeAutoRoutedCount = snap.bridgeAutoRoutedCount,
                        lastIllegalArgumentMessage = snap.lastIllegalArgumentMessage
                    )
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("system_health_summary_card"),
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
                            imageVector = Icons.Filled.MonitorHeart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Display API Bridge Health",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HealthMetricBox(
                            label = "IllegalArgEx",
                            value = "${summary.illegalArgumentExceptionCount}",
                            highlight = summary.illegalArgumentExceptionCount > 0,
                            modifier = Modifier.weight(1f)
                        )
                        HealthMetricBox(
                            label = "Exceptions",
                            value = "${summary.totalExceptionCount}",
                            highlight = summary.totalExceptionCount > 0,
                            modifier = Modifier.weight(1f)
                        )
                        HealthMetricBox(
                            label = "Auto-Routed",
                            value = "${summary.bridgeAutoRoutedCount}",
                            highlight = false,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (!summary.lastIllegalArgumentMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Latest Bridge IAE: ${summary.lastIllegalArgumentMessage}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Stored Crash Logs & Diagnostic Storage Inspector Card
        item(key = "health_diagnostic_storage", contentType = "storage_card") {
            val storageStats by remember(healthState) {
                derivedStateOf { healthState.value.healthSnapshot.storageStats }
            }
            val onPreview = remember(onExportText) { { previewReportText = onExportText() } }
            val onRequestClear = remember { { showClearConfirmDialog = true } }
            DiagnosticStorageCard(
                stats = storageStats,
                lastCrashFormatted = storageStats.lastCrashTimestampMillis?.let { ts ->
                    remember(ts) { dateTimeFormatter.format(Date(ts)) }
                },
                onPreviewTxt = onPreview,
                onExportTxtFile = onExportTxtFile,
                onRequestClear = onRequestClear
            )
        }

        // Inline Setup Guide Callout when WRITE_SECURE_SETTINGS is missing
        if (!hasWriteSecureSettings) {
            item(key = "health_setup_guide", contentType = "setup_guide_card") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("health_setup_guide_card"),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Setup Guide: Fix Secure Settings Block",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "When Settings.System throws IllegalArgumentException, grant WRITE_SECURE_SETTINGS via ADB so HzPulse can write Settings.Secure without root:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(
                                text = adbCmd,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    clipboard.setText(AnnotatedString(adbCmd))
                                    onNotifyMessage("Copied WRITE_SECURE_SETTINGS command")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("health_copy_adb_button")
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Copy ADB Cmd")
                            }
                            OutlinedButton(
                                onClick = onOpenSetupGuide,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("health_open_setup_guide_button")
                            ) {
                                Text("Step-by-Step Guide")
                            }
                        }
                    }
                }
            }
        }

        // Action Buttons Row (Export .txt, Preview .txt, Clear Logs, Copy, Share, Self-Test)
        item(key = "health_actions", contentType = "actions_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onExportTxtFile,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("export_txt_logs_button")
                ) {
                    Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Export .txt")
                }
                OutlinedButton(
                    onClick = { previewReportText = onExportText() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("preview_txt_logs_button")
                ) {
                    Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Preview .txt")
                }
                OutlinedButton(
                    onClick = { showClearConfirmDialog = true },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_logs_button")
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Clear Logs")
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(onExportText()))
                        onNotifyMessage("Copied System Health report")
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_logs_button")
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Copy")
                }
                OutlinedButton(
                    onClick = onShareLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("share_logs_button")
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = onRunSelfTest,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("test_crash_log_button")
                ) {
                    Icon(Icons.Filled.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Self-Test")
                }
            }
        }

        // Search Stored Diagnostics Input
        item(key = "health_search", contentType = "search_bar") {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("health_log_search_input"),
                singleLine = true,
                placeholder = { Text("Search stored crash logs, exceptions, or events…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("clear_search_logs_button")
                        ) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search query")
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp)
            )
        }

        // Filter Chips
        item(key = "health_filters", contentType = "filters_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HEALTH_FILTERS.forEach { filter ->
                    val onSelectFilter = remember(filter) { { selectedFilter = filter } }
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = onSelectFilter,
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("health_filter_${filter.name.lowercase()}")
                    )
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item(key = "health_empty", contentType = "empty_state") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "System Health Clean",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "No matching exceptions or diagnostic events recorded. Runtime IllegalArgumentExceptions and display changes appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredLogs, key = { it.id }, contentType = { "log_entry" }) { entry ->
                val formattedTime = remember(entry.timestampMillis) {
                    timeFormatter.format(Date(entry.timestampMillis))
                }
                HealthLogEntryCard(entry = entry, formattedTime = formattedTime)
            }
        }

        item(key = "health_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun HealthMetricBox(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
        border = BorderStroke(
            1.dp,
            if (highlight) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        )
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
                style = MaterialTheme.typography.headlineSmall,
                color = if (highlight) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun HealthLogEntryCard(
    entry: DiagnosticLogEntry,
    formattedTime: String
) {
    val isIllegalArg = entry.exceptionClass == IllegalArgumentException::class.java.name
    var expanded by remember(entry.id) { mutableStateOf(false) }

    val (bg, fg) = when (entry.severity) {
        LogSeverity.FATAL, LogSeverity.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        LogSeverity.WARN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        LogSeverity.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }

    Card(
        onClick = { if (!entry.stackTrace.isNullOrBlank()) expanded = !expanded },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("health_log_card_${entry.id}"),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(
            1.dp,
            if (isIllegalArg) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                    StatusPill(text = entry.severity.label, containerColor = bg, contentColor = fg)
                    StatusPill(
                        text = if (isIllegalArg) "IllegalArgumentException" else entry.category.label.uppercase(),
                        containerColor = if (isIllegalArg) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (isIllegalArg) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!entry.stackTrace.isNullOrBlank()) {
                        Icon(
                            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (expanded) "Collapse stack trace" else "Expand stack trace",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = expanded && !entry.stackTrace.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = entry.stackTrace.orEmpty().trim(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStorageCard(
    stats: DiagnosticStorageStats,
    lastCrashFormatted: String?,
    onPreviewTxt: () -> Unit,
    onExportTxtFile: () -> Unit,
    onRequestClear: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diagnostic_storage_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Stored Diagnostic & Crash Logs",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (lastCrashFormatted != null) {
                                "Last crash captured $lastCrashFormatted"
                            } else {
                                "Persisted on device • ready to inspect or export"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HealthMetricBox(
                    label = "Crash Files",
                    value = "${stats.crashFileCount}",
                    highlight = stats.crashFileCount > 0,
                    modifier = Modifier.weight(1f)
                )
                HealthMetricBox(
                    label = "Log Entries",
                    value = "${stats.eventEntryCount}",
                    highlight = false,
                    modifier = Modifier.weight(1f)
                )
                HealthMetricBox(
                    label = "Disk Used",
                    value = formatStorageBytes(stats.totalStorageBytes),
                    highlight = false,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPreviewTxt,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("storage_preview_txt_button")
                ) {
                    Text("Inspect .txt")
                }
                Button(
                    onClick = onExportTxtFile,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("storage_export_txt_button")
                ) {
                    Text("Save .txt")
                }
                OutlinedButton(
                    onClick = onRequestClear,
                    enabled = stats.eventEntryCount > 0 || stats.crashFileCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("storage_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Clear stored diagnostic data",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private fun formatStorageBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024f * 1024f))
}
