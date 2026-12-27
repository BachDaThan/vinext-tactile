#include "vt_dbscan_policy.h"
#include <string.h>

/* Pack a ternary weight {-1, 0, +1} into 2 bits (1.58-bit BitNet-style storage) */
static void set_trit(vt_dbscan_policy_state_t *st, uint32_t idx, int8_t val) {
    if (idx >= VT_POLICY_WEIGHT_COUNT) return;
    uint32_t byte_i = idx >> 2u;
    uint32_t shift = (idx & 3u) << 1u;
    uint8_t enc = (uint8_t)((val > 0) ? 2u : ((val < 0) ? 0u : 1u)); /* 0=-1, 1=0, 2=+1 */
    st->packed_weights[byte_i] = (uint8_t)((st->packed_weights[byte_i] & ~(3u << shift)) | (enc << shift));
}

int8_t vt_policy_get_trit(const vt_dbscan_policy_state_t *st, uint32_t idx) {
    if (idx >= VT_POLICY_WEIGHT_COUNT) return 0;
    uint32_t byte_i = idx >> 2u;
    uint32_t shift = (idx & 3u) << 1u;
    uint8_t enc = (uint8_t)((st->packed_weights[byte_i] >> shift) & 3u);
    if (enc == 2u) return 1;
    if (enc == 0u) return -1;
    return 0;
}

void vt_dbscan_policy_reset(vt_dbscan_policy_state_t *st) {
    memset(st, 0, sizeof(*st));
    /* Default balanced 1.58-bit policy weights: heat(+), pressure(+), holds(-), ghosts(+) */
    static const int8_t init_trits[VT_POLICY_WEIGHT_COUNT] = {
        +1, +1, +1, -1,  0, +1, +1, -1,
        +1,  0, -1, +1,  0, +1, -1, +1
    };
    for (uint32_t i = 0u; i < VT_POLICY_WEIGHT_COUNT; ++i) {
        set_trit(st, i, init_trits[i]);
    }
    st->adaptive_gain = 1.0f;
}

uint16_t vt_heatmap_cell_index(float x, float y, float width, float height) {
    float w = (width > 1.0f) ? width : 1080.0f;
    float h = (height > 1.0f) ? height : 2400.0f;
    float nx = vt_clampf(x / w, 0.0f, 0.999f);
    float ny = vt_clampf(y / h, 0.0f, 0.999f);
    uint32_t col = (uint32_t)(nx * (float)VT_HEATMAP_COLS);
    uint32_t row = (uint32_t)(ny * (float)VT_HEATMAP_ROWS);
    if (col >= VT_HEATMAP_COLS) col = VT_HEATMAP_COLS - 1u;
    if (row >= VT_HEATMAP_ROWS) row = VT_HEATMAP_ROWS - 1u;
    return (uint16_t)(row * VT_HEATMAP_COLS + col);
}

void vt_dbscan_decay(vt_dbscan_policy_state_t *st, uint64_t now_us) {
    if (st->last_decay_us == 0ULL) {
        st->last_decay_us = now_us;
        return;
    }
    if (now_us <= st->last_decay_us || (now_us - st->last_decay_us) < 2000000ULL) {
        return;
    }
    st->last_decay_us = now_us;
    for (uint32_t i = 0u; i < VT_HEATMAP_CELLS; ++i) {
        st->cells[i].rapid_hits = (uint16_t)(st->cells[i].rapid_hits / 2u);
        st->cells[i].real_holds = (uint16_t)((st->cells[i].real_holds * 3u) / 4u);
    }
}

void vt_dbscan_record_ghost(vt_dbscan_policy_state_t *st, uint16_t cell_idx, uint64_t now_us) {
    if (cell_idx >= VT_HEATMAP_CELLS) return;
    vt_dbscan_decay(st, now_us);
    vt_heatmap_cell_t *c = &st->cells[cell_idx];
    if (c->rapid_hits < 60000u) c->rapid_hits++;
    int32_t score = (int32_t)c->rapid_hits * 22 - (int32_t)c->real_holds * 12;
    c->confidence = (uint8_t)vt_clampf((float)score, 0.0f, 255.0f);
}

void vt_dbscan_record_real_hold(vt_dbscan_policy_state_t *st, uint16_t cell_idx) {
    if (cell_idx >= VT_HEATMAP_CELLS) return;
    vt_heatmap_cell_t *c = &st->cells[cell_idx];
    if (c->real_holds < 60000u) c->real_holds++;
    int32_t score = (int32_t)c->rapid_hits * 22 - (int32_t)c->real_holds * 12;
    c->confidence = (uint8_t)vt_clampf((float)score, 0.0f, 255.0f);
}

/* Bounded zero-allocation DBSCAN over 8x8 spatial heatmap (eps = 1 cell, minPts = 2) */
void vt_dbscan_recluster(vt_dbscan_policy_state_t *st, float ic_temp_c, float buffer_pressure) {
    uint8_t next_cluster = 1u;
    uint32_t hotspots = 0u;

    for (uint32_t i = 0u; i < VT_HEATMAP_CELLS; ++i) {
        st->cells[i].cluster_id = 0u;
    }

    for (uint32_t r = 0u; r < VT_HEATMAP_ROWS; ++r) {
        for (uint32_t c = 0u; c < VT_HEATMAP_COLS; ++c) {
            uint32_t idx = r * VT_HEATMAP_COLS + c;
            if (st->cells[idx].confidence < 110u) continue;

            /* Count neighbor cells with elevated ghost hits (eps = 1 grid cell) */
            uint32_t neighbors = 0u;
            uint8_t neighbor_cid = 0u;
            for (int dr = -1; dr <= 1; ++dr) {
                for (int dc = -1; dc <= 1; ++dc) {
                    int nr = (int)r + dr;
                    int nc = (int)c + dc;
                    if (nr < 0 || nr >= (int)VT_HEATMAP_ROWS || nc < 0 || nc >= (int)VT_HEATMAP_COLS) {
                        continue;
                    }
                    uint32_t nidx = (uint32_t)nr * VT_HEATMAP_COLS + (uint32_t)nc;
                    if (st->cells[nidx].rapid_hits >= 3u) {
                        neighbors++;
                        if (neighbor_cid == 0u && st->cells[nidx].cluster_id > 0u) {
                            neighbor_cid = st->cells[nidx].cluster_id;
                        }
                    }
                }
            }

            /* Core point if >= 2 noisy neighbors or extreme single-cell crack spike */
            if (neighbors >= 2u || st->cells[idx].rapid_hits >= 8u) {
                if (neighbor_cid > 0u) {
                    st->cells[idx].cluster_id = neighbor_cid;
                } else {
                    st->cells[idx].cluster_id = next_cluster;
                    if (next_cluster < 250u) next_cluster++;
                }
                hotspots++;
            }
        }
    }

    st->hotspot_count = hotspots;

    /* 1.58-bit ternary linear policy inference (adds/subs only — 0 multiplications!) */
    float feat[4];
    feat[0] = vt_clampf((ic_temp_c - 30.0f) / 15.0f, 0.0f, 1.0f);
    feat[1] = vt_clampf(buffer_pressure, 0.0f, 1.0f);
    feat[2] = vt_clampf((float)hotspots / 6.0f, 0.0f, 1.0f);
    feat[3] = (hotspots == 0u) ? 0.5f : 0.0f;

    float acc = 0.0f;
    for (uint32_t i = 0u; i < 4u; ++i) {
        int8_t w = vt_policy_get_trit(st, i);
        if (w > 0) acc += feat[i];
        else if (w < 0) acc -= feat[i];
    }
    st->adaptive_gain = vt_clampf(1.0f + 0.22f * acc, 0.75f, 1.65f);
}

bool vt_dbscan_is_hotspot(const vt_dbscan_policy_state_t *st, uint16_t cell_idx) {
    if (cell_idx >= VT_HEATMAP_CELLS) return false;
    return st->cells[cell_idx].cluster_id > 0u && st->cells[cell_idx].confidence >= 140u;
}
