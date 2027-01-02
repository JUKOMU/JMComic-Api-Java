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

    restricted = False

    def raise_if_resp_should_retry(self, resp, is_image, **kwargs):
        if (resp.status_code in (403, 429) or resp.headers.get("cf-mitigated") == "challenge"
                or (not is_image and not resp.headers.get("content-type", "").startswith("image/")
                    and ("window._cf_chl_opt" in resp.text[:8192]
                         or "<title>Just a moment...</title>" in resp.text[:8192]))):
            self.restricted = True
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
            return album.album_id == samples[method] and bool(album.name)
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
            return client.get_daily().is_success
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
        input=response.text.encode("utf-8"), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        timeout=15, env={k: os.environ[k] for k in ("PATH", "CLASSPATH")},
    )
    return "page" if validator.returncode == 0 else "failed"


def review(request):
    JmModuleConfig.disable_jm_log()
    samples = request["samples"]
    deadline = monotonic() + 150
    reviews = {}
    for group, site_key in (("public", "site"), ("account", "loginSite")):
        methods = request[group]
        if not methods or not samples.get(site_key):
            continue
        if monotonic() >= deadline:
            reviews.update(dict.fromkeys(methods, "budget"))
            continue
        client = client_for(samples[site_key])
        username = ""
        if group == "account":
            username = os.environ["JM_USERNAME"]
            try:
                client.login(username, os.environ["JM_PASSWORD"])
            except (JmcomicException, ValueError, OSError):
                reason = "restricted" if client.restricted else "auth"
                reviews.update(dict.fromkeys(methods, reason))
                return reviews
        for method in methods:
            if monotonic() >= deadline:
                reviews[method] = "budget"
                continue
            # 图床与主站独立。固定图片的访问限制不能中断其余主站查询的复核。
            target = client_for(urlsplit(samples["image"]).hostname) if method == "fetchImageBytes" else client
            try:
                if method == "login":
                    reviews[method] = "python"
                    continue
                valid = native(target, method, samples)
                if valid is None:
                    reviews[method] = check_page(target, method, samples, username)
                else:
                    reviews[method] = "python" if valid else "failed"
            except AuthExpiredException:
                reviews[method] = "auth"
                return reviews
            except (JmcomicException, ValueError, KeyError, IndexError, OSError, subprocess.TimeoutExpired):
                reviews[method] = "restricted" if target.restricted else "failed"
                if client.restricted:
                    return reviews
    return reviews


if __name__ == "__main__":
    print(json.dumps(review(json.load(sys.stdin))))
