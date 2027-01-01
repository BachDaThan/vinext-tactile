#!/usr/bin/env python3
"""Mutations of real workflow sources, not Android/application test replacements."""
import unittest
from check_workflow_contracts import ROOT, ROBOLECTRIC_SDKS, SDK_PREPARE, check


class WorkflowContractsTests(unittest.TestCase):
    def setUp(self):
        self.workflow = (ROOT / ".github/workflows/android.yml").read_text()
        self.kvm = (ROOT / "scripts/run_kvm_tests.sh").read_text()
        self.audit = (ROOT / "scripts/check_release_build.sh").read_text()
        self.gradle = (ROOT / "android/app/build.gradle.kts").read_text()

    def test_actual_sources_keep_all_guards_and_both_isolated_device_phases(self):
        self.assertEqual(check(self.workflow, self.kvm, self.audit), [])

    def test_colon_space_in_an_unquoted_step_name_is_not_valid_yaml(self):
        before = '"Two isolated phases: VPN without grants/Plugin, then enabled Tactile + companion"'
        self.assertIn(before, self.workflow)
        self.assertTrue(check(self.workflow.replace(before, before[1:-1]), self.kvm, self.audit))

    def test_each_pinned_runtime_and_compile_resource_sdk_is_required(self):
        for sdk, version in ROBOLECTRIC_SDKS.items():
            line = f'    {sdk} to "{version}",\n'
            self.assertIn(line, self.gradle)
            with self.subTest(sdk=sdk):
                self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace(line, "")))
        self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace('-i7"', '-i6"')))
        self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace('"4.14.1"', '"4.15"')))

    def test_sdks_cannot_collapse_to_the_highest_module_version_or_be_transitive(self):
        for before, after in (('configurations.create("robolectricSdk$sdk")', 'configurations.create("oneSdkOnly")'),
                              ('robolectricSdkVersions.map { (sdk, version) ->', 'robolectricSdkVersions.toList().takeLast(1).map { (sdk, version) ->'),
                              ('isCanBeResolved = true', 'isCanBeResolved = false'),
                              ('isTransitive = false', 'isTransitive = true'),
                              ('from(robolectricSdkConfigurations)', 'from(robolectricSdkConfigurations.last())')):
            self.assertIn(before, self.gradle)
            with self.subTest(mutation=before):
                self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace(before, after)))

    def test_sdk_staging_must_be_complete_readable_and_an_android_archive(self):
        for before, after in (('check(jars.map { it.name }.toSet() == expected)', 'check(jars.isNotEmpty())'),
                              ('file.canRead() && file.length() > 0', 'true'),
                              ('ZipFile(file).use', 'emptyList<Any>().forEach'),
                              ('jar.getEntry("android/app/Activity.class") != null', 'true'),
                              ('jar.getEntry("android/os/Build.class") != null', 'true'),
                              ('duplicatesStrategy = DuplicatesStrategy.FAIL', 'duplicatesStrategy = DuplicatesStrategy.INCLUDE')):
            self.assertIn(before, self.gradle)
            with self.subTest(mutation=before):
                self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace(before, after)))

    def test_test_worker_cannot_download_frameworks_or_narrow_the_sdk_matrix(self):
        for before, after in (('tasks.withType<Test>().configureEach {', 'tasks.withType<Sync>().configureEach {'),
                              ('dependsOn(prepareRobolectricSdks)', ''),
                              ('outputs.upToDateWhen { false }', 'outputs.upToDateWhen { true }'),
                              ('outputs.doNotCacheIf("Required unit gate must execute in this invocation") { true }', ''),
                              ('systemProperty("robolectric.offline", "true")', 'systemProperty("robolectric.offline", "false")'),
                              ('systemProperty("robolectric.dependency.dir", robolectricSdkDirectory.get().asFile.absolutePath)', ''),
                              ('systemProperty("robolectric.usePreinstrumentedJars", "true")', '')):
            self.assertIn(before, self.gradle)
            with self.subTest(mutation=before):
                self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle.replace(before, after)))
        for extra in ('systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")',
                      'systemProperty("robolectric.enabledSdks", "35")'):
            self.assertTrue(check(self.workflow, self.kvm, self.audit, gradle=self.gradle + extra))

    def test_framework_preparation_is_bounded_fail_closed_and_before_tests(self):
        prefix = 'set -euo pipefail\n          mkdir -p build/reports\n          ' + SDK_PREPARE
        execute = ':app:assembleDebug :plugin:assembleDebug :app:testDebugUnitTest'
        for mutation in (self.workflow.replace(SDK_PREPARE, 'echo not-prepared'),
                         self.workflow.replace('6m gradle -p android :app:prepareRobolectricSdks', '60m gradle -p android :app:prepareRobolectricSdks'),
                         self.workflow.replace(prefix, prefix.replace('set -euo pipefail', 'set -eu')),
                         self.workflow.replace(SDK_PREPARE, 'echo deferred').replace(execute, execute + '\n          ' + SDK_PREPARE)):
            self.assertTrue(check(mutation, self.kvm, self.audit))

    def test_framework_diagnostics_and_original_unit_deadlines_cannot_be_removed(self):
        for before, after in (('annotate_ci_failure.py build/reports/robolectric-sdks.log build/reports/tier2.log', 'annotate_ci_failure.py build/reports/tier2.log'),
                              ('timeout-minutes: 35', 'timeout-minutes: 95'),
                              ('20m gradle -p android', '60m gradle -p android')):
            self.assertIn(before, self.workflow)
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))
        self.assertTrue(check(self.workflow, self.kvm, self.audit,
                              gradle=self.gradle.replace('Duration.ofMinutes(12)', 'Duration.ofMinutes(120)')))

    def test_unbounded_emulator_action_or_larger_timeout_or_missing_matrix_is_rejected(self):
        for before, after in (("python3 scripts/run_owned_emulator.py --api", "reactivecircus/android-emulator-runner@v2 --api"),
                              ("timeout-minutes: 40", "timeout-minutes: 90"),
                              ("api: [31, 35]", "api: [35]"),
                              ("system-images;android-${{ matrix.api }};google_apis;x86_64", "system-images;android-35;google_apis;x86_64")):
            self.assertIn(before, self.workflow)
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))

    def test_losing_process_ownership_or_skipping_real_payload_is_rejected(self):
        runner = (ROOT / "scripts/run_owned_emulator.py").read_text()
        for before, after in (("start_new_session=True", "start_new_session=False"),
                              ("os.WNOWAIT", "0"),
                              ("os.killpg(self.pid, signum)", "pass"),
                              ("payload(['bash', 'scripts/run_kvm_tests.sh']", "payload(['echo', 'not-run']"),
                              ("self.process.wait(timeout=kill_seconds)", "0")):
            self.assertIn(before, runner)
            self.assertTrue(check(self.workflow, self.kvm, self.audit, runner.replace(before, after)))

    def test_automatic_or_non_main_or_default_on_publication_is_rejected(self):
        for before, after in ((" && github.event_name == 'workflow_dispatch'", ""),
                              ("github.ref == 'refs/heads/main' && ", ""),
                              (" && inputs.publish_release", ""), ("default: false", "default: true")):
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))

    def test_missing_or_waived_tiers_are_rejected(self):
        for before, after in (("needs: [tier1-native-digital-twin, tier2-robolectric, tier3-kvm-emulator]", "needs: [tier1-native-digital-twin]"),
                              ("    runs-on: ubuntu-latest", "    runs-on: ubuntu-latest\n    continue-on-error: true"),
                              ("permissions:\n  contents: read", "permissions:\n  contents: write")):
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))

    def test_missing_existing_key_checks_or_generation_in_release_job_is_rejected(self):
        for mutation in (self.workflow.replace("java scripts/verify_keystore.java", "echo not-verified"),
                         self.workflow.replace("KEYSTORE_BASE64:?Configure existing PKCS12 signing keystore", "KEYSTORE_BASE64:-fallback"),
                         self.workflow + "\n      - run: keytool -genkeypair\n"):
            self.assertTrue(check(mutation, self.kvm, self.audit))

    def test_old_tag_overwrite_stale_main_or_reused_tag_is_rejected(self):
        for before, after in (("tag_name: v2.3.1", "tag_name: v2.3.0"),
                              ("refs/tags/v2.3.1", "refs/tags/v2.3.0"),
                              ("overwrite_files: false", "overwrite_files: true"),
                              ('test -z "$EXISTING"', 'echo "$EXISTING"'),
                              ('test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$GITHUB_SHA"', "echo skip-freshness")):
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))

    def test_omitting_companion_build_audit_or_publishing_test_identity_is_rejected(self):
        for before, after in ((":app:assembleRelease :plugin:assembleRelease", ":app:assembleRelease"),
                              ("--plugin ViNext-Tactile-GuardPlugin-release.apk", "")):
            self.assertTrue(check(self.workflow.replace(before, after), self.kvm, self.audit))
            self.assertTrue(check(self.workflow, self.kvm, self.audit.replace(before, after)))
        self.assertTrue(check(self.workflow, self.kvm, self.audit + "\ngh release upload ci-audit-only.apk\n"))
        self.assertTrue(check(self.workflow.replace("            tactile_rules.wasm.vnm1\n", ""), self.kvm, self.audit))

    def test_grants_before_vpn_or_missing_exact_phase_gates_cannot_certify_independence(self):
        for mutation in (":plugin:installDebug\n" + self.kvm,
                         "adb shell appops set com.vinext.tactile SYSTEM_ALERT_WINDOW allow\n" + self.kvm,
                         self.kvm.replace("--suite gate-device", "--suite instrumented"),
                         self.kvm.replace("shutil.rmtree(source)", "pass"),
                         self.kvm.replace("require_one_replay build/reports/kvm-tactile-39c.log", "echo replay-not-run")):
            self.assertTrue(check(self.workflow, mutation, self.audit))


if __name__ == "__main__":
    unittest.main()
