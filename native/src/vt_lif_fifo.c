#include "vt_lif_fifo.h"
#include <string.h>

/* Approximate byte size of one digitizer packet on 5pt I2C/SPI controllers */
#define VT_PKT_BYTES_DOWN   16.0f
#define VT_PKT_BYTES_MOVE   12.0f
#define VT_PKT_BYTES_UP     10.0f

void vt_lif_fifo_reset(vt_lif_fifo_state_t *st) {
    memset(st, 0, sizeof(*st));
    st->tau_ms = VT_LIF_TAU_MS;
}

static void push_ring(vt_lif_fifo_state_t *st, uint64_t ts_us, uint16_t cell_idx, uint8_t is_down) {
    st->ring[st->ring_head].ts_us = ts_us;
    st->ring[st->ring_head].cell_idx = cell_idx;
    st->ring[st->ring_head].is_down = is_down;
    st->ring[st->ring_head].pad = 0u;
    st->ring_head = (uint16_t)((st->ring_head + 1u) % VT_LIF_RING_CAPACITY);
    if (st->ring_count < VT_LIF_RING_CAPACITY) {
        st->ring_count++;
    }
}

void vt_lif_fifo_tick(vt_lif_fifo_state_t *st, uint64_t now_us, const vt_config_t *cfg) {
    if (st->last_decay_us == 0ULL) {
        st->last_decay_us = now_us;
        return;
    }
    if (now_us <= st->last_decay_us) {
        return;
    }
    float dt_ms = vt_clampf((float)(now_us - st->last_decay_us) * 1e-3f, 0.0f, 1000.0f);
    st->last_decay_us = now_us;

    /* LIF leaky integration decay with MeZO-tuned tau (default 15 ms) */
    float tau = (st->tau_ms >= 5.0f && st->tau_ms <= 40.0f) ? st->tau_ms : VT_LIF_TAU_MS;
    float decay = vt_fast_exp_neg(dt_ms / tau);
    st->membrane_v *= decay;

    /* Simulated controller drain rate proportional to refresh Hz & FIFO capacity */
    float cap = (cfg->fifo_capacity_b > 64u) ? (float)cfg->fifo_capacity_b : 320.0f;
    float drain_bytes_per_ms = (cfg->panel_profile == VT_PROFILE_REPLACEMENT_5PT) ? 0.55f : 2.10f;
    st->est_fifo_bytes -= drain_bytes_per_ms * dt_ms;
    if (st->est_fifo_bytes < 0.0f) st->est_fifo_bytes = 0.0f;
    st->buffer_pressure = vt_clampf(st->est_fifo_bytes / cap, 0.0f, 1.0f);
}

uint32_t vt_lif_fifo_recent_downs(const vt_lif_fifo_state_t *st, uint64_t now_us, uint64_t window_us) {
    uint32_t count = 0u;
    for (uint16_t i = 0u; i < st->ring_count; ++i) {
        const vt_lif_tap_record_t *rec = &st->ring[i];
        if (rec->is_down && now_us >= rec->ts_us && (now_us - rec->ts_us) <= window_us) {
            count++;
        }
    }
    return count;
}

vt_decision_t vt_lif_fifo_eval(
    vt_lif_fifo_state_t *st,
    const vt_config_t *cfg,
    const vt_touch_event_t *ev,
    uint16_t cell_idx,
    float tighten,
    float *out_pressure
) {
    vt_lif_fifo_tick(st, ev->timestamp_us, cfg);

    float cap = (cfg->fifo_capacity_b > 64u) ? (float)cfg->fifo_capacity_b : 320.0f;
    float tight = vt_clampf(tighten, 0.0f, 1.0f);

    /* Never drop UP/CANCEL: losing an UP causes stuck virtual buttons in games. */
    if (ev->action == VT_ACTION_UP || ev->action == VT_ACTION_CANCEL) {
        st->est_fifo_bytes += VT_PKT_BYTES_UP;
        if (st->est_fifo_bytes > cap) st->est_fifo_bytes = cap;
        st->buffer_pressure = vt_clampf(st->est_fifo_bytes / cap, 0.0f, 1.0f);
        st->consecutive_storm = 0u;
        if (out_pressure) *out_pressure = st->buffer_pressure;
        return VT_DECISION_PASS;
    }

    if (ev->action == VT_ACTION_DOWN) {
        st->est_fifo_bytes += VT_PKT_BYTES_DOWN;
        if (st->est_fifo_bytes > cap) st->est_fifo_bytes = cap;
        st->buffer_pressure = vt_clampf(st->est_fifo_bytes / cap, 0.0f, 1.0f);

        /* LIF spike excitation */
        float spike_add = 0.28f + 0.14f * tight;
        st->membrane_v += spike_add;

        /* Debounce rate limiter: block > max_tap_rate_cps (default 15 taps/sec) */
        uint32_t recent_1s = vt_lif_fifo_recent_downs(st, ev->timestamp_us, 1000000ULL);
        float max_cps = cfg->max_tap_rate_cps > 4.0f ? cfg->max_tap_rate_cps : VT_DEFAULT_MAX_RATE_CPS;
        /* Under thermal heat, tighten allowed storm rate slightly */
        float effective_cps = max_cps * (1.0f - 0.18f * tight);
        if (effective_cps < 8.0f) effective_cps = 8.0f;

        /* Ultra-short inter-tap bounce (chatter / 100Hz ghost pulse <= 18ms near same spot) */
        uint64_t dt_down_us = (st->last_down_us > 0ULL && ev->timestamp_us >= st->last_down_us)
                                  ? (ev->timestamp_us - st->last_down_us)
                                  : 1000000ULL;
        float down_dx = vt_absf(ev->x - st->last_down_x);
        float down_dy = vt_absf(ev->y - st->last_down_y);
        bool same_spot = (down_dx < 26.0f && down_dy < 26.0f);
        bool rapid_same_cell = false;
        if (st->ring_count > 0u) {
            uint16_t prev = (uint16_t)((st->ring_head + VT_LIF_RING_CAPACITY - 1u) % VT_LIF_RING_CAPACITY);
            if (st->ring[prev].is_down && st->ring[prev].cell_idx == cell_idx &&
                dt_down_us < 18000ULL && same_spot) {
                rapid_same_cell = true;
            }
        }

        push_ring(st, ev->timestamp_us, cell_idx, 1u);
        st->last_down_us = ev->timestamp_us;
        st->last_down_x = ev->x;
        st->last_down_y = ev->y;

        bool fifo_near_overflow = (st->buffer_pressure > 0.88f) && (recent_1s >= (uint32_t)effective_cps);
        bool lif_fired = (st->membrane_v > (1.35f - 0.25f * tight));
        if (rapid_same_cell || fifo_near_overflow || (lif_fired && (float)recent_1s > effective_cps)) {
            st->consecutive_storm++;
            if (out_pressure) *out_pressure = st->buffer_pressure;
            return VT_DECISION_DROP_GHOST_SPIKE;
        }

        st->consecutive_storm = 0u;
        if (out_pressure) *out_pressure = st->buffer_pressure;
        return VT_DECISION_PASS;
    }

    /* VT_ACTION_MOVE duplicate / micro-redundant packet suppression */
    st->est_fifo_bytes += VT_PKT_BYTES_MOVE;
    if (st->est_fifo_bytes > cap) st->est_fifo_bytes = cap;
    st->buffer_pressure = vt_clampf(st->est_fifo_bytes / cap, 0.0f, 1.0f);

    float dx = vt_absf(ev->x - st->last_move_x);
    float dy = vt_absf(ev->y - st->last_move_y);
    uint64_t dt_move_us = (st->last_move_us > 0ULL && ev->timestamp_us >= st->last_move_us)
                              ? (ev->timestamp_us - st->last_move_us)
                              : 1000000ULL;

    /* Drop identical duplicate coordinates arriving faster than 1.5ms (redundant SPI poll) */
    float dup_eps = (st->buffer_pressure > 0.70f) ? 1.0f : 0.25f;
    if (dx <= dup_eps && dy <= dup_eps && dt_move_us < 2500ULL) {
        if (out_pressure) *out_pressure = st->buffer_pressure;
        return VT_DECISION_DROP_DUPLICATE;
    }

    /* Also drop duplicate spam if FIFO is critically saturated (>92%) inside 4ms */
    if (st->buffer_pressure > 0.92f && dx <= 0.75f && dy <= 0.75f && dt_move_us < 4000ULL) {
        if (out_pressure) *out_pressure = st->buffer_pressure;
        return VT_DECISION_DROP_DUPLICATE;
    }

    st->last_move_us = ev->timestamp_us;
    st->last_move_x = ev->x;
    st->last_move_y = ev->y;
    if (out_pressure) *out_pressure = st->buffer_pressure;
    return VT_DECISION_PASS;
}
