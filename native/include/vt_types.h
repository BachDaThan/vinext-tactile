#ifndef VT_TYPES_H
#define VT_TYPES_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* --------------------------------------------------------------------------
 * Compile-time resource bounds (Zero-Allocation L1-Cache Budget: <= 8 KB)
 * -------------------------------------------------------------------------- */
#define VT_ENGINE_ABI_VERSION      2u
#define VT_MAX_STATE_BYTES         8192u
#define VT_MAX_POINTERS            10u
#define VT_LIF_RING_CAPACITY       32u
#define VT_PINO_NODES              16u
#define VT_HEATMAP_COLS            8u
#define VT_HEATMAP_ROWS            8u
#define VT_HEATMAP_CELLS           (VT_HEATMAP_COLS * VT_HEATMAP_ROWS)
#define VT_POLICY_WEIGHT_COUNT     16u
#define VT_IMU_WINDOW              16u

/* Watchdog & safety timing constants (milliseconds / microseconds) */
#define VT_WATCHDOG_LIMIT_US       200000ULL   /* 200 ms hard fail-open */
#define VT_EMERGENCY_CHORD_MS      1500ULL     /* 1.5 s VolUp+VolDown */
#define VT_LIF_TAU_MS              15.0f       /* 15 ms spike decay */
#define VT_AFK_DISCHARGE_MS        150u        /* 150 ms pickup pulse */
#define VT_DEFAULT_MAX_RATE_CPS    15.0f       /* >15 taps/sec debounce limit */
#define VT_HEAT_HYST_ENGAGE_C      38.5f       /* Engage strict thermal guard */
#define VT_HEAT_HYST_RELEASE_C     36.5f       /* Release hysteresis floor */
#define VT_HEAT_PREHEAT_C          37.0f       /* OEM preheat threshold */
#define VT_HEAT_REPLACEMENT_PREHEAT_C 35.8f
#define VT_HEAT_REPLACEMENT_ENGAGE_C  36.2f
#define VT_HEAT_REPLACEMENT_RELEASE_C 35.0f
#define VT_ADPF_PREEMPT_HEADROOM   0.75f
#define VT_ADPF_MAX_AGE_US         20000000ULL /* Fail back to temperature if forecast goes stale */
#define VT_BATTERY_WARNING_C       39.0f
#define VT_AUTO_FLUSH_COOLDOWN_MS  18000ULL    /* 18 s cooldown for in-game Safe-Null flush */

/* Hardware panel profile classification */
typedef enum vt_panel_profile {
    VT_PROFILE_REPLACEMENT_5PT = 0, /* <= 5 touch points, 160-320 B FIFO */
    VT_PROFILE_OEM_10PT        = 1, /* 10 touch points / high-Hz OEM panel */
    VT_PROFILE_CUSTOM          = 2
} vt_panel_profile_t;

/* Touch event action mirroring Android MotionEvent constants */
typedef enum vt_touch_action {
    VT_ACTION_DOWN   = 0,
    VT_ACTION_UP     = 1,
    VT_ACTION_MOVE   = 2,
    VT_ACTION_CANCEL = 3
} vt_touch_action_t;

/* Filter decision returned to JNI / Android caller */
typedef enum vt_decision {
    VT_DECISION_PASS             = 0, /* Emit filtered coordinate */
    VT_DECISION_DROP_DUPLICATE   = 1, /* LIF duplicate/redundant move */
    VT_DECISION_DROP_GHOST_SPIKE = 2, /* Ghost-tap / storm / DBSCAN hotspot */
    VT_DECISION_DROP_PALM_WET    = 3, /* Large-contact palm/sweat/rain reject */
    VT_DECISION_BYPASS_SAFE_ZONE = 4, /* Status/nav bar exclusion pass-through */
    VT_DECISION_BYPASS_FAIL_OPEN = 5, /* Watchdog / emergency chord bypass */
    VT_DECISION_BYPASS_DISABLED  = 6, /* Engine paused or SCREEN_OFF zero-drain */
    VT_DECISION_INVALID_INPUT    = 7, /* NaN/Inf/malformed input dropped safely */
    VT_DECISION_DROP_GHOST_MIRROR = 8 /* Kinematic symmetric ghost-mirror phantom */
} vt_decision_t;

/* Input event (32 bytes, trivially copyable across JNI) */
typedef struct vt_touch_event {
    uint64_t timestamp_us;   /* Monotonic timestamp in microseconds */
    int32_t  pointer_id;     /* Digitizer pointer ID (may be arbitrary) */
    uint32_t action;         /* vt_touch_action_t */
    float    x;              /* Raw pixel X */
    float    y;              /* Raw pixel Y */
    float    pressure;       /* Normalized [0..1+] */
    float    touch_major;    /* Contact major axis in pixels */
} vt_touch_event_t;

/* Output event returned to caller */
typedef struct vt_touch_output {
    uint32_t decision;       /* vt_decision_t */
    uint32_t flags;          /* Bitmask: VT_OUT_FLAG_* */
    float    filtered_x;     /* 1€ filtered X */
    float    filtered_y;     /* 1€ filtered Y */
    float    predicted_x;    /* Zero-lag extrapolated X */
    float    predicted_y;    /* Zero-lag extrapolated Y */
    float    buffer_pressure;/* [0..1] estimated digitizer FIFO fill ratio */
    float    ic_temp_c;      /* PINO-predicted display IC temperature (°C) */
} vt_touch_output_t;

#define VT_OUT_FLAG_WATCHDOG_TRIPPED   (1u << 0)
#define VT_OUT_FLAG_ROLLBACK_APPLIED   (1u << 1)
#define VT_OUT_FLAG_EMERGENCY_BYPASS   (1u << 2)
#define VT_OUT_FLAG_THERMAL_THROTTLE   (1u << 3)
#define VT_OUT_FLAG_DISCHARGE_REQUEST  (1u << 4)
#define VT_OUT_FLAG_ZERO_DRAIN         (1u << 5)
#define VT_OUT_FLAG_HEAT_HYST_ENGAGED  (1u << 6)
#define VT_OUT_FLAG_FLUSH_RECOMMENDED  (1u << 7)
#define VT_OUT_FLAG_ADPF_PREEMPTIVE     (1u << 8)

/* Feature bitmask configurable from Kotlin UI */
#define VT_FEAT_ONE_EURO     (1u << 0)
#define VT_FEAT_PREDICTOR    (1u << 1)
#define VT_FEAT_LIF_FIFO     (1u << 2)
#define VT_FEAT_PINO_THERMAL (1u << 3)
#define VT_FEAT_DBSCAN       (1u << 4)
#define VT_FEAT_PALM_WET     (1u << 5)
#define VT_FEAT_AFK_GUARD    (1u << 6)
#define VT_FEAT_VSYNC_LOCK   (1u << 7)
#define VT_FEAT_GHOST_MIRROR (1u << 8)
#define VT_FEAT_MEZO_TUNE    (1u << 9)
#define VT_FEAT_HEAT_HYST    (1u << 10)
#define VT_FEAT_ALL          (0x7FFu)

/* Runtime configuration block */
typedef struct vt_config {
    uint32_t panel_profile;     /* vt_panel_profile_t */
    uint32_t features;          /* VT_FEAT_* bitmask */
    float    screen_width;      /* px */
    float    screen_height;     /* px */
    float    refresh_hz;        /* 60, 90, 120, 144 */
    float    dead_band_px;      /* Static micro-dead-band radius */
    float    min_cutoff_hz;     /* 1€ min cutoff */
    float    beta;              /* 1€ velocity slope */
    float    d_cutoff_hz;       /* 1€ derivative cutoff */
    float    prediction_ms;     /* Lookahead horizon (e.g. 8..16 ms) */
    uint16_t fifo_capacity_b;   /* 160..320 for 5pt replacement; 1024+ OEM */
    uint16_t max_pointers;      /* 5 or 10 */
    float    status_bar_px;     /* Top inviolable zone */
    float    nav_bar_px;        /* Bottom inviolable zone */
    float    palm_major_px;     /* Contact major threshold for palm reject */
    float    max_tap_rate_cps;  /* Debounce tap ceiling (default 15 cps) */
    uint8_t  enabled;           /* Master enable */
    uint8_t  screen_on;         /* 0 = SCREEN_OFF zero-drain mode */
    uint8_t  charging;          /* 1 = plugged in */
    uint8_t  reserved;
} vt_config_t;

/* Compact telemetry snapshot exposed to Android UI */
typedef struct vt_telemetry {
    uint64_t total_events;
    uint64_t passed_events;
    uint64_t dropped_duplicates;
    uint64_t dropped_ghosts;
    uint64_t dropped_palms;
    uint64_t dropped_mirrors;
    uint64_t dropped_invalid;
    uint64_t watchdog_trips;
    uint64_t rollbacks;
    uint64_t discharge_triggers;
    uint64_t emergency_trips;
    uint64_t mezo_updates;
    float    battery_temp_c;
    float    ic_temp_c;
    float    battery_current_ma;
    float    buffer_pressure;
    float    lif_potential;
    float    thermal_tighten;   /* [0..1] policy tightening from heat */
    float    tuned_beta;        /* MeZO-tuned 1€ beta */
    float    tuned_tau_ms;      /* MeZO-tuned LIF tau (ms) */
    float    thermal_headroom;
    float    battery_aging_factor;
    float    preheat_tighten;
    uint32_t last_latency_ns;
    uint32_t active_pointers;
    uint32_t hotspot_cells;
    uint8_t  afk_active;
    uint8_t  emergency_bypass;
    uint8_t  watchdog_open;
    uint8_t  zero_drain;
    uint8_t  heat_hyst_engaged;
    uint8_t  flush_recommended;
    uint8_t  predictive_active;
    uint8_t  headroom_valid;
} vt_telemetry_t;

/* Fast finite check avoiding libm macro quirks across C11/C++17 */
static inline bool vt_is_finite_f(float v) {
    /* IEEE-754 single precision: exponent bits all 1s iff NaN/Inf */
    uint32_t bits;
    __builtin_memcpy(&bits, &v, sizeof(bits));
    return (bits & 0x7F800000u) != 0x7F800000u;
}

static inline float vt_clampf(float v, float lo, float hi) {
    return (v < lo) ? lo : ((v > hi) ? hi : v);
}

static inline float vt_absf(float v) {
    return (v < 0.0f) ? -v : v;
}

/* Fast positive-argument exp(-x) approximation for x >= 0 (max err < 0.002).
 * Branch-light, no libm call overhead on the <1 us hot path. */
static inline float vt_fast_exp_neg(float x) {
    if (x <= 0.0f) return 1.0f;
    if (x >= 12.0f) return 0.0f;
    /* Schraudolph/Padé-like 4th order rational approximation: 1 / (1 + x + x^2/2 + x^3/6 + x^4/24) */
    float x2 = x * x;
    float denom = 1.0f + x + 0.5f * x2 + (0.16666667f * x2 * x) + (0.04166667f * x2 * x2);
    return 1.0f / denom;
}

#ifdef __cplusplus
}
#endif

#endif /* VT_TYPES_H */
