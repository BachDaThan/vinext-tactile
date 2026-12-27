#include "vt_one_euro.h"
#include <math.h>
#include <string.h>

static float compute_alpha(float cutoff_hz, float dt_s) {
    if (cutoff_hz <= 0.001f || dt_s <= 0.0f) {
        return 1.0f;
    }
    const float two_pi = 6.2831853f;
    float r = two_pi * cutoff_hz * dt_s;
    return r / (r + 1.0f);
}

void vt_one_euro_reset(vt_one_euro_state_t *st) {
    memset(st, 0, sizeof(*st));
}

int vt_one_euro_find_or_alloc(vt_one_euro_state_t *st, int32_t pointer_id, uint32_t action) {
    int free_idx = -1;
    for (int i = 0; i < (int)VT_MAX_POINTERS; ++i) {
        if (st->slots[i].active) {
            if (st->slots[i].pointer_id == pointer_id) {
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
        memset(&st->slots[free_idx], 0, sizeof(st->slots[free_idx]));
        st->slots[free_idx].pointer_id = pointer_id;
        st->slots[free_idx].active = 1u;
    }
    return free_idx;
}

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
) {
    if (slot < 0 || slot >= (int)VT_MAX_POINTERS) {
        *out_fx = ev->x;
        *out_fy = ev->y;
        *out_px = ev->x;
        *out_py = ev->y;
        return;
    }

    vt_one_euro_slot_t *s = &st->slots[slot];
    if (ev->action == VT_ACTION_DOWN || s->last_ts_us == 0ULL) {
        s->raw_x = ev->x;
        s->raw_y = ev->y;
        s->filt_x = ev->x;
        s->filt_y = ev->y;
        s->dx = 0.0f;
        s->dy = 0.0f;
        s->last_ts_us = ev->timestamp_us;
        *out_fx = ev->x;
        *out_fy = ev->y;
        *out_px = ev->x;
        *out_py = ev->y;
        return;
    }

    /* Monotonic dt guard against clock wraparound / duplicate timestamps */
    float dt_s = 1.0f / vt_clampf(cfg->refresh_hz, 30.0f, 240.0f);
    if (ev->timestamp_us > s->last_ts_us) {
        uint64_t diff_us = ev->timestamp_us - s->last_ts_us;
        if (diff_us < 500000ULL) {
            dt_s = vt_clampf((float)diff_us * 1e-6f, 0.0005f, 0.1f);
        }
    }
    s->last_ts_us = ev->timestamp_us;

    if (!enable_filter) {
        float vx = (ev->x - s->raw_x) / dt_s;
        float vy = (ev->y - s->raw_y) / dt_s;
        s->raw_x = ev->x;
        s->raw_y = ev->y;
        s->filt_x = ev->x;
        s->filt_y = ev->y;
        s->dx = vt_clampf(vx, -12000.0f, 12000.0f);
        s->dy = vt_clampf(vy, -12000.0f, 12000.0f);
        *out_fx = ev->x;
        *out_fy = ev->y;
    } else {
        /* 1. Static micro-dead-band kills capacitive sweat/jitter when holding MOBA stick */
        float tight_clamped = vt_clampf(tighten, 0.0f, 1.0f);
        float dead_band = cfg->dead_band_px * (1.0f + 0.65f * tight_clamped);
        float dist_x = ev->x - s->filt_x;
        float dist_y = ev->y - s->filt_y;
        float dist_sq = dist_x * dist_x + dist_y * dist_y;

        if (dist_sq <= dead_band * dead_band && ev->action == VT_ACTION_MOVE) {
            /* Smoothly bleed velocity toward zero inside dead-band */
            s->dx *= 0.35f;
            s->dy *= 0.35f;
            *out_fx = s->filt_x;
            *out_fy = s->filt_y;
        } else {
            /* 2. Derivative low-pass filter */
            float edx = (ev->x - s->raw_x) / dt_s;
            float edy = (ev->y - s->raw_y) / dt_s;
            float alpha_d = compute_alpha(cfg->d_cutoff_hz, dt_s);
            s->dx = alpha_d * edx + (1.0f - alpha_d) * s->dx;
            s->dy = alpha_d * edy + (1.0f - alpha_d) * s->dy;

            /* 3. Adaptive cutoff frequency: f_c = f_c_min + beta * |dX/dt| */
            float speed = sqrtf(s->dx * s->dx + s->dy * s->dy);
            float min_fc = cfg->min_cutoff_hz * (1.0f - 0.30f * tight_clamped);
            if (min_fc < 0.4f) min_fc = 0.4f;
            float fc = min_fc + cfg->beta * speed;
            float alpha = compute_alpha(fc, dt_s);

            s->filt_x = alpha * ev->x + (1.0f - alpha) * s->filt_x;
            s->filt_y = alpha * ev->y + (1.0f - alpha) * s->filt_y;
            s->raw_x = ev->x;
            s->raw_y = ev->y;
            *out_fx = s->filt_x;
            *out_fy = s->filt_y;
        }
    }

    /* 4. Zero-lag velocity extrapolation compensating 60Hz panel scanout latency */
    if (enable_predictor && ev->action == VT_ACTION_MOVE) {
        float horizon_s = vt_clampf(cfg->prediction_ms, 0.0f, 20.0f) * 1e-3f;
        /* Suppress prediction noise on near-stationary thumb holds */
        float speed_sq = s->dx * s->dx + s->dy * s->dy;
        float gain = (speed_sq < 2500.0f) ? 0.0f : 1.0f;
        float px = *out_fx + s->dx * horizon_s * gain;
        float py = *out_fy + s->dy * horizon_s * gain;
        /* Bound overshoot to prevent wild spikes off screen */
        float max_step = 48.0f;
        px = vt_clampf(px, *out_fx - max_step, *out_fx + max_step);
        py = vt_clampf(py, *out_fy - max_step, *out_fy + max_step);
        *out_px = vt_clampf(px, 0.0f, cfg->screen_width > 1.0f ? cfg->screen_width : 4096.0f);
        *out_py = vt_clampf(py, 0.0f, cfg->screen_height > 1.0f ? cfg->screen_height : 4096.0f);
    } else {
        *out_px = *out_fx;
        *out_py = *out_fy;
    }
}

void vt_one_euro_release(vt_one_euro_state_t *st, int slot) {
    if (slot >= 0 && slot < (int)VT_MAX_POINTERS) {
        memset(&st->slots[slot], 0, sizeof(st->slots[slot]));
    }
}
