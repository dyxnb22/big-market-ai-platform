#!/usr/bin/env python3
"""Shared-port reentry/rollback contracts; Docker is replaced at the process boundary."""
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from contextlib import redirect_stdout

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("isolated_acceptance", ROOT / "scripts/isolated-acceptance.py")
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class ReentryTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        base = Path(self.directory.name)
        self.base = base
        self.state_file = base / "runtime.json"
        infra = base / "infra.json"
        infra.write_text(json.dumps({"services": {"mysql": {"ports": [{"target": 3306, "published": 3306}]}}}))
        app = base / "app.json"
        app.write_text(json.dumps({"services": {name: {"environment": {}} for name in runner.APPS}}))
        self.state = {"prefix": "bm-verify-fixture", "restored": True,
                      "fresh_initialized": True, "acceptance_passed": True, "flyway_initialized": True,
                      "original_running": ["mysql", "big-market-market-service", "big-market-web"],
                      "infra_file": str(infra), "app_file": str(app),
                      "env": {"MYSQL_ROOT_PASSWORD": "fixture-only"}}
        self.state_file.write_text(json.dumps(self.state))
        self.commands = []
        state_patch = patch.object(runner, "STATE", self.state_file)
        state_patch.start()
        self.addCleanup(state_patch.stop)
        root_patch = patch.object(runner, "ROOT", base)
        root_patch.start()
        self.addCleanup(root_patch.stop)
        mysql_patch = patch.object(runner, "wait_mysql")
        mysql_patch.start()
        self.addCleanup(mysql_patch.stop)

    def record_command(self, args, *unused, **kwargs):
        self.commands.append(args)
        stdout = "mysql\nbig-market-web\n" if args[:2] == ["docker", "ps"] else ""
        return subprocess.CompletedProcess(args, 0, stdout=stdout)

    def active_state(self, **values):
        self.state["restored"] = False
        self.state.update(values)
        self.state_file.write_text(json.dumps(self.state))

    def test_running_ports_are_released_before_reentry_and_old_pass_is_invalidated(self):
        with patch.object(runner, "run", side_effect=self.record_command):
            runner.resume()
        stop = next(i for i, args in enumerate(self.commands) if args[:2] == ["docker", "stop"])
        up = next(i for i, args in enumerate(self.commands) if args[:2] == ["docker", "compose"])
        self.assertLess(stop, up)
        self.assertEqual(["mysql", "big-market-web"], self.commands[stop][4:])
        current = runner.load()
        self.assertFalse(current["restored"])
        self.assertTrue(current["fresh_initialized"])
        self.assertFalse(current["acceptance_passed"])
        self.assertEqual(self.state["original_running"], current["original_running"])
        self.assertEqual(["mysql", "big-market-web"], current["restore_running"])

    def test_start_failure_restores_exactly_the_previously_running_set(self):
        def fail_up(args, *unused, **kwargs):
            self.record_command(args, **kwargs)
            if args[:2] == ["docker", "compose"] and "up" in args:
                raise RuntimeError("isolated startup failed")
            return subprocess.CompletedProcess(args, 0, stdout="mysql\nbig-market-web\n")
        with patch.object(runner, "run", side_effect=fail_up):
            with self.assertRaisesRegex(RuntimeError, "isolated startup failed"):
                runner.resume()
        starts = [name for args in self.commands if args[:2] == ["docker", "start"] for name in args[2:]]
        self.assertEqual(["mysql", "big-market-web"], starts)
        self.assertTrue(runner.load()["restored"])
        self.assertFalse(runner.load()["fresh_initialized"])
        self.assertFalse(any("wait_for_stack_healthy" in part for args in self.commands for part in args))

    def test_partial_stop_failure_also_restores_the_original_running_set(self):
        def fail_stop(args, *unused, **kwargs):
            result = self.record_command(args, **kwargs)
            if args[:2] == ["docker", "stop"]:
                raise RuntimeError("partial normal stop")
            return result
        with patch.object(runner, "run", side_effect=fail_stop):
            with self.assertRaisesRegex(RuntimeError, "partial normal stop"):
                runner.resume()
        self.assertTrue(runner.load()["restored"])
        self.assertIn(["docker", "start", "big-market-web"], self.commands)
        self.assertFalse(any("up" in args for args in self.commands if args[:2] == ["docker", "compose"]))

    def test_nacos_health_failure_still_starts_and_checks_original_apps(self):
        self.state["original_running"].insert(1, "nacos")
        self.state_file.write_text(json.dumps(self.state))
        error = RuntimeError("nacos readiness failed")

        def fail_nacos(args, *unused, **kwargs):
            result = self.record_command(args, **kwargs)
            if any("120 nacos" in part for part in args):
                raise error
            return result

        with patch.object(runner, "run", side_effect=fail_nacos):
            with self.assertRaisesRegex(RuntimeError, "first error during original nacos health: nacos readiness failed") as failure:
                runner.restore()
        self.assertIs(error, failure.exception.__cause__)
        self.assertIn(["docker", "start", "mysql", "nacos"], self.commands)
        self.assertIn(["docker", "start", "big-market-market-service", "big-market-web"], self.commands)
        self.assertTrue(any("wait_for_actuator_up 127.0.0.1 8083" in part for args in self.commands for part in args))
        self.assertTrue(any("5173 120 web" in part for args in self.commands for part in args))
        for flag in ("restored", "fresh_initialized", "acceptance_passed"):
            self.assertFalse(runner.load()[flag])

    def test_isolated_stop_failures_do_not_skip_any_other_restoration_step(self):
        errors = []

        def fail_stops(args, *unused, **kwargs):
            result = self.record_command(args, **kwargs)
            if args[:2] == ["docker", "compose"] and "stop" in args:
                error = RuntimeError("isolated stop failed")
                errors.append(error)
                raise error
            return result

        with patch.object(runner, "run", side_effect=fail_stops):
            with self.assertRaisesRegex(RuntimeError, "2 operation.*first error during stop isolated apps: isolated stop failed") as failure:
                runner.restore()
        self.assertIs(errors[0], failure.exception.__cause__)
        stops = [args for args in self.commands if args[:2] == ["docker", "compose"] and "stop" in args]
        self.assertEqual(2, len(stops))
        self.assertIn("bm-verify-fixture-app", stops[0])
        self.assertIn("bm-verify-fixture-infra", stops[1])
        self.assertIn(["docker", "start", "mysql"], self.commands)
        self.assertIn(["docker", "start", "big-market-market-service", "big-market-web"], self.commands)
        self.assertTrue(any("wait_for_actuator_up 127.0.0.1 8083" in part for args in self.commands for part in args))
        self.assertTrue(any("5173 120 web" in part for args in self.commands for part in args))
        for flag in ("restored", "fresh_initialized", "acceptance_passed"):
            self.assertFalse(runner.load()[flag])

    def test_cleaned_environment_is_rejected_without_touching_docker_or_state(self):
        self.state["cleaned"] = True
        self.state_file.write_text(json.dumps(self.state))
        before = self.state_file.read_bytes()
        with patch.object(runner, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "retained isolated environment"):
                runner.resume()
            run.assert_not_called()
        self.assertEqual(before, self.state_file.read_bytes())

    def test_resume_records_entry_mode_before_initialization_and_reports_it(self):
        for initialized, expected in ((False, "fresh"), (True, "reuse")):
            with self.subTest(initialized=initialized):
                self.active_state(flyway_initialized=initialized)

                def record(args, *unused, **kwargs):
                    self.assertEqual(expected, runner.load()["entry_mode"])
                    return self.record_command(args, **kwargs)

                output = io.StringIO()
                with patch.object(runner, "run", side_effect=record), redirect_stdout(output):
                    runner.resume()
                self.assertTrue(runner.load()["flyway_initialized"])
                self.assertEqual(expected, runner.load()["entry_mode"])
                self.assertIn(f"PASS isolated {expected} secure stack started", output.getvalue())

    def test_active_actions_reject_restored_cleaned_wrong_prefix_and_uninitialized_state(self):
        for action in (runner.acceptance, runner.enable_rewards, runner.enable_platform):
            for invalid in ({"restored": True}, {"cleaned": True},
                            {"prefix": "ordinary-stack"}, {"fresh_initialized": False}):
                with self.subTest(action=action.__name__, invalid=invalid):
                    state = {**self.state, "restored": False, **invalid}
                    self.state_file.write_text(json.dumps(state))
                    before = self.state_file.read_bytes()
                    with patch.object(runner, "run") as run:
                        with self.assertRaisesRegex(RuntimeError, "active isolated environment"):
                            action()
                        run.assert_not_called()
                    self.assertEqual(before, self.state_file.read_bytes())

    def test_failed_acceptance_retry_invalidates_the_previous_pass_before_running(self):
        self.active_state()

        def fail_acceptance(args, *unused, **kwargs):
            self.assertFalse(runner.load()["acceptance_passed"])
            raise RuntimeError("acceptance retry failed")

        with patch.object(runner, "run", side_effect=fail_acceptance):
            with self.assertRaisesRegex(RuntimeError, "acceptance retry failed"):
                runner.acceptance()
        self.assertFalse(runner.load()["acceptance_passed"])

    def test_acceptance_report_failure_does_not_publish_a_pass(self):
        self.active_state()
        with patch.object(runner, "run", side_effect=self.record_command):
            with self.assertRaises(FileNotFoundError):
                runner.acceptance()
        self.assertFalse(runner.load()["acceptance_passed"])

    def test_acceptance_publishes_pass_after_saving_the_report(self):
        self.active_state()
        summary = self.base / "target/acceptance-artifacts/latest-summary.txt"
        summary.parent.mkdir(parents=True)
        summary.write_text("outcome=PASSED\n")

        def accept(args, *unused, **kwargs):
            self.assertFalse(runner.load()["acceptance_passed"])
            return self.record_command(args, **kwargs)

        with patch.object(runner, "run", side_effect=accept):
            runner.acceptance()
        self.assertTrue(runner.load()["acceptance_passed"])
        evidence = self.base / "target/fresh-secure-artifacts/fresh-secure-summary.txt"
        self.assertEqual("fresh=false\nisolated=true\nentry_mode=reuse\nisolated_prefix=bm-verify-fixture\noutcome=PASSED\n", evidence.read_text())

    def test_acceptance_summary_distinguishes_fresh_reuse_and_legacy_state(self):
        summary = self.base / "target/acceptance-artifacts/latest-summary.txt"
        summary.parent.mkdir(parents=True)
        summary.write_text("outcome=PASSED\n")
        for mode, expected_fresh, expected_mode in (("fresh", "true", "fresh"),
                                                   ("reuse", "false", "reuse"),
                                                   (None, "false", "reuse")):
            with self.subTest(mode=mode):
                self.state.pop("entry_mode", None)
                self.active_state()
                if mode is not None:
                    self.state["entry_mode"] = mode
                    self.state_file.write_text(json.dumps(self.state))
                with patch.object(runner, "run", side_effect=self.record_command):
                    runner.acceptance()
                evidence = self.base / "target/fresh-secure-artifacts/fresh-secure-summary.txt"
                self.assertEqual(f"fresh={expected_fresh}\nisolated=true\nentry_mode={expected_mode}\n"
                                 "isolated_prefix=bm-verify-fixture\noutcome=PASSED\n", evidence.read_text())

    def test_reward_startup_and_health_failures_leave_admission_incomplete(self):
        for failure in ("up", "health"):
            with self.subTest(failure=failure):
                self.active_state(features_enabled=True)
                self.state["env"]["E2E_REWARDS_ENABLED"] = "true"
                self.state_file.write_text(json.dumps(self.state))

                def fail(args, *unused, **kwargs):
                    self.assertFalse(runner.load()["features_enabled"])
                    self.assertEqual("false", runner.load()["env"]["E2E_REWARDS_ENABLED"])
                    if ((failure == "up" and "up" in args)
                            or (failure == "health" and any("wait_for_stack_healthy" in part for part in args))):
                        raise RuntimeError("reward startup failed")
                    return self.record_command(args, **kwargs)

                with patch.object(runner, "run", side_effect=fail):
                    with self.assertRaisesRegex(RuntimeError, "reward startup failed"):
                        runner.enable_rewards()
                self.assertFalse(runner.load()["features_enabled"])
                self.assertEqual("false", runner.load()["env"]["E2E_REWARDS_ENABLED"])

    def test_rewards_publish_admission_only_after_health_wait(self):
        self.active_state()

        def accept(args, *unused, **kwargs):
            self.assertFalse(runner.load()["features_enabled"])
            return self.record_command(args, **kwargs)

        with patch.object(runner, "run", side_effect=accept):
            runner.enable_rewards()
        self.assertTrue(runner.load()["features_enabled"])
        self.assertEqual("true", runner.load()["env"]["E2E_REWARDS_ENABLED"])
        self.assertTrue(any("wait_for_stack_healthy" in part for part in self.commands[-1]))

    def test_failed_platform_retry_invalidates_previous_admission(self):
        self.active_state(features_enabled=True, platform_enabled=True)
        self.state["env"]["E2E_PLATFORM_ENABLED"] = "true"
        self.state_file.write_text(json.dumps(self.state))

        def fail(args, *unused, **kwargs):
            self.assertFalse(runner.load()["platform_enabled"])
            self.assertEqual("false", runner.load()["env"]["E2E_PLATFORM_ENABLED"])
            raise RuntimeError("platform startup failed")

        with patch.object(runner, "run", side_effect=fail):
            with self.assertRaisesRegex(RuntimeError, "platform startup failed"):
                runner.enable_platform()
        self.assertFalse(runner.load()["platform_enabled"])
        self.assertEqual("false", runner.load()["env"]["E2E_PLATFORM_ENABLED"])

    def test_restore_invalidates_active_readiness_before_stopping_anything(self):
        self.active_state()

        def fail(args, *unused, **kwargs):
            self.assertFalse(runner.load()["fresh_initialized"])
            self.assertFalse(runner.load()["acceptance_passed"])
            raise RuntimeError("isolated stop failed")

        with patch.object(runner, "run", side_effect=fail):
            with self.assertRaisesRegex(RuntimeError, "isolated stop failed"):
                runner.restore()
        self.assertFalse(runner.load()["fresh_initialized"])
        self.assertFalse(runner.load()["acceptance_passed"])

    def test_default_state_directory_is_unchanged(self):
        with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": ""}):
            self.assertEqual((self.base / "data/isolated-acceptance/runtime.json").resolve(), runner.runtime_state_path())

    def test_independent_state_directories_do_not_overwrite_each_other(self):
        files = []
        for name in ("isolated-acceptance", "isolated-acceptance-defaults"):
            with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": "data/" + name}):
                state_file = runner.runtime_state_path()
            runner.private_json(state_file, {"run": name})
            for file_name in ("app.json", "infra.json", "migration-stamp"):
                (state_file.parent / file_name).write_text(name)
            files.append(state_file)
        self.assertNotEqual(files[0], files[1])
        for state_file, name in zip(files, ("isolated-acceptance", "isolated-acceptance-defaults")):
            self.assertEqual({"run": name}, json.loads(state_file.read_text()))
            for file_name in ("app.json", "infra.json", "migration-stamp"):
                self.assertEqual(name, (state_file.parent / file_name).read_text())

    def test_absolute_state_directory_inside_data_is_allowed(self):
        path = self.base / "data/isolated-acceptance-second"
        with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": str(path)}):
            self.assertEqual((path / "runtime.json").resolve(), runner.runtime_state_path())

    def test_state_directory_rejects_data_root_and_escaping_paths(self):
        for path in ("data", "data/..", "data/../../outside", str(self.base / "outside")):
            with self.subTest(path=path):
                with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": path}):
                    with self.assertRaisesRegex(RuntimeError, "strict child"):
                        runner.runtime_state_path()

    def test_state_directory_rejects_symlink_escape(self):
        data = self.base / "data"
        data.mkdir()
        outside = self.base / "outside"
        outside.mkdir()
        (data / "escape").symlink_to(outside, target_is_directory=True)
        with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": "data/escape/nested"}):
            with self.assertRaisesRegex(RuntimeError, "strict child"):
                runner.runtime_state_path()

    def test_state_directory_rejects_existing_file(self):
        path = self.base / "data/not-a-directory"
        path.parent.mkdir()
        path.write_text("existing data")
        with patch.dict(runner.os.environ, {"ISOLATED_ACCEPTANCE_STATE_DIR": str(path)}):
            with self.assertRaisesRegex(RuntimeError, "must select a directory"):
                runner.runtime_state_path()
        self.assertEqual("existing data", path.read_text())


if __name__ == "__main__":
    unittest.main()
