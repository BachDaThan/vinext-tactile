#ifndef VT_AFK_GUARD_H
#define VT_AFK_GUARD_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vt_afk_guard_state {
    float    accel_mag_ring[VT_IMU_WINDOW];
    float    gyro_mag_ring[VT_IMU_WINDOW];
    uint64_t flat_since_us;
    uint64_t last_pickup_us;
    uint32_t ring_head;
    uint32_t ring_count;
    float    last_accel_var;
    float    last_gyro_mean;
    uint8_t  proximity_covered;
    uint8_t  afk_active;
    uint8_t  discharge_pending;
    uint8_t  pad;
} vt_afk_guard_state_t;

void vt_afk_guard_reset(vt_afk_guard_state_t *st);

/* Feed accelerometer (m/s^2), gyroscope (rad/s), and proximity flag.
 * Returns true if a 150ms pickup micro-discharge pulse should be triggered right now. */
bool vt_afk_guard_update(
    vt_afk_guard_state_t *st,
    uint64_t now_us,
    float ax, float ay, float az,
    float gx, float gy, float gz,
    bool proximity_covered
);

/* Consume pending discharge flag (called by engine output / Kotlin service). */
bool vt_afk_guard_consume_discharge(vt_afk_guard_state_t *st);

#ifdef __cplusplus
}
#endif

#endif /* VT_AFK_GUARD_H */
