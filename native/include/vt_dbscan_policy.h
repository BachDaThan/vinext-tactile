#ifndef VT_DBSCAN_POLICY_H
#define VT_DBSCAN_POLICY_H

#include "vt_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct vt_heatmap_cell {
    uint16_t rapid_hits;       /* Decaying count of suspicious/rapid taps */
    uint16_t real_holds;       /* Decaying count of sustained real touches */
    uint8_t  cluster_id;       /* 0 = clean, >0 = DBSCAN ghost cluster */
    uint8_t  confidence;       /* 0..255 ghost probability score */
} vt_heatmap_cell_t;

/* 1.58-bit ternary quantized policy: weights in {-1, 0, +1}, packed 4 per byte */
typedef struct vt_dbscan_policy_state {
    vt_heatmap_cell_t cells[VT_HEATMAP_CELLS];
    uint8_t  packed_weights[(VT_POLICY_WEIGHT_COUNT + 3u) / 4u];
    uint64_t last_decay_us;
    uint32_t hotspot_count;
    float    adaptive_gain;    /* Output policy multiplier [0.75 .. 1.65] */
} vt_dbscan_policy_state_t;

void vt_dbscan_policy_reset(vt_dbscan_policy_state_t *st);

uint16_t vt_heatmap_cell_index(float x, float y, float width, float height);

/* Record a suspicious event (ghost/storm/high-freq jitter) in a grid cell. */
void vt_dbscan_record_ghost(vt_dbscan_policy_state_t *st, uint16_t cell_idx, uint64_t now_us);

/* Record a sustained legitimate touch (prevents false-positive hotspots under joystick thumb). */
void vt_dbscan_record_real_hold(vt_dbscan_policy_state_t *st, uint16_t cell_idx);

/* Re-run lightweight bounded 8x8 DBSCAN clustering and update ternary policy gain. */
void vt_dbscan_recluster(vt_dbscan_policy_state_t *st, float ic_temp_c, float buffer_pressure);

/* Returns true if cell belongs to an active ghost-tap cluster. */
bool vt_dbscan_is_hotspot(const vt_dbscan_policy_state_t *st, uint16_t cell_idx);

/* Read a ternary weight in {-1, 0, +1} at index [0, VT_POLICY_WEIGHT_COUNT). */
int8_t vt_policy_get_trit(const vt_dbscan_policy_state_t *st, uint32_t idx);

/* Periodic decay to keep heatmap responsive after screen cleaning/drying. */
void vt_dbscan_decay(vt_dbscan_policy_state_t *st, uint64_t now_us);

#ifdef __cplusplus
}
#endif

#endif /* VT_DBSCAN_POLICY_H */
