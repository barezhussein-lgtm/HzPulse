package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.display.TrendTimeWindow
import com.example.ui.TrendsScreenUiState
import com.example.ui.components.ProfilePowerComparisonChart
import com.example.ui.components.RefreshBatteryComposedChart
import com.example.ui.components.SharedLiveRatePill
import com.example.ui.components.StatusPill
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val TREND_WINDOWS = TrendTimeWindow.entries

@Composable
fun TrendsScreen(
    trendsState: State<TrendsScreenUiState>,
    onSelectWindow: (TrendTimeWindow) -> Unit,
    onCaptureSample: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showClearDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val onCaptureManual = remember(onCaptureSample) { { onCaptureSample(true) } }
    val onShowClear = remember { { showClearDialog = true } }

    // Sample real BatteryManager + Display.Mode telemetry while Trends tab is visible (zero background polling)
    LaunchedEffect(Unit) {
        onCaptureSample(true)
        while (true) {
            delay(5_000L)
            onCaptureSample(false)
        }
    }

    if (showClearDialog) {
        val totalRecordedCount by remember(trendsState) {
            derivedStateOf { trendsState.value.snapshot.totalRecordedCount }
        }
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Telemetry History?") },
            text = {
                Text(
                    "This removes all $totalRecordedCount stored refresh-rate and battery consumption samples from local storage."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        onClearHistory()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_clear_trends_button")
                ) {
                    Text("Clear History")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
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
        item(key = "trends_header", contentType = "header") {
            val activeHz by remember(trendsState) { derivedStateOf { trendsState.value.activeHz } }
            val targetLabel by remember(trendsState) { derivedStateOf { trendsState.value.targetLabel } }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Power & Hz Trends",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Live refresh rate correlation & VRR battery cost",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SharedLiveRatePill(
                    activeHz = activeHz,
                    targetLabel = targetLabel
                )
            }
        }

        // Time Window Selector + Capture/Clear Controls
        item(key = "trends_controls", contentType = "controls") {
            val selectedWindow by remember(trendsState) { derivedStateOf { trendsState.value.selectedWindow } }
            val hasRecordedSamples by remember(trendsState) {
                derivedStateOf { trendsState.value.snapshot.totalRecordedCount > 0 }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TREND_WINDOWS.forEach { window ->
                    val onClick = remember(window, onSelectWindow) { { onSelectWindow(window) } }
                    FilterChip(
                        selected = selectedWindow == window,
                        onClick = onClick,
                        label = { Text(window.label) },
                        modifier = Modifier.testTag("trend_window_${window.id}")
                    )
                }
                OutlinedButton(
                    onClick = onCaptureManual,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("capture_trend_sample_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Sample")
                }
                OutlinedButton(
                    onClick = onShowClear,
                    enabled = hasRecordedSamples,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_trends_button")
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                    Text("Clear")
                }
            }
        }

        // KPI Telemetry Grid (2x2)
        item(key = "trends_kpi_grid", contentType = "kpi_grid") {
            val snapshot by remember(trendsState) { derivedStateOf { trendsState.value.snapshot } }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val powerDisplay = when {
                        snapshot.latestPowerMw > 0f -> "${snapshot.latestPowerMw.roundToInt()} mW"
                        snapshot.overallAvgPowerMw > 0f -> "${snapshot.overallAvgPowerMw.roundToInt()} mW"
                        else -> "—"
                    }
                    TrendKpiCard(
                        icon = if (snapshot.isCharging) Icons.Filled.BatteryChargingFull else Icons.Filled.Bolt,
                        label = if (snapshot.isCharging) "CHARGING POWER" else "LIVE POWER DRAW",
                        value = powerDisplay,
                        subtitle = if (snapshot.overallAvgPowerMw > 0f) {
                            "Avg ${snapshot.overallAvgPowerMw.roundToInt()} mW"
                        } else {
                            "Sensor pending"
                        },
                        accentColor = if (snapshot.isCharging) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_live_power_card")
                    )
                    TrendKpiCard(
                        icon = Icons.Filled.BatteryStd,
                        label = "BATTERY & TEMP",
                        value = if (snapshot.latestBatteryPercent > 0) "${snapshot.latestBatteryPercent}%" else "—",
                        subtitle = if (snapshot.latestTempC > 0f) {
                            "${String.format(Locale.US, "%.1f", snapshot.latestTempC)} °C pack"
                        } else {
                            "Thermal sensor ready"
                        },
                        accentColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_battery_temp_card")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TrendKpiCard(
                        icon = Icons.Filled.Speed,
                        label = "WINDOW AVG HZ",
                        value = if (snapshot.overallAvgHz > 0f) "${snapshot.overallAvgHz.roundToInt()} Hz" else "—",
                        subtitle = "${snapshot.samples.size} of ${snapshot.totalRecordedCount} samples",
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_avg_hz_card")
                    )
                    val effLabel = snapshot.mostEfficientProfileLabel ?: "Collecting…"
                    val savingsSubtitle = snapshot.estimatedSavingsPercent?.let { pct ->
                        if (pct > 0) "Saves ~$pct% vs peak" else "Lowest measured draw"
                    } ?: "Compare 2+ profiles"
                    TrendKpiCard(
                        icon = Icons.Filled.Eco,
                        label = "MOST EFFICIENT",
                        value = effLabel,
                        subtitle = savingsSubtitle,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kpi_efficiency_card")
                    )
                }
            }
        }

        // Dual-Axis Composed Area + Line Chart (Hz vs Power/Battery)
        item(key = "trends_composed_chart", contentType = "composed_chart") {
            val samples by remember(trendsState) { derivedStateOf { trendsState.value.snapshot.samples } }
            val peakHardwareHz by remember(trendsState) { derivedStateOf { trendsState.value.peakHardwareHz } }
            RefreshBatteryComposedChart(
                samples = samples,
                peakPanelHz = peakHardwareHz
            )
        }

        // VRR & Refresh Profile Power Cost Bar Chart
        item(key = "trends_profile_comparison", contentType = "profile_comparison") {
            val summaries by remember(trendsState) { derivedStateOf { trendsState.value.snapshot.profileSummaries } }
            ProfilePowerComparisonChart(
                summaries = summaries
            )
        }

        // Explanatory VRR Power Guidance Card
        item(key = "trends_vrr_insight", contentType = "insight_card") {
            val isVrrSupported by remember(trendsState) { derivedStateOf { trendsState.value.isVrrSupported } }
            val currentTarget by remember(trendsState) { derivedStateOf { trendsState.value.currentTarget } }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vrr_power_insight_card"),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "How VRR Power Cost Is Measured",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        StatusPill(
                            text = if (isVrrSupported) "VRR PANEL" else "DISCRETE HZ",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = "HzPulse reads hardware BatteryManager instantaneous current and pack voltage alongside Display.Mode refresh transitions. Active profile: ${currentTarget.label}. Discharging samples are separated from charging readings so power cost comparisons stay accurate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "trends_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun TrendKpiCard(
    icon: ImageVector,
    label: String,
    value: String,
    subtitle: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
