"""复现 Java 只读到第一个网页的情形。使用本地替身，不向站点发送请求。"""

import os
import unittest
from importlib.util import find_spec
from types import SimpleNamespace
from unittest.mock import MagicMock, Mock, patch


@unittest.skipUnless(find_spec("jmcomic"), "需要安装网页复核依赖 jmcomic")
class HtmlReviewTest(unittest.TestCase):
    def setUp(self):
        from python import html_check

        self.html = html_check
        self.site = "example.invalid"
        self.request = {
            "samples": {"site": self.site, "loginSite": self.site, "albums": "1,2,3"},
            "public": ["getLatest", "getAlbum", "getPhoto", "getNovelList", "getNovelDetail", "getNovelChapter"],
            "account": ["login", "getWatchHistory"],
            "requirePublicSuccess": True,
        }

    def test_review_supplies_its_own_photo_novel_and_account_samples(self):
        public = Mock(restriction=None)
        public.latest.return_value = [1]
        usable = MagicMock(album_id="2")
        usable.name = "sample"
        usable.__len__.return_value = 1
        usable.__getitem__.return_value.photo_id = "22"
        public.get_album_detail.side_effect = [ValueError("missing"), usable]
        photo = MagicMock(photo_id="22")
        photo.__len__.return_value = 1
        public.get_photo_detail.return_value = photo
        public.get_jm_html.return_value = SimpleNamespace(url="https://" + self.site, text="mock")
        account = Mock(restriction=None)
        account.watch_list.return_value.content = []
        outputs = [b'{"novel":"51"}', b'{"chapter":"52"}', b'{}']
        with patch.object(self.html, "client_for", side_effect=[public, account]), \
                patch.object(self.html.subprocess, "run", side_effect=[
                    SimpleNamespace(returncode=0, stdout=value) for value in outputs]), \
                patch.dict(os.environ, {"JM_USERNAME": "tester", "JM_PASSWORD": "test-value",
                                        "CLASSPATH": "mock-classes"}):
            reviews = self.html.review(self.request)
        self.assertEqual(reviews["getPhoto"]["review"], "python")
        public.get_photo_detail.assert_called_once_with("22", fetch_album=False)
        public.get_jm_html.assert_any_call("/novel/51")
        public.get_jm_html.assert_any_call("/novelchapters/52")
        self.assertEqual(reviews["getNovelChapter"]["review"], "page")
        account.login.assert_called_once_with("tester", "test-value")
        self.assertEqual(reviews["getWatchHistory"]["review"], "python")

    def test_second_client_denied_stops_without_attempting_login(self):
        # 保留 jmcomic 的请求和异常处理，只用本地回执替代传输层。
        for status, headers, reason in ((403, {}, "forbidden"), (429, {}, "rate_limited"),
                                        (403, {"cf-mitigated": "challenge"}, "challenge")):
            with self.subTest(reason=reason):
                transport = Mock()
                transport.get_meta_data.return_value = None
                transport.get.return_value = SimpleNamespace(status_code=status, headers=headers, text="")
                with patch.object(self.html.Postmans, "new_postman", return_value=transport):
                    reviews = self.html.review(self.request)
                transport.get.assert_called_once()
                transport.post.assert_not_called()
                self.assertEqual(reviews["getLatest"]["review"], reason)
                self.assertEqual(reviews["login"], {"review": "blocked"})
                self.assertEqual(reviews["getPhoto"], {"review": "blocked"})

    def test_missing_public_sample_skips_dependent_queries_and_login(self):
        self.request["public"] = ["getAlbum", "getPhoto", "getNovelChapter"]
        client = Mock(restriction=None)
        client.get_album_detail.side_effect = ValueError("missing")
        with patch.object(self.html, "client_for", return_value=client) as factory:
            reviews = self.html.review(self.request)
        factory.assert_called_once_with(self.site)
        self.assertEqual(client.get_album_detail.call_count, 3)
        client.get_photo_detail.assert_not_called()
        client.get_jm_html.assert_not_called()
        client.login.assert_not_called()
        self.assertEqual(reviews["getAlbum"]["review"], "failed")
        for method in ("getPhoto", "getNovelChapter", "login"):
            self.assertEqual(reviews[method], {"review": "dependency"})
