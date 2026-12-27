#include "vt_engine.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>

static vt_engine_t g_eng;

/* Black-Swan Disaster 1: 5pt replacement screen (320B FIFO) hammered 50 taps/sec + 100Hz ghost spikes at 41°C
 * while a real player keeps moving the MOBA left-thumb joystick. */
static void disaster_1_storm_and_heat(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);
    /* Phone warms up to 41°C over 8 seconds of gameplay before the noise storm strikes */
    for (int s = 1; s <= 8; ++s) {
        vt_engine_update_thermal(&g_eng, (uint64_t)s * 1000000ULL, 41.0f, 2500.0f, false);
    }

    vt_touch_output_t out;
    uint32_t storm_dropped = 0u, storm_passed = 0u;
    uint32_t real_total = 0u, real_blocked = 0u;
    uint64_t t_us = 9000000ULL;

    /* 50 taps/sec + 100Hz ghost spikes (every 10ms) for 1 second alongside active left-thumb joystick */
    for (int i = 0; i < 100; ++i) {
        if ((i % 3) == 0) {
            vt_touch_event_t joy = {
                t_us, 0, (i == 0) ? VT_ACTION_DOWN : VT_ACTION_MOVE,
                220.0f + (float)(i % 15) * 3.0f, 1780.0f, 0.65f, 24.0f
            };
            vt_engine_process_touch(&g_eng, &joy, &out);
            real_total++;
            if (out.decision != VT_DECISION_PASS && out.decision != VT_DECISION_BYPASS_FAIL_OPEN) {
                real_blocked++;
            }
        }

        vt_touch_event_t storm = {
            t_us + 2000ULL, 1 + (i % 4), VT_ACTION_DOWN,
            880.0f + (float)(i % 10) * 2.0f, 520.0f + (float)(i % 8) * 2.0f,
            0.35f, 16.0f
        };
        vt_engine_process_touch(&g_eng, &storm, &out);
        if (out.decision == VT_DECISION_DROP_GHOST_SPIKE || out.decision == VT_DECISION_DROP_DUPLICATE) {
            storm_dropped++;
        } else {
            storm_passed++;
        }
        assert(out.buffer_pressure <= 1.0f);
        assert(vt_is_finite_f(out.filtered_x) && vt_is_finite_f(out.filtered_y));
        t_us += 10000ULL;
    }

    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_eng, &tel);
    printf("  [BS-1] 50cps+100Hz @ 41C: storm_dropped=%u storm_passed=%u real_blocked=%u/%u ic=%.1fC fifo=%.2f watchdog=%llu\n",
           storm_dropped, storm_passed, real_blocked, real_total, tel.ic_temp_c, tel.buffer_pressure, (unsigned long long)tel.watchdog_trips);
    assert(storm_dropped >= 90u);
    assert(real_blocked == 0u);
    assert(tel.ic_temp_c >= 38.0f);
}

/* Black-Swan Disaster 2: Extreme continuous blocking triggers 200ms Watchdog Fail-Open & VolUp+VolDown rescue */
static void disaster_2_lockup_rescue(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);

    vt_touch_output_t out;
    bool watchdog_fired = false;
    /* Feed continuous palm-sized blocked events for 300ms */
    for (int i = 0; i <= 30; ++i) {
        vt_touch_event_t ev = {
            100000ULL + (uint64_t)i * 10000ULL, 0, VT_ACTION_MOVE,
            540.0f, 1200.0f, 1.2f, 160.0f
        };
        vt_engine_process_touch(&g_eng, &ev, &out);
        if (out.decision == VT_DECISION_BYPASS_FAIL_OPEN &&
            (out.flags & VT_OUT_FLAG_WATCHDOG_TRIPPED) != 0u) {
            watchdog_fired = true;
            break;
        }
    }
    assert(watchdog_fired);

    /* Reset watchdog, then test emergency hardware chord Volume Up + Volume Down (1.5s) */
    vt_engine_reset_safety(&g_eng);
    assert(!vt_engine_update_volume_keys(&g_eng, 5000ULL, true, true));
    assert(vt_engine_update_volume_keys(&g_eng, 6500ULL, true, true));

    vt_touch_event_t ev2 = {7000000ULL, 0, VT_ACTION_DOWN, 540.0f, 1200.0f, 1.5f, 180.0f};
    vt_engine_process_touch(&g_eng, &ev2, &out);
    assert(out.decision == VT_DECISION_BYPASS_FAIL_OPEN);
    assert((out.flags & VT_OUT_FLAG_EMERGENCY_BYPASS) != 0u);
    printf("  [BS-2] Watchdog 200ms fail-open & VolUp+VolDown 1.5s rescue OK\n");
}

/* Black-Swan Disaster 3: Mid-MOBA phone placed flat on table (AFK), then picked up */
static void disaster_3_afk_table_and_pickup(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);
    vt_engine_update_thermal(&g_eng, 100000ULL, 41.0f, 900.0f, false);

    /* Simulate 10 seconds resting flat on table (accel 0:0:9.8) */
    uint64_t t = 1000000ULL;
    for (int i = 0; i < 50; ++i) {
        vt_engine_update_imu(&g_eng, t, 0.0f, 0.0f, 9.8f, 0.0f, 0.0f, 0.0f, false);
        t += 200000ULL;
    }
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_eng, &tel);
    assert(tel.afk_active == 1u);

    /* Simulate user returning and picking phone up */
    bool discharge = false;
    for (int i = 0; i < 10; ++i) {
        if (vt_engine_update_imu(&g_eng, t, 3.5f, 5.1f, 6.2f, 1.2f, 1.1f, 0.6f, false)) {
            discharge = true;
            break;
        }
        t += 50000ULL;
    }
    assert(discharge);
    vt_engine_get_telemetry(&g_eng, &tel);
    assert(tel.afk_active == 0u);
    printf("  [BS-3] AFK table lock -> pickup 150ms discharge trigger OK\n");
}

/* Hidden Edge-Case Suite: NaN/Inf, negative/huge pointer IDs, clock backwards, extreme temp */
static void hidden_edge_case_suite(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_OEM_10PT);
    vt_engine_init(&g_eng, &cfg);

    float nan_v = NAN;
    float inf_v = INFINITY;
    vt_touch_output_t out;

    /* 1. NaN / Inf coordinate poisoning */
    vt_touch_event_t bad1 = {1000ULL, 0, VT_ACTION_DOWN, nan_v, 500.0f, 0.5f, 20.0f};
    vt_touch_event_t bad2 = {2000ULL, 0, VT_ACTION_MOVE, 500.0f, inf_v, 0.5f, 20.0f};
    vt_touch_event_t bad3 = {3000ULL, 0, VT_ACTION_MOVE, 500.0f, 500.0f, nan_v, 20.0f};
    vt_touch_event_t bad4 = {4000ULL, 0, 99u, 500.0f, 500.0f, 0.5f, 20.0f};
    vt_engine_process_touch(&g_eng, &bad1, &out); assert(out.decision == VT_DECISION_INVALID_INPUT);
    vt_engine_process_touch(&g_eng, &bad2, &out); assert(out.decision == VT_DECISION_INVALID_INPUT);
    vt_engine_process_touch(&g_eng, &bad3, &out); assert(out.decision == VT_DECISION_INVALID_INPUT);
    vt_engine_process_touch(&g_eng, &bad4, &out); assert(out.decision == VT_DECISION_INVALID_INPUT);

    /* 2. Negative & huge pointer IDs (two separate fingers) */
    vt_touch_event_t neg_id = {5000ULL, -42, VT_ACTION_DOWN, 500.0f, 1200.0f, 0.5f, 20.0f};
    vt_touch_event_t big_id = {6000ULL, 999999, VT_ACTION_DOWN, 800.0f, 1600.0f, 0.5f, 20.0f};
    vt_engine_process_touch(&g_eng, &neg_id, &out); assert(out.decision == VT_DECISION_PASS);
    vt_engine_process_touch(&g_eng, &big_id, &out); assert(out.decision == VT_DECISION_PASS);

    /* 3. Backwards timestamp & zero dt */
    vt_touch_event_t rev_ts = {1000ULL, -42, VT_ACTION_MOVE, 505.0f, 1205.0f, 0.5f, 20.0f};
    vt_engine_process_touch(&g_eng, &rev_ts, &out);
    assert(vt_is_finite_f(out.filtered_x) && vt_is_finite_f(out.predicted_x));

    /* 4. Extreme battery temperature & current spikes */
    vt_engine_update_thermal(&g_eng, 20000ULL, -50.0f, 999999.0f, true);
    vt_engine_update_thermal(&g_eng, 30000ULL, NAN, INFINITY, false);
    vt_telemetry_t tel;
    vt_engine_get_telemetry(&g_eng, &tel);
    assert(vt_is_finite_f(tel.ic_temp_c) && tel.ic_temp_c >= -20.0f && tel.ic_temp_c <= 85.0f);

    /* 5. 20-minute simulated MOBA joystick hold (12000 move samples at 10Hz) */
    uint64_t t_us = 100000ULL;
    for (int i = 0; i < 12000; ++i) {
        float ang = (float)i * 0.05f;
        vt_touch_event_t j = {
            t_us, 7, (i == 0) ? VT_ACTION_DOWN : VT_ACTION_MOVE,
            210.0f + cosf(ang) * 40.0f, 1850.0f + sinf(ang) * 40.0f, 0.6f, 24.0f
        };
        vt_engine_process_touch(&g_eng, &j, &out);
        assert(out.decision == VT_DECISION_PASS);
        assert(vt_is_finite_f(out.filtered_x) && vt_is_finite_f(out.filtered_y));
        t_us += 100000ULL;
    }

    printf("  [EDGE] Hidden edge-case suite (NaN/Inf, bogus IDs, rev-ts, extreme heat, 20m MOBA hold) OK\n");
}

int main(void) {
    disaster_1_storm_and_heat();
    disaster_2_lockup_rescue();
    disaster_3_afk_table_and_pickup();
    hidden_edge_case_suite();
    printf("[PASS] All Black-Swan & Hidden Edge-Case tests passed!\n");
    return 0;
}
