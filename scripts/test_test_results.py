#!/usr/bin/env python3
"""Regression tests for the CI report gate (fixtures are report XML, not app mocks)."""
import tempfile
import unittest
from pathlib import Path
from check_test_results import summarize


class ReportGateTests(unittest.TestCase):
    def report(self, cases):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        path = Path(directory.name) / "TEST.xml"
        path.write_text(f'<testsuite>{cases}</testsuite>')
        return [str(path)]

    def test_real_passing_cases(self):
        result = summarize(self.report('<testcase classname="Thermal" name="boundary"/>'), ["Thermal"])
        self.assertTrue(result["success"])
        self.assertEqual(result["passed"], 1)

    def test_skipped_is_not_pass(self):
        result = summarize(self.report('<testcase><skipped/></testcase>'))
        self.assertFalse(result["success"])
        self.assertEqual(result["passed"], 0)
        self.assertEqual(result["skipped"], 1)

    def test_absent_or_wrong_suite_fails(self):
        self.assertFalse(summarize([])["success"])
        self.assertFalse(summarize(self.report('<testcase classname="Old"/>'), ["Thermal"])["success"])
        self.assertFalse(summarize(self.report('<testcase/>'), minimum_tests=2)["success"])

    def test_unrelated_tests_cannot_hide_incomplete_v220_matrix(self):
        cases = '<testcase classname="Thermal" name="boundary[26]"/>'
        cases += ''.join(f'<testcase classname="Old" name="old{i}"/>' for i in range(40))
        result = summarize(self.report(cases), ["Thermal"], 36, {"Thermal": 36})
        self.assertFalse(result["success"])
        self.assertEqual(result["insufficient_classes"], {"Thermal": {"actual": 1, "required": 36}})

    def test_complete_v220_matrix_is_counted_per_class(self):
        cases = ''.join(f'<testcase classname="Thermal" name="case{i}[{sdk}]"/>'
                        for sdk in (26, 30, 31, 35) for i in range(9))
        result = summarize(self.report(cases), ["Thermal"], 36, {"Thermal": 36})
        self.assertTrue(result["success"])
        self.assertEqual(result["class_tests"]["Thermal"], 36)

    def test_failures_and_errors_propagate(self):
        result = summarize(self.report('<testcase><failure/></testcase><testcase><error/></testcase>'))
        self.assertFalse(result["success"])
        self.assertEqual(result["hard_failures"], 2)
        self.assertEqual(result["passed"], 0)


if __name__ == "__main__":
    unittest.main()
