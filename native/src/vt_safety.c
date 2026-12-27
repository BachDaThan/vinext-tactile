#include "vt_safety.h"
#include <string.h>

void vt_safety_reset(vt_safety_state_t *st) {
    memset(st, 0, sizeof(*st));
}

bool vt_safety_in_exclusion_zone(const vt_config_t *cfg, float y) {
    float h = (cfg->screen_height > 1.0f) ? cfg->screen_height : 2400.0f;
    float top = vt_clampf(cfg->status_bar_px, 0.0f, h * 0.15f);
    float bot = vt_clampf(cfg->nav_bar_px, 0.0f, h * 0.15f);
    return (y <= top) || (y >= (h - bot));
}

bool vt_safety_watchdog_check(vt_safety_state_t *st, uint64_t now_us, bool would_drop) {
    if (st->watchdog_open) {
        return true;
    }
    if (!would_drop) {
        return false;
    }
    if (!st->block_streak_active) {
        st->block_streak_active = 1u;
        st->block_streak_start_us = now_us;
        return false;
    }
    if (now_us >= st->block_streak_start_us &&
        (now_us - st->block_streak_start_us) >= VT_WATCHDOG_LIMIT_US) {
        /* Fail-Open: yield direct touch control back to Android after 200ms continuous block */
        st->watchdog_open = 1u;
        st->watchdog_trips++;
        st->block_streak_active = 0u;
        return true;
    }
    return false;
}

void vt_safety_record_pass(vt_safety_state_t *st, uint64_t now_us) {
    st->last_pass_us = now_us;
    st->block_streak_active = 0u;
}

void vt_safety_capture_snapshot(vt_safety_state_t *st, const vt_one_euro_state_t *oe) {
    for (uint32_t i = 0u; i < VT_MAX_POINTERS; ++i) {
        st->snapshot[i].active = oe->slots[i].active;
        st->snapshot[i].pointer_id = oe->slots[i].pointer_id;
        st->snapshot[i].filt_x = oe->slots[i].filt_x;
        st->snapshot[i].filt_y = oe->slots[i].filt_y;
    }
    st->snapshot_valid = 1u;
}

bool vt_safety_rollback(vt_safety_state_t *st, vt_one_euro_state_t *oe) {
    if (!st->snapshot_valid) {
        return false;
    }
    for (uint32_t i = 0u; i < VT_MAX_POINTERS; ++i) {
        if (st->snapshot[i].active) {
            oe->slots[i].active = 1u;
            oe->slots[i].pointer_id = st->snapshot[i].pointer_id;
            oe->slots[i].filt_x = st->snapshot[i].filt_x;
            oe->slots[i].filt_y = st->snapshot[i].filt_y;
            oe->slots[i].raw_x = st->snapshot[i].filt_x;
            oe->slots[i].raw_y = st->snapshot[i].filt_y;
            oe->slots[i].dx = 0.0f;
            oe->slots[i].dy = 0.0f;
        } else {
            memset(&oe->slots[i], 0, sizeof(oe->slots[i]));
        }
    }
    st->rollbacks++;
    st->block_streak_active = 0u;
    return true;
}

bool vt_safety_update_key_chord(
    vt_safety_state_t *st,
    uint64_t now_ms,
    bool vol_up_pressed,
    bool vol_down_pressed
) {
    st->vol_up_held = vol_up_pressed ? 1u : 0u;
    st->vol_down_held = vol_down_pressed ? 1u : 0u;

    if (vol_up_pressed && vol_down_pressed) {
        if (st->vol_up_down_start_ms == 0ULL) {
            st->vol_up_down_start_ms = now_ms;
            return false;
        }
        if (now_ms >= st->vol_up_down_start_ms &&
            (now_ms - st->vol_up_down_start_ms) >= VT_EMERGENCY_CHORD_MS) {
            if (!st->emergency_bypass) {
                st->emergency_bypass = 1u;
                st->emergency_trips++;
                return true;
            }
        }
    } else {
        st->vol_up_down_start_ms = 0ULL;
    }
    return false;
}

void vt_safety_clear_emergency(vt_safety_state_t *st) {
    st->emergency_bypass = 0u;
    st->watchdog_open = 0u;
    st->block_streak_active = 0u;
    st->vol_up_down_start_ms = 0ULL;
}
