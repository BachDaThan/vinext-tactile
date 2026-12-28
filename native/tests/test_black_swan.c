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

/* The inherited suite had named BS-1/2/3/8/9/10; make previously
 * unnumbered v2 safety contracts explicit as BS-4..7 without removing cases. */
static void disaster_4_to_7_safety_contracts(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    cfg.features = VT_FEAT_ONE_EURO | VT_FEAT_PREDICTOR | VT_FEAT_VSYNC_LOCK;
    vt_engine_t near, far;
    vt_engine_init(&near, &cfg);
    vt_engine_init(&far, &cfg);
    vt_touch_output_t a, b;
    for (uint64_t i = 0ULL; i < 200ULL; ++i) {
        vt_touch_event_t ev = {100000ULL + i * 16000ULL, 0, i ? VT_ACTION_MOVE : VT_ACTION_DOWN,
                              200.0f + (float)(i % 50ULL) * 8.0f, 1200.0f, 0.7f, 22.0f};
        vt_engine_process_touch_vsync(&near, &ev, ev.timestamp_us + 1000ULL, &a);
        vt_engine_process_touch_vsync(&far, &ev, ev.timestamp_us + 16000ULL, &b);
        assert(a.decision == VT_DECISION_PASS && b.decision == VT_DECISION_PASS);
        assert(vt_is_finite_f(a.predicted_x) && vt_is_finite_f(b.predicted_x));
        assert(fabsf(a.predicted_x - a.filtered_x) <= fabsf(b.predicted_x - b.filtered_x) + 0.01f);
    }
    printf("  [BS-4] 200 flicks: VSync 1ms lead never exceeds 16ms lead, finite output OK\n");

    cfg.features = VT_FEAT_GHOST_MIRROR;
    vt_engine_init(&g_eng, &cfg);
    vt_touch_event_t real = {100000ULL, 0, VT_ACTION_DOWN, 200.0f, 1200.0f, 0.7f, 22.0f};
    vt_touch_event_t ghost = {101000ULL, 1, VT_ACTION_DOWN, 880.0f, 1200.0f, 0.25f, 16.0f};
    vt_engine_process_touch(&g_eng, &real, &a); assert(a.decision == VT_DECISION_PASS);
    vt_engine_process_touch(&g_eng, &ghost, &a); assert(a.decision == VT_DECISION_DROP_GHOST_MIRROR);
    real.pointer_id = 2; real.timestamp_us = 102000ULL; real.x = 820.0f; real.y = 1700.0f;
    vt_engine_process_touch(&g_eng, &real, &a); assert(a.decision == VT_DECISION_PASS);
    ghost.timestamp_us = 103000ULL; ghost.action = VT_ACTION_UP;
    vt_engine_process_touch(&g_eng, &ghost, &a); assert(a.decision == VT_DECISION_PASS);
    printf("  [BS-5] Weak mirrored ghost rejected; asymmetric real thumb and UP preserved\n");

    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);
    vt_engine_update_thermal(&g_eng, 1000000ULL, 36.4f, -500.0f, false);
    for (uint64_t i = 1ULL; i <= 100ULL; ++i) {
        vt_engine_notify_manual_discharge(&g_eng, 1000000ULL + i * 3000000ULL);
        assert(g_eng.mezo.beta >= 0.004f && g_eng.mezo.beta <= 0.060f);
        assert(g_eng.mezo.tau_ms >= 8.0f && g_eng.mezo.tau_ms <= 28.0f);
    }
    assert(g_eng.mezo.update_count == 100ULL);
    vt_engine_reset_mezo(&g_eng);
    assert(g_eng.mezo.beta == cfg.beta && g_eng.mezo.tau_ms == VT_LIF_TAU_MS);
    printf("  [BS-6] 100 thermal/manual MeZO updates bounded; explicit reset restores defaults\n");

    /* Screen-off bypass must not allocate/track new touches; emergency remains
     * available after wake even with invalid thermal telemetry. */
    vt_engine_set_screen_on(&g_eng, false);
    real.timestamp_us = 400000000ULL; real.action = VT_ACTION_MOVE;
    vt_engine_process_touch(&g_eng, &real, &a);
    assert(a.decision == VT_DECISION_BYPASS_DISABLED && (a.flags & VT_OUT_FLAG_ZERO_DRAIN));
    vt_engine_update_thermal_adpf(&g_eng, 401000000ULL, NAN, INFINITY, false, NAN);
    assert(vt_is_finite_f(g_eng.pino.ic_temp_c) && !g_eng.pino.headroom_valid);
    vt_engine_set_screen_on(&g_eng, true);
    assert(!vt_engine_update_volume_keys(&g_eng, 402000ULL, true, true));
    assert(vt_engine_update_volume_keys(&g_eng, 403500ULL, true, true));
    real.timestamp_us = 404000000ULL;
    vt_engine_process_touch(&g_eng, &real, &a);
    assert(a.decision == VT_DECISION_BYPASS_FAIL_OPEN && (a.flags & VT_OUT_FLAG_EMERGENCY_BYPASS));
    printf("  [BS-7] Screen-off/wake + invalid telemetry preserves 1.5s emergency fail-open\n");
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

/* BS-10: Galaxy M51 field bug reproduction — 5-pt 320B FIFO, 34C -> 39.1C ramp
 * Retained storm scenario: v2.2 preheat/latch now engage earlier, at 35.8C/36.2C
 * with 18s cooldown (no spamming), ghost storm heavily dropped, real touches blocked <1%. */
static void disaster_10_galaxy_m51_39c_match(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    cfg.max_pointers = 5u;
    cfg.fifo_capacity_b = 320u;

    vt_engine_t eng;
    vt_engine_init(&eng, &cfg);

    vt_touch_output_t out;
    uint64_t t_us = 1000000ULL;

    /* Early game: 34.0C cool — latch off, pre-heat 0 */
    vt_engine_update_thermal(&eng, t_us, 34.0f, -900.0f, false);
    float pre_34 = vt_heat_hyst_preheat_tighten(&eng.heat_hyst, 34.0f, 5u);
    assert(pre_34 == 0.0f);
    assert(eng.heat_hyst.engaged == 0u);

    /* Mid game: 37.3C — v2.2 replacement latch must already be ON. */
    t_us += 2000000ULL;
    vt_engine_update_thermal(&eng, t_us, 37.3f, -1500.0f, false);
    float pre_373 = vt_heat_hyst_preheat_tighten(&eng.heat_hyst, 37.3f, 5u);
    assert(pre_373 > 0.05f);
    assert(eng.heat_hyst.engaged == 1u); /* v2.2: replacement latch already engaged at 36.2C */

    /* Late game: Galaxy M51 exact reading — Battery 39.1C, predicted IC ~38.6C */
    for (int s = 0; s < 6; ++s) {
        t_us += 1000000ULL;
        vt_engine_update_thermal(&eng, t_us, 39.1f, -2100.0f, false);
    }
    assert(eng.heat_hyst.engaged == 1u);

    int auto_flush_flags = 0;
    int real_total = 0;
    int real_blocked = 0;
    int ghost_dropped = 0;
    int ghost_total = 0;

    /* 20 simulated seconds of Liên Quân combat: real joystick + 100Hz ghost spike bursts (10ms) */
    for (int i = 0; i < 400; ++i) {
        t_us += 50000ULL; /* 50ms -> total 20s spanning >18s cooldown */
        vt_touch_event_t real_ev = {
            .timestamp_us = t_us,
            .pointer_id = 0,
            .action = (i == 0) ? VT_ACTION_DOWN : VT_ACTION_MOVE,
            .x = 210.0f + (float)(i % 12) * 4.0f,
            .y = 1650.0f - (float)(i % 8) * 3.0f,
            .pressure = 0.65f,
            .touch_major = 24.0f
        };
        vt_engine_process_touch(&eng, &real_ev, &out);
        real_total++;
        if (out.decision != VT_DECISION_PASS && out.decision != VT_DECISION_BYPASS_SAFE_ZONE) {
            real_blocked++;
        }
        if (out.flags & VT_OUT_FLAG_FLUSH_RECOMMENDED) {
            auto_flush_flags++;
        }

        /* 100Hz ghost spike burst (2 rapid spikes spaced 8ms) on pointers 1..4 */
        for (int g = 0; g < 2; ++g) {
            vt_touch_event_t ghost_ev = {
                .timestamp_us = t_us + 2000ULL + (uint64_t)(g * 8000),
                .pointer_id = 1 + ((i * 2 + g) % 4),
                .action = VT_ACTION_DOWN,
                .x = 890.0f,
                .y = 540.0f,
                .pressure = 0.28f,
                .touch_major = 14.0f
            };
            vt_engine_process_touch(&eng, &ghost_ev, &out);
            ghost_total++;
            if (out.decision == VT_DECISION_DROP_GHOST_SPIKE ||
                out.decision == VT_DECISION_DROP_DUPLICATE ||
                out.decision == VT_DECISION_DROP_GHOST_MIRROR) {
                ghost_dropped++;
            }
        }
    }

    float real_block_pct = 100.0f * (float)real_blocked / (float)real_total;
    assert(real_block_pct < 1.0f);
    assert(auto_flush_flags >= 2); /* initial trigger + second after 18s cooldown */
    assert(auto_flush_flags <= 3); /* cooldown prevented storm-spamming */
    if (ghost_dropped < (ghost_total * 85) / 100) {
        fprintf(stderr, "BS-10 ghost_dropped=%d/%d (%.1f%%)\n", ghost_dropped, ghost_total, 100.0f * (float)ghost_dropped / (float)ghost_total);
    }
    assert(ghost_dropped >= (ghost_total * 85) / 100);
    printf("  [BS-10] Galaxy M51 39.1C (5pt 320B): pre37=%.2f auto_flush=%d ghost_drop=%d/%d real_block=%.2f%%\n",
           pre_373, auto_flush_flags, ghost_dropped, ghost_total, real_block_pct);
}

/* BS-11: deterministic M51 5pt / 320 B mild-heat ramp, in both light daily
 * policy and full game policy. Native flags request Tier-1 only; Android tests
 * check actual coordinator duration/flash policy, not a fictitious C gesture. */
static void disaster_11_m51_mild_heat(void) {
    for (unsigned int mode = 0u; mode < 2u; ++mode) {
        vt_config_t cfg;
        vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
        if (mode == 0u) cfg.features = VT_FEAT_ONE_EURO | VT_FEAT_LIF_FIFO |
            VT_FEAT_PINO_THERMAL | VT_FEAT_HEAT_HYST;
        vt_engine_t eng;
        vt_engine_init(&eng, &cfg);
        assert(eng.cfg.max_pointers == 5u && eng.cfg.fifo_capacity_b == 320u);
        vt_touch_output_t out;
        uint64_t t = 1000000ULL;
        uint64_t first_flush = 0ULL;
        unsigned int flushes = 0u, real_total = 0u, real_blocked = 0u;
        const float temps[] = {35.8f, 35.9f, 36.0f, 36.1f, 36.2f, 36.3f, 36.4f};
        for (unsigned int k = 0u; k < sizeof(temps) / sizeof(temps[0]); ++k) {
            vt_engine_update_thermal(&eng, t, temps[k], -300.0f, false);
            assert(vt_heat_hyst_preheat_tighten(&eng.heat_hyst, temps[k], 5u) > 0.0f);
            assert((eng.heat_hyst.engaged != 0u) == (k >= 4u));
            for (unsigned int tap = 0u; tap < 5u; ++tap) {
                for (unsigned int end = 0u; end < 2u; ++end) {
                    vt_touch_event_t ev = {t, 0, end ? VT_ACTION_UP : VT_ACTION_DOWN,
                        240.0f + (float)tap * 80.0f, 1400.0f, 0.65f, 24.0f};
                    vt_engine_process_touch(&eng, &ev, &out);
                    real_total++;
                    if (out.decision != VT_DECISION_PASS) real_blocked++;
                    assert(out.flags & VT_OUT_FLAG_THERMAL_THROTTLE);
                    assert(out.buffer_pressure <= 1.0f);
                    if (out.flags & VT_OUT_FLAG_FLUSH_RECOMMENDED) {
                        assert(temps[k] >= 36.2f);
                        first_flush = t;
                        flushes++;
                    }
                    t += end ? 180000ULL : 20000ULL; /* 5 real taps/sec */
                }
            }
        }
        assert(first_flush != 0ULL && flushes == 1u);
        vt_touch_event_t up = {first_flush + 17999000ULL, 0, VT_ACTION_UP,
                              500.0f, 1400.0f, 0.65f, 24.0f};
        vt_engine_process_touch(&eng, &up, &out);
        assert(!(out.flags & VT_OUT_FLAG_FLUSH_RECOMMENDED));
        up.timestamp_us = first_flush + 18000000ULL;
        vt_engine_process_touch(&eng, &up, &out);
        assert(out.flags & VT_OUT_FLAG_FLUSH_RECOMMENDED);
        flushes++;
        assert(real_blocked == 0u);
        assert(eng.safety.watchdog_trips == 0ULL && !eng.safety.emergency_bypass);
        printf("  [BS-11:%s] 5pt FIFO=320B 35.8->36.4C: preheat@35.8 latch@36.2 "
               "Tier1-request cooldown=18000ms requests=%u real_block=%.2f%% (%u/%u)\n",
               mode ? "RANKED_GAME" : "DAILY_READING", flushes,
               100.0f * (float)real_blocked / (float)real_total, real_blocked, real_total);
    }
}

int main(void) {
    disaster_1_storm_and_heat();
    disaster_2_lockup_rescue();
    disaster_3_afk_table_and_pickup();
    disaster_4_to_7_safety_contracts();
    disaster_10_galaxy_m51_39c_match();
    disaster_11_m51_mild_heat();
    hidden_edge_case_suite();
    printf("[PASS] All Black-Swan & Hidden Edge-Case tests passed!\n");
    return 0;
}
