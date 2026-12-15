"""Run each test lane and preserve its results before Gradle replaces them."""
from collections import defaultdict
from contextlib import contextmanager, ExitStack
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from urllib.parse import urlencode
import xml.etree.ElementTree as ET

# Unit tests that skip unless the machine provides their inputs (here TALARIA_VOICE_SAMPLES).
OPT_IN_SKIPS = {
    "me.zerot2.talaria.voice.TurnFeaturesTest.theFeaturesAreWhisperFeatureExtractors": "TALARIA_VOICE_SAMPLES is unset",
}
GC_THRASHING = "garbage collector is thrashing"
# One lock for each emulator: when two Hermes versions run together, they take turns on it.
EMULATORS = defaultdict(threading.Lock)


def chat_failure_details(output, issues):
    """Keep the summary useful even when the private test transcript isn't available."""
    steps = {"connect", "usage", "tasks", "commands", "attachments", "approvals", "clarify", "sudo",
             "secret-decline", "secret-accept", "stop", "history", "replay", "snapshot", "compression", "resume"}
    details = {}
    for message in output:
        for line in message.splitlines():
            step = line.removeprefix("Chat step: ")
            if step != line and step in steps:
                details["last_step"] = step
    for issue in issues:
        match = re.search(r"(?m)^\s*at me\.zerot2\.talaria\.LiveChatTest[^\n(]*\((LiveChatTest\.kt:\d+)\)", issue.text or "")
        if match:
            details["location"] = match.group(1)
            break
    return details


def instrumentation_cases(log):
    cases = []
    fields = {}
    for line in log.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            field, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            fields[field] = value
        if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = int(line.removeprefix("INSTRUMENTATION_STATUS_CODE: "))
            if "class" in fields and "test" in fields and code <= 0:
                status = "passed" if code == 0 else "skipped" if code in (-3, -4) else "failure"
                case = {"class": fields["class"], "name": fields["test"], "status": status}
                if status == "skipped":
                    case["reason"] = fields.get("stack", "").partition(": ")[2] or "Ignored by AndroidJUnitRunner"
                cases.append(case)
            fields.clear()
    return cases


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
        for name in ("test-env.py", "test-device.py", "test-render-fixture.py", "test-cross-client-fixture.py", "test-model-proxy.py", "test_suite.py"):
            shutil.copy(root / "scripts" / name, stage / "scripts" / name)
        yield stage


def install_debug(root, device, url):
    adb = [str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"), "-s", device]
    package = "me.zerot2.talaria.debug"
    with staged_project(root) as stage:
        subprocess.run(["./gradlew", "--console=plain", ":app:assembleDebug"], cwd=stage, check=True)
        subprocess.run(adb + ["install", "-r", str(stage / "app/build/outputs/apk/debug/app-debug.apk")], check=True)
    link = "talaria://connect?" + urlencode({"url": url})
    subprocess.run(adb + ["shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", link, "-p", package], check=True)


@contextmanager
def live_gradle(stage, env):
    registry = stage / "daemon"
    gradle = ["./gradlew", "--console=plain", f"-Dorg.gradle.daemon.registry.base={registry}"]
    try:
        # Two live builds use at most two 2 GiB Gradle heaps, with Kotlin compiled in-process.
        yield gradle + ["--max-workers=2", "-Dorg.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8",
                        "-Pkotlin.compiler.execution.strategy=in-process"]
    finally:
        pids = [match.group(1) for log in registry.glob("*/daemon-*.out.log")
                if (match := re.fullmatch(r"daemon-(\d+)\.out\.log", log.name))]
        subprocess.run(gradle + ["--stop"], cwd=stage, env=env,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
        if pids:
            # --stop acknowledges the request before the daemon's JVM shutdown hook
            # finishes updating its registry. Keep the staging tree until the writer exits.
            deadline = time.monotonic() + 30
            while True:
                status = subprocess.run(["ps", "-o", "stat=", "-p", ",".join(pids)], capture_output=True, text=True)
                if not any(state and not state.startswith("Z") for state in status.stdout.split()):
                    break
                if time.monotonic() >= deadline:
                    raise TimeoutError(f"Gradle daemons {', '.join(pids)} did not exit after --stop")
                time.sleep(0.1)


@contextmanager
def emulator_turn(serial, version):
    turn = EMULATORS[serial]
    if not turn.acquire(blocking=False):
        print(f"Hermes {version}: waiting for {serial}", flush=True)
        turn.acquire()
    try:
        yield
    finally:
        turn.release()


def clear_qa_app(adb):
    """Never carry a previous device suite's app lock or sign-in into instrumentation."""
    expected = {"emulator-5554": "Talaria_Test_API_36", "emulator-5556": "Talaria_Test_API_28"}.get(adb[-1])
    if not expected or expected not in subprocess.check_output(adb + ["emu", "avd", "name"], text=True).splitlines():
        raise RuntimeError("Refusing to clear app data outside a dedicated test AVD")
    subprocess.run(adb + ["shell", "pm", "clear", "me.zerot2.talaria.debug"], check=True, stdout=subprocess.DEVNULL)


def run_suite(root, report, device, qa, login, dialect, selected=None, include_live=True, runtime_only=False,
              legacy_ui=False, legacy_device=None, live_only=False, live_first=False):
    env = {k: v for k, v in os.environ.items() if not k.startswith("TALARIA_LIVE_")}
    env.pop("GLM_API_KEY", None)
    if device:
        env["ANDROID_SERIAL"] = device
    ui_env = dict(env, **login, TALARIA_QA_URL=qa.url, TALARIA_QA_CONTAINER=qa.server)
    live = dict(env, **login, TALARIA_LIVE_URL=qa.url,
                TALARIA_LIVE_OIDC_URL=qa.oidc_url, TALARIA_LIVE_CONTAINER=qa.server,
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
    summary = json.loads((report / "summary.json").read_text())
    summary["dashboard_dialect"] = dialect
    (report / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
    with ExitStack() as resources:
        stage = resources.enter_context(staged_project(root))
        digest = hashlib.sha256()
        for file in sorted(path for path in stage.rglob("*") if path.is_file()):
            digest.update(file.relative_to(stage).as_posix().encode() + b"\0")
            digest.update(hashlib.sha256(file.read_bytes()).digest())
        (report / "source.sha256").write_text(digest.hexdigest() + "\n")

        def lane(name, args, environment, junit=False):
            print(f"Hermes {qa.version}: running {name}", flush=True)
            log_path = report / (name + ".log")
            started = time.monotonic()
            with log_path.open("w") as log:
                proc = subprocess.run(args, cwd=stage, env=environment, stdout=log, stderr=subprocess.STDOUT)
            result = {"exit": proc.returncode}
            if not live_only and proc.returncode and args[0] == "./gradlew" and GC_THRASHING in log_path.read_text():
                log_path.rename(report / (name + "-first-attempt.log"))
                print(f"Retrying {name} after the Gradle daemon stopped", flush=True)
                with log_path.open("w") as log:
                    proc = subprocess.run(args, cwd=stage, env=environment, stdout=log, stderr=subprocess.STDOUT)
                result = {"exit": proc.returncode, "retried": True}
            if junit:
                cases = []
                diagnostic = []
                chat_issues = []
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
                            if name == "LiveChatTest":
                                chat_issues.append(issue)
                        cases.append({"class": case.get("classname"), "name": case.get("name"), "status": status})
                if name == "unit":
                    # Opt-in integration classes are separate lanes; LiveTranscriptTest is an ordinary unit suite.
                    cases = [c for c in cases if c["class"] not in {"me.zerot2.talaria." + cls for cls in all_live_classes}]
                else:
                    cases = [c for c in cases if c["class"] == "me.zerot2.talaria." + name]
                if diagnostic:
                    (report / (name + "-failures.json")).write_text(json.dumps(diagnostic, indent=2))
                if name != "unit" and any(output_messages):
                    # What the class printed: a live test narrates each step, which is what tells a failure apart.
                    (report / (name + ".out.txt")).write_text("\n".join(output_messages))
                expected = {} if os.environ.get("TALARIA_VOICE_SAMPLES") else OPT_IN_SKIPS
                for case in cases:
                    if case["status"] == "skipped":
                        case["reason"] = expected.get(case["class"] + "." + case["name"], "Unexpected JUnit skip")
                (report / (name + ".json")).write_text(json.dumps(cases, indent=2))
                result.update(cases=len(cases), passed=sum(c["status"] == "passed" for c in cases),
                              skipped=sum(c["status"] == "skipped" for c in cases),
                              failed=sum(c["status"] in ("failure", "error") for c in cases))
                # A test that needs files this machine was not given skips itself; only that skip is allowed.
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
                    if name == "LiveChatTest" and not result["ok"]:
                        result.update(chat_failure_details(output_messages, chat_issues))
            elif name.startswith("instrumentation"):
                log_text = log_path.read_text()
                cases = instrumentation_cases(log_text)
                (report / (name + ".json")).write_text(json.dumps(cases, indent=2))
                result.update(cases=len(cases), passed=sum(c["status"] == "passed" for c in cases),
                              skipped=sum(c["status"] == "skipped" for c in cases),
                              failed=sum(c["status"] == "failure" for c in cases))
                # am instrument can exit 0 even when it failed or the app process crashed.
                result["ok"] = (proc.returncode == 0 and bool(cases) and result["failed"] == 0
                                and "INSTRUMENTATION_CODE: -1" in log_text
                                and "INSTRUMENTATION_RESULT: shortMsg=" not in log_text
                                and "INSTRUMENTATION_FAILED:" not in log_text)
            elif name.startswith("device"):
                log_text = log_path.read_text()
                count = re.search(r"^Ran (\d+) tests? in", log_text, re.M)
                failures = re.search(r"^FAILED \(([^)]*)\)", log_text, re.M)
                failed = sum(int(n) for n in re.findall(r"(?:failures|errors)=(\d+)", failures.group(1))) if failures else 0
                skips = re.findall(r"^(\w+) .* \.\.\. skipped '(.+)'$", log_text, re.M)
                if skips:
                    (report / (name + "-skipped.json")).write_text(json.dumps(dict(skips), indent=2))
                result["cases"] = int(count.group(1)) if count else 0
                result.update(failed=failed, skipped=len(skips), passed=max(0, result["cases"] - failed - len(skips)))
                result["ok"] = (proc.returncode == 0 and result["cases"] > 0
                                and re.search(r"^OK(?: \(skipped=\d+\))?$", log_text, re.M) is not None)
            else:
                result["ok"] = proc.returncode == 0
            result["seconds"] = round(time.monotonic() - started, 2)
            summary[name] = result
            (report / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
            print(f"Hermes {qa.version}: {name} {result}", flush=True)
        gradle = ["./gradlew", "--console=plain"]
        if live_only:
            gradle = resources.enter_context(live_gradle(stage, env))

        def local_lanes():
            if not runtime_only:
                lane("unit", gradle + [":app:testDebugUnitTest", "--rerun"], env, junit=True)
            lane("build-runtime", gradle + [":app:assembleDebug", ":app:assembleDebugAndroidTest"], env)
            if not runtime_only:
                lane("lint", gradle + [":app:lintDebug"], env)
                lane("build-release", gradle + [":app:assembleRelease"], env)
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
                with emulator_turn(serial, qa.version):
                    lane("install-app" + suffix, adb + ["install", "-r", str(apk)], env)
                    lane("install-tests" + suffix, adb + ["install", "-r", str(test_apk)], env)
                    if summary["install-app" + suffix]["ok"] and summary["install-tests" + suffix]["ok"]:
                        if not runtime_only:
                            clear_qa_app(adb)
                        lane("instrumentation" + suffix, adb + ["shell", "am", "instrument", "-w", "-r",
                             "me.zerot2.talaria.debug.test/androidx.test.runner.AndroidJUnitRunner"], env)
                    if not runtime_only or source_fallback:
                        ui = [sys.executable, str(stage / "scripts/test-device.py"), serial, str(apk)]
                        if source_fallback:
                            ui.extend(["DeviceTests.test_seeded_transcript_displays_code_and_diagram",
                                       "DeviceTests.test_large_attachment_uses_the_chat_list_summary",
                                       "DeviceTests.test_cancel_picture_and_file_pickers_returns_to_chat",
                                       "DeviceTests.test_camera_photo_returns_to_the_chat"])
                        lane("device" + suffix, ui, ui_env)

        def live_lanes():
            recent = []
            for cls in [selected] if selected else classes:
                # The fixture allows ten password sign-ins per minute. Some classes sign in multiple times.
                if len(recent) == 3:
                    time.sleep(max(0, 61 - (time.monotonic() - recent.pop(0))))
                recent.append(time.monotonic())
                lane(cls, gradle + [":app:testDebugUnitTest", "--tests", "me.zerot2.talaria." + cls, "--rerun"], live, junit=True)

        # The device tests and the live classes of one version use the same QA server, so they never
        # overlap. With two versions, one starts with its live classes while the other has the emulators.
        parts = ([local_lanes] if device and not selected else []) + ([live_lanes] if include_live else [])
        for part in reversed(parts) if live_first else parts:
            part()
    (report / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
    return 0 if all(r["ok"] for r in summary.values() if isinstance(r, dict)) else 1
