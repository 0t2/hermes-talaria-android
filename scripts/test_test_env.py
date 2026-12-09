"""Exercise the two-version runner without Docker, Gradle, or an emulator."""
import contextlib
import importlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import threading
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import test_suite

test_env = importlib.import_module("test-env")


class VersionRunsTest(unittest.TestCase):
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

        def run_version(options, qa, report, parallel_live):
            self.assertEqual(threading.get_ident(), main_thread)
            self.assertFalse(parallel_live)
            self.assertTrue(report.name.endswith(f"-hermes-{qa.version}"))
            return int(qa.version == "0.23.6")

        for action in ("test", "local", "runtime"):
            with self.subTest(action=action), patch.object(test_env, "run_version", side_effect=run_version) as run:
                self.assertEqual(test_env.run_suites(SimpleNamespace(action=action), self.versions), 1)
                self.assertEqual([call.args[1] for call in run.call_args_list], self.versions)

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
