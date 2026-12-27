#ifndef VT_GHOST_MIRROR_H
#define VT_GHOST_MIRROR_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vt_mirror_track {
    uint64_t last_ts_us;
    float    x;
    float    y;
    float    vx;
    float    vy;
    int32_t  pointer_id;
    uint8_t  active;
    uint8_t  pad[3];
} vt_mirror_track_t;

typedef struct vt_ghost_mirror_state {
    vt_mirror_track_t tracks[VT_MAX_POINTERS];
    uint64_t rejected_count;
} vt_ghost_mirror_state_t;

void vt_ghost_mirror_reset(vt_ghost_mirror_state_t *st);

/* Kinematic Ghost-Mirror Disentangler (< 0.2 us):
 * Detects symmetric phantom pointers mirrored across X or Y display center axis
 * with synchronized timing & opposite/reflected velocity (sweat/heat 5pt fault).
 * Never rejects UP/CANCEL or distinct real two-thumb gameplay. */
bool vt_ghost_mirror_is_phantom(
    vt_ghost_mirror_state_t *st,
    const vt_config_t *cfg,
    const vt_touch_event_t *ev
);

#ifdef __cplusplus
}
#endif

#endif /* VT_GHOST_MIRROR_H */
