package com.example.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.HzPulseApplication
import com.example.MainActivity
import com.example.R
import com.example.data.PreferencesRepository
import com.example.display.AutomationPolicyEngine
import com.example.display.HiddenDisplayApiBridge
import com.example.display.TelemetryHistoryRepository
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.AppPreferences
import com.example.model.AutomationDecision
import com.example.model.DevicePowerContext
import com.example.model.DisplayTelemetry
import com.example.model.ExperimentalVrrPhase
import com.example.model.ExperimentalVrrUiState
import com.example.model.MotionAdaptivePhase
import com.example.model.RefreshTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

class DisplayMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefsRepo: PreferencesRepository
    private lateinit var apiBridge: HiddenDisplayApiBridge
    private lateinit var telemetryHistoryRepo: TelemetryHistoryRepository
    private lateinit var batteryThermalMonitor: BatteryThermalMonitor
    private var displayManager: DisplayManager? = null
    private var powerManager: PowerManager? = null
    private var notificationManager: NotificationManager? = null
    private var debounceJob: Job? = null
    private var motionIdleJob: Job? = null
    private var screenReceiverRegistered = false
    private var batteryReceiverRegistered = false
    private var lastAutoApplyElapsedMs = 0L
    private var lastMarkedAutoApplyElapsedMs = 0L
    private var lastFullSettingsAuditElapsedMs = 0L
    private var lastTileUpdateElapsedMs = 0L
    private var lastPulseHandledMs = 0L
    private var lastNotificationContentKey: String? = null
    private var lastBuiltNotification: Notification? = null
    private val openPendingIntent: PendingIntent by lazy {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    private val stopPendingIntent: PendingIntent by lazy {
        val stopIntent = Intent(this, DisplayMonitorService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    private val reapplyPendingIntent: PendingIntent by lazy {
        val reapplyIntent = Intent(this, DisplayMonitorService::class.java).apply {
            action = ACTION_REAPPLY_NOW
        }
        PendingIntent.getService(
            this,
            2,
            reapplyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
    private val rateIconCache = object : LinkedHashMap<Int, IconCompat>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, IconCompat>?): Boolean =
            size > MAX_CACHED_RATE_ICONS
    }
    private val rateBadgeTypeface: Typeface by lazy {
        Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val rateBadgePaint: Paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
            typeface = rateBadgeTypeface
        }
    }
    @Volatile
    private var latestPrefsCache: AppPreferences? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            scheduleDisplayReapply("Display #$displayId added", forceBypassCooldown = true)
        }

        override fun onDisplayRemoved(displayId: Int) {
            scheduleDisplayReapply("Display #$displayId removed")
        }

        override fun onDisplayChanged(displayId: Int) {
            scheduleDisplayReapply("Display #$displayId state changed")
        }
    }

    private val batteryChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
                batteryThermalMonitor.onBatteryBroadcast(intent, reason = "BatteryThermalUpdate", immediate = false)
            }
        }
    }

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    registerBatteryReceiverIfInteractive()
                    batteryThermalMonitor.onScreenInteractiveChanged(true)
                    onWakeOrUnlockEvent(intent.action ?: "ScreenActive")
                }
                Intent.ACTION_SCREEN_OFF -> {
                    motionIdleJob?.cancel()
                    unregisterBatteryReceiver()
                    batteryThermalMonitor.onScreenInteractiveChanged(false)
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    scheduleAutomationEvaluation("PowerSaveToggled", immediate = true)
                    scheduleDisplayReapply("Power save mode toggled", forceBypassCooldown = true)
                }
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                    scheduleAutomationEvaluation("ClockChanged", immediate = true)
                }
                Intent.ACTION_BATTERY_LOW, Intent.ACTION_BATTERY_OKAY -> {
                    batteryThermalMonitor.refreshFromStickyBroadcast(
                        reason = intent.action ?: "BatteryThresholdBroadcast",
                        immediate = true
                    )
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    batteryThermalMonitor.onPowerConnectionBroadcast(
                        isConnected = true,
                        reason = "PowerConnected"
                    )
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    batteryThermalMonitor.onPowerConnectionBroadcast(
                        isConnected = false,
                        reason = "PowerDisconnected"
                    )
                }
            }
        }
    }

    private var automationEvalJob: Job? = null
    private var isImmediateEvalPending: Boolean = false
    private var lastAppliedEffectiveTarget: RefreshTarget? = null
    private var cachedAvailability: Map<RefreshTarget, com.example.model.TargetAvailability> = emptyMap()
    private var cachedAvailabilityKey: String? = null
    private var cachedAvailabilityModes: List<com.example.model.DisplayModeInfo> = emptyList()

    private fun registerBatteryReceiverIfInteractive() {
        if (batteryReceiverRegistered || powerManager?.isInteractive == false) return
        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryChangedReceiver, batteryFilter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(batteryChangedReceiver, batteryFilter)
        }
        batteryReceiverRegistered = true
    }

    private fun unregisterBatteryReceiver() {
        if (!batteryReceiverRegistered) return
        runCatching { unregisterReceiver(batteryChangedReceiver) }
        batteryReceiverRegistered = false
    }

    override fun onCreate() {
        super.onCreate()
        prefsRepo = PreferencesRepository.getInstance(applicationContext)
        latestPrefsCache = prefsRepo.currentSnapshot
        apiBridge = HiddenDisplayApiBridge(applicationContext)
        telemetryHistoryRepo = TelemetryHistoryRepository.getInstance(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        batteryThermalMonitor = BatteryThermalMonitor(applicationContext) { updatedContext, reason, immediate ->
            if (_powerContext.value != updatedContext) {
                _powerContext.value = updatedContext
            }
            if (powerManager?.isInteractive != false || immediate) {
                scheduleAutomationEvaluation(reason, immediate = immediate)
            }
        }

        displayManager?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(systemStateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(systemStateReceiver, filter)
        }
        screenReceiverRegistered = true
        registerBatteryReceiverIfInteractive()
        batteryThermalMonitor.start()

        activeInstance = this
        _isRunning.value = true
        serviceScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                val prev = latestPrefsCache
                latestPrefsCache = prefs
                activeMotionIdleTimeoutMs = prefs.motionIdleTimeoutMs
                isPerAppRulesActive = prefs.serviceEnabled &&
                    prefs.automation.perAppRulesEnabled &&
                    prefs.automation.perAppRules.isNotEmpty()
                val activeOverride = _activeAutomationDecision.value
                val effectiveMotionEnabled = if (activeOverride.isOverrideActive) {
                    activeOverride.effectiveTarget.isMotionDriven
                } else {
                    prefs.motionAdaptiveEnabled || prefs.target.isMotionDriven
                }
                isMotionAdaptiveActive = prefs.serviceEnabled && effectiveMotionEnabled

                if (prev != null) {
                    val newAvailKey = availabilityCacheKeyFor(prefs)
                    if (cachedAvailabilityKey != newAvailKey) {
                        cachedAvailability = emptyMap()
                        cachedAvailabilityKey = null
                    }
                    if (prev.liveHzNotificationIcon != prefs.liveHzNotificationIcon) {
                        val effectivePrefs = effectivePrefsFromDecision(prefs, _activeAutomationDecision.value)
                        val lightTel = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                        notifyIfChanged(effectivePrefs, lightTel)
                    }
                    val policyInputsChanged = prev.automation != prefs.automation ||
                        prev.target != prefs.target ||
                        prev.motionAdaptiveEnabled != prefs.motionAdaptiveEnabled ||
                        prev.preserveNativeResolution != prefs.preserveNativeResolution
                    if (policyInputsChanged) {
                        scheduleAutomationEvaluation("AutomationPrefsUpdated", immediate = true)
                    }
                }
            }
        }
        serviceScope.launch {
            MotionAccessibilityService.isConnected.collect { connected ->
                if (!connected) {
                    motionIdleJob?.cancel()
                    val prefs = latestPrefsCache ?: return@collect
                    val effectivePrefs = effectivePrefsFromDecision(prefs, _activeAutomationDecision.value)
                    if (!effectivePrefs.serviceEnabled || !effectivePrefs.target.isMotionDriven) {
                        return@collect
                    }
                    if (effectivePrefs.target == RefreshTarget.EXPERIMENTAL_VRR &&
                        _experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK
                    ) {
                        _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                        _experimentalVrrCeilingHz.value = null
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        executeOverrideAndNotify(
                            prefs = effectivePrefs,
                            reason = "CrossAppListenerDisconnected",
                            ceilingHzOverride = null,
                            isTransientStep = true
                        )
                    } else if (effectivePrefs.target == RefreshTarget.ADAPTIVE_60_90 &&
                        _motionPhase.value != MotionAdaptivePhase.MOTION_90
                    ) {
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        executeOverrideAndNotify(
                            prefs = effectivePrefs,
                            reason = "CrossAppListenerDisconnected",
                            ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz,
                            isTransientStep = true
                        )
                    }
                }
            }
        }
        CrashLogger.log(
            category = LogCategory.SERVICE,
            severity = LogSeverity.INFO,
            title = "Display Monitor Started",
            message = "Event-driven DisplayListener active (zero-polling battery-safe mode)."
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Satisfy Android 12+ foreground start deadline synchronously before async IO/DataStore reads.
        // Reuse lastBuiltNotification if already built so subsequent sync intents never revert to the bootstrap text.
        val foregroundNotification = lastBuiltNotification ?: buildBootstrapNotification().also {
            lastNotificationContentKey = null
        }
        runCatching {
            startForegroundCompat(foregroundNotification)
        }.onFailure { err ->
            CrashLogger.recordHandledException(
                category = LogCategory.SERVICE,
                title = "Foreground Start Restricted",
                throwable = err
            )
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                motionIdleJob?.cancel()
                serviceScope.launch {
                    prefsRepo.setServiceEnabled(false)
                    CrashLogger.log(
                        category = LogCategory.SERVICE,
                        severity = LogSeverity.INFO,
                        title = "Display Monitor Disabled",
                        message = "Service stopped manually via user action."
                    )
                    stopForegroundCompat()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_EVALUATE_AUTOMATION -> {
                scheduleAutomationEvaluation("IntentSync", immediate = true)
                return START_STICKY
            }
            ACTION_REAPPLY_NOW -> {
                serviceScope.launch {
                    val prefs = readCurrentPrefs(forceFresh = true)
                    val effectivePrefs = resolveEffectivePrefsWithAutomation(prefs)
                    val crossAppConnected = MotionAccessibilityService.isConnected.value
                    if (effectivePrefs.target.isMotionDriven && !crossAppConnected) {
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                        _experimentalVrrCeilingHz.value = null
                        motionIdleJob?.cancel()
                    }
                    syncMotionAdaptiveRuntimeState(effectivePrefs)
                    val ceiling = activeCeilingFor(effectivePrefs)
                    executeOverrideAndNotify(
                        prefs = effectivePrefs,
                        reason = "Manual Trigger",
                        ceilingHzOverride = ceiling
                    )
                    if (effectivePrefs.target.isMotionDriven && crossAppConnected) {
                        scheduleMotionIdleStepDown(effectivePrefs)
                    }
                }
                return START_STICKY
            }
            ACTION_SYNC_NOTIFICATION -> {
                serviceScope.launch {
                    val prefs = readCurrentPrefs(forceFresh = true)
                    if (prefs.serviceEnabled) {
                        val effectivePrefs = effectivePrefsFromDecision(prefs, _activeAutomationDecision.value)
                        val telemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                        notifyIfChanged(effectivePrefs, telemetry)
                        syncMotionAdaptiveRuntimeState(effectivePrefs)
                    } else {
                        motionIdleJob?.cancel()
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
                return START_STICKY
            }
            else -> {
                serviceScope.launch {
                    val prefs = readCurrentPrefs(forceFresh = true)
                    if (!prefs.serviceEnabled) {
                        motionIdleJob?.cancel()
                        stopForegroundCompat()
                        stopSelf()
                        return@launch
                    }
                    // Immediately evaluate thermal, low-battery, charging, and per-app rules on startup
                    val effectivePrefs = resolveEffectivePrefsWithAutomation(prefs)
                    val crossAppConnected = MotionAccessibilityService.isConnected.value
                    if (effectivePrefs.target.isMotionDriven && !crossAppConnected) {
                        // Never trap background/other apps at 60 Hz when cross-app listener isn't active
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                        _experimentalVrrCeilingHz.value = null
                        motionIdleJob?.cancel()
                    }
                    syncMotionAdaptiveRuntimeState(effectivePrefs)
                    val ceiling = activeCeilingFor(effectivePrefs)
                    executeOverrideAndNotify(
                        prefs = effectivePrefs,
                        reason = "Service Sync",
                        ceilingHzOverride = ceiling
                    )
                    if (effectivePrefs.target.isMotionDriven && crossAppConnected) {
                        scheduleMotionIdleStepDown(effectivePrefs)
                    }
                }
                return START_STICKY
            }
        }
    }

    private suspend fun readCurrentPrefs(forceFresh: Boolean = false): AppPreferences {
        val prefs = if (forceFresh || latestPrefsCache == null) {
            prefsRepo.getSnapshot().also { latestPrefsCache = it }
        } else {
            latestPrefsCache!!
        }
        activeMotionIdleTimeoutMs = prefs.motionIdleTimeoutMs
        isPerAppRulesActive = prefs.serviceEnabled &&
            prefs.automation.perAppRulesEnabled &&
            prefs.automation.perAppRules.isNotEmpty()
        return prefs
    }

    private fun effectivePrefsFromDecision(
        prefs: AppPreferences,
        decision: AutomationDecision
    ): AppPreferences {
        val effectiveMotionEnabled = if (decision.isOverrideActive) {
            decision.effectiveTarget.isMotionDriven
        } else {
            decision.effectiveTarget.isMotionDriven || prefs.motionAdaptiveEnabled
        }
        return prefs.copy(
            target = decision.effectiveTarget,
            motionAdaptiveEnabled = effectiveMotionEnabled && decision.effectiveTarget.isMotionDriven
        )
    }

    private fun syncMotionAdaptiveRuntimeState(effectivePrefs: AppPreferences) {
        val motionActive = effectivePrefs.serviceEnabled &&
            effectivePrefs.target.isMotionDriven
        isMotionAdaptiveActive = motionActive
        if (!motionActive || !MotionAccessibilityService.isConnected.value) {
            motionIdleJob?.cancel()
        }
    }

    private fun availabilityCacheKeyFor(prefs: AppPreferences): String =
        "${prefs.preserveNativeResolution}|${prefs.vrrMinHzOverride}|${prefs.vrrMaxHzOverride}|${prefs.expVrrMinHzOverride}|${prefs.expVrrMaxHzOverride}"

    private suspend fun ensureAvailabilityCache(prefs: AppPreferences) {
        val key = availabilityCacheKeyFor(prefs)
        if (cachedAvailability.isEmpty() || cachedAvailabilityKey != key) {
            val tel = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
            cachedAvailability = withContext(Dispatchers.Default) {
                HiddenDisplayApiBridge.computeTargetAvailability(
                    telemetry = tel,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                    expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                    expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
                )
            }
            cachedAvailabilityKey = key
            cachedAvailabilityModes = tel.supportedModes
        }
    }

    private fun ensureFreshPowerContextIfEmpty() {
        if (!_powerContext.value.hasValidReading && ::batteryThermalMonitor.isInitialized) {
            val fresh = batteryThermalMonitor.refreshFromStickyBroadcast(
                reason = "LazyStickySync",
                immediate = false,
                notifyListener = false
            )
            if (fresh.hasValidReading) {
                _powerContext.value = fresh
            }
        }
    }

    private suspend fun resolveEffectivePrefsWithAutomation(prefs: AppPreferences): AppPreferences {
        ensureAvailabilityCache(prefs)
        ensureFreshPowerContextIfEmpty()
        val prevDecision = _activeAutomationDecision.value
        val decision = AutomationPolicyEngine.resolve(
            globalTarget = prefs.target,
            automation = prefs.automation,
            powerContext = _powerContext.value,
            foregroundPackage = MotionAccessibilityService.foregroundPackage.value,
            prevThermalLatched = prevDecision.thermalLatched,
            prevLowBatteryLatched = prevDecision.lowBatteryLatched,
            hardwareAvailability = cachedAvailability
        )
        _activeAutomationDecision.value = decision
        lastAppliedEffectiveTarget = decision.effectiveTarget
        return effectivePrefsFromDecision(prefs, decision)
    }

    private fun scheduleAutomationEvaluation(
        reason: String,
        immediate: Boolean = false
    ) {
        // Never allow a low-priority debounced battery tick to cancel an immediate user/app evaluation
        if (!immediate && isImmediateEvalPending && automationEvalJob?.isActive == true) {
            return
        }
        automationEvalJob?.cancel()
        isImmediateEvalPending = immediate
        automationEvalJob = serviceScope.launch {
            try {
                if (!immediate) delay(AUTOMATION_DEBOUNCE_MS)
                val prefs = readCurrentPrefs(forceFresh = true)
                if (!prefs.serviceEnabled) return@launch
                ensureAvailabilityCache(prefs)
                ensureFreshPowerContextIfEmpty()

                val prevDecision = _activeAutomationDecision.value
                val decision = AutomationPolicyEngine.resolve(
                    globalTarget = prefs.target,
                    automation = prefs.automation,
                    powerContext = _powerContext.value,
                    foregroundPackage = MotionAccessibilityService.foregroundPackage.value,
                    prevThermalLatched = prevDecision.thermalLatched,
                    prevLowBatteryLatched = prevDecision.lowBatteryLatched,
                    hardwareAvailability = cachedAvailability
                )
                _activeAutomationDecision.value = decision

                val effectivePrefs = effectivePrefsFromDecision(prefs, decision)
                syncMotionAdaptiveRuntimeState(effectivePrefs)

                val targetChanged = lastAppliedEffectiveTarget != decision.effectiveTarget ||
                    prevDecision.source != decision.source ||
                    prevDecision.effectiveTarget != decision.effectiveTarget

                if (targetChanged) {
                    if (effectivePrefs.target.isMotionDriven) {
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        if (effectivePrefs.target == RefreshTarget.EXPERIMENTAL_VRR) {
                            _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                            _experimentalVrrCeilingHz.value = null
                        }
                    }
                    CrashLogger.log(
                        category = LogCategory.DISPLAY_CHANGE,
                        severity = LogSeverity.INFO,
                        title = "Automation Rule Applied (${decision.source.label})",
                        message = "$reason — ${decision.reasonLabel}."
                    )
                    executeOverrideAndNotify(
                        prefs = effectivePrefs,
                        reason = "Auto:${decision.source.badge}",
                        ceilingHzOverride = activeCeilingFor(effectivePrefs),
                        forceTileUpdate = true
                    )
                    lastAppliedEffectiveTarget = decision.effectiveTarget
                    if (effectivePrefs.target.isMotionDriven && MotionAccessibilityService.isConnected.value) {
                        scheduleMotionIdleStepDown(effectivePrefs)
                    }
                } else {
                    // Keep notification badge/text synced if reason changed (e.g., rule edited)
                    val lightTel = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                    notifyIfChanged(effectivePrefs, lightTel)
                }
            } finally {
                if (immediate && automationEvalJob === coroutineContext[Job]) {
                    isImmediateEvalPending = false
                }
            }
        }
    }

    private fun onWakeOrUnlockEvent(action: String) {
        serviceScope.launch {
            val prefs = readCurrentPrefs()
            if (!prefs.serviceEnabled) return@launch
            scheduleAutomationEvaluation("Wake:$action", immediate = true)

            val decision = _activeAutomationDecision.value
            val effectivePrefs = effectivePrefsFromDecision(prefs, decision)
            if (effectivePrefs.target.isMotionDriven) {
                if (effectivePrefs.target == RefreshTarget.EXPERIMENTAL_VRR) {
                    if (_experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK) {
                        _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                        _experimentalVrrCeilingHz.value = null
                        _motionPhase.value = MotionAdaptivePhase.MOTION_90
                        executeOverrideAndNotify(
                            prefs = effectivePrefs,
                            reason = "ExpVrrWake:$action",
                            ceilingHzOverride = null,
                            isTransientStep = true
                        )
                    }
                } else if (_motionPhase.value != MotionAdaptivePhase.MOTION_90) {
                    _motionPhase.value = MotionAdaptivePhase.MOTION_90
                    executeOverrideAndNotify(
                        prefs = effectivePrefs,
                        reason = "MotionWake:$action",
                        ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz,
                        isTransientStep = true
                    )
                }
                if (MotionAccessibilityService.isConnected.value) {
                    scheduleMotionIdleStepDown(effectivePrefs)
                }
            } else {
                scheduleDisplayReapply("Screen turned on")
            }
        }
    }

    private fun handleCrossAppMotionPulse() {
        val now = SystemClock.elapsedRealtime()
        val pulseThrottleMs = com.example.model.MotionAdaptiveUiState.effectiveMotionPulseThrottleMs(
            idleTimeoutMs = activeMotionIdleTimeoutMs,
            maxThrottleMs = PULSE_THROTTLE_MS
        )
        val isAtFullMotion = _motionPhase.value == MotionAdaptivePhase.MOTION_90 &&
            _experimentalVrrPhase.value == ExperimentalVrrPhase.PEAK
        if (isAtFullMotion && now - lastPulseHandledMs < pulseThrottleMs) {
            return
        }
        lastPulseHandledMs = now

        serviceScope.launch {
            val prefs = readCurrentPrefs()
            if (!prefs.serviceEnabled) return@launch
            val decision = _activeAutomationDecision.value
            val effectivePrefs = effectivePrefsFromDecision(prefs, decision)
            if (!effectivePrefs.target.isMotionDriven) {
                syncMotionAdaptiveRuntimeState(effectivePrefs)
                return@launch
            }

            if (effectivePrefs.target == RefreshTarget.EXPERIMENTAL_VRR) {
                motionIdleJob?.cancel()
                if (_experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK) {
                    _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                    _experimentalVrrCeilingHz.value = null
                    _motionPhase.value = MotionAdaptivePhase.MOTION_90
                    executeOverrideAndNotify(
                        prefs = effectivePrefs,
                        reason = "ExpVrrMotionWake",
                        ceilingHzOverride = null,
                        isTransientStep = true
                    )
                }
            } else if (_motionPhase.value == MotionAdaptivePhase.STATIC_60) {
                _motionPhase.value = MotionAdaptivePhase.MOTION_90
                executeOverrideAndNotify(
                    prefs = effectivePrefs,
                    reason = "CrossAppMotionWake",
                    ceilingHzOverride = MotionAdaptivePhase.MOTION_90.ceilingHz,
                    isTransientStep = true
                )
            }

            if (MotionAccessibilityService.isConnected.value) {
                scheduleMotionIdleStepDown(effectivePrefs)
            }
        }
    }

    private fun scheduleMotionIdleStepDown(prefs: AppPreferences) {
        motionIdleJob?.cancel()
        if (!prefs.target.isMotionDriven || !prefs.serviceEnabled || !MotionAccessibilityService.isConnected.value) {
            return
        }
        motionIdleJob = serviceScope.launch {
            delay(prefs.motionIdleTimeoutMs)
            val latest = readCurrentPrefs()
            val decision = _activeAutomationDecision.value
            val effectiveLatest = effectivePrefsFromDecision(latest, decision)
            if (!effectiveLatest.serviceEnabled ||
                !effectiveLatest.target.isMotionDriven ||
                !MotionAccessibilityService.isConnected.value
            ) {
                return@launch
            }
            if (powerManager?.isInteractive == false) return@launch

            if (effectiveLatest.target == RefreshTarget.EXPERIMENTAL_VRR) {
                val tel = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                val ladder = HiddenDisplayApiBridge.resolveExperimentalVrrLadder(
                    telemetry = tel,
                    preserveNativeResolution = effectiveLatest.preserveNativeResolution,
                    minHzOverride = effectiveLatest.expVrrMinHzOverride,
                    maxHzOverride = effectiveLatest.expVrrMaxHzOverride
                )
                val floorHz = ladder.lastOrNull() ?: 60
                val stepDelayMs = effectiveLatest.expVrrSlideStepMs
                val slideSteps = if (stepDelayMs <= 0L) {
                    listOf(floorHz)
                } else {
                    ladder.drop(1).ifEmpty { listOf(floorHz) }
                }
                for ((index, stepHz) in slideSteps.withIndex()) {
                    if (powerManager?.isInteractive == false) return@launch
                    val isFinalStatic = index == slideSteps.lastIndex || stepHz <= floorHz
                    val phase = if (isFinalStatic) ExperimentalVrrPhase.STATIC_60 else ExperimentalVrrPhase.SLIDING
                    _experimentalVrrPhase.value = phase
                    _experimentalVrrCeilingHz.value = stepHz.toFloat()
                    if (isFinalStatic) {
                        _motionPhase.value = MotionAdaptivePhase.STATIC_60
                    }
                    executeOverrideAndNotify(
                        prefs = effectiveLatest,
                        reason = if (isFinalStatic) "ExpVrrStatic(${stepHz}Hz)" else "ExpVrrSlide(${stepHz}Hz)",
                        ceilingHzOverride = stepHz.toFloat(),
                        isTransientStep = true
                    )
                    if (!isFinalStatic && stepDelayMs > 0L) {
                        delay(stepDelayMs)
                    }
                }
            } else if (_motionPhase.value != MotionAdaptivePhase.STATIC_60) {
                _motionPhase.value = MotionAdaptivePhase.STATIC_60
                executeOverrideAndNotify(
                    prefs = effectiveLatest,
                    reason = "MotionIdle(${latest.motionIdleTimeoutMs}ms)",
                    ceilingHzOverride = MotionAdaptivePhase.STATIC_60.ceilingHz,
                    isTransientStep = true
                )
            }
        }
    }

    private fun scheduleDisplayReapply(
        reason: String,
        forceBypassCooldown: Boolean = false
    ) {
        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            val cachedTarget = latestPrefsCache?.target
            val debounceWindow = if (!forceBypassCooldown &&
                (cachedTarget == RefreshTarget.VRR_SUPPORTED || cachedTarget == RefreshTarget.ARR)
            ) {
                VRR_DEBOUNCE_MS
            } else {
                DEBOUNCE_MS
            }
            delay(debounceWindow)

            val prefs = readCurrentPrefs()
            if (!prefs.serviceEnabled) return@launch

            val isPowerSaveEvent = reason.contains("Power save", ignoreCase = true)
            val isAddedEvent = reason.contains("added", ignoreCase = true)
            val shouldHandle = if (isPowerSaveEvent) prefs.reapplyOnPowerSaveChange else prefs.reapplyOnDisplayChange
            if (!shouldHandle) return@launch

            if (!isPowerSaveEvent && !isAddedEvent && powerManager?.isInteractive == false) {
                return@launch
            }

            val activeDecision = _activeAutomationDecision.value
            val provisionalEffective = effectivePrefsFromDecision(prefs, activeDecision)

            val elapsed = SystemClock.elapsedRealtime()
            if (!forceBypassCooldown && elapsed - lastAutoApplyElapsedMs < AUTO_APPLY_COOLDOWN_MS) {
                // Suppress override loop during cooldown, but still refresh the status bar Hz badge
                // so post-switch hardware refresh rates are reflected immediately.
                val lightTelemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                notifyIfChanged(provisionalEffective, lightTelemetry)
                return@launch
            }

            // Battery optimization for VRR / ARR panels: frequent LTPO/VRR refresh transitions
            // fire onDisplayChanged continuously. Use the active effective target (including automation overrides)
            // so a 60 Hz Thermal/Low-Battery/Per-App rule is never bypassed by global ARR/VRR settings.
            val isPassiveVrrMode = provisionalEffective.target == RefreshTarget.VRR_SUPPORTED ||
                provisionalEffective.target == RefreshTarget.ARR
            if (isPassiveVrrMode &&
                !forceBypassCooldown &&
                !isPowerSaveEvent &&
                !isAddedEvent &&
                (elapsed - lastFullSettingsAuditElapsedMs) < VRR_SETTINGS_AUDIT_INTERVAL_MS
            ) {
                val lightTelemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry(includeSettings = false) }
                val resOk = !provisionalEffective.preserveNativeResolution || lightTelemetry.isNativeResolutionActive
                val expectedCeiling = HiddenDisplayApiBridge.effectiveTargetPeakHz(
                    target = provisionalEffective.target,
                    telemetry = lightTelemetry,
                    preserveNativeResolution = provisionalEffective.preserveNativeResolution,
                    vrrMinHzOverride = provisionalEffective.vrrMinHzOverride,
                    vrrMaxHzOverride = provisionalEffective.vrrMaxHzOverride
                )
                val withinCeiling = lightTelemetry.activeRefreshRate <= expectedCeiling + 1.5f
                if (resOk && withinCeiling) {
                    notifyIfChanged(provisionalEffective, lightTelemetry)
                    return@launch
                }
            }

            val telemetry = withContext(Dispatchers.IO) { apiBridge.collectTelemetry() }
            lastFullSettingsAuditElapsedMs = SystemClock.elapsedRealtime()
            val newAvailKey = availabilityCacheKeyFor(prefs)
            if (cachedAvailability.isEmpty() ||
                cachedAvailabilityKey != newAvailKey ||
                cachedAvailabilityModes != telemetry.supportedModes
            ) {
                cachedAvailability = withContext(Dispatchers.Default) {
                    HiddenDisplayApiBridge.computeTargetAvailability(
                        telemetry = telemetry,
                        preserveNativeResolution = prefs.preserveNativeResolution,
                        vrrMinHzOverride = prefs.vrrMinHzOverride,
                        vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                        expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                        expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
                    )
                }
                cachedAvailabilityKey = newAvailKey
                cachedAvailabilityModes = telemetry.supportedModes
            }
            val prevDecision = _activeAutomationDecision.value
            val decision = AutomationPolicyEngine.resolve(
                globalTarget = prefs.target,
                automation = prefs.automation,
                powerContext = _powerContext.value,
                foregroundPackage = MotionAccessibilityService.foregroundPackage.value,
                prevThermalLatched = prevDecision.thermalLatched,
                prevLowBatteryLatched = prevDecision.lowBatteryLatched,
                hardwareAvailability = cachedAvailability
            )
            _activeAutomationDecision.value = decision
            val effectivePrefs = effectivePrefsFromDecision(prefs, decision)
            syncMotionAdaptiveRuntimeState(effectivePrefs)

            // Conflict guard: if OS Battery Saver was enabled while Low Battery or Thermal Guard automation
            // is actively protecting the device, honor the automation target and do not fight OS Power Saver.
            val powerSaveActive = powerManager?.isPowerSaveMode == true
            if (isPowerSaveEvent && powerSaveActive &&
                (decision.source == com.example.model.AutomationRuleSource.THERMAL_GUARD ||
                    decision.source == com.example.model.AutomationRuleSource.LOW_BATTERY)
            ) {
                notifyIfChanged(effectivePrefs, telemetry)
                return@launch
            }

            val activePhase = if (effectivePrefs.target.isMotionDriven) _motionPhase.value else null
            val expCeiling = if (effectivePrefs.target == RefreshTarget.EXPERIMENTAL_VRR) _experimentalVrrCeilingHz.value else null
            val driftDetected = HiddenDisplayApiBridge.detectDrift(
                telemetry = telemetry,
                target = effectivePrefs.target,
                preserveNativeResolution = effectivePrefs.preserveNativeResolution,
                motionPhase = activePhase,
                vrrMinHzOverride = effectivePrefs.vrrMinHzOverride,
                vrrMaxHzOverride = effectivePrefs.vrrMaxHzOverride,
                experimentalCeilingHz = expCeiling,
                expVrrMinHzOverride = effectivePrefs.expVrrMinHzOverride,
                expVrrMaxHzOverride = effectivePrefs.expVrrMaxHzOverride
            )

            if (driftDetected || isAddedEvent) {
                CrashLogger.log(
                    category = LogCategory.DISPLAY_CHANGE,
                    severity = LogSeverity.INFO,
                    title = "Display State Change Detected",
                    message = "$reason — active ${telemetry.activeRefreshRate.roundToInt()} Hz (${telemetry.activeWidth}x${telemetry.activeHeight}); enforcing ${effectivePrefs.target.label}."
                )
                executeOverrideAndNotify(
                    prefs = effectivePrefs,
                    reason = reason,
                    ceilingHzOverride = activeCeilingFor(effectivePrefs),
                    skipRedundantSystemWrites = !isPowerSaveEvent && !isAddedEvent
                )
            } else {
                notifyIfChanged(effectivePrefs, telemetry)
            }
        }
    }

    private fun activeCeilingFor(prefs: AppPreferences): Float? = when (prefs.target) {
        RefreshTarget.ADAPTIVE_60_90 -> _motionPhase.value.ceilingHz
        RefreshTarget.EXPERIMENTAL_VRR -> _experimentalVrrCeilingHz.value
        else -> null
    }

    private suspend fun executeOverrideAndNotify(
        prefs: AppPreferences,
        reason: String,
        ceilingHzOverride: Float? = null,
        skipRedundantSystemWrites: Boolean = false,
        isTransientStep: Boolean = false,
        forceTileUpdate: Boolean = false
    ) {
        lastAutoApplyElapsedMs = SystemClock.elapsedRealtime()
        try {
            val updatedTelemetry = withContext(Dispatchers.IO) {
                apiBridge.applyRefreshOverride(
                    target = prefs.target,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    sourceLabel = "Monitor:$reason",
                    ceilingHzOverride = ceilingHzOverride,
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride,
                    vrrTouchBoostEnabled = prefs.vrrTouchBoostEnabled,
                    vrrPowerBalanced = prefs.vrrPowerBalanced,
                    skipRedundantSystemWrites = skipRedundantSystemWrites,
                    expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                    expVrrMaxHzOverride = prefs.expVrrMaxHzOverride,
                    isTransientStep = isTransientStep
                )
                apiBridge.collectTelemetry(includeSettings = false)
            }
            val nowMs = SystemClock.elapsedRealtime()
            lastAutoApplyElapsedMs = nowMs
            lastFullSettingsAuditElapsedMs = nowMs
            if (!isTransientStep &&
                (lastMarkedAutoApplyElapsedMs == 0L || nowMs - lastMarkedAutoApplyElapsedMs >= MIN_MARK_AUTO_APPLIED_INTERVAL_MS)
            ) {
                lastMarkedAutoApplyElapsedMs = nowMs
                prefsRepo.markAutoApplied(System.currentTimeMillis())
            }
            notifyIfChanged(prefs, updatedTelemetry, forceTileUpdate = forceTileUpdate)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            CrashLogger.recordHandledException(
                category = LogCategory.SERVICE,
                title = "Monitor Auto-Apply Error",
                throwable = error
            )
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun buildBootstrapNotification(): Notification {
        return NotificationCompat.Builder(this, HzPulseApplication.MONITOR_CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText("Syncing display refresh profile…")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .build()
    }

    private fun notifyIfChanged(
        prefs: AppPreferences,
        telemetry: DisplayTelemetry,
        forceTileUpdate: Boolean = false
    ) {
        val isIntermediateSlide = prefs.target == RefreshTarget.EXPERIMENTAL_VRR &&
            _experimentalVrrPhase.value == ExperimentalVrrPhase.SLIDING
        if (::telemetryHistoryRepo.isInitialized && !isIntermediateSlide) {
            val cachedPower = _powerContext.value
            serviceScope.launch(Dispatchers.IO) {
                telemetryHistoryRepo.recordHardwareSample(
                    refreshRateHz = telemetry.activeRefreshRate,
                    target = prefs.target,
                    cachedPowerContext = cachedPower
                )
            }
        }
        val liveHz = telemetry.activeRefreshRate.roundToInt().coerceIn(1, 999)
        val profileDesc = resolveNotificationProfileDesc(prefs, telemetry)
        val key = "$liveHz|$profileDesc|${telemetry.nativeWidth}x${telemetry.nativeHeight}|${prefs.liveHzNotificationIcon}"
        if (key == lastNotificationContentKey && lastBuiltNotification != null) {
            if (forceTileUpdate) {
                requestTileUpdateThrottled(force = true)
            }
            return
        }
        val notification = buildNotification(prefs, telemetry, liveHz, profileDesc, key)
        lastBuiltNotification = notification
        lastNotificationContentKey = key
        notificationManager?.notify(NOTIFICATION_ID, notification)
        requestTileUpdateThrottled(force = forceTileUpdate)
    }

    private fun requestTileUpdateThrottled(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && lastTileUpdateElapsedMs != 0L && now - lastTileUpdateElapsedMs < MIN_TILE_UPDATE_INTERVAL_MS) {
            return
        }
        lastTileUpdateElapsedMs = now
        HzPulseTileService.requestTileUpdate(applicationContext)
    }

    private fun resolveNotificationProfileDesc(
        prefs: AppPreferences,
        telemetry: DisplayTelemetry
    ): String {
        val decision = _activeAutomationDecision.value
        val baseDesc = when {
            prefs.target == RefreshTarget.EXPERIMENTAL_VRR -> {
                val resolvedFloor = HiddenDisplayApiBridge.effectiveTargetMinHz(
                    target = RefreshTarget.EXPERIMENTAL_VRR,
                    telemetry = telemetry,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                    expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
                ).roundToInt()
                val resolvedCeiling = HiddenDisplayApiBridge.effectiveTargetPeakHz(
                    target = RefreshTarget.EXPERIMENTAL_VRR,
                    telemetry = telemetry,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    ceilingHzOverride = _experimentalVrrCeilingHz.value,
                    expVrrMinHzOverride = prefs.expVrrMinHzOverride,
                    expVrrMaxHzOverride = prefs.expVrrMaxHzOverride
                ).roundToInt()
                "Exp VRR ($resolvedFloor–$resolvedCeiling Hz)"
            }
            prefs.target == RefreshTarget.ADAPTIVE_60_90 -> {
                val resolvedCeiling = HiddenDisplayApiBridge.effectiveTargetPeakHz(
                    target = RefreshTarget.ADAPTIVE_60_90,
                    telemetry = telemetry,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    ceilingHzOverride = _motionPhase.value.ceilingHz
                ).roundToInt()
                "Motion Adaptive ($resolvedCeiling Hz)"
            }
            prefs.target == RefreshTarget.VRR_SUPPORTED -> {
                val range = HiddenDisplayApiBridge.resolveVrrSupportedRangeHz(
                    telemetry = telemetry,
                    preserveNativeResolution = prefs.preserveNativeResolution,
                    vrrMinHzOverride = prefs.vrrMinHzOverride,
                    vrrMaxHzOverride = prefs.vrrMaxHzOverride
                )
                if (range != null) {
                    "VRR Supported (${range.first.roundToInt()}–${range.second.roundToInt()} Hz)"
                } else {
                    prefs.target.label
                }
            }
            else -> prefs.target.label
        }
        return if (decision.isOverrideActive) {
            "[${decision.source.badge}] $baseDesc"
        } else {
            baseDesc
        }
    }

    private fun buildNotification(
        prefs: AppPreferences,
        telemetry: DisplayTelemetry,
        liveHz: Int = telemetry.activeRefreshRate.roundToInt().coerceIn(1, 999),
        profileDesc: String = resolveNotificationProfileDesc(prefs, telemetry),
        contentKey: String? = null
    ): Notification {
        val contentText = "$profileDesc • Native ${telemetry.nativeWidth}×${telemetry.nativeHeight} (Now $liveHz Hz)"
        lastNotificationContentKey = contentKey
            ?: "$liveHz|$profileDesc|${telemetry.nativeWidth}x${telemetry.nativeHeight}|${prefs.liveHzNotificationIcon}"

        val builder = NotificationCompat.Builder(this, HzPulseApplication.MONITOR_CHANNEL_ID)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.service_action_reapply), reapplyPendingIntent)
            .addAction(0, getString(R.string.service_action_stop), stopPendingIntent)

        val rateIcon = if (prefs.liveHzNotificationIcon) getOrCreateRateIcon(liveHz) else null
        if (rateIcon != null) {
            builder.setSmallIcon(rateIcon)
        } else {
            builder.setSmallIcon(R.mipmap.ic_launcher)
        }

        return builder.build()
    }

    private fun getOrCreateRateIcon(hz: Int): IconCompat? {
        rateIconCache[hz]?.let { return it }
        return runCatching {
            val iconSize = 96
            val bitmap = Bitmap.createBitmap(iconSize, iconSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.TRANSPARENT)

            val label = hz.coerceIn(1, 999).toString()
            val paint = rateBadgePaint
            paint.textSize = when (label.length) {
                1, 2 -> 64f
                else -> 50f
            }

            val maxWidth = iconSize * 0.90f
            val measuredWidth = paint.measureText(label)
            if (measuredWidth > maxWidth && measuredWidth > 0f) {
                paint.textSize *= (maxWidth / measuredWidth)
            }

            val xPos = iconSize / 2f
            val yPos = (iconSize / 2f) - ((paint.descent() + paint.ascent()) / 2f)
            canvas.drawText(label, xPos, yPos, paint)

            IconCompat.createWithBitmap(bitmap).also { created ->
                rateIconCache[hz] = created
            }
        }.getOrNull()
    }

    override fun onDestroy() {
        debounceJob?.cancel()
        motionIdleJob?.cancel()
        automationEvalJob?.cancel()
        if (::batteryThermalMonitor.isInitialized) {
            batteryThermalMonitor.stop()
        }
        displayManager?.unregisterDisplayListener(displayListener)
        unregisterBatteryReceiver()
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(systemStateReceiver) }
            screenReceiverRegistered = false
        }
        if (activeInstance === this) {
            activeInstance = null
        }
        isMotionAdaptiveActive = false
        isPerAppRulesActive = false
        _isRunning.value = false
        val historyRepo = if (::telemetryHistoryRepo.isInitialized) telemetryHistoryRepo else null
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { CrashLogger.flushPendingWritesSync() }
            runCatching { historyRepo?.flushPendingWritesSync() }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val NOTIFICATION_ID = 4109
        const val ACTION_STOP_SERVICE = "com.example.action.STOP_MONITOR_SERVICE"
        const val ACTION_REAPPLY_NOW = "com.example.action.REAPPLY_NOW"
        const val ACTION_SYNC_NOTIFICATION = "com.example.action.SYNC_NOTIFICATION"
        const val ACTION_EVALUATE_AUTOMATION = "com.example.action.EVALUATE_AUTOMATION"

        private const val DEBOUNCE_MS = 350L
        private const val VRR_DEBOUNCE_MS = 500L
        private const val AUTOMATION_DEBOUNCE_MS = 450L
        private const val VRR_SETTINGS_AUDIT_INTERVAL_MS = 15_000L
        private const val AUTO_APPLY_COOLDOWN_MS = 2_500L
        private const val MIN_MARK_AUTO_APPLIED_INTERVAL_MS = 60_000L
        private const val MIN_TILE_UPDATE_INTERVAL_MS = 1_500L
        private const val PULSE_THROTTLE_MS = 250L
        private const val MAX_CACHED_RATE_ICONS = 8

        @Volatile
        private var activeInstance: DisplayMonitorService? = null

        @Volatile
        var isMotionAdaptiveActive: Boolean = false
            private set

        @Volatile
        var activeMotionIdleTimeoutMs: Long = com.example.model.MotionAdaptiveUiState.DEFAULT_IDLE_TIMEOUT_MS
            private set

        @Volatile
        var isPerAppRulesActive: Boolean = false
            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _motionPhase = MutableStateFlow(MotionAdaptivePhase.MOTION_90)
        val motionPhase: StateFlow<MotionAdaptivePhase> = _motionPhase.asStateFlow()

        private val _experimentalVrrPhase = MutableStateFlow(ExperimentalVrrPhase.PEAK)
        val experimentalVrrPhase: StateFlow<ExperimentalVrrPhase> = _experimentalVrrPhase.asStateFlow()

        private val _experimentalVrrCeilingHz = MutableStateFlow<Float?>(null)
        val experimentalVrrCeilingHz: StateFlow<Float?> = _experimentalVrrCeilingHz.asStateFlow()

        private val _powerContext = MutableStateFlow(DevicePowerContext())
        val powerContext: StateFlow<DevicePowerContext> = _powerContext.asStateFlow()

        private val _activeAutomationDecision = MutableStateFlow(AutomationDecision())
        val activeAutomationDecision: StateFlow<AutomationDecision> = _activeAutomationDecision.asStateFlow()

        fun setSharedMotionPhase(phase: MotionAdaptivePhase) {
            _motionPhase.value = phase
        }

        fun setSharedExperimentalVrrState(phase: ExperimentalVrrPhase, ceilingHz: Float?) {
            _experimentalVrrPhase.value = phase
            _experimentalVrrCeilingHz.value = ceilingHz
        }

        fun updateExternalPowerContext(powerContext: DevicePowerContext) {
            if (_powerContext.value != powerContext) {
                _powerContext.value = powerContext
            }
        }

        fun updateExternalDecision(decision: AutomationDecision) {
            if (_activeAutomationDecision.value != decision) {
                _activeAutomationDecision.value = decision
            }
        }

        fun onForegroundPackageChanged(context: Context, packageName: String) {
            val instance = activeInstance ?: return
            instance.scheduleAutomationEvaluation("ForegroundApp:$packageName", immediate = true)
        }

        fun evaluateAutomationNow(context: Context, reason: String = "ManualEval") {
            val instance = activeInstance
            if (instance != null) {
                instance.scheduleAutomationEvaluation(reason, immediate = true)
            } else {
                runCatching {
                    start(context, ACTION_EVALUATE_AUTOMATION)
                }
            }
        }

        fun notifyExternalOverrideApplied(
            context: Context,
            prefs: AppPreferences,
            telemetry: DisplayTelemetry,
            isTransientStep: Boolean = false
        ) {
            val instance = activeInstance
            if (instance != null) {
                val nowMs = SystemClock.elapsedRealtime()
                instance.lastAutoApplyElapsedMs = nowMs
                instance.lastFullSettingsAuditElapsedMs = nowMs
                instance.latestPrefsCache = prefs
                val currentDecision = _activeAutomationDecision.value
                val effectivePrefs = if (currentDecision.isOverrideActive) {
                    instance.effectivePrefsFromDecision(prefs, currentDecision)
                } else {
                    val syncedGlobal = currentDecision.copy(
                        effectiveTarget = prefs.target,
                        reasonLabel = "Global profile (${prefs.target.label})"
                    )
                    _activeAutomationDecision.value = syncedGlobal
                    prefs
                }
                instance.lastAppliedEffectiveTarget = effectivePrefs.target
                instance.syncMotionAdaptiveRuntimeState(effectivePrefs)
                instance.notifyIfChanged(effectivePrefs, telemetry, forceTileUpdate = !isTransientStep)
            } else if (prefs.serviceEnabled && !isTransientStep) {
                runCatching {
                    start(context, ACTION_SYNC_NOTIFICATION)
                }
                HzPulseTileService.requestTileUpdate(context)
            } else if (!isTransientStep) {
                HzPulseTileService.requestTileUpdate(context)
            }
        }

        fun onCrossAppMotionPulse(context: Context) {
            val instance = activeInstance
            if (instance != null) {
                instance.handleCrossAppMotionPulse()
            } else {
                if (_motionPhase.value == MotionAdaptivePhase.STATIC_60) {
                    _motionPhase.value = MotionAdaptivePhase.MOTION_90
                }
                if (_experimentalVrrPhase.value != ExperimentalVrrPhase.PEAK) {
                    _experimentalVrrPhase.value = ExperimentalVrrPhase.PEAK
                    _experimentalVrrCeilingHz.value = null
                }
            }
        }

        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, DisplayMonitorService::class.java).apply {
                if (action != null) this.action = action
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DisplayMonitorService::class.java))
        }
    }
}
