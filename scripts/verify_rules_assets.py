#!/usr/bin/env python3
"""Functional build/signature interoperability checks; uses the existing signer.
No key generation, no signature implementation, no private key in the tree.
"""
import argparse
import hashlib
import struct
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def verify(assets: Path, pq_tool: Path) -> None:
    wasm = (assets / "tactile_rules.wasm").read_bytes()
    capsule = (assets / "tactile_rules.wasm.vnm1").read_bytes()
    public_key = (assets / "tactile_rules.slhdsa.pub").read_text().strip()
    if len(public_key) != 64 or len(bytes.fromhex(public_key)) != 32:
        raise ValueError("SLH-DSA public key must be 32 bytes")
    magic, fmt, flags, version, length, digest = struct.unpack("<4sHHII32s", capsule[:48])
    if (magic, fmt, flags, version, length) != (b"VNM1", 1, 0, 220, len(wasm)):
        raise ValueError("VNM1 metadata must match the v220 bundled Wasm")
    if capsule[48:48 + length] != wasm or digest != hashlib.sha3_256(wasm).digest():
        raise ValueError("Capsule payload/hash differs from bundled Wasm")
    with tempfile.TemporaryDirectory() as directory:
        compiled = Path(directory) / "compiled.wasm"
        cert = Path(directory) / "rules.vnvc"
        subprocess.run(["python3", str(ROOT / "scripts/compile_vn_wasm.py"),
                        "--out", str(compiled), "--rules-version", "220"], cwd=ROOT, check=True)
        if compiled.read_bytes() != wasm:
            raise ValueError("Bundled Wasm is stale: rebuild/sign DSL with --rules-version 220")
        cert.write_bytes(capsule[48 + length:])
        subprocess.run([str(pq_tool.resolve()), "verify", public_key,
                        str((assets / "tactile_rules.wasm").resolve()), str(cert)], check=True)
    print(f"[assets] v220 Wasm={len(wasm)} B VNM1={len(capsule)} B DSL byte parity + signature verified; hard_failures=0 skipped=0")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, default=ROOT / "android/app/src/main/assets")
    parser.add_argument("--pq-tool", type=Path, default=ROOT / "native/bin/pq_sign_tool")
    args = parser.parse_args()
    verify(args.assets, args.pq_tool)


if __name__ == "__main__":
    main()
