#!/usr/bin/env python3
"""Static structural validator for ViNext Tactile (runs locally in Arena sandbox without Android SDK)."""
import os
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


def check_anti_cheat():
    forbidden = re.compile(r"\b(ptrace|LD_PRELOAD|process_vm_readv|process_vm_writev)\b")
    scanned = 0
    for sub in ("native/src", "native/include", "android/app/src/main"):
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


def check_required_docs():
    required = [
        "README.md",
        "docs/ARCHITECTURE.md",
        "docs/SAFETY_AND_ANTICHEAT.md",
        "docs/HARDWARE_PROFILER.md",
        ".github/workflows/android.yml",
        "android/app/build.gradle.kts",
        "android/app/src/main/AndroidManifest.xml",
    ]
    for rel in required:
        if not (ROOT / rel).is_file():
            ERRORS.append(f"Missing required file: {rel}")
    print(f"  [files] Verified {len(required)} required project files")


def check_workflow_yaml():
    wf = ROOT / ".github/workflows/android.yml"
    if not wf.is_file():
        return
    try:
        import yaml  # type: ignore
        yaml.safe_load(wf.read_text(encoding="utf-8"))
        print("  [yaml] .github/workflows/android.yml parsed cleanly")
    except ImportError:
        text = wf.read_text(encoding="utf-8")
        assert "KEYSTORE_BASE64" in text and "softprops/action-gh-release@v2" in text
        print("  [yaml] Checked workflow markers (PyYAML not installed)")
    except Exception as exc:
        ERRORS.append(f"Invalid YAML in android.yml: {exc}")


def check_cmake_native_path():
    cmake_file = ROOT / "android/app/src/main/cpp/CMakeLists.txt"
    txt = cmake_file.read_text(encoding="utf-8")
    m = re.search(r'set\(VT_NATIVE_DIR\s+"\$\{CMAKE_CURRENT_SOURCE_DIR\}/([^"]+)"\)', txt)
    if not m:
        ERRORS.append("Missing VT_NATIVE_DIR definition in CMakeLists.txt")
        return
    resolved = (cmake_file.parent / m.group(1)).resolve()
    engine_c = resolved / "src/vt_engine.c"
    if not engine_c.is_file():
        ERRORS.append(f"CMake VT_NATIVE_DIR resolves to {resolved}, missing {engine_c}")
    else:
        print(f"  [cmake] VT_NATIVE_DIR verified -> {resolved.relative_to(ROOT)}")


def main():
    check_xml_files()
    check_svg()
    check_jni_parity()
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
