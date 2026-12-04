"""Run each test lane and preserve its results before Gradle replaces them."""
from contextlib import contextmanager
from datetime import datetime
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

# Unit tests that skip unless the machine provides their inputs (here TALARIA_VOICE_SAMPLES).
OPT_IN_SKIPS = {"me.zerot2.talaria.voice.TurnFeaturesTest.theFeaturesAreWhisperFeatureExtractors"}


@contextmanager
def staged_project(root):
    # Use native storage for Gradle, even when the editable checkout is on a removable drive.
    with tempfile.TemporaryDirectory(prefix="talaria-tests-") as work:
        stage = Path(work)
        for name in ("app", "buildSrc", "gradle"):
            shutil.copytree(root / name, stage / name, ignore=shutil.ignore_patterns("._*", ".DS_Store", "build"))
        for name in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew"):
            shutil.copy(root / name, stage / name)
        (stage / "scripts").mkdir()
        for name in ("test-env.py", "test-device.py", "test-render-fixture.py", "test_suite.py"):
            shutil.copy(root / "scripts" / name, stage / "scripts" / name)
        yield stage


def install_debug(root, device):
    adb = [str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"), "-s", device]
    package = "me.zerot2.talaria.debug"
    installed = subprocess.run(adb + ["shell", "pm", "path", package], text=True, capture_output=True)
    with staged_project(root) as stage:
        subprocess.run(["./gradlew", "--console=plain", ":app:assembleDebug"], cwd=stage, check=True)
        subprocess.run(adb + ["install", "-r", str(stage / "app/build/outputs/apk/debug/app-debug.apk")], check=True)
    if installed.stdout.startswith("package:"):
        launch = ["-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                  "-n", package + "/me.zerot2.talaria.MainActivity"]
    else:
        launch = ["-a", "android.intent.action.VIEW", "-d", "talaria://connect?url=http%3A%2F%2F127.0.0.1%3A9139", "-p", package]
    subprocess.run(adb + ["shell", "am", "start", "-W", *launch], check=True)


def run_suite(root, device, login, selected=None, include_live=True, runtime_only=False, legacy_ui=False, legacy_device=None):
    env = {k: v for k, v in os.environ.items() if not k.startswith("TALARIA_LIVE_")}
    env.pop("GLM_API_KEY", None)
    if device:
        env["ANDROID_SERIAL"] = device
        env["TALARIA_QA_LOGIN_FILE"] = str(root / ".dev/qa-login.json")
    auth = {key: value for key, value in login.items() if key in ("HERMES_DASHBOARD_BASIC_AUTH_USERNAME", "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD")}
    live = dict(env, **auth, TALARIA_LIVE_URL="http://127.0.0.1:9139",
                TALARIA_LIVE_OIDC_URL="http://127.0.0.1:9140", TALARIA_LIVE_CONTAINER="talaria-qa",
                TALARIA_LIVE_NETWORK="1")
    all_live_classes = sorted(p.stem for p in (root / "app/src/test/java/me/zerot2/talaria").glob("Live*Test.kt"))
    # These lanes require dedicated authority hosts or permission to provision isolated replica hosts.
    prerequisites = {
        "LiveAuthorityManagementTest": ("TALARIA_AUTHORITY_TEST_CONFIG",),
        "LiveHostTerminalTest": ("TALARIA_AUTHORITY_TEST_CONFIG",),
        "LiveRoomFailoverTest": ("TALARIA_ROOM_FAILOVER_TEST",),
        "LivePluginChoiceTest": ("TALARIA_AUTHORITY_TEST_CONFIG", "TALARIA_PLUGIN_CHOICE_TEST"),
    }
    classes = []
    for cls in all_live_classes:
        missing = [name for name in prerequisites.get(cls, ()) if not env.get(name)]
        if selected == cls and missing:
            raise SystemExit("Set " + ", ".join(missing) + " for " + cls)
        if not missing:
            classes.append(cls)
    # Run these integrations once in their live lane, never as part of the offline unit lane.
    env.pop("TALARIA_AUTHORITY_TEST_CONFIG", None)
    env.pop("TALARIA_PLUGIN_CHOICE_TEST", None)
    env.pop("TALARIA_ROOM_FAILOVER_TEST", None)
    if selected and selected not in classes:
        raise SystemExit("Unknown live class: " + selected)
    report = root / ".dev/test-results" / datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    report.mkdir(parents=True)
    summary = {}
    print(f"Results: {report}", flush=True)
    with staged_project(root) as stage:
        digest = hashlib.sha256()
        for file in sorted(path for path in stage.rglob("*") if path.is_file()):
            digest.update(file.relative_to(stage).as_posix().encode() + b"\0")
            digest.update(hashlib.sha256(file.read_bytes()).digest())
        (report / "source.sha256").write_text(digest.hexdigest() + "\n")

        def lane(name, args, environment, junit=False):
            print(f"Running {name}", flush=True)
            with (report / (name + ".log")).open("w") as log:
                proc = subprocess.run(args, cwd=stage, env=environment, stdout=log, stderr=subprocess.STDOUT)
            result = {"exit": proc.returncode}
            if junit:
                cases = []
                diagnostic = []
                output_messages = []
                for path in sorted((stage / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml")):
                    suite = ET.parse(path).getroot()
                    if name != "unit":
                        output_messages.append(suite.findtext("system-out", default=""))
                    for case in suite.iter("testcase"):
                        status = next((x.tag for x in case if x.tag in ("failure", "error", "skipped")), "passed")
                        if status in ("failure", "error"):
                            issue = case.find(status)
                            diagnostic.append((issue.text or "").splitlines()[:10])
                        cases.append({"class": case.get("classname"), "name": case.get("name"), "status": status})
                if name == "unit":
                    # Opt-in integration classes are separate lanes; LiveTranscriptTest is an ordinary unit suite.
                    cases = [c for c in cases if c["class"] not in {"me.zerot2.talaria." + cls for cls in all_live_classes}]
                else:
                    cases = [c for c in cases if c["class"] == "me.zerot2.talaria." + name]
                if diagnostic:
                    (report / (name + "-failures.json")).write_text(json.dumps(diagnostic, indent=2))
                (report / (name + ".json")).write_text(json.dumps(cases, indent=2))
                result.update(cases=len(cases), passed=sum(c["status"] == "passed" for c in cases),
                              skipped=sum(c["status"] == "skipped" for c in cases))
                # A test that needs files this machine was not given skips itself; only that skip is allowed.
                expected = set() if os.environ.get("TALARIA_VOICE_SAMPLES") else OPT_IN_SKIPS
                unexpected = [c for c in cases if c["status"] != "passed" and (c["status"] != "skipped" or c["class"] + "." + c["name"] not in expected)]
                result["ok"] = bool(cases) and not unexpected and proc.returncode == 0
                markers = {
                    "LiveChatTest": ("secret request and response", "After giving the key:"),
                    "LiveGroupsTest": ("continued a bounded discussion", "After more rounds:"),
                    "LiveDashboardTest": ("Kanban task lifecycle", " columns: "),
                }
                if name in markers:
                    scenario, marker = markers[name]
                    covered = any(marker in message for message in output_messages)
                    result["scenarios"] = {scenario: covered}
                    result["ok"] = result["ok"] and covered
            elif name.startswith(("device", "instrumentation")):
                log_text = (report / (name + ".log")).read_text()
                pattern = r"^Ran (\d+) tests? in" if name.startswith("device") else r"^(?:OK \((\d+) tests?\)|Tests run: (\d+))"
                count = re.search(pattern, log_text, re.M)
                result["cases"] = int(next(group for group in count.groups() if group)) if count else 0
                # am instrument exits 0 even when a test fails, so only its OK line counts as a pass.
                passed = r"^OK$" if name.startswith("device") else r"^OK \(\d+ tests?\)"
                result["ok"] = proc.returncode == 0 and result["cases"] > 0 and re.search(passed, log_text, re.M) is not None
            else:
                result["ok"] = proc.returncode == 0
            summary[name] = result
            (report / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
            print(name, result, flush=True)
        gradle = ["./gradlew", "--console=plain"]
        if device and not selected:
            if not runtime_only:
                lane("unit", gradle + [":app:testDebugUnitTest", "--rerun"], env, junit=True)
            tasks = [":app:assembleDebug", ":app:assembleDebugAndroidTest"]
            if not runtime_only:
                tasks += [":app:lintDebug", ":app:assembleRelease"]
            lane("build-runtime" if runtime_only else "build-lint", gradle + ["--continue", *tasks], env)
            lint = stage / "app/build/reports/lint-results-debug.xml"
            if lint.is_file():
                shutil.copy(lint, report / lint.name)
            apk = stage / "app/build/outputs/apk/debug/app-debug.apk"
            test_apk = stage / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
            devices = [(device, "", legacy_ui)]
            if legacy_device:
                devices.append((legacy_device, "-api28", True))
            for serial, suffix, source_fallback in devices:
                if not apk.is_file() or not test_apk.is_file():
                    summary["instrumentation" + suffix] = {"ok": False, "reason": "app or test APK missing"}
                    continue
                adb = [str(Path(env["ANDROID_HOME"]) / "platform-tools/adb"), "-s", serial]
                lane("install-app" + suffix, adb + ["install", "-r", str(apk)], env)
                lane("install-tests" + suffix, adb + ["install", "-r", str(test_apk)], env)
                if summary["install-app" + suffix]["ok"] and summary["install-tests" + suffix]["ok"]:
                    lane("instrumentation" + suffix, adb + ["shell", "am", "instrument", "-w",
                         "me.zerot2.talaria.debug.test/androidx.test.runner.AndroidJUnitRunner"], env)
                if not runtime_only or source_fallback:
                    ui = [sys.executable, str(stage / "scripts/test-device.py"), serial, str(apk)]
                    if source_fallback:
                        ui.extend(["DeviceTests.test_seeded_transcript_displays_code_and_diagram",
                                   "DeviceTests.test_cancel_picture_and_file_pickers_returns_to_chat",
                                   "DeviceTests.test_camera_photo_returns_to_the_chat"])
                    lane("device" + suffix, ui, env)
        recent = []
        live_classes = [selected] if selected else classes
        for cls in live_classes if include_live else []:
            # The fixture allows ten password sign-ins per minute. Some classes sign in multiple times.
            if len(recent) == 3:
                time.sleep(max(0, 61 - (time.monotonic() - recent.pop(0))))
            recent.append(time.monotonic())
            lane(cls, gradle + [":app:testDebugUnitTest", "--tests", "me.zerot2.talaria." + cls, "--rerun"], live, junit=True)
    (report / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
    return 0 if all(r["ok"] for r in summary.values()) else 1
