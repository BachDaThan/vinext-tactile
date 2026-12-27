#ifndef VT_MEZO_H
#define VT_MEZO_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* On-Device MeZO (Zeroth-Order Memory-Efficient O(1)) Micro-Tuner:
 * Adapts 1€ Filter `beta` and LIF `tau_ms` strictly in-place (0 heap) whenever
 * the user manually triggers a capacitor discharge, learning device-specific
 * touch habits and recommending proactive flushes before screen freeze. */
typedef struct vt_mezo_state {
    float    beta;
    float    tau_ms;
    float    last_loss;
    float    step_eps;
    float    learn_rate;
    uint32_t rng_state;
    uint32_t update_count;
    uint32_t manual_flushes_recent;
    uint64_t last_manual_flush_us;
    uint8_t  flush_recommended;
    uint8_t  pad[3];
} vt_mezo_state_t;

void vt_mezo_reset(vt_mezo_state_t *st, float init_beta, float init_tau_ms);

/* Record a manual discharge event as a loss signal and take one O(1) MeZO step. */
void vt_mezo_on_manual_discharge(
    vt_mezo_state_t *st,
    uint64_t now_us,
    float ic_temp_c,
    float buffer_pressure
);

/* Record clean frame passage (slowly decays proactive flush urgency). */
void vt_mezo_tick(vt_mezo_state_t *st, uint64_t now_us, float buffer_pressure, bool heat_engaged);

#ifdef __cplusplus
}
#endif

#endif /* VT_MEZO_H */
