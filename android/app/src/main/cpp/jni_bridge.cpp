#include <jni.h>
#include <stdint.h>
#include <string.h>

extern "C" {
#include "vt_engine.h"
#include "vt_pq_verify.h"
#include "vt_wasm_vm.h"
}

/* Single static L1-cache-resident engine instance: ZERO malloc on hot path.
 * Size is compile-time asserted <= 8192 bytes (bounded by VT_MAX_STATE_BYTES). */
static vt_engine_t g_engine;
static vt_wasm_hotswap_t g_wasm_hs;
static bool g_initialized = false;

static inline void ensure_init() {
    if (!g_initialized) {
        vt_config_t cfg;
        vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
        vt_engine_init(&g_engine, &cfg);
        vt_wasm_hotswap_init(&g_wasm_hs);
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
    if (!g_initialized) vt_wasm_hotswap_init(&g_wasm_hs);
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

/* Zero-allocation hot path: writes 8 floats into caller-reused float[8] buffer:
 * [0]=decision, [1]=flags, [2]=filtX, [3]=filtY, [4]=predX, [5]=predY, [6]=pressure, [7]=icTemp */
extern "C" JNIEXPORT jint JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeProcessTouchVsync(
    JNIEnv *env,
    jobject /*thiz*/,
    jlong timestampUs,
    jlong nextVsyncUs,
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

    uint64_t vsync = (nextVsyncUs > 0) ? static_cast<uint64_t>(nextVsyncUs) : 0ULL;
    vt_touch_output_t out;
    vt_engine_process_touch_vsync(&g_engine, &ev, vsync, &out);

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
Java_com_vinext_tactile_core_NativeTactileEngine_nativeNotifyManualDischarge(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong nowUs
) {
    ensure_init();
    vt_engine_notify_manual_discharge(&g_engine, (nowUs >= 0) ? static_cast<uint64_t>(nowUs) : 0ULL);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeResetMezo(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    ensure_init();
    vt_engine_reset_mezo(&g_engine);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeUpdateThermal(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong nowUs,
    jfloat batteryTempC,
    jfloat currentMa,
    jboolean charging,
    jfloat thermalHeadroom
) {
    ensure_init();
    vt_engine_update_thermal_adpf(
        &g_engine,
        (nowUs >= 0) ? static_cast<uint64_t>(nowUs) : 0ULL,
        static_cast<float>(batteryTempC),
        static_cast<float>(currentMa),
        charging == JNI_TRUE,
        static_cast<float>(thermalHeadroom)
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

/* On-demand Post-Quantum VNVC certificate verification (FIPS 202 + FIPS 205 SLH-DSA-SHAKE-128f) */
extern "C" JNIEXPORT jboolean JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeVerifyVnvcCert(
    JNIEnv *env,
    jobject /*thiz*/,
    jbyteArray payloadArr,
    jbyteArray certArr,
    jbyteArray pkArr
) {
    if (payloadArr == nullptr || certArr == nullptr || pkArr == nullptr) {
        return JNI_FALSE;
    }
    jsize pkLen = env->GetArrayLength(pkArr);
    if (pkLen != static_cast<jsize>(VT_SLH_PK_BYTES)) {
        return JNI_FALSE;
    }
    jsize payloadLen = env->GetArrayLength(payloadArr);
    jsize certLen = env->GetArrayLength(certArr);

    vt_slh_pk_t pk;
    env->GetByteArrayRegion(pkArr, 0, static_cast<jsize>(VT_SLH_PK_BYTES), reinterpret_cast<jbyte *>(pk.raw));

    jbyte *payloadPtr = env->GetByteArrayElements(payloadArr, nullptr);
    jbyte *certPtr = env->GetByteArrayElements(certArr, nullptr);
    int ok = 0;
    if (payloadPtr != nullptr && certPtr != nullptr) {
        ok = vt_vnvc_verify(
            reinterpret_cast<const uint8_t *>(payloadPtr),
            static_cast<size_t>(payloadLen),
            reinterpret_cast<const uint8_t *>(certPtr),
            static_cast<size_t>(certLen),
            &pk,
            nullptr
        );
    }
    if (payloadPtr != nullptr) env->ReleaseByteArrayElements(payloadArr, payloadPtr, JNI_ABORT);
    if (certPtr != nullptr) env->ReleaseByteArrayElements(certArr, certPtr, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Fill caller-reused float[24] telemetry snapshot (zero allocations) */
extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeGetTelemetry(
    JNIEnv *env,
    jobject /*thiz*/,
    jfloatArray outTelemetry
) {
    ensure_init();
    if (outTelemetry == nullptr || env->GetArrayLength(outTelemetry) < 24) {
        return;
    }
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_engine, &tel);
    jfloat buf[24];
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
    buf[13] = static_cast<jfloat>(
        tel.emergency_bypass
        | (tel.watchdog_open << 1)
        | (tel.zero_drain << 2)
        | (tel.heat_hyst_engaged << 3)
        | (tel.flush_recommended << 4)
    );
    buf[14] = static_cast<jfloat>(tel.dropped_mirrors);
    buf[15] = static_cast<jfloat>(tel.mezo_updates);
    buf[16] = tel.tuned_beta;
    buf[17] = tel.tuned_tau_ms;
    buf[18] = static_cast<jfloat>(VT_ENGINE_ABI_VERSION);
    buf[19] = tel.thermal_headroom;
    buf[20] = tel.battery_aging_factor;
    buf[21] = tel.preheat_tighten;
    buf[22] = static_cast<jfloat>(tel.predictive_active);
    buf[23] = static_cast<jfloat>(tel.headroom_valid);
    env->SetFloatArrayRegion(outTelemetry, 0, 24, buf);
}

/* v2.1.0: Atomic double-buffered Hot-Swap of PQ-signed VNM1 WebAssembly ruleset */
extern "C" JNIEXPORT jint JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeHotSwapWasmModule(
    JNIEnv *env,
    jobject /*thiz*/,
    jbyteArray vnm1Arr,
    jbyteArray pkArr
) {
    ensure_init();
    if (vnm1Arr == nullptr || pkArr == nullptr) return VT_WASM_ERR_BAD_HDR;
    if (env->GetArrayLength(pkArr) != static_cast<jsize>(VT_SLH_PK_BYTES)) {
        return VT_WASM_ERR_PQ_SIG;
    }
    vt_slh_pk_t pk;
    env->GetByteArrayRegion(pkArr, 0, static_cast<jsize>(VT_SLH_PK_BYTES), reinterpret_cast<jbyte *>(pk.raw));
    jsize len = env->GetArrayLength(vnm1Arr);
    jbyte *ptr = env->GetByteArrayElements(vnm1Arr, nullptr);
    int rc = VT_WASM_ERR_BAD_HDR;
    if (ptr != nullptr) {
        rc = vt_wasm_hotswap_vnm1(&g_wasm_hs, reinterpret_cast<const uint8_t *>(ptr), static_cast<size_t>(len), &pk);
        env->ReleaseByteArrayElements(vnm1Arr, ptr, JNI_ABORT);
    }
    return static_cast<jint>(rc);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeEvalWasmFilter(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jfloat icTemp,
    jfloat speedPxMs,
    jint maxPts
) {
    ensure_init();
    return vt_wasm_eval_filter_mult(&g_wasm_hs, static_cast<float>(icTemp), static_cast<float>(speedPxMs), static_cast<int32_t>(maxPts), 1.0f);
}

extern "C" JNIEXPORT void JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeGetWasmTelemetry(
    JNIEnv *env,
    jobject /*thiz*/,
    jlongArray out6
) {
    ensure_init();
    if (out6 == nullptr || env->GetArrayLength(out6) < 6) return;
    jlong buf[6];
    buf[0] = static_cast<jlong>(vt_wasm_get_active_version(&g_wasm_hs));
    buf[1] = static_cast<jlong>(__atomic_load_n(&g_wasm_hs.swap_count, __ATOMIC_RELAXED));
    buf[2] = static_cast<jlong>(__atomic_load_n(&g_wasm_hs.reject_count, __ATOMIC_RELAXED));
    buf[3] = static_cast<jlong>(__atomic_load_n(&g_wasm_hs.fuel_trips, __ATOMIC_RELAXED));
    buf[4] = static_cast<jlong>(__atomic_load_n(&g_wasm_hs.total_calls, __ATOMIC_RELAXED));
    uint8_t h[8];
    vt_wasm_get_active_hash_prefix(&g_wasm_hs, h);
    uint64_t hp = 0ULL;
    for (int i = 0; i < 8; ++i) {
        hp = (hp << 8u) | static_cast<uint64_t>(h[i]);
    }
    buf[5] = static_cast<jlong>(hp);
    env->SetLongArrayRegion(out6, 0, 6, buf);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_vinext_tactile_core_NativeTactileEngine_nativeEvalWasmDischarge(
    JNIEnv *, jobject, jfloat noise, jfloat tempC, jboolean pickup, jint maxPointers
) {
    ensure_init();
    return vt_wasm_eval_should_discharge(&g_wasm_hs, static_cast<float>(noise),
        static_cast<float>(tempC), pickup == JNI_TRUE ? 1 : 0,
        static_cast<int32_t>(maxPointers), 0) ? JNI_TRUE : JNI_FALSE;
}
