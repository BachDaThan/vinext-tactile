/*
 * ViNext Tactile v2.1.0 — Embedded WebAssembly 1.0 0-libc Micro-Kernel
 * Strict properties: -std=c11, 0 malloc, 0 stdlib.h, fixed stack, Instruction Fuel Guard (<= 512),
 * and lock-free atomic double-buffered Hot-Swap with SLH-DSA-SHAKE-128f VNM1 verification.
 */
#include "vt_wasm_vm.h"

#include <math.h>
#include <string.h>

static uint32_t rd_u32_le(const uint8_t *p) {
    return ((uint32_t)p[0])
         | ((uint32_t)p[1] << 8u)
         | ((uint32_t)p[2] << 16u)
         | ((uint32_t)p[3] << 24u);
}

static uint16_t rd_u16_le(const uint8_t *p) {
    return (uint16_t)(((uint16_t)p[0]) | ((uint16_t)p[1] << 8u));
}

static int rd_uleb(const uint8_t *buf, uint32_t len, uint32_t *pos, uint32_t *out) {
    uint32_t result = 0u;
    uint32_t shift = 0u;
    while (*pos < len && shift < 35u) {
        uint8_t b = buf[(*pos)++];
        result |= ((uint32_t)(b & 0x7Fu)) << shift;
        if ((b & 0x80u) == 0u) {
            *out = result;
            return 0;
        }
        shift += 7u;
    }
    return -1;
}

static int rd_sleb(const uint8_t *buf, uint32_t len, uint32_t *pos, int32_t *out) {
    uint32_t result = 0u;
    uint32_t shift = 0u;
    uint8_t b = 0u;
    do {
        if (*pos >= len || shift >= 35u) return -1;
        b = buf[(*pos)++];
        result |= ((uint32_t)(b & 0x7Fu)) << shift;
        shift += 7u;
    } while ((b & 0x80u) != 0u);
    if (shift < 32u && (b & 0x40u) != 0u) {
        result |= (~0u) << shift;
    }
    *out = (int32_t)result;
    return 0;
}

static int str_eq(const char *a, const char *b) {
    while (*a != '\0' && *b != '\0') {
        if (*a != *b) return 0;
        ++a;
        ++b;
    }
    return (*a == '\0' && *b == '\0');
}

static int is_valid_valtype(uint8_t t) {
    return (t == VT_WASM_TYPE_I32 || t == VT_WASM_TYPE_F32);
}

/* Skip over a structured block/if/loop body to find matching ELSE or END. */
static int find_matching_ctrl(const uint8_t *code, uint32_t end_pos, uint32_t start,
                              int stop_on_else, uint32_t *out_pos) {
    uint32_t p = start;
    uint32_t depth = 1u;
    while (p < end_pos) {
        uint8_t op = code[p++];
        if (op == 0x02u || op == 0x03u || op == 0x04u) {
            if (p >= end_pos) return -1;
            ++p; /* blocktype */
            ++depth;
        } else if (op == 0x05u) {
            if (stop_on_else && depth == 1u) {
                *out_pos = p;
                return 1; /* found else */
            }
        } else if (op == 0x0Bu) {
            --depth;
            if (depth == 0u) {
                *out_pos = p - 1u;
                return 0; /* found end */
            }
        } else if (op == 0x0Cu || op == 0x0Du || op == 0x20u || op == 0x21u || op == 0x22u || op == 0x41u) {
            uint32_t dummy = 0u;
            if (rd_uleb(code, end_pos, &p, &dummy) != 0) return -1;
        } else if (op == 0x43u) {
            if (p + 4u > end_pos) return -1;
            p += 4u;
        }
    }
    return -1;
}

void vt_wasm_hotswap_init(vt_wasm_hotswap_t *hs) {
    if (!hs) return;
    memset(hs, 0, sizeof(*hs));
}

int vt_wasm_parse(vt_wasm_module_t *mod, const uint8_t *bytes, uint32_t len, uint32_t rules_version) {
    if (!mod || !bytes) return VT_WASM_ERR_BAD_HDR;
    if (len < 8u || len > VT_WASM_MAX_MODULE) return VT_WASM_ERR_SIZE;
    if (bytes[0] != 0x00u || bytes[1] != 'a' || bytes[2] != 's' || bytes[3] != 'm' ||
        bytes[4] != 0x01u || bytes[5] != 0x00u || bytes[6] != 0x00u || bytes[7] != 0x00u) {
        return VT_WASM_ERR_BAD_HDR;
    }

    memset(mod, 0, sizeof(*mod));
    memcpy(mod->bytes, bytes, len);
    mod->wasm_len = len;
    mod->rules_version = rules_version;
    vt_sha3_256(bytes, len, mod->sha3_256);

    uint32_t pos = 8u;
    while (pos < len) {
        uint8_t sec_id = mod->bytes[pos++];
        uint32_t sec_len = 0u;
        if (rd_uleb(mod->bytes, len, &pos, &sec_len) != 0) return VT_WASM_ERR_FORMAT;
        if (sec_len > len - pos) return VT_WASM_ERR_FORMAT;
        uint32_t sec_end = pos + sec_len;

        if (sec_id == 2u) {
            /* Zero-import sandbox invariant */
            return VT_WASM_ERR_IMPORT;
        } else if (sec_id == 1u) {
            /* Type section */
            uint32_t cnt = 0u;
            if (rd_uleb(mod->bytes, sec_end, &pos, &cnt) != 0 || cnt > VT_WASM_MAX_FUNCS) {
                return VT_WASM_ERR_FORMAT;
            }
            mod->type_count = cnt;
            for (uint32_t i = 0u; i < cnt; ++i) {
                if (pos >= sec_end || mod->bytes[pos++] != 0x60u) return VT_WASM_ERR_FORMAT;
                uint32_t np = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &np) != 0 || np > VT_WASM_MAX_PARAMS) {
                    return VT_WASM_ERR_FORMAT;
                }
                mod->types[i].param_count = (uint8_t)np;
                for (uint32_t j = 0u; j < np; ++j) {
                    if (pos >= sec_end || !is_valid_valtype(mod->bytes[pos])) return VT_WASM_ERR_FORMAT;
                    mod->types[i].param_types[j] = mod->bytes[pos++];
                }
                uint32_t nr = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &nr) != 0 || nr > 1u) {
                    return VT_WASM_ERR_FORMAT;
                }
                mod->types[i].has_ret = (uint8_t)nr;
                if (nr == 1u) {
                    if (pos >= sec_end || !is_valid_valtype(mod->bytes[pos])) return VT_WASM_ERR_FORMAT;
                    mod->types[i].ret_type = mod->bytes[pos++];
                }
            }
        } else if (sec_id == 3u) {
            /* Function section */
            uint32_t cnt = 0u;
            if (rd_uleb(mod->bytes, sec_end, &pos, &cnt) != 0 || cnt > VT_WASM_MAX_FUNCS) {
                return VT_WASM_ERR_FORMAT;
            }
            mod->func_count = cnt;
            for (uint32_t i = 0u; i < cnt; ++i) {
                uint32_t tidx = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &tidx) != 0 || tidx >= mod->type_count) {
                    return VT_WASM_ERR_FORMAT;
                }
                mod->funcs[i].type_idx = tidx;
            }
        } else if (sec_id == 7u) {
            /* Export section */
            uint32_t cnt = 0u;
            if (rd_uleb(mod->bytes, sec_end, &pos, &cnt) != 0 || cnt > VT_WASM_MAX_FUNCS) {
                return VT_WASM_ERR_FORMAT;
            }
            for (uint32_t i = 0u; i < cnt; ++i) {
                uint32_t nlen = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &nlen) != 0 || nlen == 0u ||
                    nlen >= VT_WASM_NAME_CAP || pos + nlen + 1u > sec_end) {
                    return VT_WASM_ERR_FORMAT;
                }
                uint32_t eidx = mod->export_count;
                memcpy(mod->exports[eidx].name, mod->bytes + pos, nlen);
                mod->exports[eidx].name[nlen] = '\0';
                pos += nlen;
                uint8_t kind = mod->bytes[pos++];
                uint32_t fidx = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &fidx) != 0) return VT_WASM_ERR_FORMAT;
                if (kind == 0x00u) {
                    if (fidx >= mod->func_count) return VT_WASM_ERR_FORMAT;
                    mod->exports[eidx].func_idx = fidx;
                    mod->export_count++;
                }
            }
        } else if (sec_id == 10u) {
            /* Code section */
            uint32_t cnt = 0u;
            if (rd_uleb(mod->bytes, sec_end, &pos, &cnt) != 0 || cnt != mod->func_count) {
                return VT_WASM_ERR_FORMAT;
            }
            for (uint32_t i = 0u; i < cnt; ++i) {
                uint32_t flen = 0u;
                if (rd_uleb(mod->bytes, sec_end, &pos, &flen) != 0 || flen > sec_end - pos) {
                    return VT_WASM_ERR_FORMAT;
                }
                uint32_t f_start = pos;
                uint32_t f_end = pos + flen;
                uint32_t local_groups = 0u;
                if (rd_uleb(mod->bytes, f_end, &pos, &local_groups) != 0) return VT_WASM_ERR_FORMAT;
                uint8_t lc = mod->types[mod->funcs[i].type_idx].param_count;
                for (uint32_t g = 0u; g < local_groups; ++g) {
                    uint32_t gc = 0u;
                    if (rd_uleb(mod->bytes, f_end, &pos, &gc) != 0 || pos >= f_end) {
                        return VT_WASM_ERR_FORMAT;
                    }
                    uint8_t vt = mod->bytes[pos++];
                    if (!is_valid_valtype(vt) || (uint32_t)lc + gc > VT_WASM_LOCALS_CAP) {
                        return VT_WASM_ERR_FORMAT;
                    }
                    for (uint32_t k = 0u; k < gc; ++k) {
                        mod->funcs[i].local_types[lc++] = vt;
                    }
                }
                mod->funcs[i].local_count = lc;
                mod->funcs[i].code_off = f_start;
                mod->funcs[i].body_off = pos;
                mod->funcs[i].code_len = f_end - pos;
                pos = f_end;
            }
        }
        pos = sec_end;
    }

    if (mod->func_count == 0u || mod->export_count == 0u) {
        return VT_WASM_ERR_FORMAT;
    }
    mod->valid = 1u;
    return VT_WASM_OK;
}

int vt_wasm_hotswap_raw(vt_wasm_hotswap_t *hs, const uint8_t *wasm, uint32_t len, uint32_t rules_version) {
    if (!hs || !wasm) return VT_WASM_ERR_BAD_HDR;
    uint32_t cur = __atomic_load_n(&hs->active_idx, __ATOMIC_ACQUIRE) & 1u;
    uint32_t next = cur ^ 1u;
    /* Wait until any reader still executing the inactive slot finishes (~150ns worst case). */
    while (__atomic_load_n(&hs->readers[next], __ATOMIC_ACQUIRE) != 0u) {
        /* spin briefly */
    }
    int rc = vt_wasm_parse(&hs->slots[next], wasm, len, rules_version);
    if (rc != VT_WASM_OK) {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return rc;
    }
    __atomic_store_n(&hs->active_idx, next, __ATOMIC_RELEASE);
    __atomic_fetch_add(&hs->swap_count, 1ULL, __ATOMIC_RELAXED);
    return VT_WASM_OK;
}

int vt_wasm_hotswap_vnm1(
    vt_wasm_hotswap_t *hs,
    const uint8_t *vnm1_bytes,
    size_t vnm1_len,
    const vt_slh_pk_t *pk
) {
    if (!hs || !vnm1_bytes || !pk) return VT_WASM_ERR_BAD_HDR;
    if (vnm1_len < VT_VNM1_HEADER_BYTES + 8u + VT_VNVC_HEADER_BYTES + VT_SLH_SIG_BYTES) {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return VT_WASM_ERR_SIZE;
    }
    if (vnm1_bytes[0] != 'V' || vnm1_bytes[1] != 'N' || vnm1_bytes[2] != 'M' || vnm1_bytes[3] != '1') {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return VT_WASM_ERR_BAD_HDR;
    }
    uint16_t fmt_ver = rd_u16_le(vnm1_bytes + 4);
    uint32_t rules_ver = rd_u32_le(vnm1_bytes + 8);
    uint32_t wasm_len = rd_u32_le(vnm1_bytes + 12);
    if (fmt_ver != 1u || wasm_len < 8u || wasm_len > VT_WASM_MAX_MODULE ||
        VT_VNM1_HEADER_BYTES + (size_t)wasm_len >= vnm1_len) {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return VT_WASM_ERR_SIZE;
    }

    const uint8_t *wasm_ptr = vnm1_bytes + VT_VNM1_HEADER_BYTES;
    const uint8_t *cert_ptr = wasm_ptr + wasm_len;
    size_t cert_len = vnm1_len - VT_VNM1_HEADER_BYTES - (size_t)wasm_len;

    /* Constant-time SHA3-256 header digest check */
    uint8_t digest[32];
    vt_sha3_256(wasm_ptr, wasm_len, digest);
    uint8_t diff = 0u;
    for (int i = 0; i < 32; ++i) {
        diff |= (uint8_t)(digest[i] ^ vnm1_bytes[16 + i]);
    }
    if (diff != 0u) {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return VT_WASM_ERR_PQ_SIG;
    }

    /* Post-Quantum FIPS 205 SLH-DSA-SHAKE-128f VNVC signature check (fail-closed) */
    if (!vt_vnvc_verify(wasm_ptr, wasm_len, cert_ptr, cert_len, pk, NULL)) {
        __atomic_fetch_add(&hs->reject_count, 1ULL, __ATOMIC_RELAXED);
        return VT_WASM_ERR_PQ_SIG;
    }

    return vt_wasm_hotswap_raw(hs, wasm_ptr, wasm_len, rules_ver);
}

typedef struct {
    uint8_t  kind;     /* 0=block, 1=loop, 2=if, 3=func */
    uint32_t start_pc;
    uint32_t end_pc;
} vt_wasm_frame_t;

int vt_wasm_call(
    vt_wasm_hotswap_t *hs,
    const char *export_name,
    const vt_wasm_val_t *args,
    uint32_t argc,
    vt_wasm_val_t *out_ret,
    uint32_t fuel_limit,
    uint32_t *out_steps
) {
    if (!hs || !export_name) return VT_WASM_ERR_BAD_HDR;
    if (fuel_limit == 0u || fuel_limit > VT_WASM_FUEL_LIMIT) {
        fuel_limit = VT_WASM_FUEL_LIMIT;
    }

    /* Acquire slot safely without locking the writer against itself */
    uint32_t idx = 0u;
    for (;;) {
        idx = __atomic_load_n(&hs->active_idx, __ATOMIC_ACQUIRE) & 1u;
        __atomic_fetch_add(&hs->readers[idx], 1u, __ATOMIC_ACQ_REL);
        if ((__atomic_load_n(&hs->active_idx, __ATOMIC_ACQUIRE) & 1u) == idx) {
            break;
        }
        __atomic_fetch_sub(&hs->readers[idx], 1u, __ATOMIC_RELEASE);
    }
    const vt_wasm_module_t *mod = &hs->slots[idx];
    if (!mod->valid) {
        __atomic_fetch_sub(&hs->readers[idx], 1u, __ATOMIC_RELEASE);
        return VT_WASM_ERR_NO_FUNC;
    }

    int found = -1;
    for (uint32_t i = 0u; i < mod->export_count; ++i) {
        if (str_eq(mod->exports[i].name, export_name)) {
            found = (int)mod->exports[i].func_idx;
            break;
        }
    }
    if (found < 0) {
        __atomic_fetch_sub(&hs->readers[idx], 1u, __ATOMIC_RELEASE);
        return VT_WASM_ERR_NO_FUNC;
    }

    const vt_wasm_func_t *fn = &mod->funcs[found];
    const vt_wasm_type_t *ft = &mod->types[fn->type_idx];
    if (argc != ft->param_count) {
        __atomic_fetch_sub(&hs->readers[idx], 1u, __ATOMIC_RELEASE);
        return VT_WASM_ERR_FORMAT;
    }

    vt_wasm_val_t locals[VT_WASM_LOCALS_CAP];
    memset(locals, 0, sizeof(locals));
    for (uint32_t i = 0u; i < argc; ++i) {
        locals[i] = args[i];
    }

    vt_wasm_val_t stack[VT_WASM_STACK_CAP];
    int sp = 0;

    vt_wasm_frame_t frames[VT_WASM_FRAMES_CAP];
    int fp = 0;

    uint32_t pc = fn->body_off;
    uint32_t end_pc = fn->body_off + fn->code_len;
    frames[fp++] = (vt_wasm_frame_t){ .kind = 3u, .start_pc = pc, .end_pc = end_pc };

    int ret_rc = VT_WASM_OK;
#define VT_WASM_FAIL(err_code) do { ret_rc = (err_code); goto done; } while (0)

    uint32_t steps = 0u;
    while (pc < end_pc && fp > 0) {
        if (++steps > fuel_limit) {
            __atomic_fetch_add(&hs->fuel_trips, 1ULL, __ATOMIC_RELAXED);
            if (out_steps) *out_steps = steps;
            VT_WASM_FAIL(VT_WASM_ERR_FUEL);
        }
        uint8_t op = mod->bytes[pc++];
        switch (op) {
            case 0x00u: /* unreachable */
                VT_WASM_FAIL(VT_WASM_ERR_TRAP);
            case 0x01u: /* nop */
                break;
            case 0x02u: { /* block */
                if (pc >= end_pc || fp >= (int)VT_WASM_FRAMES_CAP) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                pc++; /* blocktype */
                uint32_t match = 0u;
                if (find_matching_ctrl(mod->bytes, end_pc, pc, 0, &match) != 0) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                frames[fp++] = (vt_wasm_frame_t){ .kind = 0u, .start_pc = pc, .end_pc = match };
                break;
            }
            case 0x03u: { /* loop */
                if (pc >= end_pc || fp >= (int)VT_WASM_FRAMES_CAP) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                pc++; /* blocktype */
                uint32_t match = 0u;
                if (find_matching_ctrl(mod->bytes, end_pc, pc, 0, &match) != 0) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                frames[fp++] = (vt_wasm_frame_t){ .kind = 1u, .start_pc = pc, .end_pc = match };
                break;
            }
            case 0x04u: { /* if */
                if (pc >= end_pc || sp < 1 || fp >= (int)VT_WASM_FRAMES_CAP) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                pc++; /* blocktype */
                int32_t cond = stack[--sp].v.i;
                uint32_t else_or_end = 0u;
                int has_else = find_matching_ctrl(mod->bytes, end_pc, pc, 1, &else_or_end);
                if (has_else < 0) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                uint32_t match_end = else_or_end;
                if (has_else == 1) {
                    if (find_matching_ctrl(mod->bytes, end_pc, else_or_end, 0, &match_end) != 0) {
                        VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                    }
                }
                if (cond != 0) {
                    frames[fp++] = (vt_wasm_frame_t){ .kind = 2u, .start_pc = pc, .end_pc = match_end };
                } else if (has_else == 1) {
                    pc = else_or_end;
                    frames[fp++] = (vt_wasm_frame_t){ .kind = 2u, .start_pc = pc, .end_pc = match_end };
                } else {
                    pc = match_end + 1u;
                }
                break;
            }
            case 0x05u: { /* else (reached at end of then branch) */
                if (fp <= 0) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                pc = frames[--fp].end_pc + 1u;
                break;
            }
            case 0x0Bu: { /* end */
                if (fp > 0) --fp;
                if (fp == 0) pc = end_pc;
                break;
            }
            case 0x0Cu: /* br */
            case 0x0Du: { /* br_if */
                uint32_t depth = 0u;
                if (rd_uleb(mod->bytes, end_pc, &pc, &depth) != 0) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                int take = 1;
                if (op == 0x0Du) {
                    if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                    take = (stack[--sp].v.i != 0);
                }
                if (take) {
                    if ((int)depth >= fp) VT_WASM_FAIL(VT_WASM_ERR_FORMAT);
                    int target = fp - 1 - (int)depth;
                    vt_wasm_frame_t tf = frames[target];
                    if (tf.kind == 1u) {
                        /* loop branches back to loop start */
                        fp = target + 1;
                        pc = tf.start_pc;
                    } else if (tf.kind == 3u) {
                        pc = end_pc;
                        fp = 0;
                    } else {
                        fp = target;
                        pc = tf.end_pc + 1u;
                    }
                }
                break;
            }
            case 0x0Fu: /* return */
                pc = end_pc;
                fp = 0;
                break;
            case 0x1Au: /* drop */
                if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                --sp;
                break;
            case 0x20u: { /* local.get */
                uint32_t li = 0u;
                if (rd_uleb(mod->bytes, end_pc, &pc, &li) != 0 || li >= fn->local_count || sp >= (int)VT_WASM_STACK_CAP) {
                    VT_WASM_FAIL(VT_WASM_ERR_STACK);
                }
                stack[sp++] = locals[li];
                break;
            }
            case 0x21u: { /* local.set */
                uint32_t li = 0u;
                if (rd_uleb(mod->bytes, end_pc, &pc, &li) != 0 || li >= fn->local_count || sp < 1) {
                    VT_WASM_FAIL(VT_WASM_ERR_STACK);
                }
                locals[li] = stack[--sp];
                break;
            }
            case 0x22u: { /* local.tee */
                uint32_t li = 0u;
                if (rd_uleb(mod->bytes, end_pc, &pc, &li) != 0 || li >= fn->local_count || sp < 1) {
                    VT_WASM_FAIL(VT_WASM_ERR_STACK);
                }
                locals[li] = stack[sp - 1];
                break;
            }
            case 0x41u: { /* i32.const */
                int32_t v = 0;
                if (rd_sleb(mod->bytes, end_pc, &pc, &v) != 0 || sp >= (int)VT_WASM_STACK_CAP) {
                    VT_WASM_FAIL(VT_WASM_ERR_STACK);
                }
                stack[sp].is_f32 = 0u;
                stack[sp++].v.i = v;
                break;
            }
            case 0x43u: { /* f32.const */
                if (pc + 4u > end_pc || sp >= (int)VT_WASM_STACK_CAP) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                uint32_t bits = rd_u32_le(mod->bytes + pc);
                pc += 4u;
                float f = 0.0f;
                memcpy(&f, &bits, 4u);
                stack[sp].is_f32 = 1u;
                stack[sp++].v.f = f;
                break;
            }
            case 0x45u: /* i32.eqz */
                if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                stack[sp - 1].is_f32 = 0u;
                stack[sp - 1].v.i = (stack[sp - 1].v.i == 0) ? 1 : 0;
                break;
            case 0x46u: case 0x47u: case 0x48u: case 0x49u: case 0x4Au: case 0x4Bu:
            case 0x4Cu: case 0x4Du: case 0x4Eu: case 0x4Fu:
            case 0x6Au: case 0x6Bu: case 0x6Cu: case 0x6Du: case 0x6Eu:
            case 0x71u: case 0x72u: case 0x73u: case 0x74u: case 0x75u: case 0x76u: {
                if (sp < 2) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                int32_t b = stack[--sp].v.i;
                int32_t a = stack[--sp].v.i;
                int32_t r = 0;
                switch (op) {
                    case 0x46u: r = (a == b); break;
                    case 0x47u: r = (a != b); break;
                    case 0x48u: r = (a < b); break;
                    case 0x49u: r = ((uint32_t)a < (uint32_t)b); break;
                    case 0x4Au: r = (a > b); break;
                    case 0x4Bu: r = ((uint32_t)a > (uint32_t)b); break;
                    case 0x4Cu: r = (a <= b); break;
                    case 0x4Du: r = ((uint32_t)a <= (uint32_t)b); break;
                    case 0x4Eu: r = (a >= b); break;
                    case 0x4Fu: r = ((uint32_t)a >= (uint32_t)b); break;
                    case 0x6Au: r = (int32_t)((uint32_t)a + (uint32_t)b); break;
                    case 0x6Bu: r = (int32_t)((uint32_t)a - (uint32_t)b); break;
                    case 0x6Cu: r = (int32_t)((uint32_t)a * (uint32_t)b); break;
                    case 0x6Du: if (b == 0) VT_WASM_FAIL(VT_WASM_ERR_TRAP); r = (a == INT32_MIN && b == -1) ? INT32_MIN : (a / b); break;
                    case 0x6Eu: if (b == 0) VT_WASM_FAIL(VT_WASM_ERR_TRAP); r = (int32_t)((uint32_t)a / (uint32_t)b); break;
                    case 0x71u: r = a & b; break;
                    case 0x72u: r = a | b; break;
                    case 0x73u: r = a ^ b; break;
                    case 0x74u: r = (int32_t)((uint32_t)a << ((uint32_t)b & 31u)); break;
                    case 0x75u: r = a >> ((uint32_t)b & 31u); break;
                    case 0x76u: r = (int32_t)((uint32_t)a >> ((uint32_t)b & 31u)); break;
                    default: break;
                }
                stack[sp].is_f32 = 0u;
                stack[sp++].v.i = r;
                break;
            }
            case 0x5Bu: case 0x5Cu: case 0x5Du: case 0x5Eu: case 0x5Fu: case 0x60u: {
                if (sp < 2) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                float b = stack[--sp].v.f;
                float a = stack[--sp].v.f;
                int32_t r = 0;
                switch (op) {
                    case 0x5Bu: r = (a == b); break;
                    case 0x5Cu: r = (a != b); break;
                    case 0x5Du: r = (a < b); break;
                    case 0x5Eu: r = (a > b); break;
                    case 0x5Fu: r = (a <= b); break;
                    case 0x60u: r = (a >= b); break;
                    default: break;
                }
                stack[sp].is_f32 = 0u;
                stack[sp++].v.i = r;
                break;
            }
            case 0x8Bu: if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK); stack[sp - 1].v.f = fabsf(stack[sp - 1].v.f); break;
            case 0x8Cu: if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK); stack[sp - 1].v.f = -stack[sp - 1].v.f; break;
            case 0x8Du: if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK); stack[sp - 1].v.f = ceilf(stack[sp - 1].v.f); break;
            case 0x8Eu: if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK); stack[sp - 1].v.f = floorf(stack[sp - 1].v.f); break;
            case 0x91u: if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK); stack[sp - 1].v.f = sqrtf(stack[sp - 1].v.f); break;
            case 0x92u: case 0x93u: case 0x94u: case 0x95u: case 0x96u: case 0x97u: {
                if (sp < 2) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                float b = stack[--sp].v.f;
                float a = stack[--sp].v.f;
                float r = 0.0f;
                switch (op) {
                    case 0x92u: r = a + b; break;
                    case 0x93u: r = a - b; break;
                    case 0x94u: r = a * b; break;
                    case 0x95u: if (b == 0.0f) VT_WASM_FAIL(VT_WASM_ERR_TRAP); r = a / b; break;
                    case 0x96u: r = (a < b) ? a : b; break;
                    case 0x97u: r = (a > b) ? a : b; break;
                    default: break;
                }
                stack[sp].is_f32 = 1u;
                stack[sp++].v.f = r;
                break;
            }
            case 0xB2u: /* f32.convert_i32_s */
                if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                stack[sp - 1].v.f = (float)stack[sp - 1].v.i;
                stack[sp - 1].is_f32 = 1u;
                break;
            case 0xA8u: /* i32.trunc_f32_s */
                if (sp < 1) VT_WASM_FAIL(VT_WASM_ERR_STACK);
                stack[sp - 1].v.i = (int32_t)stack[sp - 1].v.f;
                stack[sp - 1].is_f32 = 0u;
                break;
            default:
                VT_WASM_FAIL(VT_WASM_ERR_TRAP);
        }
    }

    if (out_steps) *out_steps = steps;
    __atomic_fetch_add(&hs->total_calls, 1ULL, __ATOMIC_RELAXED);
    __atomic_fetch_add(&hs->total_steps, (uint64_t)steps, __ATOMIC_RELAXED);

    if (ft->has_ret) {
        if (sp < 1) {
            ret_rc = VT_WASM_ERR_STACK;
        } else if (out_ret) {
            *out_ret = stack[sp - 1];
        }
    }
#undef VT_WASM_FAIL
done:
    __atomic_fetch_sub(&hs->readers[idx], 1u, __ATOMIC_RELEASE);
    return ret_rc;
}

float vt_wasm_eval_filter_mult(vt_wasm_hotswap_t *hs, float ic_temp, float speed_px_ms, int32_t max_pts, float fallback) {
    if (!hs) return fallback;
    vt_wasm_val_t args[3];
    args[0].is_f32 = 1u; args[0].v.f = ic_temp;
    args[1].is_f32 = 1u; args[1].v.f = speed_px_ms;
    args[2].is_f32 = 0u; args[2].v.i = max_pts;
    vt_wasm_val_t ret;
    if (vt_wasm_call(hs, "tinh_nguong_loc", args, 3u, &ret, VT_WASM_FUEL_LIMIT, NULL) != VT_WASM_OK) {
        return fallback;
    }
    if (!isfinite(ret.v.f) || ret.v.f < 0.5f || ret.v.f > 3.0f) return fallback;
    return ret.v.f;
}

int vt_wasm_eval_should_discharge(vt_wasm_hotswap_t *hs, float noise_score, float ic_temp, int32_t pickup_flag, int32_t max_pts, int fallback) {
    if (!hs) return fallback;
    vt_wasm_val_t args[4];
    args[0].is_f32 = 1u; args[0].v.f = noise_score;
    args[1].is_f32 = 1u; args[1].v.f = ic_temp;
    args[2].is_f32 = 0u; args[2].v.i = pickup_flag;
    args[3].is_f32 = 0u; args[3].v.i = max_pts;
    vt_wasm_val_t ret;
    if (vt_wasm_call(hs, "co_nen_xa_tu", args, 4u, &ret, VT_WASM_FUEL_LIMIT, NULL) != VT_WASM_OK) {
        return fallback;
    }
    return ret.v.i ? 1 : 0;
}

int32_t vt_wasm_get_active_version(const vt_wasm_hotswap_t *hs) {
    if (!hs) return 0;
    uint32_t idx = __atomic_load_n(&hs->active_idx, __ATOMIC_ACQUIRE) & 1u;
    if (!hs->slots[idx].valid) return 0;
    return (int32_t)hs->slots[idx].rules_version;
}

void vt_wasm_get_active_hash_prefix(const vt_wasm_hotswap_t *hs, uint8_t out8[8]) {
    if (!out8) return;
    memset(out8, 0, 8u);
    if (!hs) return;
    uint32_t idx = __atomic_load_n(&hs->active_idx, __ATOMIC_ACQUIRE) & 1u;
    if (!hs->slots[idx].valid) return;
    memcpy(out8, hs->slots[idx].sha3_256, 8u);
}
