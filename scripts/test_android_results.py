#!/usr/bin/env python3
"""Execution-inventory parser tests. Synthetic XML here is NOT Android test evidence."""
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
        self.assertEqual(check_sources(), {"unit": 197, "instrumented": 8})
        self.assertEqual(sum(UNIT.values()), 197)
        self.assertEqual(sum(INSTRUMENTED.values()), 8)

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
            self.assertEqual(result["tests"], 197)
            self.assertEqual(result["skipped"], 1)
            self.assertFalse(result["success"])

    def test_no_report_is_never_a_pass(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertFalse(verify("instrumented", [directory + "/missing-*.xml"])["success"])


if __name__ == "__main__":
    unittest.main()
