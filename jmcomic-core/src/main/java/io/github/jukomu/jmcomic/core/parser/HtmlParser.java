package io.github.jukomu.jmcomic.core.parser;

import com.google.gson.*;
import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import okhttp3.HttpUrl;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * @author JUKOMU
 * @Description: 内部工具类，负责将JMComic的HTML页面解析为Java数据模型
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class HtmlParser {

    private HtmlParser() {
    }

    private static final Pattern PATTERN_B64_DECODE = Pattern.compile("const html = base64DecodeUtf8\\(\"(.+?)\"\\)");
    private static final Pattern PATTERN_SCRIPT_VAR = Pattern.compile("var\\s+%s\\s*=\\s*['\"]?(.+?)['\"]?;");
    private static final Pattern PATTERN_HTML_JM_PUB_DOMAIN = Pattern.compile("[\\w-]+\\.\\w+/?\\w+");
    private static final Pattern PATTERN_JM_DOMAIN = Pattern.compile("^(?:https?://)?(?:[^@\\n]+@)?(?:www\\.)?([^:/\\n?]+)");
    public static final Pattern PATTERN_HTML_ALBUM_VIEWS = Pattern.compile("<span>(.*?)</span>\\n *<span>(次觀看|观看次数|次观看次数|次觀看次數|觀看次數|views)</span>");
    public static final Pattern PATTERN_HTML_SEARCH_TOTAL = Pattern.compile("<span class=\"text-white\">(\\d+)\\+?</span>(?=[^<]*?(?:搜索|結果|顯示|结果|显示))");
    public static final Pattern PATTERN_HTML_SEARCH_TOTAL2 = Pattern.compile("class=\"text-white\">(\\d+)</span>\\s*A漫\\.");
    private static final Pattern PATTERN_ALBUM_NUMBER = Pattern.compile("禁漫[车車]\\s*[:：]\\s*(?:JM)?\\s*(\\d+)");
    private static final Pattern PATTERN_EPISODE = Pattern.compile("^第\\s*(\\d+)\\s*[话話]");
    private static final Pattern PATTERN_CATEGORY_LINK = Pattern.compile("^/albums/([\\w-]+)(?:/sub/([\\w-]+))?/?(?:[?#].*)?$");
    // 只统计完整的 div 标签。分段处被截断的标签不能吞掉紧随其后的容器闭合标签。
    private static final Pattern PATTERN_NOVEL_DIV = Pattern.compile(
            "(?i)<(/?)div(?=[\\s>])(?:[^<>\"']++|\"[^\"<]*+\"|'[^'<]*+')*+>");
    private static final Pattern PATTERN_NOVEL_PART_ID = Pattern.compile(
            "(?i)\\sid\\s*=\\s*['\"]ncc([12])['\"]");
    private static final Pattern PATTERN_NOVEL_GAP = Pattern.compile(
            "(?i)\\s*(?:$|<div\\s+[^<>]*\\bclass\\s*=\\s*['\"][^'\"]*\\bgroup-notice\\b)");
    private static final Pattern PATTERN_COMMENT_LEVEL = Pattern.compile("Lv\\.\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_SEARCH_PAGE_TOTAL = Pattern.compile("共\\s*(\\d+|\\d{1,3}(?:,\\d{3})+)\\s*部");
    private static final Pattern PATTERN_PUBLISH_DATE = Pattern.compile("上架日期\\s*[:：]\\s*(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern PATTERN_ACTION_NOTICE = Pattern.compile(
            "toastr\\[['\"](success|error)['\"]\\]\\(\\s*\"(.*?)\"\\s*\\);?");
    private static final Pattern PATTERN_WEEK_ID = Pattern.compile("^/week/(\\d+)(?:[/?#]|$)");
    private static final Pattern PATTERN_TRACKING_TOTAL = Pattern.compile("[總总][數数]\\s*[:：]\\s*(\\d+)(?=\\s|/|$)");
    private static final Pattern PATTERN_PAGE_LINK = Pattern.compile("[?&]page=(\\d+)(?:[&#]|$)");
    private static final Pattern PATTERN_LIBRARY_PATH = Pattern.compile(
            "^(?:https?://[^/]+)?/library/(\\d+)(?:/(\\d+))?/?(?:[?#].*)?$");
    private static final int LIBRARY_PAGE_SIZE = 30;
    private static final Pattern PATTERN_DAILY_MONTH = Pattern.compile("^(0?[1-9]|1[0-2])\\s*月$");
    private static final int BLOG_COMMENTS_PER_PAGE = 5;
    private static final String NOVEL_AUTHOR_LINK = "a[href^='/search/novels?'][href~=[?&]main_tag=2(?:&|$)]";

    private static final Pattern PATTERN_DAILY_COIN = Pattern.compile(
            "(?:金[幣币]|Jcoin)\\s*[:：+]?\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_DAILY_EXP = Pattern.compile(
            "(?:經驗|经验|EXP)\\s*[:：+]?\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_DAILY_SUCCESS = Pattern.compile(
            "^(?:(?:恭喜[您你]?[，,！!\\s]*)?[您你]?(?:已經完成每日簽到|已经完成每日签到)"
                    + "|打卡成功|簽到成功|签到成功)(?:$|[！!，,。\\s])");
    private static final Pattern PATTERN_DAILY_REJECTION = Pattern.compile("失敗|失败|重複|重复|請勿|请勿");

    /**
     * 解析本子详情页 (Album Page)。
     *
     * @param html 完整的HTML页面内容。
     * @return 一个 JmAlbum 对象。
     */
    public static JmAlbum parseAlbum(String html) {
        String decodedHtml = decodeBase64Html(html);
        Document doc = Jsoup.parse(decodedHtml);

        String id = parseAlbumId(doc);
        List<JmPhotoMeta> chapters = parsePhotoMetas(doc, id);

        return new JmAlbum(
                id,
                ParseHelper.selectFirstTextOrNull(doc, "h1#book-name"),
                ParseHelper.selectFirstTextOrEmpty(doc, "h2:contains(叙述：), h2:contains(敘述：)")
                        .replaceFirst("^[叙敘]述：", "").trim(),
                extractVarFromScript(doc, "scramble_id"),
                parsePublishTime(doc),
                // 页数
                parsePageCount(doc),
                // 喜欢数
                ParseHelper.selectFirstTextOrNull(doc, "#albim_likes_" + id),
                // 观看次数
                extractViewsCount(doc),
                // 评论数
                ParseHelper.parseIntOrDefault(ParseHelper.selectFirstTextOrNull(doc, "#total_video_comments"), 0),
                // 封面/分类 (HTML 解析不支持)
                null,
                null,
                null,
                // 作者/作品/演员/标签
                parseTagLikeList(doc, "author", "author"),
                parseTagLikeList(doc, "works", "works"),
                parseTagLikeList(doc, "actor", "actors"),
                parseTagLikeList(doc, "tags", "tags"),
                // 相关作品
                parseRelatedAlbums(doc),
                // 章节列表
                chapters,
                chapters.size() > 1 ? "" : "0", // 网页多章目录未提供可靠的系列 ID
                "",
                parseFavorite(doc, id), // isFavorite
                parseLiked(doc, id),    // liked
                false,                // isAids
                Collections.emptyList(), // images
                "",                   // price
                ""                    // purchased
        );
    }


    /**
     * 有些页面内容是Base64编码的，需要先解码。
     */
    private static String decodeBase64Html(String html) {
        try {
            String b64Content = ParseHelper.extractByRegex(html, PATTERN_B64_DECODE, "base64 content");
            return new String(Base64.getDecoder().decode(b64Content));
        } catch (ParseResponseException e) {
            // 如果没找到Base64内容，说明是普通HTML，直接返回
            return html;
        }
    }

    private static String parseAlbumId(Document doc) {
        Element albumIdElement = doc.getElementById("album_id");
        if (albumIdElement != null && StringUtils.isNotBlank(albumIdElement.attr("value"))) {
            return albumIdElement.attr("value");
        }

        // 桌面版车号可能在标题旁，只取车号标记后的数字，避免拼入日期或页数。
        for (Element label : doc.select("div.col-lg-7 h2:contains(禁漫), span.number")) {
            Element source = label.normalName().equals("h2") ? label.parent() : label;
            Matcher number = PATTERN_ALBUM_NUMBER.matcher(source.text());
            if (number.find()) {
                return number.group(1);
            }
        }
        throw new ParseResponseException("Could not parse album id.");
    }

    private static boolean parseFavorite(Document doc, String albumId) {
        Element favoriteElement = doc.getElementById("favorite_album_" + albumId);
        if (favoriteElement == null) {
            return false;
        }

        Element favoriteIcon = favoriteElement.selectFirst("i");
        return favoriteIcon != null && !hasInlineStyle(favoriteIcon, "color", "#000000");
    }

    private static boolean parseLiked(Document doc, String albumId) {
        return doc.select("[id=love_likes_" + albumId + "] i")
                .stream()
                .anyMatch(element -> hasInlineStyle(element, "color", "red"));
    }

    private static boolean hasInlineStyle(Element element, String property, String value) {
        return Arrays.stream(element.attr("style").split(";"))
                .map(declaration -> declaration.split(":", 2))
                .anyMatch(parts -> parts.length == 2
                        && property.equalsIgnoreCase(parts[0].trim())
                        && value.equalsIgnoreCase(parts[1].trim()));
    }

    /**
     * 网页仅提供上架日期，按 UTC+8 当日零点换算为 Unix 秒。
     */
    private static String parsePublishTime(Document doc) {
        String text = ParseHelper.selectFirstTextOrEmpty(doc,
                "span:containsOwn(上架日期), p:containsOwn(上架日期), div.list-unstyled > li:containsOwn(上架日期)");
        Matcher match = PATTERN_PUBLISH_DATE.matcher(text);
        if (!match.find()) {
            return "";
        }
        try {
            LocalDate date = LocalDate.parse(match.group(1));
            return Long.toString(date.atStartOfDay().toEpochSecond(ZoneOffset.ofHours(8)));
        } catch (DateTimeParseException e) {
            throw new ParseResponseException("上架日期无效", e);
        }
    }

    private static int parsePageCount(Document doc) {
        // 窄屏布局将页数单独放在 .pagecount 中。
        Element pageCountSpan = doc.selectFirst("span.pagecount");
        if (pageCountSpan != null) {
            return ParseHelper.parseIntOrDefault(pageCountSpan.text(), 0);
        }

        // 桌面布局将页数与标签放在同一行。
        Element pcTextContainer = doc.selectFirst("div.col-lg-7 div.p-t-5.p-b-5:contains(页数：), div.col-lg-7 div.p-t-5.p-b-5:contains(頁數：)");
        if (pcTextContainer != null) {
            Matcher matcher = Pattern.compile("页数：(\\d+)").matcher(pcTextContainer.text());
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
            matcher = Pattern.compile("頁數：(\\d+)").matcher(pcTextContainer.text());
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        }
        return 0;
    }


    private static String extractViewsCount(Document doc) {
        // 桌面版将浏览量和单位放在相邻的两个 span 中，保留 K、M 等显示单位。
        Element label = doc.selectFirst("div.col-lg-7 span:matchesOwn(^(?:次[观觀]看|次?[观觀]看次[数數]|views)$)");
        Element count = label == null ? null : label.previousElementSibling();
        if (count != null && !count.text().isBlank()) {
            return count.text();
        }
        return StringUtils.defaultIfBlank(ParseHelper.selectFirstTextOrNull(doc, "div.hidden-lg i.fa-eye + *"), "0");
    }

    private static List<String> parseTagLikeList(Element root, String type, String fieldName) {
        // 桌面和窄屏布局都用 data-type 区分标签组。
        return ParseHelper.selectAllText(root, String.format("span[data-type='%s'] a", type));
    }

    private static List<JmAlbumMeta> parseRelatedAlbums(Element root) {
        List<JmAlbumMeta> result = new ArrayList<>();
        // 轮播中的操作按钮、广告也可能有链接，只保留有漫画详情链接的作品卡片。
        for (Element card : root.select("#related_comics ul.owl-comic-block > div")) {
            String href = ParseHelper.selectFirstAttrOrEmpty(card, ".thumb-overlay-albums a[href*=/album/]", "href");
            String id = extractIdFromUrl(href);
            Element title = card.selectFirst("h3");
            if (id.isEmpty() || title == null) {
                continue;
            }
            List<String> authors = ParseHelper.selectAllText(card,
                    "div.title-truncate:not(.tags) a[href~=[?&]main_tag=2(?:&|$)]");
            List<String> tags = ParseHelper.selectAllText(card, "div.tags a.tag");
            result.add(new JmAlbumMeta(id, title.text(), authors, tags, null, null, parseCardCategory(card), null));
        }
        return result;
    }

    private static List<JmPhotoMeta> parsePhotoMetas(Element root, String albumId) {
        // 新旧目录可能同时包含桌面和移动布局，按章节 ID 去重，按页面标注的章号排序。
        Elements items = root.select("div.episode > ul.btn-toolbar > a[data-album], "
                + "div.episode-list-box > ul.episode-ul > li > a[data-album]");
        if (items.isEmpty()) {
            return List.of(new JmPhotoMeta(albumId, ParseHelper.selectFirstTextOrNull(root, "#book-name"), 1));
        }

        Map<String, JmPhotoMeta> chapters = new LinkedHashMap<>();
        for (Element item : items) {
            String id = item.attr("data-album").trim();
            if (id.isEmpty()) {
                throw new ParseResponseException("章节目录缺少章节 ID");
            }
            if (chapters.containsKey(id)) {
                continue;
            }
            Element heading = item.selectFirst("h3.h2_series");
            String text = heading == null ? item.text() : heading.ownText();
            Matcher episode = PATTERN_EPISODE.matcher(text);
            int order;
            String title;
            if (episode.find()) {
                order = ParseHelper.parseRequiredInt(episode.group(1), "章节序号无效");
                title = StringUtils.defaultIfBlank(text.substring(episode.end()).trim(), text);
            } else {
                // 旧版目录的章号单独放在 span 中。
                order = ParseHelper.parseIntOrDefault(ParseHelper.selectFirstTextOrNull(item, "span"), chapters.size() + 1);
                title = text;
            }
            chapters.put(id, new JmPhotoMeta(id, title, order));
        }
        List<JmPhotoMeta> metas = new ArrayList<>(chapters.values());
        metas.sort(Comparator.comparingInt(JmPhotoMeta::sortOrder));
        return metas;
    }

    private static String extractVarFromScript(Document doc, String varName) {
        Pattern pattern = Pattern.compile(String.format(PATTERN_SCRIPT_VAR.pattern(), varName));
        return doc.select("script:not([src])")
                .stream()
                .map(Element::html)
                .map(pattern::matcher)
                .filter(Matcher::find)
                .map(matcher -> matcher.group(1))
                .findFirst()
                .orElse("");
    }

    private static final Pattern PATTERN_CONTENT_ID = Pattern.compile("/(?:album|photo|novel)/(\\d+)");

    private static String extractIdFromUrl(String url) {
        Matcher matcher = PATTERN_CONTENT_ID.matcher(url);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return "";
    }

    /**
     * 解析章节详情页 (Photo Page)。
     *
     * @param html 完整的HTML页面内容。
     * @return 一个 JmPhoto 对象。
     */
    public static JmPhoto parsePhoto(String html) {
        return parsePhoto(Jsoup.parse(html));
    }

    /**
     * 阅读页与章节详情共用图片数据。页数仅统计当前章，系列目录由阅读页的章节菜单提供。
     */
    public static JmAlbum parseComicRead(String html) {
        Document doc = parseBusinessPage(html);
        JmPhoto photo = parsePhoto(doc);
        if (photo.id().isBlank() || photo.images().isEmpty()) {
            throw new ParseResponseException("漫画阅读页缺少章节 ID 或图片");
        }

        Map<String, JmPhotoMeta> chapters = new LinkedHashMap<>();
        for (Element link : doc.select(".series_drop a[href^=/photo/]")) {
            String id = extractIdFromUrl(link.attr("href"));
            if (id.isEmpty()) {
                throw new ParseResponseException("阅读页章节链接缺少有效的章节 ID");
            }
            chapters.putIfAbsent(id, new JmPhotoMeta(id, link.text(), chapters.size() + 1));
        }
        if (chapters.isEmpty()) {
            chapters.put(photo.id(), new JmPhotoMeta(photo.id(), photo.title(), photo.sortOrder()));
        }
        return new JmAlbum(
                photo.id(), photo.title(), "", photo.scrambleId(), parsePublishTime(doc),
                photo.images().size(), "0", "0", 0, "", null, null,
                List.of(), List.of(), List.of(), photo.tags(), List.of(), List.copyOf(chapters.values()),
                photo.isSingleAlbum() ? "0" : photo.albumId(), "",
                parseFavorite(doc, photo.albumId()), parseLiked(doc, photo.albumId()), false, photo.images(), "", ""
        );
    }

    private static JmPhoto parsePhoto(Document doc) {
        // 从 <script> 标签中提取JS变量
        String photoId = extractVarFromScript(doc, "aid");
        String scrambleId = extractVarFromScript(doc, "scramble_id");
        String seriesId = extractVarFromScript(doc, "series_id");
        int sortOrder = ParseHelper.parseIntOrDefault(extractVarFromScript(doc, "sort"), 1);
        String pageArrJson = extractVarFromScript(doc, "page_arr");
        boolean isSingleAlbum = false;
        if ("0".equals(seriesId)) {
            seriesId = photoId;
            isSingleAlbum = true;
        }

        String title = parsePhotoTitle(doc);
        // 只读取明确标记的标签，页面 keywords 还含有站点推广词。
        List<String> tags = ParseHelper.selectAllText(doc, "span[data-type=tags] a");

        List<JmImage> images = buildImageList(photoId, scrambleId, doc, pageArrJson);

        return new JmPhoto(
                photoId,
                title,
                seriesId,
                scrambleId,
                sortOrder,
                "",
                tags,
                images,
                isSingleAlbum
        );
    }

    private static String parsePhotoTitle(Document doc) {
        String fullTitle = doc.title().trim();
        int separatorIndex = fullTitle.indexOf('|');
        return (separatorIndex != -1) ? fullTitle.substring(0, separatorIndex).trim() : fullTitle;
    }

    private static String parseImageUrlTemplate(Document doc, String photoId) {
        // 尝试从一个特殊的 "blank.jpg" 图片的 src 中提取图片域名前缀
        Element blankImg = doc.selectFirst("img[src*='/media/albums/blank.jpg']");
        if (blankImg != null) {
            String src = blankImg.attr("src");
            int mediaIndex = src.indexOf("/media/");
            if (mediaIndex != -1) {
                return JmConstants.PROTOCOL_HTTPS + HtmlParser.parseUrlDomain(src) + "/media/photos/%s/%s";
            }
        }
        // 如果上述方法失败，使用备用逻辑
        throw new ParseResponseException("Could not determine the image URL template from photo page.");
    }

    private static List<JmImage> buildImageList(String photoId, String scrambleId, Document doc, String pageArrJson) {
        String urlTemplate = parseImageUrlTemplate(doc, photoId);
        // page_arr 决定图片顺序，data-page 从 0 开始。没有查询参数的图片不继承首图参数。
        Map<Integer, String> queries = new HashMap<>();
        for (Element image : doc.select("img[data-page][data-original], img#album_photo_0[data-original]")) {
            String url = image.attr("data-original");
            int query = url.indexOf('?');
            if (query >= 0) {
                int page = image.hasAttr("data-page")
                        ? ParseHelper.parseRequiredInt(image.attr("data-page"), "章节图片页码无效") : 0;
                queries.put(page, url.substring(query + 1));
            }
        }
        try {
            JsonArray files = JsonParser.parseString(pageArrJson).getAsJsonArray();
            List<JmImage> images = new ArrayList<>(files.size());
            for (int i = 0; i < files.size(); i++) {
                String filename = files.get(i).getAsString();
                images.add(new JmImage(photoId, scrambleId, filename,
                        String.format(urlTemplate, photoId, filename), queries.get(i), i + 1));
            }
            return images;
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse page_arr JSON for photo: " + photoId, e);
        }
    }

    /**
     * 区分独立登录页、业务错误和普通页面内嵌的登录弹窗。
     *
     * @throws ResponseException 页面要求登录，或弹窗外出现业务错误提示
     */
    private static Document parseBusinessPage(String html) {
        Document doc = Jsoup.parse(html);
        if (doc.selectFirst("form[action=/login]:not(.modal form)") != null) {
            throw new ResponseException("请先登录网页端");
        }
        String error = ParseHelper.selectFirstTextOrEmpty(doc, "div.alert-danger:not(.modal div)");
        if (!error.isEmpty()) {
            throw new ResponseException(error);
        }
        return doc;
    }

    /**
     * 排行页同时列出多种内容的热门标签，只取指向漫画搜索的链接。
     */
    public static List<String> parseHotTags(String html) {
        List<String> tags = ParseHelper.selectAllText(parseBusinessPage(html),
                ".tag-hot-main a.tag-block[href^='/search/photos?']");
        if (tags.isEmpty()) {
            throw new ParseResponseException("排行页缺少漫画热门标签");
        }
        return tags;
    }

    /**
     * 按导航顺序读取主分类，键为排行路径中的分类标识，值为显示名称。
     */
    public static Map<String, String> parseCategoryMenu(String html) {
        Map<String, String> menu = new LinkedHashMap<>();
        for (Element link : parseBusinessPage(html).select("#comicsCategory a[href]")) {
            Matcher path = PATTERN_CATEGORY_LINK.matcher(link.attr("href"));
            if (path.matches() && path.group(2) == null && !link.text().isBlank()) {
                menu.putIfAbsent(path.group(1), link.text());
            }
        }
        if (menu.isEmpty()) {
            throw new ParseResponseException("分类排行页缺少主分类菜单");
        }
        return menu;
    }

    /**
     * 副分类菜单在不同屏幕布局中各有一份。按所属主分类和标识去重，保留数量上限的加号。
     */
    public static JmCategoryListItem parseCategoryListItem(String html, String slug, String name) {
        Document doc = parseBusinessPage(html);
        Map<String, JmSubCategoryItem> children = new LinkedHashMap<>();
        for (Element link : doc.select("a[href^=/albums/][href*=/sub/]")) {
            Matcher path = PATTERN_CATEGORY_LINK.matcher(link.attr("href"));
            if (!path.matches() || !slug.equals(path.group(1)) || path.group(2) == null) {
                continue;
            }
            String child = path.group(2);
            if (link.text().isBlank()) {
                throw new ParseResponseException("副分类缺少名称");
            }
            children.putIfAbsent(child, new JmSubCategoryItem("", link.text(), child));
        }
        String total = ParseHelper.selectFirstTextOrEmpty(doc,
                ".well-sm:matches(搜索|結果|结果|顯示|显示) > span.text-white");
        if (children.isEmpty() && total.isEmpty()) {
            throw new ParseResponseException("缺少分类排行信息：" + slug);
        }
        return new JmCategoryListItem("", name, slug, null, total, List.copyOf(children.values()));
    }

    /**
     * 解析搜索、分类和推广列表。零结果页也可能含有推荐轮播，不能将其计入结果。
     */
    public static JmSearchPage parseSearchPage(String html, int currentPage) {
        Document doc = parseBusinessPage(html);
        Elements cards = doc.select("div.list-col:has(a[href*=/album/]):not(.owl-carousel .list-col)");
        List<JmAlbumMeta> items = parseAlbumCards(cards);
        int total = parseSearchTotal(doc, html, items.isEmpty());
        int pages = (int) Math.ceil((double) total / JmConstants.PAGE_SIZE_SEARCH);
        return new JmSearchPage(currentPage, total, pages, items);
    }

    /**
     * 优先读取分页汇总，其次读取标题中的总数。只有明确提示无结果的空页才能省略总数。
     *
     * @throws ParseResponseException 页面缺少有效总数，也无法确认为空结果
     */
    private static int parseSearchTotal(Document doc, String html, boolean empty) {
        String summary = ParseHelper.selectFirstTextOrEmpty(doc, ".search-pagination-total");
        Matcher[] counts = {
                PATTERN_SEARCH_PAGE_TOTAL.matcher(summary),
                PATTERN_HTML_SEARCH_TOTAL.matcher(html),
                PATTERN_HTML_SEARCH_TOTAL2.matcher(html)
        };
        for (Matcher count : counts) {
            if (count.find()) {
                return ParseHelper.parseRequiredInt(count.group(1).replace(",", ""), "搜索总数格式异常");
            }
        }
        if (empty && doc.selectFirst(".well-sm .text-danger:matches(^(?:查[無无]|没发现|沒發現)\\s*A漫)") != null) {
            return 0;
        }
        throw new ParseResponseException("缺少搜索结果总数或空结果提示");
    }

    /**
     * 解析搜索、分类、推广及每周必看的作品卡片。作者和标签共用截断样式，需分区提取。
     */
    private static List<JmAlbumMeta> parseAlbumCards(Elements cards) {
        List<JmAlbumMeta> items = new ArrayList<>(cards.size());
        for (Element card : cards) {
            List<String> authors = ParseHelper.selectAllText(card, ".title-truncate:not(.tags):not(.video-title) a");
            List<String> tags = ParseHelper.selectAllText(card, "div.tags a");
            items.add(new JmAlbumMeta(extractCardId(card), extractCardTitle(card), authors, tags,
                    null, null, parseCardCategory(card), null));
        }
        return items;
    }

    /**
     * 网页卡片只展示分类标题，没有对应的数字分类 ID。
     */
    private static JmCategoryMeta parseCardCategory(Element card) {
        String title = ParseHelper.selectFirstTextOrEmpty(card, ".label-category");
        return title.isEmpty() ? null : new JmCategoryMeta("", title);
    }

    /**
     * 从卡片的作品详情链接提取数字 ID，缺失时拒绝返回不完整的作品。
     */
    private static String extractCardId(Element card) {
        String href = ParseHelper.selectFirstAttrOrEmpty(card, "a[href*=/album/]", "href");
        String id = extractIdFromUrl(href);
        if (id.isEmpty()) {
            throw new ParseResponseException("作品卡片缺少有效的作品 ID");
        }
        return id;
    }

    /**
     * 卡片没有标题文本时，使用封面图片的 {@code title} 属性。
     */
    private static String extractCardTitle(Element card) {
        String title = ParseHelper.selectFirstTextOrEmpty(card, ".video-title, .image-item-text");
        if (title.isEmpty()) {
            title = ParseHelper.selectFirstAttrOrEmpty(card, "img[title]", "title").trim();
        }
        if (title.isEmpty()) {
            throw new ParseResponseException("作品卡片缺少标题");
        }
        return title;
    }

    private static String extractCardCover(Element card) {
        return extractCoverUrl(card.selectFirst("a[href*=/album/] img"));
    }

    /**
     * 优先读取延迟加载的封面地址，保留相对路径和查询参数。无封面时返回空字符串。
     */
    private static String extractCoverUrl(Element image) {
        if (image == null) {
            return "";
        }
        return StringUtils.defaultIfBlank(image.attr("data-original"),
                StringUtils.defaultIfBlank(image.attr("data-src"), image.attr("src")));
    }

    /**
     * 小说列表和搜索结果不分页，总数按实际作品卡片统计，排除广告和推荐轮播。
     */
    public static JmNovelPage parseNovelPage(String html) {
        Document doc = parseBusinessPage(html);
        Elements cards = doc.select("div.list-col:has(.thumb-overlay-albums a[href^=/novel/]):not(.owl-carousel .list-col)");
        List<JmNovelMeta> novels = new ArrayList<>(cards.size());
        for (Element card : cards) {
            novels.add(parseNovelCard(card));
        }
        if (novels.isEmpty() && doc.selectFirst(":matchesOwn(^(?:没发现小说|沒發現小說|查[無无]小[说說]|找不到和))") == null) {
            throw new ParseResponseException("缺少小说列表或空结果提示");
        }
        return new JmNovelPage(novels.size(), novels);
    }

    /**
     * 列表、收藏和相关推荐共用小说链接。最新章节标题可能含小数或副标题，不能据此推算章节索引。
     */
    private static JmNovelMeta parseNovelCard(Element card) {
        Element link = card.selectFirst("a[href^=/novel/]");
        String id = link == null ? "" : extractIdFromUrl(link.attr("href"));
        if (id.isEmpty()) {
            throw new ParseResponseException("小说卡片缺少有效的小说 ID");
        }
        Element image = link.selectFirst("img");
        String name = ParseHelper.selectFirstTextOrEmpty(card, ".video-title, h3");
        if (name.isEmpty() && image != null) {
            name = StringUtils.defaultIfBlank(image.attr("title"), image.attr("alt")).trim();
        }
        if (name.isEmpty()) {
            throw new ParseResponseException("小说卡片缺少标题");
        }
        return new JmNovelMeta(
                id, name, ParseHelper.selectFirstTextOrEmpty(card, NOVEL_AUTHOR_LINK), extractCoverUrl(image),
                parseNovelLiked(card, id), parseNovelFavorite(card, id), 0L, parseNovelLikes(card, id), "",
                ParseHelper.selectFirstTextOrEmpty(card, "span.title-truncate:not(.video-title):not(:has(a))")
        );
    }

    private static String parseNovelLikes(Element root, String id) {
        return StringUtils.defaultIfBlank(ParseHelper.selectFirstTextOrNull(root, "#novel_likes_" + id), "0");
    }

    private static boolean parseNovelLiked(Element root, String id) {
        Element icon = root.selectFirst("#btn_novel_likes_" + id + " i");
        return icon != null && hasInlineStyle(icon, "color", "red");
    }

    /**
     * 登录弹窗也有书签图标，只有绑定到当前小说的按钮能表示用户的收藏状态。
     */
    private static Boolean parseNovelFavorite(Element root, String id) {
        Element icon = root.selectFirst("#favorite_novel_" + id + " i, #novel_favorite_" + id + " i");
        if (icon == null) {
            return null;
        }
        if (icon.hasClass("fas") || (icon.hasClass("fa") && icon.hasClass("fa-bookmark"))) {
            return true;
        }
        return icon.hasClass("far") ? Boolean.FALSE : null;
    }

    /**
     * 仅在目标小说的收藏按钮明确表示已收藏或未收藏时，才能执行切换。
     */
    public static boolean requireNovelFavorite(String html, String novelId) {
        Document doc = parseBusinessPage(html);
        requireNovelPage(doc, novelId, "");
        Boolean favorite = parseNovelFavorite(doc, novelId);
        if (favorite == null) {
            throw new ParseResponseException("无法确认小说收藏状态");
        }
        return favorite;
    }

    /**
     * 详情页同时包含章节目录、相关推荐和首屏评论。作者只取当前小说的作者链接。
     */
    public static JmNovelDetail parseNovelDetail(String html, String novelId, String responseUrl) {
        Document doc = parseBusinessPage(html);
        requireNovelPage(doc, novelId, "");
        doc.setBaseUri(responseUrl);
        String title = ParseHelper.selectFirstTextOrEmpty(doc, "h1.h4");
        if (title.isEmpty()) {
            title = ParseHelper.selectFirstAttrOrEmpty(doc, "meta[property='og:title']", "content").trim();
        }
        if (title.isEmpty()) {
            throw new ParseResponseException("小说详情缺少标题");
        }
        String image = ParseHelper.selectFirstAttrOrEmpty(doc, "meta[property='og:image']", "content");
        if (image.isBlank()) {
            image = extractCoverUrl(doc.selectFirst("img[src*='/media/novels/']:not(#related_novels img)"));
        }
        // 分享摘要包含书名等额外信息，正文简介单独放在可展开区域。
        String description = ParseHelper.selectFirstTextOrEmpty(doc, ".novel-intro-collapse .intro-collapse-content");
        String author = ParseHelper.selectFirstTextOrEmpty(doc, NOVEL_AUTHOR_LINK + ":not(#related_novels a)");
        String publishTime = parsePublishTime(doc);
        String serialStatus = ParseHelper.selectFirstTextOrEmpty(doc,
                        "div.list-unstyled > li:matchesOwn(^(?:連載狀態|连载状态)\\s*[:：])")
                .replaceFirst("^[^:：]+[:：]", "").trim();
        String isEnd = switch (serialStatus) {
            case "連載中", "连载中" -> "0";
            case "已完結", "已完结", "完結", "完结" -> "1";
            default -> "";
        };
        // 详情页的统计数字位于图标所在的列表项中，轮播里的点赞数属于其他小说。
        String views = ParseHelper.selectFirstTextOrEmpty(doc, "ul.list-unstyled > li:has(> i.fa-eye)");
        String likes = ParseHelper.selectFirstTextOrEmpty(doc, "ul.list-unstyled > li:has(> i.fa-heart)");
        return new JmNovelDetail(
                novelId, "", title, image, publishTime.isEmpty() ? 0L : Long.parseLong(publishTime),
                description, StringUtils.defaultIfBlank(views, "0"), StringUtils.defaultIfBlank(likes, "0"),
                isEnd, serialStatus, author,
                parseTagLikeList(doc, "tags", "tags"), parseNovelLiked(doc, novelId), parseNovelFavorite(doc, novelId),
                parseNovelChapters(doc), parseRelatedNovels(doc), parseNovelComments(doc, novelId)
        );
    }

    /**
     * 阅读页的标题由章节序号和章名组成，页眉中的书名属于整部小说。
     */
    public static JmNovelChapter parseNovelChapter(String html, String chapterId, String responseUrl) {
        Document doc = parseBusinessPage(html);
        String novelId = requireNovelPage(doc, null, chapterId);
        doc.setBaseUri(responseUrl);
        long ncid;
        try {
            ncid = Long.parseLong(chapterId);
        } catch (NumberFormatException e) {
            throw new ParseResponseException("小说章节 ID 无效", e);
        }
        String heading = ParseHelper.selectFirstTextOrEmpty(doc, "h4.novel-content");
        String title = PATTERN_EPISODE.matcher(heading).replaceFirst("").trim();
        Element last = doc.select(".series_drop a.series_drop_item").last();
        String content = extractNovelContent(html);
        String text = ParseHelper.novelContentText(content);
        if (text.isBlank()) {
            throw new ParseResponseException("小说章节缺少正文");
        }
        return new JmNovelChapter(
                ncid, novelId, title, title, content, text, last == null ? "" : last.text(),
                "", "", "", "", "", parseNovelFavorite(doc, novelId), parseLiked(doc, novelId),
                parseRelatedNovels(doc)
        );
    }

    /**
     * 网页在两段原文之间插入广告，切分位置可能位于标签属性或 HTML 实体中。
     * 按 div 嵌套层级定位容器的闭合标签，直接拼接源码，避免 DOM 自动补齐标签或混入广告。
     */
    private static String extractNovelContent(String html) {
        Matcher div = PATTERN_NOVEL_DIV.matcher(html);
        findNovelPart(div, "1");
        int start = div.end();
        findNovelPart(div, "2");
        int end = novelContentEnd(html, start, div.start());
        // 正文中的 div 也可能跨段，拼回原文后再匹配第二段的闭合标签。
        String joined = html.substring(start, end) + html.substring(div.end());
        return joined.substring(0, novelContentEnd(joined, 0, joined.length()));
    }

    private static void findNovelPart(Matcher div, String expected) {
        while (div.find()) {
            Matcher id = PATTERN_NOVEL_PART_ID.matcher(div.group());
            if (id.find()) {
                if (expected.equals(id.group(1))) {
                    return;
                }
                break;
            }
        }
        throw new ParseResponseException("1".equals(expected) ? "小说章节缺少正文起始部分" : "小说章节正文不完整");
    }

    private static int novelContentEnd(String html, int start, int limit) {
        Matcher div = PATTERN_NOVEL_DIV.matcher(html).region(start, limit);
        int depth = 1;
        while (div.find()) {
            if (div.group(1).isEmpty()) {
                depth++;
            } else if (--depth == 0) {
                return div.start();
            } else if (limit < html.length() && PATTERN_NOVEL_GAP.matcher(html).region(div.end(), limit).lookingAt()) {
                // 切分点在正文 div 内部，第一段的结束位置紧邻广告或第二段。
                return div.start();
            }
        }
        throw new ParseResponseException("小说章节正文不完整");
    }

    /**
     * 付费章节的链接指向购买弹窗，章节 ID 和顺序均以目录属性为准。
     */
    private static List<JmNovelChapterMeta> parseNovelChapters(Document doc) {
        Map<Integer, JmNovelChapterMeta> chapters = new TreeMap<>();
        for (Element link : doc.select(".episode a[data-album], .episode a[data-index]")) {
            String id = link.attr("data-album").trim();
            String index = link.attr("data-index").trim();
            if (!StringUtils.isNumeric(id)) {
                throw new ParseResponseException("小说章节 ID 无效");
            }
            int order = ParseHelper.parseRequiredInt(index, "小说章节序号无效");
            // 章节序号、最新标记和上架日期都不属于标题。只移除与当前目录序号一致的前缀。
            Element label = link.selectFirst("li");
            String text = label == null ? link.ownText() : label.ownText();
            String title = StringUtils.removeStart(text, index + ". ").trim();
            String date = ParseHelper.selectFirstTextOrEmpty(link, ".hidden-xs.pull-right");
            boolean isNew = link.selectFirst("span:matchesOwn(^最新$)") != null;
            boolean paid = "#coinbuynovel-modal".equals(link.attr("href"));
            chapters.putIfAbsent(order, new JmNovelChapterMeta(
                    id, title, index, "", "", date, "", paid ? "1" : "0", "",
                    id, title, isNew, false
            ));
        }
        return List.copyOf(chapters.values());
    }

    private static List<JmRelatedNovel> parseRelatedNovels(Document doc) {
        List<JmRelatedNovel> related = new ArrayList<>();
        // 轮播区域还有“更多”链接，只提取带有封面的作品。
        for (Element cover : doc.select("#related_novels .owl-comic-block .thumb-overlay-albums:has(a[href^=/novel/] img)")) {
            Element card = cover.parent().hasClass("owl-comic-block") ? cover : cover.parent();
            JmNovelMeta novel = parseNovelCard(card);
            related.add(new JmRelatedNovel(novel.id(), novel.name(), novel.author(), novel.image(),
                    0L, "", novel.lastChapterIndex(), novel.lastChapterTitle(), novel.likes(), novel.isFavorite()));
        }
        return related;
    }

    /**
     * 小说详情的评论列表仅包含主评论，整本小说的章节 ID 记为 0。
     */
    private static List<JmNovelComment> parseNovelComments(Document doc, String novelId) {
        Element root = doc.getElementById("novel_comments_" + novelId);
        if (root == null) {
            return List.of();
        }
        List<JmNovelComment> comments = new ArrayList<>();
        for (JmComment comment : parseTimelineComments(root, new CommentTarget("", "", novelId, "0"))) {
            comments.add(new JmNovelComment(
                    comment.commentId(), comment.nid(), comment.ncid(), comment.userId(), comment.content(),
                    0L, String.valueOf(comment.likes()), "", comment.username(), comment.nickname(),
                    comment.photo(), comment.gender(), comment.updateAt(), "", comment.contentHtml(), comment.spoiler() ? "1" : "0"
            ));
        }
        return comments;
    }

    /**
     * 分页栏给出的是页数。只有取到真正的末页，才能用其条数计算总数。
     */
    public record LibraryPage<T>(int number, int lastPage, int total, List<T> items, Map<String, Object> filters) {
        public void requirePage(int requested) {
            if (requested <= lastPage && requested != number) {
                throw new ParseResponseException("书库返回的页码与请求不符");
            }
        }

        public LibraryPage<T> withLastPage(LibraryPage<T> last) {
            // 有些线路只允许访问前若干页，超过上限后仍返回 HTTP 200 和上限页的数据。
            if (last.number != lastPage || last.lastPage != lastPage || last.items.isEmpty()) {
                return this;
            }
            return new LibraryPage<>(number, lastPage, last.total, items, filters);
        }

        public LibraryPage<T> forRequest(int requested) {
            return requested > lastPage ? new LibraryPage<>(requested, lastPage, total, List.of(), filters) : this;
        }
    }

    /**
     * 解析书库作者列表，保留作者头像、背景图和更新时间。
     */
    public static LibraryPage<JmCreatorMeta> parseCreatorAuthors(String html) {
        Document doc = parseBusinessPage(html);
        Element list = requireLibraryList(doc);
        List<JmCreatorMeta> items = new ArrayList<>();
        for (Element link : list.select("a.author")) {
            String id = libraryId(link.attr("href"), false);
            String name = ParseHelper.selectFirstTextOrEmpty(link, ".info p");
            if (name.isEmpty()) {
                throw new ParseResponseException("书库作者缺少名称");
            }
            items.add(new JmCreatorMeta(id, name, libraryImageUrl(link.parent().selectFirst("img.bg-object-fit")),
                    ParseHelper.selectFirstTextOrEmpty(link, ".info small span"), libraryImageUrl(link.selectFirst(".pic img"))));
        }
        if (items.isEmpty() && list.selectFirst(".post-card") != null) {
            throw new ParseResponseException("书库返回了作品列表而非作者列表");
        }
        return libraryPage(doc, items, Map.of());
    }

    /**
     * 解析书库作品列表及语言和平台筛选项。
     */
    public static LibraryPage<JmCreatorWorkMeta> parseCreatorWorks(String html) {
        Document doc = parseBusinessPage(html);
        Element list = requireLibraryList(doc);
        List<JmCreatorWorkMeta> items = new ArrayList<>();
        for (Element card : list.select(".post-card")) {
            items.add(parseCreatorWorkCard(card));
        }
        if (items.isEmpty() && list.selectFirst("a.author") != null) {
            throw new ParseResponseException("书库返回了作者列表而非作品列表");
        }
        return libraryPage(doc, items, parseCreatorFilters(doc));
    }

    private static Element requireLibraryList(Document doc) {
        Element list = doc.selectFirst(".library-main");
        if (list == null) {
            throw new ParseResponseException("书库页面缺少列表区域");
        }
        return list;
    }

    private static <T> LibraryPage<T> libraryPage(Document doc, List<T> items, Map<String, Object> filters) {
        int number = currentLibraryPage(doc);
        int lastPage = parseLastPage(doc, number, "书库末页页码无效");
        int total = number == lastPage ? (number - 1) * LIBRARY_PAGE_SIZE + items.size() : 0;
        return new LibraryPage<>(number, lastPage, total, items, filters);
    }

    /**
     * 从分页栏链接读取最大页码，末页本身可能没有指向当前页的链接。
     */
    private static int parseLastPage(Document doc, int number, String errorMessage) {
        int lastPage = number;
        for (Element link : doc.select(".pagination a[href]")) {
            Matcher match = PATTERN_PAGE_LINK.matcher(link.attr("href"));
            if (match.find()) {
                lastPage = Math.max(lastPage, ParseHelper.parseRequiredInt(match.group(1), errorMessage));
            }
        }
        return lastPage;
    }

    private static int currentLibraryPage(Document doc) {
        if (doc.selectFirst(".pagination") == null) {
            return 1;
        }
        return ParseHelper.parseRequiredInt(ParseHelper.selectFirstTextOrEmpty(doc, ".pagination li.active"), "书库当前页码无效");
    }

    /**
     * 同一作品卡片有作品链接和作者链接。作品链接的两个路径段分别属于作者和作品。
     */
    private static JmCreatorWorkMeta parseCreatorWorkCard(Element card) {
        String href = ParseHelper.selectFirstAttrOrEmpty(card, "a.pic-box", "href");
        Matcher path = PATTERN_LIBRARY_PATH.matcher(href);
        if (!path.matches() || path.group(2) == null) {
            throw new ParseResponseException("书库作品链接缺少有效的作者或作品 ID");
        }
        return new JmCreatorWorkMeta(
                path.group(2), ParseHelper.selectFirstTextOrEmpty(card, ".pic-text .title"),
                libraryImageUrl(card.selectFirst(".pic-box img")),
                ParseHelper.selectFirstTextOrEmpty(card, ".category-icon .label-sub"),
                ParseHelper.selectFirstTextOrEmpty(card, ".gamelib_name_block .ml-auto"),
                ParseHelper.selectFirstTextOrEmpty(card, ".gamelib_name_block a"), path.group(1)
        );
    }

    /**
     * 书库图片可能只有域名，缺少文件路径的占位地址不计入作品页数。
     */
    private static String libraryImageUrl(Element image) {
        if (image == null) {
            return "";
        }
        String src = image.attr("src").trim();
        HttpUrl url = HttpUrl.parse(src);
        return url != null && "/".equals(url.encodedPath()) ? "" : src;
    }

    private static String libraryId(String href, boolean work) {
        Matcher path = PATTERN_LIBRARY_PATH.matcher(href);
        if (!path.matches() || work != (path.group(2) != null)) {
            throw new ParseResponseException("书库链接缺少有效的" + (work ? "作品" : "作者") + " ID");
        }
        return path.group(work ? 2 : 1);
    }

    /**
     * 网页宽窄布局各有一组选择框。每组只取一次，选项沿用移动端的 JSON 字符串格式。
     */
    private static Map<String, Object> parseCreatorFilters(Document doc) {
        return Map.of("language", creatorFilterOptions(doc, "change_language", "language"),
                "source", creatorFilterOptions(doc, "change_service", "service"));
    }

    private static List<String> creatorFilterOptions(Document doc, String id, String field) {
        Element select = doc.getElementById(id);
        List<String> options = new ArrayList<>();
        if (select != null) {
            for (Element item : select.select("option[value]")) {
                if (item.val().isBlank() || "all".equals(item.val())) {
                    continue;
                }
                JsonObject option = new JsonObject();
                option.addProperty(field, item.val());
                option.addProperty("name", item.text());
                options.add(option.toString());
            }
        }
        return options;
    }

    /**
     * 作者主页包含作者资料、赞助链接和当前页作品。
     */
    public static JmCreatorAuthorWorksPage parseCreatorAuthorWorks(String html, String creatorId, int page) {
        Document doc = parseBusinessPage(html);
        requireLibraryId(doc, creatorId, false);
        Element header = doc.selectFirst(".author-header:has(.info-box)");
        if (header == null) {
            throw new ParseResponseException("书库缺少作者资料");
        }
        List<JmCreatorSponsor> sponsors = new ArrayList<>();
        for (Element link : doc.select(".author-header a[href]:has(.label-sub)")) {
            sponsors.add(new JmCreatorSponsor(link.attr("href"), ParseHelper.selectFirstTextOrEmpty(link, ".label-sub")));
        }
        Element list = requireLibraryList(doc);
        // 仅有一页时，服务器可能对后续页码重复返回第一页。
        int current = currentLibraryPage(doc);
        if (page != current && page <= parseLastPage(doc, current, "书库末页页码无效")) {
            throw new ParseResponseException("作者作品页码与请求不符");
        }
        List<JmCreatorRelatedWork> items = page == current
                ? parseCreatorRelatedWorks(list, ".post-card") : List.of();
        return new JmCreatorAuthorWorksPage("", ParseHelper.selectFirstTextOrEmpty(header, ".info-box p"), "",
                libraryImageUrl(header.selectFirst(".pic img")), libraryImageUrl(header.selectFirst("img.bg-object-fit")),
                sponsors, items, parseCreatorFilters(doc));
    }

    private static List<JmCreatorRelatedWork> parseCreatorRelatedWorks(Element root, String selector) {
        List<JmCreatorRelatedWork> works = new ArrayList<>();
        for (Element card : root.select(selector)) {
            JmCreatorWorkMeta work = parseCreatorWorkCard(card);
            works.add(new JmCreatorRelatedWork(work.id(), work.workImage(), work.name(), work.workDate(), work.platformName()));
        }
        return works;
    }

    private static void requireLibraryId(Document doc, String id, boolean work) {
        String href = ParseHelper.selectFirstAttrOrEmpty(doc, "meta[property=og:url]", "content");
        if (!libraryId(href, work).equals(id)) {
            throw new ParseResponseException("书库页面与请求的 ID 不符");
        }
    }

    private static Document requireCreatorWorkPage(String html, String workId) {
        Document doc = parseBusinessPage(html);
        requireLibraryId(doc, workId, true);
        if (doc.selectFirst("article.library-works h1") == null) {
            throw new ParseResponseException("书库作品页缺少标题");
        }
        return doc;
    }

    /**
     * 从作品页读取标题、作者、发布时间和关联作品。
     */
    public static JmCreatorWorkInfo parseCreatorWorkInfo(String html, String workId) {
        Document doc = requireCreatorWorkPage(html, workId);
        return new JmCreatorWorkInfo(
                ParseHelper.selectFirstTextOrEmpty(doc, ".library-works time"),
                ParseHelper.selectFirstTextOrEmpty(doc, ".author-header .info-box p"),
                ParseHelper.selectFirstTextOrEmpty(doc, ".library-works h1"),
                parseCreatorRelatedWorks(doc, ".related-post-card")
        );
    }

    /**
     * 作品正文与附件共用一个区域，图片按出现顺序编号，文字保留原有段落标记。
     */
    public static JmCreatorWorkDetail parseCreatorWorkDetail(String html, String workId) {
        Document doc = requireCreatorWorkPage(html, workId);
        Element body = doc.selectFirst("article.library-works section");
        if (body == null) {
            throw new ParseResponseException("书库作品页缺少正文区域");
        }
        List<JmCreatorWorkDetail.Image> images = new ArrayList<>();
        for (Element image : body.select(".center img")) {
            String src = libraryImageUrl(image);
            if (!src.isEmpty()) {
                images.add(new JmCreatorWorkDetail.Image(images.size() + 1, src));
            }
        }
        body.select(".center:has(img) + br, .center:has(img), script, style").remove();
        // 正文两端的空段落用于隔开标题和附件，纯图片作品也会有该占位段落。
        body.select("p:empty:first-child, p:empty:last-child").remove();
        doc.outputSettings().prettyPrint(false);
        String date = ParseHelper.selectFirstTextOrEmpty(doc, ".library-works time");
        long timestamp = 0L;
        if (!date.isEmpty()) {
            try {
                timestamp = LocalDateTime.parse(date.replace(' ', 'T')).toEpochSecond(ZoneOffset.ofHours(8));
            } catch (DateTimeParseException e) {
                throw new ParseResponseException("书库作品日期无效", e);
            }
        }
        return new JmCreatorWorkDetail(workId, ParseHelper.selectFirstTextOrEmpty(doc, ".library-works h1"),
                images.size(), images, body.html().trim(), timestamp, date);
    }

    /**
     * 已完结和按星期展示的连载页共用单页列表。无作品时以全部类型筛选项识别有效页面。
     */
    public static JmSearchPage parseSerializationPage(String html) {
        Document doc = parseBusinessPage(html);
        Elements cards = doc.select("div.list-item[data-ctype]");
        if (cards.isEmpty() && doc.selectFirst("li[data-ctype=all]") == null) {
            throw new ParseResponseException("缺少连载筛选栏或作品列表");
        }

        List<JmAlbumMeta> items = new ArrayList<>(cards.size());
        for (Element card : cards) {
            items.add(new JmAlbumMeta(
                    extractCardId(card),
                    extractCardTitle(card),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    "",
                    extractCardCover(card),
                    parseCardCategory(card),
                    null
            ));
        }
        return new JmSearchPage(1, items.size(), items.isEmpty() ? 0 : 1, items);
    }

    /**
     * 解析每周必看的期数与分栏。链接 ID 可能与展示期号不同，部分期数没有标题。
     */
    public static JmWeeklyPicksList parseWeeklyList(String html) {
        return parseWeeklyNavigation(parseBusinessPage(html));
    }

    /**
     * 网页按分栏整页返回，页码仅标记本次请求，重复的内容仍保留。
     */
    public static JmWeeklyPicksDetail parseWeeklyDetail(String html, int page) {
        Document doc = parseBusinessPage(html);
        parseWeeklyNavigation(doc);
        List<JmAlbumMeta> items = parseAlbumCards(doc.select("div.video-text-block"));
        return new JmWeeklyPicksDetail(items.size(), page, items);
    }

    /**
     * 列表和详情共用期数与分栏导航，只有导航有效时才接受没有作品的详情页。
     *
     * @throws ParseResponseException 期数链接无效，或缺少带有分栏 ID 和标题的链接
     */
    private static JmWeeklyPicksList parseWeeklyNavigation(Document doc) {
        List<JmWeeklyPicksCategory> categories = new ArrayList<>();
        for (Element item : doc.select("li.week-time-item")) {
            String href = ParseHelper.selectFirstAttrOrEmpty(item, "a[href]", "href");
            String id = ParseHelper.extractByRegex(href, PATTERN_WEEK_ID, "每周必看期数");
            categories.add(new JmWeeklyPicksCategory(
                    id,
                    ParseHelper.selectFirstTextOrEmpty(item, ".week-title"),
                    ParseHelper.selectFirstTextOrEmpty(item, ".week-time")
            ));
        }

        List<JmWeeklyPicksType> types = new ArrayList<>();
        for (Element link : doc.select(".nav-pills a[href^=/week]")) {
            HttpUrl url = HttpUrl.parse("https://localhost" + link.attr("href"));
            String type = url == null ? null : url.queryParameter("type");
            String title = link.text();
            if (StringUtils.isNotBlank(type) && !title.isEmpty()) {
                types.add(new JmWeeklyPicksType(type, title));
            }
        }
        if (categories.isEmpty() || types.isEmpty()) {
            throw new ParseResponseException("每周必看缺少期数或分栏");
        }
        return new JmWeeklyPicksList(categories, types);
    }

    /**
     * 解析首页推荐栏分类
     *
     * @param html 完整的HTML页面内容。
     * @return 一个 JmPromoteCategory 列表。
     */
    public static List<JmPromoteCategory> parsePromote(String html) {
        Document doc = Jsoup.parse(html);
        List<JmPromoteCategory> result = new ArrayList<>();
        for (Element talkTitle : doc.select("h4.talk-title")) {
            Element titleSpan = talkTitle.selectFirst("span");
            if (titleSpan == null) continue;
            String title = titleSpan.text().trim();
            if (title.isEmpty()) continue;
            Element titleRow = talkTitle;
            while (titleRow != null && !titleRow.hasClass("row")) {
                titleRow = titleRow.parent();
            }
            if (titleRow == null) continue;
            Element moreBtn = titleRow.selectFirst("a.talk-more-btn");
            String filterVal = moreBtn != null ? moreBtn.attr("href") : "";
            List<Map> content = new ArrayList<>();
            Element contentRow = titleRow.nextElementSibling();
            if (contentRow != null) {
                Elements thumbOverlays = contentRow.select("div.thumb-overlay-albums");
                for (Element thumb : thumbOverlays) {
                    Element container = thumb.parent();
                    Element link = thumb.selectFirst("a");
                    if (link == null) continue;
                    Element img = link.selectFirst("img");
                    List<String> authors = ParseHelper.selectAllText(container, "div.title-truncate-index.hidden-xs a");
                    Map<String, Object> card = new HashMap<>();
                    card.put("id", extractIdFromUrl(link.attr("href")));
                    card.put("title", img != null ? img.attr("title") : "");
                    card.put("cover", extractCoverUrl(img));
                    card.put("authors", authors);
                    content.add(card);
                }
            }
            result.add(new JmPromoteCategory("", title, "", "", filterVal, content));
        }
        return result;
    }

    private static Element requireProfileForm(String html) {
        Element form = parseBusinessPage(html).selectFirst("form#user_profile_form");
        if (form == null) {
            throw new ParseResponseException("缺少用户资料表单");
        }
        if (StringUtils.isBlank(ParseHelper.selectFirstAttrOrEmpty(form, "input[name=username]", "value"))) {
            throw new ParseResponseException("缺少用户资料表单或用户名");
        }
        return form;
    }

    /**
     * 网页按整张表单保存资料。保留下拉框当前值、文本域换行和模型中没有的性别字段。
     */
    public static Map<String, String> profileFields(String html) {
        return profileFields(requireProfileForm(html));
    }

    private static Map<String, String> profileFields(Element form) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Element field : form.select("input[type=text], input[type=date], select, textarea, input[name=profile_submit]")) {
            String name = field.attr("name");
            if (name.isBlank() || field.hasAttr("disabled") || field.hasAttr("readonly")) {
                continue;
            }
            String value = switch (field.normalName()) {
                case "textarea" -> field.wholeText();
                case "select" -> {
                    Element selected = field.selectFirst("option[selected]");
                    if (selected == null) {
                        selected = field.selectFirst("option");
                    }
                    yield selected == null ? "" : selected.val();
                }
                default -> field.val();
            };
            fields.put(name, value);
        }
        return fields;
    }

    /**
     * 资料模型和网页使用不同字段名。只允许更新表单中已有的资料项。
     */
    public static Map<String, String> profileUpdates(Map<String, String> params, Map<String, String> fields) {
        Map<String, String> updates = new LinkedHashMap<>();
        params.forEach((key, value) -> {
            if (StringUtils.isBlank(key) || value == null) {
                throw new IllegalArgumentException("资料字段名不能为空，字段值不能为 null");
            }
            String name = switch (key) {
                case "nickName" -> "nickname";
                case "firstName" -> "fname";
                case "lastName" -> "lname";
                case "birthday" -> "bday";
                case "relations" -> "relation";
                case "sexuality" -> "interested";
                case "birthPlace" -> "town";
                case "aboutMe" -> "aboutme";
                case "infoHere" -> "interest_hobby";
                case "collections" -> "fav_movie_show";
                case "ideal" -> "fav_music";
                case "erogenic" -> "fav_book";
                case "favorite" -> "turnon";
                case "hate" -> "turnoff";
                default -> key;
            };
            if (!fields.containsKey(name) || "username".equals(name) || "email".equals(name) || "profile_submit".equals(name)) {
                throw new IllegalArgumentException("网页资料表单不支持修改字段：" + key);
            }
            if (updates.putIfAbsent(name, value) != null) {
                throw new IllegalArgumentException("重复指定资料字段：" + name);
            }
        });
        return updates;
    }

    public static void checkProfileSubmission(String html) {
        readActionNotice(parseBusinessPage(html));
    }

    /**
     * 逐项核对重新读取的表单，防止把回显或未生效的修改视为成功。
     */
    public static JmUserProfile parseSavedProfile(String html, Map<String, String> updates) {
        Element form = requireProfileForm(html);
        Map<String, String> saved = profileFields(form);
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            String value = entry.getValue().replace("\r\n", "\n");
            if (!value.equals(saved.get(entry.getKey()))) {
                throw new ResponseException("无法确认资料字段已保存：" + entry.getKey());
            }
        }
        return parseUserProfile(form);
    }

    /**
     * 只读取当前用户资料表单中模型所需的字段，忽略同页登录弹窗和密码控件。
     */
    public static JmUserProfile parseUserProfile(String html) {
        return parseUserProfile(requireProfileForm(html));
    }

    private static JmUserProfile parseUserProfile(Element form) {
        return new JmUserProfile(
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=username]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=email]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=nickname]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=lname]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=fname]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=bday]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "select[name=relation] option[selected]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "select[name=interested] option[selected]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=website]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=town]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=city]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=country]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=occupation]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=company]", "value"),
                ParseHelper.selectFirstAttrOrEmpty(form, "input[name=school]", "value"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=aboutme]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=interest_hobby]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=fav_movie_show]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=fav_music]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=fav_book]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=turnon]"),
                ParseHelper.selectFirstTextOrEmpty(form, "textarea[name=turnoff]")
        );
    }

    /**
     * 追更按钮当前状态及开启追更时需提交的更新时间。
     */
    public record TrackingButton(boolean tracked, String updateTime) {
    }

    public static TrackingButton parseTrackingButton(String html, String albumId) {
        Document doc = parseBusinessPage(decodeBase64Html(html));
        Element button = doc.getElementById("album_sertracking_" + albumId);
        if (button == null) {
            button = doc.getElementById("album_sertrackingMob_" + albumId);
        }
        if (button == null) {
            throw new ParseResponseException("本子详情缺少对应的追更按钮");
        }
        boolean tracked = button.hasClass("track");
        String updateTime = button.attr("data-sutime");
        if (!tracked && !StringUtils.isNumeric(updateTime)) {
            throw new ParseResponseException("追更按钮缺少有效的更新时间");
        }
        return new TrackingButton(tracked, updateTime);
    }

    /**
     * 解析追更列表。总数右侧是容量上限，越界空页可能只显示上限。
     *
     * @throws ParseResponseException 缺少列表结构，或有作品但无法读取追更总数
     */
    public static JmTrackingPage parseTrackingPage(String html) {
        Element form = parseBusinessPage(html).selectFirst("form#watch_form");
        if (form == null) {
            throw new ParseResponseException("缺少追更列表");
        }

        Elements cards = form.select("div.list-col");
        String heading = ParseHelper.selectFirstTextOrNull(form, ".panel-heading");
        if (cards.isEmpty() && (heading == null || form.selectFirst(".panel-body") == null)) {
            throw new ParseResponseException("缺少追更列表内容区域");
        }

        String summary = heading == null ? form.ownText() : heading;
        Matcher total = PATTERN_TRACKING_TOTAL.matcher(summary);
        String totalCount;
        if (total.find()) {
            totalCount = total.group(1);
        } else if (cards.isEmpty()) {
            totalCount = "0";
        } else {
            throw new ParseResponseException("缺少追更总数");
        }

        List<JmTrackingItem> items = new ArrayList<>(cards.size());
        for (Element card : cards) {
            // 封面地址中的版本号不能用作作品更新时间。
            items.add(new JmTrackingItem(
                    extractCardId(card),
                    extractCardTitle(card),
                    extractCardCover(card),
                    ""
            ));
        }
        return new JmTrackingPage(totalCount, items);
    }

    /**
     * 解析用户收藏夹页面。
     *
     * @param html        完整的HTML页面内容。
     * @param currentPage 当前页码。
     * @return 一个 JmFavoritePage 对象。
     */
    public static JmFavoritePage parseFavoritePage(String html, int currentPage) {
        Document doc = parseBusinessPage(html);
        FavoriteFolder folder = parseFavoriteFolder(doc);
        return new JmFavoritePage(folder.name(), folder.id(), currentPage, folder.totalItems(),
                folder.totalPages(), parseFavoriteCard(doc), folder.folders());
    }

    /**
     * 小说收藏与漫画收藏共用目录和总数，越界页不返回重复的末页内容。
     */
    public static JmNovelFavoritePage parseNovelFavoritePage(String html, int currentPage) {
        Document doc = parseBusinessPage(html);
        FavoriteFolder folder = parseFavoriteFolder(doc);
        List<JmNovelMeta> content = new ArrayList<>();
        if (currentPage <= folder.totalPages()) {
            for (Element card : doc.select(".panel-body div[id^=favorites_novel_]")) {
                content.add(parseNovelCard(card));
            }
            if (content.isEmpty()) {
                throw new ParseResponseException("小说收藏页缺少收藏内容");
            }
        }
        return new JmNovelFavoritePage(folder.name(), folder.id(), currentPage, folder.totalItems(),
                folder.totalPages(), content, folder.folders());
    }

    private record FavoriteFolder(String name, int id, int totalItems, int totalPages, Map<String, String> folders) {
    }

    private static FavoriteFolder parseFavoriteFolder(Document doc) {
        Element activeFolder = doc.selectFirst("#folder_list li.active");
        if (activeFolder == null) {
            throw new ParseResponseException("收藏夹页面缺少当前收藏夹");
        }

        int totalItems = parseFavoriteTotalItems(doc);
        int totalPages = (totalItems == 0) ? 0 : (int) Math.ceil((double) totalItems / JmConstants.PAGE_SIZE_FAVORITE);

        // 解析收藏夹文件夹列表
        Map<String, String> folderList = doc.select("select.user-select[name=movefolder-fid] > option")
                .stream()
                .collect(Collectors.toMap(
                        option -> option.attr("value"),
                        Element::text,
                        (oldValue, newValue) -> oldValue
                ));
        folderList.put("0", "全部");

        return new FavoriteFolder(activeFolder.text().trim(), parseFavoriteFolderId(activeFolder),
                totalItems, totalPages, folderList);
    }

    /**
     * 只检查操作后独立输出的通知脚本，忽略通用脚本中的回调定义和登录欢迎语。
     */
    public static JmFavoriteFolderResult parseFavoriteFolderResult(String html) {
        String success = readActionNotice(parseBusinessPage(html));
        if (success == null) {
            throw new ResponseException("无法确认收藏夹操作成功");
        }
        return new JmFavoriteFolderResult("ok", success);
    }

    private static String readActionNotice(Document doc) {
        String success = null;
        for (Element script : doc.select("script:not([src])")) {
            Matcher notice = PATTERN_ACTION_NOTICE.matcher(script.data().trim());
            if (!notice.matches()) {
                continue;
            }
            String message = notice.group(2);
            if ("error".equals(notice.group(1))) {
                throw new ResponseException(message);
            }
            if (!message.startsWith("Welcome ")) {
                success = message;
            }
        }
        return success;
    }

    private static int parseFavoriteTotalItems(Document doc) {
        String heading = doc.select(".panel-heading").text();
        String total = ParseHelper.extractByRegex(heading, PATTERN_TRACKING_TOTAL, "收藏总数");
        return ParseHelper.parseRequiredInt(total, "收藏总数无效");
    }

    private static List<JmAlbumMeta> parseFavoriteCard(Document doc) {
        List<JmAlbumMeta> albumList = new ArrayList<>();

        Elements albumDivs = doc.select(".panel-body div[id^=favorites_album_]");

        for (Element albumDiv : albumDivs) {
            String fullId = albumDiv.id();
            String albumId = fullId.replace("favorites_album_", "");

            // 提取 Title
            String title = "";
            Element titleElement = albumDiv.selectFirst(".title-truncate");

            if (titleElement != null) {
                title = titleElement.text().trim();
            }
            albumList.add(new JmAlbumMeta(albumId, title, null, null));
        }

        return albumList;
    }

    /**
     * 解析用户本子浏览历史页面。
     *
     * @param html 完整的HTML页面内容。
     * @return 一个 JmAlbumMeta 列表。
     */
    public static List<JmAlbumMeta> parseWatchHistory(String html) {
        Element form = parseBusinessPage(html).selectFirst("form#watch_form");
        if (form == null) {
            throw new ParseResponseException("缺少观看历史表单");
        }
        List<JmAlbumMeta> albumList = new ArrayList<>();
        Elements albumDivs = form.select("div[id^=watchlist_album_]");
        for (Element albumDiv : albumDivs) {
            String albumId = albumDiv.id().replace("watchlist_album_", "");
            String title = "";
            Element titleElement = albumDiv.selectFirst(".image-item-text");
            if (titleElement != null) {
                title = titleElement.text().trim();
            }
            albumList.add(new JmAlbumMeta(albumId, title, null, null));
        }
        return albumList;
    }

    /**
     * 收藏夹链接可同时包含页码和文件夹 ID，未指定文件夹时表示全部。
     */
    private static int parseFavoriteFolderId(Element activeFolder) {
        Element link = activeFolder.closest("a[href]");
        if (link == null) {
            return 0;
        }
        // 使用固定基址解析相对链接，仅取查询参数。
        HttpUrl url = HttpUrl.get("https://localhost/").resolve(link.attr("href"));
        if (url == null) {
            throw new ParseResponseException("收藏夹链接无效");
        }
        String folder = url.queryParameter("folder");
        return StringUtils.isEmpty(folder) ? 0 : ParseHelper.parseRequiredInt(folder, "收藏夹 ID 无效");
    }

    /**
     * 解析 /ajax/album_pagination 返回的评论分页响应。
     *
     * @param responseHtml AJAX 响应体
     * @param albumId      本子 ID
     * @return 评论列表
     */
    public static JmCommentList parseAlbumCommentsAjax(String responseHtml, String albumId) {
        return parseAlbumCommentsAjax(responseHtml, albumId, "");
    }

    /**
     * 使用实际响应地址解析相对头像链接；独立解析 HTML 时可从绝对用户链接取得站点。
     */
    public static JmCommentList parseAlbumCommentsAjax(String responseHtml, String albumId, String responseUrl) {
        Document doc = parseBusinessPage(responseHtml);
        if (!responseUrl.isEmpty()) {
            doc.setBaseUri(responseUrl);
        } else {
            Element user = doc.selectFirst("a[href^=https://][href*=/user/]");
            if (user != null) {
                doc.setBaseUri(user.attr("href"));
            }
        }
        List<JmComment> comments = parseTimelineComments(doc, new CommentTarget(albumId, "", "", ""));
        return new JmCommentList(comments.size(), comments);
    }

    /**
     * 详情页中的评论属于指定的小说、章节或博客。重定向后仍需核对页面中的实体 ID。
     */
    public static JmCommentList parsePageComments(String html, ForumQuery query, String responseUrl) {
        Document doc = parseBusinessPage(html);
        doc.setBaseUri(responseUrl);
        String id = query.getEntityId();
        boolean blog = "bid".equals(query.getIdParam());
        String chapterId = StringUtils.defaultString(query.getChapterId());
        if (blog) {
            if (!id.equals(ParseHelper.selectFirstAttrOrEmpty(doc, "#blog_id", "value"))) {
                throw new ParseResponseException("博客评论页与请求的博客 ID 不符");
            }
        } else {
            requireNovelPage(doc, id, chapterId);
        }
        Element root = doc.getElementById((blog ? "blog_comments_" : "novel_comments_") + id);
        if (root == null) {
            throw new ParseResponseException("详情页缺少对应的评论区");
        }

        String count = ParseHelper.selectFirstTextOrEmpty(doc, blog ? "#total_video_comments" : "#total_novel_comments");
        if (count.isEmpty()) {
            count = ParseHelper.selectFirstTextOrEmpty(doc, "#total_comments");
        }
        // 无评论的章节只显示提示框，没有总数标签。
        if (count.isEmpty() && root.selectFirst(".well.well-sm") != null && root.selectFirst(".timeline[data-cid]") == null) {
            return new JmCommentList(0, List.of());
        }
        int total = ParseHelper.parseRequiredInt(count, "详情页评论总数缺失或无效");
        if (total < 0) {
            throw new ParseResponseException("详情页评论总数不能为负数");
        }
        // 超出范围的请求会重复返回末页。分页只统计主评论，回复不占页数。
        int pageSize = blog ? BLOG_COMMENTS_PER_PAGE : JmConstants.PAGE_SIZE_FORUM;
        if ((query.getPage() - 1L) * pageSize >= total) {
            return new JmCommentList(total, List.of());
        }
        CommentTarget target = blog ? new CommentTarget("", id, "", "") : new CommentTarget("", "", id, chapterId);
        List<JmComment> comments = parseTimelineComments(root, target);
        if (comments.isEmpty()) {
            throw new ParseResponseException("详情页缺少当前页评论");
        }
        return new JmCommentList(total, comments);
    }

    /**
     * 核对请求中的小说和章节 ID。仅按章节查询时，从页面读取所属小说 ID。
     */
    private static String requireNovelPage(Document doc, String novelId, String chapterId) {
        String id = ParseHelper.selectFirstAttrOrEmpty(doc, "input#novel_id", "value");
        if (!StringUtils.isNumeric(id) || (novelId != null && !novelId.equals(id))
                || !chapterId.equals(ParseHelper.selectFirstAttrOrEmpty(doc, "input#nc_id", "value"))) {
            throw new ParseResponseException("小说或章节 ID 与请求不符");
        }
        return id;
    }

    /**
     * 网页可能直接返回新评论 ID，也可能只返回新评论的 HTML 片段。父评论 ID 不代表本次回复。
     */
    public static String parseSubmittedCommentId(String cid, String code, String parentId) {
        if (StringUtils.isNumeric(cid) && !"0".equals(cid) && !cid.equals(parentId)) {
            return cid;
        }
        String id = ParseHelper.selectFirstAttrOrEmpty(Jsoup.parseBodyFragment(code), ".timeline[data-cid]", "data-cid")
                .replace("{", "").replace("}", "").trim();
        return StringUtils.isNumeric(id) && !"0".equals(id) && !id.equals(parentId) ? id : "";
    }

    /**
     * 同一评论区内的主评论与回复共享所属作品和章节。
     */
    private record CommentTarget(String albumId, String blogId, String novelId, String chapterId) {
    }

    private static List<JmComment> parseTimelineComments(Element root, CommentTarget target) {
        Elements timelines = root.select(".timeline-panel > .panel-body > .timeline[data-cid]");
        if (timelines.isEmpty()) {
            timelines = root.select(".timeline[data-cid]:not(.other-timelines .timeline)");
        }
        List<JmComment> comments = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Element timeline : timelines) {
            String commentId = timeline.attr("data-cid").trim();
            if (commentId.isEmpty() || !seen.add(commentId)) {
                continue;
            }
            comments.add(parseTimelineComment(timeline, target, ""));
        }
        return comments;
    }

    private static JmComment parseTimelineComment(Element timeline, CommentTarget target, String parentCommentId) {
        String commentId = timeline.attr("data-cid").trim()
                .replace("{", "").replace("}", "");
        Element left = timeline.selectFirst("> .timeline-left");
        Element right = timeline.selectFirst("> .timeline-right");
        Element avatar = left != null ? left.selectFirst(".timeline-avatar") : null;
        String username = "";
        if (avatar != null) {
            Element userLink = avatar.parent();
            if (userLink != null && "a".equals(userLink.tagName())) {
                String href = userLink.attr("href");
                if (href.contains("/user/")) {
                    username = href.substring(href.lastIndexOf("/user/") + "/user/".length());
                }
            }
        }
        String nickname = right != null ? ParseHelper.selectFirstTextOrNull(right, ".timeline-username") : "";
        String photo = "";
        if (avatar != null && !avatar.attr("src").isBlank()) {
            // 独立解析时若没有可用的站点地址，保留原始相对路径。
            photo = StringUtils.defaultIfEmpty(avatar.absUrl("src"), avatar.attr("src"));
        }
        String expinfo = left != null ? ParseHelper.selectFirstTextOrEmpty(left, ".timeline-user-level") : "";
        Matcher level = PATTERN_COMMENT_LEVEL.matcher(expinfo);
        Integer levelNumber = level.matches() ? ParseHelper.parseRequiredInt(level.group(1), "评论等级无效") : null;
        String postDate = right != null ? ParseHelper.selectFirstTextOrNull(right, ".timeline-date") : "";

        Element contentElement = right != null ? right.selectFirst(".timeline-content") : null;
        String content = contentElement != null ? contentElement.text().trim() : "";
        String contentHtml = contentElement != null ? contentElement.outerHtml().trim() : "";

        List<JmComment> replies = new ArrayList<>();
        for (Element reply : timeline.select(".other-timelines > .timeline[data-cid]")) {
            replies.add(parseTimelineComment(reply, target, commentId));
        }

        boolean spoiler = right != null && right.selectFirst(".disclose") != null;

        return new JmComment(
                commentId,
                "",
                username,
                nickname,
                content,
                contentHtml,
                postDate,
                photo,
                expinfo,
                new JmCommentExpInfo(expinfo, "", levelNumber, null, "", null, "", List.of()),
                target.albumId(),
                target.blogId(),
                target.novelId(),
                target.chapterId(),
                target.albumId().isEmpty() ? "" : "JM" + target.albumId(),
                0,
                "",
                "",
                parentCommentId,
                spoiler,
                replies,
                0,
                0
        );
    }

    /**
     * 从HTML中分析禁漫的公共域名。
     *
     * @param html HTML内容。
     * @return 匹配到的域名列表。
     */
    public static List<String> parseJmPubHtml(String html) {
        List<String> domainList = new ArrayList<>();
        Matcher matcher = PATTERN_HTML_JM_PUB_DOMAIN.matcher(html);
        while (matcher.find()) {
            String domain = matcher.group(0);
            boolean containsKeyword = Stream.of("jm", "comic").anyMatch(domain::contains);
            boolean containsKeyword2 = Stream.of("/").anyMatch(domain::contains);
            if (containsKeyword && !containsKeyword2) {
                domainList.add(domain);
            }
        }
        return domainList.stream().distinct().collect(Collectors.toList());
    }

    public static String parseUrlDomain(String url) {
        Matcher matcher = PATTERN_JM_DOMAIN.matcher(url);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return null;
    }

    /**
     * 任务列表每页的任务和分页栏指向的末页。
     */
    public record TaskPage(List<JmTaskItem> items, int lastPage) {
    }

    /**
     * 任务面板允许为空。表单中的类型用于识别服务端回退到其他任务类型的情况。
     */
    public static TaskPage parseTaskPage(String html, String type, int page) {
        Document doc = parseBusinessPage(html);
        Element panel = doc.selectFirst(".tasks");
        if (panel == null) {
            throw new ParseResponseException("缺少任务列表");
        }
        String actual = ParseHelper.selectFirstAttrOrEmpty(doc, "form:has(input[name=task_id]) input[name=type]", "value");
        if (StringUtils.isNotBlank(type) && !actual.isEmpty() && !type.equals(actual)) {
            throw new ParseResponseException("任务类型与请求不符");
        }
        String active = ParseHelper.selectFirstTextOrEmpty(doc, ".pagination li.active");
        if (!active.isEmpty() && ParseHelper.parseRequiredInt(active, "任务页码无效") != page) {
            throw new ParseResponseException("任务页码与请求不符");
        }
        int lastPage = parseLastPage(doc, page, "任务页码无效");
        List<JmTaskItem> tasks = new ArrayList<>();
        for (Element row : panel.select(".tasks-row")) {
            tasks.add(parseTaskItem(row, StringUtils.defaultIfBlank(actual, type)));
        }
        return new TaskPage(tasks, lastPage);
    }

    private static JmTaskItem parseTaskItem(Element row, String type) {
        Element input = row.selectFirst("input[name=pref_value]");
        String id = StringUtils.defaultIfBlank(row.attr("data-task_id"), input == null ? "" : input.val());
        if (!StringUtils.isNumeric(id) || StringUtils.isBlank(type)) {
            throw new ParseResponseException("任务缺少有效的 ID 或类型");
        }
        // 称号和勋章把展示内容放在标题栏，任务名称在右侧。金币和经验任务的布局相反。
        boolean collectible = "title".equals(type) || "badge".equals(type);
        String name = ParseHelper.selectFirstTextOrEmpty(row, collectible ? ".tasks-row-content" : ".tasks-row-title");
        if (name.isEmpty()) {
            throw new ParseResponseException("任务缺少名称");
        }
        String content = input == null ? "" : input.attr("data-title");
        if (content.isEmpty()) {
            content = "badge".equals(type) ? extractCoverUrl(row.selectFirst(".tasks-row-title img"))
                    : ParseHelper.selectFirstTextOrEmpty(row, collectible ? ".tasks-row-title" : ".tasks-row-content");
        }
        // checked 表示选中展示的称号或勋章，进度条也不代表任务的完成标记。
        boolean done = !row.hasClass("tasks-row-not-done")
                && (!row.hasAttr("data-done") || "1".equals(row.attr("data-done")));
        return new JmTaskItem(id, name, type, content, row.attr("data-coin"), "", "", "", "", "", done);
    }

    /**
     * 读取标签屏蔽表单。勾选状态属于标签，表单的锁定提示和确认按钮决定能否修改。
     */
    public static JmTagBlockStatus parseTagBlockStatus(String html) {
        Document doc = parseBusinessPage(html);
        Element panel = doc.selectFirst(".tag-block-panel");
        if (panel == null) {
            throw new ParseResponseException("缺少标签屏蔽表单");
        }
        List<JmTagBlock> tags = new ArrayList<>();
        for (Element input : panel.select("input[name='tag_block[]']")) {
            Element row = input.closest("tr");
            String tag = input.val().trim();
            String label = row == null ? "" : ParseHelper.selectFirstTextOrEmpty(row, "td");
            if (tag.isEmpty() || label.isEmpty()) {
                throw new ParseResponseException("屏蔽标签缺少名称或展示名");
            }
            tags.add(new JmTagBlock(tag, label, input.hasAttr("checked")));
        }
        if (tags.isEmpty()) {
            throw new ParseResponseException("标签屏蔽表单缺少可选标签");
        }

        // 经验进度和等级共用一个容器，只读取等级所在的直接文本。
        Element value = doc.selectFirst(".header-profile-row:has(.header-profile-row-name:matches(^等[級级]$))"
                + " .header-profile-row-value");
        int level = value == null ? 0 : ParseHelper.parseRequiredInt(value.ownText(), "用户等级无效");
        Element overlay = panel.selectFirst("#tag_block_lock_overlay");
        boolean unlocked = overlay == null || overlay.hasClass("hidden") || hasInlineStyle(overlay, "display", "none");
        boolean editable = unlocked && panel.selectFirst("#tag_block_confirm_btn:not([disabled])") != null
                && panel.selectFirst("input[name='tag_block[]']:not([disabled])") != null;
        String reason = unlocked ? "" : ParseHelper.selectFirstTextOrEmpty(overlay, ".tag-block-lock-text");
        // 确认弹窗的时间是本次保存后的预估值，不能当作当前冷却的截止时间。
        return new JmTagBlockStatus(editable, unlocked, level, level >= 8, reason, null, null,
                extractVarFromScript(doc, "tagBlockConfirmNextPreview"),
                ParseHelper.selectFirstTextOrEmpty(panel, "#tag_block_updated_at"), parseSavedTags(doc, tags), tags);
    }

    /**
     * 已保存的选择有独立顺序。页面未给出保存列表时，按表单顺序读取勾选项。
     */
    private static List<String> parseSavedTags(Document doc, List<JmTagBlock> tags) {
        String saved = extractVarFromScript(doc, "tagBlockSaved");
        if (saved.isEmpty()) {
            return tags.stream().filter(JmTagBlock::blocked).map(JmTagBlock::tag).toList();
        }
        try {
            List<String> names = new ArrayList<>();
            for (JsonElement item : JsonParser.parseString(saved).getAsJsonArray()) {
                if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString() || item.getAsString().isBlank()) {
                    throw new ParseResponseException("已保存的屏蔽标签名称无效");
                }
                names.add(item.getAsString());
            }
            return names;
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException("已保存的屏蔽标签列表无效", e);
        }
    }

    /**
     * 签到历史按下拉框的年份值筛选，展示文字中的“年”不属于参数。
     */
    public static List<JmDailyCheckInOption> parseDailyCheckInOptions(String html) {
        List<JmDailyCheckInOption> options = new ArrayList<>();
        for (Element option : parseBusinessPage(html).select("select#change_year option")) {
            String year = option.attr("value").trim();
            if (!year.matches("[0-9]{4}")) {
                throw new ParseResponseException("签到年份选项无效");
            }
            options.add(new JmDailyCheckInOption(year));
        }
        if (options.isEmpty()) {
            throw new ParseResponseException("签到历史缺少年份选项");
        }
        return options;
    }

    /**
     * 网页可能在年份无效时回到当前年。先核对选中项，再按展示顺序读取月份。
     */
    public static List<JmDailyCheckInMonth> parseDailyCheckInMonths(String html, String year) {
        Document doc = parseBusinessPage(html);
        String selected = ParseHelper.selectFirstAttrOrEmpty(doc, "select#change_year option[selected]", "value");
        if (!year.equals(selected)) {
            throw new ParseResponseException("签到历史选中年份与请求不符");
        }
        Element grid = doc.selectFirst(".grid-container");
        if (grid == null) {
            throw new ParseResponseException("签到历史缺少月份列表");
        }
        List<JmDailyCheckInMonth> months = new ArrayList<>();
        for (Element item : grid.select(".grid-item")) {
            String label = ParseHelper.selectFirstTextOrEmpty(item, ".month-label");
            String month = ParseHelper.extractByRegex(label, PATTERN_DAILY_MONTH, "签到月份");
            // 未全签时显示通用占位图，不能当作该月的奖励图片。
            String image = extractCoverUrl(item.selectFirst("img:not(.noSignInAll)"));
            months.add(new JmDailyCheckInMonth("", year, month, StringUtils.defaultIfBlank(image, null)));
        }
        return months;
    }

    /**
     * 从首页确认签到入口并读取活动信息。匿名用户也能查询日历，不能据此判断登录状态。
     */
    public static DailyActivity parseDailyActivity(String html) {
        Element popup = parseBusinessPage(html).selectFirst("#bouns-popup");
        if (popup == null) {
            throw new ParseResponseException("首页缺少签到活动");
        }
        if (popup.selectFirst("[onclick*=redirectToLogin]") != null) {
            throw new ResponseException("请先登录网页端");
        }

        int id = ParseHelper.parseRequiredInt(popup.attr("data-dailyid"), "签到字段无效：daily_id");
        if (id <= 0 || popup.selectFirst(".login-bouns") == null) {
            throw new ParseResponseException("缺少有效的签到活动 ID 或签到按钮");
        }
        Elements coins = popup.select(".daily-report .award b.coin");
        Elements exp = popup.select(".daily-report .award b:matchesOwn((?i)exp)");
        return new DailyActivity(
                id,
                ParseHelper.selectFirstTextOrEmpty(popup, ".modal-title"),
                extractDailyReward(coins, 0),
                extractDailyReward(exp, 0),
                extractDailyReward(coins, 1),
                extractDailyReward(exp, 1)
        );
    }

    /**
     * 两列奖励依次对应连续签到三天和七天。列数不符时无法确定归属，返回空字符串。
     */
    private static String extractDailyReward(Elements values, int index) {
        return values.size() == 2 ? values.get(index).text().replaceAll("[^0-9]", "") : "";
    }

    /**
     * 将首页活动和同一活动的日历合并为签到状态。网页未提供进度原文和补签额度。
     */
    public static JmDailyCheckInStatus parseDailyStatus(DailyActivity activity, String json) {
        JsonObject event = parseDailyResponse(json);
        DailyCalendar calendar = parseDailyCalendar(event, false);
        return new JmDailyCheckInStatus(
                activity.id(),
                activity.threeDaysCoin(),
                activity.threeDaysExp(),
                activity.sevenDaysCoin(),
                activity.sevenDaysExp(),
                activity.title(),
                extractDailyField(event, "pc_img"),
                extractDailyField(event, "mb_img"),
                "",
                calendar.toRecords()
        );
    }

    /**
     * 提交前确认今日未签。网页表单的 oldStep 填写本次签到后的阶段。
     */
    public static int parseNextDailyStep(String json) {
        return parseDailyCalendar(parseDailyResponse(json), true).oldStep() + 1;
    }

    /**
     * 查询状态和提交前共用活动与日历校验。今日已签时仍可查询日历。
     *
     * @param forSubmission 提交前遇到 {@code finished} 时立即停止，即使响应未包含日历
     * @throws ResponseException      活动查询失败或重复提交
     * @throws ParseResponseException 日历缺失、日期冲突或连续签到天数无效
     */
    private static DailyCalendar parseDailyCalendar(JsonObject event, boolean forSubmission) {
        String error = extractDailyField(event, "error");
        boolean finished = "finished".equals(error);
        if (forSubmission && finished) {
            throw new ResponseException("今日已签到");
        }
        String status = extractDailyField(event, "status");
        if ((!error.isEmpty() && !finished) || (!status.isEmpty() && !"1".equals(status))) {
            throw new ResponseException("获取签到状态失败");
        }

        JsonArray signedDays = requireDailyArray(event, "dateArray");
        JsonArray missedDays = requireDailyArray(event, "dateMiss");
        JsonArray rewardDates = requireDailyArray(event, "dateEvent");
        int oldStep = ParseHelper.parseRequiredInt(extractDailyField(event, "oldStep"), "签到字段无效：oldStep");
        if (oldStep < 0 || oldStep == Integer.MAX_VALUE) {
            throw new ParseResponseException("连续签到天数无效");
        }

        // 按日号直接索引，未出现在已签或漏签列表中的日期保留 null。
        Boolean[] signed = new Boolean[32];
        boolean[] bonus = new boolean[32];
        int lastDay = 0;
        for (JsonElement value : signedDays) {
            int day = parseDayOfMonth(value);
            signed[day] = true;
            lastDay = Math.max(lastDay, day);
        }
        for (JsonElement value : missedDays) {
            int day = parseDayOfMonth(value);
            if (Boolean.TRUE.equals(signed[day])) {
                throw new ParseResponseException("签到记录与漏签日期冲突");
            }
            signed[day] = false;
            lastDay = Math.max(lastDay, day);
        }

        // 只有奖励日包含年月，缺少奖励日时仅展示到已知的最后一天。
        YearMonth month = null;
        for (JsonElement value : rewardDates) {
            LocalDate date = parseRewardDate(value);
            YearMonth rewardMonth = YearMonth.from(date);
            if ((month != null && !month.equals(rewardMonth)) || lastDay > rewardMonth.lengthOfMonth()) {
                throw new ParseResponseException("签到日期超出活动月份");
            }
            month = rewardMonth;
            bonus[date.getDayOfMonth()] = true;
        }
        return new DailyCalendar(oldStep, month == null ? lastDay : month.lengthOfMonth(), signed, bonus);
    }

    /**
     * 已签日、漏签日和奖励日允许为空数组，缺失或类型错误时不能确认活动状态。
     */
    private static JsonArray requireDailyArray(JsonObject event, String key) {
        JsonElement value = event.get(key);
        if (value == null || !value.isJsonArray()) {
            throw new ParseResponseException("签到状态缺少日历或连续签到天数");
        }
        return value.getAsJsonArray();
    }

    /**
     * 读取已签或漏签的日号，具体月份的天数上限由奖励日确定。
     */
    private static int parseDayOfMonth(JsonElement value) {
        if (!value.isJsonPrimitive()) {
            throw new ParseResponseException("签到日号无效");
        }
        int day = ParseHelper.parseRequiredInt(value.getAsString(), "签到字段无效：日号");
        if (day < 1 || day > 31) {
            throw new ParseResponseException("签到日号无效");
        }
        return day;
    }

    /**
     * 提取奖励日的日期部分，忽略服务端附带的时间。
     */
    private static LocalDate parseRewardDate(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new ParseResponseException("奖励日格式异常");
        }
        try {
            return LocalDate.parse(value.getAsString().split(" ", 2)[0]);
        } catch (DateTimeParseException e) {
            throw new ParseResponseException("奖励日日期异常", e);
        }
    }

    /**
     * 确认签到成功后提取奖励。重复签到提示也可能以成功字样开头。
     */
    public static JmDailyCheckInResult parseDailyCheckInResult(String json) {
        JsonObject result = parseDailyResponse(json);
        String error = extractDailyField(result, "error");
        String status = extractDailyField(result, "status");
        if ("finished".equals(error)) {
            throw new ResponseException("今日已签到");
        }
        if (!error.isEmpty() || (!status.isEmpty() && !"1".equals(status))) {
            throw new ResponseException("网页签到失败");
        }

        String message = extractDailyField(result, "msg");
        String text = message.trim();
        if (text.isEmpty()) {
            throw new ParseResponseException("签到回执缺少有效消息");
        }
        if (!PATTERN_DAILY_SUCCESS.matcher(text).find() || PATTERN_DAILY_REJECTION.matcher(text).find()) {
            throw new ResponseException("无法确认网页签到成功");
        }

        Integer coin = extractRewardAmount(PATTERN_DAILY_COIN, message);
        Integer exp = extractRewardAmount(PATTERN_DAILY_EXP, message);
        return new JmDailyCheckInResult(message, coin, exp);
    }

    /**
     * 回执未提供奖励数值时返回 {@code null}，与明确奖励为零的情况区分。
     */
    private static Integer extractRewardAmount(Pattern pattern, String message) {
        Matcher matcher = pattern.matcher(message);
        return matcher.find() ? ParseHelper.parseRequiredInt(matcher.group(1), "签到字段无效：奖励") : null;
    }

    /**
     * 解析签到活动或提交回执的 JSON 对象。收到 HTML 时先识别登录页和业务错误页。
     */
    private static JsonObject parseDailyResponse(String json) {
        if (json.trim().startsWith("<")) {
            parseBusinessPage(json);
            throw new ParseResponseException("签到请求未返回 JSON");
        }
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException("签到响应格式异常", e);
        }
    }

    /**
     * 读取签到响应中的标量字段，缺失或为 JSON {@code null} 时返回空字符串。
     */
    private static String extractDailyField(JsonObject data, String key) {
        JsonElement value = data.get(key);
        if (value == null || value.isJsonNull()) {
            return "";
        }
        if (!value.isJsonPrimitive()) {
            throw new ParseResponseException("签到字段格式异常：" + key);
        }
        return value.getAsString();
    }

    /**
     * 首页弹窗提供的活动信息，供客户端查询同一活动的日历。
     */
    public record DailyActivity(
            int id,
            String title,
            String threeDaysCoin,
            String threeDaysExp,
            String sevenDaysCoin,
            String sevenDaysExp
    ) {
    }

    /**
     * 已校验的活动日历。提交只需连续签到天数，查询状态时才生成展示记录。
     */
    private record DailyCalendar(int oldStep, int lastDay, Boolean[] signed, boolean[] bonus) {

        /**
         * 从 01 日起每七天一组，最后一组可以不足七天。
         */
        private List<List<JmDailyCheckInRecordItem>> toRecords() {
            List<List<JmDailyCheckInRecordItem>> groups = new ArrayList<>();
            for (int start = 1; start <= lastDay; start += 7) {
                List<JmDailyCheckInRecordItem> week = new ArrayList<>(7);
                int end = Math.min(start + 6, lastDay);
                for (int day = start; day <= end; day++) {
                    String label = day < 10 ? "0" + day : String.valueOf(day);
                    week.add(new JmDailyCheckInRecordItem(label, signed[day], bonus[day]));
                }
                groups.add(week);
            }
            return groups;
        }
    }
}
