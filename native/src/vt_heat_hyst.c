#include "vt_heat_hyst.h"
#include <string.h>

void vt_heat_hyst_reset(vt_heat_hyst_state_t *st) {
    memset(st, 0, sizeof(*st));
    st->engage_c = VT_HEAT_HYST_ENGAGE_C;
    st->release_c = VT_HEAT_HYST_RELEASE_C;
    st->engaged = 0u;
}

bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float ic_temp_c) {
    if (!vt_is_finite_f(ic_temp_c)) {
        /* Fail-safe: preserve current latch rather than flapping on sensor glitch */
        return st->engaged != 0u;
    }
    if (!st->engaged && ic_temp_c >= st->engage_c) {
        st->engaged = 1u;
        st->transitions++;
    } else if (st->engaged && ic_temp_c < st->release_c) {
        st->engaged = 0u;
        st->transitions++;
    }
    return st->engaged != 0u;
}
