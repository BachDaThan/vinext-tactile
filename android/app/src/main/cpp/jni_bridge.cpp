#include <jni.h>
#include <stdint.h>
#include <string.h>

extern "C" {
#include "vt_engine.h"
}

/* Single static L1-cache-resident engine instance: ZERO malloc on hot path.
 * Size is compile-time asserted <= 8192 bytes (currently 2064 bytes). */
static vt_engine_t g_engine;
static bool g_initialized = false;

static inline void ensure_init() {
    if (!g_initialized) {
        vt_config_t cfg;
        vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
        vt_engine_init(&g_engine, &cfg);
        g_initialized = true;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeInit(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jint profile,
    jfloat width,
    jfloat height,
    jfloat refreshHz,
    jfloat statusBarPx,
    jfloat navBarPx,
    jint maxPointers,
    jint fifoBytes
) {
    vt_panel_profile_t p = (profile == 1) ? VT_PROFILE_OEM_10PT : VT_PROFILE_REPLACEMENT_5PT;
    vt_config_t cfg;
    vt_config_init_default(&cfg, p);
    cfg.screen_width = static_cast<float>(width);
    cfg.screen_height = static_cast<float>(height);
    cfg.refresh_hz = static_cast<float>(refreshHz);
    cfg.status_bar_px = static_cast<float>(statusBarPx);
    cfg.nav_bar_px = static_cast<float>(navBarPx);
    if (maxPointers > 0 && maxPointers <= static_cast<jint>(VT_MAX_POINTERS)) {
        cfg.max_pointers = static_cast<uint16_t>(maxPointers);
    }
    if (fifoBytes >= 64) {
        cfg.fifo_capacity_b = static_cast<uint16_t>(fifoBytes);
    }
    vt_engine_init(&g_engine, &cfg);
    g_initialized = true;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeConfigure(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jboolean enabled,
    jint featuresMask,
    jfloat deadBandPx,
    jfloat predictionMs,
    jfloat palmMajorPx,
    jfloat maxTapRateCps
) {
    ensure_init();
    vt_config_t cfg = g_engine.cfg;
    cfg.enabled = enabled ? 1u : 0u;
    cfg.features = static_cast<uint32_t>(featuresMask) & VT_FEAT_ALL;
    cfg.dead_band_px = static_cast<float>(deadBandPx);
    cfg.prediction_ms = static_cast<float>(predictionMs);
    cfg.palm_major_px = static_cast<float>(palmMajorPx);
    cfg.max_tap_rate_cps = static_cast<float>(maxTapRateCps);
    vt_engine_configure(&g_engine, &cfg);
}

/* Zero-allocation hot path: writes 6 floats into caller-reused float[8] buffer:
 * [0]=decision, [1]=flags, [2]=filtX, [3]=filtY, [4]=predX, [5]=predY, [6]=pressure, [7]=icTemp */
extern "C" JNIEXPORT jint JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeProcessTouch(
    JNIEnv *env,
    jobject /*thiz*/,
    jlong timestampUs,
    jint pointerId,
    jint action,
    jfloat x,
    jfloat y,
    jfloat pressure,
    jfloat touchMajor,
    jfloatArray outBuf
) {
    ensure_init();
    vt_touch_event_t ev;
    ev.timestamp_us = (timestampUs >= 0) ? static_cast<uint64_t>(timestampUs) : 0ULL;
    ev.pointer_id = static_cast<int32_t>(pointerId);
    ev.action = (action >= 0) ? static_cast<uint32_t>(action) : 99u;
    ev.x = static_cast<float>(x);
    ev.y = static_cast<float>(y);
    ev.pressure = static_cast<float>(pressure);
    ev.touch_major = static_cast<float>(touchMajor);

    vt_touch_output_t out;
    vt_engine_process_touch(&g_engine, &ev, &out);

    if (outBuf != nullptr && env->GetArrayLength(outBuf) >= 8) {
        jfloat tmp[8];
        tmp[0] = static_cast<jfloat>(out.decision);
        tmp[1] = static_cast<jfloat>(out.flags);
        tmp[2] = out.filtered_x;
        tmp[3] = out.filtered_y;
        tmp[4] = out.predicted_x;
        tmp[5] = out.predicted_y;
        tmp[6] = out.buffer_pressure;
        tmp[7] = out.ic_temp_c;
        env->SetFloatArrayRegion(outBuf, 0, 8, tmp);
    }
    return static_cast<jint>(out.decision);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeUpdateThermal(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong nowUs,
    jfloat batteryTempC,
    jfloat currentMa,
    jboolean charging
) {
    ensure_init();
    vt_engine_update_thermal(
        &g_engine,
        (nowUs >= 0) ? static_cast<uint64_t>(nowUs) : 0ULL,
        static_cast<float>(batteryTempC),
        static_cast<float>(currentMa),
        charging == JNI_TRUE
    );
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeUpdateImu(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong nowUs,
    jfloat ax,
    jfloat ay,
    jfloat az,
    jfloat gx,
    jfloat gy,
    jfloat gz,
    jboolean proximityCovered
) {
    ensure_init();
    bool trigger = vt_engine_update_imu(
        &g_engine,
        (nowUs >= 0) ? static_cast<uint64_t>(nowUs) : 0ULL,
        static_cast<float>(ax),
        static_cast<float>(ay),
        static_cast<float>(az),
        static_cast<float>(gx),
        static_cast<float>(gy),
        static_cast<float>(gz),
        proximityCovered == JNI_TRUE
    );
    return trigger ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeUpdateVolumeKeys(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong nowMs,
    jboolean volUpPressed,
    jboolean volDownPressed
) {
    ensure_init();
    bool triggered = vt_engine_update_volume_keys(
        &g_engine,
        (nowMs >= 0) ? static_cast<uint64_t>(nowMs) : 0ULL,
        volUpPressed == JNI_TRUE,
        volDownPressed == JNI_TRUE
    );
    return triggered ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeSetScreenOn(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jboolean screenOn
) {
    ensure_init();
    vt_engine_set_screen_on(&g_engine, screenOn == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeResetSafety(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    ensure_init();
    vt_engine_reset_safety(&g_engine);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeForceRollback(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    ensure_init();
    return vt_engine_force_rollback(&g_engine) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeGetStateSizeBytes(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    return static_cast<jint>(vt_engine_state_size_bytes());
}

/* Fill caller-reused float[14] telemetry snapshot (zero allocations) */
extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeGetTelemetry(
    JNIEnv *env,
    jobject /*thiz*/,
    jfloatArray outTelemetry
) {
    ensure_init();
    if (outTelemetry == nullptr || env->GetArrayLength(outTelemetry) < 14) {
        return;
    }
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_engine, &tel);
    jfloat buf[14];
    buf[0]  = static_cast<jfloat>(tel.total_events);
    buf[1]  = static_cast<jfloat>(tel.passed_events);
    buf[2]  = static_cast<jfloat>(tel.dropped_duplicates);
    buf[3]  = static_cast<jfloat>(tel.dropped_ghosts);
    buf[4]  = static_cast<jfloat>(tel.dropped_palms);
    buf[5]  = static_cast<jfloat>(tel.watchdog_trips);
    buf[6]  = static_cast<jfloat>(tel.rollbacks);
    buf[7]  = static_cast<jfloat>(tel.discharge_triggers);
    buf[8]  = tel.battery_temp_c;
    buf[9]  = tel.ic_temp_c;
    buf[10] = tel.buffer_pressure;
    buf[11] = tel.thermal_tighten;
    buf[12] = static_cast<jfloat>(tel.afk_active);
    buf[13] = static_cast<jfloat>(tel.emergency_bypass | (tel.watchdog_open << 1) | (tel.zero_drain << 2));
    env->SetFloatArrayRegion(outTelemetry, 0, 14, buf);
}
