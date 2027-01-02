"""按客户端合并最新状态，并为统计分支生成仅含本轮观测值的记录。"""

from datetime import UTC, datetime, timedelta, timezone


PUBLIC, ACCOUNT, HEAVY = 30, 120, 360
CLIENTS = ("api", "html")
BEIJING = timezone(timedelta(hours=8))

# 方法名与文档、Java 检测项共用。查询用的 POST 可以纳入，写操作不在清单里。
GROUPS = (
    ("漫画", PUBLIC, "getAlbum getComicRead getPhoto search getCategories getComments"),
    ("漫画", HEAVY, "getCategoriesList fetchImageBytes"),
    ("发现", PUBLIC, "getHotTags getLatest getRandomRecommend getPromote getPromoteList "
                    "getSerialization getWeeklyPicksList getWeeklyPicksDetail"),
    ("小说", PUBLIC, "getNovelList getNovelDetail getNovelChapter searchNovels"),
    ("小说", ACCOUNT, "getNovelFavorites"),
    ("创作者", HEAVY, "getCreatorAuthors getCreatorWorks getCreatorAuthorWorks "
                     "getCreatorWorkInfo getCreatorWorkDetail"),
    ("账号与收藏", ACCOUNT, "login getUserProfile getFavorites getTagsFavorite getTagsBlock getWatchHistory"),
    ("通知与追踪", ACCOUNT, "getNotifications getUnreadCount getAlbumSertracking getAlbumTrackingList getTasks"),
    ("签到", ACCOUNT, "getDailyCheckInStatus getDailyCheckInOptions filterDailyCheckInList"),
)
METHODS = {name: (group, interval) for group, interval, names in GROUPS for name in names.split()}
API_ONLY = {"getTagsFavorite", "getRandomRecommend", "getNotifications", "getUnreadCount"}
FAILURES = {"network", "response", "parse", "invalid"}
STOP_REASONS = {"restricted", "initialization", "budget", "runner", "auth"}
SKIPS = {"credentials", "login_failed", "dependency", "sample", "login_rejected",
         "client_restricted", "profile_empty"}
OUTCOMES = {"ok"} | FAILURES | STOP_REASONS | SKIPS
RESTRICTIONS = {"forbidden", "challenge", "rate_limited"}
REVIEWABLE = FAILURES | {"restricted", "client_restricted", "dependency", "login_failed"}
REVIEWS = RESTRICTIONS | {"python", "page", "failed", "blocked", "unavailable", "auth", "budget",
                          "credentials", "dependency", "rate_pause"}


def timestamp(instant):
    return instant.astimezone(UTC).isoformat(timespec="seconds").replace("+00:00", "Z")


def due_intervals(previous, now, force=False):
    """低频组按固定时间段调度，避免 Actions 延迟几分钟就错过下一轮。"""
    if not previous or force:
        return {PUBLIC, ACCOUNT, HEAVY}
    last = datetime.fromisoformat(previous["startedAt"])
    due = {PUBLIC}
    for minutes in (ACCOUNT, HEAVY):
        slot = 60 * minutes
        if int(now.timestamp()) // slot > int(last.timestamp()) // slot:
            due.add(minutes)
    # 新接口或新增的客户端实现没有可沿用的记录，首轮就要产生观测值。
    for name, (_, interval) in METHODS.items():
        previous_row = previous["methods"].get(name, {})
        if ("api" not in previous_row or (name not in API_ONLY and "html" not in previous_row)
                or previous_row.get("interval") != interval):
            due.add(interval)
    if HEAVY in due:
        due.add(ACCOUNT)  # 网页书库可能要求登录。
    return due


def due_methods(client, intervals):
    return [name for name, (_, interval) in METHODS.items()
            if interval in intervals and (client == "api" or name not in API_ONLY)]


def observations(report, client, intervals, now):
    """只允许固定的状态码、时间和数字越过发布边界，丢弃样本及 SDK 上下文。"""
    results = report["results"]
    stop = report.get("stop")
    if stop is not None and stop not in STOP_REASONS:
        raise ValueError("未知的客户端停止原因")
    login = results.get("login", {}).get("outcome")
    current = {}
    for name in due_methods(client, intervals):
        entry = results.get(name)
        if entry is None:
            # 只有确实收到限制响应的请求才记为 restricted，未执行项不能算作独立失败。
            reason = "client_restricted" if stop == "restricted" else stop
            if not reason and METHODS[name][1] == ACCOUNT and name != "login" and login not in (None, "ok"):
                reason = "credentials" if login == "credentials" else "login_failed"
            if not reason:
                raise ValueError(f"检测清单缺少结果 {client}.{name}")
            current[name] = {"outcome": reason, "checkedAt": timestamp(now)}
            continue
        outcome = entry["outcome"]
        if outcome not in OUTCOMES:
            raise ValueError(f"未知的检测结果 {client}.{name}")
        item = {"outcome": outcome, "checkedAt": timestamp(datetime.fromisoformat(entry["checkedAt"]))}
        latency = entry.get("latencyMs")
        if latency is not None:
            if type(latency) is not int or latency < 0:
                raise ValueError(f"检测耗时无效 {client}.{name}")
            item["latencyMs"] = latency
        if "restriction" in entry:
            if outcome != "restricted" or entry["restriction"] not in RESTRICTIONS:
                raise ValueError(f"访问限制类型无效 {client}.{name}")
            item["restriction"] = entry["restriction"]
        current[name] = item
    return current


def attach_review(item, review):
    """与 Java 观测分开记录，禁止把复核进程的其他字段写入公开统计。"""
    if item["outcome"] not in REVIEWABLE or review["review"] not in REVIEWS:
        raise ValueError("网页复核结果无效")
    item["review"] = review["review"]
    if "reviewLatencyMs" in review:
        latency = review["reviewLatencyMs"]
        if type(latency) is not int or latency < 0:
            raise ValueError("网页复核耗时无效")
        item["reviewLatencyMs"] = latency


def merge_result(old, sample, commit, interval):
    """复核仅补充证据。连续失败与上次成功时间始终以 Java 原生结果为准。"""
    outcome = sample["outcome"]
    failures = 0
    last_success = old.get("lastSuccessAt")
    if outcome == "ok":
        status = "ok"
        last_success = sample["checkedAt"]
    elif outcome in FAILURES:
        recent = old and (datetime.fromisoformat(sample["checkedAt"]) - datetime.fromisoformat(old["checkedAt"])
                          <= timedelta(minutes=3 * interval))
        failures = (old["failures"] if recent else 0) + 1
        status = "failed" if failures >= 2 else "pending"
    elif outcome in {"restricted", "client_restricted", "sample", "dependency", "profile_empty"}:
        status = outcome
    else:
        status = "skipped"
    review = sample.get("review")
    if review in {"python", "page"}:
        status = "degraded"
    elif outcome in {"restricted", "client_restricted", "dependency", "login_failed"}:
        if review == "failed":
            status = "review_failed"
        elif review in RESTRICTIONS:
            status = "restricted"
        elif review == "dependency":
            status = "dependency"
    return {**sample, "status": status, "lastSuccessAt": last_success, "failures": failures, "commit": commit}


def merge(previous, sample):
    """上轮快照和本轮增量分离，未到期项保留原来的检测提交和时间。"""
    previous_methods = previous.get("methods", {})
    methods = {}
    for name, (group, interval) in METHODS.items():
        row = {"group": group, "interval": interval}
        for client in CLIENTS:
            if client == "html" and name in API_ONLY:
                continue
            old = previous_methods.get(name, {}).get(client, {})
            item = sample["results"][client].get(name)
            if item is not None:
                row[client] = merge_result(old, item, sample["commit"], interval)
            elif old:
                row[client] = old
            else:
                raise ValueError(f"缺少初始检测记录 {client}.{name}")
        methods[name] = row
    return {key: value for key, value in sample.items() if key != "results"} | {"methods": methods}
