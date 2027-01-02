"""在 Java HTML 客户端失败时对照同一站点。输入和输出都走私有管道。"""

import json
import os
import re
import subprocess
import sys
from time import monotonic
from urllib.parse import quote, urlsplit

from jmcomic.common import Postmans
from jmcomic.jm_client_impl import JmHtmlClient
from jmcomic.jm_config import JmModuleConfig
from jmcomic.jm_exception import AuthExpiredException, JmcomicException


class ReviewClient(JmHtmlClient):
    """发现限流或访问验证就终止复核，不切换线路或重复登录。"""

    restriction = None

    def raise_if_resp_should_retry(self, resp, is_image, **kwargs):
        if resp.status_code == 429:
            self.restriction = "rate_limited"
        elif (resp.headers.get("cf-mitigated") == "challenge"
              or (not is_image and not resp.headers.get("content-type", "").startswith("image/")
                  and ("window._cf_chl_opt" in resp.text[:8192]
                       or "<title>Just a moment...</title>" in resp.text[:8192]))):
            self.restriction = "challenge"
        elif resp.status_code == 403:
            self.restriction = "forbidden"
        if self.restriction:
            raise OSError("Access restricted")
        return super().raise_if_resp_should_retry(resp, is_image, **kwargs)


def client_for(site):
    if not re.fullmatch(r"[a-zA-Z0-9.-]+", site):
        raise ValueError("无效的检测站点")
    return ReviewClient(Postmans.new_postman(timeout=12), [site], retry_times=0)


def native(client, method, samples):
    """仅使用 Python HTML 客户端真正支持、且查询语义相同的方法。"""
    match method:
        case "getAlbum":
            album = client.get_album_detail(samples[method])
            if album.album_id != samples[method] or not album.name or not len(album):
                return False
            photo = album[0].photo_id
            if not re.fullmatch("[0-9]+", photo):
                return False
            samples.setdefault("photo", photo)
            return True
        case "getPhoto":
            photo = client.get_photo_detail(samples[method], fetch_album=False)
            return photo.photo_id == samples[method] and len(photo) > 0
        case "fetchImageBytes":
            # 复核完全相同的固定 URL，不通过章节页重新选图或自动更换图床。
            image = client.get(samples["image"], allow_redirects=False)
            return (image.status_code == 200 and image.content[:4] == b"RIFF"
                    and image.content[8:12] == b"WEBP" and len(image.content) > 12)
        case "getLatest":
            return len(client.latest(1)) > 0
        case "search":
            return len(client.search_site("中文")) > 0
        case "getCategories":
            return len(client.categories_filter(1, "m", "0", "mv")) > 0
        case "getComments":
            return client.album_pagination(samples[method], need_total=False).content is not None
        case "getHotTags":
            return bool(client.hot_tags())
        case "getSerialization":
            return client.serialization().content is not None
        case "getWeeklyPicksList":
            week = client.get_week()
            return bool(week["categories"] and week["type"])
        case "getWeeklyPicksDetail":
            return client.week_filter(week_type="manga").content is not None
        case "getFavorites":
            # Java 的全部收藏省略 folder，Python 的默认 "0" 仅表示未分组。
            return client.favorite_folder(folder_id=None).content is not None
        case "getWatchHistory":
            return client.watch_list().content is not None
        case "getAlbumTrackingList":
            return client.album_tracking().content is not None
        case "getDailyCheckInStatus":
            # HTTP 成功也可能返回错误页，只有签到日历本身可用才算通过。
            event = client.get_daily().json()
            return (isinstance(event, dict) and event.get("error") in (None, "", "finished")
                    and event.get("status") in (None, "", "1", 1)
                    and all(isinstance(event.get(key), list) for key in ("dateArray", "dateMiss", "dateEvent")))
    return None


def page_request(method, samples, username):
    """只拼接签名明确的站内只读路径。复合查询仅复核入口页，不推断所有分页正常。"""
    user = quote(username, safe="")
    match method:
        case "getComicRead":
            return "/photo/" + samples[method], samples[method]
        case "getCategoriesList":
            return "/albums", ""
        case "getPromote":
            return "/", ""
        case "getPromoteList":
            path = samples["promotion"]
            if not re.fullmatch(r"/(albums|search/photos|serialization)(/[\w-]+)*(\?[^#]*)?", path):
                raise ValueError("推广地址不属于检测范围")
            if path.startswith("/serialization"):
                return path, "serialization"
            return path + ("&" if "?" in path else "?") + "page=1", ""
        case "getNovelList":
            return "/novels?o=mr&t=a", ""
        case "searchNovels":
            return "/search/novels?search_query=" + quote("世界"), ""
        case "getNovelDetail":
            return "/novel/" + samples["novel"], samples["novel"]
        case "getNovelChapter":
            return "/novelchapters/" + samples["chapter"], samples["chapter"]
        case "getCreatorAuthors":
            return "/blog_library/artists", ""
        case "getCreatorWorks":
            return "/blog_library/albums", ""
        case "getCreatorAuthorWorks":
            return "/library/" + samples["creator"], samples["creator"]
        case "getCreatorWorkInfo" | "getCreatorWorkDetail":
            return "/library/0/" + samples["work"], samples["work"]
        case "getUserProfile":
            return "/user/edit", ""
        case "getNovelFavorites":
            return f"/user/{user}/favorite/novels?page=1&o=mr", ""
        case "getTagsBlock":
            return f"/user/{user}/tag_block", ""
        case "getAlbumSertracking":
            return f"/user/{user}/tracking", ""
        case "getTasks":
            return f"/user/{user}/achievements?type=coin", ""
        case "getDailyCheckInOptions":
            return f"/user/{user}/daily", ""
        case "filterDailyCheckInList":
            if not re.fullmatch(r"[0-9]{4}", samples["year"]):
                raise ValueError("无效的签到年份")
            return f"/user/{user}/daily?year=" + samples["year"], samples["year"]
    raise ValueError("未配置的复核方法")


def check_page(client, method, samples, username):
    path, identifier = page_request(method, samples, username)
    response = client.get_jm_html(path)
    client.raise_if_auth_expired(response, path)
    # 解析器只需要站点根地址来补全相对链接，账号路径不进入进程参数。
    origin = urlsplit(str(response.url))
    validator = subprocess.run(
        ["java", "PageCheck", method, identifier, f"{origin.scheme}://{origin.hostname}/"],
        input=response.text.encode("utf-8"), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        timeout=15, env={k: os.environ[k] for k in ("PATH", "CLASSPATH")},
    )
    if validator.returncode:
        return "failed"
    # 只补齐缺失的查询参数，已有 Java 样本时按原请求复核。
    for key, value in json.loads(validator.stdout).items():
        samples.setdefault(key, value)
    return "page"


DEPENDENCIES = {
    "getPromoteList": "promotion", "getNovelDetail": "novel", "getNovelChapter": "chapter",
    "getCreatorAuthorWorks": "creator", "getCreatorWorkInfo": "work",
    "getCreatorWorkDetail": "work", "filterDailyCheckInList": "year",
}


def check_method(client, method, samples, username):
    if method in {"getAlbum", "getComments"}:
        # 优先复核 Java 使用的作品。详情与评论独立选样，每本至多请求一次。
        albums = samples["albums"].split(",")
        if samples.get(method) in albums:
            albums.remove(samples[method])
            albums.insert(0, samples[method])
        for album in albums:
            samples[method] = album
            try:
                if native(client, method, samples):
                    return "python"
            except AuthExpiredException:
                raise
            except (JmcomicException, ValueError, KeyError, IndexError):
                if client.restriction:
                    raise
        return "failed"
    if method in {"getComicRead", "getPhoto"} and not samples.get(method):
        if not samples.get("photo"):
            return "dependency"
        samples[method] = samples["photo"]
    if method in DEPENDENCIES and not samples.get(DEPENDENCIES[method]):
        return "dependency"
    valid = native(client, method, samples)
    if valid is None:
        return check_page(client, method, samples, username)
    return "python" if valid else "failed"


def record(reason, start=None):
    item = {"review": reason}
    if start is not None and reason != "dependency":
        item["reviewLatencyMs"] = round((monotonic() - start) * 1000)
    return item


def review(request):
    JmModuleConfig.disable_jm_log()
    samples = request["samples"]
    deadline = monotonic() + 150
    reviews = {}
    public_success = False
    blocked = False
    for group, site_key in (("public", "site"), ("account", "loginSite")):
        methods = request[group]
        if not methods:
            continue
        if blocked:
            reviews.update(dict.fromkeys(methods, record("blocked")))
            continue
        if not samples.get(site_key):
            reviews.update(dict.fromkeys(methods, record("unavailable")))
            continue
        if monotonic() >= deadline:
            reviews.update(dict.fromkeys(methods, record("budget")))
            continue
        if group == "account" and request["requirePublicSuccess"] and not public_success:
            reviews.update(dict.fromkeys(methods, record("dependency")))
            continue
        client = client_for(samples[site_key])
        username = ""
        if group == "account":
            username = os.environ["JM_USERNAME"]
            start = monotonic()
            try:
                client.login(username, os.environ["JM_PASSWORD"])
            except (JmcomicException, ValueError, OSError):
                reviews.update(dict.fromkeys(methods, record("blocked" if client.restriction else "auth")))
                if "login" in methods:
                    reviews["login"] = record(client.restriction or "auth", start)
                return reviews
            if "login" in methods:
                reviews["login"] = record("python", start)
        for method in methods:
            if method == "login":
                continue
            if blocked and method != "fetchImageBytes":
                reviews[method] = record("blocked")
                continue
            if monotonic() >= deadline:
                reviews[method] = record("budget")
                continue
            # 图床与主站独立。固定图片的访问限制不能中断其余主站查询的复核。
            target = client_for(urlsplit(samples["image"]).hostname) if method == "fetchImageBytes" else client
            start = monotonic()
            try:
                result = check_method(target, method, samples, username)
            except AuthExpiredException:
                result = "auth"
                if group == "account":
                    reviews[method] = record(result, start)
                    for pending in methods:
                        reviews.setdefault(pending, record("auth"))
                    return reviews
            except (JmcomicException, ValueError, KeyError, IndexError, OSError, subprocess.TimeoutExpired):
                result = target.restriction or "failed"
                if client.restriction:
                    blocked = True
            reviews[method] = record(result, start)
            if group == "public" and target is client and result in {"python", "page"}:
                public_success = True
    return reviews


if __name__ == "__main__":
    print(json.dumps(review(json.load(sys.stdin))))
