#!/usr/bin/env python3
"""Regression tests for the CI report gate (fixtures are report XML, not app mocks)."""
import subprocess
import sys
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

    def test_message_does_not_hide_the_originating_stack_frame(self):
        result = summarize(self.report(
            '<testcase classname="Thermal" name="restore[31]">'
            '<failure message="java.lang.NullPointerException">java.lang.NullPointerException\n'
            '  at android.view.WindowRoot.example(WindowRoot.java:123)\n'
            '  at Thermal.restore(Thermal.kt:270)</failure></testcase>'))
        self.assertFalse(result["success"])
        diagnostic = result["diagnostics"][0]
        self.assertIn("Thermal.restore[31]: java.lang.NullPointerException", diagnostic)
        self.assertIn("WindowRoot.java:123", diagnostic)
        self.assertIn("Thermal.kt:270", diagnostic)

    def test_lifecycle_stdout_is_exposed_without_affecting_the_result_gate(self):
        trace = '[v220-overlay] sdk=31 phase=restored registered=true attached=true vsync=true'
        result = summarize(self.report(
            '<testcase classname="Thermal" name="restore"/>'
            '<system-out>unrelated stdout\n' + trace + '</system-out>'))
        self.assertTrue(result["success"])
        self.assertEqual(result["tests"], 1)
        self.assertEqual(result["observations"], [trace])
        result = summarize(self.report(
            '<testcase><failure message="not attached"/></testcase><system-out>'
            '[v220-overlay] hard_failures=0 skipped=0</system-out>'))
        self.assertFalse(result["success"])
        self.assertEqual(result["hard_failures"], 1)

    def test_lifecycle_stdout_is_bounded_and_cannot_replace_absent_tests(self):
        lines = ''.join('[v220-overlay] ' + 'x' * 2000 + '\n' for _ in range(30))
        result = summarize(self.report('<system-out>' + lines + '</system-out>'))
        self.assertFalse(result["success"])
        self.assertTrue(result["incomplete"])
        self.assertEqual(len(result["observations"]), 20)
        self.assertTrue(all(len(line) == 1500 for line in result["observations"]))

    def test_focus_log_annotations_are_passive_and_escape_command_syntax(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "kvm-focus.log"
            log.write_text('unrelated stdout\n[v220-focus] phase=after-wake focus=true 100%\n'
                           '::error::not an annotation emitted by this script\n')
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name('annotate_ci_failure.py')),
                 '--metrics', str(log)], capture_output=True, text=True, check=True)
        self.assertEqual(process.stdout,
                         '::notice::[v220-focus] phase=after-wake focus=true 100%25\n')
        # A diagnostic is never a JUnit execution or evidence that tests succeeded.
        result = summarize(self.report('<system-out>[v220-focus] hard_failures=0</system-out>'))
        self.assertFalse(result['success'])
        self.assertEqual(result['tests'], 0)

    def test_focus_log_annotations_are_bounded(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / 'kvm-focus.log'
            log.write_text(''.join(f'[v220-focus] sample={i} ' + 'x' * 3000 + '\n' for i in range(40)))
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name('annotate_ci_failure.py')),
                 '--metrics', str(log)], capture_output=True, text=True, check=True)
        lines = process.stdout.splitlines()
        self.assertEqual(len(lines), 20)
        self.assertTrue(all(line.startswith('::notice::[v220-focus] ') for line in lines))
        self.assertTrue(all(len(line) <= len('::notice::') + 2000 for line in lines))

    def test_all_22_touch_identities_survive_the_independent_trace_budget(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / 'kvm-focus.log'
            log.write_text(''.join(f'[v220-focus] state={i}\n' for i in range(25)) +
                           '[v220-touch] phase=geometry\n[v220-touch] phase=native-ready\n' +
                           ''.join(f'[v220-touch] seq={i} delta=1\n' for i in range(1, 23)))
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name('annotate_ci_failure.py')),
                 '--metrics', str(log)], capture_output=True, text=True, check=True)
        lines = process.stdout.splitlines()
        self.assertEqual(len(lines), 20 + 2 + 22)
        for seq in range(1, 23):
            self.assertIn(f'::notice::[v220-touch] seq={seq} delta=1', lines)
        result = summarize(self.report('<testcase><failure/></testcase>'
                                      '<system-out>[v220-touch] seq=22 delta=1 hard_failures=0</system-out>'))
        self.assertFalse(result['success'])
        self.assertEqual(result['hard_failures'], 1)

    def test_touch_trace_flood_is_bounded_and_escaped(self):
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / 'kvm-focus.log'
            log.write_text(''.join(f'[v220-touch] seq={i} 100% ' + 'x' * 3000 + '\n' for i in range(100)))
            process = subprocess.run(
                [sys.executable, str(Path(__file__).with_name('annotate_ci_failure.py')),
                 '--metrics', str(log)], capture_output=True, text=True, check=True)
        lines = process.stdout.splitlines()
        self.assertEqual(len(lines), 26)
        self.assertTrue(all('100%25' in line for line in lines))
        self.assertTrue(all(len(line) <= len('::notice::') + 2002 for line in lines))

    def test_long_stack_is_bounded_but_keeps_origin_and_nested_cause(self):
        stack = 'at origin(Origin.kt:1)\n' + '  at framework.method(File.java:1)\n' * 1000
        stack += 'Caused by: java.lang.IllegalStateException: nested cause'
        result = summarize(self.report(
            '<testcase><failure message="outer">' + stack + '</failure></testcase>'))
        diagnostic = result["diagnostics"][0]
        self.assertLess(len(diagnostic), 11100)
        self.assertIn("Origin.kt:1", diagnostic)
        self.assertIn("Caused by:", diagnostic)
        self.assertIn("full stack in JUnit XML", diagnostic)


if __name__ == "__main__":
    unittest.main()
