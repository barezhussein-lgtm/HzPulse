package com.example.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.example.logging.CrashLogger
import com.example.logging.LogCategory
import com.example.logging.LogSeverity
import com.example.model.DevicePowerContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Multi-source background battery & thermal monitor combining:
 * 1. Battery broadcasts ([Intent.ACTION_BATTERY_CHANGED], [Intent.ACTION_BATTERY_LOW],
 *    [Intent.ACTION_BATTERY_OKAY], power connect/disconnect) for battery % and pack thermistor °C.
 * 2. [SensorManager] hardware temperature sensor ([Sensor.TYPE_AMBIENT_TEMPERATURE] or legacy
 *    device [Sensor.TYPE_TEMPERATURE]) with FIFO batching and screen-off pause/resume.
 * 3. Android 10+ [PowerManager.OnThermalStatusChangedListener] for kernel thermal throttling alerts.
 */
class BatteryThermalMonitor(
    private val context: Context,
    private val onContextChanged: (DevicePowerContext, String, Boolean) -> Unit
) {

    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val powerManager: PowerManager? =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private var activeTempSensor: Sensor? = null
    private var isDeviceTempSensor: Boolean = false
    private var sensorRegistered: Boolean = false
    private var thermalListenerRegistered: Boolean = false

    @Volatile
    private var lastBatteryPercent: Int = 100
    @Volatile
    private var lastIsCharging: Boolean = false
    @Volatile
    private var lastBatteryTempC: Float = 0f
    @Volatile
    private var lastHasBatteryReading: Boolean = false
    @Volatile
    private var lastSensorTempC: Float? = null
    @Volatile
    private var lastThermalStatus: Int = 0
    @Volatile
    private var lastEmittedContext: DevicePowerContext = DevicePowerContext()

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val raw = event?.values?.firstOrNull() ?: return
            if (!raw.isFinite() || raw <= -40f || raw >= 120f) return
            val rounded = (raw * 10f).roundToInt() / 10f
            val prev = lastSensorTempC
            // Suppress sub-0.3 °C sensor noise to avoid unnecessary automation re-evaluations
            if (prev != null && abs(prev - rounded) < 0.3f) return
            lastSensorTempC = rounded
            emitUpdatedContext(reason = "TempSensorUpdate", immediate = false)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private var thermalStatusListener: PowerManager.OnThermalStatusChangedListener? = null

    fun start() {
        resolveTemperatureSensor()
        if (powerManager?.isInteractive != false) {
            registerTempSensor()
        }
        registerThermalStatusListener()
        refreshFromStickyBroadcast(reason = "MonitorStartup", immediate = true)
    }

    fun stop() {
        unregisterTempSensor()
        unregisterThermalStatusListener()
    }

    fun onScreenInteractiveChanged(isInteractive: Boolean) {
        if (isInteractive) {
            registerTempSensor()
            refreshFromStickyBroadcast(reason = "ScreenInteractive", immediate = true)
        } else {
            // Pause hardware sensor listener while display is asleep for zero idle drain
            unregisterTempSensor()
        }
    }

    fun onBatteryBroadcast(intent: Intent, reason: String = "BatteryBroadcast", immediate: Boolean = false) {
        parseBatteryIntent(intent)
        emitUpdatedContext(reason = reason, immediate = immediate)
    }

    fun onPowerConnectionBroadcast(isConnected: Boolean, reason: String) {
        val sticky = runCatching {
            context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (sticky != null) {
            parseBatteryIntent(sticky, overrideChargingState = isConnected)
        } else {
            lastIsCharging = isConnected
            lastHasBatteryReading = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            lastThermalStatus = runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
        }
        emitUpdatedContext(reason = reason, immediate = true)
    }

    fun refreshFromStickyBroadcast(
        reason: String = "StickyBatterySync",
        immediate: Boolean = false,
        notifyListener: Boolean = true
    ): DevicePowerContext {
        val sticky = runCatching {
            context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (sticky != null) {
            parseBatteryIntent(sticky)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            lastThermalStatus = runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
        }
        return emitUpdatedContext(reason = reason, immediate = immediate, notifyListener = notifyListener)
    }

    @Suppress("DEPRECATION")
    private fun resolveTemperatureSensor() {
        val sm = sensorManager ?: return
        // Prefer hardware device temperature sensor if exposed by OEM, otherwise standard ambient temperature sensor
        val deviceSensor = sm.getDefaultSensor(Sensor.TYPE_TEMPERATURE)
        val ambientSensor = sm.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE)
        if (deviceSensor != null) {
            activeTempSensor = deviceSensor
            isDeviceTempSensor = true
        } else if (ambientSensor != null) {
            activeTempSensor = ambientSensor
            isDeviceTempSensor = false
        }
    }

    private fun registerTempSensor() {
        val sm = sensorManager ?: return
        val sensor = activeTempSensor ?: return
        if (sensorRegistered) return
        val registered = runCatching {
            sm.registerListener(
                sensorListener,
                sensor,
                SensorManager.SENSOR_DELAY_NORMAL,
                SENSOR_MAX_REPORT_LATENCY_US
            )
        }.getOrDefault(false)
        sensorRegistered = registered
        if (registered) {
            CrashLogger.log(
                category = LogCategory.SERVICE,
                severity = LogSeverity.INFO,
                title = "Temperature Sensor Bound",
                message = "Monitoring ${sensor.name} via SensorManager (batched normal cadence)."
            )
        }
    }

    private fun unregisterTempSensor() {
        if (!sensorRegistered) return
        runCatching { sensorManager?.unregisterListener(sensorListener) }
        sensorRegistered = false
    }

    private fun registerThermalStatusListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        if (thermalListenerRegistered) return
        lastThermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            if (status != lastThermalStatus) {
                lastThermalStatus = status
                val isSevere = isSevereThermalStatus(status)
                emitUpdatedContext(
                    reason = "ThermalStatus:${formatThermalStatus(status)}",
                    immediate = isSevere
                )
            }
        }
        val ok = runCatching {
            pm.addThermalStatusListener(listener)
            true
        }.getOrDefault(false)
        if (ok) {
            thermalStatusListener = listener
            thermalListenerRegistered = true
        }
    }

    private fun unregisterThermalStatusListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalStatusListener ?: return
        if (thermalListenerRegistered) {
            runCatching { powerManager?.removeThermalStatusListener(listener) }
            thermalListenerRegistered = false
        }
        thermalStatusListener = null
    }

    private fun parseBatteryIntent(
        intent: Intent,
        overrideChargingState: Boolean? = null
    ) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) {
            lastBatteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
            lastHasBatteryReading = true
        }
        if (overrideChargingState != null) {
            lastIsCharging = overrideChargingState
            lastHasBatteryReading = true
        } else {
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
            if (status != -1 || plugged != -1) {
                lastIsCharging = isPluggedOrCharging(status = status, plugged = plugged)
                lastHasBatteryReading = true
            }
        }
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        if (tempTenths > 0) {
            lastBatteryTempC = tempTenths / 10f
            lastHasBatteryReading = true
        }
    }

    private fun emitUpdatedContext(
        reason: String,
        immediate: Boolean,
        notifyListener: Boolean = true
    ): DevicePowerContext {
        val sensorC = lastSensorTempC
        val batteryC = lastBatteryTempC
        val effectiveTempC = fuseEffectiveTemperature(
            batteryTempC = batteryC,
            sensorTempC = sensorC,
            isDeviceSensor = isDeviceTempSensor
        )
        val sourceLabel = resolveSourceLabel(
            hasBatteryTemp = batteryC > 0f,
            hasSensorTemp = sensorC != null && sensorC > 0f,
            hasThermalApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )
        val updated = DevicePowerContext(
            batteryPercent = lastBatteryPercent,
            isCharging = lastIsCharging,
            temperatureC = effectiveTempC,
            hasValidReading = lastHasBatteryReading || (sensorC != null && sensorC > 0f),
            sensorTemperatureC = sensorC,
            temperatureSource = sourceLabel,
            thermalStatusLabel = formatThermalStatus(lastThermalStatus),
            isThermalStatusSevere = isSevereThermalStatus(lastThermalStatus)
        )
        if (updated != lastEmittedContext || immediate) {
            lastEmittedContext = updated
            if (notifyListener) {
                onContextChanged(updated, reason, immediate)
            }
        }
        return updated
    }

    companion object {
        private const val SENSOR_MAX_REPORT_LATENCY_US = 5_000_000 // 5 seconds hardware batching

        /**
         * Treats any external power source (AC, USB, wireless, dock) as plugged-in/charging even
         * when Android reports BATTERY_STATUS_NOT_CHARGING (e.g., 80% charge limit or Adaptive Charging).
         */
        fun isPluggedOrCharging(status: Int, plugged: Int): Boolean {
            if (plugged > 0) return true
            return status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }

        fun fuseEffectiveTemperature(
            batteryTempC: Float,
            sensorTempC: Float?,
            isDeviceSensor: Boolean
        ): Float {
            val validBattery = batteryTempC > 0f
            val validSensor = sensorTempC != null && sensorTempC > 0f
            return when {
                validBattery && validSensor && isDeviceSensor -> max(batteryTempC, sensorTempC!!)
                validBattery -> batteryTempC
                validSensor -> sensorTempC!!
                else -> 0f
            }
        }

        fun resolveSourceLabel(
            hasBatteryTemp: Boolean,
            hasSensorTemp: Boolean,
            hasThermalApi: Boolean
        ): String = when {
            hasBatteryTemp && hasSensorTemp -> "Battery + Sensor"
            hasSensorTemp -> "Temp Sensor"
            hasBatteryTemp && hasThermalApi -> "Battery + Thermal API"
            hasBatteryTemp -> "Battery Thermistor"
            hasThermalApi -> "OS Thermal API"
            else -> "Waiting for sensor"
        }

        fun isSevereThermalStatus(status: Int): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                status >= PowerManager.THERMAL_STATUS_SEVERE
            } else {
                false
            }
        }

        fun formatThermalStatus(status: Int): String {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Nominal"
            return when (status) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
                else -> "Nominal"
            }
        }

        fun readOneShotSnapshot(
            context: Context,
            previous: DevicePowerContext = DevicePowerContext()
        ): DevicePowerContext {
            val appCtx = context.applicationContext
            val sticky = runCatching {
                appCtx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
            } else {
                0
            }
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else previous.batteryPercent
            val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
            val isCharging = if (status != -1 || plugged != -1) {
                isPluggedOrCharging(status = status, plugged = plugged)
            } else {
                previous.isCharging
            }
            val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            val batteryC = if (tempTenths > 0) tempTenths / 10f else 0f
            val sensorC = previous.sensorTemperatureC
            val effectiveTempC = fuseEffectiveTemperature(
                batteryTempC = batteryC,
                sensorTempC = sensorC,
                isDeviceSensor = false
            ).takeIf { it > 0f } ?: previous.temperatureC
            val sourceLabel = resolveSourceLabel(
                hasBatteryTemp = batteryC > 0f,
                hasSensorTemp = sensorC != null && sensorC > 0f,
                hasThermalApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            )
            return DevicePowerContext(
                batteryPercent = pct,
                isCharging = isCharging,
                temperatureC = effectiveTempC,
                hasValidReading = level >= 0 || tempTenths > 0 || previous.hasValidReading,
                sensorTemperatureC = sensorC,
                temperatureSource = sourceLabel,
                thermalStatusLabel = formatThermalStatus(thermalStatus),
                isThermalStatusSevere = isSevereThermalStatus(thermalStatus)
            )
        }
    }
}
