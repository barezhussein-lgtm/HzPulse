package com.example.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.GuideScreenUiState
import com.example.ui.components.DetailedAdbGuideCard
import com.example.ui.components.SharedLiveRatePill
import com.example.ui.components.StatusPill
import kotlin.math.roundToInt

@Composable
fun GuideScreen(
    guideState: State<GuideScreenUiState>,
    onOpenWriteSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expandOemPlaybook by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("guide_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "guide_header", contentType = "header") {
            val activeHz by remember(guideState) {
                derivedStateOf { (guideState.value.telemetry?.activeRefreshRate ?: 60f).roundToInt() }
            }
            val targetShortLabel by remember(guideState) {
                derivedStateOf { guideState.value.target.shortLabel }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Setup & Mode Guide",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Non-root ADB elevation, VRR modes & OEM persistence playbook",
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

        // Interactive Readiness Checklist
        item(key = "guide_readiness_checklist", contentType = "guide_card") {
            val permissions by remember(guideState) {
                derivedStateOf { guideState.value.permissions }
            }
            val isCrossAppConnected by remember(guideState) {
                derivedStateOf { guideState.value.motionState.isCrossAppConnected }
            }
            val allCoreReady = permissions.canWriteSettings &&
                permissions.hasWriteSecureSettings &&
                permissions.hasPostNotifications
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guide_readiness_card"),
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    1.dp,
                    if (allCoreReady) MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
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
                                imageVector = Icons.Filled.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Interactive Setup Checklist",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        StatusPill(
                            text = if (allCoreReady) "READY" else "SETUP NEEDED",
                            containerColor = if (allCoreReady) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.tertiaryContainer
                            },
                            contentColor = if (allCoreReady) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            }
                        )
                    }

                    ChecklistActionRow(
                        icon = Icons.Filled.Speed,
                        title = "Modify System Settings (WRITE_SETTINGS)",
                        description = "Allows system-wide min/peak refresh rate hints on compatible devices.",
                        isReady = permissions.canWriteSettings,
                        actionLabel = "Grant",
                        onAction = onOpenWriteSettings,
                        testTag = "guide_grant_write_settings"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    ChecklistActionRow(
                        icon = Icons.Filled.WarningAmber,
                        title = "Elevated Secure Settings (ADB)",
                        description = "Unlocks Settings.Secure overrides & OEM refresh rate locks without root (see ADB steps below).",
                        isReady = permissions.hasWriteSecureSettings,
                        actionLabel = null,
                        onAction = {},
                        testTag = "guide_secure_settings_status"
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        ChecklistActionRow(
                            icon = Icons.Filled.NotificationsActive,
                            title = "Live Hz Status Notification",
                            description = "Displays the live refresh rate number badge in your status bar while the monitor runs.",
                            isReady = permissions.hasPostNotifications,
                            actionLabel = "Allow",
                            onAction = onRequestNotifications,
                            testTag = "guide_grant_notifications"
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    ChecklistActionRow(
                        icon = Icons.Filled.AccessibilityNew,
                        title = "Cross-App Motion Listener (Optional)",
                        description = "Event-driven scroll/touch detector so Motion Adaptive 90 ↔ 60 Hz steps down cleanly across any app.",
                        isReady = isCrossAppConnected,
                        actionLabel = if (isCrossAppConnected) "Configured" else "Enable",
                        onAction = onOpenAccessibilitySettings,
                        testTag = "guide_enable_accessibility"
                    )
                }
            }
        }

        // Detailed ADB Setup Guide (includes adb devices -l)
        item(key = "detailed_adb_guide", contentType = "adb_guide") {
            val hasWriteSecureSettings by remember(guideState) {
                derivedStateOf { guideState.value.permissions.hasWriteSecureSettings }
            }
            val peakHardwareHz by remember(guideState) {
                derivedStateOf { (guideState.value.telemetry?.peakHardwareHz ?: 165f).roundToInt() }
            }
            DetailedAdbGuideCard(
                hasWriteSecureSettings = hasWriteSecureSettings,
                peakHardwareHz = peakHardwareHz,
                onCommandCopied = onNotifyMessage
            )
        }

        // Refresh Rate Mode & VRR Reference Guide
        item(key = "refresh_mode_reference", contentType = "guide_card") {
            val peakHardwareHz by remember(guideState) {
                derivedStateOf { (guideState.value.telemetry?.peakHardwareHz ?: 165f).roundToInt() }
            }
            val nativeResolutionLabel by remember(guideState) {
                derivedStateOf {
                    val t = guideState.value.telemetry
                    "${t?.nativeWidth ?: 0}×${t?.nativeHeight ?: 0}"
                }
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guide_modes_reference_card"),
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
                            imageVector = Icons.Filled.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Refresh Modes & VRR Strategy",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    ModeGuideEntry(
                        icon = Icons.Filled.Bolt,
                        title = "Adaptive (ARR) — 0 to Peak Hz",
                        summary = "Best for balanced battery & smoothness on LTPO/VRR panels. Lets SurfaceFlinger and hardware VRR scale dynamically up to your panel ceiling (${peakHardwareHz} Hz)."
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ModeGuideEntry(
                        icon = Icons.Filled.Bolt,
                        title = "VRR Supported (Hardware VRR)",
                        summary = "Hardware-gated profile that selects the panel's widest native VRR Display.Mode (alternativeRefreshRates) and applies its exact hardware VRR floor and ceiling without mode-switch flicker."
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ModeGuideEntry(
                        icon = Icons.Filled.Bolt,
                        title = "Motion Adaptive (90 ↔ 60 Hz)",
                        summary = "Boosts to 90 Hz (or nearest higher VRR ceiling if panel skips 90 Hz) on interaction, and steps down to 60 Hz after your chosen idle delay."
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ModeGuideEntry(
                        icon = Icons.Filled.Speed,
                        title = "Fixed Locks (30 / 60 / 90 / 120 / 144 / 165 Hz)",
                        summary = "30 Hz and 60 Hz locks are gated by DisplayCapabilitiesScanner so only hardware-verified panel modes or VRR steps can be locked without display glitches."
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ModeGuideEntry(
                        icon = Icons.Filled.AspectRatio,
                        title = "Preserve Native Resolution",
                        summary = "Keeps mode matching strictly at native panel pixels ($nativeResolutionLabel) so high-Hz selection never silently drops screen sharpness."
                    )
                }
            }
        }

        // OEM Behavior & Persistence Playbook
        item(key = "oem_playbook", contentType = "guide_card") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guide_oem_playbook_card"),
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
                                imageVector = Icons.Filled.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "OEM & Reboot Persistence Playbook",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        TextButton(
                            onClick = { expandOemPlaybook = !expandOemPlaybook },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(if (expandOemPlaybook) "Hide" else "Show")
                            Spacer(modifier = Modifier.size(4.dp))
                            Icon(
                                imageVector = if (expandOemPlaybook) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = expandOemPlaybook) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OemNoteBox(
                                vendor = "Samsung One UI",
                                detail = "Keep 'Override Battery Saver Drift' enabled in Settings if Power Saving resets peak_refresh_rate to 60 Hz. Exclude HzPulse from Sleeping Apps."
                            )
                            OemNoteBox(
                                vendor = "Xiaomi / HyperOS / MIUI",
                                detail = "Enable both 'USB debugging' and 'USB debugging (Security settings)' before running pm grant. Set Battery Saver for HzPulse to 'No restrictions'."
                            )
                            OemNoteBox(
                                vendor = "OnePlus / Oppo / Realme",
                                detail = "Toggle 'Disable permission monitoring' in Developer Options if ADB pm grant returns SecurityException, and lock HzPulse in Recents."
                            )
                            OemNoteBox(
                                vendor = "Google Pixel & Stock Android",
                                detail = "Disable 'Smooth Display' overrides or keep ARR active; enable 'Restore After Reboot' so BOOT_COMPLETED re-applies your target Hz automatically."
                            )
                        }
                    }
                }
            }
        }

        item(key = "guide_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ChecklistActionRow(
    icon: ImageVector,
    title: String,
    description: String,
    isReady: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (isReady) Icons.Filled.CheckCircle else icon,
            contentDescription = null,
            tint = if (isReady) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (isReady) {
            StatusPill(
                text = "READY",
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        } else if (actionLabel != null) {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text(actionLabel)
            }
        } else {
            StatusPill(
                text = "ADB STEP",
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun ModeGuideEntry(
    icon: ImageVector,
    title: String,
    summary: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OemNoteBox(
    vendor: String,
    detail: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = vendor,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
