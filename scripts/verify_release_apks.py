#!/usr/bin/env python3
"""Audit the real standalone Core release APK. Legacy Plugin audit is explicit opt-in."""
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
VERSION_CODE = 7
VERSION_NAME = "2.3.0"
PACKAGES = {"Core": "com.vinext.tactile", "GuardPlugin": "com.vinext.tactile.plugin"}
VERSIONS = {"Core": (VERSION_CODE, VERSION_NAME), "GuardPlugin": (6, "2.2.0")}
CORE_PERMISSIONS = {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"}


def run(tool, *args):
    return subprocess.run([str(tool), *map(str, args)], check=True, text=True, capture_output=True).stdout


def xmltree(text):
    """Parse aapt2's indented attributes without confusing resource IDs and values."""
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
        characters = re.fullmatch(r"(\s*)(C|T): (.*)", line)
        if characters:
            if len(stack) == 1 or len(characters.group(1)) <= stack[-1][0]:
                raise ValueError("aapt2 xmltree has unscoped character data")
            node = stack[-1][1]
            raw_text = characters.group(3).strip()
            if characters.group(2) == "C":
                value = string_value(raw_text)  # Legacy aapt quoted character data.
            else:
                # Current aapt2 Debug::XmlPrinter emits T: 'normalized text'.
                if not (raw_text.startswith("'") and raw_text.endswith("'") and len(raw_text) >= 2):
                    raise ValueError("Expected single-quoted aapt2 text")
                value = raw_text[1:-1]
            node.text = (node.text or "") + value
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
    try:
        value, end = json.JSONDecoder().raw_decode(raw)
    except (ValueError, TypeError) as error:
        raise ValueError(f"Expected aapt2 string, got {raw!r}") from error
    if not isinstance(value, str) or not re.fullmatch(r"\s*(?:\(Raw: .*\))?", raw[end:]):
        raise ValueError(f"Expected aapt2 string, got {raw!r}")
    return value


def integer_value(raw):
    parsed = re.fullmatch(r'(0x[0-9a-fA-F]+|[0-9]+)(?: \(Raw: ".*"\))?', raw)
    if parsed is None:
        raise ValueError(f"Expected aapt2 integer, got {raw!r}")
    value = parsed.group(1)
    return int(value, 16 if value.startswith("0x") else 10)


def boolean_value(raw):
    # NSC attributes have no android resource ID and can remain typed strings.
    if raw.startswith('"'):
        value = string_value(raw)
        if value not in {"true", "false"}:
            raise ValueError(f"Expected boolean string, got {value!r}")
        return value == "true"
    parsed = re.fullmatch(r'(true|false)(?: \(Raw: ".*"\))?', raw)
    if parsed is None:
        raise ValueError(f"Expected aapt2 boolean, got {raw!r}")
    return parsed.group(1) == "true"


def verify_manifest(label, dump):
    manifest = xmltree(dump)
    if manifest.tag != "manifest":
        raise ValueError(f"{label}: no compiled manifest root")
    package = string_value(manifest.get("package", ""))
    code = integer_value(manifest.get(ANDROID + "versionCode", ""))
    name = string_value(manifest.get(ANDROID + "versionName", ""))
    if package != PACKAGES[label] or (code, name) != VERSIONS[label]:
        raise ValueError(f"{label}: wrong package/version: {package!r}/{code}/{name!r}; "
                         f"expected {PACKAGES[label]!r}/{VERSIONS[label]}")
    permissions = {string_value(node.get(ANDROID + "name", "")) for node in manifest
                   if node.tag.startswith("uses-permission")}
    if label == "Core":
        sdk = manifest.findall("uses-sdk")
        if len(sdk) != 1 or integer_value(sdk[0].get(ANDROID + "minSdkVersion", "")) != 26 or integer_value(
                sdk[0].get(ANDROID + "targetSdkVersion", "")) != 36:
            raise ValueError("Core must retain minSdk26/targetSdk36")
        if permissions != CORE_PERMISSIONS or manifest.findall("permission"):
            raise ValueError("Core must have only INTERNET + ACCESS_NETWORK_STATE and no bridge declaration")
        applications = manifest.findall("application")
        if len(applications) != 1:
            raise ValueError("Core must have one application")
        app = applications[0]
        if string_value(app.get(ANDROID + "name", '"android.app.Application"')) != "android.app.Application":
            raise ValueError("Core must use the standard Application without startup hooks")
        if boolean_value(app.get(ANDROID + "debuggable", "false")) or boolean_value(app.get(ANDROID + "testOnly", "false")):
            raise ValueError("Release Core must not be debuggable or test-only")
        if any(app.findall(tag) for tag in ("service", "receiver", "provider", "activity-alias")):
            raise ValueError("Core contains a background/aliased component")
        if boolean_value(app.get(ANDROID + "allowBackup", "")):
            raise ValueError("Automatic backup must be disabled")
        if boolean_value(app.get(ANDROID + "usesCleartextTraffic", "")):
            raise ValueError("Global cleartext must be disabled; use the one scoped NSC exception")
        if not re.fullmatch(r"@0x[0-9a-fA-F]+", app.get(ANDROID + "networkSecurityConfig", "")):
            raise ValueError("Core must reference a compiled network security configuration")
        activities = {}
        for activity in app.findall("activity"):
            activity_name = string_value(activity.get(ANDROID + "name", ""))
            if activity_name.startswith("."):
                activity_name = package + activity_name
            if activity_name in activities:
                raise ValueError("Duplicate activity")
            activities[activity_name] = activity
            if not boolean_value(activity.get(ANDROID + "exported", "")):
                raise ValueError("Launcher and pinned-shortcut gate must be exported explicitly")
        if set(activities) != {package + ".ui.MainActivity", package + ".ui.VpnGateActivity"}:
            raise ValueError("Core must contain only MainActivity and VpnGateActivity")
        gate = activities[package + ".ui.VpnGateActivity"]
        if not boolean_value(gate.get(ANDROID + "excludeFromRecents", "")):
            raise ValueError("Gate must not leave an approval-like recent task")
        filters = activities[package + ".ui.MainActivity"].findall("intent-filter")
        if len(filters) != 1 or gate.findall("intent-filter") or set(n.tag for n in filters[0]) != {"action", "category"}:
            raise ValueError("Only MainActivity should have the one launcher filter; shortcuts use explicit Gate intents")
        for tag, expected in (("action", "android.intent.action.MAIN"), ("category", "android.intent.category.LAUNCHER")):
            if [string_value(n.get(ANDROID + "name", "")) for n in filters[0].findall(tag)] != [expected]:
                raise ValueError("MainActivity launcher filter is not exact")
        queries = manifest.findall("queries")
        if len(queries) != 1 or queries[0].findall("provider"):
            raise ValueError("Core must retain scoped launcher/browser visibility")
        actions = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].iter("action")}
        schemes = {string_value(n.get(ANDROID + "scheme", "")) for n in queries[0].iter("data")}
        if actions != {"android.intent.action.MAIN", "android.intent.action.VIEW"} or schemes != {"https"}:
            raise ValueError("Wrong package visibility queries")
        packages = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].findall("package")}
        if packages != {"ch.protonvpn.android"}:
            raise ValueError("Only the explicit Proton helper package should be queried")
        categories = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].iter("category")}
        if categories != {"android.intent.category.LAUNCHER", "android.intent.category.BROWSABLE"}:
            raise ValueError("Launcher/browser queries must be scoped by category")
    else:
        declarations = [node for node in manifest.findall("permission")
                        if string_value(node.get(ANDROID + "name", "")) == BRIDGE]
        if len(declarations) != 1 or BRIDGE not in permissions or integer_value(
                declarations[0].get(ANDROID + "protectionLevel", "")) != 2:
            raise ValueError("Archived Plugin must preserve its signature-level bridge permission")
        if "android.permission.INTERNET" in permissions:
            raise ValueError("Archived Plugin declares INTERNET")
    if label == "Core" and "BIND_ACCESSIBILITY_SERVICE" in dump:
        raise ValueError("Core declares Accessibility binding")
    return dict(package=package, versionCode=code, versionName=name)


def verify_window_content(configs):
    services = [node for node in map(xmltree, configs) if node.tag == "accessibility-service"]
    if not services or any(boolean_value(node.get(ANDROID + "canRetrieveWindowContent", "")) for node in services):
        raise ValueError("Archived Plugin must retain canRetrieveWindowContent=false")


def verify_network_security(configs):
    configs = [node for node in map(xmltree, configs) if node.tag == "network-security-config"]
    if len(configs) != 1:
        raise ValueError("Core must have exactly one compiled network-security-config")
    root = configs[0]
    if sorted(n.tag for n in root) != ["base-config", "domain-config"]:
        raise ValueError("Unexpected network security override")
    base = root.find("base-config")
    domain = root.find("domain-config")
    if boolean_value(base.get("cleartextTrafficPermitted", "")) or len(base):
        raise ValueError("Default transport must be TLS-only with normal trust anchors")
    if not boolean_value(domain.get("cleartextTrafficPermitted", "")) or [n.tag for n in domain] != ["domain"]:
        raise ValueError("Only ip-api.com may use cleartext")
    host = domain[0]
    # aapt2 character data belongs to this exact domain element, not a sibling.
    if boolean_value(host.get("includeSubdomains", "")) or host.text != "ip-api.com":
        raise ValueError("Cleartext exception must be exactly ip-api.com, no subdomains")


def save_dump(directory, name, text):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / name).write_text(text)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=ROOT / "ViNext-Tactile-Core-release.apk")
    parser.add_argument("--legacy-plugin", type=Path, help="Optional archived v2.2.0 APK; never required by Core")
    parser.add_argument("--build-tools", type=Path,
                        default=Path(os.environ.get("ANDROID_HOME", "")) / "build-tools/36.0.0")
    parser.add_argument("--report-dir", type=Path, default=ROOT / "build/reports/release-apk-audit")
    args = parser.parse_args()
    aapt, signer, align = (args.build_tools / name for name in ("aapt2", "apksigner", "zipalign"))
    certs, artifacts = [], []
    inputs = [("Core", args.core)] + ([("GuardPlugin", args.legacy_plugin)] if args.legacy_plugin else [])
    for label, apk in inputs:
        manifest = run(aapt, "dump", "xmltree", apk, "--file", "AndroidManifest.xml")
        save_dump(args.report_dir, f"{label}-manifest.txt", manifest)
        metadata = verify_manifest(label, manifest)
        with zipfile.ZipFile(apk) as archive:
            names = archive.namelist()
            if label == "Core":
                for abi in ("arm64-v8a", "armeabi-v7a", "x86_64", "x86"):
                    if f"lib/{abi}/libvinext_tactile.so" not in names:
                        raise ValueError(f"Missing retained legacy library for {abi}")
                for asset in ("tactile_rules.wasm", "tactile_rules.wasm.vnm1", "tactile_rules.slhdsa.pub"):
                    if archive.read(f"assets/{asset}") != (ROOT / "android/app/src/main/assets" / asset).read_bytes():
                        raise ValueError(f"APK bundled a different legacy {asset}")
            elif apk.stat().st_size >= 300_000 or any(name.endswith(".so") for name in names):
                raise ValueError("Archived Plugin must be <300000 B with no native .so")
            configs = []
            for name in names:
                if name.startswith("res/") and name.endswith(".xml"):
                    config = run(aapt, "dump", "xmltree", apk, "--file", name)
                    save_dump(args.report_dir, label + "-" + name.replace("/", "_") + ".txt", config)
                    configs.append(config)
            if label == "Core":
                verify_network_security(configs)
            else:
                verify_window_content(configs)
        signed = run(signer, "verify", "--verbose", "--print-certs", apk)
        certificate = re.search(r'Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]{64})', signed)
        if not certificate:
            raise ValueError(f"{label}: no verified signing certificate")
        certs.append(certificate.group(1).lower())
        run(align, "-c", "-P", "16", "4", apk)
        artifacts.append(dict(artifact=apk.name, size_bytes=apk.stat().st_size, **metadata,
                              sha256=hashlib.sha256(apk.read_bytes()).hexdigest()))
    if len(set(certs)) != 1:
        raise ValueError("Optional archived Plugin and Core certificates differ")
    result = dict(artifacts=artifacts, certificate_sha256=certs[0], standalone_core=True,
                  legacy_plugin_audited=bool(args.legacy_plugin), hard_failures=0, skipped=0)
    report = json.dumps(result, indent=2) + "\n"
    (args.report_dir / "result.json").write_text(report)
    print(report, end="")
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice::Real standalone Core APK audit passed: " + ", ".join(
            f"{a['artifact']}={a['size_bytes']} B/{a['versionName']}/vc{a['versionCode']}" for a in artifacts) +
            "; no background components/bridge/A11y/broad visibility; scoped HTTP; legacy assets/4ABI/alignment verified; hard_failures=0 skipped=0")


if __name__ == "__main__":
    main()
