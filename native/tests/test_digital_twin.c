#define _POSIX_C_SOURCE 199309L
#include "vt_engine.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include <time.h>

static vt_engine_t g_eng;

static uint64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

/* Deterministic pseudo-random helper (zero heap, repeatable CI) */
static uint32_t xorshift32(uint32_t *state) {
    uint32_t x = *state;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    *state = x;
    return x;
}

/* Profile 1: Replacement 5-point panel (320B FIFO) overheating at 40.5°C */
static void run_profile_replacement_5pt(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);
    vt_engine_update_thermal(&g_eng, 100000ULL, 40.5f, 1800.0f, false);

    uint32_t real_total = 0u, real_blocked = 0u;
    uint32_t dup_total = 0u, dup_blocked = 0u;
    uint64_t t_us = 200000ULL;
    vt_touch_output_t out;

    /* 200 real gameplay swipes + redundant identical SPI duplicates */
    for (int frame = 0; frame < 600; ++frame) {
        float x = 200.0f + (float)(frame % 120) * 5.0f;
        float y = 1400.0f + sinf((float)frame * 0.1f) * 80.0f;
        vt_touch_event_t real_ev = {t_us, 0, (frame == 0) ? VT_ACTION_DOWN : VT_ACTION_MOVE, x, y, 0.5f, 22.0f};
        vt_engine_process_touch(&g_eng, &real_ev, &out);
        real_total++;
        if (out.decision != VT_DECISION_PASS && out.decision != VT_DECISION_BYPASS_FAIL_OPEN) {
            real_blocked++;
        }

        /* Redundant duplicate coordinate emitted 600 us later */
        vt_touch_event_t dup_ev = {t_us + 600ULL, 0, VT_ACTION_MOVE, x, y, 0.5f, 22.0f};
        vt_engine_process_touch(&g_eng, &dup_ev, &out);
        dup_total++;
        if (out.decision == VT_DECISION_DROP_DUPLICATE) {
            dup_blocked++;
        }
        t_us += 16666ULL; /* 60Hz frame */
    }

    float real_block_pct = (100.0f * (float)real_blocked) / (float)real_total;
    float dup_reject_pct = (100.0f * (float)dup_blocked) / (float)dup_total;
    printf("  [twin-5pt]  real_blocked=%.2f%% (target <1%%) | dup_rejected=%.1f%%\n",
           real_block_pct, dup_reject_pct);
    assert(real_block_pct < 1.0f);
    assert(dup_reject_pct > 90.0f);
}

/* Profile 2: Cracked glass emitting 100 Hz ghost spikes on upper-right corner */
static void run_profile_cracked_glass_100hz(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_REPLACEMENT_5PT);
    vt_engine_init(&g_eng, &cfg);
    vt_engine_update_thermal(&g_eng, 100000ULL, 39.0f, 1200.0f, false);

    uint32_t rng = 0xC0FFEE42u;
    uint32_t ghost_total = 0u, ghost_blocked = 0u;
    uint32_t real_total = 0u, real_blocked = 0u;
    vt_touch_output_t out;

    /* Inject 100Hz ghost storm (every 10ms) with normal human taps far away every 180ms */
    uint64_t t_us = 200000ULL;
    for (int i = 0; i < 400; ++i) {
        float gx = 920.0f + (float)(xorshift32(&rng) % 24u);
        float gy = 480.0f + (float)(xorshift32(&rng) % 24u);
        vt_touch_event_t gdown = {t_us, 4, VT_ACTION_DOWN, gx, gy, 0.25f, 14.0f};
        vt_engine_process_touch(&g_eng, &gdown, &out);
        ghost_total++;
        if (out.decision == VT_DECISION_DROP_GHOST_SPIKE) {
            ghost_blocked++;
        }
        /* Interleave a realistic thumb swipe at 180ms intervals (wait 60ms away from storm burst) */
        if (i > 0 && (i % 18) == 0) {
            vt_touch_event_t rmove = {t_us + 2000ULL, 0, VT_ACTION_MOVE, 240.0f + (float)(i % 50), 1750.0f, 0.65f, 24.0f};
            vt_engine_process_touch(&g_eng, &rmove, &out);
            real_total++;
            if (out.decision != VT_DECISION_PASS && out.decision != VT_DECISION_BYPASS_FAIL_OPEN) {
                real_blocked++;
            }
        }
        t_us += 10000ULL; /* 100Hz ghost spike */
    }

    float ghost_reject_pct = (100.0f * (float)ghost_blocked) / (float)ghost_total;
    float real_block_pct = (100.0f * (float)real_blocked) / (float)(real_total ? real_total : 1u);
    printf("  [twin-crack] ghost_100hz_rejected=%.1f%% | real_blocked=%.2f%%\n",
           ghost_reject_pct, real_block_pct);
    assert(ghost_reject_pct > 80.0f);
    assert(real_block_pct < 1.0f);
}

/* Profile 3: OEM 120 Hz panel with sweat/raindrop large-contact interference */
static void run_profile_oem_120hz_wet(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_OEM_10PT);
    vt_engine_init(&g_eng, &cfg);

    uint32_t wet_total = 0u, wet_blocked = 0u;
    uint32_t real_total = 0u, real_blocked = 0u;
    vt_touch_output_t out;
    uint64_t t_us = 100000ULL;

    for (int i = 0; i < 600; ++i) {
        /* Real clean finger moves (120Hz = 8.33ms) */
        vt_touch_event_t r = {
            t_us, 0, (i == 0) ? VT_ACTION_DOWN : VT_ACTION_MOVE,
            300.0f + (float)i * 0.8f, 1600.0f + sinf((float)i * 0.08f) * 20.0f,
            0.48f, 22.0f
        };
        vt_engine_process_touch(&g_eng, &r, &out);
        real_total++;
        if (out.decision != VT_DECISION_PASS && out.decision != VT_DECISION_BYPASS_FAIL_OPEN) {
            real_blocked++;
        }

        /* Every 6th frame inject a wet palm/raindrop contact (large major axis) */
        if ((i % 6) == 3) {
            vt_touch_event_t wet = {
                t_us + 2000ULL, 3, VT_ACTION_DOWN,
                980.0f, 1650.0f, 0.90f, 128.0f
            };
            vt_engine_process_touch(&g_eng, &wet, &out);
            wet_total++;
            if (out.decision == VT_DECISION_DROP_PALM_WET) {
                wet_blocked++;
            }
        }
        t_us += 8333ULL;
    }

    float wet_reject_pct = (100.0f * (float)wet_blocked) / (float)wet_total;
    float real_block_pct = (100.0f * (float)real_blocked) / (float)real_total;
    printf("  [twin-120hz] wet_palm_rejected=%.1f%% | real_blocked=%.2f%%\n",
           wet_reject_pct, real_block_pct);
    assert(wet_reject_pct == 100.0f);
    assert(real_block_pct < 1.0f);
}

/* Latency benchmark on 200,000 events */
static void benchmark_latency(void) {
    vt_config_t cfg;
    vt_config_init_default(&cfg, VT_PROFILE_OEM_10PT);
    vt_engine_init(&g_eng, &cfg);

    const uint32_t N = 200000u;
    vt_touch_event_t ev = {100000ULL, 0, VT_ACTION_DOWN, 540.0f, 1200.0f, 0.5f, 20.0f};
    vt_touch_output_t out;
    vt_engine_process_touch(&g_eng, &ev, &out);

    uint64_t t0 = now_ns();
    for (uint32_t i = 1u; i <= N; ++i) {
        ev.timestamp_us = 100000ULL + (uint64_t)i * 8333ULL;
        ev.action = VT_ACTION_MOVE;
        ev.x = 300.0f + (float)(i & 255u) * 2.0f;
        ev.y = 1200.0f + (float)((i >> 2) & 127u);
        vt_engine_process_touch(&g_eng, &ev, &out);
    }
    uint64_t t1 = now_ns();
    double ns_per_event = (double)(t1 - t0) / (double)N;
    printf("  [bench] %u events | avg latency = %.1f ns/event (%.3f us/event) | state=%u B\n",
           N, ns_per_event, ns_per_event / 1000.0, vt_engine_state_size_bytes());
    assert(ns_per_event < 1000.0); /* Strict < 1 us hot-path budget */
}

int main(void) {
    run_profile_replacement_5pt();
    run_profile_cracked_glass_100hz();
    run_profile_oem_120hz_wet();
    benchmark_latency();
    printf("[PASS] Tier 1 Faulty-Screen Digital Twin passed!\n");
    return 0;
}
