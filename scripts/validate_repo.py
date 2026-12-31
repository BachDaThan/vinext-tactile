#!/usr/bin/env python3
"""Source-level v2.3 contracts; not a substitute for Gradle, APK or device tests."""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from check_android_results import check_sources

ROOT = Path(__file__).resolve().parent.parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
TOOLS = "{http://schemas.android.com/tools}"
ERRORS = []
EXCLUDED = {".git", ".cache", "node_modules", "build", ".gradle", ".cxx", "bin"}


def require(condition, message):
    if not condition:
        ERRORS.append(message)


def check_xml_files():
    files = [p for p in ROOT.rglob("*.xml") if not EXCLUDED.intersection(p.relative_to(ROOT).parts)]
    for path in files:
        try:
            ET.parse(path)
        except ET.ParseError as error:
            ERRORS.append(f"XML parse error in {path.relative_to(ROOT)}: {error}")
    print(f"  [xml] Parsed {len(files)} source XML files")
    ET.parse(ROOT / "logo.svg")


def active(root, tag):
    return [node for node in root.findall(tag) if node.get(TOOLS + "node") != "remove"]


def check_integrated_core():
    from verify_release_apks import CORE_ACTIVITIES, CORE_PERMISSIONS, CORE_SERVICES, HELPER_PACKAGES, BRIDGE
    root = ET.parse(ROOT / "android/app/src/main/AndroidManifest.xml").getroot()
    permissions = {n.get(ANDROID + "name") for n in active(root, "uses-permission")}
    require(permissions == CORE_PERMISSIONS, "Core permissions must match the explicit Tactile + VPN contract")
    declarations = active(root, "permission")
    require(len(declarations) == 1 and declarations[0].get(ANDROID + "name") == BRIDGE and declarations[0].get(ANDROID + "protectionLevel") == "signature", "Tactile bridge must remain signature-only")
    app = root.find("application")
    require(app is not None, "Missing Core application")
    if app is None:
        return
    require(app.get(ANDROID + "name") == ".ViNextTactileApp", "Restore lazy Tactile Application")
    require(not active(app, "provider") and not active(app, "activity-alias"), "No startup providers/aliases")
    require(app.get(ANDROID + "allowBackup") == "false", "Automatic backup disabled")
    require(app.get(ANDROID + "usesCleartextTraffic") == "false" and app.get(ANDROID + "networkSecurityConfig") == "@xml/network_security_config", "Scoped cleartext configuration required")
    activities = {n.get(ANDROID + "name"): n for n in active(app, "activity")}
    require(set(activities) == set(CORE_ACTIVITIES), "Restore Tactile/probe and retain separate VPN activities")
    for name, exported in CORE_ACTIVITIES.items():
        require(activities.get(name) is not None and activities[name].get(ANDROID + "exported") == str(exported).lower(), f"Wrong export: {name}")
    services = {n.get(ANDROID + "name"): n for n in active(app, "service")}
    require(set(services) == CORE_SERVICES, "Restore only the original Tactile/Quick Settings services")
    require(services[".service.TactileOverlayService"].get(ANDROID + "exported") == "false", "Tactile runtime must be private")
    require(services[".service.DischargeTileService"].get(ANDROID + "permission") == "android.permission.BIND_QUICK_SETTINGS_TILE", "Tile requires system binding permission")
    receivers = active(app, "receiver")
    require(len(receivers) == 1 and receivers[0].get(ANDROID + "permission") == BRIDGE, "Emergency receiver requires signature protection")
    query = root.find("queries")
    require(query is not None and not query.findall("provider"), "Scoped package queries required")
    if query is not None:
        require({n.get(ANDROID + "name") for n in query.findall("package")} == HELPER_PACKAGES, "Optional helper package queries must be exact")
        require({n.get(ANDROID + "name") for n in query.iter("action")} == {"android.intent.action.MAIN", "android.intent.action.VIEW"}, "Scoped launcher/browser actions")
    core = ROOT / "android/app/src/main/java/com/vinext/tactile"
    entry_sources = list((core / "gate").glob("*.kt")) + [core / "ui/VpnGateActivity.kt", core / "ui/VpnLauncherActivity.kt"]
    for path in entry_sources:
        text = path.read_text()
        require(not re.search(r"\b(startForegroundService|startService|bindService|requestPermissions)\s*\(", text), f"VPN must not start/request Tactile runtime: {path.name}")
        require("SubstrateBridgeClient" not in text and "TactileOverlayService" not in text and "initializeTactile" not in text, f"No Tactile startup/IPC dependency in {path.name}")
    application = (core / "ViNextTactileApp.kt").read_text()
    startup = application.split("override fun onCreate()", 1)[1].split("    }", 1)[0]
    require("NativeTactileEngine" not in startup and "Service" not in startup, "Application.onCreate must not start native/service")
    require('getBoolean(KEY_MASTER_ENABLED, false)' in (core / "core/TactileConfig.kt").read_text(), "New installs require explicit Tactile opt-in")
    main = (core / "ui/MainActivity.kt").read_text()
    require(all(marker in main for marker in ("DashboardFragment()", "TuningFragment()", "R.id.nav_vpn_gate", "VpnLauncherActivity::class.java")), "Original Tactile home and separate VPN entry required")
    gate = (core / "ui/VpnGateActivity.kt").read_text()
    for marker in ("setFinishOnTouchOutside(false)", "OnBackPressedCallback(true)", "finishAffinity()", "session.mayOpen", "override fun onPause()", "override fun onStop()"):
        require(marker in gate, f"Missing gate control: {marker}")
    require("network.openConnection(url)" in (core / "gate/IpCheckClient.kt").read_text(), "IP checks must use exact checked VPN Network")
    config = ET.parse(ROOT / "android/app/src/main/res/xml/network_security_config.xml").getroot()
    domains = config.findall("domain-config")
    require(config.find("base-config").get("cleartextTrafficPermitted") == "false" and len(domains) == 1 and domains[0].get("cleartextTrafficPermitted") == "true" and len(domains[0]) == 1 and domains[0][0].text == "ip-api.com" and domains[0][0].get("includeSubdomains") == "false", "HTTP exception must remain only ip-api.com")
    require('include(":app", ":plugin")' in (ROOT / "android/settings.gradle.kts").read_text(), "Build/audit optional companion alongside Core")
    for module in ("app", "plugin"):
        gradle = (ROOT / f"android/{module}/build.gradle.kts").read_text()
        require('versionCode = 8' in gradle and 'versionName = "2.3.1"' in gradle, f"{module} must use new version 2.3.1/vc8")
    print("  [core] Original Tactile components + independent VPN entry/source permission boundaries inspected")


def check_gate_resources():
    res = ROOT / "android/app/src/main/res"
    gate = ET.parse(res / "layout/activity_vpn_gate.xml").getroot()
    ids = {node.get(ANDROID + "id", "").split("/")[-1]: node for node in gate.iter() if node.get(ANDROID + "id")}
    require({name for name in ids if name.startswith("criterion_")} == {
        "criterion_vpn", "criterion_country", "criterion_proxy", "criterion_timezone", "criterion_gps"}, "Gate must show exactly five criteria")
    require(ids["confirm_open"].get(ANDROID + "enabled") == "false", "Confirm must start disabled")
    require(ids["override_warnings"].get(ANDROID + "checked") == "false", "Override must start off")
    for key in ("exit_gate", "refresh_gate", "open_vpn", "open_date_settings", "open_location_settings", "gate_destination"):
        require(key in ids, f"Missing gate control {key}")
    strings = {node.get("name") for path in (res / "values").glob("*.xml") for node in ET.parse(path).getroot() if node.tag == "string"}
    for path in res.rglob("*.xml"):
        for reference in re.findall(r"@string/(\w+)", path.read_text()):
            require(reference in strings, f"Missing @string/{reference} referenced by {path.name}")
    defined_ids = {value for path in res.rglob("*.xml") for value in re.findall(r"@\+id/(\w+)", path.read_text())}
    for path in (ROOT / "android/app/src").rglob("*.kt"):
        for key in re.findall(r"(?<!android\.)\bR\.id\.(\w+)", path.read_text()):
            require(key in defined_ids, f"Missing R.id.{key} in {path.name}")
    print("  [ui] Five criteria, disabled confirmation, explicit exits/settings and string/ID references inspected")


def check_plugin():
    manifest = ET.parse(ROOT / "android/plugin/src/main/AndroidManifest.xml").getroot()
    permissions = {n.get(ANDROID + "name") for n in manifest.findall("uses-permission")}
    require("android.permission.INTERNET" not in permissions, "Optional Tactile Plugin must not request INTERNET")
    declarations = manifest.findall("permission")
    require(any(n.get(ANDROID + "name") == "com.vinext.tactile.permission.SUBSTRATE_BRIDGE" and n.get(ANDROID + "protectionLevel") == "signature" for n in declarations),
            "Optional Tactile Plugin signature boundary must be preserved")
    cfg = ET.parse(ROOT / "android/plugin/src/main/res/xml/accessibility_service_config.xml").getroot()
    require(cfg.get(ANDROID + "canRetrieveWindowContent") == "false", "Optional Tactile Plugin must not retrieve window content")
    require(not any(p.suffix in {".so", ".c", ".cpp"} for p in (ROOT / "android/plugin/src").rglob("*")), "Optional Tactile Plugin must have no native code")
    print("  [plugin] Optional companion source restrictions retained (execution audited separately)")


def check_native():
    base = ROOT / "android/app/src/main"
    kt = (base / "java/com/vinext/tactile/core/NativeTactileEngine.kt").read_text()
    cpp = (base / "cpp/jni_bridge.cpp").read_text()
    methods = re.findall(r"private external fun (\w+)\(", kt)
    require(bool(methods), "No JNI declarations found")
    for name in methods:
        require(f"Java_com_vinext_tactile_core_NativeTactileEngine_{name}" in cpp, f"Missing JNI symbol {name}")
    cmake = base / "cpp/CMakeLists.txt"
    text = cmake.read_text()
    match = re.search(r'set\(VT_NATIVE_DIR\s+"\$\{CMAKE_CURRENT_SOURCE_DIR\}/([^"]+)"\)', text)
    require(match is not None, "Missing VT_NATIVE_DIR")
    if match:
        native = (cmake.parent / match.group(1)).resolve()
        for name in ("vt_one_euro.c", "vt_lif_fifo.c", "vt_pino_thermal.c", "vt_dbscan_policy.c", "vt_safety.c",
                     "vt_afk_guard.c", "vt_ghost_mirror.c", "vt_mezo.c", "vt_heat_hyst.c", "vt_engine.c", "vt_pq_verify.c", "vt_wasm_vm.c"):
            require((native / "src" / name).is_file() and name in text, f"Missing C11 CMake source {name}")
    forbidden = re.compile(r"\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev)\b")
    for folder in ("native/src", "native/include", "android/app/src/main", "android/plugin/src/main"):
        for path in (ROOT / folder).rglob("*"):
            if path.suffix in {".c", ".h", ".cpp", ".kt", ".java"}:
                require(not forbidden.search(path.read_text()), f"Forbidden process hook in {path.relative_to(ROOT)}")
    print(f"  [native] {len(methods)} JNI entry points, CMake sources and forbidden-hook scan inspected")


def check_ci_docs_inventory():
    for name in ("README.md", "docs/VPN_GATE_UPGRADE.md", "docs/ARCHITECTURE.md", "docs/SAFETY_AND_ANTICHEAT.md",
                 "docs/HARDWARE_PROFILER.md", "docs/OMEGA_V2_2_0_AUDIT.md", "scripts/verify_rules_assets.py",
                 "scripts/check_android_results.py", "scripts/verify_release_apks.py", ".github/workflows/android.yml",
                 "android/app/src/main/assets/tactile_rules.wasm.vnm1", "android/app/src/main/assets/tactile_rules.slhdsa.pub"):
        require((ROOT / name).is_file(), f"Missing project file {name}")
    workflow = (ROOT / ".github/workflows/android.yml").read_text()
    for marker in ("KEYSTORE_BASE64", "ViNext-Tactile-Core-release.apk", "check_android_results.py", "check_release_build.sh",
                   "python3 scripts/run_owned_emulator.py --api", "softprops/action-gh-release@v2", "publish_release"):
        require(marker in workflow, f"Missing integrated CI marker {marker}")
    require(":plugin:assembleDebug" in workflow and "ViNext-Tactile-GuardPlugin-release.apk" in workflow, "Optional companion must be built/audited with restored Tactile")
    from check_workflow_contracts import check
    ERRORS.extend(check(workflow, (ROOT / "scripts/run_kvm_tests.sh").read_text(),
                        (ROOT / "scripts/check_release_build.sh").read_text()))
    try:
        totals = check_sources()
        print(f"  [inventory] Source counts only: unit={totals['unit']}, instrumented={totals['instrumented']}; no tests executed by this check")
    except ValueError as error:
        ERRORS.append(str(error))


def main():
    for function in (check_xml_files, check_integrated_core, check_gate_resources, check_plugin, check_native, check_ci_docs_inventory):
        try:
            function()
        except (ET.ParseError, OSError, ValueError, KeyError, AttributeError) as error:
            ERRORS.append(f"{function.__name__}: {error}")
    if ERRORS:
        print("\n[FAIL] Source validation:")
        for error in ERRORS:
            print("  - " + error)
        return 1
    print("[PASS] Source contracts only (not an Android/APK test result)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
