#ifndef VT_ONE_EURO_H
#define VT_ONE_EURO_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vt_one_euro_slot {
    uint64_t last_ts_us;
    float    raw_x;
    float    raw_y;
    float    filt_x;
    float    filt_y;
    float    dx;
    float    dy;
    int32_t  pointer_id;
    uint8_t  active;
    uint8_t  pad[3];
} vt_one_euro_slot_t;

typedef struct vt_one_euro_state {
    vt_one_euro_slot_t slots[VT_MAX_POINTERS];
} vt_one_euro_state_t;

void vt_one_euro_reset(vt_one_euro_state_t *st);

/* Map arbitrary pointer_id into [0, VT_MAX_POINTERS - 1], returning -1 if full. */
int vt_one_euro_find_or_alloc(vt_one_euro_state_t *st, int32_t pointer_id, uint32_t action);

/* Filter a touch coordinate with static dead-band + adaptive velocity cutoff + linear prediction. */
void vt_one_euro_filter(
    vt_one_euro_state_t *st,
    int slot,
    const vt_config_t *cfg,
    const vt_touch_event_t *ev,
    float tighten,
    bool enable_filter,
    bool enable_predictor,
    float *out_fx,
    float *out_fy,
    float *out_px,
    float *out_py
);

void vt_one_euro_release(vt_one_euro_state_t *st, int slot);

#ifdef __cplusplus
}
#endif

#endif /* VT_ONE_EURO_H */
