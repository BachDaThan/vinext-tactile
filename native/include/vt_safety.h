#ifndef VT_SAFETY_H
#define VT_SAFETY_H

#include "vt_types.h"
#include "vt_one_euro.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Clean state snapshot enabling instant rollback without screen flicker */
typedef struct vt_rollback_slot {
    float   filt_x;
    float   filt_y;
    int32_t pointer_id;
    uint8_t active;
    uint8_t pad[3];
} vt_rollback_slot_t;

typedef struct vt_safety_state {
    vt_rollback_slot_t snapshot[VT_MAX_POINTERS];
    uint64_t block_streak_start_us;  /* Timestamp when continuous dropping started */
    uint64_t last_pass_us;
    uint64_t vol_up_down_start_ms;   /* Timestamp when both VolUp+VolDown held */
    uint64_t watchdog_trips;
    uint64_t rollbacks;
    uint64_t emergency_trips;
    uint8_t  block_streak_active;
    uint8_t  watchdog_open;          /* Fail-open active until real release/reset */
    uint8_t  emergency_bypass;       /* Hard bypass toggled by VolUp+VolDown 1.5s */
    uint8_t  vol_up_held;
    uint8_t  vol_down_held;
    uint8_t  snapshot_valid;
    uint8_t  pad[2];
} vt_safety_state_t;

void vt_safety_reset(vt_safety_state_t *st);

/* Inviolable top status bar and bottom navigation bar check. */
bool vt_safety_in_exclusion_zone(const vt_config_t *cfg, float y);

/* Update 200ms Watchdog fail-open circuit. Returns true if fail-open tripped/active. */
bool vt_safety_watchdog_check(vt_safety_state_t *st, uint64_t now_us, bool would_drop);

/* Notify watchdog when a real event passes through cleanly. */
void vt_safety_record_pass(vt_safety_state_t *st, uint64_t now_us);

/* Save clean active pointer snapshot from 1€ filter state. */
void vt_safety_capture_snapshot(vt_safety_state_t *st, const vt_one_euro_state_t *oe);

/* Roll back corrupted filter state to last clean snapshot without dropping held touches. */
bool vt_safety_rollback(vt_safety_state_t *st, vt_one_euro_state_t *oe);

/* Process hardware volume keys for emergency 1.5s chord bypass.
 * Returns true if emergency bypass just triggered. */
bool vt_safety_update_key_chord(
    vt_safety_state_t *st,
    uint64_t now_ms,
    bool vol_up_pressed,
    bool vol_down_pressed
);

void vt_safety_clear_emergency(vt_safety_state_t *st);

#ifdef __cplusplus
}
#endif

#endif /* VT_SAFETY_H */
