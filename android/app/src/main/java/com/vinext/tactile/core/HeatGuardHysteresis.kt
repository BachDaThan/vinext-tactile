package com.vinext.tactile.core

/**
 * Tier 3 HeatGuard Hysteresis controller (inherited from vinext-voice pattern):
 * Engages strict thermal tightening & flush recommendations at >= 38.5°C and
 * releases only below 36.5°C to eliminate bang-bang oscillation.
 */
class HeatGuardHysteresis(
    val engageTempC: Float = 38.5f,
    val releaseTempC: Float = 36.5f,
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

    fun reset() {
        engaged = false
    }
}
