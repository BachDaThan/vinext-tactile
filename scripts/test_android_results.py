#!/usr/bin/env python3
"""Execution-inventory parser tests. Synthetic XML here is NOT Android test evidence."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from check_android_results import INSTRUMENTED, SUITES, UNIT, check_sources, verify


class InventoryTests(unittest.TestCase):
    def report(self, directory, suite="unit", omitted=None, skipped=False, extra=False):
        root = ET.Element("testsuite")
        for name, count in SUITES[suite].items():
            for i in range(count - int(name == omitted)):
                case = ET.SubElement(root, "testcase", classname=name, name=f"fixture_{i}")
                if skipped:
                    ET.SubElement(case, "skipped")
                    skipped = False
        if extra:
            ET.SubElement(root, "testcase", classname="unexpected.Class", name="fixture")
        path = Path(directory) / "TEST-parser-fixture.xml"
        ET.ElementTree(root).write(path)
        return [str(path)]

    def test_real_source_inventory_matches_deliberate_gates(self):
        self.assertEqual(check_sources(), {"unit": 277, "instrumented": 10, "gate-device": 5, "tactile-device": 5})
        self.assertEqual(sum(UNIT.values()), 277)
        self.assertEqual(sum(INSTRUMENTED.values()), 10)

    def test_exact_fixture_inventory_is_accepted_for_both_parsers(self):
        with tempfile.TemporaryDirectory() as directory:
            for suite in SUITES:
                self.assertTrue(verify(suite, self.report(directory, suite))["success"])

    def test_one_missing_case_or_unexpected_class_cannot_be_hidden_by_other_tests(self):
        with tempfile.TemporaryDirectory() as directory:
            result = verify("unit", self.report(directory, omitted="com.vinext.tactile.GateSessionTest"))
            self.assertFalse(result["success"])
            self.assertTrue(result["inventory_mismatches"])
            self.assertFalse(verify("unit", self.report(directory, extra=True))["success"])

    def test_even_one_skipped_test_remains_failure_with_full_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            result = verify("unit", self.report(directory, skipped=True))
            self.assertEqual(result["tests"], 277)
            self.assertEqual(result["skipped"], 1)
            self.assertFalse(result["success"])

    def test_failed_instrumentation_xml_emits_exact_test_and_stack_even_after_gradle_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            patterns = self.report(directory, "instrumented")
            path = Path(patterns[0])
            tree = ET.parse(path)
            case = tree.getroot().find("testcase")
            detail = ET.SubElement(case, "failure", message="java.lang.AssertionError")
            detail.text = "java.lang.AssertionError\n  at ActualGateFrame.kt:128"
            tree.write(path)
            result = subprocess.run(
                [sys.executable, str(Path(__file__).with_name("check_android_results.py")),
                 "--suite", "instrumented", *patterns],
                env={**os.environ, "GITHUB_ACTIONS": "true"}, text=True, capture_output=True,
            )
            self.assertEqual(result.returncode, 1)
            self.assertIn("::error::com.vinext.tactile.StandaloneVpnGateInstrumentedTest.fixture_0:", result.stdout)
            self.assertIn("ActualGateFrame.kt:128", result.stdout)
            parsed, _ = json.JSONDecoder().raw_decode(result.stdout)
            self.assertEqual(parsed["tests"], 10)
            self.assertEqual(parsed["hard_failures"], 1)
            self.assertEqual(parsed["skipped"], 0)
            self.assertFalse(parsed["success"])
            self.assertFalse(parsed["inventory_mismatches"])

    def test_no_report_is_never_a_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertFalse(verify("instrumented", [directory + "/missing-*.xml"])["success"])


if __name__ == "__main__":
    unittest.main()
