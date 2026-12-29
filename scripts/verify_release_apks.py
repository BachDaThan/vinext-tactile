#!/usr/bin/env python3
"""Verify built artifacts, not just source manifests. Requires SDK build-tools 36."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID = "http://schemas.android.com/apk/res/android:"
BRIDGE = "com.vinext.tactile.permission.SUBSTRATE_BRIDGE"
VERSION_CODE = 6
VERSION_NAME = "2.2.0"
PACKAGES = {"Core": "com.vinext.tactile", "GuardPlugin": "com.vinext.tactile.plugin"}


def run(tool, *args):
    return subprocess.run([str(tool), *map(str, args)], check=True, text=True, capture_output=True).stdout


def xmltree(text):
    """Read aapt2's indented elements/attributes; never confuse IDs with values."""
    container = ET.Element("dump")
    stack = [(-1, container)]
    for line in text.splitlines():
        element = re.match(r"^(\s*)E: ([^\s(]+)(?:\s|$)", line)
        if element:
            indent = len(element.group(1))
            while stack[-1][0] >= indent:
                stack.pop()
            stack.append((indent, ET.SubElement(stack[-1][1], element.group(2))))
            continue
        attribute = re.fullmatch(r"\s*A: ([^\s(=]+)(?:\(0x[0-9a-fA-F]+\))?=(.*)", line)
        if attribute:
            name, value = attribute.groups()
            if len(stack) == 1 or name in stack[-1][1].attrib:
                raise ValueError("aapt2 xmltree has an unscoped or duplicate attribute")
            stack[-1][1].set(name, value.strip())
    if len(container) != 1:
        raise ValueError("aapt2 xmltree must contain exactly one root element")
    return container[0]


def string_value(raw):
    """The compiled string is authoritative, not the optional Raw annotation."""
    try:
        value, end = json.JSONDecoder().raw_decode(raw)
    except (ValueError, TypeError) as error:
        raise ValueError(f"Expected aapt2 string, got {raw!r}") from error
    if not isinstance(value, str) or not re.fullmatch(r"\s*(?:\(Raw: .*\))?", raw[end:]):
        raise ValueError(f"Expected aapt2 string, got {raw!r}")
    return value


def integer_value(raw):
    # aapt2 PrettyPrint uses decimal for TYPE_INT_DEC, hex for TYPE_INT_HEX.
    parsed = re.fullmatch(r'(0x[0-9a-fA-F]+|[0-9]+)(?: \(Raw: ".*"\))?', raw)
    if parsed is None:
        raise ValueError(f"Expected aapt2 integer, got {raw!r}")
    value = parsed.group(1)
    return int(value, 16 if value.startswith("0x") else 10)


def verify_manifest(label, dump):
    manifest = xmltree(dump)
    if manifest.tag != "manifest":
        raise ValueError(f"{label}: no compiled manifest root")
    package = string_value(manifest.get("package", ""))
    code = integer_value(manifest.get(ANDROID + "versionCode", ""))
    name = string_value(manifest.get(ANDROID + "versionName", ""))
    if package != PACKAGES[label] or code != VERSION_CODE or name != VERSION_NAME:
        raise ValueError(f"{label}: wrong package/versionCode/versionName: "
                         f"package={package!r} versionCode={code} versionName={name!r}; "
                         f"expected {PACKAGES[label]!r}/{VERSION_CODE}/{VERSION_NAME!r}")
    declarations = [node for node in manifest.findall("permission")
                    if string_value(node.get(ANDROID + "name", "")) == BRIDGE]
    uses_bridge = any(string_value(node.get(ANDROID + "name", "")) == BRIDGE
                      for node in manifest.findall("uses-permission"))
    if len(declarations) != 1 or not uses_bridge or integer_value(
            declarations[0].get(ANDROID + "protectionLevel", "")) != 2:
        raise ValueError(f"{label}: missing signature IPC bridge")
    if label == "Core" and "BIND_ACCESSIBILITY_SERVICE" in dump:
        raise ValueError("Core declares Accessibility binding")
    if label == "GuardPlugin" and "android.permission.INTERNET" in dump:
        raise ValueError("Plugin declares INTERNET")
    return dict(package=package, versionCode=code, versionName=name)


def verify_window_content(configs):
    services = [node for node in map(xmltree, configs) if node.tag == "accessibility-service"]
    # TYPE_INT_BOOLEAN is printed as false, not necessarily as numeric 0x0.
    # Every compiled accessibility config must explicitly prohibit retrieval.
    if not services or any(not re.fullmatch(r'false(?: \(Raw: ".*"\))?',
                                           node.get(ANDROID + "canRetrieveWindowContent", ""))
                           for node in services):
        raise ValueError("Plugin must retain canRetrieveWindowContent=false in compiled resources")


def save_dump(directory, name, text):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / name).write_text(text)
    if os.environ.get("GITHUB_ACTIONS"):
        from annotate_ci_failure import escape
        evidence = [line.strip() for line in text.splitlines()
                    if any(key in line for key in ("versionCode", "versionName", "protectionLevel",
                                                  "canRetrieveWindowContent"))]
        if evidence:
            print("::notice::" + escape(f"aapt2 {name}:\n" + "\n".join(evidence)[:6000]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=ROOT / "ViNext-Tactile-Core-release.apk")
    parser.add_argument("--plugin", type=Path, default=ROOT / "ViNext-Tactile-GuardPlugin-release.apk")
    parser.add_argument("--build-tools", type=Path,
                        default=Path(os.environ.get("ANDROID_HOME", "")) / "build-tools/36.0.0")
    parser.add_argument("--report-dir", type=Path, default=ROOT / "build/reports/release-apk-audit")
    args = parser.parse_args()
    aapt = args.build_tools / "aapt2"
    signer = args.build_tools / "apksigner"
    align = args.build_tools / "zipalign"
    certs = []
    artifacts = []
    for label, apk in (("Core", args.core), ("GuardPlugin", args.plugin)):
        manifest = run(aapt, "dump", "xmltree", apk, "--file", "AndroidManifest.xml")
        save_dump(args.report_dir, f"{label}-manifest.txt", manifest)
        metadata = verify_manifest(label, manifest)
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
                configs = []
                for name in names:
                    if name.startswith("res/") and name.endswith(".xml"):
                        config = run(aapt, "dump", "xmltree", apk, "--file", name)
                        save_dump(args.report_dir, "GuardPlugin-" + name.replace("/", "_") + ".txt", config)
                        configs.append(config)
                verify_window_content(configs)
        signed = run(signer, "verify", "--verbose", "--print-certs", apk)
        certificate = re.search(r'Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]+)', signed)
        if not certificate:
            raise ValueError(f"{label}: no verified signing certificate")
        certs.append(certificate.group(1).lower())
        run(align, "-c", "-P", "16", "4", apk)
        artifacts.append(dict(artifact=apk.name, size_bytes=apk.stat().st_size, **metadata,
                              sha256=hashlib.sha256(apk.read_bytes()).hexdigest()))
    if certs[0] != certs[1]:
        raise ValueError("Core and Plugin signing certificates differ")
    result = dict(artifacts=artifacts, certificate_sha256=certs[0], hard_failures=0, skipped=0)
    report = json.dumps(result, indent=2) + "\n"
    (args.report_dir / "result.json").write_text(report)
    print(report, end="")
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice::APK audit passed: " + ", ".join(
              f"{item['artifact']}={item['size_bytes']} B/versionCode={item['versionCode']}/versionName={item['versionName']}"
              for item in artifacts) +
              "; same signing cert; Core=4 ABI/no A11y; Plugin=no INTERNET/no native/window content=false; byte-identical v220 assets; hard_failures=0 skipped=0")


if __name__ == "__main__":
    main()
