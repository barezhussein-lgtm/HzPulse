package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.BuildConfig

@Composable
fun DetailedAdbGuideCard(
    hasWriteSecureSettings: Boolean,
    peakHardwareHz: Int,
    onCommandCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pkg = BuildConfig.APPLICATION_ID
    val clipboard = LocalClipboardManager.current

    var showDiagnostics by remember { mutableStateOf(false) }
    var showOemTips by remember { mutableStateOf(false) }

    val grantSecureCmd = remember(pkg) { "adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS" }
    val whitelistCmd = remember(pkg) { "adb shell dumpsys deviceidle whitelist +$pkg" }
    val verifyDevicesCmd = "adb devices -l"
    val pairWirelessCmd = "adb pair <IP>:<PAIR_PORT>"
    val arrCmd = remember(peakHardwareHz) {
        "adb shell settings put secure min_refresh_rate 0 && adb shell settings put secure peak_refresh_rate $peakHardwareHz"
    }
    val adaptive6090Cmd = "adb shell settings put secure min_refresh_rate 60 && adb shell settings put secure peak_refresh_rate 90"
    val lock120Cmd = "adb shell settings put secure min_refresh_rate 120 && adb shell settings put secure peak_refresh_rate 120"
    val inspectDisplayCmd = "adb shell dumpsys display | grep -E \"mActiveMode|mBaseDisplayInfo\""
    val revokeCmd = remember(pkg) { "adb shell pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS" }

    fun copyCommand(label: String, command: String) {
        clipboard.setText(AnnotatedString(command))
        onCommandCopied("Copied $label")
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("detailed_adb_guide_card"),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Setup Guide: Grant WRITE_SECURE_SETTINGS",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPill(
                    text = if (hasWriteSecureSettings) "ELEVATED" else "NO ROOT NEEDED",
                    containerColor = if (hasWriteSecureSettings) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (hasWriteSecureSettings) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }

            Text(
                text = "Run these one-time ADB commands from a PC (or Wireless Debugging / Shizuku) to unlock secure system refresh rate tables without root access. Permissions survive device reboots.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Step 1
            AdbGuideStep(
                stepNumber = "1",
                icon = Icons.Outlined.DeveloperMode,
                title = "Enable Developer Options & Debugging",
                description = "Go to Settings → About phone and tap Build number 7 times. Then open Settings → System → Developer options and turn on USB debugging (or Wireless debugging on Android 11+)."
            )

            // Step 2
            AdbGuideStep(
                stepNumber = "2",
                icon = Icons.Outlined.Laptop,
                title = "Connect Device via USB or Wireless ADB",
                description = "Install Android Platform Tools on your computer, plug in via USB (or pair wirelessly), and accept the 'Allow USB debugging' RSA prompt on your phone."
            )

            AdbCommandBox(
                label = "Verify ADB connection",
                command = verifyDevicesCmd,
                testTag = "copy_adb_devices_cmd",
                onCopy = { copyCommand("adb devices -l", verifyDevicesCmd) }
            )

            AdbCommandBox(
                label = "Optional: Wireless Debugging pair (Android 11+)",
                command = pairWirelessCmd,
                testTag = "copy_adb_pair_cmd",
                onCopy = { copyCommand("wireless pair command", pairWirelessCmd) }
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Step 3
            AdbGuideStep(
                stepNumber = "3",
                icon = Icons.Outlined.Tune,
                title = "Grant Non-Root System Permissions",
                description = "Run the primary grant command below. Once granted, HzPulse can write Settings.Secure and override OEM refresh locks globally."
            )

            AdbCommandBox(
                label = "Primary: Grant WRITE_SECURE_SETTINGS",
                command = grantSecureCmd,
                isDone = hasWriteSecureSettings,
                testTag = "copy_adb_grant_cmd",
                onCopy = { copyCommand("WRITE_SECURE_SETTINGS grant", grantSecureCmd) }
            )

            AdbCommandBox(
                label = "Recommended: Prevent OS from killing Display Monitor",
                command = whitelistCmd,
                testTag = "copy_adb_whitelist_cmd",
                onCopy = { copyCommand("battery whitelist command", whitelistCmd) }
            )

            // Expandable Direct Shell & Verification Commands
            Surface(
                onClick = { showDiagnostics = !showDiagnostics },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("toggle_adb_diagnostics_section")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Direct Shell Overrides & Mode Inspection",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = if (showDiagnostics) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (showDiagnostics) "Collapse shell diagnostics" else "Expand shell diagnostics",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = showDiagnostics) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdbCommandBox(
                        label = "Inspect active Display Mode & preferredModeId",
                        command = inspectDisplayCmd,
                        testTag = "copy_adb_inspect_cmd",
                        onCopy = { copyCommand("display inspect command", inspectDisplayCmd) }
                    )
                    AdbCommandBox(
                        label = "Force Adaptive (ARR: 0 - $peakHardwareHz Hz) via shell",
                        command = arrCmd,
                        testTag = "copy_adb_arr_cmd",
                        onCopy = { copyCommand("ARR shell command", arrCmd) }
                    )
                    AdbCommandBox(
                        label = "Force 90–60 Hz Motion-Adaptive range via shell",
                        command = adaptive6090Cmd,
                        testTag = "copy_adb_60_90_cmd",
                        onCopy = { copyCommand("90-60 Hz shell command", adaptive6090Cmd) }
                    )
                    AdbCommandBox(
                        label = "Force Fixed 120 Hz lock via shell",
                        command = lock120Cmd,
                        testTag = "copy_adb_120hz_cmd",
                        onCopy = { copyCommand("120 Hz lock command", lock120Cmd) }
                    )
                    AdbCommandBox(
                        label = "Revoke elevated permission anytime",
                        command = revokeCmd,
                        testTag = "copy_adb_revoke_cmd",
                        onCopy = { copyCommand("revoke permission command", revokeCmd) }
                    )
                }
            }

            // Expandable OEM Troubleshooting Tips
            Surface(
                onClick = { showOemTips = !showOemTips },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("toggle_adb_oem_tips_section")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "OEM Troubleshooting (Xiaomi / ColorOS / Samsung)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Icon(
                        imageVector = if (showOemTips) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (showOemTips) "Collapse OEM tips" else "Expand OEM tips",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = showOemTips) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "• Xiaomi / HyperOS / MIUI: Also enable 'USB debugging (Security settings)' in Developer options if pm grant throws SecurityException.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• Oppo / Realme / OnePlus: Enable 'Disable permission monitoring' near the bottom of Developer options before running pm grant.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• Samsung / Pixel: Keep 'Modify system settings' enabled and disable Adaptive Battery restrictions for HzPulse so the Boot Receiver and Monitor Service stay active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AdbGuideStep(
    stepNumber: String,
    icon: ImageVector,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(34.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = stepNumber,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun AdbCommandBox(
    label: String,
    command: String,
    onCopy: () -> Unit,
    testTag: String,
    isDone: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (isDone) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Permission already granted",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "GRANTED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = command,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(testTag)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copy $label",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
