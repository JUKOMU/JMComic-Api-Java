"""使用固定时间和虚拟结果覆盖调度、历史归档和公开字段边界，不访问真实服务。"""

import json
import os
import unittest
from datetime import UTC, datetime, timedelta
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import monitor
from status import (ACCOUNT, CLIENTS, HEAVY, PUBLIC, due_intervals, due_methods, merge,
                    merge_result, observations, timestamp)

START = datetime(2027, 1, 2, 15, 37, tzinfo=UTC)
ALL = {PUBLIC, ACCOUNT, HEAVY}


def report(client, intervals, now):
    return {
        "results": {name: {"outcome": "ok", "checkedAt": timestamp(now), "latencyMs": 7}
                    for name in due_methods(client, intervals)},
        "samples": {"album": "private-sample"},
    }


def sample(now, intervals, commit):
    return {
        "schemaVersion": 1, "startedAt": timestamp(now), "commit": commit,
        "results": {c: observations(report(c, intervals, now), c, intervals, now) for c in CLIENTS},
    }


class StatusTest(unittest.TestCase):
    def test_read_only_scope_and_client_support(self):
        api = set(due_methods("api", ALL))
        html = set(due_methods("html", ALL))
        self.assertEqual((len(api), len(html)), (41, 36))
        self.assertEqual(api - html, {"getAlbumDownloadInfo", "getRandomRecommend", "getTagsFavorite",
                                      "getNotifications", "getUnreadCount"})
        self.assertNotIn("doDailyCheckin", api)
        self.assertNotIn("toggleNovelLike", api)

    def test_delayed_runs_use_time_slots_not_elapsed_seconds(self):
        old = merge({}, sample(START, ALL, "old"))
        self.assertEqual(due_intervals({}, START), ALL)
        self.assertEqual(due_intervals(old, START + timedelta(minutes=20)), {PUBLIC})
        self.assertEqual(due_intervals(old, START + timedelta(minutes=30)), {PUBLIC, ACCOUNT})
        self.assertEqual(due_intervals(old, START + timedelta(hours=3)), ALL)
        self.assertEqual(due_intervals(old, START, force=True), ALL)
        del old["methods"]["getCreatorAuthors"]["html"]
        self.assertEqual(due_intervals(old, START + timedelta(minutes=20)), ALL)

    def test_archive_does_not_recount_carried_results(self):
        first = merge({}, sample(START, ALL, "old"))
        delta = sample(START + timedelta(minutes=30), {PUBLIC, ACCOUNT}, "new")
        latest = merge(first, delta)
        self.assertNotIn("fetchImageBytes", delta["results"]["api"])
        self.assertNotIn("html", latest["methods"]["getNotifications"])
        self.assertEqual(latest["methods"]["getCreatorWorks"], first["methods"]["getCreatorWorks"])
        self.assertEqual(latest["methods"]["getAlbum"]["api"]["commit"], "new")
        self.assertEqual(latest["methods"]["login"]["html"]["commit"], "new")

    def test_failure_recovery_and_independent_python_evidence(self):
        def update(old, minutes, outcome, **extra):
            item = {"outcome": outcome, "checkedAt": timestamp(START + timedelta(minutes=minutes)), **extra}
            return merge_result(old, item, "head", PUBLIC)

        good = update({}, 0, "ok")
        first = update(good, 30, "network")
        self.assertEqual(first["status"], "pending")
        second = update(first, 60, "parse")
        self.assertEqual(second["status"], "failed")
        degraded = update(second, 90, "parse", review="page")
        self.assertEqual(degraded["status"], "degraded")
        self.assertEqual(degraded["lastSuccessAt"], good["checkedAt"])
        self.assertEqual(update(degraded, 120, "ok")["failures"], 0)
        self.assertEqual(update(second, 200, "network")["status"], "pending")
        limited = update(first, 60, "restricted")
        self.assertEqual(limited["status"], "restricted")
        self.assertEqual(update(limited, 90, "parse")["status"], "pending")

    def test_login_failure_and_sensitive_fields(self):
        raw = report("html", {PUBLIC}, START)
        raw["results"]["login"] = {"outcome": "login_rejected", "checkedAt": timestamp(START),
                                   "message": "private-exception", "user": "private-user"}
        data = observations(raw, "html", {PUBLIC, ACCOUNT}, START)
        self.assertEqual(data["getAlbum"]["outcome"], "ok")
        self.assertEqual(data["getFavorites"]["outcome"], "login_failed")
        self.assertNotIn("private", json.dumps(data))
        raw["results"]["login"]["outcome"] = "credentials"
        self.assertEqual(observations(raw, "html", {ACCOUNT}, START)["getTasks"]["outcome"], "credentials")
        raw["results"]["login"]["outcome"] = "private-text"
        with self.assertRaises(ValueError):
            observations(raw, "html", {ACCOUNT}, START)

    def test_blocked_client_does_not_invoke_python(self):
        raw = {"results": {"getAlbum": {"outcome": "network", "checkedAt": timestamp(START)}},
               "stop": "restricted"}
        with patch("monitor.subprocess.run") as run:
            monitor.review_html(raw)
            run.assert_not_called()
        data = observations(raw, "html", ALL, START)
        self.assertEqual(data["getAlbum"]["outcome"], "network")
        self.assertEqual(data["getPhoto"]["outcome"], "restricted")

    def test_midnight_and_rerun_are_idempotent(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = {"GITHUB_OUTPUT": str(root / "output"), "GITHUB_RUN_ID": "10",
                   "GITHUB_SHA": "a" * 40, "GITHUB_EVENT_NAME": "schedule"}
            midnight = datetime(2027, 1, 2, 16, 0, tzinfo=UTC)
            with patch.dict(os.environ, env), patch("monitor.datetime") as clock, \
                    patch("monitor.java_probe", side_effect=lambda c, i: report(c, i, midnight)) as probe:
                clock.now.return_value = midnight
                monitor.write_report(root / "absent", root / "first")
                monitor.write_report(root / "first/status.json", root / "rerun")
                self.assertEqual(probe.call_count, 2)
            self.assertEqual((root / "output").read_text().splitlines(), ["day=2027-01-03"])
            self.assertFalse((root / "rerun").exists())
            history = (root / "first/sample.jsonl").read_text(encoding="utf-8")
            self.assertEqual(len(history.splitlines()), 1)
            self.assertNotIn("private-sample", history)
            self.assertEqual(json.loads(history)["runId"], 10)
