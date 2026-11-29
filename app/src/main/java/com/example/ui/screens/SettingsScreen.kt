package com.example.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.model.ThemePreference
import com.example.ui.MonitorScreenUiState
import com.example.ui.components.FrameTimingVisualizationCard
import com.example.ui.components.SharedLiveRatePill
import com.example.ui.components.StatusPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val THEME_PREFERENCES = ThemePreference.entries

@Immutable
private data class AppearanceSettingsSlice(
    val themePreference: ThemePreference,
    val useDynamicColor: Boolean,
    val hapticFeedbackEnabled: Boolean
)

@Immutable
private data class EnforcementSettingsSlice(
    val serviceEnabled: Boolean,
    val isServiceRunning: Boolean,
    val liveHzNotificationIcon: Boolean,
    val restoreOnBoot: Boolean,
    val lastBootRestoreMillis: Long,
    val reapplyOnDisplayChange: Boolean,
    val reapplyOnPowerSaveChange: Boolean,
    val preserveNativeResolution: Boolean,
    val nativeResolutionText: String
)

@Composable
fun SettingsScreen(
    monitorState: State<MonitorScreenUiState>,
    onToggleService: (Boolean) -> Unit,
    onToggleLiveHzNotificationIcon: (Boolean) -> Unit,
    onToggleHapticFeedback: (Boolean) -> Unit,
    onToggleRestoreOnBoot: (Boolean) -> Unit,
    onToggleReapplyOnDisplayChange: (Boolean) -> Unit,
    onToggleReapplyOnPowerSave: (Boolean) -> Unit,
    onTogglePreserveNativeRes: (Boolean) -> Unit,
    onSelectTheme: (ThemePreference) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleFrameTiming: (Boolean) -> Unit,
    onExportSettingsBackup: () -> Unit,
    onImportSettingsBackup: () -> Unit,
    onResetToDefaults: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val dateFormat = remember { SimpleDateFormat("MMM dd, HH:mm:ss", Locale.getDefault()) }
    val listState = rememberLazyListState()
    var showResetConfirmDialog by remember { mutableStateOf(false) }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Filled.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Reset All Settings?") },
            text = {
                Text(
                    "This restores your refresh target, Experimental VRR bounds, automation rules, per-app profiles, Quick Tile cycle, and appearance preferences to factory defaults."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirmDialog = false
                        onResetToDefaults()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_reset_defaults_button")
                ) {
                    Text("Reset Defaults")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetConfirmDialog = false },
                    modifier = Modifier.testTag("cancel_reset_defaults_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "settings_header", contentType = "header") {
            val activeHz by remember(monitorState) {
                derivedStateOf { (monitorState.value.telemetry?.activeRefreshRate ?: 60f).roundToInt() }
            }
            val targetShortLabel by remember(monitorState) {
                derivedStateOf { monitorState.value.preferences.target.shortLabel }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Theme, haptics, background enforcement, diagnostics & backup",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SharedLiveRatePill(
                    activeHz = activeHz,
                    targetLabel = targetShortLabel
                )
            }
        }

        // Theme / Material You / AMOLED Mode & Tactile Feedback
        item(key = "appearance_theme", contentType = "settings_card") {
            val appearance by remember(monitorState) {
                derivedStateOf {
                    val p = monitorState.value.preferences
                    AppearanceSettingsSlice(
                        themePreference = p.themePreference,
                        useDynamicColor = p.useDynamicColor,
                        hapticFeedbackEnabled = p.hapticFeedbackEnabled
                    )
                }
            }
            val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("appearance_theme_card"),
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DarkMode,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Appearance & Interface",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            ThemeSwatchDot(MaterialTheme.colorScheme.primary)
                            ThemeSwatchDot(MaterialTheme.colorScheme.secondary)
                            ThemeSwatchDot(MaterialTheme.colorScheme.tertiary)
                            ThemeSwatchDot(MaterialTheme.colorScheme.background)
                        }
                    }

                    val rows = remember { THEME_PREFERENCES.chunked(2) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { rowPrefs ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowPrefs.forEach { pref ->
                                    val onSelect = remember(pref, onSelectTheme) { { onSelectTheme(pref) } }
                                    ThemeOptionTile(
                                        preference = pref,
                                        selected = appearance.themePreference == pref,
                                        onClick = onSelect,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.Palette,
                        title = "Material You Dynamic Color",
                        subtitle = if (dynamicSupported) {
                            if (appearance.useDynamicColor) {
                                "Uses wallpaper dynamicLight/dynamicDarkColorScheme (AMOLED Black keeps #000000)"
                            } else {
                                "Using HzPulse signature Electric Cyan & Emerald palette"
                            }
                        } else {
                            "Requires Android 12+ — using HzPulse signature palette"
                        },
                        checked = appearance.useDynamicColor && dynamicSupported,
                        onCheckedChange = { checked ->
                            if (dynamicSupported) onToggleDynamicColor(checked)
                        },
                        enabled = dynamicSupported,
                        testTag = "material_you_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.Vibration,
                        title = "Haptic Feedback on Profile Switch",
                        subtitle = "Subtle tactile tick when selecting refresh rate profiles",
                        checked = appearance.hapticFeedbackEnabled,
                        onCheckedChange = onToggleHapticFeedback,
                        testTag = "haptic_feedback_toggle"
                    )
                }
            }
        }

        // Background Service & Enforcement Toggles
        item(key = "background_enforcement", contentType = "settings_card") {
            val enforcement by remember(monitorState) {
                derivedStateOf {
                    val s = monitorState.value
                    val p = s.preferences
                    val t = s.telemetry
                    EnforcementSettingsSlice(
                        serviceEnabled = p.serviceEnabled,
                        isServiceRunning = s.isServiceRunning,
                        liveHzNotificationIcon = p.liveHzNotificationIcon,
                        restoreOnBoot = p.restoreOnBoot,
                        lastBootRestoreMillis = p.lastBootRestoreMillis,
                        reapplyOnDisplayChange = p.reapplyOnDisplayChange,
                        reapplyOnPowerSaveChange = p.reapplyOnPowerSaveChange,
                        preserveNativeResolution = p.preserveNativeResolution,
                        nativeResolutionText = "${t?.nativeWidth ?: 0}×${t?.nativeHeight ?: 0}"
                    )
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Background Enforcement",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    SettingSwitchRow(
                        icon = Icons.Filled.Monitor,
                        title = "Persistent Display Monitor",
                        subtitle = if (enforcement.isServiceRunning) {
                            "Running (zero-polling event listener)"
                        } else {
                            "Stopped — tap to enable auto-monitoring"
                        },
                        checked = enforcement.serviceEnabled,
                        onCheckedChange = onToggleService,
                        testTag = "service_master_toggle"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.NotificationsActive,
                        title = "Live Hz Status-Bar Icon",
                        subtitle = if (enforcement.liveHzNotificationIcon) {
                            "Shows active refresh rate number directly in the status bar"
                        } else {
                            "Uses standard HzPulse icon in the status bar"
                        },
                        checked = enforcement.liveHzNotificationIcon,
                        onCheckedChange = onToggleLiveHzNotificationIcon,
                        testTag = "live_hz_notification_icon_toggle"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.RestartAlt,
                        title = "Restore After Reboot",
                        subtitle = if (enforcement.lastBootRestoreMillis > 0L) {
                            "Last boot sync: ${dateFormat.format(Date(enforcement.lastBootRestoreMillis))}"
                        } else {
                            "Automatically re-apply target Hz on BOOT_COMPLETED"
                        },
                        checked = enforcement.restoreOnBoot,
                        onCheckedChange = onToggleRestoreOnBoot,
                        testTag = "boot_restore_toggle"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.PowerSettingsNew,
                        title = "Auto-Apply on Display Change",
                        subtitle = "Detects screen wake, fold/unfold, or external displays",
                        checked = enforcement.reapplyOnDisplayChange,
                        onCheckedChange = onToggleReapplyOnDisplayChange,
                        testTag = "display_change_toggle"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.BatterySaver,
                        title = "Override Battery Saver Drift",
                        subtitle = "Re-enforces selected Hz when OS power saver toggles (defers to active Thermal/Low Battery automation)",
                        checked = enforcement.reapplyOnPowerSaveChange,
                        onCheckedChange = onToggleReapplyOnPowerSave,
                        testTag = "power_save_toggle"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingSwitchRow(
                        icon = Icons.Filled.AspectRatio,
                        title = "Preserve Native Resolution",
                        subtitle = "Strict ${enforcement.nativeResolutionText}px matching",
                        checked = enforcement.preserveNativeResolution,
                        onCheckedChange = onTogglePreserveNativeRes,
                        testTag = "preserve_native_res_toggle"
                    )
                }
            }
        }

        // Frame Timing & Jank Monitor (OFF by default)
        item(key = "frame_timing_settings", contentType = "settings_card") {
            val frameTimingEnabled by remember(monitorState) {
                derivedStateOf { monitorState.value.preferences.frameTimingEnabled }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_frame_timing_card"),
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
                        Text(
                            text = "Diagnostics & Frame Timing",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        StatusPill(
                            text = if (frameTimingEnabled) "ACTIVE" else "OFF BY DEFAULT",
                            containerColor = if (frameTimingEnabled) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = if (frameTimingEnabled) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    SettingSwitchRow(
                        icon = Icons.Filled.GraphicEq,
                        title = "Real-Time Frame Timing Graph",
                        subtitle = if (frameTimingEnabled) {
                            "Sampling live Choreographer vsync & FrameMetrics jank telemetry"
                        } else {
                            "Disabled to eliminate background vsync callback overhead"
                        },
                        checked = frameTimingEnabled,
                        onCheckedChange = onToggleFrameTiming,
                        testTag = "settings_frame_timing_toggle"
                    )

                    AnimatedVisibility(
                        visible = frameTimingEnabled,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        val referenceHz by remember(monitorState) {
                            derivedStateOf {
                                val s = monitorState.value
                                s.preferences.target
                                    .takeUnless { it.isRangedAdaptive }
                                    ?.targetHz
                                    ?: (s.telemetry?.activeRefreshRate?.roundToInt()?.toFloat())
                                    ?: 60f
                            }
                        }
                        val peakPanelHz by remember(monitorState) {
                            derivedStateOf {
                                (monitorState.value.telemetry?.peakHardwareHz ?: 165f).roundToInt().toFloat()
                            }
                        }
                        FrameTimingVisualizationCard(
                            referenceTargetHz = referenceHz,
                            peakPanelHz = peakPanelHz
                        )
                    }
                }
            }
        }

        // Backup, Restore & Reset Card (100% local JSON via SAF)
        item(key = "backup_restore_reset", contentType = "settings_card") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_backup_reset_card"),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Backup, Restore & Reset",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Export or import all profiles, Experimental VRR bounds, automation rules, and per-app overrides as a local JSON file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onExportSettingsBackup,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("export_settings_json_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Upload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Export JSON")
                        }
                        OutlinedButton(
                            onClick = onImportSettingsBackup,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("import_settings_json_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Import JSON")
                        }
                    }
                    OutlinedButton(
                        onClick = { showResetConfirmDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("reset_settings_defaults_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Reset All Settings to Defaults")
                    }
                }
            }
        }

        // Permissions Summary Card with direct jump to Guide tab
        item(key = "permission_readiness", contentType = "settings_card") {
            val permissions by remember(monitorState) {
                derivedStateOf { monitorState.value.permissions }
            }
            val adbCmd = remember {
                "adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS"
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
                            text = "Permission Readiness",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    PermissionStatusLine(
                        name = "WRITE_SETTINGS",
                        granted = permissions.canWriteSettings
                    )
                    PermissionStatusLine(
                        name = "WRITE_SECURE_SETTINGS (ADB)",
                        granted = permissions.hasWriteSecureSettings
                    )
                    PermissionStatusLine(
                        name = "POST_NOTIFICATIONS",
                        granted = permissions.hasPostNotifications
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenWriteSettings,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_write_access_button")
                        ) {
                            Text("System Write")
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(adbCmd))
                                onNotifyMessage("Copied WRITE_SECURE_SETTINGS ADB command")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_copy_adb_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Copy Grant")
                        }
                    }

                    Button(
                        onClick = onOpenGuide,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("settings_open_guide_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Open Detailed ADB & Mode Guide")
                    }
                }
            }
        }

        item(key = "settings_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun PermissionStatusLine(
    name: String,
    granted: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (granted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Granted",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "GRANTED",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        } else {
            StatusPill(
                text = "MISSING",
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun ThemeOptionTile(
    preference: ThemePreference,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, subtitle) = when (preference) {
        ThemePreference.SYSTEM -> Icons.Filled.BrightnessAuto to "Follow OS theme"
        ThemePreference.LIGHT -> Icons.Filled.LightMode to "High-clarity day"
        ThemePreference.DARK -> Icons.Filled.DarkMode to "Obsidian dark"
        ThemePreference.AMOLED -> Icons.Filled.Contrast to "Pure #000000 OLED"
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .testTag("theme_option_${preference.id}"),
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preference.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ThemeSwatchDot(color: Color) {
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
    )
}
