package io.github.jukomu.jmcomic.core.parser;

import com.google.gson.*;
import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.util.JsonUtils;
import okhttp3.HttpUrl;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Entities;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author JUKOMU
 * @Description: 内部工具类，负责将JMComic移动端API的JSON响应解析为Java数据模型
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class ApiParser {

    private static final Random RANDOM = new Random();
    private static final Pattern DAILY_REWARD = Pattern.compile("Jcoin:\\s*(\\d+)\\s+EXP:\\s*(\\d+)");

    private ApiParser() {
    }

    /**
     * 解析本子详情页 (Album Page) 的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmAlbum 对象
     */
    public static JmAlbum parseAlbum(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            // API返回的 "author" 字段实际是作者列表
            String albumId = "";
            if (jsonObject.has("id") && !jsonObject.get("id").isJsonNull()) {
                albumId = StringUtils.defaultIfBlank(jsonObject.get("id").getAsString(), "");
            }

            String name = "";
            if (jsonObject.has("name") && !jsonObject.get("name").isJsonNull()) {
                name = StringUtils.defaultIfBlank(jsonObject.get("name").getAsString(), "");
            }

            String addTime = "";
            if (jsonObject.has("addtime") && !jsonObject.get("addtime").isJsonNull()) {
                addTime = StringUtils.defaultIfBlank(jsonObject.get("addtime").getAsString(), "");
            }

            int pageCount = 0;
            if (jsonObject.has("total_photos") && !jsonObject.get("total_photos").isJsonNull()) {
                pageCount = jsonObject.get("total_photos").getAsInt();
            }

            String description = "";
            if (jsonObject.has("description") && !jsonObject.get("description").isJsonNull()) {
                description = StringUtils.defaultIfBlank(jsonObject.get("description").getAsString(), "");
            }

            String likes = "0";
            if (jsonObject.has("likes") && !jsonObject.get("likes").isJsonNull()) {
                likes = StringUtils.defaultIfBlank(jsonObject.get("likes").getAsString(), "0");
            }

            String totalViews = "0";
            if (jsonObject.has("total_views") && !jsonObject.get("total_views").isJsonNull()) {
                totalViews = StringUtils.defaultIfBlank(jsonObject.get("total_views").getAsString(), "0");
            }

            int commentTotal = 0;
            if (jsonObject.has("comment_total") && !jsonObject.get("comment_total").isJsonNull()) {
                commentTotal = jsonObject.get("comment_total").getAsInt();
            }

            List<String> authors = new ArrayList<>();
            if (jsonObject.has("author") && jsonObject.get("author").isJsonArray()) {
                for (JsonElement element : jsonObject.getAsJsonArray("author")) {
                    authors.add(element.getAsString());
                }
            }

            List<String> works = new ArrayList<>();
            if (jsonObject.has("works") && jsonObject.get("works").isJsonArray()) {
                for (JsonElement element : jsonObject.getAsJsonArray("works")) {
                    works.add(element.getAsString());
                }
            }

            List<String> actors = new ArrayList<>();
            if (jsonObject.has("actors") && jsonObject.get("actors").isJsonArray()) {
                for (JsonElement element : jsonObject.getAsJsonArray("actors")) {
                    actors.add(element.getAsString());
                }
            }

            List<String> tags = new ArrayList<>();
            if (jsonObject.has("tags") && jsonObject.get("tags").isJsonArray()) {
                for (JsonElement element : jsonObject.getAsJsonArray("tags")) {
                    tags.add(element.getAsString());
                }
            }

            JsonArray relatedListArray = jsonObject.has("related_list") && jsonObject.get("related_list").isJsonArray()
                    ? jsonObject.getAsJsonArray("related_list")
                    : new JsonArray();
            List<JmAlbumMeta> relatedAlbums = parseAlbumMetaList(relatedListArray);

            JsonArray seriesArray = jsonObject.has("series") && jsonObject.get("series").isJsonArray()
                    ? jsonObject.getAsJsonArray("series")
                    : new JsonArray();
            List<JmPhotoMeta> photoMetas = parsePhotoMetas(seriesArray, albumId, name);

            // series_id: "0" 表示单行本，非 "0" 表示多章节本子
            String seriesId = StringUtils.defaultIfBlank(getString(jsonObject, "series_id"), "0");

            // is_favorite: 当前用户是否已收藏
            boolean isFavorite = jsonObject.has("is_favorite")
                    && !jsonObject.get("is_favorite").isJsonNull()
                    && jsonObject.get("is_favorite").getAsBoolean();

            // liked: 当前用户是否已点赞
            boolean liked = jsonObject.has("liked")
                    && !jsonObject.get("liked").isJsonNull()
                    && jsonObject.get("liked").getAsBoolean();

            // is_aids: 是否为成人内容标识
            boolean isAids = jsonObject.has("is_aids")
                    && !jsonObject.get("is_aids").isJsonNull()
                    && jsonObject.get("is_aids").getAsBoolean();

            // price: 价格，通常为空字符串
            String price = StringUtils.defaultIfBlank(getString(jsonObject, "price"), "");

            // purchased: 是否已购买，通常为空字符串
            String purchased = StringUtils.defaultIfBlank(getString(jsonObject, "purchased"), "");

            String image = StringUtils.defaultIfBlank(getString(jsonObject, "image"), "");

            return new JmAlbum(
                    albumId,
                    name,
                    description,
                    "0", // API Album 响应中没有 scramble_id，使用默认值
                    addTime,
                    pageCount,
                    likes,
                    totalViews,
                    commentTotal,
                    image,
                    parseCategoryMeta(jsonObject, "category"),
                    parseCategoryMeta(jsonObject, "category_sub"),
                    authors,
                    works,
                    actors,
                    tags,
                    relatedAlbums,
                    photoMetas,
                    seriesId,
                    "", // real_link 似乎总是为空
                    isFavorite,
                    liked,
                    isAids,
                    Collections.emptyList(), // images — 仅 getComicRead 填充
                    price,
                    purchased
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse album API JSON", e);
        }
    }

    /**
     * 解析漫画阅读页 (Comic Read Page) 的 API JSON 响应。
     * 从 /comic_read 端点获取数据，包含图片列表和 scramble_id。
     *
     * @param json API 返回的 JSON 字符串
     * @return 一个 JmAlbum 对象，已填充 images 和 scrambleId
     */
    public static JmAlbum parseComicRead(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String albumId = StringUtils.defaultIfBlank(getString(jsonObject, "id"), "");
            String name = StringUtils.defaultIfBlank(getString(jsonObject, "name"), "");

            // addtime: Unix 时间戳字符串
            String addTime = StringUtils.defaultIfBlank(getString(jsonObject, "addtime"), "");

            // series_id: "0" 表示单行本
            String seriesId = StringUtils.defaultIfBlank(getString(jsonObject, "series_id"), "0");

            // scramble_id: 图片解密的 scramble ID
            String scrambleId = getString(jsonObject, "scramble_id");
            if (scrambleId == null || scrambleId.isBlank()) {
                scrambleId = String.valueOf(JmConstants.SCRAMBLE_220980);
            }

            // total_page: 该阅读页的总页数
            int pageCount = 0;
            if (jsonObject.has("total_page") && !jsonObject.get("total_page").isJsonNull()) {
                pageCount = jsonObject.get("total_page").getAsInt();
            }

            // is_favorite
            boolean isFavorite = jsonObject.has("is_favorite")
                    && !jsonObject.get("is_favorite").isJsonNull()
                    && jsonObject.get("is_favorite").getAsBoolean();

            // liked
            boolean liked = jsonObject.has("liked")
                    && !jsonObject.get("liked").isJsonNull()
                    && jsonObject.get("liked").getAsBoolean();

            // 解析 images 数组 → List<JmImage>
            JsonArray imagesArray = jsonObject.has("images") && jsonObject.get("images").isJsonArray()
                    ? jsonObject.getAsJsonArray("images")
                    : new JsonArray();
            String imageDomain = JmConstants.DEFAULT_IMAGE_DOMAINS.get(
                    RANDOM.nextInt(JmConstants.DEFAULT_IMAGE_DOMAINS.size()));
            List<JmImage> images = buildImageList(albumId, scrambleId, imageDomain, imagesArray);

            // 构建 photoMetas: comic_read 的 series 数组格式与 album 相同
            List<JmPhotoMeta> photoMetas;
            if (jsonObject.has("series") && jsonObject.get("series").isJsonArray()) {
                JsonArray seriesArray = jsonObject.getAsJsonArray("series");
                if (!seriesArray.isEmpty()) {
                    photoMetas = parsePhotoMetas(seriesArray, albumId, name);
                } else {
                    photoMetas = List.of(new JmPhotoMeta(albumId, name, 1));
                }
            } else {
                photoMetas = List.of(new JmPhotoMeta(albumId, name, 1));
            }

            return new JmAlbum(
                    albumId,
                    name,
                    "",              // description — comic_read 不提供
                    scrambleId,
                    addTime,
                    pageCount,
                    "0",             // likes — comic_read 不提供
                    "0",             // views — comic_read 不提供
                    0,               // commentCount — comic_read 不提供
                    "",              // image — comic_read 不提供
                    null,            // category — comic_read 不提供
                    null,            // subCategory — comic_read 不提供
                    Collections.emptyList(), // authors — comic_read 返回格式不同
                    Collections.emptyList(), // works
                    Collections.emptyList(), // actors
                    Collections.emptyList(), // tags — 格式不同
                    Collections.emptyList(), // relatedAlbums
                    photoMetas,
                    seriesId,
                    "",
                    isFavorite,
                    liked,
                    false,           // isAids — comic_read 不提供
                    images,
                    "",              // price — comic_read 不提供
                    ""               // purchased — comic_read 不提供
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse comic_read API JSON", e);
        }
    }

    /**
     * 从一个包含章节摘要信息的JSON数组节点中解析出 List<JmPhotoMeta>
     *
     * @param seriesArray 章节摘要信息数组
     * @param albumId     章节所属本子id
     * @param albumName   章节所属本子名字
     */
    private static List<JmPhotoMeta> parsePhotoMetas(JsonArray seriesArray, String albumId, String albumName) {
        if (seriesArray == null || seriesArray.isEmpty()) {
            // 单章本, series 列表为空
            return List.of(new JmPhotoMeta(albumId, albumName, 1));
        }

        List<JmPhotoMeta> photoMetas = new ArrayList<>();
        for (JsonElement item : seriesArray) {
            JsonObject node = item.getAsJsonObject();

            String id = "";
            if (node.has("id") && !node.get("id").isJsonNull()) {
                id = node.get("id").getAsString();
            }

            String name = "";
            if (node.has("name") && !node.get("name").isJsonNull()) {
                name = node.get("name").getAsString();
            }

            int sort = 0;
            if (node.has("sort") && !node.get("sort").isJsonNull()) {
                sort = node.get("sort").getAsInt();
            }

            photoMetas.add(new JmPhotoMeta(
                    StringUtils.defaultIfBlank(id, ""),
                    StringUtils.defaultIfBlank(name, ""),
                    sort
            ));
        }
        return photoMetas;
    }

    /**
     * 解析章节scramble_id
     *
     * @param html 章节的scramble id网页文本
     * @return 图片解密的scramble id
     */
    public static String parsePhotoScrambleId(String html) {
        Matcher matcher = Pattern.compile("var scramble_id = (\\d+);").matcher(html);
        if (matcher.find()) {
            return matcher.group(1);
        }
        // 网页结构变化导致无法解析
        // throw new ParseResponseException("Failed to parse scramble_id");
        // 返回兜底值
        return String.valueOf(JmConstants.SCRAMBLE_220980);
    }

    /**
     * 解析章节详情页 (Photo Page) 的API JSON响应
     *
     * @param json       API返回的JSON字符串
     * @param scrambleId 从另一个接口获取到的 scrambleId，需要在此处传入
     * @return 一个 JmPhoto 对象
     */
    public static JmPhoto parsePhoto(String json, String scrambleId) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String photoId = "";
            if (jsonObject.has("id") && !jsonObject.get("id").isJsonNull()) {
                photoId = StringUtils.defaultIfBlank(jsonObject.get("id").getAsString(), "");
            }

            String name = "";
            if (jsonObject.has("name") && !jsonObject.get("name").isJsonNull()) {
                name = StringUtils.defaultIfBlank(jsonObject.get("name").getAsString(), "");
            }

            String seriesId = "";
            if (jsonObject.has("series_id") && !jsonObject.get("series_id").isJsonNull()) {
                seriesId = StringUtils.defaultIfBlank(jsonObject.get("series_id").getAsString(), "");
            }

            JsonArray series = jsonObject.has("series") && jsonObject.get("series").isJsonArray()
                    ? jsonObject.getAsJsonArray("series")
                    : null;
            boolean isSingleAlbum = false;
            if (series == null || series.isEmpty() || series.size() == 1) {
                // 该章节就是一个本子
                if (!photoId.equals(seriesId)) {
                    seriesId = photoId;
                    isSingleAlbum = true;
                }
            }

            // API 返回的 tags 是一个空格分隔的字符串
            String tagsString = null;
            if (jsonObject.has("tags") && !jsonObject.get("tags").isJsonNull()) {
                tagsString = jsonObject.get("tags").getAsString();
            }
            List<String> tags = StringUtils.isBlank(tagsString)
                    ? Collections.emptyList()
                    : List.of(tagsString.trim().split("\\s+"));

            JsonArray imagesArray = jsonObject.has("images") && jsonObject.get("images").isJsonArray()
                    ? jsonObject.getAsJsonArray("images")
                    : new JsonArray();

            List<JmImage> images = buildImageList(
                    photoId,
                    scrambleId,
                    // 从默认域名列表中随机选择一个
                    JmConstants.DEFAULT_IMAGE_DOMAINS.get(RANDOM.nextInt(JmConstants.DEFAULT_IMAGE_DOMAINS.size())),
                    imagesArray
            );

            return new JmPhoto(
                    photoId,
                    name,
                    seriesId,
                    scrambleId,
                    parsePhotoSortOrder(series, photoId),
                    "", // API photo 响应中没有 author
                    tags,
                    images,
                    isSingleAlbum
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse photo API JSON", e);
        }
    }

    /**
     * 解析章节在本子内的排序
     *
     * @param seriesArray    序号和章节id组成的数组
     * @param currentPhotoId 章节id
     * @return 章节在本子内的序号
     */
    private static int parsePhotoSortOrder(JsonArray seriesArray, String currentPhotoId) {
        if (seriesArray == null || seriesArray.isEmpty()) {
            return 1; // 默认值为1
        }

        for (JsonElement item : seriesArray) {
            JsonObject node = item.getAsJsonObject();

            // 找到匹配的节点
            if (node.has("id") && !node.get("id").isJsonNull() && Objects.equals(node.get("id").getAsString(), currentPhotoId)) {
                // 获取 sort 值，如果不存在则返回 1
                if (node.has("sort") && !node.get("sort").isJsonNull()) {
                    return node.get("sort").getAsInt();
                }
                return 1;
            }
        }

        // 如果循环结束了还没找到，说明没有匹配的节点，返回默认值 1
        return 1;
    }

    /**
     * 构建图片信息列表
     *
     * @param photoId     章节id
     * @param scrambleId  图片解密的scramble id
     * @param imageDomain 图片域名
     * @param imagesArray 图片文件名数组
     * @return 图片信息列表
     */
    private static List<JmImage> buildImageList(String photoId, String scrambleId, String imageDomain, JsonArray imagesArray) {
        if (imagesArray == null || imagesArray.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmImage> images = new ArrayList<>();
        int sortOrder = 1;
        for (JsonElement item : imagesArray) {
            String filename;
            if (item.isJsonPrimitive()) {
                filename = item.getAsString();
            } else if (item.isJsonObject()
                    && item.getAsJsonObject().has("image")
                    && !item.getAsJsonObject().get("image").isJsonNull()) {
                filename = item.getAsJsonObject().get("image").getAsString();
            } else {
                throw new ParseResponseException("Unsupported image element format in images array: " + item);
            }
            // 若为完整链接则提取文件名
            String[] parts = filename.split("/photos/" + photoId + "/", 2);
            filename = parts.length > 1 ? parts[1] : filename;
            // 提取查询参数
            String queryParams = null;
            int queryIndex = filename.indexOf('?');
            if (queryIndex >= 0) {
                queryParams = filename.substring(queryIndex + 1);
                filename = filename.substring(0, queryIndex);
            }
            String url = String.format("%s%s/media/photos/%s/%s", JmConstants.PROTOCOL_HTTPS, imageDomain, photoId, filename);
            images.add(new JmImage(
                    photoId,
                    scrambleId,
                    filename,
                    url,
                    queryParams, // API的图片URL通常没有查询参数
                    sortOrder++
            ));
        }
        return images;
    }

    /**
     * 解析搜索或分类列表页 (Search/Category Page) 的API JSON响应。
     *
     * @param jsonStr     API返回的JSON字符串。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parseSearchPage(String jsonStr, int currentPage) {
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonStr).getAsJsonObject();

            // 检测 API 返回的错误响应（如 {"error": "参数错误"}）
            if (jsonObject.has("error") && !jsonObject.get("error").isJsonNull()) {
                String errorMsg = jsonObject.get("error").getAsString();
                throw new ParseResponseException("API returned error: " + errorMsg);
            }

            // API响应可能直接重定向到一个album，此时content为空
            String redirectAid = null;
            if (jsonObject.has("redirect_aid") && !jsonObject.get("redirect_aid").isJsonNull()) {
                redirectAid = jsonObject.get("redirect_aid").getAsString();
            }

            if (redirectAid != null && !redirectAid.isEmpty()) {
                // 这是一个特殊情况，表示搜索结果只有一个且直接匹配了ID。
                // 我们在这里无法获取完整的 Album 信息，所以返回一个只包含ID的列表，
                // 上层 Client 逻辑需要捕获这种情况并调用 getAlbum。
                JmAlbumMeta meta = new JmAlbumMeta(redirectAid, "", Collections.emptyList(), Collections.emptyList());
                return new JmSearchPage(1, 1, 1, List.of(meta));
            }

            int totalItems = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                totalItems = jsonObject.get("total").getAsInt();
            }

            int totalPages = (totalItems == 0)
                    ? 0
                    : (int) Math.ceil((double) totalItems / JmConstants.PAGE_SIZE_SEARCH);

            JsonArray contentArray = jsonObject.has("content") && jsonObject.get("content").isJsonArray()
                    ? jsonObject.getAsJsonArray("content")
                    : new JsonArray();
            List<JmAlbumMeta> content = parseAlbumMetaList(contentArray);

            return new JmSearchPage(currentPage, totalItems, totalPages, content);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse search API JSON", e);
        }
    }

    /**
     * 解析移动端连载列表，按服务端返回的总条数计算总页数。
     * 空数组和明确的无资料提示表示空页，其他业务错误和异常结构均视为解析失败。
     *
     * @param jsonStr     连载列表的 JSON 数据
     * @param currentPage 从 1 开始的请求页码
     * @return 保留请求页码的连载列表
     * @throws ParseResponseException 接口返回其他错误或列表数据格式异常
     */
    public static JmSearchPage parseSerializationPage(String jsonStr, int currentPage) {
        try {
            JsonElement root = JsonParser.parseString(jsonStr);
            if (root.isJsonArray() && root.getAsJsonArray().isEmpty()) {
                return new JmSearchPage(currentPage, 0, 0, Collections.emptyList());
            }
            JsonObject data = root.getAsJsonObject();
            JsonElement error = data.get("error");
            if (error != null && !error.isJsonNull()) {
                String message = error.getAsJsonPrimitive().getAsString();
                if ("沒有資料".equals(message) || "没有资料".equals(message)) {
                    return new JmSearchPage(currentPage, 0, 0, Collections.emptyList());
                }
                throw new ParseResponseException("API returned error: " + message);
            }

            JsonElement list = data.get("list");
            JsonElement total = data.get("total");
            if (list == null || !list.isJsonArray() || total == null || !total.isJsonPrimitive()) {
                throw new ParseResponseException("Invalid serialization list or total");
            }
            int totalItems = Integer.parseInt(total.getAsString());
            if (totalItems < 0) {
                throw new ParseResponseException("Invalid serialization total: " + totalItems);
            }
            int totalPages = (int) Math.ceil((double) totalItems / JmConstants.PAGE_SIZE_SERIALIZATION);
            return new JmSearchPage(currentPage, totalItems, totalPages, parseAlbumMetaList(list.getAsJsonArray()));
        } catch (JsonParseException | IllegalStateException | NumberFormatException
                 | ClassCastException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse serialization API JSON", e);
        }
    }

    /**
     * 解析最新上架的API JSON响应。
     * 这些 API 返回的是裸 JSON 数组 [{...}, {...}]，而非包装对象。
     *
     * @param jsonStr     API返回的JSON字符串（裸数组）。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parseLatestList(String jsonStr, int currentPage) {
        try {
            JsonArray array = JsonParser.parseString(jsonStr).getAsJsonArray();
            List<JmAlbumMeta> list = parseAlbumMetaList(array);
            int totalItems = list.size();
            int totalPages = totalItems == 0
                    ? 0
                    : (int) Math.ceil((double) totalItems / JmConstants.PAGE_SIZE_SEARCH);
            // 当返回数据量等于页大小时，至少多给一页，让调用方知道可能还有更多
            if (totalItems >= JmConstants.PAGE_SIZE_SEARCH) {
                totalPages = Math.max(totalPages, currentPage + 1);
            }
            return new JmSearchPage(currentPage, totalItems, totalPages, list);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse latest list API JSON", e);
        }
    }

    /**
     * 解析观看历史 (Watch History) 的API JSON响应。
     * <p>
     * 该接口返回的数据结构为 {@code {"list": [...], "total": N}}，
     * 每条记录与 JmAlbumMeta 结构一致。
     *
     * @param jsonStr API 返回的 JSON 字符串
     * @return 观看历史列表（List of JmAlbumMeta）
     */
    public static List<JmAlbumMeta> parseHistoryList(String jsonStr) {
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonStr).getAsJsonObject();

            if (jsonObject.has("error") && !jsonObject.get("error").isJsonNull()) {
                String errorMsg = jsonObject.get("error").getAsString();
                throw new ParseResponseException("API returned error: " + errorMsg);
            }

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            return parseAlbumMetaList(listArray);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse history API JSON", e);
        }
    }

    /**
     * 解析随机推荐列表 (Random Recommend) 的API JSON响应。
     * 该接口返回的是裸 JSON 数组 [{...}, {...}]，每条记录与 JmAlbumMeta 结构一致。
     *
     * @param jsonStr API返回的JSON字符串（裸数组）。
     * @return 一个 JmAlbumMeta 列表。
     */
    public static List<JmAlbumMeta> parseRandomRecommendList(String jsonStr) {
        try {
            JsonArray array = JsonParser.parseString(jsonStr).getAsJsonArray();
            return parseAlbumMetaList(array);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse random recommend API JSON", e);
        }
    }

    /**
     * 解析首页推荐栏分类 (Promote) 的API JSON响应。
     * 该接口返回裸 JSON 数组 [{...}, {...}]，每个元素包含 id, title, slug, type, filter_val, content。
     *
     * @param jsonStr API返回的JSON字符串。
     * @return JmPromoteCategory 列表。
     */
    public static List<JmPromoteCategory> parsePromote(String jsonStr) {
        try {
            JsonArray array = JsonParser.parseString(jsonStr).getAsJsonArray();
            List<JmPromoteCategory> result = new ArrayList<>();
            for (JsonElement item : array) {
                JsonObject node = item.getAsJsonObject();
                List<Map> content = JsonUtils.fromJson(
                        node.getAsJsonArray("content").toString(), List.class);
                result.add(new JmPromoteCategory(
                        getString(node, "id"),
                        getString(node, "title"),
                        getString(node, "slug"),
                        getString(node, "type"),
                        getString(node, "filter_val"),
                        content
                ));
            }
            return result;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse promote API JSON", e);
        }
    }

    /**
     * 解析首页推荐栏列表 (Promote List) 的API JSON响应。
     * 该接口返回结构为 {@code {"total": "140", "list": [...]}}，total 为字符串，内容在 list 字段。
     *
     * @param jsonStr     API返回的JSON字符串。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parsePromoteList(String jsonStr, int currentPage) {
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonStr).getAsJsonObject();

            int totalItems = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                JsonElement totalElement = jsonObject.get("total");
                if (totalElement.isJsonPrimitive() && totalElement.getAsJsonPrimitive().isString()) {
                    totalItems = Integer.parseInt(totalElement.getAsString());
                } else {
                    totalItems = totalElement.getAsInt();
                }
            }

            int totalPages = (totalItems == 0)
                    ? 0
                    : (int) Math.ceil((double) totalItems / JmConstants.PAGE_SIZE_SEARCH);

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            List<JmAlbumMeta> content = parseAlbumMetaList(listArray);

            return new JmSearchPage(currentPage, totalItems, totalPages, content);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse promote list API JSON", e);
        }
    }

    /**
     * 解析收藏标签列表的API JSON响应。
     * 该接口返回结构为 {"list": [{"tag": "...", "updated_at": "..."}, ...]}。
     *
     * @param jsonStr API返回的JSON字符串。
     * @return 一个 JmTagFavorite 列表。
     */
    public static List<JmTagFavorite> parseTagFavoriteList(String jsonStr) {
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonStr).getAsJsonObject();

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();

            List<JmTagFavorite> result = new ArrayList<>();
            for (JsonElement item : listArray) {
                JsonObject node = item.getAsJsonObject();
                String tag = getString(node, "tag");
                String updatedAt = getString(node, "updated_at");
                result.add(new JmTagFavorite(
                        StringUtils.defaultIfBlank(tag, ""),
                        StringUtils.defaultIfBlank(updatedAt, "")
                ));
            }
            return result;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse tag favorite list API JSON", e);
        }
    }

    /**
     * 解析标签屏蔽表单，分别保留服务端已保存的选择和各标签的屏蔽标记。
     */
    public static JmTagBlockStatus parseTagBlockStatus(String json) {
        JsonObject root = parseActionData(json, "读取标签屏蔽设置");
        List<String> saved = new ArrayList<>();
        List<JmTagBlock> tags = new ArrayList<>();
        try {
            if (!root.has("saved_tags") || !root.has("tag_list") || !root.has("level")) {
                throw new ParseResponseException("标签屏蔽表单缺少选择、标签列表或用户等级");
            }
            for (JsonElement item : root.get("saved_tags").getAsJsonArray()) {
                saved.add(tagName(item));
            }
            for (JsonElement item : root.get("tag_list").getAsJsonArray()) {
                JsonObject node = item.getAsJsonObject();
                tags.add(new JmTagBlock(tagName(node.get("tag")), tagFlag(node, "blocked")));
            }
            return new JmTagBlockStatus(tagFlag(root, "editable"), tagFlag(root, "unlocked"),
                    Integer.parseInt(root.get("level").getAsString()), tagFlag(root, "level_ok"),
                    getString(root, "lock_reason"), getString(root, "last_confirm_at"),
                    getString(root, "next_editable_at"), getString(root, "confirm_next_preview"),
                    getString(root, "updated_at_display"), saved, tags);
        } catch (IllegalStateException | NumberFormatException | UnsupportedOperationException e) {
            throw new ParseResponseException("标签屏蔽表单格式异常", e);
        }
    }

    /**
     * 屏蔽选择中的标签必须是非空文本，避免将损坏的选择当成空列表。
     */
    private static String tagName(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || StringUtils.isBlank(value.getAsString())) {
            throw new ParseResponseException("屏蔽标签名称无效");
        }
        return value.getAsString();
    }

    /**
     * 表单权限和标签状态可能使用布尔值或 0、1 表示。
     */
    private static boolean tagFlag(JsonObject node, String field) {
        String value = getString(node, field);
        if ("1".equals(value) || "true".equals(value)) return true;
        if ("0".equals(value) || "false".equals(value)) return false;
        throw new ParseResponseException("标签屏蔽状态无效: " + field);
    }

    /**
     * 校验解码后的业务错误，允许仅返回数据的查询省略状态。
     */
    public static JsonObject parseActionData(String json, String action) {
        if (StringUtils.isBlank(json)) {
            throw new ParseResponseException(action + "响应为空");
        }
        JsonObject data;
        try {
            data = JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException(action + "响应格式异常", e);
        }
        String error = StringUtils.firstNonBlank(optString(data, "error", null), optString(data, "errorMsg", null));
        String status = optString(data, "status", null);
        String code = optString(data, "code", null);
        boolean failed = status != null && !"ok".equalsIgnoreCase(status)
                && !"success".equalsIgnoreCase(status) && !"1".equals(status);
        if (error != null || failed || (code != null && !"200".equals(code))) {
            throw new ResponseException(StringUtils.firstNonBlank(error, optString(data, "msg", null), action + "失败"));
        }
        return data;
    }

    /**
     * 解析分类列表的API JSON响应。
     * 该接口返回结构为 {"categories": [...], "blocks": [...]}。
     *
     * @param jsonStr API返回的JSON字符串。
     * @return 一个 JmCategoryList 对象。
     */
    public static JmCategoryList parseCategoryList(String jsonStr) {
        try {
            JsonObject jsonObject = JsonParser.parseString(jsonStr).getAsJsonObject();

            // 解析 categories 数组
            JsonArray categoriesArray = jsonObject.has("categories") && jsonObject.get("categories").isJsonArray()
                    ? jsonObject.getAsJsonArray("categories")
                    : new JsonArray();
            List<JmCategoryListItem> categories = new ArrayList<>();
            for (JsonElement item : categoriesArray) {
                JsonObject node = item.getAsJsonObject();
                String id = getJsonFieldAsString(node, "id");
                String name = getString(node, "name");
                String slug = getString(node, "slug");
                String type = getString(node, "type");
                String totalAlbums = getJsonFieldAsString(node, "total_albums");

                // 解析 sub_categories 数组
                List<JmSubCategoryItem> subCategories = new ArrayList<>();
                if (node.has("sub_categories") && node.get("sub_categories").isJsonArray()) {
                    for (JsonElement subItem : node.getAsJsonArray("sub_categories")) {
                        JsonObject subNode = subItem.getAsJsonObject();
                        subCategories.add(new JmSubCategoryItem(
                                getJsonFieldAsString(subNode, "CID"),
                                StringUtils.defaultIfBlank(getString(subNode, "name"), ""),
                                StringUtils.defaultIfBlank(getString(subNode, "slug"), "")
                        ));
                    }
                }

                categories.add(new JmCategoryListItem(
                        StringUtils.defaultIfBlank(id, ""),
                        StringUtils.defaultIfBlank(name, ""),
                        StringUtils.defaultIfBlank(slug, ""),
                        StringUtils.defaultIfBlank(type, null),
                        StringUtils.defaultIfBlank(totalAlbums, "0"),
                        subCategories
                ));
            }

            // 解析 blocks 数组
            JsonArray blocksArray = jsonObject.has("blocks") && jsonObject.get("blocks").isJsonArray()
                    ? jsonObject.getAsJsonArray("blocks")
                    : new JsonArray();
            List<JmCategoryBlock> blocks = new ArrayList<>();
            for (JsonElement item : blocksArray) {
                JsonObject node = item.getAsJsonObject();
                String title = StringUtils.defaultIfBlank(getString(node, "title"), "");

                List<String> content = new ArrayList<>();
                if (node.has("content") && node.get("content").isJsonArray()) {
                    for (JsonElement contentItem : node.getAsJsonArray("content")) {
                        content.add(contentItem.getAsString());
                    }
                }

                blocks.add(new JmCategoryBlock(title, content));
            }

            return new JmCategoryList(categories, blocks);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse category list API JSON", e);
        }
    }

    /**
     * 解析用户收藏夹页面 (Favorite Page) 的API JSON响应。
     *
     * @param jsonStr API返回的JSON字符串。
     * @param query   收藏夹参数
     * @return 一个 JmFavoritePage 对象。
     */
    public static JmFavoritePage parseFavoritePage(String jsonStr, FavoriteQuery query) {
        JsonObject jsonObject = parseActionData(jsonStr, "获取收藏列表");
        try {
            int totalItems = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                totalItems = jsonObject.get("total").getAsInt();
            }
            final int pageSize = JmConstants.PAGE_SIZE_FAVORITE;
            int totalPages = (totalItems == 0)
                    ? 0
                    : (int) Math.ceil((double) totalItems / pageSize);

            JsonArray folderArray = jsonObject.has("folder_list") && jsonObject.get("folder_list").isJsonArray()
                    ? jsonObject.getAsJsonArray("folder_list")
                    : null;
            Map<String, String> folderList;
            if (folderArray == null || folderArray.isEmpty()) {
                folderList = new HashMap<>();
                folderList.putIfAbsent("0", "全部");
            } else {
                folderList = new HashMap<>();
                folderList.putIfAbsent("0", "全部");
                for (JsonElement item : folderArray) {
                    JsonObject node = item.getAsJsonObject();

                    String fid = "";
                    if (node.has("FID") && !node.get("FID").isJsonNull()) {
                        fid = StringUtils.defaultIfBlank(node.get("FID").getAsString(), "");
                    }

                    String name = "";
                    if (node.has("name") && !node.get("name").isJsonNull()) {
                        name = StringUtils.defaultIfBlank(node.get("name").getAsString(), "");
                    }

                    // 如果 fid 有效，则尝试放入 map
                    if (!fid.isEmpty()) {
                        folderList.putIfAbsent(fid, name);
                    }
                }
            }

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            List<JmAlbumMeta> content = parseAlbumMetaList(listArray);

            return new JmFavoritePage(folderList.get(String.valueOf(query.getFolderId())), query.getFolderId(), query.getPage(), totalItems, totalPages, content, folderList);
        } catch (IllegalStateException | NumberFormatException | ClassCastException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse favorite API JSON", e);
        }
    }

    /**
     * 从一个包含本子摘要信息的JSON数组节点中解析出 List<JmAlbumMeta>
     *
     * @param array 本子摘要信息数组
     */
    private static List<JmAlbumMeta> parseAlbumMetaList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmAlbumMeta> resultList = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            List<String> authors = new ArrayList<>();

            if (node.has("author") && !node.get("author").isJsonNull()) {
                JsonElement authorElement = node.get("author");
                // API返回的 author 可能是字符串或数组，这里做兼容处理
                if (authorElement.isJsonPrimitive() && authorElement.getAsJsonPrimitive().isString()) {
                    authors.add(authorElement.getAsString());
                } else if (authorElement.isJsonArray()) {
                    for (JsonElement authorItem : authorElement.getAsJsonArray()) {
                        authors.add(authorItem.getAsString());
                    }
                }
            }

            JmAlbumMeta meta = new JmAlbumMeta(
                    StringUtils.defaultIfBlank(getString(node, "id"), ""),
                    StringUtils.defaultIfBlank(getString(node, "name"), ""),
                    authors,
                    Collections.emptyList(),
                    StringUtils.defaultIfBlank(getString(node, "description"), ""),
                    StringUtils.defaultIfBlank(getString(node, "image"), ""),
                    parseCategoryMeta(node, "category"),
                    parseCategoryMeta(node, "category_sub")
            );
            resultList.add(meta);
        }
        return resultList;
    }

    /**
     * 解析本子下载信息的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmAlbumDownloadInfo 对象
     */
    public static JmAlbumDownloadInfo parseAlbumDownloadInfo(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();
            return new JmAlbumDownloadInfo(
                    getString(jsonObject, "title"),
                    getString(jsonObject, "fileSize"),
                    getString(jsonObject, "download_url"),
                    getString(jsonObject, "img_url")
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse album download info API JSON", e);
        }
    }

    private static String getString(JsonObject node, String fieldName) {
        if (node == null || !node.has(fieldName) || node.get(fieldName).isJsonNull()) {
            return null;
        }
        return node.get(fieldName).getAsString();
    }

    private static JmCategoryMeta parseCategoryMeta(JsonObject node, String fieldName) {
        if (node == null || !node.has(fieldName) || node.get(fieldName).isJsonNull()) {
            return null;
        }

        JsonObject categoryNode = node.getAsJsonObject(fieldName);
        return new JmCategoryMeta(
                getString(categoryNode, "id"),
                getString(categoryNode, "title")
        );
    }

    // == 论坛/评论/点赞/收藏夹扩展解析 ==

    /**
     * 解析评论列表的API JSON响应
     *
     * @param json API返回的JSON字符串，格式: {"list": [...], "total": N}
     * @return 一个 JmCommentList 对象
     */
    public static JmCommentList parseCommentList(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            int total = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                total = jsonObject.get("total").getAsInt();
            }

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            List<JmComment> comments = new ArrayList<>();
            for (JsonElement item : listArray) {
                comments.add(parseForumComment(item.getAsJsonObject()));
            }

            return new JmCommentList(total, comments);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse comment list API JSON", e);
        }
    }

    /**
     * 解析论坛评论列表中的单条评论
     */
    private static JmComment parseForumComment(JsonObject node) {
        String cid = getJsonFieldAsString(node, "CID");
        String userId = getJsonFieldAsString(node, "UID");
        String nickname = getJsonFieldAsString(node, "nickname");
        String username = StringUtils.defaultIfBlank(
                getJsonFieldAsString(node, "username"),
                nickname
        );
        String contentHtml = getJsonFieldAsString(node, "content");
        String content = extractCommentContent(contentHtml);
        String addtime = getJsonFieldAsString(node, "addtime");
        String photo = getJsonFieldAsString(node, "photo");
        String expinfo = getJsonFieldAsString(node, "expinfo");
        JmCommentExpInfo expinfoData = parseCommentExpinfo(node.get("expinfo"));
        String aid = getJsonFieldAsString(node, "AID");
        String bid = getJsonFieldAsString(node, "BID");
        String nid = getJsonFieldAsString(node, "NID");
        String ncid = getJsonFieldAsString(node, "NCID");
        String name = getJsonFieldAsString(node, "name");
        String gender = getJsonFieldAsString(node, "gender");
        String updateAt = getJsonFieldAsString(node, "update_at");
        String parentCommentId = getJsonFieldAsString(node, "parent_CID");
        boolean spoiler = getJsonFieldAsString(node, "spoiler").equals("2");

        // 构建完整的用户头像URL: https://{imageDomain}/media/users/{photo}
        String avatarUrl = StringUtils.isNotBlank(photo)
                ? JmConstants.PROTOCOL_HTTPS
                  + JmConstants.DEFAULT_IMAGE_DOMAINS.get(RANDOM.nextInt(JmConstants.DEFAULT_IMAGE_DOMAINS.size()))
                  + "/media/users/" + photo
                : "";

        int likes = 0;
        if (node.has("likes") && !node.get("likes").isJsonNull()) {
            likes = safeParseInt(node.get("likes").getAsString());
        }

        int voteUp = 0;
        if (node.has("vote_up") && !node.get("vote_up").isJsonNull()) {
            voteUp = node.get("vote_up").getAsInt();
        }

        int voteDown = 0;
        if (node.has("vote_down") && !node.get("vote_down").isJsonNull()) {
            voteDown = node.get("vote_down").getAsInt();
        }

        // 解析子评论/回复列表
        List<JmComment> replys = new ArrayList<>();
        if (node.has("replys") && node.get("replys").isJsonArray()) {
            for (JsonElement replyItem : node.getAsJsonArray("replys")) {
                replys.add(parseForumComment(replyItem.getAsJsonObject()));
            }
        }

        return new JmComment(
                cid,
                userId,
                username,
                nickname,
                content,
                contentHtml,
                addtime,
                avatarUrl,
                expinfo,
                expinfoData,
                aid,
                bid,
                nid,
                ncid,
                name,
                likes,
                gender,
                updateAt,
                parentCommentId,
                spoiler,
                replys,
                voteUp,
                voteDown
        );
    }

    private static String extractCommentContent(String html) {
        if (StringUtils.isBlank(html)) {
            return "";
        }
        return StringUtils.defaultIfBlank(Jsoup.parseBodyFragment(html).text(), "");
    }

    private static JmCommentExpInfo parseCommentExpinfo(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return JmCommentExpInfo.empty("");
        }

        if (!element.isJsonObject()) {
            return JmCommentExpInfo.empty(getJsonElementAsString(element));
        }

        JsonObject expinfo = element.getAsJsonObject();
        List<String> badges = new ArrayList<>();
        if (expinfo.has("badges") && expinfo.get("badges").isJsonArray()) {
            for (JsonElement badge : expinfo.getAsJsonArray("badges")) {
                badges.add(getJsonElementAsString(badge));
            }
        }

        return new JmCommentExpInfo(
                expinfo.toString(),
                getJsonFieldAsString(expinfo, "level_name"),
                getJsonFieldAsInteger(expinfo, "level"),
                getJsonFieldAsInteger(expinfo, "nextLevelExp"),
                getJsonFieldAsString(expinfo, "exp"),
                getJsonFieldAsDouble(expinfo, "expPercent"),
                getJsonFieldAsString(expinfo, "uid"),
                badges
        );
    }

    /**
     * 兼容 API 字段在字符串、数字、布尔、对象、数组之间切换的情况。
     * 对于对象/数组，保留其 JSON 字符串，避免解析阶段直接抛异常。
     */
    private static String getJsonFieldAsString(JsonObject node, String fieldName) {
        if (node == null || !node.has(fieldName)) {
            return "";
        }

        JsonElement element = node.get(fieldName);
        if (element == null || element.isJsonNull()) {
            return "";
        }

        if (element.isJsonPrimitive()) {
            return StringUtils.defaultIfBlank(element.getAsString(), "");
        }

        return element.toString();
    }

    private static String getJsonElementAsString(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return "";
        }

        if (element.isJsonPrimitive()) {
            return StringUtils.defaultIfBlank(element.getAsString(), "");
        }

        return element.toString();
    }

    private static Integer getJsonFieldAsInteger(JsonObject node, String fieldName) {
        String value = getJsonFieldAsString(node, fieldName);
        if (StringUtils.isBlank(value)) {
            return null;
        }
        return safeParseInt(value);
    }

    private static Double getJsonFieldAsDouble(JsonObject node, String fieldName) {
        String value = getJsonFieldAsString(node, fieldName);
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int safeParseInt(String value) {
        try {
            return Integer.parseInt(StringUtils.defaultIfBlank(value, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 解析收藏夹管理操作的API JSON响应
     *
     * @param json API返回的JSON字符串，格式: {"status": "ok", "msg": "..."}
     * @return 一个 JmFavoriteFolderResult 对象
     */
    public static JmFavoriteFolderResult parseFavoriteFolderResult(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String status = "";
            if (jsonObject.has("status") && !jsonObject.get("status").isJsonNull()) {
                status = StringUtils.defaultIfBlank(jsonObject.get("status").getAsString(), "");
            }

            String msg = "";
            if (jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()) {
                msg = StringUtils.defaultIfBlank(jsonObject.get("msg").getAsString(), "");
            }

            return new JmFavoriteFolderResult(status, msg);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse favorite folder result API JSON", e);
        }
    }

    /**
     * 解析评论投票操作的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmVoteResult 对象
     * @deprecated 该功能已被 JM 平台停用，服务端返回"评价已停用"
     */
    @Deprecated
    public static JmVoteResult parseVoteResult(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String status = "";
            if (jsonObject.has("status") && !jsonObject.get("status").isJsonNull()) {
                status = StringUtils.defaultIfBlank(jsonObject.get("status").getAsString(), "");
            }

            String msg = "";
            if (jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()) {
                msg = StringUtils.defaultIfBlank(jsonObject.get("msg").getAsString(), "");
            }

            int voteUp = 0;
            if (jsonObject.has("vote_up") && !jsonObject.get("vote_up").isJsonNull()) {
                voteUp = jsonObject.get("vote_up").getAsInt();
            }

            int voteDown = 0;
            if (jsonObject.has("vote_down") && !jsonObject.get("vote_down").isJsonNull()) {
                voteDown = jsonObject.get("vote_down").getAsInt();
            }

            return new JmVoteResult(status, msg, voteUp, voteDown);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse vote result API JSON", e);
        }
    }

    // == 小说子系统解析 ==

    /**
     * 解析小说列表/搜索的API JSON响应
     */
    public static JmNovelPage parseNovelPage(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            int total = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                total = jsonObject.get("total").getAsInt();
            }

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            List<JmNovelMeta> list = parseNovelMetaList(listArray);

            return new JmNovelPage(total, list);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse novel page API JSON", e);
        }
    }

    private static List<JmNovelMeta> parseNovelMetaList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelMeta> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String id = "";
            if (node.has("id") && !node.get("id").isJsonNull()) {
                id = node.get("id").getAsString();
            }

            String name = "";
            if (node.has("name") && !node.get("name").isJsonNull()) {
                name = node.get("name").getAsString();
            }

            String author = "";
            if (node.has("author") && !node.get("author").isJsonNull()) {
                author = node.get("author").getAsString();
            }

            String image = "";
            if (node.has("image") && !node.get("image").isJsonNull()) {
                image = node.get("image").getAsString();
            }

            boolean liked = false;
            if (node.has("liked") && !node.get("liked").isJsonNull()) {
                liked = node.get("liked").getAsBoolean();
            }

            Boolean isFavorite = null;
            if (node.has("is_favorite") && !node.get("is_favorite").isJsonNull()) {
                isFavorite = node.get("is_favorite").getAsBoolean();
            }

            long updateAt = 0L;
            if (node.has("update_at") && !node.get("update_at").isJsonNull()) {
                updateAt = node.get("update_at").getAsLong();
            }

            String likes = "0";
            if (node.has("likes") && !node.get("likes").isJsonNull()) {
                likes = node.get("likes").getAsString();
            }

            String lastChapterIndex = "";
            if (node.has("last_chapter_index") && !node.get("last_chapter_index").isJsonNull()) {
                lastChapterIndex = node.get("last_chapter_index").getAsString();
            }

            String lastChapterTitle = "";
            if (node.has("last_chapter_title") && !node.get("last_chapter_title").isJsonNull()) {
                lastChapterTitle = node.get("last_chapter_title").getAsString();
            }

            results.add(new JmNovelMeta(id, name, author, image, liked, isFavorite, updateAt, likes, lastChapterIndex, lastChapterTitle));
        }
        return results;
    }

    /**
     * 解析小说收藏夹列表的API JSON响应
     */
    public static JmNovelFavoritesPage parseNovelFavoritesPage(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            int count = 0;
            if (jsonObject.has("count") && !jsonObject.get("count").isJsonNull()) {
                count = jsonObject.get("count").getAsInt();
            }

            int total = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                total = jsonObject.get("total").getAsInt();
            }

            JsonArray listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                    ? jsonObject.getAsJsonArray("list")
                    : new JsonArray();
            List<JmNovelMeta> list = parseNovelMetaList(listArray);

            List<Map<String, String>> folderList = new ArrayList<>();
            if (jsonObject.has("folder_list") && jsonObject.get("folder_list").isJsonArray()) {
                for (JsonElement item : jsonObject.getAsJsonArray("folder_list")) {
                    JsonObject node = item.getAsJsonObject();
                    Map<String, String> folder = new HashMap<>();
                    for (Map.Entry<String, JsonElement> entry : node.entrySet()) {
                        folder.put(entry.getKey(), entry.getValue().getAsString());
                    }
                    folderList.add(folder);
                }
            }

            return new JmNovelFavoritesPage(list, folderList, count, total);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse novel favorites page API JSON", e);
        }
    }

    // == 小说详情解析 ==

    /**
     * 解析小说详情的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmNovelDetail 对象
     */
    public static JmNovelDetail parseNovelDetail(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String id = optString(jsonObject, "id", "");
            String seriesId = optString(jsonObject, "series_id", "");
            String name = optString(jsonObject, "name", "");
            String images = optString(jsonObject, "images", "");
            long addtime = 0L;
            if (jsonObject.has("addtime") && !jsonObject.get("addtime").isJsonNull()) {
                addtime = jsonObject.get("addtime").getAsLong();
            }
            String description = optString(jsonObject, "description", "");
            String totalViews = optString(jsonObject, "total_views", "0");
            String likes = optString(jsonObject, "likes", "0");
            String isEnd = optString(jsonObject, "is_end", "0");
            String serialStatus = optString(jsonObject, "serial_status", "");
            String author = optString(jsonObject, "author", "");

            // 解析 tags
            List<String> tags = new ArrayList<>();
            if (jsonObject.has("tags") && jsonObject.get("tags").isJsonArray()) {
                for (JsonElement item : jsonObject.getAsJsonArray("tags")) {
                    tags.add(item.getAsString());
                }
            }

            boolean liked = false;
            if (jsonObject.has("liked") && !jsonObject.get("liked").isJsonNull()) {
                liked = jsonObject.get("liked").getAsBoolean();
            }

            Boolean isFavorite = null;
            if (jsonObject.has("is_favorite") && !jsonObject.get("is_favorite").isJsonNull()) {
                isFavorite = jsonObject.get("is_favorite").getAsBoolean();
            }

            // 解析 series（章节列表）
            JsonArray seriesArray = jsonObject.has("series") && jsonObject.get("series").isJsonArray()
                    ? jsonObject.getAsJsonArray("series")
                    : new JsonArray();
            List<JmNovelChapterMeta> series = parseNovelChapterMetaList(seriesArray);

            // 解析 related_list（相关小说）
            JsonArray relatedArray = jsonObject.has("related_list") && jsonObject.get("related_list").isJsonArray()
                    ? jsonObject.getAsJsonArray("related_list")
                    : new JsonArray();
            List<JmRelatedNovel> relatedList = parseRelatedNovelList(relatedArray);

            // 解析 comment_total（评论列表）
            JsonArray commentArray = jsonObject.has("comment_total") && jsonObject.get("comment_total").isJsonArray()
                    ? jsonObject.getAsJsonArray("comment_total")
                    : new JsonArray();
            List<JmNovelComment> commentTotal = parseNovelCommentList(commentArray);

            return new JmNovelDetail(
                    id, seriesId, name, images, addtime, description,
                    totalViews, likes, isEnd, serialStatus, author,
                    tags, liked, isFavorite, series, relatedList, commentTotal
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse novel detail API JSON", e);
        }
    }

    /**
     * 解析小说章节内容的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmNovelChapter 对象
     */
    public static JmNovelChapter parseNovelChapter(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            long ncid = 0L;
            if (jsonObject.has("ncid") && !jsonObject.get("ncid").isJsonNull()) {
                ncid = jsonObject.get("ncid").getAsLong();
            }

            String nid = optString(jsonObject, "nid", "");
            String name = optString(jsonObject, "name", "");
            String title = optString(jsonObject, "title", "");
            String content = optString(jsonObject, "content", "");

            // 将HTML内容解码为纯文本，同时保留段落/换行结构
            String contentText = "";
            if (content != null && !content.isEmpty()) {
                // 1. 块级标签的闭合标签 → 双换行（段落间隔）
                String text = content
                        .replaceAll("(?i)</(?:div|h[1-6]|p|ul|ol|li|blockquote|pre|section|article|header|footer|" +
                                "table|tr|td|th|dl|dt|dd|figure|figcaption|main|nav|aside|" +
                                "details|summary|fieldset)>", "\n\n");
                // 2. 换行标签 → 单换行
                text = text
                        .replaceAll("(?i)<br\\s*/?>", "\n")
                        .replaceAll("(?i)<hr\\s*/?>", "\n\n");
                // 3. 去除剩余标签（包括块级开始标签等）
                text = text.replaceAll("(?i)<[^>]+>", "");
                // 4. 解码HTML实体（&hellip; → … 等）
                text = Entities.unescape(text);
                // 5. 合并过量的空行（3+ → 2）
                text = text.replaceAll("\n{3,}", "\n\n").trim();
                contentText = text;
            }

            String lastChapterTitle = optString(jsonObject, "last_chapter_title", "");
            String totalFavorites = optString(jsonObject, "total_favorites", "0");
            String totalViews = optString(jsonObject, "total_views", "0");
            String totalLikes = optString(jsonObject, "total_likes", "0");
            String addtime = optString(jsonObject, "addtime", "");
            String adddt = optString(jsonObject, "adddt", "");

            boolean liked = false;
            if (jsonObject.has("liked") && !jsonObject.get("liked").isJsonNull()) {
                liked = jsonObject.get("liked").getAsBoolean();
            }

            Boolean isFavorite = null;
            if (jsonObject.has("is_favorite") && !jsonObject.get("is_favorite").isJsonNull()) {
                isFavorite = jsonObject.get("is_favorite").getAsBoolean();
            }

            // 解析 related_list（相关小说）
            JsonArray relatedArray = jsonObject.has("related_list") && jsonObject.get("related_list").isJsonArray()
                    ? jsonObject.getAsJsonArray("related_list")
                    : new JsonArray();
            List<JmRelatedNovel> relatedList = parseRelatedNovelList(relatedArray);

            return new JmNovelChapter(
                    ncid, nid, name, title, content, contentText, lastChapterTitle,
                    totalFavorites, totalViews, totalLikes, addtime, adddt,
                    isFavorite, liked, relatedList
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse novel chapter API JSON", e);
        }
    }

    /**
     * 解析小说章节列表（series 字段）
     */
    private static List<JmNovelChapterMeta> parseNovelChapterMetaList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelChapterMeta> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String NCID = optString(node, "NCID", "");
            String title = optString(node, "title", "");
            String sort = optString(node, "sort", "");
            String createdAt = optString(node, "created_at", "");
            String status = optString(node, "status", "");
            String onAt = optString(node, "on_at", "");
            String buyNc = optString(node, "buy_nc", "0");
            String isNeedBuyNc = optString(node, "is_need_buy_nc", "0");
            String isNeedLogin = optString(node, "is_need_login", "0");
            String id = optString(node, "id", "");
            String name = optString(node, "name", "");

            boolean isNew = false;
            if (node.has("new") && !node.get("new").isJsonNull()) {
                isNew = node.get("new").getAsBoolean();
            }

            boolean purchased = false;
            if (node.has("purchased") && !node.get("purchased").isJsonNull()) {
                purchased = node.get("purchased").getAsBoolean();
            }

            results.add(new JmNovelChapterMeta(
                    NCID, title, sort, createdAt, status, onAt, buyNc,
                    isNeedBuyNc, isNeedLogin, id, name, isNew, purchased
            ));
        }
        return results;
    }

    /**
     * 解析相关小说列表（related_list 字段）
     */
    private static List<JmRelatedNovel> parseRelatedNovelList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmRelatedNovel> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String id = optString(node, "id", "");
            String name = optString(node, "name", "");
            String author = optString(node, "author", "");
            // related_list 中 image 和 pic_s 都是封面URL，优先用 image
            String image = optString(node, "image", "");
            if (image.isEmpty()) {
                image = optString(node, "pic_s", "");
            }

            long chapterUpdateAt = 0L;
            if (node.has("chapter_update_at") && !node.get("chapter_update_at").isJsonNull()) {
                chapterUpdateAt = node.get("chapter_update_at").getAsLong();
            }

            String updateAt = optString(node, "update_at", "");
            String lastChapterIndex = optString(node, "last_chapter_index", "");
            String lastChapterTitle = optString(node, "last_chapter_title", "");
            String likes = optString(node, "likes", "0");

            Boolean isFavorite = null;
            if (node.has("is_favorite") && !node.get("is_favorite").isJsonNull()) {
                isFavorite = node.get("is_favorite").getAsBoolean();
            }

            results.add(new JmRelatedNovel(
                    id, name, author, image, chapterUpdateAt, updateAt,
                    lastChapterIndex, lastChapterTitle, likes, isFavorite
            ));
        }
        return results;
    }

    /**
     * 解析小说评论列表（comment_total 字段）
     */
    private static List<JmNovelComment> parseNovelCommentList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelComment> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String commentId = optString(node, "CID", "");
            String novelId = optString(node, "NID", "");
            String chapterId = optString(node, "NCID", "");
            String userId = optString(node, "UID", "");
            String comment = optString(node, "comment", "");

            long addtime = 0L;
            if (node.has("addtime") && !node.get("addtime").isJsonNull()) {
                addtime = node.get("addtime").getAsLong();
            }

            String likes = optString(node, "likes", "0");
            String status = optString(node, "status", "");
            String username = optString(node, "username", "");
            String nickname = optString(node, "nickname", "");
            String photo = optString(node, "photo", "");
            String gender = optString(node, "gender", "");
            String updateAt = optString(node, "update_at", "0");
            String pinning = optString(node, "pinning", "0");
            String contentHtml = optString(node, "content", "");
            String spoiler = optString(node, "spoiler", "0");

            results.add(new JmNovelComment(
                    commentId, novelId, chapterId, userId, comment, addtime,
                    likes, status, username, nickname, photo, gender,
                    updateAt, pinning, contentHtml, spoiler
            ));
        }
        return results;
    }

    // == 创作者子系统解析 ==

    /**
     * 解析创作者/作者列表的API JSON响应
     */
    public static JmCreatorPage parseCreatorPage(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            int total = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                total = jsonObject.get("total").getAsInt();
            }

            JsonArray contentArray = jsonObject.has("content") && jsonObject.get("content").isJsonArray()
                    ? jsonObject.getAsJsonArray("content")
                    : new JsonArray();
            List<JmCreatorMeta> list = parseCreatorMetaList(contentArray);

            return new JmCreatorPage(total, list);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator page API JSON", e);
        }
    }

    private static List<JmCreatorMeta> parseCreatorMetaList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmCreatorMeta> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String id = "";
            if (node.has("id") && !node.get("id").isJsonNull()) {
                id = node.get("id").getAsString();
            }

            String name = "";
            if (node.has("author_name") && !node.get("author_name").isJsonNull()) {
                name = node.get("author_name").getAsString();
            } else if (node.has("name") && !node.get("name").isJsonNull()) {
                name = node.get("name").getAsString();
            }

            String backgroundImage = "";
            if (node.has("background_image") && !node.get("background_image").isJsonNull()) {
                backgroundImage = node.get("background_image").getAsString();
            }

            String updateDate = "";
            if (node.has("update_date") && !node.get("update_date").isJsonNull()) {
                updateDate = node.get("update_date").getAsString();
            }

            String avatarImage = "";
            if (node.has("author_avatar") && !node.get("author_avatar").isJsonNull()) {
                avatarImage = node.get("author_avatar").getAsString();
            }

            results.add(new JmCreatorMeta(id, name, backgroundImage, updateDate, avatarImage));
        }
        return results;
    }

    /**
     * 解析创作者作品列表的API JSON响应
     */
    public static JmCreatorWorkPage parseCreatorWorkPage(String json) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            int total = 0;
            if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                String totalStr = jsonObject.get("total").getAsString();
                total = Integer.parseInt(totalStr);
            }

            JsonArray contentArray = jsonObject.has("content") && jsonObject.get("content").isJsonArray()
                    ? jsonObject.getAsJsonArray("content")
                    : new JsonArray();
            List<JmCreatorWorkMeta> list = parseCreatorWorkMetaList(contentArray);

            Map<String, Object> filters = new HashMap<>();
            if (jsonObject.has("filters") && jsonObject.get("filters").isJsonObject()) {
                JsonObject filtersObj = jsonObject.getAsJsonObject("filters");
                for (Map.Entry<String, JsonElement> entry : filtersObj.entrySet()) {
                    if (entry.getValue().isJsonArray()) {
                        List<String> values = new ArrayList<>();
                        for (JsonElement e : entry.getValue().getAsJsonArray()) {
                            values.add(e.isJsonPrimitive() ? e.getAsString() : e.toString());
                        }
                        filters.put(entry.getKey(), values);
                    } else if (entry.getValue().isJsonPrimitive()) {
                        filters.put(entry.getKey(), entry.getValue().getAsString());
                    } else {
                        filters.put(entry.getKey(), entry.getValue().toString());
                    }
                }
            }

            return new JmCreatorWorkPage(total, list, filters);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work page API JSON", e);
        }
    }

    /**
     * 解析创作者个人作品列表页（作者详情 + 关联作品）的API JSON响应
     *
     * @param json API返回的JSON字符串（data层）
     * @return JmCreatorAuthorWorksPage 对象
     */
    public static JmCreatorAuthorWorksPage parseCreatorAuthorWorksPage(String json) {
        try {
            JsonObject data = JsonParser.parseString(json).getAsJsonObject();

            String workTitle = data.has("work_title") && !data.get("work_title").isJsonNull()
                    ? data.get("work_title").getAsString() : "";
            String authorName = data.has("author_name") && !data.get("author_name").isJsonNull()
                    ? data.get("author_name").getAsString() : "";
            String workDate = data.has("work_date") && !data.get("work_date").isJsonNull()
                    ? data.get("work_date").getAsString() : "";
            String authorAvatar = data.has("author_avatar") && !data.get("author_avatar").isJsonNull()
                    ? data.get("author_avatar").getAsString() : "";
            String backgroundImage = data.has("background_image") && !data.get("background_image").isJsonNull()
                    ? data.get("background_image").getAsString() : "";

            // 解析 sponsor 列表
            List<JmCreatorSponsor> sponsors = new ArrayList<>();
            if (data.has("sponsor") && data.get("sponsor").isJsonArray()) {
                for (JsonElement item : data.getAsJsonArray("sponsor")) {
                    JsonObject node = item.getAsJsonObject();
                    String platformUrl = node.has("platform_url") && !node.get("platform_url").isJsonNull()
                            ? node.get("platform_url").getAsString() : "";
                    String platformName = node.has("platform_name") && !node.get("platform_name").isJsonNull()
                            ? node.get("platform_name").getAsString() : "";
                    sponsors.add(new JmCreatorSponsor(platformUrl, platformName));
                }
            }

            // 解析 related_works 列表
            List<JmCreatorRelatedWork> relatedWorks = new ArrayList<>();
            if (data.has("related_works") && data.get("related_works").isJsonArray()) {
                for (JsonElement item : data.getAsJsonArray("related_works")) {
                    JsonObject node = item.getAsJsonObject();
                    String id = node.has("id") && !node.get("id").isJsonNull()
                            ? node.get("id").getAsString() : "";
                    String workImage = node.has("work_image") && !node.get("work_image").isJsonNull()
                            ? node.get("work_image").getAsString() : "";
                    String title = node.has("work_title") && !node.get("work_title").isJsonNull()
                            ? node.get("work_title").getAsString() : "";
                    String date = node.has("work_date") && !node.get("work_date").isJsonNull()
                            ? node.get("work_date").getAsString() : "";
                    String platformName = node.has("platform_name") && !node.get("platform_name").isJsonNull()
                            ? node.get("platform_name").getAsString() : "";
                    relatedWorks.add(new JmCreatorRelatedWork(id, workImage, title, date, platformName));
                }
            }

            // 解析 filters
            Map<String, Object> filters = new HashMap<>();
            if (data.has("filters") && data.get("filters").isJsonObject()) {
                JsonObject filtersObj = data.getAsJsonObject("filters");
                for (Map.Entry<String, JsonElement> entry : filtersObj.entrySet()) {
                    if (entry.getValue().isJsonArray()) {
                        List<String> values = new ArrayList<>();
                        for (JsonElement e : entry.getValue().getAsJsonArray()) {
                            values.add(e.isJsonPrimitive() ? e.getAsString() : e.toString());
                        }
                        filters.put(entry.getKey(), values);
                    } else if (entry.getValue().isJsonPrimitive()) {
                        filters.put(entry.getKey(), entry.getValue().getAsString());
                    } else {
                        filters.put(entry.getKey(), entry.getValue().toString());
                    }
                }
            }

            return new JmCreatorAuthorWorksPage(
                    workTitle, authorName, workDate, authorAvatar,
                    backgroundImage, sponsors, relatedWorks, filters
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator author works page API JSON", e);
        }
    }

    /**
     * 解析创作者作品信息（作品弹窗详情）的API JSON响应
     *
     * @param json API返回的JSON字符串（data层）
     * @return JmCreatorWorkInfo 对象
     */
    public static JmCreatorWorkInfo parseCreatorWorkInfo(String json) {
        try {
            JsonObject data = JsonParser.parseString(json).getAsJsonObject();

            String workDate = data.has("work_date") && !data.get("work_date").isJsonNull()
                    ? data.get("work_date").getAsString() : "";
            String authorName = data.has("author_name") && !data.get("author_name").isJsonNull()
                    ? data.get("author_name").getAsString() : "";
            String workTitle = data.has("work_title") && !data.get("work_title").isJsonNull()
                    ? data.get("work_title").getAsString() : "";

            // 解析 related_works 列表
            List<JmCreatorRelatedWork> relatedWorks = new ArrayList<>();
            if (data.has("related_works") && data.get("related_works").isJsonArray()) {
                for (JsonElement item : data.getAsJsonArray("related_works")) {
                    JsonObject node = item.getAsJsonObject();
                    String id = node.has("id") && !node.get("id").isJsonNull()
                            ? node.get("id").getAsString() : "";
                    String workImage = node.has("work_image") && !node.get("work_image").isJsonNull()
                            ? node.get("work_image").getAsString() : "";
                    String title = node.has("work_title") && !node.get("work_title").isJsonNull()
                            ? node.get("work_title").getAsString() : "";
                    String date = node.has("work_date") && !node.get("work_date").isJsonNull()
                            ? node.get("work_date").getAsString() : "";
                    String platformName = node.has("platform_name") && !node.get("platform_name").isJsonNull()
                            ? node.get("platform_name").getAsString() : "";
                    relatedWorks.add(new JmCreatorRelatedWork(id, workImage, title, date, platformName));
                }
            }

            return new JmCreatorWorkInfo(workDate, authorName, workTitle, relatedWorks);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work info API JSON", e);
        }
    }

    /**
     * 解析创作者作品详情
     *
     * @param json 原始JSON字符串
     * @return JmCreatorWorkDetail 对象
     */
    public static JmCreatorWorkDetail parseCreatorWorkDetail(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();

            String id = obj.has("id") && !obj.get("id").isJsonNull()
                    ? obj.get("id").getAsString() : "";
            String name = obj.has("name") && !obj.get("name").isJsonNull()
                    ? obj.get("name").getAsString() : "";
            int totalPage = obj.has("total_page") && !obj.get("total_page").isJsonNull()
                    ? obj.get("total_page").getAsInt() : 0;
            String content = obj.has("content") && !obj.get("content").isJsonNull()
                    ? obj.get("content").getAsString() : "";
            long addtime = obj.has("addtime") && !obj.get("addtime").isJsonNull()
                    ? obj.get("addtime").getAsLong() : 0L;
            String adddt = obj.has("adddt") && !obj.get("adddt").isJsonNull()
                    ? obj.get("adddt").getAsString() : "";

            List<JmCreatorWorkDetail.Image> images = new ArrayList<>();
            if (obj.has("images") && !obj.get("images").isJsonNull()) {
                JsonArray imagesArray = obj.getAsJsonArray("images");
                for (JsonElement elem : imagesArray) {
                    JsonObject imgObj = elem.getAsJsonObject();
                    int page = imgObj.has("page") && !imgObj.get("page").isJsonNull()
                            ? imgObj.get("page").getAsInt() : 0;
                    String url = imgObj.has("image") && !imgObj.get("image").isJsonNull()
                            ? imgObj.get("image").getAsString() : "";
                    images.add(new JmCreatorWorkDetail.Image(page, url));
                }
            }

            return new JmCreatorWorkDetail(id, name, totalPage, images, content, addtime, adddt);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work detail API JSON", e);
        }
    }

    private static List<JmCreatorWorkMeta> parseCreatorWorkMetaList(JsonArray array) {
        if (array == null || array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmCreatorWorkMeta> results = new ArrayList<>();
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String id = "";
            if (node.has("id") && !node.get("id").isJsonNull()) {
                id = node.get("id").getAsString();
            }

            String name = "";
            if (node.has("name") && !node.get("name").isJsonNull()) {
                name = node.get("name").getAsString();
            } else if (node.has("work_title") && !node.get("work_title").isJsonNull()) {
                name = node.get("work_title").getAsString();
            }

            String workImage = "";
            if (node.has("work_image") && !node.get("work_image").isJsonNull()) {
                workImage = node.get("work_image").getAsString();
            }

            String platformName = "";
            if (node.has("platform_name") && !node.get("platform_name").isJsonNull()) {
                platformName = node.get("platform_name").getAsString();
            }

            String workDate = "";
            if (node.has("work_date") && !node.get("work_date").isJsonNull()) {
                workDate = node.get("work_date").getAsString();
            }

            String authorName = "";
            if (node.has("author_name") && !node.get("author_name").isJsonNull()) {
                authorName = node.get("author_name").getAsString();
            }

            String authorId = "";
            if (node.has("author_id") && !node.get("author_id").isJsonNull()) {
                authorId = node.get("author_id").getAsString();
            }

            results.add(new JmCreatorWorkMeta(id, name, workImage, platformName, workDate, authorName, authorId));
        }
        return results;
    }

    // == 通知子系统解析 ==

    /**
     * 解析通知列表的API JSON响应。
     * 支持两种格式：
     * 1. 裸数组：[{...}, {...}]（当前API返回格式）
     * 2. 包装对象：{"total": N, "list": [...]}
     */
    public static JmNotificationPage parseNotificationPage(String json) {
        try {
            JsonElement root = JsonParser.parseString(json);
            JsonArray listArray;
            int total;

            if (root.isJsonArray()) {
                listArray = root.getAsJsonArray();
                total = listArray.size();
            } else if (root.isJsonObject()) {
                JsonObject jsonObject = root.getAsJsonObject();
                total = 0;
                if (jsonObject.has("total") && !jsonObject.get("total").isJsonNull()) {
                    total = jsonObject.get("total").getAsInt();
                }
                listArray = jsonObject.has("list") && jsonObject.get("list").isJsonArray()
                        ? jsonObject.getAsJsonArray("list")
                        : new JsonArray();
            } else {
                throw new ParseResponseException("Unexpected notification API response format");
            }

            List<JmNotification> list = new ArrayList<>();
            for (JsonElement item : listArray) {
                JsonObject node = item.getAsJsonObject();

                String id = optString(node, "id", "");

                String title = optString(node, "title", "");

                // API 使用 "date" 字段表示时间
                String time = optString(node, "date", "");
                if (time.isEmpty()) {
                    time = optString(node, "time", "");
                }

                // read 字段可能是 boolean 或 string
                boolean read = false;
                if (node.has("read") && !node.get("read").isJsonNull()) {
                    JsonElement readEl = node.get("read");
                    if (readEl.isJsonPrimitive() && readEl.getAsJsonPrimitive().isBoolean()) {
                        read = readEl.getAsBoolean();
                    } else {
                        read = Boolean.parseBoolean(readEl.getAsString());
                    }
                }

                String type = optString(node, "type", "");

                // content 可能是 string（站点通知）或 array（漫画追更）
                String content = "";
                if (node.has("content") && !node.get("content").isJsonNull()) {
                    JsonElement contentEl = node.get("content");
                    if (contentEl.isJsonArray()) {
                        content = contentEl.getAsJsonArray().toString();
                    } else if (contentEl.isJsonPrimitive()) {
                        content = contentEl.getAsString();
                    } else {
                        content = contentEl.toString();
                    }
                }

                list.add(new JmNotification(id, title, content, time, read, type));
            }

            return new JmNotificationPage(total, list);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse notification page API JSON", e);
        }
    }

    /**
     * 提取 jm3_Server 中每个 [host, label] 条目的主机名。
     * 新清单没有可用条目时，兼容旧版 Server 字符串列表。
     *
     * @param jsonStr 域名服务器返回的、解密后的JSON字符串
     * @return 域名列表
     */
    public static List<String> parseDomainsFromDomainServer(String jsonStr) {
        try {
            JsonObject root = JsonParser.parseString(jsonStr).getAsJsonObject();
            List<String> hosts = parseServerHosts(root.get("jm3_Server"), true);
            return hosts.isEmpty() ? parseServerHosts(root.get("Server"), false) : hosts;
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException("Failed to parse domain server response JSON", e);
        }
    }

    /**
     * 按清单顺序提取主机名，跳过格式错误或未通过 OkHttp 主机名校验的条目。
     *
     * @param servers 域名清单中的 {@code jm3_Server} 或 {@code Server} 字段
     * @param labeled 为 {@code true} 时读取 {@code [host, label]} 的首项，为 {@code false} 时直接读取字符串
     * @return 去除首尾空白的主机名列表，保留重复项；字段缺失、非数组或无有效条目时返回空列表
     */
    private static List<String> parseServerHosts(JsonElement servers, boolean labeled) {
        if (servers == null || !servers.isJsonArray()) {
            return Collections.emptyList();
        }
        List<String> hosts = new ArrayList<>();
        for (JsonElement item : servers.getAsJsonArray()) {
            if (labeled) {
                if (!item.isJsonArray() || item.getAsJsonArray().isEmpty()) {
                    continue;
                }
                item = item.getAsJsonArray().get(0);
            }
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                String host = item.getAsString().trim();
                try {
                    new HttpUrl.Builder().host(host);
                    hosts.add(host);
                } catch (IllegalArgumentException ignored) {
                    // 单条无效记录不影响同一清单中的其他主机名。
                }
            }
        }
        return hosts;
    }

    // == 辅助方法 ==

    /**
     * 安全地从 JsonObject 中读取字符串，不存在或为 null 时返回默认值
     */
    /**
     * 解析连载跟踪列表的API JSON响应。
     * <p>
     * 响应格式：
     * <pre>
     * {
     *   "item": [
     *     {"id": "1107113", "name": "...", "image": "...", "update_at": "1777274161"}
     *   ],
     *   "totalCnt": "2"
     * }
     * </pre>
     *
     * @param json 原始JSON字符串
     * @return JmTrackingPage 对象
     */
    public static JmTrackingPage parseTrackingPage(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();

            String totalCnt = optString(root, "totalCnt", "0");

            List<JmTrackingItem> items = new ArrayList<>();
            if (root.has("item") && root.get("item").isJsonArray()) {
                JsonArray itemArray = root.getAsJsonArray("item");
                for (JsonElement elem : itemArray) {
                    JsonObject node = elem.getAsJsonObject();
                    String id = optString(node, "id", "");
                    String name = optString(node, "name", "");
                    String image = optString(node, "image", "");
                    String updateAt = optString(node, "update_at", "");
                    items.add(new JmTrackingItem(id, name, image, updateAt));
                }
            }

            return new JmTrackingPage(totalCnt, items);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse tracking list API JSON", e);
        }
    }

    /**
     * 解析任务列表的API JSON响应。
     * <p>
     * 响应格式：
     * <pre>
     * {
     *   "msg": "",
     *   "status": "ok",
     *   "list": [
     *     {
     *       "id": "68", "name": "等级0", "type": "title",
     *       "content": "静默的石头", "coin": "0",
     *       "rule": "{...}",
     *       "begin_time": "2021-01-01 00:00:00",
     *       "end_time": "2080-01-01 00:00:00",
     *       "created_at": "2021-02-22 12:13:45",
     *       "updated_at": null,
     *       "done": true
     *     }
     *   ]
     * }
     * </pre>
     *
     * @param json 原始JSON字符串
     * @return JmTaskList 对象
     */
    public static JmTaskList parseTaskList(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();

            String msg = optString(root, "msg", "");
            String status = optString(root, "status", "");

            List<JmTaskItem> items = new ArrayList<>();
            if (root.has("list") && root.get("list").isJsonArray()) {
                JsonArray listArray = root.getAsJsonArray("list");
                for (JsonElement elem : listArray) {
                    JsonObject node = elem.getAsJsonObject();
                    items.add(new JmTaskItem(
                            optString(node, "id", ""),
                            optString(node, "name", ""),
                            optString(node, "type", ""),
                            optString(node, "content", ""),
                            optString(node, "coin", ""),
                            optString(node, "rule", ""),
                            optString(node, "begin_time", ""),
                            optString(node, "end_time", ""),
                            optString(node, "created_at", ""),
                            optString(node, "updated_at", ""),
                            !node.has("done") || node.get("done").isJsonNull() ? false : node.get("done").getAsBoolean()
                    ));
                }
            }

            return new JmTaskList(msg, status, items);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse task list API JSON", e);
        }
    }

    /**
     * 解析每日签到状态，保留服务端的记录分组、日号和进度原文。
     *
     * @param json 解码后的签到状态 JSON
     * @return 当前活动及签到记录
     */
    public static JmDailyCheckInStatus parseDailyStatus(String json) {
        JsonObject root = parseActionData(json, "签到");
        Integer dailyId = parseDailyInteger(optString(root, "daily_id", null), "daily_id");
        if (dailyId == null) {
            throw new ParseResponseException("签到状态缺少 daily_id");
        }

        return new JmDailyCheckInStatus(dailyId,
                optString(root, "three_days_coin", "0"), optString(root, "three_days_exp", "0"),
                optString(root, "seven_days_coin", "0"), optString(root, "seven_days_exp", "0"),
                optString(root, "event_name", ""), optString(root, "background_pc", ""),
                optString(root, "background_phone", ""), optString(root, "currentProgress", ""),
                parseDailyRecords(root.get("record")),
                parseDailyInteger(optString(root, "makeup_used", null), "makeup_used"),
                parseDailyInteger(optString(root, "makeup_limit", null), "makeup_limit"),
                dailyBoolean(root, "makeup_available"));
    }

    private static List<List<JmDailyCheckInRecordItem>> parseDailyRecords(JsonElement records) {
        List<List<JmDailyCheckInRecordItem>> groups = new ArrayList<>();
        if (records == null || records.isJsonNull()) {
            return groups;
        }
        try {
            for (JsonElement group : records.getAsJsonArray()) {
                List<JmDailyCheckInRecordItem> days = new ArrayList<>();
                for (JsonElement item : group.getAsJsonArray()) {
                    JsonObject day = item.getAsJsonObject();
                    days.add(new JmDailyCheckInRecordItem(requiredDailyString(day, "date"),
                            dailyBoolean(day, "signed"),
                            Boolean.TRUE.equals(dailyBoolean(day, "bonus"))));
                }
                groups.add(days);
            }
        } catch (IllegalStateException e) {
            throw new ParseResponseException("签到记录结构异常", e);
        }
        return groups;
    }

    /**
     * 解析今日签到和补签回执。仅在消息明确表示成功时返回结果。
     *
     * @param json 解码后的签到回执 JSON
     * @return 原始消息及本次奖励
     */
    public static JmDailyCheckInResult parseDailyCheckInResult(String json) {
        String msg = requiredDailyString(parseActionData(json, "签到"), "msg");
        String text = msg.trim();
        if (text.contains("已签到过") || text.contains("已经签到过") || text.contains("已經簽到過")) {
            throw new ResponseException("签到失败: " + msg);
        }
        if ("签到成功".equals(text) || "簽到成功".equals(text) || "补签成功".equals(text)
                || "補簽成功".equals(text) || "補簽成功！獲得經驗".equals(text) || "补签成功！获得经验".equals(text)) {
            return new JmDailyCheckInResult(msg, null, null);
        }
        Matcher reward = DAILY_REWARD.matcher(text);
        if (!reward.matches()) {
            throw new ResponseException("无法确认签到成功: " + msg);
        }
        return new JmDailyCheckInResult(msg, parseDailyInteger(reward.group(1), "Jcoin"),
                parseDailyInteger(reward.group(2), "EXP"));
    }

    /**
     * 解析签到历史的年份选项，保留用于后续筛选的标题原文及顺序。
     */
    public static List<JmDailyCheckInOption> parseDailyCheckInOptions(String json) {
        JsonObject root = parseActionData(json, "获取签到年份选项");
        JsonElement list = root.get("list");
        if (list == null || !list.isJsonArray()) {
            throw new ParseResponseException("签到年份选项缺少有效的 list");
        }
        List<JmDailyCheckInOption> options = new ArrayList<>();
        for (JsonElement item : list.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                throw new ParseResponseException("签到年份选项格式异常");
            }
            options.add(new JmDailyCheckInOption(requiredDailyString(item.getAsJsonObject(), "title")));
        }
        return options;
    }

    /**
     * 解析签到月份列表，图片字段缺失或为 null 时保留空值。
     */
    public static List<JmDailyCheckInMonth> parseDailyCheckInMonths(String json) {
        JsonObject root = parseActionData(json, "获取签到月份列表");
        JsonElement list = root.get("list");
        if (list == null || !list.isJsonArray()) {
            throw new ParseResponseException("签到月份列表缺少有效的 list");
        }
        List<JmDailyCheckInMonth> months = new ArrayList<>();
        for (JsonElement item : list.getAsJsonArray()) {
            if (!item.isJsonObject()) {
                throw new ParseResponseException("签到月份条目格式异常");
            }
            JsonObject month = item.getAsJsonObject();
            JsonElement img = month.get("img");
            String image = null;
            if (img != null && !img.isJsonNull()) {
                if (!img.isJsonPrimitive() || !img.getAsJsonPrimitive().isString()) {
                    throw new ParseResponseException("签到月份条目的 img 必须是字符串或 null");
                }
                image = img.getAsString();
            }
            months.add(new JmDailyCheckInMonth(requiredDailyString(month, "id"),
                    requiredDailyString(month, "year"), requiredDailyString(month, "month"), image));
        }
        return months;
    }

    private static String requiredDailyString(JsonObject obj, String field) {
        JsonElement value = obj.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || StringUtils.isBlank(value.getAsString())) {
            throw new ParseResponseException("签到响应缺少有效的 " + field);
        }
        return value.getAsString();
    }

    private static Integer parseDailyInteger(String value, String field) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            throw new ParseResponseException("签到响应中的 " + field + " 不是有效整数", e);
        }
    }

    private static Boolean dailyBoolean(JsonObject obj, String field) {
        JsonElement value = obj.get(field);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new ParseResponseException("签到响应中的 " + field + " 不是布尔值");
        }
        return value.getAsBoolean();
    }

    /**
     * 解析每周必看列表的API JSON响应。
     * <p>
     * 响应格式：
     * <pre>
     * {
     *   "categories": [
     *     {"id": "237", "title": "", "time": "2026第236期04.24 - 04.17"},
     *     ...
     *   ],
     *   "type": [
     *     {"id": "hanman", "title": "韩漫"},
     *     ...
     *   ]
     * }
     * </pre>
     *
     * @param json 原始JSON字符串
     * @return JmWeeklyPicksList 对象
     */
    public static JmWeeklyPicksList parseWeeklyList(String json) {
        try {
            JsonObject root = parseActionData(json, "获取每周必看目录");
            if (!root.has("categories") || !root.has("type")) {
                throw new ParseResponseException("每周必看目录缺少期数或分栏");
            }

            List<JmWeeklyPicksCategory> categories = new ArrayList<>();
            for (JsonElement elem : root.get("categories").getAsJsonArray()) {
                JsonObject node = elem.getAsJsonObject();
                categories.add(new JmWeeklyPicksCategory(
                        optString(node, "id", ""),
                        optString(node, "title", ""),
                        optString(node, "time", "")
                ));
            }

            List<JmWeeklyPicksType> type = new ArrayList<>();
            for (JsonElement elem : root.get("type").getAsJsonArray()) {
                JsonObject node = elem.getAsJsonObject();
                String id = getString(node, "id");
                String title = getString(node, "title");
                // 空标题为占位分栏，保留服务端后续提供的有效分栏。
                if (StringUtils.isNotBlank(id) && StringUtils.isNotBlank(title)) {
                    type.add(new JmWeeklyPicksType(id, title));
                }
            }

            return new JmWeeklyPicksList(categories, type);
        } catch (IllegalStateException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse weekly list API JSON", e);
        }
    }

    /**
     * 解析每周必看筛选API JSON响应（{total, list}）
     *
     * @param json        原始JSON字符串
     * @param currentPage 请求的页码
     * @return 每周必看当前页，空页仍保留服务端总数
     */
    public static JmWeeklyPicksDetail parseWeeklyDetail(String json, int currentPage) {
        try {
            JsonObject root = parseActionData(json, "获取每周必看详情");
            if (!root.has("list") || !root.has("total") || !root.get("total").isJsonPrimitive()) {
                throw new ParseResponseException("每周必看详情缺少列表或总数");
            }
            int total = Integer.parseInt(root.get("total").getAsString());
            if (total < 0) {
                throw new ParseResponseException("每周必看总数不能为负数");
            }
            List<JmAlbumMeta> items = parseAlbumMetaList(root.get("list").getAsJsonArray());
            return new JmWeeklyPicksDetail(total, currentPage, items);
        } catch (IllegalStateException | NumberFormatException | ClassCastException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse weekly detail API JSON", e);
        }
    }

    /**
     * 解析提交评论/回复的API JSON响应
     *
     * @param json        API返回的JSON字符串
     * @param entityId    评论所属的实体ID
     * @param commentText 评论内容
     * @param username    当前用户名
     * @return 一个 JmComment 对象
     */
    public static JmComment parseCommentSubmitResult(String json, String entityId, String commentText, String username) {
        try {
            JsonObject jsonObject = JsonParser.parseString(json).getAsJsonObject();

            String msg = "";
            if (jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()) {
                msg = StringUtils.defaultIfBlank(jsonObject.get("msg").getAsString(), "");
            }

            String status = "";
            if (jsonObject.has("status") && !jsonObject.get("status").isJsonNull()) {
                status = StringUtils.defaultIfBlank(jsonObject.get("status").getAsString(), "");
            }

            if (!"ok".equalsIgnoreCase(status)) {
                throw new ResponseException("Failed to submit comment: " + msg);
            }

            return new JmComment("", "", username, commentText, "", "", "", entityId, "", List.of(), 0, 0);
        } catch (ResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse comment submit result API JSON", e);
        }
    }

    /**
     * 解析用户个人资料的API JSON响应
     *
     * @param json API返回的JSON字符串（已解密的 response.data）
     * @return 一个 JmUserProfile 对象
     */
    public static JmUserProfile parseUserProfile(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();

            return new JmUserProfile(
                    optString(obj, "username", ""),
                    optString(obj, "email", ""),
                    optString(obj, "nickName", ""),
                    optString(obj, "lastName", ""),
                    optString(obj, "firstName", ""),
                    optString(obj, "birthday", ""),
                    optString(obj, "relations", ""),
                    optString(obj, "sexuality", ""),
                    optString(obj, "website", ""),
                    optString(obj, "birthPlace", ""),
                    optString(obj, "city", ""),
                    optString(obj, "country", ""),
                    optString(obj, "occupation", ""),
                    optString(obj, "company", ""),
                    optString(obj, "school", ""),
                    optString(obj, "aboutMe", ""),
                    optString(obj, "infoHere", ""),
                    optString(obj, "collections", ""),
                    optString(obj, "ideal", ""),
                    optString(obj, "erogenic", ""),
                    optString(obj, "favorite", ""),
                    optString(obj, "hate", "")
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse user profile API JSON", e);
        }
    }

    private static String optString(JsonObject obj, String key, String defaultValue) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return defaultValue;
        }
        JsonElement el = obj.get(key);
        if (el.isJsonPrimitive()) {
            return el.getAsString();
        }
        return el.toString();
    }
}
