package com.example.ui.screens

import android.app.Activity
import android.os.Build
import android.view.Surface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ApiStatus
import com.example.model.DisplayModeInfo
import com.example.model.HardwareRefreshScanReport
import com.example.model.MotionAdaptivePhase
import com.example.model.MotionAdaptiveUiState
import com.example.model.PermissionStatus
import com.example.model.RefreshTarget
import com.example.model.VrrPreset
import com.example.ui.AdaptiveLayoutInfo
import com.example.ui.ControlScreenUiState
import com.example.ui.components.ApiResultRow
import com.example.ui.components.DisplayTelemetryHeroCard
import com.example.ui.components.ExperimentalVrrPanelCard
import com.example.ui.components.HeroTelemetrySlice
import com.example.ui.components.RefreshProfileCard
import com.example.ui.components.RefreshProfileTile
import com.example.ui.components.StatusPill
import com.example.ui.components.VrrControlPanelCard
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val IDLE_TIMEOUT_OPTIONS_MS = listOf(200L, 500L, 1_000L, 1_500L, 3_000L, 5_000L)
private val ADAPTIVE_TARGETS = listOf(
    RefreshTarget.ARR,
    RefreshTarget.VRR_SUPPORTED,
    RefreshTarget.EXPERIMENTAL_VRR,
    RefreshTarget.ADAPTIVE_60_90
)
private val FIXED_TARGETS = listOf(
    RefreshTarget.HZ_30,
    RefreshTarget.HZ_60,
    RefreshTarget.HZ_90,
    RefreshTarget.HZ_120,
    RefreshTarget.HZ_144,
    RefreshTarget.HZ_165
)

@Composable
fun ControlScreen(
    controlState: State<ControlScreenUiState>,
    adaptiveLayout: AdaptiveLayoutInfo = AdaptiveLayoutInfo.Default,
    onSelectTarget: (RefreshTarget, android.view.Window?, Surface?) -> Unit,
    onSelectVrrPreset: (VrrPreset, android.view.Window?, Surface?) -> Unit,
    onSelectVrrMinHz: (Float, android.view.Window?, Surface?) -> Unit,
    onSelectVrrMaxHz: (Float, android.view.Window?, Surface?) -> Unit,
    onToggleVrrTouchBoost: (Boolean, android.view.Window?, Surface?) -> Unit,
    onToggleVrrPowerBalanced: (Boolean, android.view.Window?, Surface?) -> Unit,
    onSelectExpVrrBounds: (Float, Float, android.view.Window?, Surface?) -> Unit,
    onSelectExpVrrTopHz: (Float, android.view.Window?, Surface?) -> Unit,
    onSelectExpVrrBottomHz: (Float, android.view.Window?, Surface?) -> Unit,
    onSelectExpVrrSlideStepMs: (Long) -> Unit,
    onSelectMotionIdleTimeout: (Long) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRefreshTelemetry: () -> Unit,
    onScanHardware: () -> Unit,
    onCycleTheme: () -> Unit,
    onOpenFullAdbGuide: () -> Unit,
    onOpenAutomation: () -> Unit = {},
    onPinQuickTile: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val activityWindow = (context as? Activity)?.window

    val onProfileClick = remember(activityWindow, view, onSelectTarget, haptics, controlState) {
        { target: RefreshTarget ->
            if (controlState.value.hapticFeedbackEnabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onSelectTarget(target, activityWindow, extractViewSurface(view))
        }
    }
    val onVrrPresetClick = remember(onSelectVrrPreset, activityWindow, view) {
        { preset: VrrPreset ->
            onSelectVrrPreset(preset, activityWindow, extractViewSurface(view))
        }
    }
    val onVrrMinClick = remember(onSelectVrrMinHz, activityWindow, view) {
        { hz: Float ->
            onSelectVrrMinHz(hz, activityWindow, extractViewSurface(view))
        }
    }
    val onVrrMaxClick = remember(onSelectVrrMaxHz, activityWindow, view) {
        { hz: Float ->
            onSelectVrrMaxHz(hz, activityWindow, extractViewSurface(view))
        }
    }
    val onVrrTouchBoostToggle = remember(onToggleVrrTouchBoost, activityWindow, view) {
        { enabled: Boolean ->
            onToggleVrrTouchBoost(enabled, activityWindow, extractViewSurface(view))
        }
    }
    val onVrrPowerBalancedToggle = remember(onToggleVrrPowerBalanced, activityWindow, view) {
        { enabled: Boolean ->
            onToggleVrrPowerBalanced(enabled, activityWindow, extractViewSurface(view))
        }
    }
    val onExpVrrBoundsClick = remember(onSelectExpVrrBounds, activityWindow, view) {
        { minHz: Float, maxHz: Float ->
            onSelectExpVrrBounds(minHz, maxHz, activityWindow, extractViewSurface(view))
        }
    }
    val onExpVrrTopClick = remember(onSelectExpVrrTopHz, activityWindow, view) {
        { topHz: Float ->
            onSelectExpVrrTopHz(topHz, activityWindow, extractViewSurface(view))
        }
    }
    val onExpVrrBottomClick = remember(onSelectExpVrrBottomHz, activityWindow, view) {
        { bottomHz: Float ->
            onSelectExpVrrBottomHz(bottomHz, activityWindow, extractViewSurface(view))
        }
    }

    val horizontalPadding = adaptiveLayout.horizontalPadding
    val sectionSpacing = adaptiveLayout.sectionSpacing
    val fixedProfileColumns = adaptiveLayout.fixedProfileColumns

    // Using pre-composed Column + verticalScroll instead of LazyColumn eliminates cold-composition
    // frame drops ("skipping time") across the bounded set of heterogeneous heavy cards, making
    // vertical flings pure GPU RenderNode translation with zero measure/layout churn.
    if (adaptiveLayout.useTwoPaneControl) {
        val leftScrollState = rememberScrollState()
        val rightScrollState = rememberScrollState()

        Row(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.Start
        ) {
            Column(
                modifier = Modifier
                    .weight(0.45f)
                    .fillMaxHeight()
                    .verticalScroll(leftScrollState)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(sectionSpacing)
            ) {
                ControlHeaderSection(
                    controlState = controlState,
                    onCycleTheme = onCycleTheme,
                    onRefreshTelemetry = onRefreshTelemetry
                )
                ControlHeroSection(
                    controlState = controlState,
                    isCompactWidth = adaptiveLayout.widthDp < 840
                )
                ControlAutomationBannerSection(
                    controlState = controlState,
                    onOpenAutomation = onOpenAutomation
                )
                ControlTopSecuritySection(
                    controlState = controlState,
                    onOpenSetupGuide = onOpenFullAdbGuide
                )
                ControlPermissionSection(
                    controlState = controlState,
                    onOpenWriteSettings = onOpenWriteSettings,
                    onRequestNotifications = onRequestNotifications
                )
                ControlAutomationEntrySection(
                    controlState = controlState,
                    onOpenAutomation = onOpenAutomation,
                    onPinQuickTile = onPinQuickTile
                )
                ControlDiagnosticsSection(
                    controlState = controlState,
                    onScanHardware = onScanHardware
                )
                ControlApiReportSection(controlState = controlState)
                ControlVerifiedSecuritySection(
                    controlState = controlState,
                    onOpenSetupGuide = onOpenFullAdbGuide
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            Spacer(modifier = Modifier.width(adaptiveLayout.paneGutter))

            Column(
                modifier = Modifier
                    .weight(0.55f)
                    .fillMaxHeight()
                    .verticalScroll(rightScrollState)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(sectionSpacing)
            ) {
                ControlProfilesHeaderSection(controlState = controlState)
                ControlAdaptiveProfilesSection(
                    controlState = controlState,
                    onProfileClick = onProfileClick,
                    sectionSpacing = sectionSpacing
                )
                ControlInlineTuningSection(
                    controlState = controlState,
                    onVrrPresetClick = onVrrPresetClick,
                    onVrrMinClick = onVrrMinClick,
                    onVrrMaxClick = onVrrMaxClick,
                    onVrrTouchBoostToggle = onVrrTouchBoostToggle,
                    onVrrPowerBalancedToggle = onVrrPowerBalancedToggle,
                    onExpVrrBoundsClick = onExpVrrBoundsClick,
                    onExpVrrTopClick = onExpVrrTopClick,
                    onExpVrrBottomClick = onExpVrrBottomClick,
                    onSelectExpVrrSlideStepMs = onSelectExpVrrSlideStepMs,
                    onSelectMotionIdleTimeout = onSelectMotionIdleTimeout,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings
                )
                ControlFixedProfilesSection(
                    controlState = controlState,
                    fixedProfileColumns = fixedProfileColumns,
                    onProfileClick = onProfileClick
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    } else {
        val scrollState = rememberScrollState()

        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(sectionSpacing)
        ) {
            ControlHeaderSection(
                controlState = controlState,
                onCycleTheme = onCycleTheme,
                onRefreshTelemetry = onRefreshTelemetry
            )
            ControlHeroSection(
                controlState = controlState,
                isCompactWidth = adaptiveLayout.isNarrowCoverScreen
            )
            ControlAutomationBannerSection(
                controlState = controlState,
                onOpenAutomation = onOpenAutomation
            )
            ControlTopSecuritySection(
                controlState = controlState,
                onOpenSetupGuide = onOpenFullAdbGuide
            )
            ControlPermissionSection(
                controlState = controlState,
                onOpenWriteSettings = onOpenWriteSettings,
                onRequestNotifications = onRequestNotifications
            )
            ControlProfilesHeaderSection(controlState = controlState)
            ControlAdaptiveProfilesSection(
                controlState = controlState,
                onProfileClick = onProfileClick,
                sectionSpacing = sectionSpacing
            )
            ControlInlineTuningSection(
                controlState = controlState,
                onVrrPresetClick = onVrrPresetClick,
                onVrrMinClick = onVrrMinClick,
                onVrrMaxClick = onVrrMaxClick,
                onVrrTouchBoostToggle = onVrrTouchBoostToggle,
                onVrrPowerBalancedToggle = onVrrPowerBalancedToggle,
                onExpVrrBoundsClick = onExpVrrBoundsClick,
                onExpVrrTopClick = onExpVrrTopClick,
                onExpVrrBottomClick = onExpVrrBottomClick,
                onSelectExpVrrSlideStepMs = onSelectExpVrrSlideStepMs,
                onSelectMotionIdleTimeout = onSelectMotionIdleTimeout,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings
            )
            ControlFixedProfilesSection(
                controlState = controlState,
                fixedProfileColumns = fixedProfileColumns,
                onProfileClick = onProfileClick
            )
            ControlAutomationEntrySection(
                controlState = controlState,
                onOpenAutomation = onOpenAutomation,
                onPinQuickTile = onPinQuickTile
            )
            ControlDiagnosticsSection(
                controlState = controlState,
                onScanHardware = onScanHardware
            )
            ControlApiReportSection(controlState = controlState)
            ControlVerifiedSecuritySection(
                controlState = controlState,
                onOpenSetupGuide = onOpenFullAdbGuide
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ControlHeaderSection(
    controlState: State<ControlScreenUiState>,
    onCycleTheme: () -> Unit,
    onRefreshTelemetry: () -> Unit
) {
    val displayName by remember(controlState) {
        derivedStateOf { controlState.value.telemetry?.displayName ?: "Default Display" }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "HzPulse Engine",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onCycleTheme,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("quick_theme_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Palette,
                    contentDescription = "Cycle theme (Auto, Light, Dark, AMOLED Black)",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
            IconButton(
                onClick = onRefreshTelemetry,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("refresh_telemetry_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Refresh display telemetry",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun ControlHeroSection(
    controlState: State<ControlScreenUiState>,
    isCompactWidth: Boolean
) {
    val heroState = remember(controlState) {
        derivedStateOf {
            val s = controlState.value
            HeroTelemetrySlice(
                telemetry = s.telemetry,
                selectedTarget = s.target,
                isServiceRunning = s.isServiceRunning,
                preserveNativeRes = s.preserveNativeResolution,
                vrrProfile = s.vrrControlState.profile,
                vrrMinHzOverride = s.vrrControlState.tuning.minHzOverride,
                vrrMaxHzOverride = s.vrrControlState.tuning.maxHzOverride,
                expVrrMinHz = s.experimentalVrrState.effectiveMinHz,
                expVrrMaxHz = s.experimentalVrrState.effectiveMaxHz,
                motion90CeilingHz = s.motionState.resolvedCeilingHz
            )
        }
    }
    DisplayTelemetryHeroCard(
        heroState = heroState,
        isCompactWidth = isCompactWidth
    )
}

@Composable
private fun ControlAutomationBannerSection(
    controlState: State<ControlScreenUiState>,
    onOpenAutomation: () -> Unit
) {
    val decision by remember(controlState) {
        derivedStateOf { controlState.value.automationDecision }
    }
    if (!decision.isOverrideActive) return

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_automation_override_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "${decision.source.label} Active",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = decision.reasonLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(
                onClick = onOpenAutomation,
                modifier = Modifier.testTag("banner_open_automation_button")
            ) {
                Text("Rules")
            }
        }
    }
}

@Composable
private fun ControlTopSecuritySection(
    controlState: State<ControlScreenUiState>,
    onOpenSetupGuide: () -> Unit
) {
    val hasWriteSecureSettings by remember(controlState) {
        derivedStateOf { controlState.value.permissions.hasWriteSecureSettings }
    }
    if (!hasWriteSecureSettings) {
        SecurityValidatorCard(
            hasWriteSecureSettings = false,
            onOpenSetupGuide = onOpenSetupGuide
        )
    }
}

@Composable
private fun ControlVerifiedSecuritySection(
    controlState: State<ControlScreenUiState>,
    onOpenSetupGuide: () -> Unit
) {
    val hasWriteSecureSettings by remember(controlState) {
        derivedStateOf { controlState.value.permissions.hasWriteSecureSettings }
    }
    if (hasWriteSecureSettings) {
        SecurityValidatorCard(
            hasWriteSecureSettings = true,
            onOpenSetupGuide = onOpenSetupGuide
        )
    }
}

@Composable
private fun ControlPermissionSection(
    controlState: State<ControlScreenUiState>,
    onOpenWriteSettings: () -> Unit,
    onRequestNotifications: () -> Unit
) {
    val permissions by remember(controlState) {
        derivedStateOf { controlState.value.permissions }
    }
    if (!permissions.canWriteSettings || !permissions.hasPostNotifications) {
        PermissionReadinessCard(
            permissions = permissions,
            onOpenWriteSettings = onOpenWriteSettings,
            onRequestNotifications = onRequestNotifications
        )
    }
}

@Composable
private fun ControlProfilesHeaderSection(
    controlState: State<ControlScreenUiState>
) {
    val nativeResolutionPill by remember(controlState) {
        derivedStateOf {
            val s = controlState.value
            if (s.preserveNativeResolution) {
                val t = s.telemetry
                "NATIVE ${t?.nativeWidth ?: 0}×${t?.nativeHeight ?: 0}"
            } else {
                "ANY RES"
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Refresh Rate Profiles",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(modifier = Modifier.width(8.dp))
        StatusPill(
            text = nativeResolutionPill,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@Composable
private fun ControlAdaptiveProfilesSection(
    controlState: State<ControlScreenUiState>,
    onProfileClick: (RefreshTarget) -> Unit,
    sectionSpacing: androidx.compose.ui.unit.Dp
) {
    Column(verticalArrangement = Arrangement.spacedBy(sectionSpacing)) {
        ADAPTIVE_TARGETS.forEach { target ->
            AdaptiveProfileItem(
                controlState = controlState,
                target = target,
                onProfileClick = onProfileClick
            )
        }
    }
}

@Composable
private fun AdaptiveProfileItem(
    controlState: State<ControlScreenUiState>,
    target: RefreshTarget,
    onProfileClick: (RefreshTarget) -> Unit
) {
    val isSelected by remember(controlState, target) {
        derivedStateOf { controlState.value.target == target }
    }
    val availability by remember(controlState, target) {
        derivedStateOf { controlState.value.targetAvailability[target] }
    }
    val isSupported = availability?.isHardwareSupported ?: false
    val onClick = remember(target, onProfileClick) { { onProfileClick(target) } }

    RefreshProfileCard(
        target = target,
        isSelected = isSelected,
        isHardwareSupported = isSupported,
        matchedModeId = availability?.matchedModeId,
        enabled = isSupported,
        detailBadge = availability?.detailBadge,
        onClick = onClick
    )
}

@Composable
private fun ControlInlineTuningSection(
    controlState: State<ControlScreenUiState>,
    onVrrPresetClick: (VrrPreset) -> Unit,
    onVrrMinClick: (Float) -> Unit,
    onVrrMaxClick: (Float) -> Unit,
    onVrrTouchBoostToggle: (Boolean) -> Unit,
    onVrrPowerBalancedToggle: (Boolean) -> Unit,
    onExpVrrBoundsClick: (Float, Float) -> Unit,
    onExpVrrTopClick: (Float) -> Unit,
    onExpVrrBottomClick: (Float) -> Unit,
    onSelectExpVrrSlideStepMs: (Long) -> Unit,
    onSelectMotionIdleTimeout: (Long) -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val showVrrTuningCard by remember(controlState) {
        derivedStateOf {
            val vrr = controlState.value.vrrControlState
            vrr.isVrrTargetSelected && vrr.profile.isSupported
        }
    }
    val showExperimentalVrrCard by remember(controlState) {
        derivedStateOf {
            val exp = controlState.value.experimentalVrrState
            exp.isSelected && exp.isSupportedByPanel
        }
    }
    val showMotionAdaptiveCard by remember(controlState) {
        derivedStateOf {
            controlState.value.target == RefreshTarget.ADAPTIVE_60_90 &&
                controlState.value.motionState.isSupportedByPanel
        }
    }

    if (showVrrTuningCard) {
        val vrrState by remember(controlState) {
            derivedStateOf { controlState.value.vrrControlState }
        }
        VrrControlPanelCard(
            vrrState = vrrState,
            onSelectPreset = onVrrPresetClick,
            onSelectMinHz = onVrrMinClick,
            onSelectMaxHz = onVrrMaxClick,
            onToggleTouchBoost = onVrrTouchBoostToggle,
            onTogglePowerBalanced = onVrrPowerBalancedToggle
        )
    }

    if (showExperimentalVrrCard) {
        val expState by remember(controlState) {
            derivedStateOf { controlState.value.experimentalVrrState }
        }
        ExperimentalVrrPanelCard(
            state = expState,
            onSelectBounds = onExpVrrBoundsClick,
            onSelectTopHz = onExpVrrTopClick,
            onSelectBottomHz = onExpVrrBottomClick,
            onSelectSlideStepMs = onSelectExpVrrSlideStepMs,
            onSelectIdleTimeoutMs = onSelectMotionIdleTimeout,
            onOpenAccessibilitySettings = onOpenAccessibilitySettings
        )
    }

    if (showMotionAdaptiveCard) {
        val motionState by remember(controlState) {
            derivedStateOf { controlState.value.motionState }
        }
        MotionAdaptiveInlinePanelCard(
            motionState = motionState,
            onSelectMotionIdleTimeout = onSelectMotionIdleTimeout,
            onOpenAccessibilitySettings = onOpenAccessibilitySettings
        )
    }
}

@Composable
private fun ControlFixedProfilesSection(
    controlState: State<ControlScreenUiState>,
    fixedProfileColumns: Int,
    onProfileClick: (RefreshTarget) -> Unit
) {
    val safeColumns = fixedProfileColumns.coerceAtLeast(2)
    val fixedProfileRows = remember(safeColumns) {
        FIXED_TARGETS.chunked(safeColumns)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        fixedProfileRows.forEach { rowTargets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowTargets.forEach { target ->
                    FixedProfileTileItem(
                        controlState = controlState,
                        target = target,
                        onProfileClick = onProfileClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(safeColumns - rowTargets.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FixedProfileTileItem(
    controlState: State<ControlScreenUiState>,
    target: RefreshTarget,
    onProfileClick: (RefreshTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val isSelected by remember(controlState, target) {
        derivedStateOf { controlState.value.target == target }
    }
    val availability by remember(controlState, target) {
        derivedStateOf { controlState.value.targetAvailability[target] }
    }
    val isSupported = availability?.isHardwareSupported ?: false
    val onClick = remember(target, onProfileClick) { { onProfileClick(target) } }

    RefreshProfileTile(
        target = target,
        isSelected = isSelected,
        isHardwareSupported = isSupported,
        matchedModeId = availability?.matchedModeId,
        enabled = isSupported,
        onClick = onClick,
        modifier = modifier
    )
}

@Composable
private fun ControlAutomationEntrySection(
    controlState: State<ControlScreenUiState>,
    onOpenAutomation: () -> Unit,
    onPinQuickTile: () -> Unit
) {
    val activeRuleCount by remember(controlState) {
        derivedStateOf { controlState.value.activeAutomationRuleCount }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Automation & Quick Tile",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("control_automation_suite_card"),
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
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Smart Rules & Quick Tile",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Per-app Hz profiles, Thermal Guard, Low Battery & Quick Settings Tile",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusPill(
                        text = if (activeRuleCount > 0) "$activeRuleCount ACTIVE" else "READY",
                        containerColor = if (activeRuleCount > 0) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (activeRuleCount > 0) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenAutomation,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("control_open_automation_button")
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Configure Rules", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onPinQuickTile,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("control_pin_quick_tile_button")
                    ) {
                        Icon(Icons.Filled.Widgets, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Add Tile", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlDiagnosticsSection(
    controlState: State<ControlScreenUiState>,
    onScanHardware: () -> Unit
) {
    val hardwareScanReport by remember(controlState) {
        derivedStateOf { controlState.value.hardwareScanReport }
    }
    val isScanningHardware by remember(controlState) {
        derivedStateOf { controlState.value.isScanningHardware }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Diagnostics & Hardware",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        HardwareScannerCard(
            scanReport = hardwareScanReport,
            isScanning = isScanningHardware,
            onScanHardware = onScanHardware
        )
    }
}

@Composable
private fun ControlApiReportSection(
    controlState: State<ControlScreenUiState>
) {
    val report by remember(controlState) {
        derivedStateOf { controlState.value.lastReport }
    }
    val activeReport = report ?: return
    var expandReport by remember { mutableStateOf(false) }
    val appliedCount = remember(activeReport.steps) {
        activeReport.steps.count {
            it.status == ApiStatus.APPLIED || it.status == ApiStatus.FALLBACK_APPLIED
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("api_execution_report_card"),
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Hidden API Pipeline Report",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$appliedCount/${activeReport.steps.size} channels active • ${if (activeReport.nativeResolutionPreserved) "Native Res" else "Scaled"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = { expandReport = !expandReport },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_api_report_button")
                ) {
                    Text(if (expandReport) "Hide" else "Details")
                    Spacer(modifier = Modifier.size(4.dp))
                    Icon(
                        imageVector = if (expandReport) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            AnimatedVisibility(visible = expandReport) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    activeReport.steps.forEachIndexed { idx, step ->
                        ApiResultRow(result = step)
                        if (idx < activeReport.steps.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecurityValidatorCard(
    hasWriteSecureSettings: Boolean,
    onOpenSetupGuide: () -> Unit
) {
    if (!hasWriteSecureSettings) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("security_validator_card"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
            )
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
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = "Missing WRITE_SECURE_SETTINGS alert",
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "Security Validator",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusPill(
                        text = "ACTION REQUIRED",
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                }
                Text(
                    text = "WRITE_SECURE_SETTINGS is missing. Global refresh rate overrides and OEM secure settings tables are blocked until granted via ADB.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Button(
                    onClick = onOpenSetupGuide,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("security_validator_setup_guide_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Open Setup Guide")
                }
            }
        }
    } else {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("security_validator_card"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.28f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "WRITE_SECURE_SETTINGS verified",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Column {
                        Text(
                            text = "Security Validator",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "WRITE_SECURE_SETTINGS elevated grant verified",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = onOpenSetupGuide,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("security_validator_setup_guide_button")
                ) {
                    Text("Setup Guide")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HardwareScannerCard(
    scanReport: HardwareRefreshScanReport?,
    isScanning: Boolean,
    onScanHardware: () -> Unit
) {
    var showAllModes by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hardware_scanner_card"),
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
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Monitor,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "DisplayCapabilitiesScanner",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (scanReport != null) {
                                "${scanReport.querySource} • ${scanReport.modeCount} mode(s)"
                            } else {
                                "Query WindowManager & Display.Mode capabilities"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onScanHardware,
                    enabled = !isScanning,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("scan_hardware_button")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(if (isScanning) "Scanning" else "Scan")
                }
            }

            if (scanReport != null) {
                // Dynamic list of all detected refresh rates (discrete + VRR alternatives)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scanner_detected_rates_row"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    scanReport.allSupportedRatesHz.forEach { hz ->
                        StatusPill(
                            text = "$hz Hz",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    StatusPill(
                        text = if (scanReport.arrSupported) "ARR" else if (scanReport.isVrrCapable) "VRR" else "FIXED",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                // 30 / 60 / 90 / 120 / 144 / 165 Hz Hardware Capability Matrix
                if (scanReport.standardRateSupport.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scanner_standard_tiers_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        scanReport.standardRateSupport.forEach { tier ->
                            StatusPill(
                                text = "${tier.hz}Hz ${if (tier.isSupported) "✓" else "✕"}",
                                containerColor = if (tier.isSupported) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                },
                                contentColor = if (tier.isSupported) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                },
                                modifier = Modifier.testTag(
                                    when (tier.hz) {
                                        60 -> "scanner_60hz_status"
                                        30 -> "scanner_30hz_status"
                                        else -> "scanner_tier_${tier.hz}hz"
                                    }
                                )
                            )
                        }
                    }
                }

                if (scanReport.discoveredModes.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Discovered Display.Mode List (${scanReport.discoveredModes.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (scanReport.discoveredModes.size > 3) {
                            TextButton(
                                onClick = { showAllModes = !showAllModes },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("toggle_discovered_modes_button")
                            ) {
                                Text(if (showAllModes) "Show Less" else "Show All")
                                Spacer(modifier = Modifier.size(4.dp))
                                Icon(
                                    imageVector = if (showAllModes) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    val visibleModes = remember(showAllModes, scanReport.discoveredModes) {
                        if (showAllModes) {
                            scanReport.discoveredModes
                        } else {
                            scanReport.discoveredModes.take(3)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("discovered_modes_list"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        visibleModes.forEach { mode ->
                            DiscoveredModeRow(mode = mode)
                        }
                    }
                }

                Text(
                    text = scanReport.probeSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DiscoveredModeRow(mode: DisplayModeInfo) {
    val vrrText = remember(mode.alternativeRefreshRates) {
        if (mode.alternativeRefreshRates.isNotEmpty()) {
            " • VRR ${mode.alternativeRefreshRates.joinToString("/") { "${it.roundToInt()}" }} Hz"
        } else {
            ""
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("discovered_mode_${mode.modeId}"),
        shape = RoundedCornerShape(10.dp),
        color = if (mode.isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.background.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            1.dp,
            if (mode.isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Mode #${mode.modeId} • ${mode.refreshRate.roundToInt()} Hz",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${mode.width}×${mode.height} px$vrrText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (mode.isNativeResolution) {
                    StatusPill(
                        text = "NATIVE",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (mode.isActive) {
                    StatusPill(
                        text = "ACTIVE",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionReadinessCard(
    permissions: PermissionStatus,
    onOpenWriteSettings: () -> Unit,
    onRequestNotifications: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("permission_readiness_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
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
                    imageVector = Icons.Filled.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    text = "Non-Root System Permissions",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = "Grant system settings access so HzPulse can write refresh rate tables globally without root.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!permissions.canWriteSettings) {
                    Button(
                        onClick = onOpenWriteSettings,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("grant_write_settings_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        )
                    ) {
                        Text("Allow System Write", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!permissions.hasPostNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(
                        onClick = onRequestNotifications,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("grant_notifications_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Notifications", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionAdaptiveInlinePanelCard(
    motionState: MotionAdaptiveUiState,
    onSelectMotionIdleTimeout: (Long) -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("motion_adaptive_card"),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Motion Adaptive Tuning (60 ↔ 90 Hz)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Zero-polling idle timer switches 60–90 Hz using native VRR timing",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(
                    text = motionState.phase.label,
                    containerColor = if (motionState.phase == MotionAdaptivePhase.MOTION_90) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (motionState.phase == MotionAdaptivePhase.MOTION_90) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.testTag("motion_adaptive_phase_pill")
                )
            }

            var sliderSeconds by remember(motionState.idleTimeoutMs) {
                mutableFloatStateOf(
                    MotionAdaptiveUiState.normalizeIdleTimeoutMs(motionState.idleTimeoutMs) / 1_000f
                )
            }
            val previewTimeoutMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                (sliderSeconds * 1_000f).roundToLong()
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Idle step-down delay",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = {
                                val nextMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                                    previewTimeoutMs - MotionAdaptiveUiState.IDLE_TIMEOUT_STEP_MS
                                )
                                sliderSeconds = nextMs / 1_000f
                                onSelectMotionIdleTimeout(nextMs)
                            },
                            enabled = previewTimeoutMs > MotionAdaptiveUiState.MIN_IDLE_TIMEOUT_MS,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("idle_timeout_decrement")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = "Decrease idle step-down by 0.1 seconds",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        StatusPill(
                            text = MotionAdaptiveUiState.formatIdleTimeout(previewTimeoutMs),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.testTag("idle_timeout_value_pill")
                        )
                        IconButton(
                            onClick = {
                                val nextMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                                    previewTimeoutMs + MotionAdaptiveUiState.IDLE_TIMEOUT_STEP_MS
                                )
                                sliderSeconds = nextMs / 1_000f
                                onSelectMotionIdleTimeout(nextMs)
                            },
                            enabled = previewTimeoutMs < MotionAdaptiveUiState.MAX_IDLE_TIMEOUT_MS,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("idle_timeout_increment")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Increase idle step-down by 0.1 seconds",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Slider(
                    value = sliderSeconds,
                    onValueChange = { rawSeconds ->
                        val normalizedMs = MotionAdaptiveUiState.normalizeIdleTimeoutMs(
                            (rawSeconds * 1_000f).roundToLong()
                        )
                        sliderSeconds = normalizedMs / 1_000f
                    },
                    onValueChangeFinished = {
                        onSelectMotionIdleTimeout(previewTimeoutMs)
                    },
                    valueRange = 0.2f..5.0f,
                    steps = 47,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("idle_timeout_slider")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "0.2s (Instant)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "0.1s custom steps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "5.0s (Relaxed)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IDLE_TIMEOUT_OPTIONS_MS.forEach { timeoutMs ->
                    val label = MotionAdaptiveUiState.formatIdleTimeout(timeoutMs)
                    val onSelectTimeout = remember(timeoutMs, onSelectMotionIdleTimeout) {
                        {
                            sliderSeconds = timeoutMs / 1_000f
                            onSelectMotionIdleTimeout(timeoutMs)
                        }
                    }
                    FilterChip(
                        selected = previewTimeoutMs == timeoutMs,
                        onClick = onSelectTimeout,
                        label = { Text(label) },
                        modifier = Modifier.testTag("idle_timeout_$timeoutMs")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "App Scope",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StatusPill(
                    text = if (motionState.isCrossAppConnected) "CROSS-APP TIMER" else "IN-APP + NATIVE VRR",
                    containerColor = if (motionState.isCrossAppConnected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (motionState.isCrossAppConnected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("motion_scope_pill")
                )
            }

            Text(
                text = if (motionState.isCrossAppConnected) {
                    "Cross-App Motion Listener active — scrolling in any app wakes high refresh before idle step-down."
                } else {
                    "In other apps, native VRR keeps high refresh unlocked so scrolling never locks at 60 Hz. Enable the optional zero-polling listener for cross-app 60 Hz idle step-down."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!motionState.isPanelTrue90HzSupported) {
                Text(
                    text = "Panel has no native 90 Hz mode — Motion phase uses ${motionState.resolvedCeilingHz} Hz VRR ceiling so the OS won't clamp to 60 Hz.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!motionState.isCrossAppConnected) {
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("enable_cross_app_motion_button")
                ) {
                    Text("Enable Cross-App Idle Timer")
                }
            }
        }
    }
}

private val cachedGetViewRootImplMethod by lazy {
    runCatching {
        android.view.View::class.java.getMethod("getViewRootImpl").apply { isAccessible = true }
    }.getOrNull()
}

@Volatile
private var cachedSurfaceField: java.lang.reflect.Field? = null

@Volatile
private var surfaceFieldLookupAttempted = false

private fun extractViewSurface(view: android.view.View): Surface? = runCatching {
    val root = cachedGetViewRootImplMethod?.invoke(view) ?: return@runCatching null
    val field = cachedSurfaceField ?: if (!surfaceFieldLookupAttempted) {
        surfaceFieldLookupAttempted = true
        runCatching {
            root::class.java.getDeclaredField("mSurface").apply { isAccessible = true }
        }.getOrNull().also { cachedSurfaceField = it }
    } else {
        null
    }
    field?.get(root) as? Surface
}.getOrNull()
