package com.vinext.tactile.core

/**
 * Single unified JNI gateway into libvinext_tactile.so (C11 zero-allocation engine v2.0).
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
    const val FEAT_VSYNC_LOCK = 1 shl 7
    const val FEAT_GHOST_MIRROR = 1 shl 8
    const val FEAT_MEZO_TUNE = 1 shl 9
    const val FEAT_HEAT_HYST = 1 shl 10
    const val FEAT_ALL = 0x7FF

    const val DECISION_PASS = 0
    const val DECISION_DROP_DUPLICATE = 1
    const val DECISION_DROP_GHOST_SPIKE = 2
    const val DECISION_DROP_PALM_WET = 3
    const val DECISION_BYPASS_SAFE_ZONE = 4
    const val DECISION_BYPASS_FAIL_OPEN = 5
    const val DECISION_BYPASS_DISABLED = 6
    const val DECISION_INVALID_INPUT = 7
    const val DECISION_DROP_GHOST_MIRROR = 8

    const val OUT_FLAG_WATCHDOG_TRIPPED = 1 shl 0
    const val OUT_FLAG_ROLLBACK_APPLIED = 1 shl 1
    const val OUT_FLAG_EMERGENCY_BYPASS = 1 shl 2
    const val OUT_FLAG_THERMAL_THROTTLE = 1 shl 3
    const val OUT_FLAG_DISCHARGE_REQUEST = 1 shl 4
    const val OUT_FLAG_ZERO_DRAIN = 1 shl 5
    const val OUT_FLAG_HEAT_HYST_ENGAGED = 1 shl 6
    const val OUT_FLAG_FLUSH_RECOMMENDED = 1 shl 7
    const val OUT_FLAG_ADPF_PREEMPTIVE = 1 shl 8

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
        val droppedMirrors: Long = 0L,
        val watchdogTrips: Long = 0L,
        val rollbacks: Long = 0L,
        val dischargeTriggers: Long = 0L,
        val mezoUpdates: Long = 0L,
        val batteryTempC: Float = 30f,
        val icTempC: Float = 30f,
        val bufferPressure: Float = 0f,
        val thermalTighten: Float = 0f,
        val tunedBeta: Float = 0.012f,
        val tunedTauMs: Float = 15f,
        val afkActive: Boolean = false,
        val emergencyBypass: Boolean = false,
        val watchdogOpen: Boolean = false,
        val zeroDrain: Boolean = false,
        val heatHystEngaged: Boolean = false,
        val flushRecommended: Boolean = false,
        val thermalHeadroom: Float = Float.NaN,
        val batteryAgingFactor: Float = 1f,
        val preheatTighten: Float = 0f,
        val predictiveActive: Boolean = false,
        val headroomValid: Boolean = false,
        val abiVersion: Int = 2,
        val stateSizeBytes: Int = 0,
    )

    private val reusableOutBuf = FloatArray(8)
    private val reusableTelBuf = FloatArray(24)
    private val reusableWasmBuf = LongArray(6)

    data class WasmTelemetry(
        val activeVersion: Int = 0,
        val swapCount: Long = 0L,
        val rejectCount: Long = 0L,
        val fuelTrips: Long = 0L,
        val totalCalls: Long = 0L,
        val hashPrefixHex: String = "0000000000000000",
    )

    fun hotSwapWasmSafe(vnm1Bytes: ByteArray, pkBytes: ByteArray): Int {
        if (!isNativeLoaded) return -1
        if (pkBytes.size != 32 || vnm1Bytes.size < 48 + 8 + 48 + 17088) return -9
        return nativeHotSwapWasmModule(vnm1Bytes, pkBytes)
    }

    fun evalWasmFilterSafe(icTemp: Float, speedPxMs: Float, maxPts: Int): Float {
        if (!isNativeLoaded) return 1.0f
        return nativeEvalWasmFilter(icTemp, speedPxMs, maxPts)
    }

    @Synchronized
    fun getWasmTelemetry(): WasmTelemetry {
        if (!isNativeLoaded) return WasmTelemetry()
        nativeGetWasmTelemetry(reusableWasmBuf)
        return WasmTelemetry(
            activeVersion = reusableWasmBuf[0].toInt(),
            swapCount = reusableWasmBuf[1],
            rejectCount = reusableWasmBuf[2],
            fuelTrips = reusableWasmBuf[3],
            totalCalls = reusableWasmBuf[4],
            hashPrefixHex = java.lang.Long.toHexString(reusableWasmBuf[5]).padStart(16, '0'),
        )
    }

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
        nextVsyncUs: Long = 0L,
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
        return nativeProcessTouchVsync(
            timestampUs, nextVsyncUs, pointerId, action, x, y, pressure, touchMajor, outBuf,
        )
    }

    fun notifyManualDischargeSafe(nowUs: Long) {
        if (!isNativeLoaded) return
        nativeNotifyManualDischarge(nowUs)
    }

    fun resetMezoSafe() {
        if (!isNativeLoaded) return
        nativeResetMezo()
    }

    fun updateThermalSafe(
        nowUs: Long, batteryTempC: Float, currentMa: Float, charging: Boolean,
        thermalHeadroom: Float = Float.NaN,
    ) {
        if (!isNativeLoaded) return
        nativeUpdateThermal(nowUs, batteryTempC, currentMa, charging, thermalHeadroom)
    }

    fun evalWasmDischargeSafe(noise: Float, tempC: Float, pickup: Boolean, maxPointers: Int): Boolean {
        if (!isNativeLoaded) return false
        return nativeEvalWasmDischarge(noise, tempC, pickup, maxPointers)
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

    fun verifyVnvcCertSafe(payload: ByteArray, certBytes: ByteArray, pkBytes: ByteArray): Boolean {
        if (!isNativeLoaded) return false
        return nativeVerifyVnvcCert(payload, certBytes, pkBytes)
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
            droppedMirrors = reusableTelBuf[14].toLong(),
            watchdogTrips = reusableTelBuf[5].toLong(),
            rollbacks = reusableTelBuf[6].toLong(),
            dischargeTriggers = reusableTelBuf[7].toLong(),
            mezoUpdates = reusableTelBuf[15].toLong(),
            batteryTempC = reusableTelBuf[8],
            icTempC = reusableTelBuf[9],
            bufferPressure = reusableTelBuf[10],
            thermalTighten = reusableTelBuf[11],
            tunedBeta = reusableTelBuf[16],
            tunedTauMs = reusableTelBuf[17],
            afkActive = reusableTelBuf[12] >= 0.5f,
            emergencyBypass = (statusBits and 1) != 0,
            watchdogOpen = (statusBits and 2) != 0,
            zeroDrain = (statusBits and 4) != 0,
            heatHystEngaged = (statusBits and 8) != 0,
            flushRecommended = (statusBits and 16) != 0,
            thermalHeadroom = if (reusableTelBuf[23] >= 0.5f) reusableTelBuf[19] else Float.NaN,
            batteryAgingFactor = reusableTelBuf[20],
            preheatTighten = reusableTelBuf[21],
            predictiveActive = reusableTelBuf[22] >= 0.5f,
            headroomValid = reusableTelBuf[23] >= 0.5f,
            abiVersion = reusableTelBuf[18].toInt(),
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

    private external fun nativeProcessTouchVsync(
        timestampUs: Long,
        nextVsyncUs: Long,
        pointerId: Int,
        action: Int,
        x: Float,
        y: Float,
        pressure: Float,
        touchMajor: Float,
        outBuf: FloatArray,
    ): Int

    private external fun nativeNotifyManualDischarge(nowUs: Long)
    private external fun nativeResetMezo()

    private external fun nativeUpdateThermal(
        nowUs: Long,
        batteryTempC: Float,
        currentMa: Float,
        charging: Boolean,
        thermalHeadroom: Float,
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

    private external fun nativeVerifyVnvcCert(
        payload: ByteArray,
        certBytes: ByteArray,
        pkBytes: ByteArray,
    ): Boolean

    private external fun nativeGetTelemetry(outTelemetry: FloatArray)
    private external fun nativeHotSwapWasmModule(vnm1Bytes: ByteArray, pkBytes: ByteArray): Int
    private external fun nativeEvalWasmFilter(icTemp: Float, speedPxMs: Float, maxPts: Int): Float
    private external fun nativeEvalWasmDischarge(noise: Float, tempC: Float, pickup: Boolean, maxPointers: Int): Boolean
    private external fun nativeGetWasmTelemetry(out6: LongArray)
}
