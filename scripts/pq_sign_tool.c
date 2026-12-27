#include "vt_pq_verify.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* Host CI tool to sign release APKs with FIPS 205 SLH-DSA-SHAKE-128f (VNVC format).
 * Usage:
 *   pq_sign_tool sign   <seed_hex_96> <payload_file> <proof_str> <out_cert_file> <out_pk_hex_file>
 *   pq_sign_tool verify <pk_hex_64>   <payload_file> <cert_file>
 */
static int hex_nibble(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static int parse_hex(const char *hex, uint8_t *out, size_t nbytes) {
    if (strlen(hex) != nbytes * 2u) return -1;
    for (size_t i = 0; i < nbytes; ++i) {
        int hi = hex_nibble(hex[i * 2u]);
        int lo = hex_nibble(hex[i * 2u + 1u]);
        if (hi < 0 || lo < 0) return -1;
        out[i] = (uint8_t)((hi << 4) | lo);
    }
    return 0;
}

static uint8_t *read_entire_file(const char *path, size_t *out_len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long sz = ftell(f);
    if (sz < 0) { fclose(f); return NULL; }
    fseek(f, 0, SEEK_SET);
    uint8_t *buf = (uint8_t *)malloc((size_t)(sz > 0 ? sz : 1));
    if (!buf) { fclose(f); return NULL; }
    size_t got = (sz > 0) ? fread(buf, 1u, (size_t)sz, f) : 0u;
    fclose(f);
    if ((long)got != sz) { free(buf); return NULL; }
    *out_len = got;
    return buf;
}

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "sign") == 0 && argc == 7) {
        uint8_t seed[48];
        if (parse_hex(argv[2], seed, 48u) != 0) {
            fprintf(stderr, "ERROR: seed hex must be 96 hex chars (48 bytes)\n");
            return 2;
        }
        size_t payload_len = 0u;
        uint8_t *payload = read_entire_file(argv[3], &payload_len);
        if (!payload) {
            fprintf(stderr, "ERROR: failed to read payload %s\n", argv[3]);
            return 3;
        }
        vt_slh_pk_t pk;
        vt_slh_sk_t sk;
        vt_slh_keygen(seed, &pk, &sk);

        const uint8_t *proof = (const uint8_t *)argv[4];
        size_t proof_len = strlen(argv[4]);
        static uint8_t cert[VT_VNVC_HEADER_BYTES + VT_VNVC_MAX_PROOF + VT_SLH_SIG_BYTES];
        size_t cert_len = vt_vnvc_build(
            payload, payload_len, VT_VC_STATUS_PROVED, proof, proof_len, &sk, cert, sizeof(cert)
        );
        free(payload);
        if (cert_len == 0u) {
            fprintf(stderr, "ERROR: vt_vnvc_build failed\n");
            return 4;
        }

        FILE *cf = fopen(argv[5], "wb");
        if (!cf || fwrite(cert, 1u, cert_len, cf) != cert_len) {
            if (cf) fclose(cf);
            fprintf(stderr, "ERROR: failed to write cert %s\n", argv[5]);
            return 5;
        }
        fclose(cf);

        FILE *pf = fopen(argv[6], "w");
        if (!pf) {
            fprintf(stderr, "ERROR: failed to write pk %s\n", argv[6]);
            return 6;
        }
        for (size_t i = 0; i < VT_SLH_PK_BYTES; ++i) fprintf(pf, "%02x", pk.raw[i]);
        fprintf(pf, "\n");
        fclose(pf);
        printf("OK: signed %s -> %s (%zu B)\n", argv[3], argv[5], cert_len);
        return 0;
    }

    if (argc >= 2 && strcmp(argv[1], "verify") == 0 && argc == 5) {
        vt_slh_pk_t pk;
        if (parse_hex(argv[2], pk.raw, VT_SLH_PK_BYTES) != 0) {
            fprintf(stderr, "ERROR: pk hex must be 64 hex chars (32 bytes)\n");
            return 2;
        }
        size_t payload_len = 0u, cert_len = 0u;
        uint8_t *payload = read_entire_file(argv[3], &payload_len);
        uint8_t *cert = read_entire_file(argv[4], &cert_len);
        if (!payload || !cert) {
            free(payload); free(cert);
            fprintf(stderr, "ERROR: failed to read payload or cert\n");
            return 3;
        }
        int ok = vt_vnvc_verify(payload, payload_len, cert, cert_len, &pk, NULL);
        free(payload); free(cert);
        if (!ok) {
            fprintf(stderr, "FAIL: VNVC SLH-DSA signature verification failed!\n");
            return 1;
        }
        printf("OK: VNVC SLH-DSA verified %s (%zu B)\n", argv[3], payload_len);
        return 0;
    }

    fprintf(stderr, "Usage:\n  %s sign <seed_hex_96> <payload> <proof> <out_cert> <out_pk_hex>\n  %s verify <pk_hex_64> <payload> <cert>\n", argv[0], argv[0]);
    return 2;
}
