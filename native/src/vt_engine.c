#include "vt_engine.h"
#include <string.h>
#include <math.h>

/* Single-gate FFI entry guard (inspired by ViNext v11.0 vxs_gate_enter) */
static inline bool vt_gate_enter(vt_engine_t *eng) {
    if (eng == NULL || eng->magic != VT_ENGINE_MAGIC) {
        return false;
    }
    if (eng->gate_depth != 0u) {
        return false;
    }
    eng->gate_depth = 1u;
    return true;
}

static inline void vt_gate_leave(vt_engine_t *eng) {
    if (eng != NULL) {
        eng->gate_depth = 0u;
    }
}

void vt_config_init_default(vt_config_t *cfg, vt_panel_profile_t profile) {
    memset(cfg, 0, sizeof(*cfg));
    cfg->panel_profile = (uint32_t)profile;
    cfg->features = VT_FEAT_ALL;
    cfg->screen_width = 1080.0f;
    cfg->screen_height = 2400.0f;
    cfg->status_bar_px = 88.0f;
    cfg->nav_bar_px = 128.0f;
    cfg->d_cutoff_hz = 1.0f;
    cfg->max_tap_rate_cps = VT_DEFAULT_MAX_RATE_CPS;
    cfg->enabled = 1u;
    cfg->screen_on = 1u;

    if (profile == VT_PROFILE_REPLACEMENT_5PT) {
        cfg->refresh_hz = 60.0f;
        cfg->dead_band_px = 2.6f;
        cfg->min_cutoff_hz = 1.15f;
        cfg->beta = 0.012f;
        cfg->prediction_ms = 11.0f;
        cfg->fifo_capacity_b = 320u;
        cfg->max_pointers = 5u;
        cfg->palm_major_px = 82.0f;
    } else {
        /* VT_PROFILE_OEM_10PT / high-Hz pro-gaming */
        cfg->refresh_hz = 120.0f;
        cfg->dead_band_px = 1.5f;
        cfg->min_cutoff_hz = 1.80f;
        cfg->beta = 0.020f;
        cfg->prediction_ms = 6.5f;
        cfg->fifo_capacity_b = 1024u;
        cfg->max_pointers = 10u;
        cfg->palm_major_px = 96.0f;
    }
}

static void sanitize_config(vt_config_t *cfg) {
    if (!vt_is_finite_f(cfg->screen_width) || cfg->screen_width < 100.0f) cfg->screen_width = 1080.0f;
    if (!vt_is_finite_f(cfg->screen_height) || cfg->screen_height < 100.0f) cfg->screen_height = 2400.0f;
    if (!vt_is_finite_f(cfg->refresh_hz)) cfg->refresh_hz = 60.0f;
    cfg->refresh_hz = vt_clampf(cfg->refresh_hz, 30.0f, 240.0f);
    if (!vt_is_finite_f(cfg->dead_band_px)) cfg->dead_band_px = 2.0f;
    cfg->dead_band_px = vt_clampf(cfg->dead_band_px, 0.0f, 16.0f);
    if (!vt_is_finite_f(cfg->min_cutoff_hz)) cfg->min_cutoff_hz = 1.2f;
    cfg->min_cutoff_hz = vt_clampf(cfg->min_cutoff_hz, 0.2f, 20.0f);
    if (!vt_is_finite_f(cfg->beta)) cfg->beta = 0.015f;
    cfg->beta = vt_clampf(cfg->beta, 0.0f, 1.0f);
    if (!vt_is_finite_f(cfg->d_cutoff_hz)) cfg->d_cutoff_hz = 1.0f;
    cfg->d_cutoff_hz = vt_clampf(cfg->d_cutoff_hz, 0.2f, 10.0f);
    if (!vt_is_finite_f(cfg->prediction_ms)) cfg->prediction_ms = 8.0f;
    cfg->prediction_ms = vt_clampf(cfg->prediction_ms, 0.0f, 20.0f);
    if (cfg->fifo_capacity_b < 64u) cfg->fifo_capacity_b = 320u;
    if (cfg->max_pointers == 0u || cfg->max_pointers > VT_MAX_POINTERS) cfg->max_pointers = VT_MAX_POINTERS;
    if (!vt_is_finite_f(cfg->status_bar_px) || cfg->status_bar_px < 0.0f) cfg->status_bar_px = 80.0f;
    if (!vt_is_finite_f(cfg->nav_bar_px) || cfg->nav_bar_px < 0.0f) cfg->nav_bar_px = 120.0f;
    if (!vt_is_finite_f(cfg->palm_major_px) || cfg->palm_major_px < 20.0f) cfg->palm_major_px = 88.0f;
    if (!vt_is_finite_f(cfg->max_tap_rate_cps) || cfg->max_tap_rate_cps < 5.0f) cfg->max_tap_rate_cps = VT_DEFAULT_MAX_RATE_CPS;
}

void vt_engine_init(vt_engine_t *eng, const vt_config_t *cfg) {
    memset(eng, 0, sizeof(*eng));
    eng->magic = VT_ENGINE_MAGIC;
    eng->abi_version = VT_ENGINE_ABI_VERSION;
    if (cfg != NULL) {
        eng->cfg = *cfg;
    } else {
        vt_config_init_default(&eng->cfg, VT_PROFILE_REPLACEMENT_5PT);
    }
    sanitize_config(&eng->cfg);
    vt_one_euro_reset(&eng->one_euro);
    vt_lif_fifo_reset(&eng->lif_fifo);
    vt_pino_thermal_reset(&eng->pino, 30.0f);
    vt_dbscan_policy_reset(&eng->dbscan);
    vt_safety_reset(&eng->safety);
    vt_afk_guard_reset(&eng->afk);
    vt_ghost_mirror_reset(&eng->mirror);
    vt_mezo_reset(&eng->mezo, eng->cfg.beta, VT_LIF_TAU_MS);
    vt_heat_hyst_reset(&eng->heat_hyst);
    vt_heat_hyst_configure_panel(&eng->heat_hyst, eng->cfg.max_pointers);
}

void vt_engine_configure(vt_engine_t *eng, const vt_config_t *cfg) {
    if (!vt_gate_enter(eng) || cfg == NULL) {
        vt_gate_leave(eng);
        return;
    }
    eng->cfg = *cfg;
    sanitize_config(&eng->cfg);
    vt_heat_hyst_configure_panel(&eng->heat_hyst, eng->cfg.max_pointers);
    float temp = fmaxf(eng->pino.battery_temp_c, eng->pino.ic_temp_c);
    vt_heat_hyst_update(&eng->heat_hyst, temp);
    vt_gate_leave(eng);
}

static uint32_t count_active_pointers(const vt_one_euro_state_t *oe) {
    uint32_t n = 0u;
    for (uint32_t i = 0u; i < VT_MAX_POINTERS; ++i) {
        if (oe->slots[i].active) n++;
    }
    return n;
}

void vt_engine_process_touch_vsync(
    vt_engine_t *eng,
    const vt_touch_event_t *ev,
    uint64_t next_vsync_us,
    vt_touch_output_t *out
) {
    if (ev == NULL || out == NULL) return;
    memset(out, 0, sizeof(*out));
    out->filtered_x = ev->x;
    out->filtered_y = ev->y;
    out->predicted_x = ev->x;
    out->predicted_y = ev->y;

    /* Single-gate safety check: fail-open if state uninitialized or re-entrant */
    if (!vt_gate_enter(eng)) {
        out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
        return;
    }

    out->ic_temp_c = eng->pino.ic_temp_c;
    out->buffer_pressure = eng->lif_fifo.buffer_pressure;

    /* 0. Zero-Drain SCREEN_OFF mode: immediate return (0% CPU) */
    if (!eng->cfg.screen_on) {
        out->decision = VT_DECISION_BYPASS_DISABLED;
        out->flags |= VT_OUT_FLAG_ZERO_DRAIN;
        vt_gate_leave(eng);
        return;
    }

    eng->tel.total_events++;

    /* Check if AFK pickup scheduled a 150ms capacitor discharge */
    if (vt_afk_guard_consume_discharge(&eng->afk)) {
        out->flags |= VT_OUT_FLAG_DISCHARGE_REQUEST;
        eng->tel.discharge_triggers++;
    }

    /* 1. Disabled or Emergency Hardware Chord Bypass (VolUp+VolDown 1.5s) */
    if (!eng->cfg.enabled) {
        out->decision = VT_DECISION_BYPASS_DISABLED;
        eng->tel.passed_events++;
        vt_gate_leave(eng);
        return;
    }
    if (eng->safety.emergency_bypass) {
        out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
        out->flags |= VT_OUT_FLAG_EMERGENCY_BYPASS;
        eng->tel.passed_events++;
        vt_gate_leave(eng);
        return;
    }

    /* 2. Input sanitization: reject NaN/Inf/bogus actions before touching filter state */
    if (!vt_is_finite_f(ev->x) || !vt_is_finite_f(ev->y) ||
        !vt_is_finite_f(ev->pressure) || !vt_is_finite_f(ev->touch_major) ||
        ev->action > VT_ACTION_CANCEL) {
        out->decision = VT_DECISION_INVALID_INPUT;
        out->filtered_x = 0.0f;
        out->filtered_y = 0.0f;
        out->predicted_x = 0.0f;
        out->predicted_y = 0.0f;
        eng->tel.dropped_invalid++;
        vt_gate_leave(eng);
        return;
    }

    /* 3. Inviolable Escape Zone: status bar & navigation bar ALWAYS pass untouched */
    if (vt_safety_in_exclusion_zone(&eng->cfg, ev->y)) {
        out->decision = VT_DECISION_BYPASS_SAFE_ZONE;
        vt_safety_record_pass(&eng->safety, ev->timestamp_us);
        eng->tel.passed_events++;
        vt_gate_leave(eng);
        return;
    }

    /* 4. PINO + profile-specific HeatGuard + independent ADPF forecast. */
    float tighten = 0.0f;
    bool heat_engaged = false;
    if (eng->cfg.features & VT_FEAT_PINO_THERMAL) {
        vt_pino_thermal_tick(&eng->pino, ev->timestamp_us);
        tighten = eng->pino.thermal_tighten;
        if (eng->pino.ic_temp_c >= 38.0f) {
            out->flags |= VT_OUT_FLAG_THERMAL_THROTTLE;
        }
    }
    if (eng->cfg.features & VT_FEAT_HEAT_HYST) {
        /* Expire ADPF even when PINO feature is switched off. */
        if (eng->pino.headroom_valid && (ev->timestamp_us < eng->pino.headroom_sample_us ||
            ev->timestamp_us - eng->pino.headroom_sample_us > VT_ADPF_MAX_AGE_US)) {
            eng->pino.headroom_valid = 0u;
        }
        vt_heat_hyst_update_headroom(&eng->heat_hyst,
            eng->pino.headroom_valid ? eng->pino.thermal_headroom : -1.0f);
        float eff_temp = (eng->pino.battery_temp_c > eng->pino.ic_temp_c)
            ? eng->pino.battery_temp_c
            : eng->pino.ic_temp_c;
        heat_engaged = vt_heat_hyst_update(&eng->heat_hyst, eff_temp);
        float preheat = vt_heat_hyst_preheat_tighten(&eng->heat_hyst, eff_temp, eng->cfg.max_pointers);
        if (preheat > tighten) {
            tighten = preheat;
        }
        if (eff_temp >= eng->heat_hyst.preheat_c || eng->heat_hyst.predictive_active) {
            out->flags |= VT_OUT_FLAG_THERMAL_THROTTLE;
        }
        if (heat_engaged) out->flags |= VT_OUT_FLAG_HEAT_HYST_ENGAGED;
        if (eng->heat_hyst.predictive_active) out->flags |= VT_OUT_FLAG_ADPF_PREEMPTIVE;
        if (vt_heat_hyst_should_auto_flush(&eng->heat_hyst, ev->timestamp_us / 1000ULL, VT_AUTO_FLUSH_COOLDOWN_MS)) {
            out->flags |= VT_OUT_FLAG_FLUSH_RECOMMENDED;
        }
    }
    out->ic_temp_c = eng->pino.ic_temp_c;

    /* 5. Watchdog already open -> direct fail-open pass-through */
    if (eng->safety.watchdog_open) {
        out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
        out->flags |= VT_OUT_FLAG_WATCHDOG_TRIPPED;
        eng->tel.passed_events++;
        vt_gate_leave(eng);
        return;
    }

    /* 6. Kinematic Ghost-Mirror Disentangler (sweat/heat symmetric phantom points) */
    if (eng->cfg.features & VT_FEAT_GHOST_MIRROR) {
        if (vt_ghost_mirror_is_phantom(&eng->mirror, &eng->cfg, ev)) {
            if (vt_safety_watchdog_check(&eng->safety, ev->timestamp_us, true)) {
                out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
                out->flags |= VT_OUT_FLAG_WATCHDOG_TRIPPED;
                eng->tel.passed_events++;
                vt_gate_leave(eng);
                return;
            }
            out->decision = VT_DECISION_DROP_GHOST_MIRROR;
            eng->tel.dropped_mirrors++;
            vt_gate_leave(eng);
            return;
        }
    }

    /* Compute spatial heatmap cell */
    uint16_t cell_idx = vt_heatmap_cell_index(ev->x, ev->y, eng->cfg.screen_width, eng->cfg.screen_height);

    /* 7. Palm / wet-sweat / raindrop large-contact rejection (never drop UP/CANCEL) */
    if ((eng->cfg.features & VT_FEAT_PALM_WET) &&
        (ev->action == VT_ACTION_DOWN || ev->action == VT_ACTION_MOVE)) {
        float palm_thresh = eng->cfg.palm_major_px * (1.0f - 0.12f * tighten);
        if (ev->touch_major >= palm_thresh || (ev->touch_major >= palm_thresh * 0.78f && ev->pressure > 1.05f)) {
            if (vt_safety_watchdog_check(&eng->safety, ev->timestamp_us, true)) {
                out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
                out->flags |= VT_OUT_FLAG_WATCHDOG_TRIPPED;
                eng->tel.passed_events++;
                vt_gate_leave(eng);
                return;
            }
            out->decision = VT_DECISION_DROP_PALM_WET;
            eng->tel.dropped_palms++;
            vt_gate_leave(eng);
            return;
        }
    }

    /* 8. Combine PINO thermal tighten with 1.58-bit quantized adaptive gain & MeZO tau */
    float effective_tighten = tighten;
    if (eng->cfg.features & VT_FEAT_DBSCAN) {
        effective_tighten = vt_clampf(tighten * eng->dbscan.adaptive_gain, 0.0f, 1.0f);
    }
    if (eng->cfg.features & VT_FEAT_MEZO_TUNE) {
        eng->lif_fifo.tau_ms = eng->mezo.tau_ms;
        vt_mezo_tick(&eng->mezo, ev->timestamp_us, eng->lif_fifo.buffer_pressure, heat_engaged);
        if (eng->mezo.flush_recommended &&
            vt_heat_hyst_should_auto_flush(&eng->heat_hyst, ev->timestamp_us / 1000ULL, VT_AUTO_FLUSH_COOLDOWN_MS)) {
            out->flags |= VT_OUT_FLAG_FLUSH_RECOMMENDED;
        }
    }

    /* 9. LIF Time-Surface & FIFO Buffer Governor */
    vt_decision_t lif_dec = VT_DECISION_PASS;
    if (eng->cfg.features & VT_FEAT_LIF_FIFO) {
        lif_dec = vt_lif_fifo_eval(
            &eng->lif_fifo, &eng->cfg, ev, cell_idx, effective_tighten, &out->buffer_pressure
        );
    }

    /* Check DBSCAN known crack/ghost hotspot on DOWN only (protects sustained real holds) */
    if (lif_dec == VT_DECISION_PASS &&
        (eng->cfg.features & VT_FEAT_DBSCAN) &&
        ev->action == VT_ACTION_DOWN &&
        vt_dbscan_is_hotspot(&eng->dbscan, cell_idx)) {
        if (ev->pressure < 0.65f) {
            lif_dec = VT_DECISION_DROP_GHOST_SPIKE;
        }
    }

    if (lif_dec != VT_DECISION_PASS) {
        if ((eng->cfg.features & VT_FEAT_DBSCAN) && lif_dec == VT_DECISION_DROP_GHOST_SPIKE) {
            vt_dbscan_record_ghost(&eng->dbscan, cell_idx, ev->timestamp_us);
            if ((eng->tel.dropped_ghosts & 7ULL) == 0ULL) {
                vt_dbscan_recluster(&eng->dbscan, eng->pino.ic_temp_c, eng->lif_fifo.buffer_pressure);
            }
        }

        if (vt_safety_watchdog_check(&eng->safety, ev->timestamp_us, true)) {
            if (vt_safety_rollback(&eng->safety, &eng->one_euro)) {
                out->flags |= VT_OUT_FLAG_ROLLBACK_APPLIED;
            }
            out->decision = VT_DECISION_BYPASS_FAIL_OPEN;
            out->flags |= VT_OUT_FLAG_WATCHDOG_TRIPPED;
            eng->tel.passed_events++;
            vt_gate_leave(eng);
            return;
        }

        if (eng->lif_fifo.consecutive_storm == 12u) {
            if (vt_safety_rollback(&eng->safety, &eng->one_euro)) {
                out->flags |= VT_OUT_FLAG_ROLLBACK_APPLIED;
            }
        }

        out->decision = (uint32_t)lif_dec;
        if (lif_dec == VT_DECISION_DROP_DUPLICATE) {
            eng->tel.dropped_duplicates++;
        } else {
            eng->tel.dropped_ghosts++;
        }
        vt_gate_leave(eng);
        return;
    }

    /* 10. Pass path: find/allocate static pointer slot & run 1€ + VSync-locked predictor */
    int slot = vt_one_euro_find_or_alloc(&eng->one_euro, ev->pointer_id, ev->action);
    bool use_filter = (eng->cfg.features & VT_FEAT_ONE_EURO) != 0u;
    bool use_pred = (eng->cfg.features & VT_FEAT_PREDICTOR) != 0u;

    /* Apply MeZO-tuned beta and VSync-locked lookahead horizon */
    vt_config_t eff_cfg = eng->cfg;
    if (eng->cfg.features & VT_FEAT_MEZO_TUNE) {
        eff_cfg.beta = eng->mezo.beta;
    }
    if ((eng->cfg.features & VT_FEAT_VSYNC_LOCK) && next_vsync_us > ev->timestamp_us) {
        float frame_ms = 1000.0f / vt_clampf(eng->cfg.refresh_hz, 30.0f, 240.0f);
        float vsync_delta_ms = (float)(next_vsync_us - ev->timestamp_us) * 1e-3f;
        /* Strictly clamp lookahead to upcoming VSync deadline (eliminates flick overshoot) */
        eff_cfg.prediction_ms = vt_clampf(vsync_delta_ms, 0.0f, frame_ms);
    }

    if (slot >= 0) {
        vt_one_euro_filter(
            &eng->one_euro, slot, &eff_cfg, ev, effective_tighten,
            use_filter, use_pred,
            &out->filtered_x, &out->filtered_y,
            &out->predicted_x, &out->predicted_y
        );
        if (ev->action == VT_ACTION_UP || ev->action == VT_ACTION_CANCEL) {
            vt_one_euro_release(&eng->one_euro, slot);
        } else if (ev->action == VT_ACTION_MOVE && (eng->cfg.features & VT_FEAT_DBSCAN)) {
            if ((eng->tel.passed_events & 15ULL) == 0ULL) {
                vt_dbscan_record_real_hold(&eng->dbscan, cell_idx);
            }
        }
    }

    if ((eng->tel.passed_events & 31ULL) == 0ULL) {
        vt_safety_capture_snapshot(&eng->safety, &eng->one_euro);
    }

    vt_safety_record_pass(&eng->safety, ev->timestamp_us);
    eng->last_event_ts_us = ev->timestamp_us;
    eng->tel.passed_events++;
    out->decision = VT_DECISION_PASS;
    vt_gate_leave(eng);
}

void vt_engine_process_touch(
    vt_engine_t *eng,
    const vt_touch_event_t *ev,
    vt_touch_output_t *out
) {
    vt_engine_process_touch_vsync(eng, ev, 0ULL, out);
}

void vt_engine_notify_manual_discharge(vt_engine_t *eng, uint64_t now_us) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return;
    }
    if (eng->cfg.features & VT_FEAT_MEZO_TUNE) {
        vt_mezo_on_manual_discharge(
            &eng->mezo, now_us, eng->pino.ic_temp_c, eng->lif_fifo.buffer_pressure
        );
        eng->lif_fifo.tau_ms = eng->mezo.tau_ms;
        eng->tel.mezo_updates = eng->mezo.update_count;
    }
    vt_safety_rollback(&eng->safety, &eng->one_euro);
    eng->tel.discharge_triggers++;
    vt_gate_leave(eng);
}

void vt_engine_reset_mezo(vt_engine_t *eng) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return;
    }
    vt_mezo_reset(&eng->mezo, eng->cfg.beta, VT_LIF_TAU_MS);
    eng->lif_fifo.tau_ms = VT_LIF_TAU_MS;
    eng->tel.mezo_updates = 0ULL;
    vt_gate_leave(eng);
}

void vt_engine_update_thermal_adpf(
    vt_engine_t *eng,
    uint64_t now_us,
    float battery_temp_c,
    float current_ma,
    bool charging,
    float thermal_headroom
) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return;
    }
    vt_pino_thermal_update(&eng->pino, now_us, battery_temp_c, current_ma, charging ? 1u : 0u);
    vt_pino_thermal_set_headroom(&eng->pino, now_us, thermal_headroom);
    if (eng->cfg.features & VT_FEAT_HEAT_HYST) {
        float eff_temp = fmaxf(eng->pino.battery_temp_c, eng->pino.ic_temp_c);
        vt_heat_hyst_update(&eng->heat_hyst, eff_temp);
        vt_heat_hyst_update_headroom(&eng->heat_hyst,
            eng->pino.headroom_valid ? eng->pino.thermal_headroom : -1.0f);
    }
    if (eng->cfg.features & VT_FEAT_DBSCAN) {
        vt_dbscan_recluster(&eng->dbscan, eng->pino.ic_temp_c, eng->lif_fifo.buffer_pressure);
    }
    vt_gate_leave(eng);
}

void vt_engine_update_thermal(vt_engine_t *eng, uint64_t now_us,
                              float battery_temp_c, float current_ma, bool charging) {
    vt_engine_update_thermal_adpf(eng, now_us, battery_temp_c, current_ma, charging, NAN);
}

bool vt_engine_update_imu(
    vt_engine_t *eng,
    uint64_t now_us,
    float ax, float ay, float az,
    float gx, float gy, float gz,
    bool proximity_covered
) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return false;
    }
    bool trigger = false;
    if (eng->cfg.screen_on && (eng->cfg.features & VT_FEAT_AFK_GUARD)) {
        trigger = vt_afk_guard_update(&eng->afk, now_us, ax, ay, az, gx, gy, gz, proximity_covered);
    }
    vt_gate_leave(eng);
    return trigger;
}

bool vt_engine_update_volume_keys(
    vt_engine_t *eng,
    uint64_t now_ms,
    bool vol_up_pressed,
    bool vol_down_pressed
) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return false;
    }
    bool res = vt_safety_update_key_chord(&eng->safety, now_ms, vol_up_pressed, vol_down_pressed);
    vt_gate_leave(eng);
    return res;
}

void vt_engine_set_screen_on(vt_engine_t *eng, bool screen_on) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return;
    }
    eng->cfg.screen_on = screen_on ? 1u : 0u;
    if (!screen_on) {
        vt_one_euro_reset(&eng->one_euro);
        vt_ghost_mirror_reset(&eng->mirror);
        eng->lif_fifo.membrane_v = 0.0f;
        eng->lif_fifo.est_fifo_bytes = 0.0f;
        eng->lif_fifo.buffer_pressure = 0.0f;
    }
    vt_gate_leave(eng);
}

void vt_engine_reset_safety(vt_engine_t *eng) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return;
    }
    vt_safety_clear_emergency(&eng->safety);
    vt_gate_leave(eng);
}

bool vt_engine_force_rollback(vt_engine_t *eng) {
    if (!vt_gate_enter(eng)) {
        vt_gate_leave(eng);
        return false;
    }
    bool ok = vt_safety_rollback(&eng->safety, &eng->one_euro);
    vt_gate_leave(eng);
    return ok;
}

void vt_engine_get_telemetry(const vt_engine_t *eng, vt_telemetry_t *out) {
    if (eng == NULL || out == NULL) return;
    *out = eng->tel;
    out->battery_temp_c = eng->pino.battery_temp_c;
    out->ic_temp_c = eng->pino.ic_temp_c;
    out->battery_current_ma = eng->pino.battery_current_ma;
    out->buffer_pressure = eng->lif_fifo.buffer_pressure;
    out->lif_potential = eng->lif_fifo.membrane_v;
    out->preheat_tighten = (eng->cfg.features & VT_FEAT_HEAT_HYST)
        ? vt_heat_hyst_preheat_tighten(&eng->heat_hyst,
            fmaxf(eng->pino.battery_temp_c, eng->pino.ic_temp_c), eng->cfg.max_pointers) : 0.0f;
    out->thermal_tighten = fmaxf(eng->pino.thermal_tighten, out->preheat_tighten);
    out->thermal_headroom = eng->pino.thermal_headroom;
    out->battery_aging_factor = eng->pino.battery_aging_factor;
    out->headroom_valid = eng->pino.headroom_valid;
    out->predictive_active = eng->heat_hyst.predictive_active;
    out->tuned_beta = eng->mezo.beta;
    out->tuned_tau_ms = eng->mezo.tau_ms;
    out->mezo_updates = eng->mezo.update_count;
    out->dropped_mirrors = eng->mirror.rejected_count;
    out->active_pointers = count_active_pointers(&eng->one_euro);
    out->hotspot_cells = eng->dbscan.hotspot_count;
    out->watchdog_trips = eng->safety.watchdog_trips;
    out->rollbacks = eng->safety.rollbacks;
    out->emergency_trips = eng->safety.emergency_trips;
    out->afk_active = eng->afk.afk_active;
    out->emergency_bypass = eng->safety.emergency_bypass;
    out->watchdog_open = eng->safety.watchdog_open;
    out->zero_drain = (uint8_t)(eng->cfg.screen_on ? 0u : 1u);
    out->heat_hyst_engaged = eng->heat_hyst.engaged;
    out->flush_recommended = (uint8_t)(eng->mezo.flush_recommended ||
        ((eng->cfg.features & VT_FEAT_HEAT_HYST) &&
         (eng->heat_hyst.engaged || eng->heat_hyst.predictive_active)));
}

uint32_t vt_engine_state_size_bytes(void) {
    return (uint32_t)sizeof(vt_engine_t);
}
