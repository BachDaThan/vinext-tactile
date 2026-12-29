#!/usr/bin/env python3
"""Parser regressions using aapt2 text formats, not substitutes for APK audits."""
import re
import unittest
from verify_release_apks import (
    ANDROID, BRIDGE, PACKAGES, ROOT, VERSION_CODE, VERSION_NAME,
    integer_value, verify_manifest, verify_window_content, xmltree,
)


def manifest(label="Core", code="6", version="2.2.0", level="0x00000002"):
    return f'''N: android=http://schemas.android.com/apk/res/android (line=1)
  E: manifest (line=1)
    A: {ANDROID}versionCode(0x0101021b)={code}
    A: {ANDROID}versionName(0x0101021c)="{version}"
    A: package="{PACKAGES[label]}"
    E: permission (line=3)
      A: {ANDROID}name(0x01010003)="{BRIDGE}"
      A: {ANDROID}protectionLevel(0x01010009)={level}
    E: uses-permission (line=6)
      A: {ANDROID}name(0x01010003)="{BRIDGE}"
'''


def config(value="false"):
    return f'''N: android=http://schemas.android.com/apk/res/android (line=1)
  E: accessibility-service (line=1)
    A: {ANDROID}canRetrieveWindowContent(0x01010385)={value}
'''


class ReleaseMetadataTests(unittest.TestCase):
    def test_decimal_aapt2_value_reproduces_old_hex_only_bug(self):
        dump = manifest()
        self.assertIsNone(re.search(r'versionCode.*0x0*6\b', dump))
        self.assertEqual(verify_manifest("Core", dump)["versionCode"], 6)

    def test_both_packages_decimal_and_hex_versions(self):
        for label in PACKAGES:
            for code in ("6", "0x6", "0x00000006", '6 (Raw: "6")'):
                for level in ("2", "0x00000002", '0x00000002 (Raw: "signature")'):
                    with self.subTest(label=label, code=code, level=level):
                        result = verify_manifest(label, manifest(label, code, level=level))
                        self.assertEqual(result, dict(package=PACKAGES[label], versionCode=6, versionName="2.2.0"))

    def test_gradle_versions_match_the_apk_audit(self):
        for module in ("app", "plugin"):
            text = (ROOT / f"android/{module}/build.gradle.kts").read_text()
            self.assertEqual(re.findall(r'^\s*versionCode\s*=\s*(\d+)\s*$', text, re.M), [str(VERSION_CODE)])
            self.assertEqual(re.findall(r'^\s*versionName\s*=\s*"([^"]+)"\s*$', text, re.M), [VERSION_NAME])

    def test_wrong_or_absent_version_is_not_accepted(self):
        for dump in (manifest(code="5"), manifest(code="16"), manifest(version="2.1.1"),
                     manifest().replace(f'    A: {ANDROID}versionCode(0x0101021b)=6\n', ""),
                     manifest().replace('="2.2.0"', '="2.1.1" (Raw: "2.2.0")'),
                     manifest().replace('="2.2.0"', '="2.2.0-beta"')):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                verify_manifest("Core", dump)

    def test_resource_identifier_cannot_masquerade_as_version_value(self):
        dump = manifest(code="5").replace("versionCode(0x0101021b)", "versionCode(0x00000006)")
        with self.assertRaises(ValueError):
            verify_manifest("Core", dump)
        for value in ("true", "false", "@0x00000006", '"6"'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                integer_value(value)

    def test_wrong_package_and_non_signature_bridge_are_rejected(self):
        with self.assertRaises(ValueError):
            verify_manifest("GuardPlugin", manifest("Core"))
        for level in ("0", "1", "3", "0x12"):
            with self.subTest(level=level), self.assertRaises(ValueError):
                verify_manifest("Core", manifest(level=level))

    def test_protection_level_must_belong_to_the_bridge_declaration(self):
        dump = manifest(level="0").replace(
            '    E: uses-permission (line=6)',
            f'    E: permission (line=5)\n      A: {ANDROID}name="unrelated"\n'
            f'      A: {ANDROID}protectionLevel=2\n    E: uses-permission (line=6)')
        with self.assertRaises(ValueError):
            verify_manifest("Core", dump)
        with self.assertRaises(ValueError):
            verify_manifest("Core", manifest().replace('    E: permission (line=3)', '    E: application (line=3)'))

    def test_forbidden_core_binding_and_plugin_internet_remain_rejected(self):
        for label, forbidden in (("Core", "android.permission.BIND_ACCESSIBILITY_SERVICE"),
                                 ("GuardPlugin", "android.permission.INTERNET")):
            dump = manifest(label) + f'    E: uses-permission\n      A: {ANDROID}name="{forbidden}"\n'
            with self.subTest(label=label), self.assertRaises(ValueError):
                verify_manifest(label, dump)

    def test_boolean_false_reproduces_old_numeric_only_bug(self):
        dump = config()
        self.assertIsNone(re.search(r'canRetrieveWindowContent.*0x0\b', dump))
        verify_window_content([dump])
        verify_window_content([config('false (Raw: "false")')])

    def test_missing_true_or_unrelated_false_config_is_not_accepted(self):
        for configs in ([], [config("true")], [config().replace("canRetrieveWindowContent", "canPerformGestures")],
                        [config().replace("accessibility-service", "not-an-accessibility-service")],
                        [config(), config("true")]):
            with self.subTest(configs=configs), self.assertRaises(ValueError):
                verify_window_content(configs)

    def test_duplicate_or_ambiguous_tree_is_rejected(self):
        for dump in (manifest() + manifest(), manifest().replace(
                '    A: package=', f'    A: {ANDROID}versionCode=5\n    A: package=')):
            with self.subTest(dump=dump), self.assertRaises(ValueError):
                xmltree(dump)


if __name__ == "__main__":
    unittest.main()
