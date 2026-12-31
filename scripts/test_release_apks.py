#!/usr/bin/env python3
"""aapt2 parser/contract fixtures. These are NOT evidence of an executed APK audit."""
import re
import unittest
from verify_release_apks import (
    ANDROID, BRIDGE, CORE_ACTIVITIES, CORE_PERMISSIONS, HELPER_PACKAGES, PACKAGES, ROOT, VERSIONS,
    integer_value, verify_manifest, verify_network_security, verify_shortcuts, verify_window_content, xmltree,
)


def manifest(label="Core", code=None, version=None, level="0x00000002"):
    code = str(VERSIONS[label][0]) if code is None else code
    version = VERSIONS[label][1] if version is None else version
    lines = ["N: android=http://schemas.android.com/apk/res/android (line=1)",
             "  E: manifest (line=1)", f"    A: {ANDROID}versionCode(0x0101021b)={code}",
             f'    A: {ANDROID}versionName(0x0101021c)="{version}"', f'    A: package="{PACKAGES[label]}"',
             "    E: permission", f'      A: {ANDROID}name="{BRIDGE}"',
             f"      A: {ANDROID}protectionLevel={level}"]
    permissions = CORE_PERMISSIONS if label == "Core" else {BRIDGE}
    for permission in sorted(permissions):
        lines += ["    E: uses-permission", f'      A: {ANDROID}name="{permission}"']
    if label == "GuardPlugin":
        lines += ["    E: uses-sdk", f"      A: {ANDROID}minSdkVersion=26", f"      A: {ANDROID}targetSdkVersion=36",
                  "    E: queries", "      E: package", f'        A: {ANDROID}name="{PACKAGES["Core"]}"',
                  "    E: application", f"      A: {ANDROID}allowBackup=false",
                  "      E: activity", f'        A: {ANDROID}name=".PluginStatusActivity"', f"        A: {ANDROID}exported=true",
                  "        E: intent-filter", "          E: action", f'            A: {ANDROID}name="android.intent.action.MAIN"',
                  "          E: category", f'            A: {ANDROID}name="android.intent.category.LAUNCHER"',
                  "      E: service", f'        A: {ANDROID}name=".TactileAccessibilityService"', f"        A: {ANDROID}exported=true",
                  f'        A: {ANDROID}permission="android.permission.BIND_ACCESSIBILITY_SERVICE"',
                  "        E: intent-filter", "          E: action", f'            A: {ANDROID}name="android.accessibilityservice.AccessibilityService"',
                  "        E: meta-data", f'          A: {ANDROID}name="android.accessibilityservice"', f"          A: {ANDROID}resource=@0x7f150003",
                  "      E: receiver", f'        A: {ANDROID}name=".SubstrateBridgeReceiver"', f"        A: {ANDROID}exported=true",
                  f'        A: {ANDROID}permission="{BRIDGE}"', "        E: intent-filter", "          E: action",
                  f'            A: {ANDROID}name="com.vinext.tactile.action.SAFE_NULL_FLUSH"']
        return "\n".join(lines) + "\n"
    lines += ["    E: uses-sdk", f"      A: {ANDROID}minSdkVersion=26", f"      A: {ANDROID}targetSdkVersion=36", "    E: queries"]
    for action, category, scheme in (("MAIN", "LAUNCHER", None), ("VIEW", "BROWSABLE", "https")):
        lines += ["      E: intent", "        E: action", f'          A: {ANDROID}name="android.intent.action.{action}"',
                  "        E: category", f'          A: {ANDROID}name="android.intent.category.{category}"']
        if scheme:
            lines += ["        E: data", f'          A: {ANDROID}scheme="{scheme}"']
    for name in sorted(HELPER_PACKAGES):
        lines += ["      E: package", f'        A: {ANDROID}name="{name}"']
    lines += ["    E: application", f'      A: {ANDROID}name=".ViNextTactileApp"',
              f"      A: {ANDROID}allowBackup=false", f"      A: {ANDROID}usesCleartextTraffic=false", f"      A: {ANDROID}networkSecurityConfig=@0x7f150001"]
    for name, exported in CORE_ACTIVITIES.items():
        lines += ["      E: activity", f'        A: {ANDROID}name="{name}"', f"        A: {ANDROID}exported={str(exported).lower()}"]
        if name == ".ui.MainActivity":
            lines += ["        E: intent-filter", "          E: action", f'            A: {ANDROID}name="android.intent.action.MAIN"',
                      "          E: category", f'            A: {ANDROID}name="android.intent.category.LAUNCHER"',
                      "        E: meta-data", f'          A: {ANDROID}name="android.app.shortcuts"', f"          A: {ANDROID}resource=@0x7f150002"]
        if name == ".ui.VpnGateActivity":
            lines += [f"        A: {ANDROID}excludeFromRecents=true"]
    lines += ["      E: service", f'        A: {ANDROID}name=".service.TactileOverlayService"',
              f"        A: {ANDROID}exported=false", f"        A: {ANDROID}foregroundServiceType=0x40000000",
              "        E: property", f'          A: {ANDROID}name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"',
              f'          A: {ANDROID}value="tactile_touch_shield_and_afk_guard"',
              "      E: service", f'        A: {ANDROID}name=".service.DischargeTileService"',
              f"        A: {ANDROID}exported=true", f'        A: {ANDROID}permission="android.permission.BIND_QUICK_SETTINGS_TILE"',
              "        E: intent-filter", "          E: action", f'            A: {ANDROID}name="android.service.quicksettings.action.QS_TILE"',
              "      E: receiver", f'        A: {ANDROID}name=".service.EmergencyChordReceiver"',
              f"        A: {ANDROID}exported=true", f'        A: {ANDROID}permission="{BRIDGE}"',
              "        E: intent-filter", "          E: action", f'            A: {ANDROID}name="com.vinext.tactile.action.EMERGENCY_CHORD"']
    return "\n".join(lines) + "\n"


def config(value="false"):
    return f'''E: accessibility-service
  A: {ANDROID}canRetrieveWindowContent={value}
  A: {ANDROID}canPerformGestures=true
  A: {ANDROID}canRequestFilterKeyEvents=true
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


def shortcuts():
    return f'''E: shortcuts
  E: shortcut
    A: {ANDROID}shortcutId="vpn-launcher"
    A: {ANDROID}enabled=true
    E: intent
      A: {ANDROID}action="android.intent.action.VIEW"
      A: {ANDROID}targetPackage="com.vinext.tactile"
      A: {ANDROID}targetClass="com.vinext.tactile.ui.VpnLauncherActivity"
'''


class ReleaseMetadataTests(unittest.TestCase):
    def test_decimal_aapt2_value_reproduces_old_hex_only_bug(self):
        dump = manifest()
        self.assertIsNone(re.search(r'versionCode.*0x0*7\b', dump))
        self.assertEqual(verify_manifest("Core", dump)["versionCode"], VERSIONS["Core"][0])

    def test_both_apks_accept_their_exact_version_in_decimal_and_hex(self):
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
                     manifest().replace(f'    A: {ANDROID}versionCode(0x0101021b)=8\n', ""),
                     manifest().replace('="2.3.1"', '="2.2.0" (Raw: "2.3.1")'), manifest(version="2.3.0-beta")):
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

    def test_core_rejects_unrelated_permissions_and_duplicate_bridge_declarations(self):
        for permission in ("android.permission.QUERY_ALL_PACKAGES", "android.permission.BIND_ACCESSIBILITY_SERVICE",
                           "android.permission.ACCESS_FINE_LOCATION", "android.permission.READ_CONTACTS"):
            dump = manifest() + f'    E: uses-permission\n      A: {ANDROID}name="{permission}"\n'
            with self.subTest(permission=permission), self.assertRaises(ValueError):
                verify_manifest("Core", dump)
        with self.assertRaises(ValueError):
            verify_manifest("Core", manifest() + f'    E: permission\n      A: {ANDROID}name="{BRIDGE}"\n')

    def test_unknown_runtime_or_aliased_components_are_rejected(self):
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

    def test_core_sdk_and_exact_lazy_application_are_required(self):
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

    def test_original_tactile_components_cannot_lose_their_access_controls(self):
        for before, after in (("foregroundServiceType=0x40000000", "foregroundServiceType=0"),
                              ('permission="android.permission.BIND_QUICK_SETTINGS_TILE"', 'permission="unrelated"'),
                              ('permission="' + BRIDGE + '"', 'permission="unrelated"'),
                              ("tactile_touch_shield_and_afk_guard", ""),
                              ("android.app.shortcuts", "unrelated"),
                              (".ui.VpnLauncherActivity", ".ui.RemovedLauncher")):
            with self.subTest(before=before), self.assertRaises(ValueError):
                verify_manifest("Core", manifest().replace(before, after))

    def test_plugin_components_cannot_lose_signature_or_system_binding_protection(self):
        for before, after in (('permission="' + BRIDGE + '"', 'permission="unrelated"'),
                              ('permission="android.permission.BIND_ACCESSIBILITY_SERVICE"', 'permission="unrelated"'),
                              (".TactileAccessibilityService", ".WrongService"),
                              (".SubstrateBridgeReceiver", ".WrongReceiver"),
                              ("allowBackup=false", "allowBackup=true"),
                              ("minSdkVersion=26", "minSdkVersion=25"),
                              ("targetSdkVersion=36", "targetSdkVersion=35")):
            with self.subTest(before=before), self.assertRaises(ValueError):
                verify_manifest("GuardPlugin", manifest("GuardPlugin").replace(before, after))

    def test_direct_vpn_static_shortcut_cannot_start_tactile_or_bypass_the_gate(self):
        verify_shortcuts([shortcuts()])
        for configs in ([], [shortcuts(), shortcuts()],
                        [shortcuts().replace("VpnLauncherActivity", "MainActivity")],
                        [shortcuts().replace("enabled=true", "enabled=false")],
                        [shortcuts().replace("android.intent.action.VIEW", "android.intent.action.MAIN")],
                        [shortcuts() + "      E: extra\n"]):
            with self.subTest(configs=configs), self.assertRaises(ValueError):
                verify_shortcuts(configs)

    def test_plugin_still_cannot_have_internet(self):
        with self.assertRaises(ValueError):
            verify_manifest("GuardPlugin", manifest("GuardPlugin") + f'    E: uses-permission\n      A: {ANDROID}name="android.permission.INTERNET"\n')

    def test_boolean_false_reproduces_old_numeric_only_bug(self):
        self.assertIsNone(re.search(r'canRetrieveWindowContent.*0x0\b', config()))
        verify_window_content([config()])
        verify_window_content([config('false (Raw: "false")')])

    def test_missing_true_or_unrelated_false_config_is_not_accepted(self):
        for configs in ([], [config("true")], [config().replace("canRetrieveWindowContent", "canPerformGestures")],
                        [config().replace("accessibility-service", "other")], [config(), config("true")], [config(), config()]):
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
