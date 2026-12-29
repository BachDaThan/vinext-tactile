#include "vt_engine.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

static vt_engine_t g_eng;

static void test_state_budget(void) {
    uint32_t sz = vt_engine_state_size_bytes();
    printf("  [unit] sizeof(vt_engine_t) = %u bytes (budget <= %u bytes)\n", sz, VT_MAX_STATE_BYTES);
    assert(sz > 0u);
    assert(sz <= VT_MAX_STATE_BYTES);
}

static void test_one_euro_deadband_and_prediction(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_OEM_10PT);
    cfg.features = VT_FEAT_ONE_EURO | VT_FEAT_PREDICTOR;
    cfg.dead_band_px = 3.0f;
    cfg.prediction_ms = 10.0f;
    vt_engine_init(&g_eng, &cfg);

    vt_touch_event_t ev = {100000ULL, 0, VT_ACTION_DOWN, 220.0f, 1800.0f, 0.5f, 20.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_PASS);
    assert(fabsf(out.filtered_x - 220.0f) < 0.01f);

    /* Micro-jitter within 3px dead-band should remain anchored */
    for (int i = 1; i <= 10; ++i) {
        ev.timestamp_us = 100000ULL + (uint64_t)i * 8333ULL;
        ev.action = VT_ACTION_MOVE;
        ev.x = 220.0f + ((i & 1) ? 1.4f : -1.4f);
        ev.y = 1800.0f + ((i & 1) ? -1.1f : 1.1f);
        vt_engine_process_touch(&g_eng, &ev, &out);
        assert(out.decision == VT_DECISION_PASS);
        assert(fabsf(out.filtered_x - 220.0f) < 0.01f);
        assert(fabsf(out.filtered_y - 1800.0f) < 0.01f);
    }

    /* Fast swipe should track rapidly and extrapolate ahead */
    float x = 220.0f;
    for (int i = 11; i <= 25; ++i) {
        x += 30.0f;
        ev.timestamp_us = 100000ULL + (uint64_t)i * 8333ULL;
        ev.action = VT_ACTION_MOVE;
        ev.x = x;
        ev.y = 1800.0f;
        vt_engine_process_touch(&g_eng, &ev, &out);
        assert(out.decision == VT_DECISION_PASS);
    }
    assert(out.predicted_x > out.filtered_x + 5.0f);
    assert(out.filtered_x > 550.0f);
    printf("  [unit] 1€ dead-band & velocity prediction OK (fx=%.1f px=%.1f)\n", out.filtered_x, out.predicted_x);
}

static void test_lif_duplicate_and_up_safety(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    vt_touch_event_t ev = {10000ULL, 1, VT_ACTION_DOWN, 500.0f, 1200.0f, 0.5f, 22.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_PASS);

    /* Redundant identical move 500 us later should be dropped as duplicate */
    ev.timestamp_us = 10500ULL;
    ev.action = VT_ACTION_MOVE;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_PASS);

    ev.timestamp_us = 11000ULL;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_DROP_DUPLICATE);

    /* UP must NEVER be dropped */
    ev.timestamp_us = 11200ULL;
    ev.action = VT_ACTION_UP;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_PASS);
    printf("  [unit] LIF duplicate drop & UP preservation OK\n");
}

static void test_pino_thermal_pde(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    for (int i = 0; i < 8; ++i) {
        vt_engine_update_thermal(&g_eng, (uint64_t)(i + 1) * 1000000ULL, 41.5f, 2200.0f, true);
    }
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_eng, &tel);
    assert(tel.ic_temp_c >= 38.0f);
    assert(tel.thermal_tighten > 0.35f);

    vt_touch_event_t ev = {9000000ULL, 0, VT_ACTION_DOWN, 540.0f, 1200.0f, 0.5f, 20.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert((out.flags & VT_OUT_FLAG_THERMAL_THROTTLE) != 0u);
    printf("  [unit] PINO 1D heat PDE OK (batt=41.5C -> ic=%.2fC tighten=%.2f)\n",
           tel.ic_temp_c, tel.thermal_tighten);
}

static void test_dbscan_and_ternary_policy(void) {
    vt_dbscan_policy_state_t db;
    vt_dbscan_policy_reset(&db);
    assert(vt_policy_get_trit(&db, 0) == 1);
    assert(vt_policy_get_trit(&db, 3) == -1);
    assert(vt_policy_get_trit(&db, 4) == 0);

    uint16_t cell = vt_heatmap_cell_index(900.0f, 600.0f, 1080.0f, 2400.0f);
    uint16_t nbr  = vt_heatmap_cell_index(910.0f, 820.0f, 1080.0f, 2400.0f);
    for (int i = 0; i < 10; ++i) {
        vt_dbscan_record_ghost(&db, cell, 1000000ULL + (uint64_t)i * 20000ULL);
        vt_dbscan_record_ghost(&db, nbr,  1000000ULL + (uint64_t)i * 20000ULL);
    }
    vt_dbscan_recluster(&db, 40.0f, 0.7f);
    assert(db.hotspot_count >= 1u);
    assert(vt_dbscan_is_hotspot(&db, cell));
    assert(db.adaptive_gain > 1.0f && db.adaptive_gain <= 1.65f);
    printf("  [unit] DBSCAN hotspot & 1.58-bit ternary policy OK (hotspots=%u gain=%.2f)\n",
           db.hotspot_count, db.adaptive_gain);
}

static void test_safety_exclusion_and_rollback(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    /* Status bar & nav bar MUST always pass untouched */
    vt_touch_event_t top = {1000ULL, 0, VT_ACTION_DOWN, 500.0f, 20.0f, 0.5f, 200.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &top, &out);
    assert(out.decision == VT_DECISION_BYPASS_SAFE_ZONE);

    vt_touch_event_t bot = {2000ULL, 0, VT_ACTION_DOWN, 500.0f, 2380.0f, 0.5f, 200.0f};
    vt_engine_process_touch(&g_eng, &bot, &out);
    assert(out.decision == VT_DECISION_BYPASS_SAFE_ZONE);

    /* Capture clean pointer state, corrupt slot, rollback */
    vt_touch_event_t hold = {3000ULL, 2, VT_ACTION_DOWN, 200.0f, 1750.0f, 0.5f, 20.0f};
    vt_engine_process_touch(&g_eng, &hold, &out);
    vt_safety_capture_snapshot(&g_eng.safety, &g_eng.one_euro);
    g_eng.one_euro.slots[0].filt_x = 9999.0f;
    assert(vt_engine_force_rollback(&g_eng));
    assert(fabsf(g_eng.one_euro.slots[0].filt_x - 200.0f) < 0.01f);
    printf("  [unit] Exclusion zones & clean-state rollback OK\n");
}

static void test_emergency_chord_and_zero_drain(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    /* Hold VolUp+VolDown for 1.6s */
    assert(!vt_engine_update_volume_keys(&g_eng, 1000ULL, true, true));
    assert(!vt_engine_update_volume_keys(&g_eng, 2000ULL, true, true));
    assert(vt_engine_update_volume_keys(&g_eng, 2500ULL, true, true));

    vt_touch_event_t ev = {3000000ULL, 0, VT_ACTION_DOWN, 500.0f, 1200.0f, 0.5f, 250.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_BYPASS_FAIL_OPEN);
    assert((out.flags & VT_OUT_FLAG_EMERGENCY_BYPASS) != 0u);

    vt_engine_reset_safety(&g_eng);
    vt_engine_set_screen_on(&g_eng, false);
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert(out.decision == VT_DECISION_BYPASS_DISABLED);
    assert((out.flags & VT_OUT_FLAG_ZERO_DRAIN) != 0u);
    printf("  [unit] Emergency VolUp+VolDown chord & SCREEN_OFF zero-drain OK\n");
}

static void test_afk_guard_pickup_discharge(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    /* Phone flat on table for 4s */
    uint64_t t = 1000000ULL;
    for (int i = 0; i < 40; ++i) {
        assert(!vt_engine_update_imu(&g_eng, t, 0.0f, 0.0f, 9.81f, 0.0f, 0.0f, 0.0f, false));
        t += 100000ULL;
    }
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_eng, &tel);
    assert(tel.afk_active == 1u);

    /* User picks up phone */
    bool triggered = false;
    for (int i = 0; i < 12; ++i) {
        if (vt_engine_update_imu(&g_eng, t, 4.2f, 3.8f, 6.5f, 1.4f, 0.9f, 0.5f, false)) {
            triggered = true;
            break;
        }
        t += 50000ULL;
    }
    assert(triggered);

    vt_touch_event_t ev = {t, 0, VT_ACTION_DOWN, 540.0f, 1200.0f, 0.5f, 20.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);
    assert((out.flags & VT_OUT_FLAG_DISCHARGE_REQUEST) != 0u);
    printf("  [unit] IMU AFK guard & 150ms pickup discharge OK\n");
}

static void test_v2_vsync_extrapolation(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    cfg.features = VT_FEAT_ONE_EURO | VT_FEAT_PREDICTOR | VT_FEAT_VSYNC_LOCK;
    vt_engine_init(&g_eng, &cfg);

    vt_touch_output_t out_short, out_long;
    vt_touch_event_t ev = {100000ULL, 0, VT_ACTION_DOWN, 200.0f, 1200.0f, 0.5f, 20.0f};
    vt_engine_process_touch_vsync(&g_eng, &ev, 116667ULL, &out_short);

    for (int i = 1; i <= 10; ++i) {
        ev.timestamp_us = 100000ULL + (uint64_t)i * 8000ULL;
        ev.action = VT_ACTION_MOVE;
        ev.x = 200.0f + (float)i * 25.0f;
        /* Next VSync is only 2ms away -> short lead, no overshoot */
        vt_engine_process_touch_vsync(&g_eng, &ev, ev.timestamp_us + 2000ULL, &out_short);
    }
    ev.timestamp_us += 8000ULL;
    ev.x += 25.0f;
    /* Next VSync is 15ms away -> larger lead clamped to 60Hz frame (16.67ms) */
    vt_engine_process_touch_vsync(&g_eng, &ev, ev.timestamp_us + 15000ULL, &out_long);

    assert(out_short.predicted_x > out_short.filtered_x);
    assert(out_long.predicted_x > out_short.predicted_x + 15.0f);
    printf("  [unit-v2] VSync-locked extrapolation OK (2ms->%.1f vs 15ms->%.1f)\n",
           out_short.predicted_x, out_long.predicted_x);
}

static void test_v2_ghost_mirror_disentangler(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    cfg.features = VT_FEAT_GHOST_MIRROR;
    vt_engine_init(&g_eng, &cfg);

    vt_touch_output_t out;
    /* Real pointer at (200, 1200) moving right */
    vt_touch_event_t r0 = {100000ULL, 0, VT_ACTION_DOWN, 200.0f, 1200.0f, 0.7f, 22.0f};
    vt_engine_process_touch(&g_eng, &r0, &out);
    assert(out.decision == VT_DECISION_PASS);

    /* Simultaneous weaker ghost mirror across vertical center (1080 - 200 = 880, 1200) */
    vt_touch_event_t m0 = {101000ULL, 1, VT_ACTION_DOWN, 880.0f, 1200.0f, 0.25f, 16.0f};
    vt_engine_process_touch(&g_eng, &m0, &out);
    assert(out.decision == VT_DECISION_DROP_GHOST_MIRROR);

    /* Asymmetric real second thumb far away MUST pass */
    vt_touch_event_t r2 = {102000ULL, 2, VT_ACTION_DOWN, 820.0f, 1700.0f, 0.65f, 22.0f};
    vt_engine_process_touch(&g_eng, &r2, &out);
    assert(out.decision == VT_DECISION_PASS);
    printf("  [unit-v2] Ghost-Mirror disentangler OK\n");
}

static void test_v2_mezo_and_heat_hysteresis(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    /* HeatGuard Hysteresis: engage >= 38.5C, stay engaged at 37.5C, release < 36.5C */
    vt_heat_hyst_state_t hh;
    vt_heat_hyst_reset(&hh);
    assert(!vt_heat_hyst_update(&hh, 37.0f));
    assert(!vt_heat_hyst_update(&hh, 38.4f));
    assert(vt_heat_hyst_update(&hh, 38.5f));
    assert(vt_heat_hyst_update(&hh, 37.5f)); /* Holds latch! No oscillation! */
    assert(vt_heat_hyst_update(&hh, 36.5f));
    assert(!vt_heat_hyst_update(&hh, 36.4f));

    /* MeZO O(1) micro-tuner updates beta & tau_ms in place on manual flushes */
    vt_telemetry_t before, after;
    vt_engine_get_telemetry(&g_eng, &before);
    vt_engine_update_thermal(&g_eng, 1000000ULL, 40.5f, 2000.0f, false);
    vt_engine_notify_manual_discharge(&g_eng, 2000000ULL);
    vt_engine_notify_manual_discharge(&g_eng, 5000000ULL);
    vt_engine_get_telemetry(&g_eng, &after);
    assert(after.mezo_updates == 2ULL);
    assert(after.flush_recommended == 1u);
    assert(after.tuned_beta >= 0.004f && after.tuned_beta <= 0.060f);
    assert(after.tuned_tau_ms >= 8.0f && after.tuned_tau_ms <= 28.0f);
    printf("  [unit-v2] HeatGuard Hysteresis & MeZO O(1) tuner OK (beta=%.4f->%.4f tau=%.2f->%.2f)\n",
           before.tuned_beta, after.tuned_beta, before.tuned_tau_ms, after.tuned_tau_ms);
}

static void test_v220_profile_adpf_and_arrhenius(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_t eng;
    vt_engine_init(&eng, &cfg);
    assert(eng.heat_hyst.preheat_c == 35.8f);
    assert(eng.heat_hyst.engage_c == 36.2f);
    assert(eng.heat_hyst.release_c == 35.0f);
    assert(vt_heat_hyst_preheat_tighten(&eng.heat_hyst, 35.79f, 5u) == 0.0f);
    assert(vt_heat_hyst_preheat_tighten(&eng.heat_hyst, 35.8f, 5u) > 0.0f);
    assert(!vt_heat_hyst_update(&eng.heat_hyst, 36.19f));
    assert(vt_heat_hyst_update(&eng.heat_hyst, 36.2f));
    assert(vt_heat_hyst_update(&eng.heat_hyst, 35.0f));
    assert(vt_heat_hyst_update(&eng.heat_hyst, NAN));
    assert(!vt_heat_hyst_update(&eng.heat_hyst, 34.99f));

    vt_engine_update_thermal_adpf(&eng, 1000000ULL, 32.0f, -300.0f, false, 0.749f);
    assert(!eng.heat_hyst.predictive_active);
    vt_engine_update_thermal_adpf(&eng, 2000000ULL, 32.0f, -300.0f, false, 0.75f);
    assert(eng.heat_hyst.predictive_active);
    assert(!eng.heat_hyst.engaged);
    vt_touch_event_t ev = {2100000ULL, 0, VT_ACTION_DOWN, 500.0f, 1000.0f, 0.65f, 24.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&eng, &ev, &out);
    assert(out.decision == VT_DECISION_PASS);
    assert(out.flags & VT_OUT_FLAG_ADPF_PREEMPTIVE);
    assert(out.flags & VT_OUT_FLAG_FLUSH_RECOMMENDED);
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&eng, &tel);
    assert(tel.preheat_tighten >= 0.45f);
    assert(tel.headroom_valid && tel.predictive_active);

    /* Bad/unsupported forecast falls back to measured temperature, not a false alarm. */
    vt_engine_update_thermal_adpf(&eng, 3000000ULL, 32.0f, -300.0f, false, NAN);
    assert(!eng.heat_hyst.predictive_active && !eng.pino.headroom_valid);
    vt_engine_update_thermal_adpf(&eng, 4000000ULL, 32.0f, -300.0f, false, INFINITY);
    assert(!eng.heat_hyst.predictive_active);
    vt_engine_update_thermal_adpf(&eng, 5000000ULL, 32.0f, -300.0f, false, -0.1f);
    assert(!eng.heat_hyst.predictive_active);
    vt_engine_update_thermal_adpf(&eng, 6000000ULL, 32.0f, -300.0f, false, 0.9f);
    ev.timestamp_us = 6000000ULL + VT_ADPF_MAX_AGE_US + 1ULL;
    ev.action = VT_ACTION_UP;
    vt_engine_process_touch(&eng, &ev, &out);
    assert(!eng.pino.headroom_valid && !eng.heat_hyst.predictive_active);
    assert(!(out.flags & VT_OUT_FLAG_ADPF_PREEMPTIVE));

    assert(fabsf(vt_pino_battery_aging_factor(25.0f) - 1.0f) < 0.00001f);
    assert(fabsf(vt_pino_battery_aging_factor(35.0f) - 2.0f) < 0.00001f);
    assert(fabsf(vt_pino_battery_aging_factor(45.0f) - 4.0f) < 0.00001f);
    assert(vt_pino_battery_aging_factor(NAN) == 1.0f);
    cfg.max_pointers = 10u;
    vt_engine_configure(&eng, &cfg);
    assert(eng.heat_hyst.preheat_c == 37.0f && eng.heat_hyst.engage_c == 38.5f);
    assert(!vt_heat_hyst_update(&eng.heat_hyst, 36.4f));
    assert(vt_heat_hyst_update(&eng.heat_hyst, 38.5f));
    assert(vt_heat_hyst_update(&eng.heat_hyst, 36.5f));
    assert(!vt_heat_hyst_update(&eng.heat_hyst, 36.49f));

    /* Boot-time zero and backwards clocks cannot bypass cooldown. */
    vt_heat_hyst_reset(&eng.heat_hyst);
    vt_heat_hyst_update_headroom(&eng.heat_hyst, 0.75f);
    assert(vt_heat_hyst_should_auto_flush(&eng.heat_hyst, 0ULL, 0ULL));
    assert(!vt_heat_hyst_should_auto_flush(&eng.heat_hyst, 1ULL, 0ULL));
    assert(!vt_heat_hyst_should_auto_flush(&eng.heat_hyst, 17999ULL, 0ULL));
    assert(vt_heat_hyst_should_auto_flush(&eng.heat_hyst, 18000ULL, 0ULL));
    assert(!vt_heat_hyst_should_auto_flush(&eng.heat_hyst, 17999ULL, 0ULL));
    printf("  [unit-v220] 35.8/36.2/<35.0C, OEM unchanged, ADPF .75/NaN/expiry, Q10 1/2/4, cooldown edges OK\n");
}

/* total_events counts awake engine work, not every FFI entry. Reproduce a
 * 19/22 count without losing any call; safe-zone bypasses still count. */
static void test_touch_counter_after_screen_transition(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    cfg.features = 0u;
    vt_engine_t eng;
    vt_engine_init(&eng, &cfg);
    vt_engine_set_screen_on(&eng, false);
    vt_touch_event_t ev = {1000000ULL, 0, VT_ACTION_DOWN, 540.0f, 1200.0f, 0.5f, 20.0f};
    vt_touch_output_t out;
    for (uint32_t i = 0u; i < 22u; ++i) {
        if (i == 3u) vt_engine_set_screen_on(&eng, true);
        ev.timestamp_us += 20000ULL;
        ev.action = (i == 0u) ? VT_ACTION_DOWN : ((i == 21u) ? VT_ACTION_UP : VT_ACTION_MOVE);
        vt_engine_process_touch(&eng, &ev, &out);
        if (i < 3u) {
            assert(out.decision == VT_DECISION_BYPASS_DISABLED);
            assert((out.flags & VT_OUT_FLAG_ZERO_DRAIN) != 0u);
            assert(eng.tel.total_events == 0ULL);
        } else {
            assert(eng.tel.total_events == (uint64_t)(i - 2u));
        }
    }
    assert(eng.tel.total_events == 19ULL);
    ev.y = 1.0f;
    vt_engine_process_touch(&eng, &ev, &out);
    assert(out.decision == VT_DECISION_BYPASS_SAFE_ZONE);
    assert(eng.tel.total_events == 20ULL);
    printf("  [unit-touch-count] 22 real engine calls: 3 Zero-Drain + 19 counted; safe-zone counts too OK\n");
}

int main(void) {
    test_touch_counter_after_screen_transition();
    test_state_budget();
    test_one_euro_deadband_and_prediction();
    test_lif_duplicate_and_up_safety();
    test_pino_thermal_pde();
    test_dbscan_and_ternary_policy();
    test_safety_exclusion_and_rollback();
    test_emergency_chord_and_zero_drain();
    test_afk_guard_pickup_discharge();
    test_v2_vsync_extrapolation();
    test_v2_ghost_mirror_disentangler();
    test_v2_mezo_and_heat_hysteresis();
    test_v220_profile_adpf_and_arrhenius();
    printf("[PASS] All C11 unit tests (v2.2.0) passed!\n");
    return 0;
}
