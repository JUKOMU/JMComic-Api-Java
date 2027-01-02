"""在只读的 Actions 任务中运行检测。只有经过字段筛选的两份 JSON 可以交给发布任务。"""

import json
import os
import subprocess
import sys
import xml.etree.ElementTree as ET
from datetime import UTC, datetime
from pathlib import Path

from status import (ACCOUNT, BEIJING, CLIENTS, HEAVY, METHODS, REVIEWABLE, attach_review,
                    due_intervals, merge, observations, timestamp)

HERE = Path(__file__).resolve().parent


def process_env(with_account):
    keys = ["PATH", "CLASSPATH", "HOME", "LANG", "JAVA_HOME", "LD_LIBRARY_PATH"]
    if with_account:
        keys.extend(("JM_USERNAME", "JM_PASSWORD"))
    return {key: os.environ[key] for key in keys if key in os.environ}


def java_probe(client, intervals):
    account = ACCOUNT in intervals
    try:
        result = subprocess.run(
            ["java", "-Djava.awt.headless=true", "StatusProbe", client.upper(),
             str(account), str(HEAVY in intervals)],
            env=process_env(account), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            timeout=360, check=True,
        )
        return json.loads(result.stdout)
    except subprocess.TimeoutExpired:
        print(f"::warning::{client} 客户端超出进程时限")
        return {"results": {}, "stop": "budget"}
    except (subprocess.CalledProcessError, json.JSONDecodeError):
        # SDK 的未处理异常可能含响应正文及个人信息，禁止回显子进程异常流。
        print(f"::warning::{client} 客户端进程未能生成报告")
        return {"results": {}, "stop": "runner"}


def review_html(report, results):
    """按本轮到期项复核，包括站点受限后 Java 尚未执行的查询。"""
    samples = report.get("samples", {}).copy()
    login = results.get("login", {}).get("outcome")
    can_login = login in {"ok", "network", "client_restricted"} and report.get("stop") != "auth"
    credentials = bool(os.getenv("JM_USERNAME") and os.getenv("JM_PASSWORD"))
    # 目录的首次成功可能保留在方法结果中，后续取样遇到的限流仍对整个站点生效。
    rate_limited = report.get("siteRestriction") == "rate_limited" or any(
        name != "fetchImageBytes" and item.get("restriction") == "rate_limited"
        for name, item in results.items())
    if login == "client_restricted" and samples.get("site"):
        # Java 尚未发出登录请求。仅允许使用 SDK 本轮选定的站点，并由 Python 先确认公开查询可用。
        samples["loginSite"] = samples["site"]
    request = {"public": [], "account": [], "samples": samples}
    for name, result in results.items():
        if result["outcome"] not in REVIEWABLE:
            continue
        if name == "fetchImageBytes" and result["outcome"] == "restricted":
            continue
        if name != "fetchImageBytes" and rate_limited:
            attach_review(result, {"review": "rate_pause"})
            continue
        if not samples.get("site"):
            attach_review(result, {"review": "unavailable"})
            continue
        account = METHODS[name][1] == ACCOUNT or (
            name.startswith("getCreator") and can_login and credentials)
        if account and not can_login:
            continue
        if account and not credentials:
            attach_review(result, {"review": "credentials"})
            continue
        request["account" if account else "public"].append(name)
    # 首个站点请求受限时先复核该入口，避免 Python 也受限时继续整轮查询。
    if "getLatest" in request["public"]:
        request["public"].remove("getLatest")
        request["public"].insert(0, "getLatest")
    request["requirePublicSuccess"] = login == "client_restricted"
    methods = request["public"] + request["account"]
    if not methods:
        return
    try:
        result = subprocess.run(
            [sys.executable, str(HERE / "python/html_check.py")],
            input=json.dumps(request).encode(), env=process_env(bool(request["account"])),
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=200, check=True,
        )
        reviews = json.loads(result.stdout)
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired, json.JSONDecodeError):
        print("::warning::Python 辅助复核未完成，已保留 Java 原生结果")
        reviews = {}
    for name in methods:
        attach_review(results[name], reviews.get(name, {"review": "unavailable"}))


def collect(previous, now, run_id, commit, version, force=False):
    intervals = due_intervals(previous, now, force)
    sample = {
        "schemaVersion": 1, "runId": run_id, "startedAt": timestamp(now),
        "commit": commit, "version": version, "results": {}, "clientStops": {},
    }
    for client in CLIENTS:
        report = java_probe(client, intervals)
        current = observations(report, client, intervals, datetime.now(UTC))
        if client == "html":
            review_html(report, current)
        sample["results"][client] = current
        # 只汇总本轮中止原因，不能从快照内不同周期的旧观测推断当前客户端状态。
        if report.get("stop"):
            sample["clientStops"][client] = report["stop"]
    return sample


def write_report(previous_path, output):
    previous = None
    run_id = int(os.environ["GITHUB_RUN_ID"])
    if previous_path.exists():
        previous = json.loads(previous_path.read_text(encoding="utf-8"))
        if previous["schemaVersion"] != 1:
            raise ValueError("统计数据版本不兼容，停止发布")
        if previous["runId"] >= run_id:
            print("此轮或更新的检测已归档，不重复计数")
            return
    now = datetime.now(UTC)
    version = ET.parse(HERE.parents[1] / "pom.xml").getroot().findtext("{*}version")
    sample = collect(previous or {}, now, run_id, os.environ["GITHUB_SHA"], version,
                     os.environ["GITHUB_EVENT_NAME"] == "workflow_dispatch")
    snapshot = merge(previous or {}, sample)
    output.mkdir(parents=True, exist_ok=True)
    for name, data in (("status.json", snapshot), ("sample.jsonl", sample)):
        with (output / name).open("w", encoding="utf-8", newline="\n") as stream:
            json.dump(data, stream, ensure_ascii=False, separators=(",", ":"), allow_nan=False)
            stream.write("\n")
    day = now.astimezone(BEIJING).date().isoformat()
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as stream:
        print(f"day={day}", file=stream)
    print(f"已生成 {day} 的检测结果，共 {sum(map(len, sample['results'].values()))} 项")


if __name__ == "__main__":
    write_report(Path(sys.argv[1]), Path(sys.argv[2]))
