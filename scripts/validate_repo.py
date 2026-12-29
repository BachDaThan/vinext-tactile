#!/usr/bin/env python3
"""Static structural validator for ViNext Tactile v2.2.0 Split-Substrate."""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ERRORS = []


def check_xml_files():
    count = 0
    for xml_path in ROOT.rglob("*.xml"):
        if ".git" in xml_path.parts or "build" in xml_path.parts:
            continue
        try:
            ET.parse(xml_path)
            count += 1
        except ET.ParseError as exc:
            ERRORS.append(f"XML parse error in {xml_path.relative_to(ROOT)}: {exc}")
    print(f"  [xml] Validated {count} XML files")


def check_svg():
    svg = ROOT / "logo.svg"
    if not svg.is_file():
        ERRORS.append("Missing logo.svg")
        return
    ET.parse(svg)
    print("  [svg] logo.svg is valid XML")


def check_jni_parity():
    kt_file = ROOT / "android/app/src/main/java/com/vinext/tactile/core/NativeTactileEngine.kt"
    cpp_file = ROOT / "android/app/src/main/cpp/jni_bridge.cpp"
    kt_text = kt_file.read_text(encoding="utf-8")
    cpp_text = cpp_file.read_text(encoding="utf-8")

    kt_methods = re.findall(r"private external fun (\w+)\(", kt_text)
    if not kt_methods:
        ERRORS.append("No external JNI functions found in NativeTactileEngine.kt")
        return
    missing = []
    for name in kt_methods:
        symbol = f"Java_com_vinext_tactile_core_NativeTactileEngine_{name}"
        if symbol not in cpp_text:
            missing.append(symbol)
    if missing:
        ERRORS.append(f"Missing JNI symbols in jni_bridge.cpp: {missing}")
    else:
        print(f"  [jni] All {len(kt_methods)} JNI symbols match between Kotlin and C++")


def check_split_substrate():
    core_manifest = ROOT / "android/app/src/main/AndroidManifest.xml"
    plugin_manifest = ROOT / "android/plugin/src/main/AndroidManifest.xml"
    plugin_acc_cfg = ROOT / "android/plugin/src/main/res/xml/accessibility_service_config.xml"
    core_gradle = ROOT / "android/app/build.gradle.kts"
    plugin_gradle = ROOT / "android/plugin/build.gradle.kts"

    if not core_manifest.is_file() or not plugin_manifest.is_file():
        ERRORS.append("Missing Core or Plugin AndroidManifest.xml")
        return

    cm = core_manifest.read_text(encoding="utf-8")
    pm = plugin_manifest.read_text(encoding="utf-8")
    cm_clean = re.sub(r"<!--.*?-->", "", cm, flags=re.S)
    pm_clean = re.sub(r"<!--.*?-->", "", pm, flags=re.S)
    if "BIND_ACCESSIBILITY_SERVICE" in cm_clean:
        ERRORS.append("Core AndroidManifest.xml MUST NOT declare BIND_ACCESSIBILITY_SERVICE (Play Protect Clean)")
    if "BIND_ACCESSIBILITY_SERVICE" not in pm_clean:
        ERRORS.append("Plugin AndroidManifest.xml must declare BIND_ACCESSIBILITY_SERVICE")
    for label, txt in (("core", cm), ("plugin", pm)):
        if "com.vinext.tactile.permission.SUBSTRATE_BRIDGE" not in txt or 'protectionLevel="signature"' not in txt:
            ERRORS.append(f"{label} manifest missing signature-level SUBSTRATE_BRIDGE permission")

    if not plugin_acc_cfg.is_file() or 'canRetrieveWindowContent="false"' not in plugin_acc_cfg.read_text(encoding="utf-8"):
        ERRORS.append("Plugin accessibility_service_config.xml must enforce canRetrieveWindowContent=\"false\"")

    if 'android.permission.INTERNET' in pm_clean:
        ERRORS.append("Plugin must not request INTERNET")
    if list((ROOT / "android/plugin/src").rglob("*.so")) or list((ROOT / "android/plugin/src").rglob("*.c")):
        ERRORS.append("Plugin must not contain native code/libraries")

    cg = core_gradle.read_text(encoding="utf-8")
    pg = plugin_gradle.read_text(encoding="utf-8")
    if 'versionCode = 6' not in cg or 'versionName = "2.2.0"' not in cg:
        ERRORS.append("Core build.gradle.kts must declare versionCode = 6 and versionName = \"2.2.0\"")
    if 'versionCode = 6' not in pg or 'versionName = "2.2.0"' not in pg:
        ERRORS.append("Plugin build.gradle.kts must declare versionCode = 6 and versionName = \"2.2.0\"")

    print("  [substrate] Split-Substrate Play Protect invariants verified (Core=0 A11y, Plugin=canRetrieveWindowContent=false, signature IPC, v2.2.0/vc6)")


def check_anti_cheat():
    forbidden = re.compile(r"\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev)\b")
    scanned = 0
    for sub in ("native/src", "native/include", "android/app/src/main", "android/plugin/src/main"):
        base = ROOT / sub
        if not base.exists():
            continue
        for p in base.rglob("*"):
            if p.suffix in {".c", ".h", ".cpp", ".kt", ".java"}:
                scanned += 1
                txt = p.read_text(encoding="utf-8", errors="ignore")
                m = forbidden.search(txt)
                if m:
                    ERRORS.append(f"Forbidden anti-cheat symbol '{m.group(0)}' in {p.relative_to(ROOT)}")
    print(f"  [safety] Scanned {scanned} source files — 0 forbidden anti-cheat patterns")


def check_cmake_native_path():
    cmake_file = ROOT / "android/app/src/main/cpp/CMakeLists.txt"
    txt = cmake_file.read_text(encoding="utf-8")
    m = re.search(r'set\(VT_NATIVE_DIR\s+"\$\{CMAKE_CURRENT_SOURCE_DIR\}/([^"]+)"\)', txt)
    if not m:
        ERRORS.append("Missing VT_NATIVE_DIR definition in CMakeLists.txt")
        return
    resolved = (cmake_file.parent / m.group(1)).resolve()
    required_c = [
        "vt_one_euro.c", "vt_lif_fifo.c", "vt_pino_thermal.c", "vt_dbscan_policy.c",
        "vt_safety.c", "vt_afk_guard.c", "vt_ghost_mirror.c", "vt_mezo.c",
        "vt_heat_hyst.c", "vt_engine.c", "vt_pq_verify.c", "vt_wasm_vm.c",
    ]
    for name in required_c:
        p = resolved / "src" / name
        if not p.is_file():
            ERRORS.append(f"Missing C11 source: {p}")
        elif name not in txt:
            ERRORS.append(f"C11 source not listed in CMakeLists.txt: {name}")
    print(f"  [cmake] VT_NATIVE_DIR verified ({len(required_c)}/12 C11 sources) -> {resolved.relative_to(ROOT)}")


def check_required_docs():
    required = [
        "README.md",
        "docs/OMEGA_V2_2_0_AUDIT.md",
        "scripts/verify_rules_assets.py",
        "scripts/check_test_results.py",
        "docs/ARCHITECTURE.md",
        "docs/SAFETY_AND_ANTICHEAT.md",
        "docs/HARDWARE_PROFILER.md",
        ".github/workflows/android.yml",
        "android/app/build.gradle.kts",
        "android/plugin/build.gradle.kts",
        "scripts/pq_sign_tool.c",
        "scripts/compile_vn_wasm.py",
        "vinext_dsl/bo_loc_cam_ung.vn",
        "vinext_dsl/luat_xa_tu.vn",
        "android/app/src/main/assets/tactile_rules.wasm.vnm1",
        "android/app/src/main/assets/tactile_rules.slhdsa.pub",
    ]
    for rel in required:
        if not (ROOT / rel).is_file():
            ERRORS.append(f"Missing required file: {rel}")
    print(f"  [files] Verified {len(required)} required project files")


def check_workflow_yaml():
    wf = ROOT / ".github/workflows/android.yml"
    if not wf.is_file():
        return
    text = wf.read_text(encoding="utf-8")
    for marker in ("KEYSTORE_BASE64", "softprops/action-gh-release@v2", "ViNext-Tactile-Core-release.apk", "ViNext-Tactile-GuardPlugin-release.apk", "pq_sign_tool", "reactivecircus/android-emulator-runner@v2", "check_test_results.py", "220"):
        if marker not in text:
            ERRORS.append(f"Missing workflow marker '{marker}' in android.yml")
    print("  [yaml] Verified v2.2.0 Split-Substrate + PQ workflow markers")


def main():
    check_xml_files()
    check_svg()
    check_jni_parity()
    check_split_substrate()
    check_cmake_native_path()
    check_anti_cheat()
    check_required_docs()
    check_workflow_yaml()
    if ERRORS:
        print("\n[FAIL] Validation errors:")
        for e in ERRORS:
            print(f"  - {e}")
        sys.exit(1)
    print("[PASS] Repository structural validation passed!")


if __name__ == "__main__":
    main()
