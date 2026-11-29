package com.example

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.MotionAdaptiveUiState
import com.example.service.DisplayMonitorService
import com.example.service.HzPulseTileService
import com.example.ui.AdaptiveLayoutInfo
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.screens.AutomationScreen
import com.example.ui.screens.ControlScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SystemHealthScreen
import com.example.ui.screens.TrendsScreen
import com.example.ui.theme.HzPulseTheme
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    @Volatile
    private var lastPointerTouchSignalMs = 0L

    override fun onUserInteraction() {
        super.onUserInteraction()
        // Deduplicate with Compose pointerInput(PointerEventPass.Initial) during active touch scrolls
        val now = SystemClock.elapsedRealtime()
        if (now - lastPointerTouchSignalMs >= 180L) {
            viewModel.onUserMotionDetected(window = window)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Re-probe panel modes & native resolution seamlessly on screen rotation or foldable fold/unfold
        viewModel.refreshTelemetry(debounceMs = 150L, lightweight = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent?.action == TileService.ACTION_QS_TILE_PREFERENCES) {
            viewModel.openAutomationScreen()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleLaunchIntent(intent)
        }
        setContent {
            val themeConfig by viewModel.themeConfig.collectAsStateWithLifecycle()
            val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
            val showAutomationScreen by viewModel.showAutomationScreen.collectAsStateWithLifecycle()
            val isMotionAdaptiveEnabled by viewModel.isMotionAdaptiveEnabled.collectAsStateWithLifecycle()
            val motionIdleTimeoutMs by viewModel.motionIdleTimeoutMs.collectAsStateWithLifecycle()
            val activeAutomationDecision by DisplayMonitorService.activeAutomationDecision.collectAsStateWithLifecycle()
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(activeAutomationDecision.source, activeAutomationDecision.effectiveTarget) {
                viewModel.syncWindowWithAutomationDecision(activeAutomationDecision, window)
            }

            StatusBannerEffect(
                statusBannerFlow = viewModel.statusBannerMessage,
                snackbarHostState = snackbarHostState,
                onClearBanner = viewModel::clearBanner
            )

            val notificationLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                viewModel.refreshTelemetry()
            }

            val exportTxtLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("text/plain")
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.exportLogsToTxtUri(uri)
                }
            }

            val exportSettingsLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.CreateDocument("application/json")
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.exportSettingsBackupToUri(uri)
                }
            }

            val importSettingsLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    viewModel.importSettingsBackupFromUri(uri, window = window)
                }
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            viewModel.refreshTelemetry()
                            viewModel.refreshLivePowerContext()
                            viewModel.onAppForegroundChanged(true, window = window)
                        }
                        Lifecycle.Event.ON_PAUSE -> {
                            viewModel.onAppForegroundChanged(false, window = window)
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            BackHandler(enabled = !showAutomationScreen && selectedTab != AppTab.CONTROL) {
                viewModel.selectTab(AppTab.CONTROL)
            }

            val openWriteSettings = remember(context) {
                {
                    val manageIntent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        context.startActivity(manageIntent)
                    }.onFailure {
                        val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${context.packageName}")
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching {
                            context.startActivity(fallbackIntent)
                        }.onFailure { err ->
                            viewModel.notifyMessage("Unable to open system settings: ${err.localizedMessage ?: "Unsupported"}")
                        }
                    }
                    Unit
                }
            }

            val requestNotifications = remember(notificationLauncher) {
                {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            val openSetupGuide = remember(viewModel) { { viewModel.openSetupGuide() } }
            val openAutomation = remember(viewModel) { { viewModel.openAutomationScreen() } }
            val pinQuickTile = remember(context, viewModel) {
                {
                    HzPulseTileService.requestPinTile(context) { feedback ->
                        viewModel.notifyMessage(feedback)
                    }
                }
            }
            val launchTxtExport = remember(exportTxtLauncher, viewModel) {
                { exportTxtLauncher.launch(viewModel.suggestedExportFileName()) }
            }
            val launchSettingsExport = remember(exportSettingsLauncher, viewModel) {
                { exportSettingsLauncher.launch(viewModel.suggestedSettingsBackupFileName()) }
            }
            val launchSettingsImport = remember(importSettingsLauncher) {
                { importSettingsLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
            }
            val resetAllSettings = remember(viewModel, window) {
                { viewModel.resetSettingsToDefaults(window = window) }
            }
            val openAccessibilitySettings = remember(context) {
                {
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        context.startActivity(intent)
                    }.onFailure { err ->
                        viewModel.notifyMessage("Unable to open Accessibility settings: ${err.localizedMessage ?: "Unsupported"}")
                    }
                    Unit
                }
            }

            HzPulseTheme(
                themePreference = themeConfig.preference,
                useDynamicColor = themeConfig.useDynamicColor
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (isMotionAdaptiveEnabled) {
                                Modifier.pointerInput(window, motionIdleTimeoutMs) {
                                    var lastPointerSignalMs = 0L
                                    val pointerThrottleMs = MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(
                                        idleTimeoutMs = motionIdleTimeoutMs,
                                        maxThrottleMs = 650L
                                    )
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                            val now = SystemClock.elapsedRealtime()
                                            lastPointerTouchSignalMs = now
                                            if (now - lastPointerSignalMs >= pointerThrottleMs) {
                                                lastPointerSignalMs = now
                                                viewModel.onUserMotionDetected(window = window)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    val containerWidthDp = maxWidth.value.roundToInt()
                    val containerHeightDp = maxHeight.value.roundToInt()
                    val adaptiveLayout = remember(containerWidthDp, containerHeightDp) {
                        AdaptiveLayoutInfo.fromDimensions(containerWidthDp, containerHeightDp)
                    }

                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = WindowInsets.safeDrawing,
                        containerColor = MaterialTheme.colorScheme.background,
                        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                        bottomBar = {
                            if (!adaptiveLayout.useNavRail) {
                                HzPulseBottomBar(
                                    selectedTab = selectedTab,
                                    onSelectTab = viewModel::selectTab
                                )
                            }
                        }
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (adaptiveLayout.useNavRail) {
                                HzPulseNavRail(
                                    selectedTab = selectedTab,
                                    isCompactHeight = adaptiveLayout.isCompactHeight,
                                    onSelectTab = viewModel::selectTab
                                )
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                val singlePaneModifier = Modifier.widthIn(max = adaptiveLayout.singlePaneMaxWidth)
                                val controlModifier = Modifier.widthIn(
                                    max = if (adaptiveLayout.useTwoPaneControl) {
                                        adaptiveLayout.twoPaneMaxWidth
                                    } else {
                                        adaptiveLayout.singlePaneMaxWidth
                                    }
                                )
                                AnimatedContent(
                                    targetState = if (showAutomationScreen) null else selectedTab,
                                    transitionSpec = {
                                        fadeIn(animationSpec = tween(140)) togetherWith
                                            fadeOut(animationSpec = tween(110))
                                    },
                                    label = "main_tab_transition"
                                ) { activeTab ->
                                    when (activeTab) {
                                        null -> {
                                            val automationState = viewModel.automationScreenState.collectAsStateWithLifecycle()
                                            val refreshInstalledApps = remember(viewModel) {
                                                { viewModel.loadInstalledAppsIfNeeded(force = true) }
                                            }
                                            AutomationScreen(
                                                automationState = automationState,
                                                onBack = viewModel::closeAutomationScreen,
                                                onPinQuickTile = pinQuickTile,
                                                onToggleQuickTileTarget = viewModel::toggleQuickTileTarget,
                                                onSetThermalGuard = viewModel::setThermalGuardRule,
                                                onSetLowBatteryRule = viewModel::setLowBatteryRule,
                                                onSetChargingBoost = viewModel::setChargingBoostRule,
                                                onSetNightSchedule = viewModel::setNightScheduleRule,
                                                onSetPerAppEnabled = viewModel::setPerAppRulesEnabled,
                                                onUpsertPerAppRule = viewModel::upsertPerAppRule,
                                                onRemovePerAppRule = viewModel::removePerAppRule,
                                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                                onRefreshInstalledApps = refreshInstalledApps,
                                                modifier = singlePaneModifier
                                            )
                                        }
                                        AppTab.CONTROL -> {
                                            val controlState = viewModel.controlScreenState.collectAsStateWithLifecycle()
                                            ControlScreen(
                                                controlState = controlState,
                                                adaptiveLayout = adaptiveLayout,
                                                onSelectTarget = viewModel::applyTarget,
                                                onSelectVrrPreset = viewModel::selectVrrPreset,
                                                onSelectVrrMinHz = viewModel::setVrrMinHzOverride,
                                                onSelectVrrMaxHz = viewModel::setVrrMaxHzOverride,
                                                onToggleVrrTouchBoost = viewModel::setVrrTouchBoostEnabled,
                                                onToggleVrrPowerBalanced = viewModel::setVrrPowerBalanced,
                                                onSelectExpVrrBounds = viewModel::setExperimentalVrrBounds,
                                                onSelectExpVrrTopHz = viewModel::setExperimentalVrrTopHz,
                                                onSelectExpVrrBottomHz = viewModel::setExperimentalVrrBottomHz,
                                                onSelectExpVrrSlideStepMs = viewModel::setExperimentalVrrSlideStepMs,
                                                onSelectMotionIdleTimeout = viewModel::setMotionIdleTimeoutMs,
                                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                                onOpenWriteSettings = openWriteSettings,
                                                onRequestNotifications = requestNotifications,
                                                onRefreshTelemetry = viewModel::refreshTelemetry,
                                                onScanHardware = viewModel::scanHardwareRefreshSupport,
                                                onOpenFullAdbGuide = openSetupGuide,
                                                onOpenAutomation = openAutomation,
                                                onPinQuickTile = pinQuickTile,
                                                onCycleTheme = viewModel::cycleThemePreference,
                                                modifier = controlModifier
                                            )
                                        }
                                        AppTab.TRENDS -> {
                                            val trendsState = viewModel.trendsScreenState.collectAsStateWithLifecycle()
                                            TrendsScreen(
                                                trendsState = trendsState,
                                                onSelectWindow = viewModel::selectTrendWindow,
                                                onCaptureSample = viewModel::captureTrendSample,
                                                onClearHistory = viewModel::clearTrendHistory,
                                                modifier = singlePaneModifier
                                            )
                                        }
                                        AppTab.SETTINGS -> {
                                            val monitorState = viewModel.monitorScreenState.collectAsStateWithLifecycle()
                                            SettingsScreen(
                                                monitorState = monitorState,
                                                onToggleService = viewModel::setServiceEnabled,
                                                onToggleLiveHzNotificationIcon = viewModel::setLiveHzNotificationIcon,
                                                onToggleHapticFeedback = viewModel::setHapticFeedbackEnabled,
                                                onToggleRestoreOnBoot = viewModel::setRestoreOnBoot,
                                                onToggleReapplyOnDisplayChange = viewModel::setReapplyOnDisplayChange,
                                                onToggleReapplyOnPowerSave = viewModel::setReapplyOnPowerSaveChange,
                                                onTogglePreserveNativeRes = viewModel::setPreserveNativeResolution,
                                                onSelectTheme = viewModel::setThemePreference,
                                                onToggleDynamicColor = viewModel::setUseDynamicColor,
                                                onToggleFrameTiming = viewModel::setFrameTimingEnabled,
                                                onExportSettingsBackup = launchSettingsExport,
                                                onImportSettingsBackup = launchSettingsImport,
                                                onResetToDefaults = resetAllSettings,
                                                onOpenGuide = openSetupGuide,
                                                onOpenWriteSettings = openWriteSettings,
                                                onNotifyMessage = viewModel::notifyMessage,
                                                modifier = singlePaneModifier
                                            )
                                        }
                                        AppTab.GUIDE -> {
                                            val guideState = viewModel.guideScreenState.collectAsStateWithLifecycle()
                                            GuideScreen(
                                                guideState = guideState,
                                                onOpenWriteSettings = openWriteSettings,
                                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                                onRequestNotifications = requestNotifications,
                                                onNotifyMessage = viewModel::notifyMessage,
                                                modifier = singlePaneModifier
                                            )
                                        }
                                        AppTab.LOGS -> {
                                            val healthState = viewModel.systemHealthState.collectAsStateWithLifecycle()
                                            SystemHealthScreen(
                                                healthState = healthState,
                                                onExportText = viewModel::buildExportText,
                                                onExportTxtFile = launchTxtExport,
                                                onShareLogs = viewModel::shareLogs,
                                                onClearLogs = viewModel::clearLogs,
                                                onRunSelfTest = viewModel::triggerDiagnosticSelfTest,
                                                onOpenSetupGuide = openSetupGuide,
                                                onNotifyMessage = viewModel::notifyMessage,
                                                modifier = singlePaneModifier
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBannerEffect(
    statusBannerFlow: StateFlow<String?>,
    snackbarHostState: SnackbarHostState,
    onClearBanner: () -> Unit
) {
    val statusBannerMessage by statusBannerFlow.collectAsStateWithLifecycle()
    LaunchedEffect(statusBannerMessage) {
        val msg = statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearBanner()
        }
    }
}

@Composable
private fun HzPulseBottomBar(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            AppTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                val onClick = remember(tab, onSelectTab) { { onSelectTab(tab) } }
                NavigationBarItem(
                    selected = selected,
                    onClick = onClick,
                    icon = { TabIcon(tab = tab, selected = selected) },
                    label = {
                        Text(
                            text = tabLabel(tab),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun HzPulseNavRail(
    selectedTab: AppTab,
    isCompactHeight: Boolean,
    onSelectTab: (AppTab) -> Unit
) {
    val railScrollState = rememberScrollState()
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        windowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(railScrollState)
                .padding(vertical = if (isCompactHeight) 4.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 2.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AppTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                val onClick = remember(tab, onSelectTab) { { onSelectTab(tab) } }
                NavigationRailItem(
                    selected = selected,
                    onClick = onClick,
                    alwaysShowLabel = !isCompactHeight,
                    icon = { TabIcon(tab = tab, selected = selected) },
                    label = {
                        Text(
                            text = tabLabel(tab),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun TabIcon(tab: AppTab, selected: Boolean) {
    val icon = when (tab) {
        AppTab.CONTROL -> if (selected) Icons.Filled.Speed else Icons.Outlined.Speed
        AppTab.TRENDS -> if (selected) Icons.Filled.ShowChart else Icons.Outlined.ShowChart
        AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
        AppTab.GUIDE -> if (selected) Icons.Filled.MenuBook else Icons.Outlined.MenuBook
        AppTab.LOGS -> if (selected) Icons.Filled.MonitorHeart else Icons.Outlined.MonitorHeart
    }
    Icon(imageVector = icon, contentDescription = tabLabel(tab))
}

@Composable
private fun tabLabel(tab: AppTab): String = when (tab) {
    AppTab.CONTROL -> stringResource(R.string.nav_control)
    AppTab.TRENDS -> stringResource(R.string.nav_trends)
    AppTab.SETTINGS -> stringResource(R.string.nav_settings)
    AppTab.GUIDE -> stringResource(R.string.nav_guide)
    AppTab.LOGS -> stringResource(R.string.nav_logs)
}
