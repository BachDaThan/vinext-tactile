#ifndef VT_LIF_FIFO_H
#define VT_LIF_FIFO_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vt_lif_tap_record {
    uint64_t ts_us;
    uint16_t cell_idx;
    uint8_t  is_down;
    uint8_t  pad;
} vt_lif_tap_record_t;

typedef struct vt_lif_fifo_state {
    vt_lif_tap_record_t ring[VT_LIF_RING_CAPACITY];
    float    membrane_v;        /* LIF membrane potential [0..1+] */
    float    tau_ms;            /* MeZO-tunable decay constant (default 15 ms) */
    uint64_t last_decay_us;
    uint64_t last_down_us;
    uint64_t last_move_us;
    float    last_down_x;
    float    last_down_y;
    float    last_move_x;
    float    last_move_y;
    float    est_fifo_bytes;    /* Simulated hardware FIFO occupancy */
    float    buffer_pressure;   /* est_fifo_bytes / fifo_capacity_b */
    uint16_t ring_head;
    uint16_t ring_count;
    uint16_t consecutive_storm;
    uint16_t pad;
} vt_lif_fifo_state_t;

void vt_lif_fifo_reset(vt_lif_fifo_state_t *st);

/* Evaluate an incoming event against LIF time-surface (tau=15ms) and FIFO rate governor.
 * Returns VT_DECISION_PASS, VT_DECISION_DROP_DUPLICATE, or VT_DECISION_DROP_GHOST_SPIKE. */
vt_decision_t vt_lif_fifo_eval(
    vt_lif_fifo_state_t *st,
    const vt_config_t *cfg,
    const vt_touch_event_t *ev,
    uint16_t cell_idx,
    float tighten,
    float *out_pressure
);

/* Count DOWN events within the last `window_us` microseconds. */
uint32_t vt_lif_fifo_recent_downs(const vt_lif_fifo_state_t *st, uint64_t now_us, uint64_t window_us);

/* Decay estimated FIFO occupancy without emitting an event. */
void vt_lif_fifo_tick(vt_lif_fifo_state_t *st, uint64_t now_us, const vt_config_t *cfg);

#ifdef __cplusplus
}
#endif

#endif /* VT_LIF_FIFO_H */
