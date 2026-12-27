#include "vt_heat_hyst.h"
#include <string.h>

void vt_heat_hyst_reset(vt_heat_hyst_state_t *st) {
    memset(st, 0, sizeof(*st));
    st->engage_c = VT_HEAT_HYST_ENGAGE_C;
    st->release_c = VT_HEAT_HYST_RELEASE_C;
    st->preheat_c = VT_HEAT_PREHEAT_C;
    st->engaged = 0u;
    st->last_auto_flush_ms = 0ULL;
}

bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float temp_c) {
    if (!vt_is_finite_f(temp_c)) {
        /* Fail-safe: preserve current latch rather than flapping on sensor glitch */
        return st->engaged != 0u;
    }
    if (!st->engaged && temp_c >= st->engage_c) {
        st->engaged = 1u;
        st->transitions++;
    } else if (st->engaged && temp_c < st->release_c) {
        st->engaged = 0u;
        st->transitions++;
    }
    return st->engaged != 0u;
}

float vt_heat_hyst_preheat_tighten(const vt_heat_hyst_state_t *st, float temp_c, uint16_t max_pointers) {
    if (!st || !vt_is_finite_f(temp_c)) return 0.0f;
    float base_engaged = (st->engaged != 0u) ? 0.55f : 0.0f;
    if (temp_c < st->preheat_c) {
        return base_engaged;
    }
    float span = st->engage_c - st->preheat_c;
    float ratio = (span > 0.01f) ? vt_clampf((temp_c - st->preheat_c) / span, 0.0f, 1.0f) : 1.0f;
    /* Replacement <=5pt panels ramp aggressively starting at 37.0°C */
    float max_ramp = (max_pointers <= 5u) ? 0.50f : 0.30f;
    float extra_hot = (temp_c >= st->engage_c) ? 0.15f : 0.0f;
    float total = ratio * max_ramp + extra_hot;
    if (base_engaged > total) total = base_engaged;
    return vt_clampf(total, 0.0f, 0.65f);
}

bool vt_heat_hyst_should_auto_flush(vt_heat_hyst_state_t *st, uint64_t now_ms, uint64_t cooldown_ms) {
    if (!st || st->engaged == 0u) return false;
    if (cooldown_ms == 0ULL) cooldown_ms = VT_AUTO_FLUSH_COOLDOWN_MS;
    if (st->last_auto_flush_ms == 0ULL || now_ms >= st->last_auto_flush_ms + cooldown_ms) {
        st->last_auto_flush_ms = now_ms;
        return true;
    }
    return false;
}
