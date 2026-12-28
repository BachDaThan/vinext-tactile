#include "vt_pino_thermal.h"
#include <string.h>
#include <math.h>

/* Explicit 1D heat diffusion parameters (graphite spreader, CFL stable: r <= 0.48) */
#define VT_PDE_DIFFUSIVITY_R   0.42f
#define VT_PDE_AMBIENT_C       27.0f
#define VT_PDE_COOL_RATE       0.0003f

void vt_pino_thermal_reset(vt_pino_thermal_state_t *st, float ambient_c) {
    memset(st, 0, sizeof(*st));
    float init_t = vt_clampf(vt_is_finite_f(ambient_c) ? ambient_c : 30.0f, 10.0f, 55.0f);
    for (uint32_t i = 0u; i < VT_PINO_NODES; ++i) {
        st->temp_mesh[i] = init_t;
    }
    st->battery_temp_c = init_t;
    st->ic_temp_c = init_t;
    st->thermal_tighten = 0.0f;
    st->battery_aging_factor = vt_pino_battery_aging_factor(init_t);
}

static void step_pde(vt_pino_thermal_state_t *st, int substeps) {
    float next[VT_PINO_NODES];
    /* Joule heating offset from battery discharge/charge current (I^2 * R approximation) */
    float abs_ma = vt_absf(st->battery_current_ma);
    float joule_boost = vt_clampf((abs_ma / 2500.0f) * (st->charging ? 1.8f : 1.0f), 0.0f, 5.5f);
    float src_temp = vt_clampf(st->battery_temp_c + joule_boost, -20.0f, 85.0f);

    for (int s = 0; s < substeps; ++s) {
        next[0] = src_temp;
        for (uint32_t i = 1u; i < VT_PINO_NODES - 1u; ++i) {
            float lap = st->temp_mesh[i - 1u] - 2.0f * st->temp_mesh[i] + st->temp_mesh[i + 1u];
            float cool = VT_PDE_COOL_RATE * (st->temp_mesh[i] - VT_PDE_AMBIENT_C);
            next[i] = st->temp_mesh[i] + VT_PDE_DIFFUSIVITY_R * lap - cool;
        }
        /* Display IC boundary node couples softly to ambient glass dissipation */
        float last = st->temp_mesh[VT_PINO_NODES - 1u];
        float prev = st->temp_mesh[VT_PINO_NODES - 2u];
        float glass_cool = (VT_PDE_COOL_RATE * 1.4f) * (last - VT_PDE_AMBIENT_C);
        next[VT_PINO_NODES - 1u] = last + VT_PDE_DIFFUSIVITY_R * (prev - last) - glass_cool;

        for (uint32_t i = 0u; i < VT_PINO_NODES; ++i) {
            st->temp_mesh[i] = vt_clampf(next[i], -20.0f, 85.0f);
        }
    }

    /* Blend predicted peak between node N-1 (display IC) and battery surge lead */
    float ic_node = st->temp_mesh[VT_PINO_NODES - 1u];
    float mid_node = st->temp_mesh[VT_PINO_NODES / 2u];
    float lead_pred = 0.55f * ic_node + 0.25f * mid_node + 0.20f * st->battery_temp_c + 0.30f * joule_boost;
    st->ic_temp_c = vt_clampf(lead_pred, -20.0f, 85.0f);

    /* Proactively tighten filters starting at 35°C, max at 44°C (before >=38°C spike) */
    st->thermal_tighten = vt_clampf((st->ic_temp_c - 35.0f) / 9.0f, 0.0f, 1.0f);
}

void vt_pino_thermal_update(
    vt_pino_thermal_state_t *st,
    uint64_t now_us,
    float battery_temp_c,
    float current_ma,
    uint8_t charging
) {
    if (!vt_is_finite_f(battery_temp_c)) {
        battery_temp_c = st->battery_temp_c;
    }
    if (!vt_is_finite_f(current_ma)) {
        current_ma = 0.0f;
    }
    st->battery_temp_c = vt_clampf(battery_temp_c, -20.0f, 85.0f);
    st->battery_current_ma = vt_clampf(current_ma, -15000.0f, 15000.0f);
    st->charging = charging ? 1u : 0u;
    st->battery_aging_factor = vt_pino_battery_aging_factor(st->battery_temp_c);

    int substeps = 24;
    if (st->last_step_us > 0ULL && now_us > st->last_step_us) {
        uint64_t dt_ms = (now_us - st->last_step_us) / 1000ULL;
        if (dt_ms > 5000ULL) substeps = 96;
        else if (dt_ms > 1000ULL) substeps = 64;
        else if (dt_ms > 200ULL) substeps = 32;
    }
    st->last_step_us = now_us;
    step_pde(st, substeps);
}

float vt_pino_battery_aging_factor(float battery_temp_c) {
    if (!vt_is_finite_f(battery_temp_c)) return 1.0f;
    /* Cold telemetry path only: one libm call per battery sample, never per touch. */
    return exp2f((vt_clampf(battery_temp_c, -20.0f, 85.0f) - 25.0f) / 10.0f);
}

void vt_pino_thermal_set_headroom(vt_pino_thermal_state_t *st, uint64_t now_us, float headroom) {
    st->headroom_valid = (uint8_t)(vt_is_finite_f(headroom) && headroom >= 0.0f);
    st->thermal_headroom = st->headroom_valid ? vt_clampf(headroom, 0.0f, 4.0f) : 0.0f;
    st->headroom_sample_us = now_us;
}

void vt_pino_thermal_tick(vt_pino_thermal_state_t *st, uint64_t now_us) {
    if (st->headroom_valid && (now_us < st->headroom_sample_us ||
        now_us - st->headroom_sample_us > VT_ADPF_MAX_AGE_US)) {
        st->headroom_valid = 0u;
        st->thermal_headroom = 0.0f;
    }
    if (st->last_step_us == 0ULL) {
        st->last_step_us = now_us;
        return;
    }
    if (now_us > st->last_step_us && (now_us - st->last_step_us) >= 50000ULL) {
        st->last_step_us = now_us;
        step_pde(st, 1);
    }
}
