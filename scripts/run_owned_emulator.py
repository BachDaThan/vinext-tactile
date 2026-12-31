#!/usr/bin/env python3
"""Linux KVM lifecycle with owned process groups, not an Android test substitute.

The emulator's console is not a reliable shutdown channel: the previous action
waited forever for `adb emu kill` after every device/replay/host assertion passed.
Start the actual emulator ourselves, retain its PID until teardown, stop its own
process group through the kernel and verify/reap it within bounded deadlines.
Never kill an unrelated emulator/ADB server, retry tests, or waive their status.
"""
import argparse
from contextlib import nullcontext
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parent.parent
TERM_SECONDS = 2.0
KILL_SECONDS = 2.0
CANCEL_REQUESTED = None


class DeadlineExceeded(RuntimeError):
    pass


class Cancelled(RuntimeError):
    def __init__(self, signum):
        self.signum = signum
        super().__init__(f"cancelled by signal {signum}")


def install_signal_handlers():
    global CANCEL_REQUESTED
    CANCEL_REQUESTED = None

    def cancel(signum, _frame):
        global CANCEL_REQUESTED
        # Record, do not asynchronously raise between Popen and owner registration.
        # Wait loops observe this request; cleanup itself must finish boundedly.
        if CANCEL_REQUESTED is None:
            CANCEL_REQUESTED = signum

    for signum in (signal.SIGINT, signal.SIGTERM):
        signal.signal(signum, cancel)


def check_cancellation():
    if CANCEL_REQUESTED is not None:
        raise Cancelled(CANCEL_REQUESTED)


def living_group_members(pgid):
    """Ignore dead/zombie members; their leader is reaped only after group stop."""
    members = []
    for entry in Path('/proc').iterdir():
        if not entry.name.isdecimal():
            continue
        try:
            # A comm may contain spaces/parentheses. Fields after its LAST ')' are
            # state, ppid, pgrp, ...; do not split the complete stat line by space.
            fields = (entry / 'stat').read_text().rsplit(')', 1)[1].split()
            if int(fields[2]) == pgid and fields[0] not in ('Z', 'X'):
                members.append(int(entry.name))
        except (FileNotFoundError, ProcessLookupError, PermissionError):
            continue
    return members


class OwnedProcess:
    """A new session's Popen leader pins the process-group ID until final reap."""
    def __init__(self, argv, *, env=None, stdin=subprocess.DEVNULL, stdout=None):
        self.process = subprocess.Popen(argv, cwd=ROOT, env=env, stdin=stdin,
                                        stdout=stdout, stderr=subprocess.STDOUT,
                                        start_new_session=True)
        self.pid = self.process.pid
        self.result = None

    def exit_code(self):
        # Popen.poll()/wait() would reap a finished leader before its descendants
        # are stopped, allowing PID/group-ID reuse. WNOWAIT keeps ownership pinned.
        info = os.waitid(os.P_PID, self.pid, os.WEXITED | os.WNOHANG | os.WNOWAIT)
        if info is None:
            return None
        return info.si_status if info.si_code == os.CLD_EXITED else -info.si_status

    def wait(self, seconds, *, health=None):
        end = time.monotonic() + seconds
        while True:
            check_cancellation()
            if health is not None:
                health()
            code = self.exit_code()
            if code is not None:
                return code
            if time.monotonic() >= end:
                raise DeadlineExceeded(f"process {self.pid} exceeded {seconds:g}s")
            time.sleep(min(0.05, max(0, end - time.monotonic())))

    def stop(self, term_seconds=TERM_SECONDS, kill_seconds=KILL_SECONDS):
        if self.result is not None:
            return self.result  # Never signal a reaped/reused PID on a second close.
        if self.pid == os.getpgrp() or os.getpgid(self.pid) != self.pid:
            raise RuntimeError('refusing to signal a process group not owned by this runner')

        def send(signum):
            try:
                os.killpg(self.pid, signum)
            except ProcessLookupError:
                pass

        def wait_quiet(seconds):
            end = time.monotonic() + seconds
            while living_group_members(self.pid):
                if time.monotonic() >= end:
                    return False
                time.sleep(min(0.025, max(0, end - time.monotonic())))
            return True

        # A successful shell can exit just before its tee/process-substitution
        # drains stdout. Let those children finish naturally before signalling.
        quiet = self.exit_code() is not None and wait_quiet(0.5)
        forced = False
        if not quiet:
            send(signal.SIGTERM)
            forced = not wait_quiet(term_seconds)
        if forced:
            send(signal.SIGKILL)
            if not wait_quiet(kill_seconds):
                raise RuntimeError(f'owned group {self.pid} still has live processes after SIGKILL')
        code = self.process.wait(timeout=kill_seconds)
        self.result = {'pid': self.pid, 'forced': forced, 'reaped': True, 'exit_code': code}
        return self.result

    def __enter__(self):
        return self

    def __exit__(self, kind, error, traceback):
        try:
            self.stop()
        except Exception as cleanup_error:
            if error is None:
                raise
            # Cleanup must not turn an original test failure/cancellation into PASS.
            print(f'::error::Secondary process cleanup failure: {cleanup_error}', flush=True)
            if hasattr(error, 'add_note'):
                error.add_note(str(cleanup_error))
        return False


def command(argv, env, seconds=15, *, capture=False, stdin=subprocess.DEVNULL, check=True):
    check_cancellation()
    with (tempfile.TemporaryFile() if capture else nullcontext(None)) as output:
        with OwnedProcess(argv, env=env, stdin=stdin, stdout=output) as child:
            code = child.wait(seconds)
            if check and code != 0:
                raise RuntimeError(f'{argv[0]} failed with exit {code}')
            text = ''
            if capture:
                output.seek(0)
                text = output.read(64 * 1024).decode(errors='replace')
            return code, text


def payload(argv, env, emulator, seconds=1_200):
    def require_emulator():
        code = emulator.exit_code()
        if code is not None:
            raise RuntimeError(f'emulator exited unexpectedly before teardown (exit={code})')

    require_emulator()
    with OwnedProcess(argv, env=env) as tests:
        code = tests.wait(seconds, health=require_emulator)
        require_emulator()
        return code  # The complete unchanged run_kvm_tests.sh is the device gate.


def emulator_command(sdk, name, port):
    return [str(sdk / 'emulator/emulator'), '-avd', name, '-port', str(port),
            '-accel', 'on', '-no-snapshot-save', '-no-window', '-gpu', 'swiftshader_indirect',
            '-noaudio', '-no-boot-anim', '-camera-back', 'none', '-memory', '3072', '-cores', '2']


def preflight():
    if not sys.platform.startswith('linux') or not hasattr(os, 'WNOWAIT'):
        raise RuntimeError('owned KVM runner requires Linux /proc and waitid(WNOWAIT)')
    kvm = Path('/dev/kvm')
    if not kvm.is_char_device() or not os.access(kvm, os.R_OK | os.W_OK):
        raise RuntimeError('hardware /dev/kvm is mandatory; no software-emulation fallback')
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or '/usr/local/lib/android/sdk')
    for path in (sdk / 'emulator/emulator', sdk / 'platform-tools/adb'):
        if not path.is_file() or not os.access(path, os.X_OK):
            raise RuntimeError(f'missing executable {path}')
    avdmanager = shutil.which('avdmanager')
    if avdmanager is None:
        raise RuntimeError('avdmanager missing; run setup_android_ci.sh first')
    # Refuse a port already used by somebody else; cleanup never looks up arbitrary
    # emulator PIDs by port/name or calls kill-server/pkill/killall.
    for port in (5554, 5555):
        with socket.socket() as probe:
            probe.bind(('127.0.0.1', port))
    return sdk, avdmanager


def wait_boot(emulator, adb, env, seconds=300):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        check_cancellation()
        if emulator.exit_code() is not None:
            raise RuntimeError('emulator exited during boot; see emulator-console.log')
        code, text = command([adb, 'shell', 'getprop', 'sys.boot_completed'], env,
                             min(10, max(0.1, end - time.monotonic())), capture=True, check=False)
        if code == 0 and text.strip() == '1':
            return
        time.sleep(min(1, max(0, end - time.monotonic())))
    raise DeadlineExceeded(f'emulator did not boot within {seconds}s')


def run(api):
    reports = ROOT / 'build/reports'
    reports.mkdir(parents=True, exist_ok=True)
    evidence = {'api': api, 'serial': 'emulator-5554', 'tests_exit_code': None,
                'cleanup': None, 'result': 'incomplete'}
    result = 2
    (reports / 'emulator-console.log').write_bytes(b'')  # Do not print a stale earlier boot on preflight failure.
    try:
        sdk, avdmanager = preflight()
        adb = str(sdk / 'platform-tools/adb')
        with tempfile.TemporaryDirectory(prefix=f'tactile-avd-{api}-', dir=os.environ.get('RUNNER_TEMP')) as avdhome:
            env = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk),
                       ANDROID_AVD_HOME=avdhome, ANDROID_SERIAL='emulator-5554', EMULATOR_PORT='5554')
            name = f'tactile_api_{api}'
            print(f'[kvm-runner] create api={api} profile=pixel_6 serial=emulator-5554', flush=True)
            with tempfile.TemporaryFile() as answer:
                answer.write(b'no\n')
                answer.seek(0)
                command([avdmanager, 'create', 'avd', '--force', '--name', name,
                         '--package', f'system-images;android-{api};google_apis;x86_64', '--device', 'pixel_6'],
                        env, 120, stdin=answer)
            config = Path(avdhome) / f'{name}.avd/config.ini'
            with config.open('a') as file:
                file.write('\nhw.cpu.ncore=2\nhw.ramSize=3072\n')
            command([adb, 'start-server'], env)
            with (reports / 'emulator-console.log').open('wb') as console:
                emulator = OwnedProcess(emulator_command(sdk, name, 5554), env=env, stdout=console)
                evidence['emulator_pid'] = emulator.pid
                try:
                    print(f'[kvm-runner] boot owned_pid={emulator.pid} deadline=300s', flush=True)
                    wait_boot(emulator, adb, env)
                    _, reported = command([adb, 'shell', 'getprop', 'ro.build.version.sdk'], env, capture=True)
                    if reported.strip() != str(api):
                        raise RuntimeError(f'booted SDK {reported.strip()!r} does not match required API{api}')
                    evidence['device_api'] = api
                    command([adb, 'shell', 'input', 'keyevent', '82'], env)
                    for setting in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
                        command([adb, 'shell', 'settings', 'put', 'global', setting, '0.0'], env)
                    print('[kvm-runner] run unchanged device/replay/host gates once; deadline=1200s', flush=True)
                    result = payload(['bash', 'scripts/run_kvm_tests.sh'], env, emulator)
                    evidence['tests_exit_code'] = result
                finally:
                    print('[kvm-runner] stop owned emulator group via kernel (no console shutdown)', flush=True)
                    evidence['cleanup'] = emulator.stop()
                    print('[kvm-runner] teardown=' + json.dumps(evidence['cleanup']), flush=True)
                    if evidence['cleanup']['forced']:
                        print('::warning::Owned emulator required SIGKILL after SIGTERM grace; group is now quiet and leader reaped. Test status is not waived.', flush=True)
    except Cancelled as error:
        result = 128 + error.signum
        evidence['error'] = str(error)
        print(f'::error::{error}', flush=True)
    except DeadlineExceeded as error:
        result = 124
        evidence['error'] = str(error)
        print(f'::error::{error}', flush=True)
    except Exception as error:
        if result == 0:
            result = 1
        evidence['error'] = str(error)
        print(f'::error::{error}', flush=True)
    if CANCEL_REQUESTED is not None:
        result = 128 + CANCEL_REQUESTED
        evidence['error'] = f'cancelled by signal {CANCEL_REQUESTED}'
    result = result if result >= 0 else 128 - result
    evidence['result'] = 'success' if result == 0 else 'failure'
    evidence['exit_code'] = result
    (reports / 'emulator-lifecycle.json').write_text(json.dumps(evidence, indent=2) + '\n')
    if result != 0:
        path = reports / 'emulator-console.log'
        if path.is_file():
            print('Emulator diagnostic tail (not a device PASS):', flush=True)
            with path.open('rb') as file:
                file.seek(max(0, path.stat().st_size - 16_384))
                print('\n'.join(file.read().decode(errors='replace').splitlines()[-35:]), flush=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--api', type=int, choices=(31, 35), required=True)
    args = parser.parse_args()
    install_signal_handlers()
    return run(args.api)


if __name__ == '__main__':
    sys.exit(main())
