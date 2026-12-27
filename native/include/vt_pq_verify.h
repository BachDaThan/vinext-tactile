#ifndef VT_PQ_VERIFY_H
#define VT_PQ_VERIFY_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* =========================================================================
 * ViNext Tactile v2.0 — Post-Quantum OTA Verifier (inherited from ViNext v11.0)
 * - FIPS 202 SHA3-256 & SHAKE256 (streaming sponge, 0 malloc, 0 div/idiv)
 * - FIPS 205 SLH-DSA-SHAKE-128f (n=16, h=66, d=22, h'=3, a=6, k=33, w=16, m=34)
 * - VNVC 48-byte binary certificate header + SLH-DSA signature (17,088 B)
 * Runs ONLY on-demand during OTA / plugin verification (never in touch hot path).
 * ========================================================================= */

#define VT_SLH_N          16u
#define VT_SLH_PK_BYTES   32u
#define VT_SLH_SK_BYTES   64u
#define VT_SLH_SIG_BYTES  17088u

#define VT_VNVC_MAGIC0    'V'
#define VT_VNVC_MAGIC1    'N'
#define VT_VNVC_MAGIC2    'V'
#define VT_VNVC_MAGIC3    'C'
#define VT_VNVC_VERSION   1u
#define VT_VNVC_HEADER_BYTES 48u
#define VT_VNVC_FLAG_PROOF   0x01u
#define VT_VNVC_MAX_PROOF    256u

#define VT_VC_STATUS_PROVED  1u
#define VT_VC_STATUS_GUARDED 2u

typedef struct vt_slh_pk {
    uint8_t raw[VT_SLH_PK_BYTES]; /* pk_seed[16] || pk_root[16] */
} vt_slh_pk_t;

typedef struct vt_slh_sk {
    uint8_t raw[VT_SLH_SK_BYTES]; /* sk_seed[16] || sk_prf[16] || pk_seed[16] || pk_root[16] */
} vt_slh_sk_t;

typedef struct vt_slh_sig {
    uint8_t raw[VT_SLH_SIG_BYTES];
} vt_slh_sig_t;

typedef struct vt_vnvc_cert {
    uint8_t  version;
    uint8_t  flags;
    uint8_t  status;
    uint8_t  reserved;
    uint32_t payload_len;
    uint8_t  payload_digest[32];
    uint32_t proof_len;
    uint8_t  proof[VT_VNVC_MAX_PROOF];
} vt_vnvc_cert_t;

void vt_sha3_256(const uint8_t *in, size_t len, uint8_t out[32]);
void vt_shake256(const uint8_t *in, size_t len, uint8_t *out, size_t out_len);

void vt_slh_keygen(const uint8_t seed[48], vt_slh_pk_t *pk, vt_slh_sk_t *sk);
int  vt_slh_sign(const vt_slh_sk_t *sk, const uint8_t *opt_rand,
                 const uint8_t *msg, size_t msg_len, vt_slh_sig_t *sig);
int  vt_slh_verify(const vt_slh_pk_t *pk, const uint8_t *msg, size_t msg_len,
                   const vt_slh_sig_t *sig);

/* Build a VNVC certificate + SLH-DSA-SHAKE-128f signature.
 * Returns total bytes written (48 + proof_len + 17088) or 0 on error. */
size_t vt_vnvc_build(const uint8_t *payload, size_t payload_len,
                     uint8_t status, const uint8_t *proof, size_t proof_len,
                     const vt_slh_sk_t *sk, uint8_t *out, size_t cap);

/* Fail-closed verification of payload against a VNVC certificate & pinned SLH-DSA pk.
 * Returns 1 iff header, payload SHA3-256 digest, and SLH-DSA signature all match. */
int vt_vnvc_verify(const uint8_t *payload, size_t payload_len,
                   const uint8_t *cert_bytes, size_t cert_len,
                   const vt_slh_pk_t *pk, vt_vnvc_cert_t *out_cert);

#ifdef __cplusplus
}
#endif

#endif /* VT_PQ_VERIFY_H */
