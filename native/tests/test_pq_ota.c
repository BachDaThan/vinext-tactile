#include "vt_pq_verify.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static uint8_t g_cert[VT_VNVC_HEADER_BYTES + VT_VNVC_MAX_PROOF + VT_SLH_SIG_BYTES];

int main(void) {
    /* 1. Deterministic SLH-DSA-SHAKE-128f keygen */
    uint8_t seed[48];
    for (size_t i = 0; i < sizeof(seed); ++i) seed[i] = (uint8_t)(i * 3u + 7u);

    vt_slh_pk_t pk;
    vt_slh_sk_t sk;
    vt_slh_keygen(seed, &pk, &sk);

    /* 2. Verify SHA3-256 sensitivity */
    const uint8_t msg1[] = "ViNext-Tactile-Core-v2.0.0.apk";
    const uint8_t msg2[] = "ViNext-Tactile-Core-v2.0.1.apk";
    uint8_t h1[32], h2[32];
    vt_sha3_256(msg1, sizeof(msg1) - 1u, h1);
    vt_sha3_256(msg2, sizeof(msg2) - 1u, h2);
    assert(memcmp(h1, h2, 32u) != 0);

    /* 3. Build & verify valid VNVC certificate with proof text */
    const uint8_t proof[] = "v2.0.0;core=0-root;abi=4;page=16KB";
    size_t cert_len = vt_vnvc_build(
        msg1, sizeof(msg1) - 1u,
        VT_VC_STATUS_PROVED,
        proof, sizeof(proof) - 1u,
        &sk, g_cert, sizeof(g_cert)
    );
    assert(cert_len == VT_VNVC_HEADER_BYTES + (sizeof(proof) - 1u) + VT_SLH_SIG_BYTES);

    vt_vnvc_cert_t parsed;
    assert(vt_vnvc_verify(msg1, sizeof(msg1) - 1u, g_cert, cert_len, &pk, &parsed) == 1);
    assert(parsed.version == VT_VNVC_VERSION);
    assert(parsed.status == VT_VC_STATUS_PROVED);
    assert(parsed.proof_len == sizeof(proof) - 1u);

    /* 4. Fail-closed: tampered payload MUST fail */
    assert(vt_vnvc_verify(msg2, sizeof(msg2) - 1u, g_cert, cert_len, &pk, NULL) == 0);

    /* 5. Fail-closed: 1-bit signature flip MUST fail */
    g_cert[cert_len - 10u] ^= 0x01u;
    assert(vt_vnvc_verify(msg1, sizeof(msg1) - 1u, g_cert, cert_len, &pk, NULL) == 0);
    g_cert[cert_len - 10u] ^= 0x01u;

    /* 6. Fail-closed: wrong public key MUST fail */
    seed[0] ^= 0xffu;
    vt_slh_pk_t wrong_pk;
    vt_slh_sk_t wrong_sk;
    vt_slh_keygen(seed, &wrong_pk, &wrong_sk);
    assert(vt_vnvc_verify(msg1, sizeof(msg1) - 1u, g_cert, cert_len, &wrong_pk, NULL) == 0);

    /* 7. Fail-closed: corrupted VNVC magic MUST fail */
    g_cert[0] = 'X';
    assert(vt_vnvc_verify(msg1, sizeof(msg1) - 1u, g_cert, cert_len, &pk, NULL) == 0);

    printf("  [pq] SLH-DSA-SHAKE-128f + VNVC 48B cert (%zu B) verified & fail-closed tamper checks OK\n", cert_len);
    printf("[PASS] Post-Quantum OTA Verifier tests passed!\n");
    return 0;
}
