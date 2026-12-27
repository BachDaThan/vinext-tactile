#ifndef VT_ENGINE_H
#define VT_ENGINE_H

#include "vt_types.h"
#include "vt_one_euro.h"
#include "vt_lif_fifo.h"
#include "vt_pino_thermal.h"
#include "vt_dbscan_policy.h"
#include "vt_safety.h"
#include "vt_afk_guard.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Complete engine state — statically sized to fit inside 8 KB L1 cache budget */
typedef struct vt_engine {
    uint32_t               magic;
    uint32_t               abi_version;
    vt_config_t            cfg;
    vt_telemetry_t         tel;
    vt_one_euro_state_t    one_euro;
    vt_lif_fifo_state_t    lif_fifo;
    vt_pino_thermal_state_t pino;
    vt_dbscan_policy_state_t dbscan;
    vt_safety_state_t      safety;
    vt_afk_guard_state_t   afk;
    uint64_t               last_event_ts_us;
} vt_engine_t;

#define VT_ENGINE_MAGIC 0x56544143u /* 'VTAC' */

#if defined(__STDC_VERSION__) && __STDC_VERSION__ >= 201112L
_Static_assert(sizeof(vt_engine_t) <= VT_MAX_STATE_BYTES,
               "vt_engine_t exceeds 8 KB L1 cache budget!");
#elif defined(__cplusplus)
static_assert(sizeof(vt_engine_t) <= VT_MAX_STATE_BYTES,
              "vt_engine_t exceeds 8 KB L1 cache budget!");
#endif

/* Populate a sensible default config for the requested hardware panel profile. */
void vt_config_init_default(vt_config_t *cfg, vt_panel_profile_t profile);

/* Zero-allocation initialization on caller-owned or static memory. */
void vt_engine_init(vt_engine_t *eng, const vt_config_t *cfg);

/* Update runtime configuration (sanitizes unsafe values). */
void vt_engine_configure(vt_engine_t *eng, const vt_config_t *cfg);

/* Main < 1 us zero-allocation hot path. */
void vt_engine_process_touch(
    vt_engine_t *eng,
    const vt_touch_event_t *ev,
    vt_touch_output_t *out
);

/* Feed BatteryManager telemetry into PINO 1D heat PDE predictor. */
void vt_engine_update_thermal(
    vt_engine_t *eng,
    uint64_t now_us,
    float battery_temp_c,
    float current_ma,
    bool charging
);

/* Feed IMU + proximity sample into anti-AFK guard; returns true if 150ms discharge triggered. */
bool vt_engine_update_imu(
    vt_engine_t *eng,
    uint64_t now_us,
    float ax, float ay, float az,
    float gx, float gy, float gz,
    bool proximity_covered
);

/* Feed Volume Up / Volume Down key state for emergency 1.5s bypass chord. */
bool vt_engine_update_volume_keys(
    vt_engine_t *eng,
    uint64_t now_ms,
    bool vol_up_pressed,
    bool vol_down_pressed
);

/* Toggle screen-on / SCREEN_OFF zero-drain mode. */
void vt_engine_set_screen_on(vt_engine_t *eng, bool screen_on);

/* Clear emergency bypass & watchdog latch (explicit user recovery action). */
void vt_engine_reset_safety(vt_engine_t *eng);

/* Manually trigger clean-state rollback (e.g., after noise burst or app switch). */
bool vt_engine_force_rollback(vt_engine_t *eng);

/* Snapshot current telemetry counters. */
void vt_engine_get_telemetry(const vt_engine_t *eng, vt_telemetry_t *out);

/* Return compile-time size of engine state in bytes. */
uint32_t vt_engine_state_size_bytes(void);

#ifdef __cplusplus
}
#endif

#endif /* VT_ENGINE_H */
