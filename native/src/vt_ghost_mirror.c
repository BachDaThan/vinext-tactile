#include "vt_ghost_mirror.h"
#include <string.h>

#define VT_MIRROR_AXIS_TOL_PX    32.0f
#define VT_MIRROR_SYNC_US        4500ULL   /* Nearly simultaneous packet arrival */
#define VT_MIRROR_MIN_SPEED_PX_S 25.0f

void vt_ghost_mirror_reset(vt_ghost_mirror_state_t *st) {
    memset(st, 0, sizeof(*st));
}

static int find_or_alloc_track(vt_ghost_mirror_state_t *st, int32_t pointer_id, uint32_t action) {
    int free_idx = -1;
    for (int i = 0; i < (int)VT_MAX_POINTERS; ++i) {
        if (st->tracks[i].active) {
            if (st->tracks[i].pointer_id == pointer_id) {
                return i;
            }
        } else if (free_idx < 0) {
            free_idx = i;
        }
    }
    if (action == VT_ACTION_UP || action == VT_ACTION_CANCEL) {
        return -1;
    }
    if (free_idx >= 0) {
        memset(&st->tracks[free_idx], 0, sizeof(st->tracks[free_idx]));
        st->tracks[free_idx].pointer_id = pointer_id;
        st->tracks[free_idx].active = 1u;
    }
    return free_idx;
}

bool vt_ghost_mirror_is_phantom(
    vt_ghost_mirror_state_t *st,
    const vt_config_t *cfg,
    const vt_touch_event_t *ev
) {
    /* Never drop UP or CANCEL events (prevents stuck virtual buttons). */
    if (ev->action == VT_ACTION_UP || ev->action == VT_ACTION_CANCEL) {
        int rel = find_or_alloc_track(st, ev->pointer_id, ev->action);
        if (rel >= 0) {
            memset(&st->tracks[rel], 0, sizeof(st->tracks[rel]));
        }
        return false;
    }

    int idx = find_or_alloc_track(st, ev->pointer_id, ev->action);
    float vx = 0.0f;
    float vy = 0.0f;
    if (idx >= 0) {
        vt_mirror_track_t *cur = &st->tracks[idx];
        if (ev->action == VT_ACTION_MOVE && cur->last_ts_us > 0ULL && ev->timestamp_us > cur->last_ts_us) {
            uint64_t dt_us = ev->timestamp_us - cur->last_ts_us;
            if (dt_us < 250000ULL) {
                float dt_s = vt_clampf((float)dt_us * 1e-6f, 0.0005f, 0.25f);
                vx = vt_clampf((ev->x - cur->x) / dt_s, -12000.0f, 12000.0f);
                vy = vt_clampf((ev->y - cur->y) / dt_s, -12000.0f, 12000.0f);
            }
        }
        cur->x = ev->x;
        cur->y = ev->y;
        cur->vx = vx;
        cur->vy = vy;
        cur->last_ts_us = ev->timestamp_us;
    }

    float w = (cfg->screen_width > 100.0f) ? cfg->screen_width : 1080.0f;
    float h = (cfg->screen_height > 100.0f) ? cfg->screen_height : 2400.0f;

    /* Check against every OTHER active pointer for kinematic mirror reflection */
    for (int i = 0; i < (int)VT_MAX_POINTERS; ++i) {
        if (i == idx || !st->tracks[i].active) continue;
        const vt_mirror_track_t *other = &st->tracks[i];

        /* Require near-simultaneous arrival (sweaty/heated digitizer ghost mirror burst) */
        uint64_t dt = (ev->timestamp_us >= other->last_ts_us)
                          ? (ev->timestamp_us - other->last_ts_us)
                          : (other->last_ts_us - ev->timestamp_us);
        if (dt > VT_MIRROR_SYNC_US) continue;

        /* Case A: Mirror across vertical screen center (x' ≈ w - x, y' ≈ y) */
        float mx_err = vt_absf((ev->x + other->x) - w);
        float my_same = vt_absf(ev->y - other->y);
        bool mirror_x = (mx_err <= VT_MIRROR_AXIS_TOL_PX) && (my_same <= VT_MIRROR_AXIS_TOL_PX);

        /* Case B: Mirror across horizontal screen center (x' ≈ x, y' ≈ h - y) */
        float my_err = vt_absf((ev->y + other->y) - h);
        float mx_same = vt_absf(ev->x - other->x);
        bool mirror_y = (my_err <= VT_MIRROR_AXIS_TOL_PX) && (mx_same <= VT_MIRROR_AXIS_TOL_PX);

        if (!mirror_x && !mirror_y) continue;

        /* Require kinematic opposition on MOVE (so two thumbs resting symmetrically don't trigger) */
        if (ev->action == VT_ACTION_MOVE) {
            float speed_o = vt_absf(other->vx) + vt_absf(other->vy);
            if (speed_o >= VT_MIRROR_MIN_SPEED_PX_S) {
                bool opp_x = mirror_x && (vt_absf(vx + other->vx) <= 0.45f * (vt_absf(vx) + vt_absf(other->vx) + 1.0f));
                bool opp_y = mirror_y && (vt_absf(vy + other->vy) <= 0.45f * (vt_absf(vy) + vt_absf(other->vy) + 1.0f));
                if (opp_x || opp_y) {
                    st->rejected_count++;
                    return true;
                }
            }
        } else if (ev->action == VT_ACTION_DOWN) {
            /* Simultaneous mirrored DOWN with strictly weaker pressure = classic phantom mirror */
            if (ev->pressure <= 0.42f) {
                st->rejected_count++;
                return true;
            }
        }
    }

    return false;
}
