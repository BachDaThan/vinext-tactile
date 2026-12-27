package com.vinext.tactile.core

/**
 * Single unified JNI gateway into libvinext_tactile.so (C11 zero-allocation engine).
 * Safely degrades to no-op telemetry under JVM Robolectric tests where the .so isn't loaded.
 */
object NativeTactileEngine {

    const val PROFILE_REPLACEMENT_5PT = 0
    const val PROFILE_OEM_10PT = 1

    const val FEAT_ONE_EURO = 1 shl 0
    const val FEAT_PREDICTOR = 1 shl 1
    const val FEAT_LIF_FIFO = 1 shl 2
    const val FEAT_PINO_THERMAL = 1 shl 3
    const val FEAT_DBSCAN = 1 shl 4
    const val FEAT_PALM_WET = 1 shl 5
    const val FEAT_AFK_GUARD = 1 shl 6
    const val FEAT_ALL = 0x7F

    const val DECISION_PASS = 0
    const val DECISION_DROP_DUPLICATE = 1
    const val DECISION_DROP_GHOST_SPIKE = 2
    const val DECISION_DROP_PALM_WET = 3
    const val DECISION_BYPASS_SAFE_ZONE = 4
    const val DECISION_BYPASS_FAIL_OPEN = 5
    const val DECISION_BYPASS_DISABLED = 6
    const val DECISION_INVALID_INPUT = 7

    const val OUT_FLAG_WATCHDOG_TRIPPED = 1 shl 0
    const val OUT_FLAG_ROLLBACK_APPLIED = 1 shl 1
    const val OUT_FLAG_EMERGENCY_BYPASS = 1 shl 2
    const val OUT_FLAG_THERMAL_THROTTLE = 1 shl 3
    const val OUT_FLAG_DISCHARGE_REQUEST = 1 shl 4
    const val OUT_FLAG_ZERO_DRAIN = 1 shl 5

    @Volatile
    var isNativeLoaded: Boolean = false
        private set

    init {
        isNativeLoaded = try {
            System.loadLibrary("vinext_tactile")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    data class TelemetrySnapshot(
        val totalEvents: Long = 0L,
        val passedEvents: Long = 0L,
        val droppedDuplicates: Long = 0L,
        val droppedGhosts: Long = 0L,
        val droppedPalms: Long = 0L,
        val watchdogTrips: Long = 0L,
        val rollbacks: Long = 0L,
        val dischargeTriggers: Long = 0L,
        val batteryTempC: Float = 30f,
        val icTempC: Float = 30f,
        val bufferPressure: Float = 0f,
        val thermalTighten: Float = 0f,
        val afkActive: Boolean = false,
        val emergencyBypass: Boolean = false,
        val watchdogOpen: Boolean = false,
        val zeroDrain: Boolean = false,
        val stateSizeBytes: Int = 2064,
    )

    private val reusableOutBuf = FloatArray(8)
    private val reusableTelBuf = FloatArray(14)

    fun initSafe(
        profile: Int,
        width: Float,
        height: Float,
        refreshHz: Float,
        statusBarPx: Float,
        navBarPx: Float,
        maxPointers: Int,
        fifoBytes: Int,
    ) {
        if (!isNativeLoaded) return
        nativeInit(profile, width, height, refreshHz, statusBarPx, navBarPx, maxPointers, fifoBytes)
    }

    fun configureSafe(
        enabled: Boolean,
        featuresMask: Int,
        deadBandPx: Float,
        predictionMs: Float,
        palmMajorPx: Float,
        maxTapRateCps: Float,
    ) {
        if (!isNativeLoaded) return
        nativeConfigure(enabled, featuresMask, deadBandPx, predictionMs, palmMajorPx, maxTapRateCps)
    }

    fun processTouchSafe(
        timestampUs: Long,
        pointerId: Int,
        action: Int,
        x: Float,
        y: Float,
        pressure: Float,
        touchMajor: Float,
        outBuf: FloatArray = reusableOutBuf,
    ): Int {
        if (!isNativeLoaded) {
            outBuf[0] = DECISION_PASS.toFloat()
            outBuf[1] = 0f
            outBuf[2] = x
            outBuf[3] = y
            outBuf[4] = x
            outBuf[5] = y
            outBuf[6] = 0f
            outBuf[7] = 30f
            return DECISION_PASS
        }
        return nativeProcessTouch(timestampUs, pointerId, action, x, y, pressure, touchMajor, outBuf)
    }

    fun updateThermalSafe(nowUs: Long, batteryTempC: Float, currentMa: Float, charging: Boolean) {
        if (!isNativeLoaded) return
        nativeUpdateThermal(nowUs, batteryTempC, currentMa, charging)
    }

    fun updateImuSafe(
        nowUs: Long,
        ax: Float, ay: Float, az: Float,
        gx: Float, gy: Float, gz: Float,
        proximityCovered: Boolean,
    ): Boolean {
        if (!isNativeLoaded) return false
        return nativeUpdateImu(nowUs, ax, ay, az, gx, gy, gz, proximityCovered)
    }

    fun updateVolumeKeysSafe(nowMs: Long, volUpPressed: Boolean, volDownPressed: Boolean): Boolean {
        if (!isNativeLoaded) return false
        return nativeUpdateVolumeKeys(nowMs, volUpPressed, volDownPressed)
    }

    fun setScreenOnSafe(screenOn: Boolean) {
        if (!isNativeLoaded) return
        nativeSetScreenOn(screenOn)
    }

    fun resetSafetySafe() {
        if (!isNativeLoaded) return
        nativeResetSafety()
    }

    fun forceRollbackSafe(): Boolean {
        if (!isNativeLoaded) return false
        return nativeForceRollback()
    }

    fun getStateSizeBytesSafe(): Int {
        if (!isNativeLoaded) return 0
        return nativeGetStateSizeBytes()
    }

    @Synchronized
    fun getTelemetrySnapshot(): TelemetrySnapshot {
        if (!isNativeLoaded) return TelemetrySnapshot(stateSizeBytes = 0)
        nativeGetTelemetry(reusableTelBuf)
        val statusBits = reusableTelBuf[13].toInt()
        return TelemetrySnapshot(
            totalEvents = reusableTelBuf[0].toLong(),
            passedEvents = reusableTelBuf[1].toLong(),
            droppedDuplicates = reusableTelBuf[2].toLong(),
            droppedGhosts = reusableTelBuf[3].toLong(),
            droppedPalms = reusableTelBuf[4].toLong(),
            watchdogTrips = reusableTelBuf[5].toLong(),
            rollbacks = reusableTelBuf[6].toLong(),
            dischargeTriggers = reusableTelBuf[7].toLong(),
            batteryTempC = reusableTelBuf[8],
            icTempC = reusableTelBuf[9],
            bufferPressure = reusableTelBuf[10],
            thermalTighten = reusableTelBuf[11],
            afkActive = reusableTelBuf[12] >= 0.5f,
            emergencyBypass = (statusBits and 1) != 0,
            watchdogOpen = (statusBits and 2) != 0,
            zeroDrain = (statusBits and 4) != 0,
            stateSizeBytes = nativeGetStateSizeBytes(),
        )
    }

    private external fun nativeInit(
        profile: Int,
        width: Float,
        height: Float,
        refreshHz: Float,
        statusBarPx: Float,
        navBarPx: Float,
        maxPointers: Int,
        fifoBytes: Int,
    )

    private external fun nativeConfigure(
        enabled: Boolean,
        featuresMask: Int,
        deadBandPx: Float,
        predictionMs: Float,
        palmMajorPx: Float,
        maxTapRateCps: Float,
    )

    private external fun nativeProcessTouch(
        timestampUs: Long,
        pointerId: Int,
        action: Int,
        x: Float,
        y: Float,
        pressure: Float,
        touchMajor: Float,
        outBuf: FloatArray,
    ): Int

    private external fun nativeUpdateThermal(
        nowUs: Long,
        batteryTempC: Float,
        currentMa: Float,
        charging: Boolean,
    )

    private external fun nativeUpdateImu(
        nowUs: Long,
        ax: Float, ay: Float, az: Float,
        gx: Float, gy: Float, gz: Float,
        proximityCovered: Boolean,
    ): Boolean

    private external fun nativeUpdateVolumeKeys(
        nowMs: Long,
        volUpPressed: Boolean,
        volDownPressed: Boolean,
    ): Boolean

    private external fun nativeSetScreenOn(screenOn: Boolean)
    private external fun nativeResetSafety()
    private external fun nativeForceRollback(): Boolean
    private external fun nativeGetStateSizeBytes(): Int
    private external fun nativeGetTelemetry(outTelemetry: FloatArray)
}
