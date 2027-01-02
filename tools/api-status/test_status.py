"""使用固定时间和虚拟结果覆盖调度、历史归档和公开字段边界，不访问真实服务。"""

import json
import os
import unittest
from datetime import UTC, datetime, timedelta
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import monitor
from status import (ACCOUNT, CLIENTS, HEAVY, PUBLIC, attach_review, due_intervals, due_methods, merge,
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
        self.assertEqual((len(api), len(html)), (40, 36))
        self.assertEqual(api - html, {"getRandomRecommend", "getTagsFavorite", "getNotifications", "getUnreadCount"})
        self.assertNotIn("getAlbumDownloadInfo", api)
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
        first["methods"]["getAlbumDownloadInfo"] = {"interval": HEAVY, "api": {"status": "pending"}}
        delta = sample(START + timedelta(minutes=30), {PUBLIC, ACCOUNT}, "new")
        latest = merge(first, delta)
        self.assertNotIn("getAlbumDownloadInfo", latest["methods"])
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

    def test_blocked_first_page_reviews_due_items_without_rechecking_successes(self):
        raw = {
            "results": {
                "getLatest": {"outcome": "restricted", "restriction": "challenge",
                              "checkedAt": timestamp(START), "latencyMs": 96},
                "fetchImageBytes": {"outcome": "ok", "checkedAt": timestamp(START), "latencyMs": 253},
            },
            "stop": "restricted", "siteRestriction": "challenge",
            "samples": {"site": "example.invalid", "albums": "1,2,3"},
        }
        with patch.dict(os.environ, {"JM_USERNAME": "tester", "JM_PASSWORD": "test-value"}), \
                patch("monitor.java_probe", side_effect=[report("api", ALL, START), raw]), \
                patch("monitor.subprocess.run") as run:
            run.return_value.stdout = json.dumps({
                "getLatest": {"review": "python", "reviewLatencyMs": 143, "message": "private-data"},
                "getNovelList": {"review": "page", "reviewLatencyMs": 354},
                "getPhoto": {"review": "failed", "reviewLatencyMs": 77},
                "login": {"review": "python", "reviewLatencyMs": 120},
            })
            delta = monitor.collect({}, START, 1, "fix", "v2.1.0")
            run.assert_called_once()
            request = json.loads(run.call_args.kwargs["input"])
        self.assertEqual(request["public"][0], "getLatest")
        self.assertEqual(set(request["public"] + request["account"]),
                         set(due_methods("html", ALL)) - {"fetchImageBytes"})
        self.assertIn("login", request["account"])
        self.assertEqual(request["samples"]["loginSite"], "example.invalid")
        self.assertTrue(request["requirePublicSuccess"])
        self.assertNotIn("test-value", json.dumps(request))
        self.assertNotIn("private-data", json.dumps(delta))
        self.assertNotIn("example.invalid", json.dumps(delta))
        methods = merge({}, delta)["methods"]
        latest = methods["getLatest"]["html"]
        self.assertEqual((latest["outcome"], latest["status"], latest["restriction"]),
                         ("restricted", "degraded", "challenge"))
        self.assertEqual((latest["latencyMs"], latest["reviewLatencyMs"]), (96, 143))
        self.assertIsNone(latest["lastSuccessAt"])
        self.assertEqual(methods["getNovelList"]["html"]["status"], "degraded")
        self.assertEqual(methods["getPhoto"]["html"]["status"], "review_failed")
        self.assertNotIn("latencyMs", methods["getPhoto"]["html"])
        self.assertEqual(methods["login"]["html"]["outcome"], "client_restricted")
        self.assertEqual(methods["fetchImageBytes"]["html"]["status"], "ok")

    def test_rate_limit_does_not_start_more_site_requests(self):
        for source in ("site", "method"):
            with self.subTest(source=source), patch("monitor.subprocess.run") as run:
                latest = {"outcome": "restricted", "checkedAt": timestamp(START), "latencyMs": 86}
                raw = {"results": {"getLatest": latest}, "stop": "restricted", "samples": {"site": "example.invalid"}}
                if source == "site":
                    raw["siteRestriction"] = "rate_limited"
                else:
                    latest["restriction"] = "rate_limited"
                data = observations(raw, "html", {PUBLIC}, START)
                monitor.review_html(raw, data)
                run.assert_not_called()
                self.assertEqual(data["getLatest"]["review"], "rate_pause")

    def test_cdn_rate_limit_does_not_stop_public_review_or_retry_rejected_login(self):
        raw = report("html", {PUBLIC, HEAVY}, START)
        raw["samples"]["site"] = "example.invalid"
        raw["results"]["getLatest"]["outcome"] = "network"
        raw["results"]["fetchImageBytes"].update(outcome="restricted", restriction="rate_limited")
        raw["results"]["login"] = {"outcome": "login_rejected", "checkedAt": timestamp(START)}
        data = observations(raw, "html", ALL, START)
        with patch.dict(os.environ, {"JM_USERNAME": "tester", "JM_PASSWORD": "test-value"}), \
                patch("monitor.subprocess.run") as run:
            run.return_value.stdout = '{"getLatest":{"review":"python"}}'
            monitor.review_html(raw, data)
        request = json.loads(run.call_args.kwargs["input"])
        self.assertEqual(request["public"], ["getLatest"])
        self.assertFalse(request["account"])
        self.assertNotIn("JM_PASSWORD", run.call_args.kwargs["env"])
        self.assertNotIn("review", data["fetchImageBytes"])
        self.assertNotIn("review", data["login"])

    def test_public_only_review_never_receives_credentials_or_low_frequency_queries(self):
        raw = {"stop": "restricted", "samples": {"site": "example.invalid"}, "results": {}}
        data = observations(raw, "html", {PUBLIC}, START)
        with patch.dict(os.environ, {"JM_USERNAME": "tester", "JM_PASSWORD": "test-value"}), \
                patch("monitor.subprocess.run") as run:
            run.return_value.stdout = "{}"
            monitor.review_html(raw, data)
        request = json.loads(run.call_args.kwargs["input"])
        self.assertEqual(set(request["public"]), set(due_methods("html", {PUBLIC})))
        self.assertFalse(request["account"])
        self.assertNotIn("JM_PASSWORD", run.call_args.kwargs["env"])
        self.assertEqual(data["getPhoto"]["review"], "unavailable")

    def test_review_rejects_raw_text_and_invalid_timings(self):
        for value in ({"review": "private-data"}, {"review": "page", "reviewLatencyMs": -1}):
            with self.assertRaises(ValueError):
                attach_review({"outcome": "client_restricted"}, value)

    def test_client_stop_only_describes_current_run(self):
        blocked = {"results": {"getLatest": {"outcome": "restricted", "checkedAt": timestamp(START),
                                              "latencyMs": 86}}, "stop": "restricted"}
        with patch("monitor.java_probe", side_effect=[report("api", ALL, START), blocked]):
            first = monitor.collect({}, START, 1, "first", "v2.1.0")
        self.assertEqual(first["clientStops"], {"html": "restricted"})
        old = merge({}, first)
        later = START + timedelta(minutes=10)
        with patch("monitor.java_probe", side_effect=lambda c, i: report(c, i, later)):
            second = monitor.collect(old, later, 2, "next", "v2.1.0")
        current = merge(old, second)
        self.assertEqual(current["clientStops"], {})
        self.assertEqual(current["methods"]["getLatest"]["html"]["status"], "ok")
        self.assertEqual(current["methods"]["getCreatorWorks"]["html"]["status"], "client_restricted")

    def test_inconclusive_results_preserve_last_success_without_counting_failures(self):
        previous = {"lastSuccessAt": timestamp(START), "failures": 1}
        for outcome in ("sample", "dependency", "client_restricted", "profile_empty"):
            with self.subTest(outcome=outcome):
                entry = {"outcome": outcome, "checkedAt": timestamp(START + timedelta(minutes=30))}
                result = merge_result(previous, entry, "new", PUBLIC)
                self.assertEqual(result["status"], outcome)
                self.assertEqual(result["failures"], 0)
                self.assertEqual(result["lastSuccessAt"], previous["lastSuccessAt"])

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
