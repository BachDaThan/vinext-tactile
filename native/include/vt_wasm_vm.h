#ifndef VT_WASM_VM_H
#define VT_WASM_VM_H

#include <stdint.h>
#include <stddef.h>
#include "vt_pq_verify.h"

#ifdef __cplusplus
extern "C" {
#endif

#define VT_WASM_MAX_MODULE   2048u
#define VT_WASM_MAX_FUNCS    8u
#define VT_WASM_MAX_PARAMS   6u
#define VT_WASM_STACK_CAP    64u
#define VT_WASM_LOCALS_CAP   16u
#define VT_WASM_FRAMES_CAP   16u
#define VT_WASM_NAME_CAP     32u
#define VT_WASM_FUEL_LIMIT   512u
#define VT_VNM1_HEADER_BYTES 48u

#define VT_WASM_OK           0
#define VT_WASM_ERR_BAD_HDR -1
#define VT_WASM_ERR_SIZE    -2
#define VT_WASM_ERR_IMPORT  -3
#define VT_WASM_ERR_FORMAT  -4
#define VT_WASM_ERR_NO_FUNC -5
#define VT_WASM_ERR_FUEL    -6
#define VT_WASM_ERR_TRAP    -7
#define VT_WASM_ERR_STACK   -8
#define VT_WASM_ERR_PQ_SIG  -9

#define VT_WASM_TYPE_I32     0x7Fu
#define VT_WASM_TYPE_F32     0x7Du
#define VT_WASM_TYPE_VOID    0x40u

typedef struct {
    uint8_t is_f32;
    union {
        int32_t i;
        float   f;
    } v;
} vt_wasm_val_t;

typedef struct {
    uint8_t  param_types[VT_WASM_MAX_PARAMS];
    uint8_t  param_count;
    uint8_t  has_ret;
    uint8_t  ret_type;
    uint8_t  reserved;
} vt_wasm_type_t;

typedef struct {
    char     name[VT_WASM_NAME_CAP];
    uint32_t func_idx;
} vt_wasm_export_t;

typedef struct {
    uint32_t type_idx;
    uint32_t code_off;
    uint32_t code_len;
    uint32_t body_off; /* offset past local decls */
    uint8_t  local_count;
    uint8_t  local_types[VT_WASM_LOCALS_CAP];
} vt_wasm_func_t;

typedef struct {
    uint8_t          valid;
    uint32_t         rules_version;
    uint32_t         wasm_len;
    uint8_t          sha3_256[32];
    uint8_t          bytes[VT_WASM_MAX_MODULE];

    uint32_t         type_count;
    vt_wasm_type_t   types[VT_WASM_MAX_FUNCS];

    uint32_t         func_count;
    vt_wasm_func_t   funcs[VT_WASM_MAX_FUNCS];

    uint32_t         export_count;
    vt_wasm_export_t exports[VT_WASM_MAX_FUNCS];
} vt_wasm_module_t;

/* uint64_t has only 4-byte natural alignment on Android x86, while its
 * atomic operations require 8. Keep C11 and the C++ JNI view layout identical;
 * aligning only the outer global would not align these member offsets. */
#ifdef __cplusplus
#define VT_WASM_ALIGN_8 alignas(8)
#else
#define VT_WASM_ALIGN_8 _Alignas(8)
#endif

/* Double-buffered atomic hot-swap container (ZERO malloc, lock-free reader refcount). */
typedef struct {
    vt_wasm_module_t slots[2];
    uint32_t         active_idx;      /* accessed with __atomic load/store acquire/release */
    uint32_t         readers[2];      /* per-slot active reader count preventing writer tear */
    VT_WASM_ALIGN_8 uint64_t swap_count;
    VT_WASM_ALIGN_8 uint64_t reject_count;
    VT_WASM_ALIGN_8 uint64_t fuel_trips;
    VT_WASM_ALIGN_8 uint64_t total_calls;
    VT_WASM_ALIGN_8 uint64_t total_steps;
} vt_wasm_hotswap_t;

#undef VT_WASM_ALIGN_8

void vt_wasm_hotswap_init(vt_wasm_hotswap_t *hs);

/* Parse & validate a raw 0-import WebAssembly 1.0 module (no PQ check). */
int vt_wasm_parse(vt_wasm_module_t *mod, const uint8_t *bytes, uint32_t len, uint32_t rules_version);

/* Atomic double-buffered swap of a raw validated module (used by unit tests & internal init). */
int vt_wasm_hotswap_raw(vt_wasm_hotswap_t *hs, const uint8_t *wasm, uint32_t len, uint32_t rules_version);

/* Production fail-closed Hot-Swap: verifies VNM1 48B header + SHA3-256 + SLH-DSA-SHAKE-128f VNVC cert. */
int vt_wasm_hotswap_vnm1(
    vt_wasm_hotswap_t *hs,
    const uint8_t *vnm1_bytes,
    size_t vnm1_len,
    const vt_slh_pk_t *pk
);

/* Invoke an exported function on the currently active slot under Instruction Fuel Guard (<= 512). */
int vt_wasm_call(
    vt_wasm_hotswap_t *hs,
    const char *export_name,
    const vt_wasm_val_t *args,
    uint32_t argc,
    vt_wasm_val_t *out_ret,
    uint32_t fuel_limit,
    uint32_t *out_steps
);

/* Convenience domain helpers matching vinext_dsl .vn signatures. */
float vt_wasm_eval_filter_mult(vt_wasm_hotswap_t *hs, float ic_temp, float speed_px_ms, int32_t max_pts, float fallback);
int   vt_wasm_eval_should_discharge(vt_wasm_hotswap_t *hs, float noise_score, float ic_temp, int32_t pickup_flag, int32_t max_pts, int fallback);
int32_t vt_wasm_get_active_version(const vt_wasm_hotswap_t *hs);
void vt_wasm_get_active_hash_prefix(const vt_wasm_hotswap_t *hs, uint8_t out8[8]);

#ifdef __cplusplus
}
#endif

#endif /* VT_WASM_VM_H */
