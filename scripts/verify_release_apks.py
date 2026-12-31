#!/usr/bin/env python3
"""Audit real integrated Tactile + optional GuardPlugin APKs and the independent VPN entries."""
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
VERSION_CODE = 8
VERSION_NAME = "2.3.1"
PACKAGES = {"Core": "com.vinext.tactile", "GuardPlugin": "com.vinext.tactile.plugin"}
VERSIONS = {label: (VERSION_CODE, VERSION_NAME) for label in PACKAGES}
CORE_PERMISSIONS = {
    BRIDGE, "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS",
    "android.permission.WAKE_LOCK", "android.permission.VIBRATE", "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_WIFI_STATE", "android.permission.PACKAGE_USAGE_STATS",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
}
CORE_ACTIVITIES = {".ui.MainActivity": True, ".ui.MultiTouchProbeActivity": False,
                   ".ui.VpnLauncherActivity": True, ".ui.VpnGateActivity": True}
CORE_SERVICES = {".service.TactileOverlayService", ".service.DischargeTileService"}
HELPER_PACKAGES = {"ch.protonvpn.android", "com.vinext.tactile.plugin", "moe.shizuku.privileged.api"}


def full_name(package, name):
    return package + name if name.startswith(".") else name


def signature_bridge(manifest, permissions):
    declarations = manifest.findall("permission")
    if len(declarations) != 1 or BRIDGE not in permissions or string_value(
            declarations[0].get(ANDROID + "name", "")) != BRIDGE or integer_value(
            declarations[0].get(ANDROID + "protectionLevel", "")) != 2:
        raise ValueError("Exactly the signature-protected SUBSTRATE_BRIDGE declaration is required")


def exact_filter(component, action, category=None):
    filters = component.findall("intent-filter")
    if len(filters) != 1 or [string_value(n.get(ANDROID + "name", "")) for n in filters[0].findall("action")] != [action]:
        raise ValueError("Component intent filter action is not exact")
    wanted = [] if category is None else [category]
    if [string_value(n.get(ANDROID + "name", "")) for n in filters[0].findall("category")] != wanted or len(filters[0]) != 1 + len(wanted):
        raise ValueError("Component intent filter categories are not exact")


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
    version_name = string_value(manifest.get(ANDROID + "versionName", ""))
    if package != PACKAGES[label] or (code, version_name) != VERSIONS[label]:
        raise ValueError(f"{label}: wrong package/version: {package!r}/{code}/{version_name!r}; "
                         f"expected {PACKAGES[label]!r}/{VERSIONS[label]}")
    permissions = {string_value(node.get(ANDROID + "name", "")) for node in manifest
                   if node.tag.startswith("uses-permission")}
    if label == "Core":
        sdk = manifest.findall("uses-sdk")
        if len(sdk) != 1 or integer_value(sdk[0].get(ANDROID + "minSdkVersion", "")) != 26 or integer_value(
                sdk[0].get(ANDROID + "targetSdkVersion", "")) != 36:
            raise ValueError("Core must retain minSdk26/targetSdk36")
        if permissions != CORE_PERMISSIONS:
            raise ValueError("Core permission set differs from the explicit Tactile + VPN contract")
        signature_bridge(manifest, permissions)
        applications = manifest.findall("application")
        if len(applications) != 1:
            raise ValueError("Core must have one application")
        app = applications[0]
        if full_name(package, string_value(app.get(ANDROID + "name", ""))) != package + ".ViNextTactileApp":
            raise ValueError("Core must use its lazy Tactile Application")
        if boolean_value(app.get(ANDROID + "debuggable", "false")) or boolean_value(app.get(ANDROID + "testOnly", "false")):
            raise ValueError("Release Core must not be debuggable or test-only")
        if app.findall("provider") or app.findall("activity-alias"):
            raise ValueError("Unexpected startup provider or activity alias")
        if boolean_value(app.get(ANDROID + "allowBackup", "")):
            raise ValueError("Automatic backup must be disabled")
        if boolean_value(app.get(ANDROID + "usesCleartextTraffic", "")):
            raise ValueError("Global cleartext must remain disabled")
        if not re.fullmatch(r"@0x[0-9a-fA-F]+", app.get(ANDROID + "networkSecurityConfig", "")):
            raise ValueError("Missing scoped network security configuration")
        activities = {}
        for activity in app.findall("activity"):
            key = full_name(package, string_value(activity.get(ANDROID + "name", "")))
            if key in activities:
                raise ValueError("Duplicate activity")
            activities[key] = activity
        if set(activities) != {package + name for name in CORE_ACTIVITIES}:
            raise ValueError("Original Tactile + independent VPN activities must all be present")
        for name, exported in CORE_ACTIVITIES.items():
            activity = activities[package + name]
            if boolean_value(activity.get(ANDROID + "exported", "")) != exported:
                raise ValueError("Wrong activity export boundary")
            if name != ".ui.MainActivity" and activity.findall("intent-filter"):
                raise ValueError("Only original MainActivity may own the launcher filter")
        main = activities[package + ".ui.MainActivity"]
        exact_filter(main, "android.intent.action.MAIN", "android.intent.category.LAUNCHER")
        metadata = [n for n in main.findall("meta-data") if string_value(n.get(ANDROID + "name", "")) == "android.app.shortcuts"]
        if len(metadata) != 1 or not re.fullmatch(r"@0x[0-9a-fA-F]+", metadata[0].get(ANDROID + "resource", "")):
            raise ValueError("Missing direct VPN app-icon shortcut resource")
        gate = activities[package + ".ui.VpnGateActivity"]
        if not boolean_value(gate.get(ANDROID + "excludeFromRecents", "")):
            raise ValueError("Gate must not leave an approval-like recent task")
        services = {full_name(package, string_value(n.get(ANDROID + "name", ""))): n for n in app.findall("service")}
        if len(services) != len(app.findall("service")) or set(services) != {package + name for name in CORE_SERVICES}:
            raise ValueError("Only the original Tactile/Quick Settings services are allowed")
        runtime = services[package + ".service.TactileOverlayService"]
        if boolean_value(runtime.get(ANDROID + "exported", "")) or integer_value(runtime.get(ANDROID + "foregroundServiceType", "")) != 0x40000000:
            raise ValueError("Tactile runtime must be private specialUse foreground service")
        properties = runtime.findall("property")
        if len(properties) != 1 or string_value(properties[0].get(ANDROID + "name", "")) != "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" or string_value(properties[0].get(ANDROID + "value", "")) != "tactile_touch_shield_and_afk_guard":
            raise ValueError("Missing exact Tactile specialUse explanation")
        tile = services[package + ".service.DischargeTileService"]
        if not boolean_value(tile.get(ANDROID + "exported", "")) or string_value(tile.get(ANDROID + "permission", "")) != "android.permission.BIND_QUICK_SETTINGS_TILE":
            raise ValueError("Quick Settings service must retain system binding protection")
        exact_filter(tile, "android.service.quicksettings.action.QS_TILE")
        receivers = app.findall("receiver")
        if len(receivers) != 1 or full_name(package, string_value(receivers[0].get(ANDROID + "name", ""))) != package + ".service.EmergencyChordReceiver" or string_value(receivers[0].get(ANDROID + "permission", "")) != BRIDGE or not boolean_value(receivers[0].get(ANDROID + "exported", "")):
            raise ValueError("Emergency receiver must retain its signature permission")
        exact_filter(receivers[0], "com.vinext.tactile.action.EMERGENCY_CHORD")
        queries = manifest.findall("queries")
        if len(queries) != 1 or queries[0].findall("provider"):
            raise ValueError("Core must retain scoped launcher/browser visibility")
        actions = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].iter("action")}
        schemes = {string_value(n.get(ANDROID + "scheme", "")) for n in queries[0].iter("data")}
        packages = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].findall("package")}
        categories = {string_value(n.get(ANDROID + "name", "")) for n in queries[0].iter("category")}
        if actions != {"android.intent.action.MAIN", "android.intent.action.VIEW"} or schemes != {"https"} or packages != HELPER_PACKAGES or categories != {"android.intent.category.LAUNCHER", "android.intent.category.BROWSABLE"}:
            raise ValueError("Unexpected/missing scoped app/browser/optional-helper queries")
    else:
        signature_bridge(manifest, permissions)
        if permissions != {BRIDGE}:
            raise ValueError("GuardPlugin may request only the signature bridge, never INTERNET or broad visibility")
        sdk = manifest.findall("uses-sdk")
        if len(sdk) != 1 or integer_value(sdk[0].get(ANDROID + "minSdkVersion", "")) != 26 or integer_value(sdk[0].get(ANDROID + "targetSdkVersion", "")) != 36:
            raise ValueError("GuardPlugin must retain minSdk26/targetSdk36")
        apps = manifest.findall("application")
        if len(apps) != 1:
            raise ValueError("GuardPlugin must have one application")
        app = apps[0]
        if app.get(ANDROID + "name") or boolean_value(app.get(ANDROID + "allowBackup", "")) or boolean_value(app.get(ANDROID + "debuggable", "false")) or boolean_value(app.get(ANDROID + "testOnly", "false")):
            raise ValueError("GuardPlugin must have no startup Application, backup or debug/test-only flag")
        if app.findall("provider") or app.findall("activity-alias"):
            raise ValueError("GuardPlugin must not add startup providers/aliases")
        activities = app.findall("activity")
        if len(activities) != 1 or full_name(package, string_value(activities[0].get(ANDROID + "name", ""))) != package + ".PluginStatusActivity" or not boolean_value(activities[0].get(ANDROID + "exported", "")):
            raise ValueError("GuardPlugin must retain its explicit status Activity")
        exact_filter(activities[0], "android.intent.action.MAIN", "android.intent.category.LAUNCHER")
        services = app.findall("service")
        if len(services) != 1 or full_name(package, string_value(services[0].get(ANDROID + "name", ""))) != package + ".TactileAccessibilityService" or not boolean_value(services[0].get(ANDROID + "exported", "")) or string_value(services[0].get(ANDROID + "permission", "")) != "android.permission.BIND_ACCESSIBILITY_SERVICE":
            raise ValueError("GuardPlugin Accessibility binding must remain system-protected")
        exact_filter(services[0], "android.accessibilityservice.AccessibilityService")
        metadata = services[0].findall("meta-data")
        if len(metadata) != 1 or string_value(metadata[0].get(ANDROID + "name", "")) != "android.accessibilityservice" or not re.fullmatch(r"@0x[0-9a-fA-F]+", metadata[0].get(ANDROID + "resource", "")):
            raise ValueError("GuardPlugin must declare its restricted Accessibility configuration")
        receivers = app.findall("receiver")
        if len(receivers) != 1 or full_name(package, string_value(receivers[0].get(ANDROID + "name", ""))) != package + ".SubstrateBridgeReceiver" or not boolean_value(receivers[0].get(ANDROID + "exported", "")) or string_value(receivers[0].get(ANDROID + "permission", "")) != BRIDGE:
            raise ValueError("GuardPlugin flush receiver must remain signature-protected")
        exact_filter(receivers[0], "com.vinext.tactile.action.SAFE_NULL_FLUSH")
        queries = manifest.findall("queries")
        if len(queries) != 1 or len(queries[0]) != 1 or queries[0][0].tag != "package" or string_value(queries[0][0].get(ANDROID + "name", "")) != PACKAGES["Core"]:
            raise ValueError("GuardPlugin may query only Core")
    if label == "Core" and "BIND_ACCESSIBILITY_SERVICE" in dump:
        raise ValueError("Core declares Accessibility binding")
    return dict(package=package, versionCode=code, versionName=version_name)


def verify_window_content(configs):
    services = [node for node in map(xmltree, configs) if node.tag == "accessibility-service"]
    if len(services) != 1 or boolean_value(services[0].get(ANDROID + "canRetrieveWindowContent", "")):
        raise ValueError("GuardPlugin must have exactly one canRetrieveWindowContent=false configuration")
    for key in ("canPerformGestures", "canRequestFilterKeyEvents"):
        if not boolean_value(services[0].get(ANDROID + key, "")):
            raise ValueError("GuardPlugin must retain its gesture/emergency-key capabilities")


def verify_shortcuts(configs):
    roots = [node for node in map(xmltree, configs) if node.tag == "shortcuts"]
    if len(roots) != 1 or [node.tag for node in roots[0]] != ["shortcut"]:
        raise ValueError("Core must have one direct VPN static shortcut")
    shortcut = roots[0][0]
    if string_value(shortcut.get(ANDROID + "shortcutId", "")) != "vpn-launcher" or not boolean_value(shortcut.get(ANDROID + "enabled", "")) or [node.tag for node in shortcut] != ["intent"]:
        raise ValueError("VPN shortcut must be enabled with one explicit intent")
    intent = shortcut[0]
    expected = {"action": "android.intent.action.VIEW", "targetPackage": PACKAGES["Core"],
                "targetClass": PACKAGES["Core"] + ".ui.VpnLauncherActivity"}
    if len(intent) or any(string_value(intent.get(ANDROID + key, "")) != value for key, value in expected.items()):
        raise ValueError("Static VPN shortcut must bypass Tactile home, not Gate checks")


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
    parser.add_argument("--plugin", "--legacy-plugin", dest="plugin", type=Path, help="Audit the optional Tactile companion APK with Core")
    parser.add_argument("--build-tools", type=Path,
                        default=Path(os.environ.get("ANDROID_HOME", "")) / "build-tools/36.0.0")
    parser.add_argument("--report-dir", type=Path, default=ROOT / "build/reports/release-apk-audit")
    args = parser.parse_args()
    aapt, signer, align = (args.build_tools / name for name in ("aapt2", "apksigner", "zipalign"))
    certs, artifacts = [], []
    inputs = [("Core", args.core)] + ([("GuardPlugin", args.plugin)] if args.plugin else [])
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
                raise ValueError("GuardPlugin must be <300000 B with no native .so")
            configs = []
            for name in names:
                if name.startswith("res/") and name.endswith(".xml"):
                    config = run(aapt, "dump", "xmltree", apk, "--file", name)
                    save_dump(args.report_dir, label + "-" + name.replace("/", "_") + ".txt", config)
                    configs.append(config)
            if label == "Core":
                verify_network_security(configs)
                verify_shortcuts(configs)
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
        raise ValueError("Optional GuardPlugin and Core certificates differ")
    result = dict(artifacts=artifacts, certificate_sha256=certs[0], tactile_restored=True, independent_vpn_entries=True,
                  plugin_audited=bool(args.plugin), hard_failures=0, skipped=0)
    report = json.dumps(result, indent=2) + "\n"
    (args.report_dir / "result.json").write_text(report)
    print(report, end="")
    if os.environ.get("GITHUB_ACTIONS"):
        print("::notice::Real integrated Tactile/VPN APK audit passed: " + ", ".join(
            f"{a['artifact']}={a['size_bytes']} B/{a['versionName']}/vc{a['versionCode']}" for a in artifacts) +
            "; original protected Tactile components; no Core A11y/broad visibility; scoped HTTP; optional Plugin/signature/assets/4ABI/alignment verified; hard_failures=0 skipped=0")


if __name__ == "__main__":
    main()
