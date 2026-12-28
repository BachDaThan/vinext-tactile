#!/usr/bin/env python3
"""Verify built artifacts, not just source manifests. Requires SDK build-tools 36."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run(tool, *args):
    return subprocess.run([str(tool), *map(str, args)], check=True, text=True, capture_output=True).stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=ROOT / "ViNext-Tactile-Core-release.apk")
    parser.add_argument("--plugin", type=Path, default=ROOT / "ViNext-Tactile-GuardPlugin-release.apk")
    parser.add_argument("--build-tools", type=Path,
                        default=Path(os.environ.get("ANDROID_HOME", "")) / "build-tools/36.0.0")
    args = parser.parse_args()
    aapt = args.build_tools / "aapt2"
    signer = args.build_tools / "apksigner"
    align = args.build_tools / "zipalign"
    certs = []
    artifacts = []
    for label, apk in (("Core", args.core), ("GuardPlugin", args.plugin)):
        manifest = run(aapt, "dump", "xmltree", apk, "--file", "AndroidManifest.xml")
        if not re.search(r'versionCode.*0x0*6\b', manifest) or '"2.2.0"' not in manifest:
            raise ValueError(f"{label}: wrong versionCode/versionName")
        if "com.vinext.tactile.permission.SUBSTRATE_BRIDGE" not in manifest or not re.search(r'protectionLevel.*0x0*2\b', manifest):
            raise ValueError(f"{label}: missing signature IPC bridge")
        if label == "Core" and "BIND_ACCESSIBILITY_SERVICE" in manifest:
            raise ValueError("Core declares Accessibility binding")
        if label == "GuardPlugin" and "android.permission.INTERNET" in manifest:
            raise ValueError("Plugin declares INTERNET")
        with zipfile.ZipFile(apk) as archive:
            names = archive.namelist()
            if label == "Core":
                for abi in ("arm64-v8a", "armeabi-v7a", "x86_64", "x86"):
                    if f"lib/{abi}/libvinext_tactile.so" not in names:
                        raise ValueError(f"Missing {abi}")
                for asset in ("tactile_rules.wasm", "tactile_rules.wasm.vnm1", "tactile_rules.slhdsa.pub"):
                    if archive.read(f"assets/{asset}") != (ROOT / "android/app/src/main/assets" / asset).read_bytes():
                        raise ValueError(f"APK bundled a different {asset} than the released capsule")
            else:
                if apk.stat().st_size >= 300_000 or any(name.endswith(".so") for name in names):
                    raise ValueError("Plugin must be <300000 B with no native .so")
                configs = [run(aapt, "dump", "xmltree", apk, "--file", name)
                           for name in names if name.startswith("res/") and name.endswith(".xml")]
                if not any(re.search(r'canRetrieveWindowContent.*0x0\b', config) for config in configs):
                    raise ValueError("Plugin must retain canRetrieveWindowContent=false in compiled resources")
        signed = run(signer, "verify", "--verbose", "--print-certs", apk)
        certificate = re.search(r'Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]+)', signed)
        if not certificate:
            raise ValueError(f"{label}: no verified signing certificate")
        certs.append(certificate.group(1).lower())
        run(align, "-c", "-P", "16", "4", apk)
        artifacts.append(dict(artifact=apk.name, size_bytes=apk.stat().st_size,
                              sha256=hashlib.sha256(apk.read_bytes()).hexdigest()))
    if certs[0] != certs[1]:
        raise ValueError("Core and Plugin signing certificates differ")
    print(json.dumps(dict(artifacts=artifacts, certificate_sha256=certs[0], hard_failures=0, skipped=0), indent=2))
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice::APK audit passed: " + ", ".join(f"{item['artifact']}={item['size_bytes']} B" for item in artifacts) +
              "; same signing cert; Core=4 ABI/no A11y; Plugin=no INTERNET/no native/window content=false; byte-identical v220 assets; hard_failures=0 skipped=0")


if __name__ == "__main__":
    main()
