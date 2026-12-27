#ifndef VT_HEAT_HYST_H
#define VT_HEAT_HYST_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* HeatGuard Hysteresis v2.1.1:
 * - Pre-heat progressive ramp at >= 37.0°C (especially <= 5pt replacement panels).
 * - Strict hysteresis latch at >= 38.5°C engage / < 36.5°C release.
 * - Safe auto-flush cooldown (default 18s) to drain stuck queues mid-match. */
typedef struct vt_heat_hyst_state {
    float    engage_c;
    float    release_c;
    float    preheat_c;
    uint8_t  engaged;
    uint8_t  pad[3];
    uint32_t transitions;
    uint64_t last_auto_flush_ms;
} vt_heat_hyst_state_t;

void vt_heat_hyst_reset(vt_heat_hyst_state_t *st);

/* Update hysteresis latch with current effective temperature (max of IC & battery). */
bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float temp_c);

/* Compute progressive pre-heat tightening bonus in [0.0f .. 0.65f].
 * Starts ramping at 37.0°C for <=5pt replacement panels so ghost storms are
 * damped *before* hitting the 38.5°C critical latch. */
float vt_heat_hyst_preheat_tighten(const vt_heat_hyst_state_t *st, float temp_c, uint16_t max_pointers);

/* Check & consume cooldown gate for automatic in-game Tier-1 Safe-Null Flush. */
bool vt_heat_hyst_should_auto_flush(vt_heat_hyst_state_t *st, uint64_t now_ms, uint64_t cooldown_ms);

#ifdef __cplusplus
}
#endif

#endif /* VT_HEAT_HYST_H */
