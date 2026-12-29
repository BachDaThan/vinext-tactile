package com.vinext.tactile.core

import kotlin.math.abs
import kotlin.math.pow

/** A total-device current reading is only a heuristic for background drain. No
 * process enumeration/termination, no battery-capacity or cooldown promises. */
class BackgroundDrainGuard {
    var autoEco: Boolean = false
        private set

    fun update(currentMa: Float, charging: Boolean, rankedGame: Boolean): Boolean {
        if (charging || rankedGame || !currentMa.isFinite()) {
            autoEco = false
        } else {
            val dischargeMa = abs(currentMa)
            if (dischargeMa > 450f) autoEco = true
            else if (dischargeMa <= 350f) autoEco = false
        }
        return autoEco
    }
}

class BatteryThermalWarningGate {
    private var lastWarningMs: Long? = null

    fun shouldWarn(tempC: Float, nowMs: Long): Boolean {
        if (!tempC.isFinite() || tempC < WARNING_TEMP_C) return false
        val last = lastWarningMs
        if (last != null && (nowMs < last || nowMs - last < REST_INTERVAL_MS)) return false
        lastWarningMs = nowMs
        return true
    }

    companion object {
        const val WARNING_TEMP_C = 39.0f
        const val REST_INTERVAL_MS = 180_000L

        fun agingFactor(tempC: Float): Float = if (tempC.isFinite()) {
            2.0.pow(((tempC.coerceIn(-20f, 85f) - 25f) / 10f).toDouble()).toFloat()
        } else 1f
    }
}

data class ThermalProtectionState(
    val heatEngaged: Boolean,
    val preheatTighten: Float,
    val predictive: Boolean,
    val autoEco: Boolean,
    val pollIntervalMs: Long,
    val warnBatteryHeat: Boolean,
    val agingFactor: Float,
) {
    val requestSafeNull: Boolean get() = heatEngaged || predictive
}

/** Android side policy is also the fail-safe when the native library is not
 * available. C11 receives the same measured temperature and valid ADPF sample. */
class ThermalProtectionController {
    private var panelPoints = -1
    private var heat = HeatGuardHysteresis()
    private val drain = BackgroundDrainGuard()
    private val warnings = BatteryThermalWarningGate()

    fun update(
        reading: ThermalReading,
        headroom: Float,
        maxPointers: Int,
        rankedGame: Boolean,
        screenOn: Boolean,
        nowMs: Long,
    ): ThermalProtectionState {
        if (panelPoints != maxPointers) {
            panelPoints = maxPointers
            heat = HeatGuardHysteresis.forPanel(maxPointers)
        }
        val engaged = heat.update(reading.tempC)
        val predictive = screenOn && headroom.isFinite() && headroom >= ThermalHeadroomReader.PREEMPTIVE_THRESHOLD
        val eco = drain.update(reading.currentMa, reading.charging, rankedGame)
        // Never slow down an engaged/predictive guard merely to save a few polls.
        val hot = engaged || predictive || (reading.tempC.isFinite() && reading.tempC >= heat.preheatTempC)
        return ThermalProtectionState(
            heatEngaged = engaged,
            preheatTighten = heat.preheatTighten(reading.tempC, predictive),
            predictive = predictive,
            autoEco = eco,
            pollIntervalMs = when {
                !screenOn -> 15_000L
                hot -> 2_500L
                eco -> 10_000L
                else -> 2_500L
            },
            warnBatteryHeat = warnings.shouldWarn(reading.tempC, nowMs),
            agingFactor = BatteryThermalWarningGate.agingFactor(reading.tempC),
        )
    }
}
