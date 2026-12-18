"""Exercise Go Task release orchestration with stubbed build, Git and GitHub commands."""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SHA = "0123456789"
APK = f"android/dist/concertina-release-{SHA}.apk"
STABLE_APK = f"android/dist/concertina-stable-{SHA}.apk"
DOWNLOAD_URL = f"https://github.com/r1x1/concertina/releases/download/development/concertina-release-{SHA}.apk"
SIGN = f"sign release {APK}"
STABLE_SIGN = f"sign stable {STABLE_APK}"
PUSH = "git push"
LOOKUP = (
    'gh api repos/r1x1/concertina/releases?per_page=100 --paginate'
    ' --jq .[] | select(.tag_name == "development") | .id'
)
STABLE_LOOKUP = LOOKUP.replace('"development"', '"stable"')
ASSETS = "gh api repos/r1x1/concertina/releases/42/assets?per_page=100 --paginate --slurp"
DELETE = "gh api --method DELETE repos/r1x1/concertina/releases/assets/"
CREATE = (
    f"gh release create development {APK}"
    " --repo r1x1/concertina --prerelease --title Development --notes Rolling development APK."
)
UPLOAD = (
    f"gh release upload development {APK}"
    " --clobber --repo r1x1/concertina"
)


class ReleaseTaskTest(unittest.TestCase):
    def run_task(self, task="release", *, existing=True, fail="", asset_pages=((),)):
        with tempfile.TemporaryDirectory() as directory:
            bin_dir = Path(directory)
            log = bin_dir / "calls"
            git = bin_dir / "git"
            git.write_text(r'''#!/bin/sh
case "$*" in
    'rev-parse --short=10 HEAD') echo "$RELEASE_TEST_SHA" ;;
    push) echo "git push" >> "$RELEASE_TEST_LOG"
          test "$RELEASE_TEST_FAIL" != push ;;
    *) exit 2 ;;
esac
''')
            gh = bin_dir / "gh"
            gh.write_text(r'''#!/bin/sh
test "$GH_PAGER" = cat || { echo "GitHub paging is enabled" >&2; exit 1; }
printf 'gh %s\n' "$*" >> "$RELEASE_TEST_LOG"
case "$1" in
    api)
        case "$2" in
            --method) test "$RELEASE_TEST_FAIL" != delete ;;
            */assets\?*) test "$RELEASE_TEST_FAIL" != list || exit 1
                         printf '%s' "$RELEASE_TEST_ASSETS" ;;
            *) test "$RELEASE_TEST_FAIL" != api || exit 1
               printf '%s' "$RELEASE_TEST_ID" ;;
        esac
        ;;
    release) test "$2" != "$RELEASE_TEST_FAIL" ;;
    *) exit 2 ;;
esac
''')
            mise = bin_dir / "mise"
            mise.write_text(r'''#!/bin/sh
case "$*" in
    *gradle.sh*' :app:assembleRelease') step=build ;;
    *gradle.sh*' :app:assembleStable') step=build:stable ;;
    *'scripts/release.py release '*) step=sign ;;
    *'scripts/release.py publish '*)
        while [ "$1" != scripts/release.py ]; do shift; done
        exec "$RELEASE_TEST_PYTHON" "$@"
        ;;
    *'scripts/release.py verify '*) step=verify ;;
    *) exit 2 ;;
esac
if [ "$step" = build ] || [ "$step" = build:stable ]; then
    echo "$step" >> "$RELEASE_TEST_LOG"
else
    while [ "$1" != --variant ] && [ "$#" -gt 0 ]; do shift; done
    echo "$step $2 $3" >> "$RELEASE_TEST_LOG"
fi
test "$step" != "$RELEASE_TEST_FAIL"
''')
            git.chmod(0o755)
            gh.chmod(0o755)
            mise.chmod(0o755)
            result = subprocess.run(
                ["task", task],
                cwd=ROOT,
                env={
                    **os.environ,
                    "GH_PAGER": "less",
                    "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
                    "RELEASE_TEST_LOG": str(log),
                    "RELEASE_TEST_SHA": SHA,
                    "RELEASE_TEST_FAIL": fail,
                    "RELEASE_TEST_ID": "42" if existing else "",
                    "RELEASE_TEST_ASSETS": json.dumps(asset_pages),
                    "RELEASE_TEST_PYTHON": sys.executable,
                },
                capture_output=True,
                text=True,
                check=False,
            )
            return result, log.read_text().splitlines() if log.exists() else []

    def test_release_pushes_after_signing_and_before_upload(self):
        for task in ("release", "release:dev"):
            with self.subTest(task=task):
                result, calls = self.run_task(task)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(calls, ["build", SIGN, PUSH, LOOKUP, ASSETS, UPLOAD])
                self.assertTrue(result.stdout.rstrip().endswith(DOWNLOAD_URL), result.stdout)

    def test_stable_creates_a_regular_release_with_its_own_apk(self):
        result, calls = self.run_task("release:stable", existing=False)
        self.assertEqual(result.returncode, 0, result.stderr)
        create = (f"gh release create stable {STABLE_APK} --repo r1x1/concertina"
                  " --title Stable --notes Rolling stable APK.")
        self.assertEqual(calls, ["build:stable", STABLE_SIGN, PUSH, STABLE_LOOKUP, create])
        self.assertTrue(result.stdout.rstrip().endswith(f"/releases/download/stable/{Path(STABLE_APK).name}"))

    def test_stable_replaces_only_stable_apks_after_successful_upload(self):
        pages = [[{"name": "concertina-stable-0000000000.apk", "id": 1},
                  {"name": Path(STABLE_APK).name, "id": 2},
                  {"name": Path(APK).name, "id": 3}, {"name": "other.apk", "id": 4}]]
        upload = f"gh release upload stable {STABLE_APK} --clobber --repo r1x1/concertina"
        expected = ["build:stable", STABLE_SIGN, PUSH, STABLE_LOOKUP, ASSETS, upload]
        result, calls = self.run_task("release:stable", asset_pages=pages, fail="upload")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(calls, expected)
        result, calls = self.run_task("release:stable", asset_pages=pages)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, expected + [DELETE + "1"])

    def test_cleanup_removes_only_superseded_release_apks_across_pages(self):
        pages = [
            [{"name": "concertina-release.apk", "id": 1}, {"name": Path(APK).name, "id": 2}],
            [{"name": "concertina-release-0000000000.apk", "id": 3},
             {"name": "concertina-release-debug.apk", "id": 4}, {"name": "other.apk", "id": 5},
             {"name": Path(STABLE_APK).name, "id": 6}],
        ]
        result, calls = self.run_task(asset_pages=pages)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, ["build", SIGN, PUSH, LOOKUP, ASSETS, UPLOAD, DELETE + "1", DELETE + "3"])

    def test_release_creates_development_prerelease_with_apk_if_missing(self):
        result, calls = self.run_task(existing=False)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, ["build", SIGN, PUSH, LOOKUP, CREATE])
        self.assertTrue(result.stdout.rstrip().endswith(DOWNLOAD_URL), result.stdout)

    def test_failed_step_stops_release(self):
        for step, expected in (
            ("build", ["build"]),
            ("sign", ["build", SIGN]),
            ("push", ["build", SIGN, PUSH]),
            ("api", ["build", SIGN, PUSH, LOOKUP]),
            ("create", ["build", SIGN, PUSH, LOOKUP, CREATE]),
            ("list", ["build", SIGN, PUSH, LOOKUP, ASSETS]),
            ("delete", ["build", SIGN, PUSH, LOOKUP, ASSETS, UPLOAD, DELETE + "1"]),
            ("upload", ["build", SIGN, PUSH, LOOKUP, ASSETS, UPLOAD]),
        ):
            with self.subTest(step=step):
                result, calls = self.run_task(
                    existing=step != "create", fail=step,
                    asset_pages=[[{"name": "concertina-release.apk", "id": 1}]],
                )
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(calls, expected, result.stderr)
                self.assertNotIn(DOWNLOAD_URL, result.stdout)

    def test_local_release_skips_push_and_github(self):
        result, calls = self.run_task("release:local")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, ["build", SIGN])
        result, calls = self.run_task("release:local:stable")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, ["build:stable", STABLE_SIGN])

    def test_verify_checks_current_revision_apk(self):
        result, calls = self.run_task("verify")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, [f"verify release {APK}"])
        result, calls = self.run_task("verify:stable")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, [f"verify stable {STABLE_APK}"])


if __name__ == "__main__":
    unittest.main()
