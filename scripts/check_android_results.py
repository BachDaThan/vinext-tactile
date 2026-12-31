#!/usr/bin/env python3
"""Exact v2.3 test inventory. Missing/extra/failed/skipped tests never certify a build."""
import argparse
import json
import os
import re
import sys
from pathlib import Path

from check_test_results import summarize

ROOT = Path(__file__).resolve().parent.parent
PREFIX = "com.vinext.tactile."
UNIT = {PREFIX + name: count for name, count in {
    "ContextModeSwitcherTest": 8,
    "GateSessionTest": 8,
    "HardwareProfilerRobolectricTest": 16,
    "IpFallbackHttpTest": 10,
    "PressureGaugeAndUiTest": 3,
    "StandaloneVpnGateRobolectricTest": 96,
    "TactileSafetyRobolectricTest": 12,
    "V21WasmAndContextTest": 8,
    "V220ThermalProtectionRobolectricTest": 36,
    "V2SubstrateAndFoldTest": 12,
    "ZeroShizukuFlushCoordinatorTest": 12,
    "TactileGateIntegrationTest": 48,
    "ReleaseMetadataTest": 4,
    "OverlayWindowPolicyTest": 4,
}.items()}
INSTRUMENTED = {PREFIX + "StandaloneVpnGateInstrumentedTest": 5, PREFIX + "TactileInstrumentedTest": 5}
SUITES = {"unit": UNIT, "instrumented": INSTRUMENTED,
          "gate-device": {PREFIX + "StandaloneVpnGateInstrumentedTest": 5},
          "tactile-device": {PREFIX + "TactileInstrumentedTest": 5}}
PATTERNS = {
    "unit": "android/app/build/test-results/testDebugUnitTest/TEST-*.xml",
    "instrumented": "build/reports/kvm-*-xml/**/TEST-*.xml",
    "gate-device": "android/app/build/outputs/androidTest-results/connected/**/TEST-*.xml",
    "tactile-device": "android/app/build/outputs/androidTest-results/connected/**/TEST-*.xml",
}


def source_inventory(source_root):
    found = {}
    for path in source_root.rglob("*.kt"):
        text = path.read_text()
        count = len(re.findall(r"@Test\b", text))
        if not count:
            continue
        if re.search(r"@Ignore\b", text):
            raise ValueError(f"Ignored test in {path}")
        sdk = re.search(r"@Config\(sdk\s*=\s*\[([^]]+)\]", text)
        count *= len(sdk.group(1).split(",")) if sdk else 1
        package = re.search(r"^package\s+([\w.]+)", text, re.M)
        if package is None:
            raise ValueError(f"No test package in {path}")
        found[package.group(1) + "." + path.stem] = count
    return found


def check_sources():
    for suite, source_set in (("unit", "test"), ("instrumented", "androidTest")):
        found = source_inventory(ROOT / f"android/app/src/{source_set}")
        if found != SUITES[suite]:
            raise ValueError(f"{suite} source inventory changed. Update the deliberate execution gate: expected={SUITES[suite]}, source={found}")
    return {name: sum(counts.values()) for name, counts in SUITES.items()}


def verify(suite, patterns):
    counts = SUITES[suite]
    result = summarize(patterns, counts.keys(), sum(counts.values()), counts)
    actual = result["class_tests"]
    result["inventory_mismatches"] = {
        name: {"expected": counts.get(name, 0), "actual": actual.get(name, 0)}
        for name in sorted(counts.keys() | actual.keys()) if counts.get(name, 0) != actual.get(name, 0)
    }
    result["incomplete"] = result["incomplete"] or bool(result["inventory_mismatches"])
    result["success"] = result["success"] and not result["incomplete"]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check-source", action="store_true", help="Check inventory only; NOT a test execution")
    parser.add_argument("--suite", choices=SUITES, default="unit")
    parser.add_argument("--out", type=Path)
    parser.add_argument("patterns", nargs="*")
    args = parser.parse_args()
    totals = check_sources()
    if args.check_source:
        print("SOURCE INVENTORY ONLY (Android tests not executed): " + json.dumps(totals))
        return 0
    result = verify(args.suite, args.patterns or [PATTERNS[args.suite]])
    text = json.dumps(result, ensure_ascii=False, indent=2)
    print(text)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text + "\n")
    if os.environ.get("GITHUB_ACTIONS"):
        from annotate_ci_failure import escape
        print("::notice::v2.3 exact JUnit inventory: " + escape(json.dumps({key: result[key] for key in
              ("tests", "passed", "hard_failures", "skipped", "incomplete", "inventory_mismatches", "success")})))
        for diagnostic in result["diagnostics"]:
            print("::error::" + escape(diagnostic))
    return 0 if result["success"] else 1


if __name__ == "__main__":
    sys.exit(main())
