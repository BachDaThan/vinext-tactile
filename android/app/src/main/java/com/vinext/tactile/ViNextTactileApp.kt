package com.vinext.tactile

import android.app.Application
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.TactileConfig

class ViNextTactileApp : Application() {

    lateinit var config: TactileConfig
        private set

    @Volatile
    var tactileInitialized = false
        private set

    override fun onCreate() {
        super.onCreate()
        config = TactileConfig(this)
    }

    /** No service/native startup on a direct VPN entry. Only Tactile entries call this. */
    @Synchronized
    fun initializeTactile() {
        if (tactileInitialized) return
        val profile = HardwareProfiler.scan(this, config.detectedMaxPointers)
        NativeTactileEngine.initSafe(
            profile = profile.profileCode,
            width = profile.widthPx.toFloat(),
            height = profile.heightPx.toFloat(),
            refreshHz = profile.refreshHz,
            statusBarPx = profile.statusBarPx,
            navBarPx = profile.navBarPx,
            maxPointers = profile.maxPointers,
            fifoBytes = profile.estimatedFifoBytes,
        )
        NativeTactileEngine.configureSafe(
            enabled = config.masterEnabled,
            featuresMask = config.featuresMask,
            deadBandPx = profile.recommendedDeadBandPx,
            predictionMs = profile.recommendedPredictionMs,
            palmMajorPx = profile.recommendedPalmMajorPx,
            maxTapRateCps = 15f,
        )
        tactileInitialized = true
    }
}
