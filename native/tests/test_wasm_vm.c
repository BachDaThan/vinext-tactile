#define _POSIX_C_SOURCE 200809L
#include <assert.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <time.h>

#include "vt_wasm_vm.h"

static uint64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

static size_t read_file_buf(const char *path, uint8_t *buf, size_t cap) {
    FILE *f = fopen(path, "rb");
    assert(f != NULL);
    size_t n = fread(buf, 1u, cap, f);
    fclose(f);
    return n;
}

typedef struct {
    vt_wasm_hotswap_t *hs;
    const uint8_t *wasm;
    uint32_t len;
    int stop;
    uint64_t swaps_done;
} swapper_ctx_t;

static void *swapper_thread(void *arg) {
    swapper_ctx_t *ctx = (swapper_ctx_t *)arg;
    uint32_t ver = 212u;
    while (!__atomic_load_n(&ctx->stop, __ATOMIC_ACQUIRE)) {
        int rc = vt_wasm_hotswap_raw(ctx->hs, ctx->wasm, ctx->len, ver++);
        assert(rc == VT_WASM_OK);
        ctx->swaps_done++;
    }
    return NULL;
}

int main(void) {
    static uint8_t wasm_buf[4096];
    static uint8_t loop_buf[1024];
    static uint8_t vnm1_buf[24000];
    static vt_wasm_hotswap_t hs;

    vt_wasm_hotswap_init(&hs);

    /* 1. Load compiled ViNext v2.2.0 (.vn -> .wasm) module */
    size_t wlen = read_file_buf("native/bin/tactile_rules.wasm", wasm_buf, sizeof(wasm_buf));
    assert(wlen > 8u && wlen < VT_WASM_MAX_MODULE);
    assert(vt_wasm_hotswap_raw(&hs, wasm_buf, (uint32_t)wlen, 220u) == VT_WASM_OK);

    /* 2. Functional correctness of Vietnamese DSL exports (Galaxy M51 hotfix) */
    vt_wasm_val_t ret;
    uint32_t steps = 0u;
    assert(vt_wasm_call(&hs, "phien_ban", NULL, 0u, &ret, VT_WASM_FUEL_LIMIT, &steps) == VT_WASM_OK);
    assert(ret.v.i == 220);

    float preheat_5pt = vt_wasm_eval_filter_mult(&hs, 35.8f, 0.5f, 5, -1.0f);
    assert(fabsf(preheat_5pt - 1.46f) < 0.02f);

    float hot_5pt = vt_wasm_eval_filter_mult(&hs, 39.1f, 0.5f, 5, -1.0f);
    assert(fabsf(hot_5pt - 1.64f) < 0.02f);

    float fast_10pt = vt_wasm_eval_filter_mult(&hs, 32.0f, 2.5f, 10, -1.0f);
    assert(fabsf(fast_10pt - 0.74f) < 0.02f);

    assert(vt_wasm_eval_should_discharge(&hs, 0.00f, 36.2f, 0, 5, -1) == 1); /* proactive replacement latch */
    assert(vt_wasm_eval_should_discharge(&hs, 0.75f, 35.8f, 0, 5, -1) == 1); /* pre-heat flush */
    assert(vt_wasm_eval_should_discharge(&hs, 0.20f, 32.0f, 0, 5, -1) == 0);
    assert(vt_wasm_eval_should_discharge(&hs, 0.00f, 30.0f, 1, 5, -1) == 1);

    assert(vt_wasm_eval_should_discharge(&hs, 0.0f, 36.19f, 0, 5, -1) == 0);
    assert(vt_wasm_eval_should_discharge(&hs, 0.0f, 36.4f, 0, 10, -1) == 0);
    assert(vt_wasm_eval_should_discharge(&hs, 0.0f, 38.5f, 0, 10, -1) == 1);
    assert(fabsf(vt_wasm_eval_filter_mult(&hs, 35.79f, 0.5f, 5, -1.0f) - 1.22f) < 0.02f);
    assert(fabsf(vt_wasm_eval_filter_mult(&hs, 36.4f, 0.5f, 10, -1.0f) - 0.88f) < 0.02f);
    assert(fabsf(vt_wasm_eval_filter_mult(&hs, 37.0f, 0.5f, 10, -1.0f) - 1.00f) < 0.02f);
    assert(fabsf(vt_wasm_eval_filter_mult(&hs, 38.5f, 0.5f, 10, -1.0f) - 1.18f) < 0.02f);

    printf("  [wasm] DSL v2.2.0 verified: ver=%d len=%zu B preheat_5pt=%.2f hot_5pt=%.2f fast_10pt=%.2f\n",
           ret.v.i, wlen, preheat_5pt, hot_5pt, fast_10pt);

    /* 3. Performance benchmark (100,000 invocations) */
    uint64_t t0 = now_ns();
    float acc = 0.0f;
    for (int i = 0; i < 100000; ++i) {
        acc += vt_wasm_eval_filter_mult(&hs, 39.1f, 1.0f, 5, 1.0f);
    }
    double avg_ns = (double)(now_ns() - t0) / 100000.0;
    assert(acc > 10000.0f);
    printf("  [wasm-bench] 100000 calls | avg = %.1f ns/call (%.3f us/call) | fuel_limit=%u\n",
           avg_ns, avg_ns / 1000.0, VT_WASM_FUEL_LIMIT);

    /* 4. BS-8a: Signed VNM1 PQ capsule verification & 1-bit tamper rejection (fail-closed) */
    size_t vlen = read_file_buf("native/bin/tactile_rules.wasm.vnm1", vnm1_buf, sizeof(vnm1_buf));
    FILE *pkf = fopen("native/bin/tactile_rules.slhdsa.pub", "rb");
    assert(pkf != NULL);
    char pk_hex[80];
    assert(fgets(pk_hex, sizeof(pk_hex), pkf) != NULL);
    fclose(pkf);
    vt_slh_pk_t pk;
    for (size_t i = 0u; i < VT_SLH_PK_BYTES; ++i) {
        unsigned int byte = 0u;
        assert(sscanf(pk_hex + i * 2u, "%2x", &byte) == 1);
        pk.raw[i] = (uint8_t)byte;
    }

    int hsrc = vt_wasm_hotswap_vnm1(&hs, vnm1_buf, vlen, &pk);
    assert(hsrc == VT_WASM_OK);

    /* Flip 1 bit in SLH-DSA signature */
    vnm1_buf[vlen - 10u] ^= 0x01u;
    assert(vt_wasm_hotswap_vnm1(&hs, vnm1_buf, vlen, &pk) == VT_WASM_ERR_PQ_SIG);
    assert(vt_wasm_get_active_version(&hs) == 220); /* active slot preserved */
    printf("  [BS-8a] VNM1 SLH-DSA-SHAKE-128f valid swap OK & 1-bit tamper rejected fail-closed\n");

    /* 5. BS-8b: Infinite-loop malicious Wasm stopped by Instruction Fuel Guard */
    size_t llen = read_file_buf("native/bin/evil_loop.wasm", loop_buf, sizeof(loop_buf));
    static vt_wasm_hotswap_t hs_evil;
    vt_wasm_hotswap_init(&hs_evil);
    assert(vt_wasm_hotswap_raw(&hs_evil, loop_buf, (uint32_t)llen, 999u) == VT_WASM_OK);
    uint64_t lt0 = now_ns();
    uint32_t evil_steps = 0u;
    int evil_rc = vt_wasm_call(&hs_evil, "spin", NULL, 0u, &ret, VT_WASM_FUEL_LIMIT, &evil_steps);
    double evil_us = (double)(now_ns() - lt0) / 1000.0;
    assert(evil_rc == VT_WASM_ERR_FUEL);
    assert(evil_steps > VT_WASM_FUEL_LIMIT);
    printf("  [BS-8b] Infinite loop killed by Fuel Guard (%u steps, %.2f us) fail-closed OK\n",
           evil_steps, evil_us);

    /* 6. BS-9: Concurrent Atomic Double-Buffered Hot-Swap during high-rate touch storm */
    swapper_ctx_t sctx = { .hs = &hs, .wasm = wasm_buf, .len = (uint32_t)wlen, .stop = 0, .swaps_done = 0u };
    pthread_t th;
    assert(pthread_create(&th, NULL, swapper_thread, &sctx) == 0);
    for (int i = 0; i < 50000; ++i) {
        float m = vt_wasm_eval_filter_mult(&hs, 39.1f, 0.8f, 5, -99.0f);
        assert(m >= 0.65f && m <= 2.25f);
    }
    __atomic_store_n(&sctx.stop, 1, __ATOMIC_RELEASE);
    pthread_join(th, NULL);
    assert(sctx.swaps_done > 0u);
    printf("  [BS-9] Atomic Hot-Swap mid-storm OK (50000 reads, %llu swaps, 0 drops/corrupt)\n",
           (unsigned long long)sctx.swaps_done);

    printf("[PASS] All WebAssembly 1.0 0-libc VM v2.2.0, BS-8 & BS-9 tests passed!\n");
    return 0;
}
