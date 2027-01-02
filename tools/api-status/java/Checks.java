import io.github.jukomu.jmcomic.api.client.JmCreatorClient;
import io.github.jukomu.jmcomic.api.client.JmNovelClient;
import io.github.jukomu.jmcomic.api.enums.ClientType;
import io.github.jukomu.jmcomic.api.enums.OrderBy;
import io.github.jukomu.jmcomic.api.enums.TimeOption;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.client.AbstractJmClient;
import io.github.jukomu.jmcomic.core.constant.JmConstants;

import java.util.List;
import java.util.stream.Stream;

/** 只调用已确认的查询和登录方法。先取公开样本再登录，避免把阅读样本写入账号历史。 */
final class Checks {
    private static final List<String> ALBUM_IDS = List.of("295852", "1064000", "628439");
    // 与 JQ-Viewer 的图片线路测速共用固定样本，图片检测不依赖站点的列表、目录或阅读页。
    private static final JmImage IMAGE = new JmImage("1064001", String.valueOf(JmConstants.SCRAMBLE_220980),
            "00001.webp", "https://cdn-msp2.jmdanjonproxy.vip/media/photos/1064001/00001.webp", "", 1);

    private final StatusProbe probe;
    private final AbstractJmClient client;
    private final JmNovelClient novels;
    private final JmCreatorClient creators;
    private final boolean api;

    Checks(StatusProbe probe, AbstractJmClient client) {
        this.probe = probe;
        this.client = client;
        novels = (JmNovelClient) client;
        creators = (JmCreatorClient) client;
        api = client.getClientType() == ClientType.API;
    }

    void run(boolean account, boolean heavy) {
        // 首次网页请求就有可能中止，复核不能依赖 Java 已读取过漫画详情。
        if (!api) probe.samples.put("albums", String.join(",", ALBUM_IDS));
        if (heavy) {
            probe.samples.put("image", IMAGE.getDownloadUrl());
            probe.check("fetchImageBytes", () -> client.fetchImageBytes(IMAGE), bytes -> bytes.length > 0);
        }
        String album = comics();
        discovery();
        novels();
        if (heavy) {
            probe.check("getCategoriesList", client::getCategoriesList, c -> populated(c.categories()));
        }
        if (account && !probe.stopped()) {
            account(album);
        }
        // 书库有时要求登录；有账号时沿用已建立的会话，未配置时仍可尝试公开查询。
        if (heavy && !probe.stopped()) {
            creators();
        }
    }

    private String comics() {
        probe.check("getLatest", () -> client.getLatest(1), Checks::albumPage);
        probe.check("getCategories", () -> client.getCategories(
                new SearchQuery.Builder().time(TimeOption.MONTH).orderBy(OrderBy.MOST_VIEWED).build()),
                Checks::albumPage);
        probe.check("search", () -> client.search(new SearchQuery.Builder().text("中文").build()), Checks::albumPage);

        String selected = null;
        boolean comments = false;
        boolean read = false;
        boolean photo = false;
        for (String albumId : ALBUM_IDS) {
            if (probe.stopped() || (comments && read && photo)) break;
            if (!comments) {
                comments = probe.candidate("getComments", albumId,
                        () -> client.getComments(ForumQuery.album(albumId).build()),
                        page -> page.total() >= 0 && page.list() != null) != null;
            }
            if (read && photo) continue;
            // 系列作品的章节 ID 与作品 ID 不同。仅为尚未成功的阅读查询取下一本的目录。
            JmAlbum album = probe.candidate("getAlbum", albumId, () -> client.getAlbum(albumId),
                    a -> albumId.equals(a.id()) && text(a.title()) && populated(a.photoMetas())
                            && id(a.photoMetas().get(0).id()));
            if (album == null) continue;
            if (selected == null) selected = albumId;
            String photoId = album.photoMetas().get(0).id();
            probe.samples.putIfAbsent("photo", photoId);
            if (!read) {
                read = probe.candidate("getComicRead", photoId, () -> client.getComicRead(photoId),
                        a -> photoId.equals(a.id()) && populated(a.images())) != null;
            }
            if (!photo) {
                photo = probe.candidate("getPhoto", photoId, () -> client.getPhoto(photoId),
                        p -> photoId.equals(p.id()) && populated(p.images())) != null;
            }
        }
        if (selected == null) {
            probe.skip("getComicRead", "dependency");
            probe.skip("getPhoto", "dependency");
        }
        return selected == null ? ALBUM_IDS.get(0) : selected;
    }

    private void discovery() {
        probe.check("getHotTags", client::getHotTags,
                tags -> ((List<?>) tags).stream().anyMatch(tag -> tag instanceof String name && text(name)));
        if (api) {
            probe.check("getRandomRecommend", client::getRandomRecommend, list -> populated(list) && id(list.get(0).id()));
        }
        probe.check("getSerialization", () -> client.getSerialization(1),
                p -> p.currentPage() == 1 && p.content() != null);
        probe.check("getWeeklyPicksList", client::getWeeklyPicksList,
                p -> populated(p.categories()) && populated(p.type()));
        probe.check("getWeeklyPicksDetail", () -> client.getWeeklyPicksDetail("", "manga", 1),
                p -> p.currentPage() == 1 && p.list() != null);
        List<JmPromoteCategory> promotions = probe.check("getPromote", client::getPromote, Checks::populated);
        JmPromoteCategory sample = promotions == null ? null : promotions.stream()
                .filter(item -> api ? "promote".equals(item.type()) && text(item.id()) : htmlPromotion(item))
                .findFirst().orElse(null);
        if (sample == null) {
            probe.skip("getPromoteList", promotions == null ? "dependency" : "sample");
        } else {
            if (!api) probe.samples.put("promotion", sample.filterVal());
            probe.check("getPromoteList", () -> client.getPromoteList(sample, 1), Checks::albumPage);
        }
    }

    static boolean htmlPromotion(JmPromoteCategory item) {
        // 只取已知的站内列表路径，不跟随任意推广链接。
        String path = item.filterVal();
        return text(path) && path.matches("/(albums|search/photos|serialization)(/[a-zA-Z0-9_-]+)*(\\?[^#]*)?");
    }

    private void novels() {
        JmNovelPage list = probe.check("getNovelList", () -> novels.getNovelList(OrderBy.LATEST, TimeOption.ALL),
                p -> populated(p.list()) && id(p.list().get(0).id()));
        probe.check("searchNovels", () -> novels.searchNovels("世界"),
                p -> populated(p.list()) && id(p.list().get(0).id()));
        if (list == null) {
            probe.skip("getNovelDetail", "dependency");
            probe.skip("getNovelChapter", "dependency");
            return;
        }
        String novelId = list.list().get(0).id();
        probe.samples.put("novel", novelId);
        JmNovelDetail detail = probe.check("getNovelDetail", () -> novels.getNovelDetail(novelId),
                n -> novelId.equals(n.id()) && text(n.name()) && n.series() != null);
        String chapter = detail == null ? null : publicChapter(detail);
        if (chapter == null) {
            probe.skip("getNovelChapter", detail == null ? "dependency" : "sample");
        } else {
            probe.samples.put("chapter", chapter);
            probe.check("getNovelChapter", () -> novels.getNovelChapter(chapter, "0"),
                    c -> chapter.equals(Long.toString(c.ncid())) && text(c.contentText()));
        }
    }

    static String publicChapter(JmNovelDetail detail) {
        return detail.series().stream()
                .filter(c -> "0".equals(c.isNeedBuyNc()) && (!text(c.isNeedLogin()) || "0".equals(c.isNeedLogin())))
                .map(JmNovelChapterMeta::NCID).filter(Checks::id).findFirst().orElse(null);
    }

    private void creators() {
        JmCreatorPage authors = probe.check("getCreatorAuthors", () -> creators.getCreatorAuthors(1, ""),
                p -> populated(p.list()) && id(p.list().get(0).id()));
        JmCreatorWorkPage works = probe.check("getCreatorWorks", () -> creators.getCreatorWorks(1, "", "", ""),
                p -> populated(p.list()) && id(p.list().get(0).id()));
        if (authors == null) {
            probe.skip("getCreatorAuthorWorks", "dependency");
        } else {
            String author = authors.list().get(0).id();
            probe.samples.put("creator", author);
            probe.check("getCreatorAuthorWorks", () -> creators.getCreatorAuthorWorks(author, "", "", 1),
                    a -> text(a.authorName()) && a.relatedWorks() != null);
        }
        if (works == null) {
            probe.skip("getCreatorWorkInfo", "dependency");
            probe.skip("getCreatorWorkDetail", "dependency");
        } else {
            String work = works.list().get(0).id();
            probe.samples.put("work", work);
            probe.check("getCreatorWorkInfo", () -> creators.getCreatorWorkInfo(work), w -> text(w.workTitle()));
            probe.check("getCreatorWorkDetail", () -> creators.getCreatorWorkDetail(work),
                    w -> work.equals(w.id()) && (text(w.content()) || populated(w.images())));
        }
    }

    /** 登录失败由调度器给整个账号组标记前置条件，不能把空收藏或零条通知判为故障。 */
    private void account(String albumId) {
        String user = System.getenv("JM_USERNAME");
        String password = System.getenv("JM_PASSWORD");
        if (!text(user) || !text(password)) {
            probe.skip("login", "credentials");
            return;
        }
        JmUserInfo login = probe.check("login", () -> client.login(user, password),
                u -> text(u.username()) && (!api || text(u.uid())));
        if (login == null) return;
        String uid = login.uid();
        probe.check("getUserProfile", () -> client.getUserProfile(uid),
                p -> api ? hasProfileData(p) : text(p.username()), api ? "profile_empty" : "invalid");
        FavoriteQuery query = new FavoriteQuery.Builder().build();
        probe.check("getFavorites", () -> client.getFavorites(query),
                p -> p.content() != null && p.currentPage() == 1 && p.totalItems() >= 0);
        probe.check("getNovelFavorites", () -> novels.getNovelFavorites(query),
                p -> p.content() != null && p.currentPage() == 1 && p.totalItems() >= 0);
        probe.check("getTagsBlock", client::getTagsBlock, t -> t.savedTags() != null && t.tagList() != null);
        probe.check("getWatchHistory", client::getWatchHistory, list -> list.stream().allMatch(a -> id(a.id())));
        if (api) {
            probe.check("getTagsFavorite", client::getTagsFavorite, tags -> tags.stream().allMatch(t -> text(t.tag())));
            probe.check("getNotifications", client::getNotifications, p -> p.list() != null && p.total() >= 0);
            probe.check("getUnreadCount", client::getUnreadCount, counts -> !counts.isEmpty());
        }
        JmTrackingPage tracking = probe.check("getAlbumTrackingList", () -> client.getAlbumTrackingList(1),
                p -> p.item() != null && text(p.totalCnt()));
        // HTML 查询会遍历追踪列表，优先选取第一页的作品。
        String target = tracking != null && populated(tracking.item()) ? tracking.item().get(0).id() : albumId;
        if (id(target)) {
            probe.check("getAlbumSertracking", () -> client.getAlbumSertracking(target), value -> true);
        } else {
            probe.skip("getAlbumSertracking", "dependency");
        }
        probe.check("getTasks", () -> client.getTasks("coin", ""), t -> t.list() != null);
        probe.check("getDailyCheckInStatus", () -> client.getDailyCheckInStatus(uid),
                s -> s.dailyId() > 0 && s.record() != null);
        List<JmDailyCheckInOption> options = probe.check("getDailyCheckInOptions",
                () -> client.getDailyCheckInOptions(uid), list -> list.stream().allMatch(o -> text(o.title())));
        if (!populated(options)) {
            probe.skip("filterDailyCheckInList", options == null ? "dependency" : "sample");
        } else {
            String year = options.get(0).title();
            probe.samples.put("year", year);
            probe.check("filterDailyCheckInList", () -> client.filterDailyCheckInList(year),
                    months -> months.stream().allMatch(m -> text(m.month())));
        }
    }

    /** 移动端的编辑资料接口不提供用户名和邮箱，各项资料均可选填。 */
    static boolean hasProfileData(JmUserProfile p) {
        return Stream.of(p.nickname(), p.lastName(), p.firstName(), p.birthday(), p.relations(), p.sexuality(),
                p.website(), p.birthPlace(), p.city(), p.country(), p.occupation(), p.company(), p.school(),
                p.aboutMe(), p.infoHere(), p.collections(), p.ideal(), p.erogenic(), p.favorite(), p.hate())
                .anyMatch(Checks::text);
    }

    static boolean albumPage(JmSearchPage page) {
        return page.currentPage() == 1 && populated(page.content()) && id(page.content().get(0).id());
    }

    static boolean populated(List<?> values) {
        return values != null && !values.isEmpty();
    }

    static boolean text(String value) {
        return value != null && !value.isBlank();
    }

    static boolean id(String value) {
        return value != null && value.matches("[0-9]+");
    }
}
