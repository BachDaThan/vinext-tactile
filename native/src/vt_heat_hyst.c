#include "vt_heat_hyst.h"
#include <string.h>

void vt_heat_hyst_configure_panel(vt_heat_hyst_state_t *st, uint16_t max_pointers) {
    if (!st) return;
    bool replacement = max_pointers > 0u && max_pointers <= 5u;
    st->engage_c = replacement ? VT_HEAT_REPLACEMENT_ENGAGE_C : VT_HEAT_HYST_ENGAGE_C;
    st->release_c = replacement ? VT_HEAT_REPLACEMENT_RELEASE_C : VT_HEAT_HYST_RELEASE_C;
    st->preheat_c = replacement ? VT_HEAT_REPLACEMENT_PREHEAT_C : VT_HEAT_PREHEAT_C;
}

void vt_heat_hyst_reset(vt_heat_hyst_state_t *st) {
    if (!st) return;
    memset(st, 0, sizeof(*st));
    vt_heat_hyst_configure_panel(st, 10u);
}

bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float temp_c) {
    if (!st) return false;
    if (!vt_is_finite_f(temp_c)) return st->engaged != 0u;
    if (!st->engaged && temp_c >= st->engage_c) {
        st->engaged = 1u;
        st->transitions++;
    } else if (st->engaged && temp_c < st->release_c) {
        st->engaged = 0u;
        st->transitions++;
    }
    return st->engaged != 0u;
}

void vt_heat_hyst_update_headroom(vt_heat_hyst_state_t *st, float headroom) {
    if (!st) return;
    st->predictive_active = (uint8_t)(vt_is_finite_f(headroom) && headroom >= VT_ADPF_PREEMPT_HEADROOM);
}

float vt_heat_hyst_preheat_tighten(const vt_heat_hyst_state_t *st, float temp_c, uint16_t max_pointers) {
    if (!st) return 0.0f;
    float base = st->engaged ? 0.55f : 0.0f;
    if (st->predictive_active && base < 0.45f) base = 0.45f;
    if (!vt_is_finite_f(temp_c) || temp_c < st->preheat_c) return base;
    float span = st->engage_c - st->preheat_c;
    float ratio = (span > 0.01f) ? vt_clampf((temp_c - st->preheat_c) / span, 0.0f, 1.0f) : 1.0f;
    bool replacement = max_pointers > 0u && max_pointers <= 5u;
    float start = replacement ? 0.08f : 0.04f;
    float max_ramp = replacement ? 0.50f : 0.30f;
    float total = start + ratio * (max_ramp - start);
    if (temp_c >= st->engage_c) total += 0.15f;
    if (base > total) total = base;
    return vt_clampf(total, 0.0f, 0.65f);
}

bool vt_heat_hyst_should_auto_flush(vt_heat_hyst_state_t *st, uint64_t now_ms, uint64_t cooldown_ms) {
    if (!st || (!st->engaged && !st->predictive_active)) return false;
    if (cooldown_ms == 0ULL) cooldown_ms = VT_AUTO_FLUSH_COOLDOWN_MS;
    if (st->auto_flush_recorded &&
        (now_ms < st->last_auto_flush_ms || now_ms - st->last_auto_flush_ms < cooldown_ms)) return false;
    st->auto_flush_recorded = 1u;
    st->last_auto_flush_ms = now_ms;
    return true;
}
