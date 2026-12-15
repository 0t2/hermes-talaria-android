"""Exercise the two-version runner without Docker, Gradle, or an emulator."""
import contextlib
import importlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import test_suite

test_env = importlib.import_module("test-env")


class VersionRunsTest(unittest.TestCase):
    def test_clear_only_the_debug_app_on_the_expected_test_avd(self):
        with patch.object(subprocess, "check_output", return_value="Talaria_Test_API_36\r\nOK\r\n"), \
                patch.object(subprocess, "run") as run:
            for serial in ("phone", "emulator-5556"):
                with self.assertRaises(RuntimeError):
                    test_suite.clear_qa_app(["adb", "-s", serial])
            run.assert_not_called()
            test_suite.clear_qa_app(["adb", "-s", "emulator-5554"])
            run.assert_called_once_with(["adb", "-s", "emulator-5554", "shell", "pm", "clear",
                                         "me.zerot2.talaria.debug"], check=True, stdout=subprocess.DEVNULL)

    def setUp(self):
        resources = contextlib.ExitStack()
        self.addCleanup(resources.close)
        work = resources.enter_context(tempfile.TemporaryDirectory())
        self.root = Path(work)
        self.dev = self.root / ".dev"
        self.versions = list(test_env.QA.values())
        resources.enter_context(patch.multiple(test_env, ROOT=self.root, DEV=self.dev))
        self.output = resources.enter_context(contextlib.redirect_stdout(io.StringIO()))
        self.errors = resources.enter_context(contextlib.redirect_stderr(io.StringIO()))

    def summaries(self):
        return {row["hermes_version"]: row for row in
                [json.loads(path.read_text()) for path in self.dev.glob("test-results/*/summary.json")]}

    def test_chat_failure_summary_only_exposes_a_known_step_and_source_location(self):
        output = ["Chat step: sudo\nSensitive reply\nChat step: secret-decline\nChat step: private-value"]
        issue = SimpleNamespace(text="Assertion failed: private-value\n" + "\tat library.run(Library.kt:10)\n" * 12
                                + "\tat me.zerot2.talaria.LiveChatTest$case$1.invokeSuspend(LiveChatTest.kt:318)")
        self.assertEqual(test_suite.chat_failure_details(output, [issue]),
                         {"last_step": "secret-decline", "location": "LiveChatTest.kt:318"})
        self.assertEqual(test_suite.chat_failure_details(["Chat step: private-value"], [SimpleNamespace(text=None)]), {})

    def test_live_runs_both_and_keeps_going_after_one_setup_fails(self):
        both_started = threading.Barrier(2, timeout=5)

        def docker_up(qa):
            both_started.wait()
            if qa.version == "0.23.6":
                raise SystemExit("fixture could not start")

        options = SimpleNamespace(action="live", api=36, live_class="LiveDashboardTest")
        with contextlib.ExitStack() as mocks:
            prepare = mocks.enter_context(patch.object(test_env, "prepare_docker"))
            mocks.enter_context(patch.object(test_env, "docker_up", side_effect=docker_up))
            stop = mocks.enter_context(patch.object(test_env.Qa, "stop", autospec=True))
            mocks.enter_context(patch.object(test_env, "credentials", return_value={}))
            mocks.enter_context(patch.object(test_env, "dashboard_dialect", return_value="session_authority"))
            suite = mocks.enter_context(patch.object(test_suite, "run_suite", return_value=0))
            self.assertEqual(test_env.run_suites(options, self.versions), 1)

        for qa in self.versions:
            prepare.assert_any_call(qa, True)
            stop.assert_any_call(qa)
        suite.assert_called_once()
        self.assertEqual(suite.call_args.args[3].version, "1.0.0")
        self.assertEqual(suite.call_args.args[5], "session_authority")
        self.assertEqual(suite.call_args.args[6], options.live_class)
        self.assertTrue(suite.call_args.kwargs["live_only"])
        summaries = self.summaries()
        self.assertEqual(summaries["0.23.6"]["setup"], {"ok": False, "reason": "fixture could not start"})
        self.assertNotIn("setup", summaries["1.0.0"])
        self.assertIn("Hermes 0.23.6: FAILED", self.output.getvalue())
        self.assertIn("Hermes 1.0.0: PASSED", self.output.getvalue())

    def test_device_suites_finish_each_version_before_starting_the_next(self):
        main_thread = threading.get_ident()

        def run_version(options, qa, report, parallel, live_first):
            self.assertEqual(threading.get_ident(), main_thread)
            self.assertFalse(parallel)
            self.assertFalse(live_first)
            self.assertTrue(report.name.endswith(f"-hermes-{qa.version}"))
            return int(qa.version == "0.23.6")

        for action in ("local", "runtime"):
            with self.subTest(action=action), patch.object(test_env, "run_version", side_effect=run_version) as run:
                self.assertEqual(test_env.run_suites(SimpleNamespace(action=action), self.versions), 1)
                self.assertEqual([call.args[1] for call in run.call_args_list], self.versions)

    def test_one_version_keeps_its_order_and_reports_alone(self):
        with patch.object(test_env, "run_version", return_value=0) as run:
            self.assertEqual(test_env.run_suites(SimpleNamespace(action="test"), self.versions[1:]), 0)
        self.assertEqual(run.call_args.args[3:], (False, False))
        self.assertNotIn("All versions", self.output.getvalue())

    def test_two_versions_swap_the_emulators_and_the_live_classes(self):
        name = "LiveFilesTest"
        sources = self.root / "app/src/test/java/me/zerot2/talaria"
        sources.mkdir(parents=True)
        (sources / f"{name}.kt").touch()
        both_started = threading.Barrier(2, timeout=5)
        guard = threading.Lock()
        lanes = {}
        busy = set()
        overlaps = []

        @contextlib.contextmanager
        def staged_project(root):
            with tempfile.TemporaryDirectory(dir=root) as work:
                yield Path(work)

        def gradle(args, cwd, env):
            results = cwd / "app/build/test-results/testDebugUnitTest"
            results.mkdir(parents=True, exist_ok=True)
            if "--tests" in args:
                lanes.setdefault(cwd, []).append("live " + env["TALARIA_LIVE_URL"])
                cls = args[args.index("--tests") + 1]
            elif ":app:testDebugUnitTest" in args:
                lanes.setdefault(cwd, []).append("unit")
                cls = "me.zerot2.talaria.SomeTest"
            else:
                lanes.setdefault(cwd, []).append("build")
                for apk in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
                    path = cwd / "app/build/outputs/apk" / apk
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.touch()
                return
            (results / f"TEST-{cls}.xml").write_text(f'<testsuite><testcase classname="{cls}" name="works"/></testsuite>')

        def on_emulator(args, cwd, stdout):
            serial = args[args.index("emulator-5554" if "emulator-5554" in args else "emulator-5556")]
            with guard:
                if serial in busy:
                    overlaps.append(serial)
                busy.add(serial)
                if lanes.setdefault(cwd, [])[-1] != serial:
                    lanes[cwd].append(serial)
            # Long enough for the other version to reach this emulator if nothing held it back.
            time.sleep(0.05)
            if "instrument" in args:
                stdout.write("INSTRUMENTATION_STATUS: class=me.zerot2.talaria.SomeTest\nINSTRUMENTATION_STATUS: test=works\n"
                             "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_CODE: -1\n")
            elif "install" not in args:
                stdout.write("Ran 1 test in 0.050s\n\nOK\n")
            stdout.flush()
            with guard:
                busy.discard(serial)

        def run(args, cwd=None, env=None, stdout=None, **kwargs):
            if args[0] == "./gradlew":
                gradle(args, cwd, env)
            else:
                on_emulator(args, cwd, stdout)
            return subprocess.CompletedProcess(args, 0)

        options = SimpleNamespace(action="test", api=36, live_class=None)
        with contextlib.ExitStack() as mocks:
            prepare = mocks.enter_context(patch.object(test_env, "prepare_docker"))
            mocks.enter_context(patch.object(test_env, "docker_up", side_effect=lambda qa: both_started.wait()))
            mocks.enter_context(patch.object(test_env, "android_up",
                                             side_effect=lambda api, qa: "emulator-5554" if api == 36 else "emulator-5556"))
            mocks.enter_context(patch.object(test_env, "credentials", return_value={}))
            mocks.enter_context(patch.object(test_env, "dashboard_dialect", return_value="legacy"))
            stop = mocks.enter_context(patch.object(test_env.Qa, "stop", autospec=True))
            mocks.enter_context(patch.dict(os.environ, ANDROID_HOME=str(self.root)))
            mocks.enter_context(patch.object(test_suite, "staged_project", staged_project))
            clear = mocks.enter_context(patch.object(test_suite, "clear_qa_app"))
            mocks.enter_context(patch.object(test_suite.subprocess, "run", side_effect=run))
            self.assertEqual(test_env.run_suites(options, self.versions), 0)

        self.assertCountEqual([c.args[0][-1] for c in clear.call_args_list], ["emulator-5554", "emulator-5556"] * 2)
        first, second = self.versions
        build = ["unit", "build", "build", "build"]
        for qa in self.versions:
            prepare.assert_any_call(qa, True)
            stop.assert_any_call(qa)
        self.assertEqual(overlaps, [])
        self.assertCountEqual(lanes.values(), [
            build + ["emulator-5554", "emulator-5556", "live " + first.url],
            ["live " + second.url] + build + ["emulator-5554", "emulator-5556"],
        ])
        summaries = self.summaries()
        for qa in self.versions:
            for lane in ("unit", "instrumentation", "device", "instrumentation-api28", "device-api28", name):
                self.assertTrue(summaries[qa.version][lane]["ok"], (qa.version, lane))
                self.assertGreaterEqual(summaries[qa.version][lane]["seconds"], 0)
            self.assertIn(f"Hermes {qa.version}: PASSED", self.output.getvalue())
        self.assertIn("All versions: ", self.output.getvalue())

    def test_live_gradle_has_a_bounded_heap_and_stops_its_own_daemon(self):
        with patch.object(test_suite.subprocess, "run") as run:
            with test_suite.live_gradle(self.root, {}) as first:
                with test_suite.live_gradle(self.root / "other", {}) as second:
                    self.assertNotEqual(first[2], second[2])
                    for command in (first, second):
                        self.assertIn("--max-workers=2", command)
                        self.assertIn("-Dorg.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8", command)
                        self.assertIn("-Pkotlin.compiler.execution.strategy=in-process", command)
            self.assertEqual([call.args[0] for call in run.call_args_list],
                             [second[:3] + ["--stop"], first[:3] + ["--stop"]])

    def test_passing_live_lane_waits_for_daemon_before_deleting_stage(self):
        name = "LiveRestartTest"
        options = SimpleNamespace(action="live", api=36, live_class=name)
        sources = self.root / "app/src/test/java/me/zerot2/talaria"
        sources.mkdir(parents=True)
        (sources / f"{name}.kt").touch()
        shutdown_checks = []
        stop_requested = False

        @contextlib.contextmanager
        def staged_project(root):
            with tempfile.TemporaryDirectory(dir=root) as work:
                yield Path(work)
                self.assertEqual(shutdown_checks, ["S", ""])

        def run(args, cwd=None, **kwargs):
            nonlocal stop_requested
            if args[0] == "ps":
                self.assertTrue(stop_requested)
                self.assertEqual(args, ["ps", "-o", "stat=", "-p", "12345"])
                state = "S" if not shutdown_checks else ""
                shutdown_checks.append(state)
                return subprocess.CompletedProcess(args, 0 if state else 1, stdout=state)
            if args[-1] == "--stop":
                stop_requested = True
            else:
                registry = cwd / "daemon/9.9.3"
                registry.mkdir(parents=True)
                (registry / "daemon-12345.out.log").touch()
                results = cwd / "app/build/test-results/testDebugUnitTest"
                results.mkdir(parents=True)
                (results / f"TEST-{name}.xml").write_text(
                    f'<testsuite><testcase classname="me.zerot2.talaria.{name}" name="restart"/></testsuite>'
                )
            return subprocess.CompletedProcess(args, 0)

        with contextlib.ExitStack() as mocks:
            for target in ("prepare_docker", "docker_up", "dashboard_dialect"):
                mocks.enter_context(patch.object(test_env, target, return_value=None))
            mocks.enter_context(patch.object(test_env, "credentials", return_value={}))
            mocks.enter_context(patch.object(test_env.Qa, "stop"))
            mocks.enter_context(patch.object(test_suite, "staged_project", staged_project))
            mocks.enter_context(patch.object(test_suite.subprocess, "run", side_effect=run))
            self.assertEqual(test_env.run_suites(options, self.versions[1:]), 0)

        summary = self.summaries()["1.0.0"]
        self.assertEqual(summary[name]["passed"], 1)
        self.assertNotIn("runner", summary)

    def test_runner_reports_traceback_and_filesystem_error(self):
        report = self.dev / "test-results"
        report.mkdir(parents=True)
        test_env.write_summary(report / "summary.json", {"hermes_version": "1.0.0"})
        try:
            raise OSError(66, "Directory not empty", "/tmp/staged/daemon")
        except OSError as error:
            test_env.record_failure(report, "runner", error)
        details = (report / "runner-error.log").read_text()
        self.assertIn("Traceback", details)
        self.assertIn("Directory not empty: '/tmp/staged/daemon'", details)
        self.assertIn(details, self.errors.getvalue())
