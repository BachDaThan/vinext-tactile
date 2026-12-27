#include "vt_mezo.h"
#include <string.h>

#define VT_MEZO_BETA_MIN 0.004f
#define VT_MEZO_BETA_MAX 0.060f
#define VT_MEZO_TAU_MIN  8.0f
#define VT_MEZO_TAU_MAX  28.0f

static int8_t rademacher(uint32_t *state) {
    uint32_t x = *state;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    *state = x;
    return (x & 1u) ? (int8_t)1 : (int8_t)-1;
}

void vt_mezo_reset(vt_mezo_state_t *st, float init_beta, float init_tau_ms) {
    memset(st, 0, sizeof(*st));
    st->beta = vt_clampf(vt_is_finite_f(init_beta) ? init_beta : 0.012f,
                         VT_MEZO_BETA_MIN, VT_MEZO_BETA_MAX);
    st->tau_ms = vt_clampf(vt_is_finite_f(init_tau_ms) ? init_tau_ms : VT_LIF_TAU_MS,
                           VT_MEZO_TAU_MIN, VT_MEZO_TAU_MAX);
    st->last_loss = 0.25f;
    st->step_eps = 0.002f;
    st->learn_rate = 0.12f;
    st->rng_state = 0x564E5432u; /* 'VNT2' deterministic seed */
}

void vt_mezo_on_manual_discharge(
    vt_mezo_state_t *st,
    uint64_t now_us,
    float ic_temp_c,
    float buffer_pressure
) {
    /* Loss rises when user has to manually flush under heat or FIFO saturation */
    float heat_norm = vt_clampf((ic_temp_c - 32.0f) / 12.0f, 0.0f, 1.0f);
    float press_norm = vt_clampf(buffer_pressure, 0.0f, 1.0f);
    float loss = 0.45f * heat_norm + 0.55f * press_norm + 0.15f;

    /* Finite-difference zeroth-order MeZO update (strictly O(1) memory, 0 backprop) */
    float delta_loss = loss - st->last_loss;
    int8_t z_beta = rademacher(&st->rng_state);
    int8_t z_tau = rademacher(&st->rng_state);

    /* Projected gradient estimate along Rademacher direction, nudged toward tighter tau
     * & gentler beta whenever manual flushes cluster rapidly. */
    float g_beta = (delta_loss / (2.0f * st->step_eps)) * (float)z_beta;
    float g_tau = (delta_loss / (2.0f * st->step_eps)) * (float)z_tau;

    st->beta = vt_clampf(
        st->beta - vt_clampf(g_beta * 0.00008f, -0.002f, 0.002f) - 0.0004f * heat_norm,
        VT_MEZO_BETA_MIN, VT_MEZO_BETA_MAX
    );
    st->tau_ms = vt_clampf(
        st->tau_ms + vt_clampf(g_tau * 0.05f, -0.8f, 0.8f) + 0.45f * press_norm,
        VT_MEZO_TAU_MIN, VT_MEZO_TAU_MAX
    );

    st->last_loss = 0.70f * st->last_loss + 0.30f * loss;
    st->update_count++;

    if (st->last_manual_flush_us > 0ULL && now_us >= st->last_manual_flush_us &&
        (now_us - st->last_manual_flush_us) < 60000000ULL) {
        st->manual_flushes_recent++;
    } else {
        st->manual_flushes_recent = 1u;
    }
    st->last_manual_flush_us = now_us;

    if (st->manual_flushes_recent >= 2u || buffer_pressure > 0.78f || ic_temp_c >= VT_HEAT_HYST_ENGAGE_C) {
        st->flush_recommended = 1u;
    }
}

void vt_mezo_tick(vt_mezo_state_t *st, uint64_t now_us, float buffer_pressure, bool heat_engaged) {
    if (heat_engaged || buffer_pressure > 0.82f) {
        st->flush_recommended = 1u;
    } else if (st->flush_recommended &&
               now_us >= st->last_manual_flush_us &&
               (now_us - st->last_manual_flush_us) > 25000000ULL &&
               buffer_pressure < 0.35f) {
        st->flush_recommended = 0u;
    }
}
