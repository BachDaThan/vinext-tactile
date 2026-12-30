#!/usr/bin/env python3
"""aapt2 parser/contract fixtures. These are NOT evidence of an executed APK audit."""
import re
import unittest
from verify_release_apks import (
    ANDROID, BRIDGE, CORE_PERMISSIONS, PACKAGES, ROOT, VERSIONS,
    integer_value, verify_manifest, verify_network_security, verify_window_content, xmltree,
)


def manifest(label="Core", code=None, version=None, level="0x00000002"):
    code = str(VERSIONS[label][0]) if code is None else code
    version = VERSIONS[label][1] if version is None else version
    text = f'''N: android=http://schemas.android.com/apk/res/android (line=1)
  E: manifest (line=1)
    A: {ANDROID}versionCode(0x0101021b)={code}
    A: {ANDROID}versionName(0x0101021c)="{version}"
    A: package="{PACKAGES[label]}"
'''
    if label == "GuardPlugin":
        return text + f'''    E: permission (line=3)
      A: {ANDROID}name="{BRIDGE}"
      A: {ANDROID}protectionLevel={level}
    E: uses-permission (line=6)
      A: {ANDROID}name="{BRIDGE}"
'''
    text += f'''    E: uses-sdk
      A: {ANDROID}minSdkVersion=26
      A: {ANDROID}targetSdkVersion=36
'''
    for permission in sorted(CORE_PERMISSIONS):
        text += f'    E: uses-permission\n      A: {ANDROID}name="{permission}"\n'
    return text + f'''    E: queries
      E: intent
        E: action
          A: {ANDROID}name="android.intent.action.MAIN"
        E: category
          A: {ANDROID}name="android.intent.category.LAUNCHER"
      E: intent
        E: action
          A: {ANDROID}name="android.intent.action.VIEW"
        E: category
          A: {ANDROID}name="android.intent.category.BROWSABLE"
        E: data
          A: {ANDROID}scheme="https"
      E: package
        A: {ANDROID}name="ch.protonvpn.android"
    E: application
      A: {ANDROID}allowBackup=false
      A: {ANDROID}usesCleartextTraffic=false
      A: {ANDROID}networkSecurityConfig=@0x7f150001
      E: activity
        A: {ANDROID}name=".ui.MainActivity"
        A: {ANDROID}exported=true
        E: intent-filter
          E: action
            A: {ANDROID}name="android.intent.action.MAIN"
          E: category
            A: {ANDROID}name="android.intent.category.LAUNCHER"
      E: activity
        A: {ANDROID}name=".ui.VpnGateActivity"
        A: {ANDROID}exported=true
        A: {ANDROID}excludeFromRecents=true
'''


def config(value="false"):
    return f'''E: accessibility-service
  A: {ANDROID}canRetrieveWindowContent={value}
'''


def network_security(host="ip-api.com", base="false", subdomains="false"):
    return f'''E: network-security-config
  E: base-config
    A: cleartextTrafficPermitted={base}
  E: domain-config
    A: cleartextTrafficPermitted=true
    E: domain
      A: includeSubdomains={subdomains}
      T: '{host}'
'''


class ReleaseMetadataTests(unittest.TestCase):
    def test_decimal_aapt2_value_reproduces_old_hex_only_bug(self):
        dump = manifest()
        self.assertIsNone(re.search(r'versionCode.*0x0*7\b', dump))
        self.assertEqual(verify_manifest("Core", dump)["versionCode"], 7)

    def test_core_and_archived_plugin_have_independent_versions(self):
        for label in PACKAGES:
            version = VERSIONS[label][0]
            for code in (str(version), hex(version), f"0x{version:08x}", f'{version} (Raw: "{version}")'):
                result = verify_manifest(label, manifest(label, code))
                self.assertEqual(result, dict(package=PACKAGES[label], versionCode=version, versionName=VERSIONS[label][1]))

    def test_gradle_versions_match_the_audit(self):
        for label, module in (("Core", "app"), ("GuardPlugin", "plugin")):
            text = (ROOT / f"android/{module}/build.gradle.kts").read_text()
            self.assertEqual(re.findall(r'^\s*versionCode\s*=\s*(\d+)\s*$', text, re.M), [str(VERSIONS[label][0])])
            self.assertEqual(re.findall(r'^\s*versionName\s*=\s*"([^"]+)"\s*$', text, re.M), [VERSIONS[label][1]])

    def test_wrong_or_absent_version_is_not_accepted(self):
        for dump in (manifest(code="6"), manifest(code="16"), manifest(version="2.2.0"),
                     manifest().replace(f'    A: {ANDROID}versionCode(0x0101021b)=7\n', ""),
                     manifest().replace('="2.3.0"', '="2.2.0" (Raw: "2.3.0")'), manifest(version="2.3.0-beta")):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                verify_manifest("Core", dump)

    def test_resource_identifier_cannot_masquerade_as_version_value(self):
        dump = manifest(code="6").replace("versionCode(0x0101021b)", "versionCode(0x00000007)")
        with self.assertRaises(ValueError):
            verify_manifest("Core", dump)
        for value in ("true", "false", "@0x00000007", '"7"'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                integer_value(value)

    def test_wrong_package_and_non_signature_legacy_bridge_are_rejected(self):
        with self.assertRaises(ValueError):
            verify_manifest("GuardPlugin", manifest("Core"))
        for level in ("0", "1", "3", "0x12"):
            with self.subTest(level=level), self.assertRaises(ValueError):
                verify_manifest("GuardPlugin", manifest("GuardPlugin", level=level))

    def test_legacy_signature_level_must_belong_to_bridge_declaration(self):
        dump = manifest("GuardPlugin", level="0").replace(
            '    E: uses-permission',
            f'    E: permission\n      A: {ANDROID}name="unrelated"\n'
            f'      A: {ANDROID}protectionLevel=2\n    E: uses-permission')
        with self.assertRaises(ValueError):
            verify_manifest("GuardPlugin", dump)

    def test_core_rejects_every_extra_permission_including_old_bridge(self):
        for permission in (BRIDGE, "android.permission.QUERY_ALL_PACKAGES", "android.permission.BIND_ACCESSIBILITY_SERVICE",
                           "android.permission.FOREGROUND_SERVICE", "android.permission.SYSTEM_ALERT_WINDOW"):
            dump = manifest() + f'    E: uses-permission\n      A: {ANDROID}name="{permission}"\n'
            with self.subTest(permission=permission), self.assertRaises(ValueError):
                verify_manifest("Core", dump)
        with self.assertRaises(ValueError):
            verify_manifest("Core", manifest() + f'    E: permission\n      A: {ANDROID}name="{BRIDGE}"\n')

    def test_no_background_or_aliased_components_can_reenter_core(self):
        for component in ("service", "receiver", "provider", "activity-alias"):
            with self.subTest(component=component), self.assertRaises(ValueError):
                verify_manifest("Core", manifest() + f'      E: {component}\n        A: {ANDROID}name="legacy.Component"\n')

    def test_gate_activity_and_explicit_export_are_required(self):
        for dump in (manifest().replace(".ui.VpnGateActivity", ".ui.DirectLauncher"),
                     manifest().replace(f'{ANDROID}exported=true', f'{ANDROID}exported=false'),
                     manifest().replace(f'{ANDROID}excludeFromRecents=true', f'{ANDROID}excludeFromRecents=false')):
            with self.assertRaises(ValueError):
                verify_manifest("Core", dump)

    def test_backup_global_cleartext_or_missing_scoped_config_fails(self):
        for key in ("allowBackup", "usesCleartextTraffic"):
            with self.subTest(key=key), self.assertRaises(ValueError):
                verify_manifest("Core", manifest().replace(f'{key}=false', f'{key}=true'))
        with self.assertRaises(ValueError):
            verify_manifest("Core", manifest().replace("networkSecurityConfig", "unrelated"))

    def test_core_sdk_and_production_application_cannot_regain_startup_hooks(self):
        for dump in (manifest().replace("minSdkVersion=26", "minSdkVersion=25"),
                     manifest().replace("targetSdkVersion=36", "targetSdkVersion=35"),
                     manifest().replace("    E: application", f'    E: application\n      A: {ANDROID}name="legacy.StartupApp"'),
                     manifest().replace("    E: application", f'    E: application\n      A: {ANDROID}debuggable=true'),
                     manifest().replace("    E: application", f'    E: application\n      A: {ANDROID}testOnly=true')):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                verify_manifest("Core", dump)

    def test_launcher_filter_is_exact_and_gate_is_explicit_intent_only(self):
        for dump in (manifest().replace("        E: intent-filter", "        E: unrelated"),
                     manifest().replace("            A: " + ANDROID + 'name="android.intent.action.MAIN"',
                                        "            A: " + ANDROID + 'name="android.intent.action.VIEW"'),
                     manifest() + "        E: intent-filter\n"):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                verify_manifest("Core", dump)

    def test_scoped_launcher_browser_queries_cannot_be_removed(self):
        for token in ("android.intent.category.LAUNCHER", "android.intent.category.BROWSABLE", "ch.protonvpn.android"):
            with self.subTest(token=token), self.assertRaises(ValueError):
                verify_manifest("Core", manifest().replace(token, "different.value"))

    def test_archived_plugin_still_cannot_have_internet(self):
        with self.assertRaises(ValueError):
            verify_manifest("GuardPlugin", manifest("GuardPlugin") + f'    E: uses-permission\n      A: {ANDROID}name="android.permission.INTERNET"\n')

    def test_boolean_false_reproduces_old_numeric_only_bug(self):
        self.assertIsNone(re.search(r'canRetrieveWindowContent.*0x0\b', config()))
        verify_window_content([config()])
        verify_window_content([config('false (Raw: "false")')])

    def test_missing_true_or_unrelated_false_config_is_not_accepted(self):
        for configs in ([], [config("true")], [config().replace("canRetrieveWindowContent", "canPerformGestures")],
                        [config().replace("accessibility-service", "other")], [config(), config("true")]):
            with self.subTest(configs=configs), self.assertRaises(ValueError):
                verify_window_content(configs)

    def test_only_one_exact_non_subdomain_http_exception_is_accepted(self):
        verify_network_security([network_security()])
        untyped = network_security(base='"false"', subdomains='"false"').replace(
            'cleartextTrafficPermitted=true', 'cleartextTrafficPermitted="true" (Raw: "true")')
        verify_network_security([untyped])
        for configs in ([], [network_security(base="true")], [network_security(host="example.com")],
                        [network_security(subdomains="true")], [network_security(), network_security()],
                        [network_security().replace("      T: 'ip-api.com'\n", "")],
                        [network_security() + '  E: debug-overrides\n']):
            with self.subTest(configs=configs), self.assertRaises(ValueError):
                verify_network_security(configs)

    def test_domain_text_is_scoped_and_raw_annotation_cannot_replace_value(self):
        current = network_security()
        legacy = current.replace("T: 'ip-api.com'", 'C: "ip-api.com"')
        verify_network_security([legacy])
        verify_network_security([legacy.replace('C: "ip-api.com"', 'C: "ip-api.com" (Raw: "ip-api.com")')])
        with self.assertRaises(ValueError):
            verify_network_security([legacy.replace('C: "ip-api.com"', 'C: "evil.com" (Raw: "ip-api.com")')])

    def test_duplicate_or_unscoped_tree_data_is_rejected(self):
        for dump in (manifest() + manifest(), manifest().replace(
                '    A: package=', f'    A: {ANDROID}versionCode=6\n    A: package='), 'C: "ip-api.com"\n'):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                xmltree(dump)


if __name__ == "__main__":
    unittest.main()
