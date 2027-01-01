#!/usr/bin/env python3
"""Source-only release/phase guard checks; not a CI run or APK/device result."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# DefaultSdkProvider at Robolectric4.14.1 commit2659448b; reviewed against every
# @Config SDK in the real unit inventory, plus its API35 compile-resource SDK.
ROBOLECTRIC_SDKS = {
    26: "8.0.0_r4-robolectric-r1-i7",
    30: "11-robolectric-6757853-i7",
    31: "12-robolectric-7732740-i7",
    34: "14-robolectric-10818077-i7",
    35: "15-robolectric-12650502-i7",
}
SDK_PREPARE = "timeout --signal=TERM --kill-after=30s 6m gradle -p android :app:prepareRobolectricSdks --no-daemon --stacktrace 2>&1 | tee build/reports/robolectric-sdks.log"


def check(workflow, kvm, audit, runner=None, gradle=None):
    errors = []

    def need(condition, message):
        if not condition:
            errors.append(message)

    for line in workflow.splitlines():
        name = re.fullmatch(r"\s*(?:-\s+)?name:\s+(.*)", line)
        if name:
            value = name.group(1).strip()
            need(": " not in value or value.startswith(('"', "'")),
                 "YAML step/job names containing colon-space must be quoted")

    match = re.search(r"^  release-apk:\n(.*?)(?=^  [\w-]+:\n|\Z)", workflow, re.M | re.S)
    release = match.group(1) if match else ""
    need(bool(release), "Missing manual release job")
    need("        default: false\n" in workflow, "Publication input must default false")
    need("permissions:\n  contents: read\n" in workflow, "Default token must be read-only")
    guard = "    if: github.ref == 'refs/heads/main' && github.event_name == 'workflow_dispatch' && inputs.publish_release\n"
    need(guard in release, "Publish requires explicit dispatch + main + affirmative input")
    need("    needs: [tier1-native-digital-twin, tier2-robolectric, tier3-kvm-emulator]\n" in release,
         "Release must depend on all three successful tiers")
    need("continue-on-error" not in workflow, "Required checks cannot be waived")
    need("      group: release-v231\n      cancel-in-progress: false\n" in release, "Serialize the new release")
    for token in ("KEYSTORE_BASE64:?Configure existing PKCS12 signing keystore", "KEYSTORE_PASSWORD:?Configure KEYSTORE_PASSWORD",
                  "KEY_ALIAS:?Configure KEY_ALIAS", "java scripts/verify_keystore.java", "JDK17 requires storePassword == keyPassword"):
        need(token in release, "Missing existing-key validation: " + token)
    need("-genkey" not in release and "generate_keystore" not in release, "No production identity generation")
    need("          tag_name: v2.3.1\n" in release and "refs/tags/v2.3.1" in release and "refs/tags/v2.3.0" not in release,
         "Only the new version tag may be published")
    need('          test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$GITHUB_SHA"\n' in release,
         "Refuse stale main before publication")
    need('          test -z "$EXISTING"\n' in release, "Refuse any pre-existing version tag")
    need("          overwrite_files: false\n" in release, "Published assets must not be overwritten")
    need("          target_commitish: ${{ github.sha }}\n" in release, "Publish the exact tested source")
    for text, label in ((workflow, "workflow"), (audit, "audit helper")):
        need(":app:assembleRelease :plugin:assembleRelease" in text, label + " must build both release APKs")
        need("verify_release_apks.py --plugin ViNext-Tactile-GuardPlugin-release.apk" in text,
             label + " must audit both APKs/certificate agreement")
    need("            ViNext-Tactile-Core-release.apk\n            ViNext-Tactile-GuardPlugin-release.apk\n" in release,
         "Publish the restored Core and optional companion together")
    need("cp android/app/src/main/assets/tactile_rules.{wasm,wasm.vnm1,slhdsa.pub} ." in release,
         "Restored OTA must ship the already-verified bundled assets, not regenerate a trust anchor")
    for asset in ("tactile_rules.wasm", "tactile_rules.wasm.vnm1", "tactile_rules.slhdsa.pub"):
        need("            " + asset + "\n" in release, "Missing manual OTA release asset: " + asset)
    need(":app:assembleDebug :plugin:assembleDebug :app:testDebugUnitTest" in workflow,
         "Unit tier must build both modules and execute Core tests")
    need("--suite unit" in workflow and "check_release_build.sh" in workflow, "Exact unit and real APK gates required")
    need("gh release" not in audit and "action-gh-release" not in audit, "Disposable CI identity must never publish")

    # These are source guards, not proof that Gradle resolved/executed Android.
    if gradle is None:
        gradle = (ROOT / "android/app/build.gradle.kts").read_text()
    sdk_map = re.search(r"^val robolectricSdkVersions = linkedMapOf\(\n(.*?)^\)", gradle, re.M | re.S)
    pairs = re.findall(r'^\s+(\d+) to "([^"]+)",$', sdk_map.group(1), re.M) if sdk_map else []
    need(len(pairs) == len(ROBOLECTRIC_SDKS) and {int(k): v for k, v in pairs} == ROBOLECTRIC_SDKS,
         "Stage every exact SDK26/30/31/34/35 i7 artifact, including compile resources")
    for token in ('val robolectricVersion = "4.14.1"', 'testImplementation("org.robolectric:robolectric:$robolectricVersion")',
                  'robolectricSdkVersions.map { (sdk, version) ->', 'configurations.create("robolectricSdk$sdk")',
                  'isCanBeConsumed = false', 'isCanBeResolved = true', 'isTransitive = false',
                  'dependencies.add(configuration.name, "org.robolectric:android-all-instrumented:$version")',
                  'tasks.registering(Sync::class)', 'from(robolectricSdkConfigurations)', 'into(robolectricSdkDirectory)',
                  'duplicatesStrategy = DuplicatesStrategy.FAIL', 'check(jars.map { it.name }.toSet() == expected)',
                  'file.canRead() && file.length() > 0', 'ZipFile(file).use',
                  'jar.getEntry("android/app/Activity.class") != null', 'jar.getEntry("android/os/Build.class") != null'):
        need(token in gradle, "Missing pinned/cacheable/complete SDK staging contract: " + token)
    need('tasks.withType<Test>().configureEach {' in gradle, "Configure the real Gradle unit tasks")
    unit_task = gradle.split('tasks.withType<Test>().configureEach {', 1)[-1]
    for token in ('dependsOn(prepareRobolectricSdks)', 'systemProperty("robolectric.offline", "true")',
                 'outputs.upToDateWhen { false }',
                 'outputs.doNotCacheIf("Required unit gate must execute in this invocation") { true }',
                  'systemProperty("robolectric.dependency.dir", robolectricSdkDirectory.get().asFile.absolutePath)',
                  'systemProperty("robolectric.usePreinstrumentedJars", "true")', 'timeout.set(Duration.ofMinutes(12))'):
        need(token in unit_task, "Unit tests must retain offline SDK resolution, full preparation and deadline: " + token)
    need('robolectric.dependency.repo.url' not in gradle and 'robolectric.enabledSdks' not in gradle,
         "Do not restore test-time framework downloads or narrow the SDK matrix")
    tier2_match = re.search(r"^  tier2-robolectric:\n(.*?)(?=^  [\w-]+:\n|\Z)", workflow, re.M | re.S)
    tier2 = tier2_match.group(1) if tier2_match else ""
    prepare = tier2.find(SDK_PREPARE)
    execute = tier2.find(':app:assembleDebug :plugin:assembleDebug :app:testDebugUnitTest')
    need(0 <= prepare < execute, "Bounded cached SDK preparation must precede unchanged full unit execution")
    need('set -euo pipefail\n          mkdir -p build/reports\n          ' + SDK_PREPARE in tier2,
         "SDK preparation must propagate download/tee failures, never claim test PASS")
    need('annotate_ci_failure.py build/reports/robolectric-sdks.log build/reports/tier2.log' in tier2,
         "Retain explicit framework acquisition diagnostics")
    need('    timeout-minutes: 35\n' in tier2 and 'timeout --signal=TERM --kill-after=30s 20m gradle' in tier2,
         "Do not inflate the unit job or execution timeout")

    # Lifecycle ownership is part of CI correctness, not a reason to waive tests.
    tier3_match = re.search(r"^  tier3-kvm-emulator:\n(.*?)(?=^  [\w-]+:\n|\Z)", workflow, re.M | re.S)
    tier3 = tier3_match.group(1) if tier3_match else ""
    need("    timeout-minutes: 40\n" in tier3, "Do not inflate the whole KVM job timeout")
    need("        api: [31, 35]\n" in tier3, "Keep both real-device API31/35 gates")
    need("reactivecircus/android-emulator-runner" not in workflow,
         "Do not restore the unbounded console-based emulator teardown")
    need("python3 scripts/run_owned_emulator.py --api ${{ matrix.api }}" in tier3 and
         "set -euo pipefail" in tier3 and "tee build/reports/emulator-runner.log" in tier3,
         "Owned emulator runner must propagate status and retain lifecycle logs")
    need('"system-images;android-${{ matrix.api }};google_apis;x86_64"' in tier3,
         "Install both selected real x86_64 google_apis system images")
    if runner is None:
        runner = (ROOT / "scripts/run_owned_emulator.py").read_text()
    for token in ("start_new_session=True", "os.WNOWAIT", "os.killpg(self.pid, signum)",
                  "signal.SIGTERM", "signal.SIGKILL", "self.process.wait(timeout=kill_seconds)",
                  "payload(['bash', 'scripts/run_kvm_tests.sh']", "evidence['tests_exit_code'] = result",
                  "'cleanup': None", "emulator-lifecycle.json", "'-accel', 'on'", "'-gpu', 'swiftshader_indirect'"):
        need(token in runner, "Missing real owned-process lifecycle contract: " + token)
    need("emu kill" not in runner.split('import argparse', 1)[-1],
         "Teardown must not depend on the hung emulator console")
    need("scripts/test_owned_emulator.py" in (ROOT / "Makefile").read_text(),
         "Real host process lifecycle regressions must run in Tier1")

    first = kvm.find("-Pandroid.testInstrumentationRunnerArguments.class=com.vinext.tactile.StandaloneVpnGateInstrumentedTest")
    second = kvm.find("-Pandroid.testInstrumentationRunnerArguments.class=com.vinext.tactile.TactileInstrumentedTest")
    plugin = kvm.find(":plugin:installDebug")
    need(0 <= first < plugin < second, "No-grant VPN phase must precede companion installation/Tactile phase")
    for token in ("appops set com.vinext.tactile SYSTEM_ALERT_WINDOW allow",
                  "appops set com.vinext.tactile GET_USAGE_STATS allow",
                  "pm grant com.vinext.tactile android.permission.POST_NOTIFICATIONS",
                  "settings put secure enabled_accessibility_services com.vinext.tactile.plugin"):
        need(kvm.find(token) > first, "Tactile grant must not precede no-grant VPN phase: " + token)
    for suite in ("gate-device", "tactile-device", "instrumented"):
        need("check_android_results.py --suite " + suite in kvm, "Missing exact device phase report: " + suite)
    for token in ("capture_phase_xml gate", "capture_phase_xml tactile", "shutil.rmtree(source)",
                  "#hardwareCardReadsOsBatteryAndStartsNoBackgroundComponents", "#serviceWarnsAt39CWithoutRepeatedPulsesAndSurvivesBackground",
                  "require_one_replay build/reports/kvm-39c.log", "require_one_replay build/reports/kvm-tactile-39c.log",
                  "bash scripts/uinput_touch_injector.sh"):
        need(token in kvm, "Missing isolated/fresh XML or preserved OS scenario: " + token)
    return errors


def main():
    errors = check((ROOT / ".github/workflows/android.yml").read_text(),
                   (ROOT / "scripts/run_kvm_tests.sh").read_text(),
                   (ROOT / "scripts/check_release_build.sh").read_text())
    if errors:
        raise SystemExit("\n".join(errors))
    print("[PASS] Workflow source guards only; no workflow/device/APK executed")


if __name__ == "__main__":
    main()
