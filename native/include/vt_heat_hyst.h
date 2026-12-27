#ifndef VT_HEAT_HYST_H
#define VT_HEAT_HYST_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* HeatGuard Hysteresis (inherited from vinext-voice pattern):
 * Engages strict thermal tightening/flush mode at >= 38.5°C and only
 * releases back to normal below 36.5°C to eliminate bang-bang oscillation. */
typedef struct vt_heat_hyst_state {
    float   engage_c;
    float   release_c;
    uint8_t engaged;
    uint8_t pad[3];
    uint32_t transitions;
} vt_heat_hyst_state_t;

void vt_heat_hyst_reset(vt_heat_hyst_state_t *st);

/* Update hysteresis latch with current PINO-predicted IC temperature. */
bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float ic_temp_c);

#ifdef __cplusplus
}
#endif

#endif /* VT_HEAT_HYST_H */
