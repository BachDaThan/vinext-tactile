#ifndef VT_PINO_THERMAL_H
#define VT_PINO_THERMAL_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

/* 1D Heat PDE mesh from Battery (node 0) through chassis/PCB to Display IC (node VT_PINO_NODES-1). */
typedef struct vt_pino_thermal_state {
    float    temp_mesh[VT_PINO_NODES];
    float    battery_temp_c;
    float    battery_current_ma;
    float    ic_temp_c;
    float    thermal_tighten;   /* [0..1] proactive tightening before >=38C */
    uint64_t last_step_us;
    uint8_t  charging;
    uint8_t  pad[3];
} vt_pino_thermal_state_t;

void vt_pino_thermal_reset(vt_pino_thermal_state_t *st, float ambient_c);

/* Update boundary conditions from BatteryManager telemetry and advance 1D PDE explicitly. */
void vt_pino_thermal_update(
    vt_pino_thermal_state_t *st,
    uint64_t now_us,
    float battery_temp_c,
    float current_ma,
    uint8_t charging
);

/* Lightweight predicted IC temp step on touch path (if >= 50ms elapsed). */
void vt_pino_thermal_tick(vt_pino_thermal_state_t *st, uint64_t now_us);

#ifdef __cplusplus
}
#endif

#endif /* VT_PINO_THERMAL_H */
