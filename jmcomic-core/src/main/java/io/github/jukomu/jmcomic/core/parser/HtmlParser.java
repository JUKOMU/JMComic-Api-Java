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
import java.time.YearMonth;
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
    private static final Pattern PATTERN_PHOTO_ID = Pattern.compile("/photo/(\\d+)/?");
    private static final Pattern PATTERN_SEARCH_PAGE_TOTAL = Pattern.compile("共\\s*(\\d+|\\d{1,3}(?:,\\d{3})+)\\s*部");
    private static final Pattern PATTERN_WEEK_ID = Pattern.compile("^/week/(\\d+)(?:[/?#]|$)");
    private static final Pattern PATTERN_TRACKING_TOTAL = Pattern.compile("[總总][數数]\\s*[:：]\\s*(\\d+)(?=\\s|/|$)");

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

        return new JmAlbum(
                id,
                ParseHelper.selectFirstTextOrNull(doc, "h1#book-name"),
                ParseHelper.selectFirstTextOrEmpty(doc, "h2:contains(叙述：), h2:contains(敘述：)")
                        .replace("叙述：", "").trim(),
                extractVarFromScript(doc, "scramble_id"),
                // 添加时间 (HTML 中为 "更新日期")
                extractDate(doc, "更新日期"),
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
                parsePhotoMetas(doc, id),
                "0",                  // seriesId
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

        // 优先从PC布局的 h2 标签提取
        Element h2Element = doc.selectFirst("div.col-lg-7 h2:contains(禁漫车：), div.col-lg-7 h2:contains(禁漫車：)");
        if (h2Element != null && h2Element.parent() != null) {
            Element parentDiv = h2Element.parent();
            String fullText = parentDiv.text();
            String id = fullText.replaceAll("[^0-9]", "");
            if (!id.isEmpty()) {
                return id;
            }
        }
        // 备用，从移动端布局的 span.number 提取
        Element mobileIdElement = doc.selectFirst("span.number:contains(禁漫车：), pan.number:contains(禁漫車：)");
        if (mobileIdElement != null) {
            return mobileIdElement.text().replaceAll("[^0-9]", "");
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

    private static String extractDate(Document doc, String key) {
        // 优先尝试PC端结构
        Element pcDateSpan = doc.selectFirst(String.format("div.col-lg-7 span:contains(%s)", key));
        if (pcDateSpan != null) {
            String[] parts = pcDateSpan.text().split(":");
            if (parts.length > 1) {
                return parts[1].trim();
            }
        }

        // 备用移动端结构
        Element mobileDateP = doc.selectFirst(String.format("div.hidden-lg p:contains(%s)", key));
        if (mobileDateP != null) {
            String[] parts = mobileDateP.text().split(":");
            if (parts.length > 1) {
                return parts[1].trim();
            }
        }

        // 如果找不到，返回空字符串或抛出异常
        return "";
    }

    private static int parsePageCount(Document doc) {
        // 优先移动端 .pagecount
        Element pageCountSpan = doc.selectFirst("span.pagecount");
        if (pageCountSpan != null) {
            return ParseHelper.parseIntOrDefault(pageCountSpan.text(), 0);
        }

        // 备用PC端，从文本中提取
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
        // 优先PC端结构
        if (PATTERN_HTML_ALBUM_VIEWS.matcher(doc.text()).find()) {
            return PATTERN_HTML_ALBUM_VIEWS.matcher(doc.text()).group(0);
        }
        Element pcContainer = doc.selectFirst("div.col-lg-7 span:has(span:matches(次觀看|观看次数|次观看次数|次觀看次數|觀看次數|views))");
        if (pcContainer != null) {
            // 在这个容器内，第一个 span 就是我们想要的数字
            Element valueElement = pcContainer.selectFirst("span");
            if (valueElement != null && StringUtils.isNotBlank(valueElement.text())) {
                if (PATTERN_HTML_ALBUM_VIEWS.matcher(valueElement.text()).find()) {
                    return PATTERN_HTML_ALBUM_VIEWS.matcher(valueElement.text()).group(0);
                }
            }
        }

        // 备用移动端结构
        Element mobileIconElement = doc.selectFirst("div.hidden-lg i.fa-eye");
        if (mobileIconElement != null && mobileIconElement.nextElementSibling() != null) {
            Element valueElement = mobileIconElement.nextElementSibling();
            if (valueElement != null) {
                return valueElement.text();
            }
        }

        // 如果都找不到，返回 "0"
        return "0";
    }


    private static List<String> parseTagLikeList(Element root, String type, String fieldName) {
        // 这个选择器对PC和移动端都有效
        return ParseHelper.selectAllText(root, String.format("span[data-type='%s'] a", type));
    }

    private static List<JmAlbumMeta> parseRelatedAlbums(Element root) {
        // 选择所有 "相关A漫" 列表下的卡片
        Elements items = root.select("#related_comics div.p-b-15");
        return items.stream()
                .map(item -> {
                    Element link = item.selectFirst("a");
                    Element titleElement = item.selectFirst("h3");
                    Element authorElement = item.selectFirst("div.title-truncate > a");

                    if (link == null || titleElement == null) {
                        return null;
                    }

                    String id = extractIdFromUrl(link.attr("href"));
                    String title = titleElement.text();
                    List<String> authors = (authorElement != null) ? List.of(authorElement.text()) : List.of();

                    // 提取相关作品卡片上的tags
                    List<String> tags = item.select("div.tags a.tag").stream()
                            .map(Element::text)
                            .collect(Collectors.toList());

                    return new JmAlbumMeta(id, title, authors, tags);
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    private static List<JmPhotoMeta> parsePhotoMetas(Element root, String albumId) {
        Elements items = root.select("div.episode-list-box > ul.episode-ul > li > a");
        if (items.isEmpty()) {
            // 对于单章本，创建一个虚拟的章节指向自身
            String title = ParseHelper.selectFirstTextOrNull(root, "#book-name");
            return List.of(new JmPhotoMeta(albumId, title, 1));
        }

        List<JmPhotoMeta> metas = new ArrayList<>();
        for (Element item : items) {
            String title = item.text().replaceAll("第[\\d\\s]+[话話]", "").trim();
            if (title.isEmpty()) {
                // 兼容只有序号没有标题的情况
                title = item.text().trim();
            }
            metas.add(new JmPhotoMeta(
                    item.attr("data-album"),
                    title,
                    ParseHelper.parseIntOrDefault(item.selectFirst("span").text(), metas.size() + 1)
            ));
        }
        // 章节列表可能是倒序的，需要反转
        Collections.reverse(metas);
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

    private static String extractIdFromUrl(String url) {
        // 从 "/album/12345" 或 "/photo/12345" 中提取ID
        Pattern pattern = Pattern.compile("/(?:album|photo)/(\\d+)");
        Matcher matcher = pattern.matcher(url);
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
        Document doc = Jsoup.parse(html);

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

        // 从 <meta> 和 <title> 标签中提取信息
        String title = parsePhotoTitle(doc);
        List<String> tags = parsePhotoTags(doc);

        // 从图片标签中提取图片域名和查询参数
        String imageUrlTemplate = parseImageUrlTemplate(doc, photoId);
        String queryParams = extractQueryParamsFromUrl(
                doc.selectFirst("img#album_photo_0, img[data-page='0']").attr("data-original")
        );

        List<JmImage> images = buildImageList(photoId, scrambleId, imageUrlTemplate, queryParams, pageArrJson);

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

    private static List<String> parsePhotoTags(Document doc) {
        String keywords = doc.selectFirst("meta[name=keywords]").attr("content");
        return List.of(keywords.split(","));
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

    private static String extractQueryParamsFromUrl(String url) {
        if (url == null) return null;
        int queryIndex = url.indexOf('?');
        return (queryIndex != -1) ? url.substring(queryIndex + 1) : null;
    }

    private static List<JmImage> buildImageList(String photoId, String scrambleId, String urlTemplate, String queryParams, String pageArrJson) {
        try {
            JsonArray jsonArray = JsonParser.parseString(pageArrJson).getAsJsonArray();
            List<String> filenames = new ArrayList<>();
            for (JsonElement element : jsonArray) {
                filenames.add(element.getAsString());
            }

            List<JmImage> images = new ArrayList<>();
            for (int i = 0; i < filenames.size(); i++) {
                String filename = filenames.get(i);
                images.add(new JmImage(
                        photoId,
                        scrambleId,
                        filename,
                        String.format(urlTemplate, photoId, filename),
                        queryParams,
                        i + 1
                ));
            }
            return images;
        } catch (Exception e) {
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
        if (empty && doc.selectFirst(".well-sm .text-danger:matches(^查[無无]\\s*A漫)") != null) {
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
            items.add(new JmAlbumMeta(extractCardId(card), extractCardTitle(card), authors, tags));
        }
        return items;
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

    /**
     * 优先读取延迟加载的封面地址，保留相对路径和查询参数。无封面时返回空字符串。
     */
    private static String extractCardCover(Element card) {
        Element image = card.selectFirst("a[href*=/album/] img");
        if (image == null) {
            return "";
        }
        String original = image.attr("data-original");
        if (!original.isEmpty()) {
            return original;
        }
        return StringUtils.defaultIfEmpty(image.attr("data-src"), image.attr("src"));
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
            String category = ParseHelper.selectFirstTextOrEmpty(card, ".label-category");
            items.add(new JmAlbumMeta(
                    extractCardId(card),
                    extractCardTitle(card),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    "",
                    extractCardCover(card),
                    category.isEmpty() ? null : new JmCategoryMeta("", category),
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
                    String albumId = extractIdFromUrl(link.attr("href"));
                    Element img = link.selectFirst("img");
                    String albumTitle = img != null ? img.attr("title") : "";
                    String cover = "";
                    if (img != null) {
                        String dataSrc = img.attr("data-src");
                        cover = dataSrc.isEmpty() ? img.attr("src") : dataSrc;
                    }
                    List<String> authors = ParseHelper.selectAllText(container, "div.title-truncate-index.hidden-xs a");
                    Map<String, Object> card = new HashMap<>();
                    card.put("id", albumId);
                    card.put("title", albumTitle);
                    card.put("cover", cover);
                    card.put("authors", authors);
                    content.add(card);
                }
            }
            result.add(new JmPromoteCategory("", title, "", "", filterVal, content));
        }
        return result;
    }

    /**
     * 只读取当前用户资料表单中模型所需的字段，忽略同页登录弹窗和密码控件。
     */
    public static JmUserProfile parseUserProfile(String html) {
        Element form = parseBusinessPage(html).selectFirst("form#user_profile_form");
        if (form == null) {
            throw new ParseResponseException("缺少用户资料表单");
        }
        String username = ParseHelper.selectFirstAttrOrEmpty(form, "input[name=username]", "value");
        if (StringUtils.isBlank(username)) {
            throw new ParseResponseException("缺少用户资料表单或用户名");
        }

        return new JmUserProfile(
                username,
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
        Document doc = Jsoup.parse(html);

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

        // 解析当前页的收藏内容
        List<JmAlbumMeta> content = parseFavoriteCard(doc);

        // 解析当前所在收藏夹的名称和ID
        String[] nameAndId = parseFavoriteFolderNameAndId(doc);

        return new JmFavoritePage(nameAndId[0], Integer.parseInt(nameAndId[1]), currentPage, totalItems, totalPages, content, folderList);
    }

    private static int parseFavoriteTotalItems(Document doc) {
        Element totalElement = doc.selectFirst("div.container " +
                "> div.row " +
                "> div.col-md-6 " +
                "> div.panel " +
                "> div.panel-heading " +
                "> div.pull-left").nextElementSibling();
        if (totalElement != null) {
            Matcher matcher = Pattern.compile(":\\s*(\\d+)/").matcher(totalElement.text().replaceAll("\\s", ""));
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        }
        return 0;
    }

    private static List<JmAlbumMeta> parseFavoriteCard(Document doc) {
        Element panelBodyElement = doc.selectFirst("div.container " +
                "> div.row " +
                "> div.col-md-6 " +
                "> div.panel " +
                "> div.panel-body ");

        List<JmAlbumMeta> albumList = new ArrayList<>();

        Elements albumDivs = panelBodyElement.select("div[id^=favorites_album_]");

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
        Document doc = Jsoup.parse(html);
        List<JmAlbumMeta> albumList = new ArrayList<>();
        Elements albumDivs = doc.select("form#watch_form div[id^=watchlist_album_]");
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

    private static String[] parseFavoriteFolderNameAndId(Document doc) {
        Element activeLi = doc.selectFirst("div#folder_list li.active");
        String name = activeLi.text().trim();
        Element parentA = activeLi.parent();
        String id;
        if (parentA != null && parentA.tagName().equals("a")) {
            String href = parentA.attr("href");
            if (href != null && href.contains("folder=")) {
                try {
                    id = href.split("folder=")[1];
                } catch (ArrayIndexOutOfBoundsException e) {
                    // 异常处理：防止 URL 是 "...?folder=" 这种没有值的情况
                    id = "0";
                }
            } else {
                id = "0";
            }
        } else {
            id = "0";
        }
        return new String[]{name, id};
    }

    /**
     * 解析 /ajax/album_pagination 返回的评论分页响应。
     *
     * @param responseHtml AJAX 响应体
     * @param albumId      本子 ID
     * @return 评论列表
     */
    public static JmCommentList parseAlbumCommentsAjax(String responseHtml, String albumId) {
        Document doc = Jsoup.parse(responseHtml);
        String domain = extractDomain(doc);
        List<JmComment> comments = parseTimelineComments(doc, albumId, domain);
        return new JmCommentList(comments.size(), comments);
    }

    private static String extractDomain(Document doc) {
        Element userLink = doc.selectFirst("a[href^=https://][href*=/user/]");
        if (userLink != null) {
            String href = userLink.attr("href");
            int pathStart = href.indexOf("/", "https://".length());
            return pathStart > 0 ? href.substring(0, pathStart) : href;
        }
        return "";
    }

    private static List<JmComment> parseTimelineComments(Document doc, String albumId, String domain) {
        Elements timelines = doc.select(".timeline-panel > .panel-body > .timeline[data-cid]");
        if (timelines.isEmpty()) {
            timelines = doc.select("body > .timeline[data-cid], body > div > .timeline[data-cid], .timeline[data-cid]:not(.other-timelines .timeline)");
        }
        List<JmComment> comments = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Element timeline : timelines) {
            String commentId = timeline.attr("data-cid").trim();
            if (commentId.isEmpty() || !seen.add(commentId)) {
                continue;
            }
            comments.add(parseTimelineComment(timeline, albumId, "", domain));
        }
        return comments;
    }

    private static JmComment parseTimelineComment(Element timeline, String albumId, String parentCommentId, String domain) {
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
        if (avatar != null) {
            String src = avatar.attr("src");
            if (StringUtils.isNotBlank(src) && StringUtils.isNotBlank(domain)) {
                photo = domain + src;
            }
        }
        String expinfo = left != null ? ParseHelper.selectFirstTextOrNull(left, ".timeline-user-level") : "";
        String postDate = right != null ? ParseHelper.selectFirstTextOrNull(right, ".timeline-date") : "";

        Element contentElement = right != null ? right.selectFirst(".timeline-content") : null;
        String content = contentElement != null ? contentElement.text().trim() : "";
        String contentHtml = contentElement != null ? contentElement.outerHtml().trim() : "";

        List<JmComment> replies = new ArrayList<>();
        for (Element reply : timeline.select(".other-timelines > .timeline[data-cid]")) {
            replies.add(parseTimelineComment(reply, albumId, commentId, domain));
        }

        String photoId = "";
        Element photoLink = right != null ? right.selectFirst(".timeline-ft a[href*=/photo/]") : null;
        if (photoLink != null) {
            Matcher matcher = PATTERN_PHOTO_ID.matcher(photoLink.attr("href"));
            if (matcher.find()) {
                photoId = matcher.group(1);
            }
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
                JmCommentExpInfo.empty(expinfo),
                albumId,
                "",
                "",
                photoId,
                "JM" + albumId,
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
