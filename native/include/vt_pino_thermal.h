#ifndef VT_PINO_THERMAL_H
#define VT_PINO_THERMAL_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Fixed 1D heat mesh. ADPF is a normalized OS forecast, NOT a temperature or
 * temperature slope. Arrhenius/Q10 is a relative aging estimate, NOT cell SOH. */
typedef struct vt_pino_thermal_state {
    float    temp_mesh[VT_PINO_NODES];
    float    battery_temp_c;
    float    battery_current_ma;
    float    ic_temp_c;
    float    thermal_tighten;
    float    thermal_headroom;
    float    battery_aging_factor;
    uint64_t last_step_us;
    uint64_t headroom_sample_us;
    uint8_t  charging;
    uint8_t  headroom_valid;
    uint8_t  pad[6];
} vt_pino_thermal_state_t;

void vt_pino_thermal_reset(vt_pino_thermal_state_t *st, float ambient_c);
void vt_pino_thermal_update(vt_pino_thermal_state_t *st, uint64_t now_us,
                            float battery_temp_c, float current_ma, uint8_t charging);
void vt_pino_thermal_set_headroom(vt_pino_thermal_state_t *st, uint64_t now_us, float headroom);
void vt_pino_thermal_tick(vt_pino_thermal_state_t *st, uint64_t now_us);
float vt_pino_battery_aging_factor(float battery_temp_c);

#ifdef __cplusplus
}
#endif

#endif /* VT_PINO_THERMAL_H */
