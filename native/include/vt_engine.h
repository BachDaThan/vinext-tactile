#ifndef VT_ENGINE_H
#define VT_ENGINE_H

#include "vt_types.h"
#include "vt_one_euro.h"
#include "vt_lif_fifo.h"
#include "vt_pino_thermal.h"
#include "vt_dbscan_policy.h"
#include "vt_safety.h"
#include "vt_afk_guard.h"
#include "vt_ghost_mirror.h"
#include "vt_mezo.h"
#include "vt_heat_hyst.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Complete engine state — statically sized to fit inside 8 KB L1 cache budget.
 * Note: post-quantum OTA verifier (vt_pq_verify.c) intentionally stays OUT of
 * this struct so the hot-path touch state stays ultra-compact in L1 cache. */
typedef struct vt_engine {
    uint32_t                 magic;
    uint32_t                 abi_version;
    uint32_t                 gate_depth;     /* Single-gate reentrancy/health guard */
    uint32_t                 gate_reserved;
    vt_config_t              cfg;
    vt_telemetry_t           tel;
    vt_one_euro_state_t      one_euro;
    vt_lif_fifo_state_t      lif_fifo;
    vt_pino_thermal_state_t  pino;
    vt_dbscan_policy_state_t dbscan;
    vt_safety_state_t        safety;
    vt_afk_guard_state_t     afk;
    vt_ghost_mirror_state_t  mirror;
    vt_mezo_state_t          mezo;
    vt_heat_hyst_state_t     heat_hyst;
    uint64_t                 last_event_ts_us;
} vt_engine_t;

#define VT_ENGINE_MAGIC 0x56544132u /* 'VTA2' (v2.0 Chrono-Phase) */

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

/* Main < 1 us zero-allocation hot path (uses default prediction_ms horizon). */
void vt_engine_process_touch(
    vt_engine_t *eng,
    const vt_touch_event_t *ev,
    vt_touch_output_t *out
);

/* VSync-locked hot path: clamps prediction strictly to upcoming Choreographer VSync deadline. */
void vt_engine_process_touch_vsync(
    vt_engine_t *eng,
    const vt_touch_event_t *ev,
    uint64_t next_vsync_us,
    vt_touch_output_t *out
);

/* Notify engine that the user tapped manual capacitor discharge (triggers O(1) MeZO update). */
void vt_engine_notify_manual_discharge(vt_engine_t *eng, uint64_t now_us);

/* Reset MeZO tuned parameters back to hardware profile defaults. */
void vt_engine_reset_mezo(vt_engine_t *eng);

/* Feed BatteryManager telemetry into PINO 1D heat PDE + HeatGuard Hysteresis. */
void vt_engine_update_thermal(
    vt_engine_t *eng,
    uint64_t now_us,
    float battery_temp_c,
    float current_ma,
    bool charging
);

/* API 30+ normalized getThermalHeadroom(30) forecast, NAN if unavailable. */
void vt_engine_update_thermal_adpf(
    vt_engine_t *eng, uint64_t now_us, float battery_temp_c,
    float current_ma, bool charging, float thermal_headroom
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
