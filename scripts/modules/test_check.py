"""Tests for check.py, the wrong-way import checker. Run: python3 -I -m unittest scripts/modules/test_check.py"""
import os
import subprocess
import sys
import tempfile
import textwrap
import unittest

CHECK = os.path.join(os.path.dirname(os.path.abspath(__file__)), "check.py")
PKG = "com/programmersbox/scrcpyviewer"


class CheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.write_rules("""
            core:common state
            feature:logcat logcat
            app di
        """, """
            core:common:
            feature:logcat: core:common
            app: feature:logcat core:common
        """)

    def tearDown(self):
        self.tmp.cleanup()

    def write_rules(self, mapping, deps):
        os.makedirs(os.path.join(self.root, "scripts/modules"), exist_ok=True)
        with open(os.path.join(self.root, "scripts/modules/map.txt"), "w") as f:
            f.write(textwrap.dedent(mapping))
        with open(os.path.join(self.root, "scripts/modules/deps.txt"), "w") as f:
            f.write(textwrap.dedent(deps))

    def kt(self, rel, package, *imports, source_set="jvmMain", module_dir="composeApp", extra=""):
        path = os.path.join(self.root, module_dir, "src", source_set, "kotlin", PKG, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        full = "com.programmersbox.scrcpyviewer" + ("." + package if package else "")
        body = f"package {full}\n\n" + "".join(
            f"import com.programmersbox.scrcpyviewer.{i}\n" for i in imports
        ) + f"\nclass {os.path.basename(rel)[:-3]}\n" + extra
        with open(path, "w") as f:
            f.write(body)

    def run_check(self, *args):
        return subprocess.run(
            [sys.executable, "-I", CHECK, "--root", self.root, *args],
            capture_output=True, text=True,
        )

    def test_allowed_import_passes(self):
        self.kt("logcat/Tab.kt", "logcat", "state.AppSettings")
        self.kt("state/AppSettings.kt", "state")
        r = self.run_check()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("0 wrong-way imports", r.stdout)

    def test_wrong_way_import_reported(self):
        self.kt("state/AppSettings.kt", "state", "logcat.LogcatWrap")
        self.kt("logcat/LogcatWrap.kt", "logcat")
        r = self.run_check()
        self.assertEqual(r.returncode, 1)
        self.assertIn("state/AppSettings.kt (core:common) -> logcat.LogcatWrap (feature:logcat)", r.stdout)

    def test_transitive_dependency_allowed(self):
        self.kt("di/AppModule.kt", "di", "state.AppSettings")
        self.kt("state/AppSettings.kt", "state")
        self.assertEqual(self.run_check().returncode, 0)

    def test_file_override_beats_package(self):
        self.write_rules("""
            core:common state
            core:common file:com/programmersbox/scrcpyviewer/logcat/LogcatWrap.kt
            feature:logcat logcat
        """, """
            core:common:
            feature:logcat: core:common
        """)
        self.kt("state/AppSettings.kt", "state", "logcat.LogcatWrap")
        self.kt("logcat/LogcatWrap.kt", "logcat")
        r = self.run_check()
        self.assertEqual(r.returncode, 0, r.stdout)

    def test_unmapped_file_reported(self):
        self.kt("mystery/Thing.kt", "mystery")
        r = self.run_check()
        self.assertEqual(r.returncode, 1)
        self.assertIn("UNMAPPED", r.stdout)
        self.assertIn("mystery/Thing.kt", r.stdout)

    def test_main_and_test_sources_both_checked(self):
        self.kt("state/AppSettingsTest.kt", "state", "logcat.LogcatWrap", source_set="jvmTest")
        self.kt("logcat/LogcatWrap.kt", "logcat")
        r = self.run_check()
        self.assertEqual(r.returncode, 1)
        self.assertIn("AppSettingsTest.kt", r.stdout)

    def test_top_level_function_import_maps_to_its_package(self):
        self.kt("state/AppSettings.kt", "state", "logcat.parseLine")
        self.kt("logcat/Parse.kt", "logcat")
        r = self.run_check()
        self.assertIn("-> logcat.parseLine (feature:logcat)", r.stdout)

    def test_files_in_extracted_modules_are_checked(self):
        self.kt("state/AppSettings.kt", "state", "logcat.LogcatWrap", module_dir="core/common")
        self.kt("logcat/LogcatWrap.kt", "logcat")
        r = self.run_check()
        self.assertEqual(r.returncode, 1)
        self.assertIn("core/common/src/jvmMain", r.stdout)

    def same_package_rules(self):
        self.write_rules("""
            feature:logcat logcat
            core:common file:com/programmersbox/scrcpyviewer/logcat/Low.kt
        """, """
            core:common:
            feature:logcat: core:common
        """)

    def test_same_package_reference_to_higher_file_reported(self):
        self.same_package_rules()
        self.kt("logcat/Low.kt", "logcat", extra="val x = High()\n")
        self.kt("logcat/High.kt", "logcat")
        r = self.run_check()
        self.assertEqual(r.returncode, 1)
        self.assertIn("logcat/Low.kt (core:common) -> logcat.High (feature:logcat) [same package]", r.stdout)

    def test_same_package_function_call_reported(self):
        self.same_package_rules()
        self.kt("logcat/Low.kt", "logcat", extra="val x = parse(1)\n")
        self.kt("logcat/High.kt", "logcat", extra="fun parse(i: Int) = i\n")
        self.assertIn("-> logcat.parse (feature:logcat) [same package]", self.run_check().stdout)

    def test_same_package_names_in_comments_and_member_calls_ignored(self):
        self.same_package_rules()
        self.kt("logcat/Low.kt", "logcat", extra="/** See [High]. */\n// High()\nval y = \"High\"\nval x = y.parse(1)\n")
        self.kt("logcat/High.kt", "logcat", extra="fun parse(i: Int) = i\n")
        r = self.run_check()
        self.assertEqual(r.returncode, 0, r.stdout)

    def test_name_rule_maps_generated_declaration(self):
        self.write_rules("""
            app .
            core:common state
            core:common name:BuildInfo
        """, """
            core:common:
            app: core:common
        """)
        self.kt("state/AppSettings.kt", "state", "BuildInfo")
        self.assertEqual(self.run_check().returncode, 0)

    def test_module_listing(self):
        self.kt("logcat/Tab.kt", "logcat")
        self.kt("logcat/TabTest.kt", "logcat", source_set="jvmTest")
        self.kt("state/AppSettings.kt", "state")
        r = self.run_check("--module", "feature:logcat")
        self.assertEqual(r.returncode, 0)
        lines = sorted(r.stdout.split())
        self.assertEqual(lines, [
            f"composeApp/src/jvmMain/kotlin/{PKG}/logcat/Tab.kt",
            f"composeApp/src/jvmTest/kotlin/{PKG}/logcat/TabTest.kt",
        ])


if __name__ == "__main__":
    unittest.main()
