#!/usr/bin/env python3
"""Real Linux subprocess/session/signal regressions, NOT Android/emulator results.

No fake SDK/ADB/emulator is used to grant a device PASS. These tests launch actual
host processes and exercise the same ownership/deadline/cleanup code used by CI.
"""
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import unittest

from run_owned_emulator import (ROOT, OwnedProcess, DeadlineExceeded, command,
                                emulator_command, living_group_members, payload)


def python(source, *args):
    return [sys.executable, '-u', '-c', source, *map(str, args)]


class OwnedEmulatorLifecycleTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='owned-process-test-')
        self.addCleanup(self.directory.cleanup)
        self.folder = Path(self.directory.name)
        self.env = dict(os.environ)

    def start(self, argv):
        child = OwnedProcess(argv, env=self.env, stdout=subprocess.DEVNULL)
        self.addCleanup(child.stop, 0.1, 1)
        return child

    def ready(self, file):
        end = time.monotonic() + 3
        while time.monotonic() < end:
            if file.exists() and file.read_text():
                return int(file.read_text())
            time.sleep(0.01)
        self.fail(f'Actual child never became ready: {file.name}')

    def sleeper(self, *, ignore_term=False):
        ready = self.folder / f'ready-{time.monotonic_ns()}'
        source = ("import os,signal,sys,time; from pathlib import Path; "
                  + ("signal.signal(signal.SIGTERM, signal.SIG_IGN); " if ignore_term else '')
                  + "Path(sys.argv[1]).write_text(str(os.getpid())); time.sleep(60)")
        child = self.start(python(source, ready))
        self.assertEqual(self.ready(ready), child.pid)
        return child

    def test_normal_exit_is_pinned_until_owned_group_is_reaped(self):
        child = self.start(python('raise SystemExit(0)'))
        self.assertEqual(child.wait(3), 0)
        self.assertTrue(Path(f'/proc/{child.pid}').exists(), 'WNOWAIT must retain ownership')
        stopped = child.stop()
        self.assertTrue(stopped['reaped'])
        self.assertFalse(stopped['forced'])
        self.assertEqual(stopped['exit_code'], 0)
        self.assertFalse(Path(f'/proc/{child.pid}').exists())

    def test_nonzero_exit_is_not_changed_to_success(self):
        child = self.start(python('raise SystemExit(7)'))
        self.assertEqual(child.wait(3), 7)
        self.assertEqual(child.stop()['exit_code'], 7)

    def test_sigterm_reaches_only_the_owned_session(self):
        child = self.sleeper()
        foreign = self.sleeper()
        result = child.stop(0.5, 1)
        self.assertFalse(result['forced'])
        self.assertEqual(result['exit_code'], -signal.SIGTERM)
        self.assertEqual(living_group_members(child.pid), [])
        self.assertIsNone(foreign.exit_code(), 'Unrelated process must remain alive')

    def test_sigkill_escalation_is_bounded_and_reaped(self):
        child = self.sleeper(ignore_term=True)
        start = time.monotonic()
        result = child.stop(0.1, 1)
        self.assertLess(time.monotonic() - start, 2)
        self.assertTrue(result['forced'])
        self.assertTrue(result['reaped'])
        self.assertEqual(result['exit_code'], -signal.SIGKILL)
        self.assertEqual(living_group_members(child.pid), [])

    def test_stopping_twice_cannot_signal_a_reused_pid(self):
        child = self.sleeper()
        result = child.stop()
        foreign = self.sleeper()
        self.assertIs(child.stop(), result)
        self.assertIsNone(foreign.exit_code())

    def test_finished_shell_allows_output_children_to_drain(self):
        output = self.folder / 'drained'
        source = "import sys,time;from pathlib import Path;time.sleep(0.15);Path(sys.argv[1]).write_text('complete')"
        leader = self.start(python('import subprocess,sys;subprocess.Popen(sys.argv[1:])',
                                   *python(source, output)))
        self.assertEqual(leader.wait(3), 0)
        leader.stop()
        self.assertEqual(output.read_text(), 'complete')
        self.assertEqual(living_group_members(leader.pid), [])

    def test_finished_leader_does_not_lose_its_live_descendant(self):
        ready = self.folder / 'descendant'
        source = ("import os,signal,sys,time;from pathlib import Path;"
                  "signal.signal(signal.SIGTERM,signal.SIG_IGN);"
                  "Path(sys.argv[1]).write_text(str(os.getpid()));time.sleep(60)")
        leader = self.start(python('import subprocess,sys;subprocess.Popen(sys.argv[1:])',
                                   *python(source, ready)))
        descendant = self.ready(ready)
        self.assertEqual(leader.wait(3), 0)
        self.assertIn(descendant, living_group_members(leader.pid))
        result = leader.stop(0.1, 1)
        self.assertTrue(result['forced'])
        self.assertEqual(living_group_members(leader.pid), [])

    def test_deadline_cleans_up_a_real_command_group(self):
        child = self.sleeper()  # Readiness barrier, not a timing assumption about Python startup.
        with self.assertRaises(DeadlineExceeded):
            with child:
                child.wait(0.1)
        self.assertFalse(Path(f'/proc/{child.pid}').exists())

    def test_capture_uses_a_file_and_keeps_actual_exit_status(self):
        code, text = command(python("print('actual child output');raise SystemExit(9)"),
                             self.env, capture=True, check=False)
        self.assertEqual(code, 9)
        self.assertEqual(text.strip(), 'actual child output')

    def test_checked_command_failure_is_not_waived(self):
        with self.assertRaisesRegex(RuntimeError, 'exit 6'):
            command(python('raise SystemExit(6)'), self.env)

    def test_successful_payload_is_preserved_after_intentional_teardown(self):
        emulator_group = self.sleeper()
        self.assertEqual(payload(python('raise SystemExit(0)'), self.env, emulator_group, 3), 0)
        self.assertIsNone(emulator_group.exit_code())
        self.assertTrue(emulator_group.stop()['reaped'])

    def test_failed_payload_stays_failed_while_emulator_is_stopped(self):
        emulator_group = self.sleeper()
        code = payload(python('raise SystemExit(17)'), self.env, emulator_group, 3)
        emulator_group.stop()
        self.assertEqual(code, 17)

    def test_emulator_process_death_aborts_and_reaps_inflight_payload(self):
        ready = self.folder / 'inflight'
        source = """
import sys,time
from pathlib import Path
ready=Path(sys.argv[1])
while not ready.exists() or not ready.read_text():
    time.sleep(0.01)
raise SystemExit(3)
"""
        emulator_group = self.start(python(source, ready))
        with self.assertRaisesRegex(RuntimeError, 'emulator exited unexpectedly'):
            payload(python("import os,sys,time;from pathlib import Path;"
                           "Path(sys.argv[1]).write_text(str(os.getpid()));time.sleep(60)", ready),
                    self.env, emulator_group, 3)
        pid = self.ready(ready)
        self.assertFalse(Path(f'/proc/{pid}').exists())

    def test_cancellation_is_nonzero_and_still_cleans_up_the_actual_child(self):
        ready = self.folder / 'cancelled-child'
        source = '''
import os,sys
sys.path.insert(0, str(__import__('pathlib').Path.cwd() / 'scripts'))
from run_owned_emulator import install_signal_handlers, command, Cancelled
install_signal_handlers()
try:
    command([sys.executable, '-c', "import os,sys,time;from pathlib import Path;Path(sys.argv[1]).write_text(str(os.getpid()));time.sleep(60)", sys.argv[1]], dict(os.environ), 30)
except Cancelled as error:
    raise SystemExit(128 + error.signum)
'''
        controller = self.start(python(source, ready))
        child_pid = self.ready(ready)
        os.kill(controller.pid, signal.SIGTERM)
        self.assertEqual(controller.wait(4), 128 + signal.SIGTERM)
        self.assertFalse(Path(f'/proc/{child_pid}').exists())

    def test_real_emulator_argv_keeps_hardware_and_original_fixture_options(self):
        argv = emulator_command(Path('/opt/android-sdk'), 'owned_api31', 5554)
        self.assertEqual(argv[:5], ['/opt/android-sdk/emulator/emulator', '-avd', 'owned_api31', '-port', '5554'])
        for key, value in (('-accel', 'on'), ('-gpu', 'swiftshader_indirect'),
                           ('-memory', '3072'), ('-cores', '2')):
            self.assertEqual(argv[argv.index(key) + 1], value)
        for value in ('-no-window', '-no-snapshot-save', '-noaudio', '-no-boot-anim'):
            self.assertIn(value, argv)

    def test_cli_rejects_an_unapproved_device_matrix_without_running_anything(self):
        result = subprocess.run([sys.executable, str(ROOT / 'scripts/run_owned_emulator.py'), '--api', '30'],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=3)
        self.assertEqual(result.returncode, 2)
        self.assertIn('invalid choice', result.stdout)


if __name__ == '__main__':
    unittest.main()
