/*
 * ViNext Tactile v2.0 — Zero-Allocation Constant-Time Post-Quantum OTA Verifier
 * Adapted from BachDaThan/ViNext v11.0 (security/ct.h, sha3.c, pq_sig.c, vericode_cert.h).
 * Strict properties: 0 malloc/free, 0 stdlib.h, constant-time masks, FIPS 202 + FIPS 205.
 */
#include "vt_pq_verify.h"
#include <string.h>

static inline uint32_t ct_barrier_u32(uint32_t x) {
#if defined(__GNUC__) || defined(__clang__)
    __asm__ volatile("" : "+r"(x) : : "memory");
    return x;
#else
    volatile uint32_t v = x;
    return v;
#endif
}

static inline uint8_t ct_barrier_u8(uint8_t x) {
    return (uint8_t)ct_barrier_u32((uint32_t)x);
}

static inline uint32_t ct_u32_nz_mask(uint32_t x) {
    x = ct_barrier_u32(x);
    uint32_t t = (x | (0u - x)) >> 31u;
    return 0u - t;
}

static inline uint32_t ct_u32_eq_mask(uint32_t a, uint32_t b) {
    return ~ct_u32_nz_mask(a ^ b);
}

static inline uint32_t ct_u32_lt_mask(uint32_t a, uint32_t b) {
    a = ct_barrier_u32(a);
    b = ct_barrier_u32(b);
    uint32_t borrow = (a ^ ((a ^ b) | ((a - b) ^ b))) >> 31u;
    return 0u - borrow;
}

static inline uint32_t ct_u32_ge_mask(uint32_t a, uint32_t b) {
    return ~ct_u32_lt_mask(a, b);
}

static inline void ct_cmov_bytes(uint8_t *dst, const uint8_t *src, size_t n, uint8_t mask) {
    uint8_t m = ct_barrier_u8(mask);
    uint8_t nm = (uint8_t)(~m);
    for (size_t i = 0; i < n; ++i) {
        dst[i] = (uint8_t)((dst[i] & nm) | (src[i] & m));
    }
}

static inline void ct_cswap_bytes(uint8_t *a, uint8_t *b, size_t n, uint8_t mask) {
    uint8_t m = ct_barrier_u8(mask);
    for (size_t i = 0; i < n; ++i) {
        uint8_t t = (uint8_t)((a[i] ^ b[i]) & m);
        a[i] ^= t;
        b[i] ^= t;
    }
}

static inline void ct_select_node(uint8_t *out, const uint8_t *table,
                                  size_t count, size_t stride, uint32_t target) {
    for (size_t j = 0; j < stride; ++j) out[j] = 0u;
    for (size_t i = 0; i < count; ++i) {
        uint8_t m = (uint8_t)ct_u32_eq_mask((uint32_t)i, target);
        const uint8_t *row = table + i * stride;
        for (size_t j = 0; j < stride; ++j) {
            out[j] |= (uint8_t)(row[j] & m);
        }
    }
}

static inline int ct_memeq(const uint8_t *a, const uint8_t *b, size_t n) {
    uint32_t diff = 0u;
    for (size_t i = 0; i < n; ++i) diff |= (uint32_t)(a[i] ^ b[i]);
    return (int)(ct_u32_eq_mask(diff, 0u) & 1u);
}

static inline int ct_memcmp(const uint8_t *a, const uint8_t *b, size_t n) {
    uint32_t diff = 0u;
    for (size_t i = 0; i < n; ++i) {
        diff |= (uint32_t)(a[i] ^ b[i]);
    }
    return (int)(ct_u32_nz_mask(diff) & 1u);
}

static inline void ct_memzero(void *p, size_t n) {
    volatile uint8_t *vp = (volatile uint8_t *)p;
    for (size_t i = 0; i < n; ++i) vp[i] = 0u;
#if defined(__GNUC__) || defined(__clang__)
    __asm__ volatile("" : : "r"(p) : "memory");
#endif
}

/* ---- FIPS 202 Keccak-f[1600] streaming sponge (0 malloc, 0 div/idiv) ---- */
static inline uint64_t rotl64(uint64_t x, unsigned int n) {
    return (x << n) | (x >> (64u - n));
}

static const uint64_t KECCAK_RC[24] = {
    0x0000000000000001ULL, 0x0000000000008082ULL, 0x800000000000808aULL, 0x8000000080008000ULL,
    0x000000000000808bULL, 0x0000000080000001ULL, 0x8000000080008081ULL, 0x8000000000008009ULL,
    0x000000000000008aULL, 0x0000000000000088ULL, 0x0000000080008009ULL, 0x000000008000000aULL,
    0x000000008000808bULL, 0x000000008000008bULL, 0x0000000080008089ULL, 0x0000000080008003ULL,
    0x0000000080008002ULL, 0x8000000000000080ULL, 0x000000000000800aULL, 0x800000008000000aULL,
    0x8000000080008081ULL, 0x8000000000008080ULL, 0x0000000080000001ULL, 0x8000000080008008ULL
};

static const unsigned int KECCAK_ROTC[24] = {
    1,  3,  6,  10, 15, 21, 28, 36, 45, 55, 2,  14,
    27, 41, 56, 8,  25, 43, 62, 18, 39, 61, 20, 44
};

static const int KECCAK_PILN[24] = {
    10, 7,  11, 17, 18, 3, 5,  16, 8,  21, 24, 4,
    15, 23, 19, 13, 12, 2, 20, 14, 22, 9,  6,  1
};

static void keccak_f1600(uint64_t st[25]) {
    uint64_t bc[5];
    for (int r = 0; r < 24; ++r) {
        for (int i = 0; i < 5; ++i)
            bc[i] = st[i] ^ st[i + 5] ^ st[i + 10] ^ st[i + 15] ^ st[i + 20];
        for (int i = 0; i < 5; ++i) {
            int p4 = (i + 4 >= 5) ? (i - 1) : (i + 4);
            int p1 = (i + 1 >= 5) ? (i - 4) : (i + 1);
            uint64_t t = bc[p4] ^ rotl64(bc[p1], 1u);
            for (int j = 0; j < 25; j += 5) st[j + i] ^= t;
        }
        uint64_t t = st[1];
        for (int i = 0; i < 24; ++i) {
            int j = KECCAK_PILN[i];
            bc[0] = st[j];
            st[j] = rotl64(t, KECCAK_ROTC[i]);
            t = bc[0];
        }
        for (int j = 0; j < 25; j += 5) {
            for (int i = 0; i < 5; ++i) bc[i] = st[j + i];
            for (int i = 0; i < 5; ++i) {
                int i1 = (i + 1 >= 5) ? (i - 4) : (i + 1);
                int i2 = (i + 2 >= 5) ? (i - 3) : (i + 2);
                st[j + i] ^= (~bc[i1]) & bc[i2];
            }
        }
        st[0] ^= KECCAK_RC[r];
    }
}

typedef struct vt_keccak_ctx {
    uint64_t st[25];
    uint8_t  buf[200];
    size_t   rate;
    size_t   pos;
    uint8_t  domain;
    uint8_t  pad[7];
} vt_keccak_ctx_t;

static void vt_keccak_init(vt_keccak_ctx_t *ctx, size_t rate, uint8_t domain) {
    memset(ctx, 0, sizeof(*ctx));
    ctx->rate = rate;
    ctx->domain = domain;
}

static void vt_keccak_xor_block(uint64_t st[25], const uint8_t *block, size_t rate) {
    size_t lanes = rate >> 3u;
    for (size_t i = 0; i < lanes; ++i) {
        uint64_t w = 0u;
        for (unsigned int b = 0; b < 8u; ++b) {
            w |= (uint64_t)block[(i << 3u) + b] << (b << 3u);
        }
        st[i] ^= w;
    }
}

static void vt_keccak_absorb(vt_keccak_ctx_t *ctx, const uint8_t *in, size_t len) {
    while (len > 0u) {
        size_t space = ctx->rate - ctx->pos;
        size_t take = (len < space) ? len : space;
        memcpy(ctx->buf + ctx->pos, in, take);
        ctx->pos += take;
        in += take;
        len -= take;
        if (ctx->pos == ctx->rate) {
            vt_keccak_xor_block(ctx->st, ctx->buf, ctx->rate);
            keccak_f1600(ctx->st);
            ctx->pos = 0u;
        }
    }
}

static void vt_keccak_finalize_squeeze(vt_keccak_ctx_t *ctx, uint8_t *out, size_t out_len) {
    memset(ctx->buf + ctx->pos, 0, ctx->rate - ctx->pos);
    ctx->buf[ctx->pos] ^= ctx->domain;
    ctx->buf[ctx->rate - 1u] ^= 0x80u;
    vt_keccak_xor_block(ctx->st, ctx->buf, ctx->rate);
    while (out_len > 0u) {
        keccak_f1600(ctx->st);
        size_t take = (out_len < ctx->rate) ? out_len : ctx->rate;
        for (size_t i = 0; i < take; ++i) {
            out[i] = (uint8_t)(ctx->st[i >> 3u] >> ((i & 7u) << 3u));
        }
        out += take;
        out_len -= take;
    }
    ct_memzero(ctx, sizeof(*ctx));
}

void vt_sha3_256(const uint8_t *in, size_t len, uint8_t out[32]) {
    vt_keccak_ctx_t ctx;
    vt_keccak_init(&ctx, 136u, 0x06u);
    vt_keccak_absorb(&ctx, in, len);
    vt_keccak_finalize_squeeze(&ctx, out, 32u);
}

void vt_shake256(const uint8_t *in, size_t len, uint8_t *out, size_t out_len) {
    vt_keccak_ctx_t ctx;
    vt_keccak_init(&ctx, 136u, 0x1fu);
    vt_keccak_absorb(&ctx, in, len);
    vt_keccak_finalize_squeeze(&ctx, out, out_len);
}


enum {
    SLH_H_VAL   = 66,
    SLH_D_VAL   = 22,
    SLH_HP_VAL  = 3,
    SLH_LEAVES  = 8,   /* 2^h' */
    SLH_A_VAL   = 6,
    SLH_K_VAL   = 33,
    SLH_LEN1    = 32,
    SLH_LEN2    = 3,
    SLH_LEN     = 35,
    SLH_M_VAL   = 34,
    ADRS_WOTS_HASH  = 0,
    ADRS_WOTS_PK    = 1,
    ADRS_TREE       = 2,
    ADRS_FORS_TREE  = 3,
    ADRS_FORS_ROOTS = 4,
    ADRS_WOTS_PRF   = 5,
    ADRS_FORS_PRF   = 6
};

static void be32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)(v >> 24); p[1] = (uint8_t)(v >> 16);
    p[2] = (uint8_t)(v >> 8);  p[3] = (uint8_t)v;
}

static void adrs_set_layer(uint8_t a[32], uint32_t l) { be32(a + 0, l); }
static void adrs_set_tree(uint8_t a[32], uint64_t t) {
    memset(a + 4, 0, 4);
    be32(a + 8, (uint32_t)(t >> 32));
    be32(a + 12, (uint32_t)t);
}
static void adrs_set_type(uint8_t a[32], uint32_t y) {
    be32(a + 16, y);
    memset(a + 20, 0, 12);
}
static void adrs_set_kp(uint8_t a[32], uint32_t kp)     { be32(a + 20, kp); }
static void adrs_set_chain(uint8_t a[32], uint32_t c)   { be32(a + 24, c); }
static void adrs_set_height(uint8_t a[32], uint32_t h)  { be32(a + 24, h); }
static void adrs_set_hash(uint8_t a[32], uint32_t h)    { be32(a + 28, h); }
static void adrs_set_index(uint8_t a[32], uint32_t idx) { be32(a + 28, idx); }
static void adrs_copy_kp(uint8_t dst[32], const uint8_t src[32]) { memcpy(dst + 20, src + 20, 4); }

static void slh_prf(const uint8_t pk_seed[VT_SLH_N], const uint8_t sk_seed[VT_SLH_N],
                    const uint8_t adrs[32], uint8_t out[VT_SLH_N]) {
    uint8_t buf[VT_SLH_N + 32 + VT_SLH_N];
    memcpy(buf, pk_seed, VT_SLH_N);
    memcpy(buf + VT_SLH_N, adrs, 32);
    memcpy(buf + VT_SLH_N + 32, sk_seed, VT_SLH_N);
    vt_shake256(buf, sizeof(buf), out, VT_SLH_N);
    ct_memzero(buf, sizeof(buf));
}

static void slh_f(const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                  const uint8_t m1[VT_SLH_N], uint8_t out[VT_SLH_N]) {
    uint8_t buf[VT_SLH_N + 32 + VT_SLH_N];
    memcpy(buf, pk_seed, VT_SLH_N);
    memcpy(buf + VT_SLH_N, adrs, 32);
    memcpy(buf + VT_SLH_N + 32, m1, VT_SLH_N);
    vt_shake256(buf, sizeof(buf), out, VT_SLH_N);
}

static void slh_h(const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                  const uint8_t l[VT_SLH_N], const uint8_t r[VT_SLH_N], uint8_t out[VT_SLH_N]) {
    uint8_t buf[VT_SLH_N + 32 + 2 * VT_SLH_N];
    memcpy(buf, pk_seed, VT_SLH_N);
    memcpy(buf + VT_SLH_N, adrs, 32);
    memcpy(buf + VT_SLH_N + 32, l, VT_SLH_N);
    memcpy(buf + VT_SLH_N + 32 + VT_SLH_N, r, VT_SLH_N);
    vt_shake256(buf, sizeof(buf), out, VT_SLH_N);
}

static void slh_tlen(const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                     const uint8_t *ml, size_t count, uint8_t out[VT_SLH_N]) {
    uint8_t buf[VT_SLH_N + 32 + SLH_LEN * VT_SLH_N];
    memcpy(buf, pk_seed, VT_SLH_N);
    memcpy(buf + VT_SLH_N, adrs, 32);
    memcpy(buf + VT_SLH_N + 32, ml, count * VT_SLH_N);
    vt_shake256(buf, VT_SLH_N + 32 + count * VT_SLH_N, out, VT_SLH_N);
}

/* SHAKE256(prefix || 0x00 || 0x00 || msg, out_len) — streaming zero-allocation sponge */
static int slh_shake_mp(const uint8_t *prefix, size_t plen,
                        const uint8_t *msg, size_t mlen,
                        uint8_t *out, size_t out_len) {
    static const uint8_t sep[2] = {0x00u, 0x00u};
    vt_keccak_ctx_t ctx;
    vt_keccak_init(&ctx, 136u, 0x1fu);
    vt_keccak_absorb(&ctx, prefix, plen);
    vt_keccak_absorb(&ctx, sep, 2u);
    if (mlen > 0u) vt_keccak_absorb(&ctx, msg, mlen);
    vt_keccak_finalize_squeeze(&ctx, out, out_len);
    return 0;
}

static void base_2b(const uint8_t *x, int b, uint32_t *out, int out_len) {
    int in = 0, bits = 0;
    uint32_t total = 0, mask = (1u << b) - 1u;
    for (int i = 0; i < out_len; i++) {
        while (bits < b) { total = (total << 8) | x[in++]; bits += 8; }
        bits -= b;
        out[i] = (total >> bits) & mask;
    }
}

static void slh_chain(const uint8_t x[VT_SLH_N], uint32_t i, uint32_t s,
                      const uint8_t pk_seed[VT_SLH_N], uint8_t adrs[32], uint8_t out[VT_SLH_N]) {
    uint8_t tmp[VT_SLH_N];
    memcpy(tmp, x, VT_SLH_N);
    for (uint32_t j = i; j < i + s; j++) {
        adrs_set_hash(adrs, j);
        slh_f(pk_seed, adrs, tmp, tmp);
    }
    memcpy(out, tmp, VT_SLH_N);
    ct_memzero(tmp, sizeof(tmp));
}

/* Constant-time WOTS+ chain from 0: executes all 15 slh_f calls regardless of target. */
static void slh_chain_ct(const uint8_t x[VT_SLH_N], uint32_t target,
                         const uint8_t pk_seed[VT_SLH_N], uint8_t adrs[32], uint8_t out[VT_SLH_N]) {
    uint8_t tmp[VT_SLH_N];
    memcpy(tmp, x, VT_SLH_N);
    memcpy(out, x, VT_SLH_N);
    for (uint32_t j = 0; j < 15u; j++) {
        adrs_set_hash(adrs, j);
        slh_f(pk_seed, adrs, tmp, tmp);
        uint8_t hit = (uint8_t)ct_u32_eq_mask(j + 1u, target);
        ct_cmov_bytes(out, tmp, VT_SLH_N, hit);
    }
    ct_memzero(tmp, sizeof(tmp));
}

static void slh_wots_msg(const uint8_t m[VT_SLH_N], uint32_t msg[SLH_LEN]) {
    base_2b(m, 4, msg, SLH_LEN1);
    uint32_t csum = 0;
    for (int i = 0; i < SLH_LEN1; i++) csum += 15u - msg[i];
    csum <<= 4; /* (8 - ((len2 * lg_w) % 8)) % 8 = 4 */
    uint8_t cb[2] = { (uint8_t)(csum >> 8), (uint8_t)csum };
    base_2b(cb, 4, msg + SLH_LEN1, SLH_LEN2);
}

static void slh_wots_pkgen(const uint8_t sk_seed[VT_SLH_N], const uint8_t pk_seed[VT_SLH_N],
                           const uint8_t adrs[32], uint8_t pk[VT_SLH_N]) {
    uint8_t sk_a[32], h_a[32], pk_a[32];
    memcpy(sk_a, adrs, 32); adrs_set_type(sk_a, ADRS_WOTS_PRF); adrs_copy_kp(sk_a, adrs);
    memcpy(h_a, adrs, 32);
    uint8_t tmp[SLH_LEN * VT_SLH_N];
    for (uint32_t i = 0; i < SLH_LEN; i++) {
        uint8_t sk_i[VT_SLH_N];
        adrs_set_chain(sk_a, i);
        slh_prf(pk_seed, sk_seed, sk_a, sk_i);
        adrs_set_chain(h_a, i);
        slh_chain(sk_i, 0, 15, pk_seed, h_a, tmp + i * VT_SLH_N);
        ct_memzero(sk_i, sizeof(sk_i));
    }
    memcpy(pk_a, adrs, 32); adrs_set_type(pk_a, ADRS_WOTS_PK); adrs_copy_kp(pk_a, adrs);
    slh_tlen(pk_seed, pk_a, tmp, SLH_LEN, pk);
}

static void slh_wots_sign(const uint8_t m[VT_SLH_N], const uint8_t sk_seed[VT_SLH_N],
                          const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                          uint8_t *sig_out) {
    uint32_t msg[SLH_LEN];
    slh_wots_msg(m, msg);
    uint8_t sk_a[32], h_a[32];
    memcpy(sk_a, adrs, 32); adrs_set_type(sk_a, ADRS_WOTS_PRF); adrs_copy_kp(sk_a, adrs);
    memcpy(h_a, adrs, 32);
    for (uint32_t i = 0; i < SLH_LEN; i++) {
        uint8_t sk_i[VT_SLH_N];
        adrs_set_chain(sk_a, i);
        slh_prf(pk_seed, sk_seed, sk_a, sk_i);
        adrs_set_chain(h_a, i);
        slh_chain_ct(sk_i, msg[i], pk_seed, h_a, sig_out + i * VT_SLH_N);
        ct_memzero(sk_i, sizeof(sk_i));
    }
    ct_memzero(msg, sizeof(msg));
}

static void slh_wots_pk_from_sig(const uint8_t *sig, const uint8_t m[VT_SLH_N],
                                 const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                                 uint8_t pk[VT_SLH_N]) {
    uint32_t msg[SLH_LEN];
    slh_wots_msg(m, msg);
    uint8_t h_a[32], pk_a[32];
    memcpy(h_a, adrs, 32);
    uint8_t tmp[SLH_LEN * VT_SLH_N];
    for (uint32_t i = 0; i < SLH_LEN; i++) {
        adrs_set_chain(h_a, i);
        slh_chain(sig + i * VT_SLH_N, msg[i], 15u - msg[i], pk_seed, h_a, tmp + i * VT_SLH_N);
    }
    memcpy(pk_a, adrs, 32); adrs_set_type(pk_a, ADRS_WOTS_PK); adrs_copy_kp(pk_a, adrs);
    slh_tlen(pk_seed, pk_a, tmp, SLH_LEN, pk);
}

/* Compute height-3 XMSS subtree (8 leaves) and optional auth path for leaf idx */
static void slh_xmss_tree(const uint8_t sk_seed[VT_SLH_N], const uint8_t pk_seed[VT_SLH_N],
                          const uint8_t base_adrs[32], int32_t want_idx,
                          uint8_t *auth_out, uint8_t root_out[VT_SLH_N]) {
    uint8_t lvl[SLH_LEAVES][VT_SLH_N];
    uint8_t a[32];
    memcpy(a, base_adrs, 32);
    for (uint32_t i = 0; i < SLH_LEAVES; i++) {
        adrs_set_type(a, ADRS_WOTS_HASH);
        adrs_set_kp(a, i);
        slh_wots_pkgen(sk_seed, pk_seed, a, lvl[i]);
    }
    uint32_t cnt = SLH_LEAVES;
    for (uint32_t z = 0; z < SLH_HP_VAL; z++) {
        if (want_idx >= 0 && auth_out) {
            uint32_t sib = ((uint32_t)want_idx >> z) ^ 1u;
            ct_select_node(auth_out + z * VT_SLH_N, &lvl[0][0], cnt, VT_SLH_N, sib);
        }
        adrs_set_type(a, ADRS_TREE);
        adrs_set_height(a, z + 1);
        for (uint32_t i = 0; i < cnt / 2; i++) {
            adrs_set_index(a, i);
            slh_h(pk_seed, a, lvl[2 * i], lvl[2 * i + 1], lvl[i]);
        }
        cnt /= 2;
    }
    memcpy(root_out, lvl[0], VT_SLH_N);
    ct_memzero(lvl, sizeof(lvl));
}

static void slh_xmss_pk_from_sig(uint32_t idx, const uint8_t *sig_xmss,
                                 const uint8_t m[VT_SLH_N], const uint8_t pk_seed[VT_SLH_N],
                                 const uint8_t base_adrs[32], uint8_t root_out[VT_SLH_N]) {
    uint8_t a[32], node[VT_SLH_N];
    memcpy(a, base_adrs, 32);
    adrs_set_type(a, ADRS_WOTS_HASH);
    adrs_set_kp(a, idx);
    slh_wots_pk_from_sig(sig_xmss, m, pk_seed, a, node);
    const uint8_t *auth = sig_xmss + SLH_LEN * VT_SLH_N;
    adrs_set_type(a, ADRS_TREE);
    for (uint32_t k = 0; k < SLH_HP_VAL; k++) {
        adrs_set_height(a, k + 1);
        adrs_set_index(a, idx >> (k + 1));
        uint8_t l[VT_SLH_N], r[VT_SLH_N];
        memcpy(l, node, VT_SLH_N);
        memcpy(r, auth + k * VT_SLH_N, VT_SLH_N);
        ct_cswap_bytes(l, r, VT_SLH_N, (uint8_t)ct_u32_nz_mask((idx >> k) & 1u));
        slh_h(pk_seed, a, l, r, node);
    }
    memcpy(root_out, node, VT_SLH_N);
}

static void slh_fors_skgen(const uint8_t sk_seed[VT_SLH_N], const uint8_t pk_seed[VT_SLH_N],
                           const uint8_t adrs[32], uint32_t idx, uint8_t out[VT_SLH_N]) {
    uint8_t sk_a[32];
    memcpy(sk_a, adrs, 32);
    adrs_set_type(sk_a, ADRS_FORS_PRF);
    adrs_copy_kp(sk_a, adrs);
    adrs_set_index(sk_a, idx);
    slh_prf(pk_seed, sk_seed, sk_a, out);
}

static void slh_fors_tree(const uint8_t sk_seed[VT_SLH_N], const uint8_t pk_seed[VT_SLH_N],
                          const uint8_t base_adrs[32], uint32_t tree_idx,
                          uint32_t leaf_idx, uint8_t *sk_out,
                          uint8_t *auth_out, uint8_t root_out[VT_SLH_N]) {
    enum { FL = 1 << SLH_A_VAL };
    uint8_t lvl[FL][VT_SLH_N];
    uint8_t a[32];
    memcpy(a, base_adrs, 32);
    uint32_t off = tree_idx * FL;
    if (sk_out) memset(sk_out, 0, VT_SLH_N);
    for (uint32_t i = 0; i < FL; i++) {
        uint8_t sk_i[VT_SLH_N];
        slh_fors_skgen(sk_seed, pk_seed, a, off + i, sk_i);
        if (sk_out) {
            uint8_t hit = (uint8_t)ct_u32_eq_mask(i, leaf_idx);
            ct_cmov_bytes(sk_out, sk_i, VT_SLH_N, hit);
        }
        adrs_set_height(a, 0);
        adrs_set_index(a, off + i);
        slh_f(pk_seed, a, sk_i, lvl[i]);
        ct_memzero(sk_i, sizeof(sk_i));
    }
    uint32_t cnt = FL;
    for (uint32_t z = 0; z < SLH_A_VAL; z++) {
        uint32_t sib = (leaf_idx >> z) ^ 1u;
        ct_select_node(auth_out + z * VT_SLH_N, &lvl[0][0], cnt, VT_SLH_N, sib);
        adrs_set_height(a, z + 1);
        for (uint32_t i = 0; i < cnt / 2; i++) {
            adrs_set_index(a, (off >> (z + 1)) + i);
            slh_h(pk_seed, a, lvl[2 * i], lvl[2 * i + 1], lvl[i]);
        }
        cnt /= 2;
    }
    memcpy(root_out, lvl[0], VT_SLH_N);
    ct_memzero(lvl, sizeof(lvl));
}

static void slh_fors_sign_and_pk(const uint8_t md[25], const uint8_t sk_seed[VT_SLH_N],
                                 const uint8_t pk_seed[VT_SLH_N], const uint8_t adrs[32],
                                 uint8_t *sig_fors, uint8_t pk_out[VT_SLH_N]) {
    uint32_t idxs[SLH_K_VAL];
    base_2b(md, SLH_A_VAL, idxs, SLH_K_VAL);
    uint8_t roots[SLH_K_VAL * VT_SLH_N];
    uint8_t *p = sig_fors;
    for (uint32_t i = 0; i < SLH_K_VAL; i++) {
        slh_fors_tree(sk_seed, pk_seed, adrs, i, idxs[i], p, p + VT_SLH_N, roots + i * VT_SLH_N);
        p += (1 + SLH_A_VAL) * VT_SLH_N;
    }
    uint8_t pk_a[32];
    memcpy(pk_a, adrs, 32); adrs_set_type(pk_a, ADRS_FORS_ROOTS); adrs_copy_kp(pk_a, adrs);
    slh_tlen(pk_seed, pk_a, roots, SLH_K_VAL, pk_out);
    ct_memzero(idxs, sizeof(idxs));
}

static void slh_fors_pk_from_sig(const uint8_t *sig_fors, const uint8_t md[25],
                                 const uint8_t pk_seed[VT_SLH_N], const uint8_t base_adrs[32],
                                 uint8_t pk_out[VT_SLH_N]) {
    uint32_t idxs[SLH_K_VAL];
    base_2b(md, SLH_A_VAL, idxs, SLH_K_VAL);
    uint8_t roots[SLH_K_VAL * VT_SLH_N];
    uint8_t a[32];
    memcpy(a, base_adrs, 32);
    const uint8_t *p = sig_fors;
    for (uint32_t i = 0; i < SLH_K_VAL; i++) {
        uint8_t node[VT_SLH_N];
        uint32_t gidx = i * (1u << SLH_A_VAL) + idxs[i];
        adrs_set_height(a, 0);
        adrs_set_index(a, gidx);
        slh_f(pk_seed, a, p, node);
        p += VT_SLH_N;
        for (uint32_t j = 0; j < SLH_A_VAL; j++) {
            adrs_set_height(a, j + 1);
            gidx >>= 1;
            adrs_set_index(a, gidx);
            uint8_t l[VT_SLH_N], r[VT_SLH_N];
            memcpy(l, node, VT_SLH_N);
            memcpy(r, p + j * VT_SLH_N, VT_SLH_N);
            ct_cswap_bytes(l, r, VT_SLH_N, (uint8_t)ct_u32_nz_mask((idxs[i] >> j) & 1u));
            slh_h(pk_seed, a, l, r, node);
        }
        p += SLH_A_VAL * VT_SLH_N;
        memcpy(roots + i * VT_SLH_N, node, VT_SLH_N);
    }
    uint8_t pk_a[32];
    memcpy(pk_a, base_adrs, 32); adrs_set_type(pk_a, ADRS_FORS_ROOTS); adrs_copy_kp(pk_a, base_adrs);
    slh_tlen(pk_seed, pk_a, roots, SLH_K_VAL, pk_out);
}

void vt_slh_keygen(const uint8_t seed[48], vt_slh_pk_t *pk, vt_slh_sk_t *sk) {
    const uint8_t *sk_seed = seed;
    const uint8_t *sk_prf  = seed + VT_SLH_N;
    const uint8_t *pk_seed = seed + 2 * VT_SLH_N;
    uint8_t adrs[32];
    memset(adrs, 0, sizeof(adrs));
    adrs_set_layer(adrs, SLH_D_VAL - 1);
    uint8_t root[VT_SLH_N];
    slh_xmss_tree(sk_seed, pk_seed, adrs, -1, NULL, root);
    memcpy(pk->raw, pk_seed, VT_SLH_N);
    memcpy(pk->raw + VT_SLH_N, root, VT_SLH_N);
    memcpy(sk->raw, sk_seed, VT_SLH_N);
    memcpy(sk->raw + VT_SLH_N, sk_prf, VT_SLH_N);
    memcpy(sk->raw + 2 * VT_SLH_N, pk_seed, VT_SLH_N);
    memcpy(sk->raw + 3 * VT_SLH_N, root, VT_SLH_N);
}

int vt_slh_sign(const vt_slh_sk_t *sk, const uint8_t *opt_rand,
             const uint8_t *msg, size_t msg_len, vt_slh_sig_t *sig) {
    const uint8_t *sk_seed = sk->raw;
    const uint8_t *sk_prf  = sk->raw + VT_SLH_N;
    const uint8_t *pk_seed = sk->raw + 2 * VT_SLH_N;
    const uint8_t *pk_root = sk->raw + 3 * VT_SLH_N;
    const uint8_t *rnd     = opt_rand ? opt_rand : pk_seed;

    uint8_t prf_in[2 * VT_SLH_N];
    memcpy(prf_in, sk_prf, VT_SLH_N);
    memcpy(prf_in + VT_SLH_N, rnd, VT_SLH_N);
    uint8_t *R = sig->raw;
    if (slh_shake_mp(prf_in, sizeof(prf_in), msg, msg_len, R, VT_SLH_N) != 0) {
        ct_memzero(prf_in, sizeof(prf_in));
        return -1;
    }

    uint8_t hmsg_in[3 * VT_SLH_N];
    memcpy(hmsg_in, R, VT_SLH_N);
    memcpy(hmsg_in + VT_SLH_N, pk_seed, VT_SLH_N);
    memcpy(hmsg_in + 2 * VT_SLH_N, pk_root, VT_SLH_N);
    uint8_t digest[SLH_M_VAL];
    if (slh_shake_mp(hmsg_in, sizeof(hmsg_in), msg, msg_len, digest, SLH_M_VAL) != 0) return -1;

    uint64_t idx_tree = 0;
    for (int i = 0; i < 8; i++) idx_tree = (idx_tree << 8) | digest[25 + i];
    idx_tree &= ((1ULL << 63) - 1ULL);
    uint32_t idx_leaf = digest[33] & (SLH_LEAVES - 1u);

    uint8_t adrs[32];
    memset(adrs, 0, sizeof(adrs));
    adrs_set_tree(adrs, idx_tree);
    adrs_set_type(adrs, ADRS_FORS_TREE);
    adrs_set_kp(adrs, idx_leaf);

    uint8_t pk_fors[VT_SLH_N];
    slh_fors_sign_and_pk(digest, sk_seed, pk_seed, adrs, sig->raw + VT_SLH_N, pk_fors);

    uint8_t *ht_p = sig->raw + VT_SLH_N + SLH_K_VAL * (1 + SLH_A_VAL) * VT_SLH_N;
    uint8_t root[VT_SLH_N];
    memcpy(root, pk_fors, VT_SLH_N);
    for (uint32_t j = 0; j < SLH_D_VAL; j++) {
        memset(adrs, 0, sizeof(adrs));
        adrs_set_layer(adrs, j);
        adrs_set_tree(adrs, idx_tree);
        adrs_set_type(adrs, ADRS_WOTS_HASH);
        adrs_set_kp(adrs, idx_leaf);
        slh_wots_sign(root, sk_seed, pk_seed, adrs, ht_p);
        slh_xmss_tree(sk_seed, pk_seed, adrs, (int32_t)idx_leaf,
                      ht_p + SLH_LEN * VT_SLH_N, root);
        ht_p += (SLH_LEN + SLH_HP_VAL) * VT_SLH_N;
        idx_leaf = (uint32_t)(idx_tree & (SLH_LEAVES - 1u));
        idx_tree >>= SLH_HP_VAL;
    }
    ct_memzero(prf_in, sizeof(prf_in));
    ct_memzero(hmsg_in, sizeof(hmsg_in));
    ct_memzero(digest, sizeof(digest));
    ct_memzero(pk_fors, sizeof(pk_fors));
    ct_memzero(root, sizeof(root));
    ct_memzero(adrs, sizeof(adrs));
    return 0;
}

int vt_slh_verify(const vt_slh_pk_t *pk, const uint8_t *msg, size_t msg_len,
               const vt_slh_sig_t *sig) {
    const uint8_t *pk_seed = pk->raw;
    const uint8_t *pk_root = pk->raw + VT_SLH_N;
    const uint8_t *R       = sig->raw;

    uint8_t hmsg_in[3 * VT_SLH_N];
    memcpy(hmsg_in, R, VT_SLH_N);
    memcpy(hmsg_in + VT_SLH_N, pk_seed, VT_SLH_N);
    memcpy(hmsg_in + 2 * VT_SLH_N, pk_root, VT_SLH_N);
    uint8_t digest[SLH_M_VAL];
    if (slh_shake_mp(hmsg_in, sizeof(hmsg_in), msg, msg_len, digest, SLH_M_VAL) != 0) return 0;

    uint64_t idx_tree = 0;
    for (int i = 0; i < 8; i++) idx_tree = (idx_tree << 8) | digest[25 + i];
    idx_tree &= ((1ULL << 63) - 1ULL);
    uint32_t idx_leaf = digest[33] & (SLH_LEAVES - 1u);

    uint8_t adrs[32];
    memset(adrs, 0, sizeof(adrs));
    adrs_set_tree(adrs, idx_tree);
    adrs_set_type(adrs, ADRS_FORS_TREE);
    adrs_set_kp(adrs, idx_leaf);

    uint8_t node[VT_SLH_N];
    slh_fors_pk_from_sig(sig->raw + VT_SLH_N, digest, pk_seed, adrs, node);

    const uint8_t *ht_p = sig->raw + VT_SLH_N + SLH_K_VAL * (1 + SLH_A_VAL) * VT_SLH_N;
    for (uint32_t j = 0; j < SLH_D_VAL; j++) {
        memset(adrs, 0, sizeof(adrs));
        adrs_set_layer(adrs, j);
        adrs_set_tree(adrs, idx_tree);
        slh_xmss_pk_from_sig(idx_leaf, ht_p, node, pk_seed, adrs, node);
        ht_p += (SLH_LEN + SLH_HP_VAL) * VT_SLH_N;
        idx_leaf = (uint32_t)(idx_tree & (SLH_LEAVES - 1u));
        idx_tree >>= SLH_HP_VAL;
    }
    return ct_memeq(node, pk_root, VT_SLH_N);
}


/* ---- VNVC 48-byte Proof-Carrying Certificate Builder & Verifier ---- */
static inline void vt_le32_put(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)(v & 0xffu);
    p[1] = (uint8_t)((v >> 8u) & 0xffu);
    p[2] = (uint8_t)((v >> 16u) & 0xffu);
    p[3] = (uint8_t)((v >> 24u) & 0xffu);
}

static inline uint32_t vt_le32_get(const uint8_t *p) {
    return (uint32_t)p[0]
        | ((uint32_t)p[1] << 8u)
        | ((uint32_t)p[2] << 16u)
        | ((uint32_t)p[3] << 24u);
}

size_t vt_vnvc_build(const uint8_t *payload, size_t payload_len,
                     uint8_t status, const uint8_t *proof, size_t proof_len,
                     const vt_slh_sk_t *sk, uint8_t *out, size_t cap) {
    if (!sk || !out || proof_len > VT_VNVC_MAX_PROOF) return 0u;
    if (payload_len > 0u && !payload) return 0u;
    if (proof_len > 0u && !proof) return 0u;
    if (payload_len > 0xffffffffu) return 0u;

    size_t hdr_total = VT_VNVC_HEADER_BYTES + proof_len;
    size_t total = hdr_total + VT_SLH_SIG_BYTES;
    if (cap < total) return 0u;

    out[0] = (uint8_t)VT_VNVC_MAGIC0;
    out[1] = (uint8_t)VT_VNVC_MAGIC1;
    out[2] = (uint8_t)VT_VNVC_MAGIC2;
    out[3] = (uint8_t)VT_VNVC_MAGIC3;
    out[4] = (uint8_t)VT_VNVC_VERSION;
    out[5] = (uint8_t)((proof_len > 0u) ? VT_VNVC_FLAG_PROOF : 0u);
    out[6] = status;
    out[7] = 0u;
    vt_le32_put(out + 8u, (uint32_t)payload_len);
    vt_sha3_256(payload ? payload : (const uint8_t *)"", payload_len, out + 12u);
    vt_le32_put(out + 44u, (uint32_t)proof_len);
    if (proof_len > 0u) memcpy(out + VT_VNVC_HEADER_BYTES, proof, proof_len);

    vt_slh_sig_t sig;
    if (vt_slh_sign(sk, NULL, out, hdr_total, &sig) != 0) return 0u;
    memcpy(out + hdr_total, sig.raw, VT_SLH_SIG_BYTES);
    return total;
}

int vt_vnvc_verify(const uint8_t *payload, size_t payload_len,
                   const uint8_t *cert_bytes, size_t cert_len,
                   const vt_slh_pk_t *pk, vt_vnvc_cert_t *out_cert) {
    if (!cert_bytes || !pk || cert_len < VT_VNVC_HEADER_BYTES + VT_SLH_SIG_BYTES) return 0;
    if (payload_len > 0u && !payload) return 0;
    if (cert_bytes[0] != (uint8_t)VT_VNVC_MAGIC0 ||
        cert_bytes[1] != (uint8_t)VT_VNVC_MAGIC1 ||
        cert_bytes[2] != (uint8_t)VT_VNVC_MAGIC2 ||
        cert_bytes[3] != (uint8_t)VT_VNVC_MAGIC3) return 0;
    if (cert_bytes[4] != (uint8_t)VT_VNVC_VERSION) return 0;

    uint32_t decl_payload = vt_le32_get(cert_bytes + 8u);
    uint32_t proof_len = vt_le32_get(cert_bytes + 44u);
    if (proof_len > VT_VNVC_MAX_PROOF) return 0;
    size_t hdr_total = VT_VNVC_HEADER_BYTES + (size_t)proof_len;
    if (cert_len != hdr_total + VT_SLH_SIG_BYTES) return 0;
    if ((size_t)decl_payload != payload_len) return 0;

    uint8_t actual_digest[32];
    vt_sha3_256(payload ? payload : (const uint8_t *)"", payload_len, actual_digest);
    if (ct_memcmp(actual_digest, cert_bytes + 12u, 32u) != 0) return 0;

    vt_slh_sig_t sig;
    memcpy(sig.raw, cert_bytes + hdr_total, VT_SLH_SIG_BYTES);
    if (!vt_slh_verify(pk, cert_bytes, hdr_total, &sig)) return 0;

    if (out_cert) {
        memset(out_cert, 0, sizeof(*out_cert));
        out_cert->version = cert_bytes[4];
        out_cert->flags = cert_bytes[5];
        out_cert->status = cert_bytes[6];
        out_cert->reserved = cert_bytes[7];
        out_cert->payload_len = decl_payload;
        memcpy(out_cert->payload_digest, cert_bytes + 12u, 32u);
        out_cert->proof_len = proof_len;
        if (proof_len > 0u) memcpy(out_cert->proof, cert_bytes + VT_VNVC_HEADER_BYTES, proof_len);
    }
    return 1;
}
