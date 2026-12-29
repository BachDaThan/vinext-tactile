package com.vinext.tactile.core

/** Measured-temperature Schmitt latch. Prediction never changes the release floor. */
class HeatGuardHysteresis(
    val engageTempC: Float = 38.5f,
    val releaseTempC: Float = 36.5f,
    val preheatTempC: Float = 37.0f,
) {
    var engaged: Boolean = false
        private set

    fun update(tempC: Float): Boolean {
        if (!tempC.isFinite()) return engaged
        if (!engaged && tempC >= engageTempC) {
            engaged = true
        } else if (engaged && tempC < releaseTempC) {
            engaged = false
        }
        return engaged
    }

    fun preheatTighten(tempC: Float, predictive: Boolean = false): Float {
        val base = maxOf(if (engaged) 0.55f else 0f, if (predictive) 0.45f else 0f)
        if (!tempC.isFinite() || tempC < preheatTempC) return base
        val replacement = preheatTempC < 37f
        val start = if (replacement) 0.08f else 0.04f
        val peak = if (replacement) 0.50f else 0.30f
        val ratio = ((tempC - preheatTempC) / (engageTempC - preheatTempC)).coerceIn(0f, 1f)
        val ramp = start + ratio * (peak - start) + if (tempC >= engageTempC) 0.15f else 0f
        return maxOf(base, ramp).coerceIn(0f, 0.65f)
    }

    fun reset() { engaged = false }

    companion object {
        fun forPanel(maxPointers: Int): HeatGuardHysteresis =
            if (maxPointers in 1..5) HeatGuardHysteresis(36.2f, 35.0f, 35.8f) else HeatGuardHysteresis()
    }
}
