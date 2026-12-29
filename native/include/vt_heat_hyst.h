#ifndef VT_HEAT_HYST_H
#define VT_HEAT_HYST_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Profile-specific Schmitt latch. ADPF prediction is an independent, expiring
 * signal: it must never lower the physical-temperature release threshold. */
typedef struct vt_heat_hyst_state {
    float    engage_c;
    float    release_c;
    float    preheat_c;
    uint8_t  engaged;
    uint8_t  predictive_active;
    uint8_t  auto_flush_recorded;
    uint8_t  pad;
    uint32_t transitions;
    uint64_t last_auto_flush_ms;
} vt_heat_hyst_state_t;

/* Standalone default is OEM; engine always selects the measured pointer count. */
void vt_heat_hyst_reset(vt_heat_hyst_state_t *st);
void vt_heat_hyst_configure_panel(vt_heat_hyst_state_t *st, uint16_t max_pointers);
bool vt_heat_hyst_update(vt_heat_hyst_state_t *st, float temp_c);
void vt_heat_hyst_update_headroom(vt_heat_hyst_state_t *st, float headroom);

/* Positive at the preheat boundary; bounded [0, .65], no allocation. */
float vt_heat_hyst_preheat_tighten(const vt_heat_hyst_state_t *st, float temp_c, uint16_t max_pointers);

/* Recommendation only. Android executes Tier-1 Safe-Null 1ms, never an automatic
 * Tier-2 flash. One shared gate for measured heat, ADPF and MeZO recommendations. */
bool vt_heat_hyst_should_auto_flush(vt_heat_hyst_state_t *st, uint64_t now_ms, uint64_t cooldown_ms);

#ifdef __cplusplus
}
#endif

#endif /* VT_HEAT_HYST_H */
