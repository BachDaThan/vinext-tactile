#include "vt_afk_guard.h"
#include <math.h>
#include <string.h>

/* Minimum stillness duration on table before AFK guard locks wake/screen-on */
#define VT_AFK_FLAT_ENTER_US     3000000ULL  /* 3 seconds flat on desk */
/* Minimum time in AFK before picking up triggers a 150ms capacitor micro-discharge */
#define VT_AFK_DISCHARGE_COOLDOWN_US 10000000ULL

void vt_afk_guard_reset(vt_afk_guard_state_t *st) {
    memset(st, 0, sizeof(*st));
}

bool vt_afk_guard_update(
    vt_afk_guard_state_t *st,
    uint64_t now_us,
    float ax, float ay, float az,
    float gx, float gy, float gz,
    bool proximity_covered
) {
    if (!vt_is_finite_f(ax) || !vt_is_finite_f(ay) || !vt_is_finite_f(az) ||
        !vt_is_finite_f(gx) || !vt_is_finite_f(gy) || !vt_is_finite_f(gz)) {
        return false;
    }

    float accel_mag = sqrtf(ax * ax + ay * ay + az * az);
    float gyro_mag = sqrtf(gx * gx + gy * gy + gz * gz);

    st->accel_mag_ring[st->ring_head] = accel_mag;
    st->gyro_mag_ring[st->ring_head] = gyro_mag;
    st->ring_head = (st->ring_head + 1u) % VT_IMU_WINDOW;
    if (st->ring_count < VT_IMU_WINDOW) {
        st->ring_count++;
    }
    st->proximity_covered = proximity_covered ? 1u : 0u;

    /* Compute window mean and variance */
    float a_sum = 0.0f;
    float g_sum = 0.0f;
    for (uint32_t i = 0u; i < st->ring_count; ++i) {
        a_sum += st->accel_mag_ring[i];
        g_sum += st->gyro_mag_ring[i];
    }
    float inv_n = 1.0f / (float)st->ring_count;
    float a_mean = a_sum * inv_n;
    float g_mean = g_sum * inv_n;

    float a_var_sum = 0.0f;
    for (uint32_t i = 0u; i < st->ring_count; ++i) {
        float d = st->accel_mag_ring[i] - a_mean;
        a_var_sum += d * d;
    }
    float a_var = a_var_sum * inv_n;
    st->last_accel_var = a_var;
    st->last_gyro_mean = g_mean;

    /* Flat on table: |z| dominates gravity (~9.8 m/s^2), tiny variance, low gyro */
    bool flat_orient = (vt_absf(az) > 8.6f) && (vt_absf(ax) < 2.2f) && (vt_absf(ay) < 2.2f);
    bool very_still = (a_var < 0.06f) && (g_mean < 0.05f);
    bool table_or_covered = (flat_orient && very_still) || proximity_covered;

    /* Clear pickup motion detected */
    bool picked_up = (g_mean > 0.35f) || (a_var > 0.35f) || (vt_absf(az) < 7.8f && vt_absf(ax) + vt_absf(ay) > 4.0f);

    if (table_or_covered) {
        if (st->flat_since_us == 0ULL) {
            st->flat_since_us = now_us;
        } else if (!st->afk_active && now_us >= st->flat_since_us &&
                   (now_us - st->flat_since_us) >= VT_AFK_FLAT_ENTER_US) {
            st->afk_active = 1u;
        }
        return false;
    }

    /* User moved/picked up phone */
    bool trigger_discharge = false;
    if (st->afk_active && picked_up && !proximity_covered) {
        st->afk_active = 0u;
        st->flat_since_us = 0ULL;
        bool cooldown_ok = (st->last_pickup_us == 0ULL) ||
                           (now_us >= st->last_pickup_us &&
                            (now_us - st->last_pickup_us) >= VT_AFK_DISCHARGE_COOLDOWN_US);
        if (cooldown_ok) {
            st->last_pickup_us = now_us;
            st->discharge_pending = 1u;
            trigger_discharge = true;
        }
    } else if (!flat_orient && !proximity_covered) {
        st->flat_since_us = 0ULL;
    }

    return trigger_discharge;
}

bool vt_afk_guard_consume_discharge(vt_afk_guard_state_t *st) {
    if (st->discharge_pending) {
        st->discharge_pending = 0u;
        return true;
    }
    return false;
}
