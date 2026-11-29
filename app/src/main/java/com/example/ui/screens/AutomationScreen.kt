package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DeviceThermostat
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.display.AutomationPolicyEngine
import com.example.model.RefreshTarget
import com.example.model.TargetAvailabilityState
import com.example.ui.AutomationScreenUiState
import com.example.ui.components.PerAppRulePickerDialog
import com.example.ui.components.PerAppRuleRow
import com.example.ui.components.RuleSectionCard
import com.example.ui.components.SharedLiveRatePill
import com.example.ui.components.StatusPill
import java.util.Locale
import kotlin.math.roundToInt

private val LOW_BATTERY_THRESHOLDS = listOf(15, 20, 25, 30)
private val LOW_BATTERY_TARGETS = listOf(RefreshTarget.HZ_60, RefreshTarget.HZ_30, RefreshTarget.VRR_SUPPORTED)
private val THERMAL_THRESHOLDS = listOf(38f, 40f, 42f, 44f)
private val THERMAL_TARGETS = listOf(
    RefreshTarget.HZ_60,
    RefreshTarget.ADAPTIVE_60_90,
    RefreshTarget.EXPERIMENTAL_VRR,
    RefreshTarget.VRR_SUPPORTED
)
private val CHARGING_TARGETS = listOf(
    RefreshTarget.VRR_SUPPORTED,
    RefreshTarget.EXPERIMENTAL_VRR,
    RefreshTarget.ARR,
    RefreshTarget.HZ_165,
    RefreshTarget.HZ_144,
    RefreshTarget.HZ_120,
    RefreshTarget.HZ_90,
    RefreshTarget.HZ_60
)
private val QUICK_TILE_CANDIDATES = listOf(
    RefreshTarget.VRR_SUPPORTED,
    RefreshTarget.EXPERIMENTAL_VRR,
    RefreshTarget.ARR,
    RefreshTarget.ADAPTIVE_60_90,
    RefreshTarget.HZ_60,
    RefreshTarget.HZ_90,
    RefreshTarget.HZ_120,
    RefreshTarget.HZ_144,
    RefreshTarget.HZ_165,
    RefreshTarget.HZ_30
)
private val PER_APP_TARGETS = listOf(
    RefreshTarget.VRR_SUPPORTED,
    RefreshTarget.EXPERIMENTAL_VRR,
    RefreshTarget.ARR,
    RefreshTarget.ADAPTIVE_60_90,
    RefreshTarget.HZ_60,
    RefreshTarget.HZ_90,
    RefreshTarget.HZ_120,
    RefreshTarget.HZ_144,
    RefreshTarget.HZ_165,
    RefreshTarget.HZ_30
)

private val NIGHT_TARGETS = listOf(
    RefreshTarget.HZ_60,
    RefreshTarget.HZ_30,
    RefreshTarget.VRR_SUPPORTED,
    RefreshTarget.EXPERIMENTAL_VRR
)
private val NIGHT_PRESETS = listOf(
    Triple("22:00–07:00", 22, 7),
    Triple("23:00–06:00", 23, 6),
    Triple("00:00–08:00", 0, 8)
)

@Composable
fun AutomationScreen(
    automationState: State<AutomationScreenUiState>,
    onBack: () -> Unit,
    onPinQuickTile: () -> Unit,
    onToggleQuickTileTarget: (RefreshTarget) -> Unit,
    onSetThermalGuard: (Boolean?, Float?, RefreshTarget?) -> Unit,
    onSetLowBatteryRule: (Boolean?, Int?, RefreshTarget?) -> Unit,
    onSetChargingBoost: (Boolean?, RefreshTarget?) -> Unit,
    onSetNightSchedule: (Boolean?, Int?, Int?, RefreshTarget?) -> Unit,
    onSetPerAppEnabled: (Boolean) -> Unit,
    onUpsertPerAppRule: (String, String, RefreshTarget) -> Unit,
    onRemovePerAppRule: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRefreshInstalledApps: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    var showAppPicker by remember { mutableStateOf(false) }

    // Only read structural per-app rules list & hardware availability at LazyColumn scope;
    // rapidly changing battery/temperature/decision fields are scoped strictly inside their own items.
    val perAppRules by remember(automationState) { derivedStateOf { automationState.value.automation.perAppRules } }
    val availability by remember(automationState) { derivedStateOf { automationState.value.targetAvailability } }
    val supportedPerAppTargets = remember(availability) {
        PER_APP_TARGETS.filter { isSupportedForRule(it, availability) }
    }
    val supportedQuickTileTargets = remember(availability) {
        QUICK_TILE_CANDIDATES.filter { isSupportedForRule(it, availability) }
    }
    val supportedThermalTargets = remember(availability) {
        THERMAL_TARGETS.filter { isSupportedForRule(it, availability) }
    }
    val supportedLowBatteryTargets = remember(availability) {
        LOW_BATTERY_TARGETS.filter { isSupportedForRule(it, availability) }
    }
    val supportedChargingTargets = remember(availability) {
        CHARGING_TARGETS.filter { isSupportedForRule(it, availability) }
    }
    val supportedNightTargets = remember(availability) {
        NIGHT_TARGETS.filter { isSupportedForRule(it, availability) }
    }

    if (showAppPicker) {
        val installedApps by remember(automationState) { derivedStateOf { automationState.value.installedApps } }
        val isLoadingApps by remember(automationState) { derivedStateOf { automationState.value.isLoadingApps } }
        PerAppRulePickerDialog(
            installedApps = installedApps,
            isLoading = isLoadingApps,
            existingPackages = remember(perAppRules) {
                perAppRules.map { it.packageName }.toSet()
            },
            supportedTargets = supportedPerAppTargets,
            onDismiss = { showAppPicker = false },
            onSelectAppRule = { pkg, label, target ->
                showAppPicker = false
                onUpsertPerAppRule(pkg, label, target)
            }
        )
    }

    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header with Back navigation & live Hz pill
        item(key = "automation_top_bar", contentType = "header") {
            val activeHz by remember(automationState) { derivedStateOf { automationState.value.activeHz } }
            val targetShort by remember(automationState) {
                derivedStateOf {
                    val s = automationState.value
                    if (s.decision.isOverrideActive) s.decision.effectiveTarget.shortLabel else s.globalTarget.shortLabel
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("automation_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Column {
                        Text(
                            text = "Automation & Tile",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Quick Tile, per-app profiles & battery/thermal guards",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                SharedLiveRatePill(
                    activeHz = activeHz,
                    targetLabel = targetShort
                )
            }
        }

        // Live Engine Decision & Sensor Status Banner
        item(key = "automation_live_status", contentType = "status_card") {
            val decision by remember(automationState) { derivedStateOf { automationState.value.decision } }
            val powerContext by remember(automationState) { derivedStateOf { automationState.value.powerContext } }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_live_status_card"),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    1.dp,
                    if (decision.isOverrideActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Active Policy Engine",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        StatusPill(
                            text = decision.source.badge,
                            containerColor = if (decision.isOverrideActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = if (decision.isOverrideActive) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = decision.reasonLabel,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val sensorSummary = if (powerContext.hasValidReading) {
                        val chargeText = if (powerContext.isCharging) "Charging" else "Discharging"
                        val tempText = if (powerContext.temperatureC > 0f) {
                            "${String.format(Locale.US, "%.1f", powerContext.temperatureC)} °C"
                        } else {
                            "— °C"
                        }
                        "Battery ${powerContext.batteryPercent}% ($chargeText) • Temp $tempText (${powerContext.temperatureSource}) • OS Thermal: ${powerContext.thermalStatusLabel}"
                    } else {
                        "Precedence: Thermal Guard > Low Battery > Charging Boost > Night Schedule > Per-App > Global"
                    }
                    Text(
                        text = sensorSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 1. Quick Settings Tile Configuration Card
        item(key = "quick_tile_card", contentType = "tile_card") {
            val quickTileTargets by remember(automationState) {
                derivedStateOf { automationState.value.automation.quickTileTargets }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_tile_settings_card"),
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Widgets,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Quick Settings Tile",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Tap the shade tile to cycle your favorite profiles",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Button(
                            onClick = onPinQuickTile,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("pin_quick_tile_button")
                        ) {
                            Text("Add Tile")
                        }
                    }

                    Text(
                        text = "TILE CYCLE PROFILES (${quickTileTargets.size} SELECTED)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        supportedQuickTileTargets.forEach { target ->
                            val selected = target in quickTileTargets
                            val onToggle = remember(target, onToggleQuickTileTarget) {
                                { onToggleQuickTileTarget(target) }
                            }
                            FilterChip(
                                selected = selected,
                                onClick = onToggle,
                                label = { Text(target.shortLabel) },
                                modifier = Modifier.testTag("tile_cycle_chip_${target.id}")
                            )
                        }
                    }
                }
            }
        }

        // 2. Thermal Guard Auto-Scaling Card
        item(key = "thermal_guard_card", contentType = "rule_card") {
            val enabled by remember(automationState) { derivedStateOf { automationState.value.automation.thermalGuardEnabled } }
            val thresholdC by remember(automationState) { derivedStateOf { automationState.value.automation.thermalThresholdC } }
            val thermalTarget by remember(automationState, availability) {
                derivedStateOf {
                    AutomationPolicyEngine.coerceSupportedTarget(
                        automationState.value.automation.thermalTarget,
                        availability.asMap()
                    )
                }
            }
            val onToggle = remember(onSetThermalGuard) { { v: Boolean -> onSetThermalGuard(v, null, null) } }
            RuleSectionCard(
                icon = Icons.Filled.DeviceThermostat,
                title = "Thermal Guard",
                subtitle = "Step down automatically if battery runs hot (2 °C cooldown hysteresis)",
                checked = enabled,
                onCheckedChange = onToggle,
                switchTag = "thermal_guard_switch",
                cardTag = "thermal_guard_card"
            ) {
                var sliderTempC by remember(thresholdC) {
                    mutableFloatStateOf(thresholdC.coerceIn(35f, 50f))
                }
                val displayTempInt = sliderTempC.roundToInt().coerceIn(35, 50)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TRIGGER TEMPERATURE (35–50 °C)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    StatusPill(
                        text = "$displayTempInt °C",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Slider(
                    value = sliderTempC,
                    onValueChange = { sliderTempC = it.roundToInt().coerceIn(35, 50).toFloat() },
                    onValueChangeFinished = {
                        val committed = sliderTempC.roundToInt().coerceIn(35, 50).toFloat()
                        sliderTempC = committed
                        onSetThermalGuard(null, committed, null)
                    },
                    valueRange = 35f..50f,
                    steps = 14,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("thermal_threshold_slider")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    THERMAL_THRESHOLDS.forEach { temp ->
                        val onPickTemp = remember(temp, onSetThermalGuard) {
                            {
                                sliderTempC = temp
                                onSetThermalGuard(null, temp, null)
                            }
                        }
                        FilterChip(
                            selected = displayTempInt == temp.roundToInt(),
                            onClick = onPickTemp,
                            label = { Text("${temp.roundToInt()} °C") },
                            modifier = Modifier.testTag("thermal_threshold_${temp.roundToInt()}")
                        )
                    }
                }
                Text(
                    text = "COOLDOWN PROFILE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    supportedThermalTargets.forEach { target ->
                        val onPickTarget = remember(target, onSetThermalGuard) { { onSetThermalGuard(null, null, target) } }
                        FilterChip(
                            selected = thermalTarget == target,
                            onClick = onPickTarget,
                            label = { Text(target.shortLabel) },
                            modifier = Modifier.testTag("thermal_target_${target.id}")
                        )
                    }
                }
            }
        }

        // 3. Low Battery Saver Auto-Scaling Card
        item(key = "low_battery_card", contentType = "rule_card") {
            val enabled by remember(automationState) { derivedStateOf { automationState.value.automation.lowBatteryRuleEnabled } }
            val thresholdPct by remember(automationState) { derivedStateOf { automationState.value.automation.lowBatteryThresholdPct } }
            val lowBattTarget by remember(automationState, availability) {
                derivedStateOf {
                    AutomationPolicyEngine.coerceSupportedTarget(
                        automationState.value.automation.lowBatteryTarget,
                        availability.asMap()
                    )
                }
            }
            val onToggle = remember(onSetLowBatteryRule) { { v: Boolean -> onSetLowBatteryRule(v, null, null) } }
            RuleSectionCard(
                icon = Icons.Filled.BatteryAlert,
                title = "Low Battery Saver",
                subtitle = "Drop refresh rate when unplugged below threshold (+3% recovery hysteresis)",
                checked = enabled,
                onCheckedChange = onToggle,
                switchTag = "low_battery_rule_switch",
                cardTag = "low_battery_rule_card"
            ) {
                var sliderPct by remember(thresholdPct) {
                    mutableFloatStateOf(thresholdPct.coerceIn(5, 50).toFloat())
                }
                val displayPct = ((sliderPct.roundToInt() + 2) / 5 * 5).coerceIn(5, 50)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "BATTERY THRESHOLD (5–50%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    StatusPill(
                        text = "≤ $displayPct%",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Slider(
                    value = sliderPct,
                    onValueChange = { raw ->
                        sliderPct = ((raw.roundToInt() + 2) / 5 * 5).coerceIn(5, 50).toFloat()
                    },
                    onValueChangeFinished = {
                        val committed = ((sliderPct.roundToInt() + 2) / 5 * 5).coerceIn(5, 50)
                        sliderPct = committed.toFloat()
                        onSetLowBatteryRule(null, committed, null)
                    },
                    valueRange = 5f..50f,
                    steps = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("low_batt_threshold_slider")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LOW_BATTERY_THRESHOLDS.forEach { pct ->
                        val onPickPct = remember(pct, onSetLowBatteryRule) {
                            {
                                sliderPct = pct.toFloat()
                                onSetLowBatteryRule(null, pct, null)
                            }
                        }
                        FilterChip(
                            selected = displayPct == pct,
                            onClick = onPickPct,
                            label = { Text("≤ $pct%") },
                            modifier = Modifier.testTag("low_batt_threshold_$pct")
                        )
                    }
                }
                Text(
                    text = "POWER-SAVER PROFILE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    supportedLowBatteryTargets.forEach { target ->
                        val onPickTarget = remember(target, onSetLowBatteryRule) { { onSetLowBatteryRule(null, null, target) } }
                        FilterChip(
                            selected = lowBattTarget == target,
                            onClick = onPickTarget,
                            label = { Text(target.shortLabel) },
                            modifier = Modifier.testTag("low_batt_target_${target.id}")
                        )
                    }
                }
            }
        }

        // 4. Charging Boost Card
        item(key = "charging_boost_card", contentType = "rule_card") {
            val enabled by remember(automationState) { derivedStateOf { automationState.value.automation.chargingBoostEnabled } }
            val boostTarget by remember(automationState, availability) {
                derivedStateOf {
                    AutomationPolicyEngine.coerceSupportedTarget(
                        automationState.value.automation.chargingBoostTarget,
                        availability.asMap()
                    )
                }
            }
            val onToggle = remember(onSetChargingBoost) { { v: Boolean -> onSetChargingBoost(v, null) } }
            RuleSectionCard(
                icon = Icons.Filled.BatteryChargingFull,
                title = "Charging Boost",
                subtitle = "Unlock smoother refresh rate automatically while plugged into power",
                checked = enabled,
                onCheckedChange = onToggle,
                switchTag = "charging_boost_switch",
                cardTag = "charging_boost_card"
            ) {
                Text(
                    text = "PLUGGED-IN PROFILE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    supportedChargingTargets.forEach { target ->
                        val onPickTarget = remember(target, onSetChargingBoost) { { onSetChargingBoost(null, target) } }
                        FilterChip(
                            selected = boostTarget == target,
                            onClick = onPickTarget,
                            label = { Text(target.shortLabel) },
                            modifier = Modifier.testTag("charging_target_${target.id}")
                        )
                    }
                }
            }
        }

        // 4b. Night / Sleep Schedule Card
        item(key = "night_schedule_card", contentType = "rule_card") {
            val enabled by remember(automationState) { derivedStateOf { automationState.value.automation.nightScheduleEnabled } }
            val startHour by remember(automationState) { derivedStateOf { automationState.value.automation.nightStartHour } }
            val endHour by remember(automationState) { derivedStateOf { automationState.value.automation.nightEndHour } }
            val nightTarget by remember(automationState, availability) {
                derivedStateOf {
                    AutomationPolicyEngine.coerceSupportedTarget(
                        automationState.value.automation.nightTarget,
                        availability.asMap()
                    )
                }
            }
            val onToggle = remember(onSetNightSchedule) { { v: Boolean -> onSetNightSchedule(v, null, null, null) } }
            RuleSectionCard(
                icon = Icons.Filled.NightsStay,
                title = "Night Schedule",
                subtitle = "Automatically lower refresh rate during overnight hours (${AutomationPolicyEngine.formatHour24(startHour)} – ${AutomationPolicyEngine.formatHour24(endHour)})",
                checked = enabled,
                onCheckedChange = onToggle,
                switchTag = "night_schedule_switch",
                cardTag = "night_schedule_card"
            ) {
                Text(
                    text = "SCHEDULE WINDOW",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NightHourStepper(
                        label = "START",
                        hour = startHour,
                        onStep = { delta ->
                            val next = ((startHour + delta) % 24 + 24) % 24
                            onSetNightSchedule(null, next, null, null)
                        },
                        minusTag = "night_start_minus",
                        plusTag = "night_start_plus",
                        modifier = Modifier.weight(1f)
                    )
                    NightHourStepper(
                        label = "END",
                        hour = endHour,
                        onStep = { delta ->
                            val next = ((endHour + delta) % 24 + 24) % 24
                            onSetNightSchedule(null, null, next, null)
                        },
                        minusTag = "night_end_minus",
                        plusTag = "night_end_plus",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NIGHT_PRESETS.forEach { (label, presetStart, presetEnd) ->
                        FilterChip(
                            selected = startHour == presetStart && endHour == presetEnd,
                            onClick = { onSetNightSchedule(null, presetStart, presetEnd, null) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("night_preset_${presetStart}_${presetEnd}")
                        )
                    }
                }
                Text(
                    text = "NIGHT PROFILE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    supportedNightTargets.forEach { target ->
                        val onPickTarget = remember(target, onSetNightSchedule) {
                            { onSetNightSchedule(null, null, null, target) }
                        }
                        FilterChip(
                            selected = nightTarget == target,
                            onClick = onPickTarget,
                            label = { Text(target.shortLabel) },
                            modifier = Modifier.testTag("night_target_${target.id}")
                        )
                    }
                }
            }
        }

        // 5. Per-App Refresh Rate Rules Header Card
        item(key = "per_app_header_card", contentType = "per_app_header") {
            val perAppEnabled by remember(automationState) { derivedStateOf { automationState.value.automation.perAppRulesEnabled } }
            val isCrossAppConnected by remember(automationState) { derivedStateOf { automationState.value.isCrossAppConnected } }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("per_app_rules_card"),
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Per-App Refresh Rate Rules",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${perAppRules.size} apps configured • stored locally",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = perAppEnabled,
                            onCheckedChange = onSetPerAppEnabled,
                            modifier = Modifier.testTag("per_app_rules_master_switch")
                        )
                    }

                    if (!isCrossAppConnected) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Enable the zero-polling Accessibility Listener so HzPulse detects when you open configured apps.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onOpenAccessibilitySettings,
                                    modifier = Modifier.testTag("per_app_enable_listener_button")
                                ) {
                                    Text("Enable")
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            onRefreshInstalledApps()
                            showAppPicker = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("add_per_app_rule_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Add App Rule")
                    }

                    if (perAppRules.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(26.dp)
                                )
                                Text(
                                    text = "No Per-App Rules Yet",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Assign 120 Hz to games or 60 Hz to video players & readers. Leaving the app automatically restores your global profile.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Lazy-composed per-app rule rows so long lists stay 120fps during scroll
        items(
            items = perAppRules,
            key = { "per_app_${it.packageName}" },
            contentType = { "per_app_rule" }
        ) { rule ->
            val onChangeTarget = remember(rule.packageName, rule.appLabel, onUpsertPerAppRule) {
                { newTarget: RefreshTarget -> onUpsertPerAppRule(rule.packageName, rule.appLabel, newTarget) }
            }
            val onRemove = remember(rule.packageName, onRemovePerAppRule) {
                { onRemovePerAppRule(rule.packageName) }
            }
            PerAppRuleRow(
                rule = rule,
                supportedTargets = supportedPerAppTargets,
                onChangeTarget = onChangeTarget,
                onRemove = onRemove
            )
        }

        item(key = "automation_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

private fun isSupportedForRule(
    target: RefreshTarget,
    availability: TargetAvailabilityState
): Boolean {
    val map = availability.asMap()
    if (map.isEmpty()) return true
    val entry = map[target] ?: return !target.requiresHardwareSupportToEnable
    return if (target.requiresHardwareSupportToEnable) entry.isHardwareSupported else true
}

@Composable
private fun NightHourStepper(
    label: String,
    hour: Int,
    onStep: (Int) -> Unit,
    minusTag: String,
    plusTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = { onStep(-1) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(minusTag)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Remove,
                        contentDescription = "Decrease $label hour",
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = AutomationPolicyEngine.formatHour24(hour),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(
                    onClick = { onStep(1) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(plusTag)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "Increase $label hour",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
