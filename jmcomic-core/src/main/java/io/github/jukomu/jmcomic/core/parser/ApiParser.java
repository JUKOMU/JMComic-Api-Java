package io.github.jukomu.jmcomic.core.parser;

import com.google.gson.*;
import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.util.JsonUtils;
import okhttp3.HttpUrl;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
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

    // == 漫画详情与章节解析 ==

    /**
     * 解析本子详情页 (Album Page) 的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmAlbum 对象
     */
    public static JmAlbum parseAlbum(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String albumId = StringUtils.defaultIfBlank(getString(obj, "id"), "");
            String name = StringUtils.defaultIfBlank(getString(obj, "name"), "");
            String addTime = StringUtils.defaultIfBlank(getString(obj, "addtime"), "");
            int pageCount = getInt(obj, "total_photos", 0);
            String description = StringUtils.defaultIfBlank(getString(obj, "description"), "");
            String likes = StringUtils.defaultIfBlank(getString(obj, "likes"), "0");
            String totalViews = StringUtils.defaultIfBlank(getString(obj, "total_views"), "0");
            int commentTotal = getInt(obj, "comment_total", 0);

            List<String> authors = getStringList(obj, "author");
            List<String> works = getStringList(obj, "works");
            List<String> actors = getStringList(obj, "actors");
            List<String> tags = getStringList(obj, "tags");
            List<JmAlbumMeta> relatedAlbums = parseAlbumMetaList(getArrayOrEmpty(obj, "related_list"));
            List<JmPhotoMeta> photoMetas = parsePhotoMetas(getArrayOrEmpty(obj, "series"), albumId, name);

            // series_id 为 0 表示单行本。
            String seriesId = StringUtils.defaultIfBlank(getString(obj, "series_id"), "0");
            boolean isFavorite = getBoolean(obj, "is_favorite");
            boolean liked = getBoolean(obj, "liked");
            boolean isAids = getBoolean(obj, "is_aids");
            String price = StringUtils.defaultIfBlank(getString(obj, "price"), "");
            String purchased = StringUtils.defaultIfBlank(getString(obj, "purchased"), "");
            String image = StringUtils.defaultIfBlank(getString(obj, "image"), "");

            // 本子详情不含阅读页的 scramble_id 和图片列表。
            return new JmAlbum(
                    albumId, name, description, "0", addTime,
                    pageCount, likes, totalViews, commentTotal, image,
                    parseCategoryMeta(obj, "category"),
                    parseCategoryMeta(obj, "category_sub"),
                    authors, works, actors, tags, relatedAlbums, photoMetas,
                    seriesId, "", isFavorite, liked, isAids,
                    Collections.emptyList(), price, purchased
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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String albumId = StringUtils.defaultIfBlank(getString(obj, "id"), "");
            String name = StringUtils.defaultIfBlank(getString(obj, "name"), "");
            String addTime = StringUtils.defaultIfBlank(getString(obj, "addtime"), "");
            String seriesId = StringUtils.defaultIfBlank(getString(obj, "series_id"), "0");
            String scrambleId = StringUtils.defaultIfBlank(
                    getString(obj, "scramble_id"), String.valueOf(JmConstants.SCRAMBLE_220980));
            int pageCount = getInt(obj, "total_page", 0);
            boolean isFavorite = getBoolean(obj, "is_favorite");
            boolean liked = getBoolean(obj, "liked");

            List<JmImage> images = buildImageList(albumId, scrambleId, getArrayOrEmpty(obj, "images"));
            List<JmPhotoMeta> photoMetas = parsePhotoMetas(getArrayOrEmpty(obj, "series"), albumId, name);

            // 阅读页只提供部分本子信息，作者和标签的格式与详情页不同。
            return new JmAlbum(
                    albumId, name, "", scrambleId, addTime,
                    pageCount, "0", "0", 0, "", null, null,
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(), photoMetas,
                    seriesId, "", isFavorite, liked, false, images, "", ""
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse comic_read API JSON", e);
        }
    }

    /**
     * 解析章节摘要。单章本的 series 为空时，以本子自身作为唯一章节。
     */
    private static List<JmPhotoMeta> parsePhotoMetas(JsonArray seriesArray, String albumId, String albumName) {
        if (seriesArray.isEmpty()) {
            return List.of(new JmPhotoMeta(albumId, albumName, 1));
        }

        List<JmPhotoMeta> photoMetas = new ArrayList<>(seriesArray.size());
        for (JsonElement item : seriesArray) {
            JsonObject node = item.getAsJsonObject();
            photoMetas.add(new JmPhotoMeta(
                    StringUtils.defaultIfBlank(getString(node, "id"), ""),
                    StringUtils.defaultIfBlank(getString(node, "name"), ""),
                    getInt(node, "sort", 0)
            ));
        }
        return photoMetas;
    }

    /**
     * 从章节页面提取 scramble_id，未匹配时使用默认值。
     */
    public static String parsePhotoScrambleId(String html) {
        Matcher matcher = Pattern.compile("var scramble_id = (\\d+);").matcher(html);
        return matcher.find() ? matcher.group(1) : String.valueOf(JmConstants.SCRAMBLE_220980);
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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String photoId = StringUtils.defaultIfBlank(getString(obj, "id"), "");
            String name = StringUtils.defaultIfBlank(getString(obj, "name"), "");
            String seriesId = StringUtils.defaultIfBlank(getString(obj, "series_id"), "");

            JsonArray series = getArrayOrEmpty(obj, "series");
            boolean isSingleAlbum = series.size() <= 1 && !photoId.equals(seriesId);
            if (isSingleAlbum) {
                seriesId = photoId;
            }

            // 章节接口用空白字符分隔标签。
            String tagsString = getString(obj, "tags");
            List<String> tags = StringUtils.isBlank(tagsString)
                    ? Collections.emptyList()
                    : List.of(tagsString.trim().split("\\s+"));
            List<JmImage> images = buildImageList(photoId, scrambleId, getArrayOrEmpty(obj, "images"));

            return new JmPhoto(
                    photoId, name, seriesId, scrambleId,
                    parsePhotoSortOrder(series, photoId), "", tags, images, isSingleAlbum
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse photo API JSON", e);
        }
    }

    /**
     * 从章节列表读取当前章节的排序，未匹配或缺少排序时返回 1。
     */
    private static int parsePhotoSortOrder(JsonArray seriesArray, String currentPhotoId) {
        for (JsonElement item : seriesArray) {
            JsonObject node = item.getAsJsonObject();
            if (currentPhotoId.equals(getString(node, "id"))) {
                return getInt(node, "sort", 1);
            }
        }
        return 1;
    }

    /**
     * 按原始顺序构建图片列表，同一章节的所有图片共用一个域名。
     *
     * @param photoId     章节 ID
     * @param scrambleId  图片解密的 scramble ID
     * @param imagesArray 文件名或包含 image 字段的对象数组
     */
    private static List<JmImage> buildImageList(String photoId, String scrambleId, JsonArray imagesArray) {
        String imageDomain = randomImageDomain();
        if (imagesArray.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmImage> images = new ArrayList<>(imagesArray.size());
        int sortOrder = 1;
        for (JsonElement item : imagesArray) {
            String filename = null;
            if (item.isJsonPrimitive()) {
                filename = item.getAsString();
            } else if (item.isJsonObject()) {
                filename = getString(item.getAsJsonObject(), "image");
            }
            if (filename == null) {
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
            String url = String.format("%s%s/media/photos/%s/%s",
                    JmConstants.PROTOCOL_HTTPS, imageDomain, photoId, filename);
            images.add(new JmImage(photoId, scrambleId, filename, url, queryParams, sortOrder++));
        }
        return images;
    }

    /**
     * 解析本子下载信息的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmAlbumDownloadInfo 对象
     */
    public static JmAlbumDownloadInfo parseAlbumDownloadInfo(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            return new JmAlbumDownloadInfo(
                    getString(obj, "title"),
                    getString(obj, "fileSize"),
                    getString(obj, "download_url"),
                    getString(obj, "img_url")
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse album download info API JSON", e);
        }
    }

    // == 搜索、分类、连载与推荐解析 ==

    /**
     * 解析搜索或分类列表页 (Search/Category Page) 的API JSON响应。
     *
     * @param json        API返回的JSON字符串。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parseSearchPage(String json, int currentPage) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String error = getString(obj, "error");
            if (error != null) {
                throw new ParseResponseException("API returned error: " + error);
            }

            // 精确匹配 ID 时仅返回重定向目标，由客户端查询本子详情。
            String redirectAid = getString(obj, "redirect_aid");
            if (StringUtils.isNotEmpty(redirectAid)) {
                JmAlbumMeta meta = new JmAlbumMeta(redirectAid, "", Collections.emptyList(), Collections.emptyList());
                return new JmSearchPage(1, 1, 1, List.of(meta));
            }

            int totalItems = getInt(obj, "total", 0);
            int totalPages = calculateTotalPages(totalItems, JmConstants.PAGE_SIZE_SEARCH);
            List<JmAlbumMeta> content = parseAlbumMetaList(getArrayOrEmpty(obj, "content"));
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
     * @param json        连载列表的 JSON 数据
     * @param currentPage 从 1 开始的请求页码
     * @return 保留请求页码的连载列表
     * @throws ParseResponseException 接口返回其他错误或列表数据格式异常
     */
    public static JmSearchPage parseSerializationPage(String json, int currentPage) {
        try {
            JsonElement root = JsonParser.parseString(json);
            if (root.isJsonArray() && root.getAsJsonArray().isEmpty()) {
                return new JmSearchPage(currentPage, 0, 0, Collections.emptyList());
            }
            JsonObject obj = root.getAsJsonObject();
            JsonElement error = getField(obj, "error");
            if (error != null) {
                String message = error.getAsJsonPrimitive().getAsString();
                if ("沒有資料".equals(message) || "没有资料".equals(message)) {
                    return new JmSearchPage(currentPage, 0, 0, Collections.emptyList());
                }
                throw new ParseResponseException("API returned error: " + message);
            }

            JsonElement list = obj.get("list");
            JsonElement total = obj.get("total");
            if (list == null || !list.isJsonArray() || total == null || !total.isJsonPrimitive()) {
                throw new ParseResponseException("Invalid serialization list or total");
            }
            int totalItems = Integer.parseInt(total.getAsString());
            if (totalItems < 0) {
                throw new ParseResponseException("Invalid serialization total: " + totalItems);
            }
            int totalPages = calculateTotalPages(totalItems, JmConstants.PAGE_SIZE_SERIALIZATION);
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
     * @param json        API返回的JSON字符串（裸数组）。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parseLatestList(String json, int currentPage) {
        try {
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            List<JmAlbumMeta> list = parseAlbumMetaList(array);
            int totalItems = list.size();
            int totalPages = currentPage;
            // 当返回数据量等于页大小时，至少多给一页，让调用方知道可能还有更多
            if (totalItems >= JmConstants.PAGE_SIZE_SEARCH) {
                totalPages++;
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
     * @param json API 返回的 JSON 字符串
     * @return 观看历史列表（List of JmAlbumMeta）
     */
    public static List<JmAlbumMeta> parseHistoryList(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String error = getString(obj, "error");
            if (error != null) {
                throw new ParseResponseException("API returned error: " + error);
            }
            return parseAlbumMetaList(getArrayOrEmpty(obj, "list"));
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
     * @param json API返回的JSON字符串（裸数组）。
     * @return 一个 JmAlbumMeta 列表。
     */
    public static List<JmAlbumMeta> parseRandomRecommendList(String json) {
        try {
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            return parseAlbumMetaList(array);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse random recommend API JSON", e);
        }
    }

    /**
     * 解析首页推荐栏分类 (Promote) 的API JSON响应。
     * 该接口返回裸 JSON 数组 [{...}, {...}]，每个元素包含 id, title, slug, type, filter_val, content。
     *
     * @param json API返回的JSON字符串。
     * @return JmPromoteCategory 列表。
     */
    public static List<JmPromoteCategory> parsePromote(String json) {
        try {
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            List<JmPromoteCategory> result = new ArrayList<>(array.size());
            for (JsonElement item : array) {
                JsonObject node = item.getAsJsonObject();
                List<Map> content = JsonUtils.getGson().fromJson(node.get("content").getAsJsonArray(), List.class);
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
     * @param json        API返回的JSON字符串。
     * @param currentPage 当前页码。
     * @return 一个 JmSearchPage 对象。
     */
    public static JmSearchPage parsePromoteList(String json, int currentPage) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int totalItems = getInt(obj, "total", 0);
            int totalPages = calculateTotalPages(totalItems, JmConstants.PAGE_SIZE_PROMOTE);
            List<JmAlbumMeta> content = parseAlbumMetaList(getArrayOrEmpty(obj, "list"));
            return new JmSearchPage(currentPage, totalItems, totalPages, content);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse promote list API JSON", e);
        }
    }

    /**
     * 解析分类列表的API JSON响应。
     * 该接口返回结构为 {"categories": [...], "blocks": [...]}。
     *
     * @param json API返回的JSON字符串。
     * @return 一个 JmCategoryList 对象。
     */
    public static JmCategoryList parseCategoryList(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            List<JmCategoryListItem> categories = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(obj, "categories")) {
                JsonObject node = item.getAsJsonObject();
                String id = getTextOrEmpty(node.get("id"));
                String name = StringUtils.defaultIfBlank(getString(node, "name"), "");
                String slug = StringUtils.defaultIfBlank(getString(node, "slug"), "");
                String type = StringUtils.defaultIfBlank(getString(node, "type"), null);
                String totalAlbums = StringUtils.defaultIfBlank(getText(node, "total_albums", null), "0");

                List<JmSubCategoryItem> subCategories = new ArrayList<>();
                for (JsonElement subItem : getArrayOrEmpty(node, "sub_categories")) {
                    JsonObject subNode = subItem.getAsJsonObject();
                    subCategories.add(new JmSubCategoryItem(
                            getTextOrEmpty(subNode.get("CID")),
                            StringUtils.defaultIfBlank(getString(subNode, "name"), ""),
                            StringUtils.defaultIfBlank(getString(subNode, "slug"), "")
                    ));
                }
                categories.add(new JmCategoryListItem(id, name, slug, type, totalAlbums, subCategories));
            }

            List<JmCategoryBlock> blocks = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(obj, "blocks")) {
                JsonObject node = item.getAsJsonObject();
                String title = StringUtils.defaultIfBlank(getString(node, "title"), "");
                blocks.add(new JmCategoryBlock(title, getStringList(node, "content")));
            }

            return new JmCategoryList(categories, blocks);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse category list API JSON", e);
        }
    }

    /**
     * 解析本子摘要列表，兼容单个作者字符串和作者数组。
     */
    private static List<JmAlbumMeta> parseAlbumMetaList(JsonArray array) {
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmAlbumMeta> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            JsonElement author = node.get("author");
            List<String> authors;
            if (author != null && author.isJsonPrimitive() && author.getAsJsonPrimitive().isString()) {
                authors = new ArrayList<>(1);
                authors.add(author.getAsString());
            } else {
                authors = getStringList(node, "author");
            }

            results.add(new JmAlbumMeta(
                    StringUtils.defaultIfBlank(getString(node, "id"), ""),
                    StringUtils.defaultIfBlank(getString(node, "name"), ""),
                    authors,
                    Collections.emptyList(),
                    StringUtils.defaultIfBlank(getString(node, "description"), ""),
                    StringUtils.defaultIfBlank(getString(node, "image"), ""),
                    parseCategoryMeta(node, "category"),
                    parseCategoryMeta(node, "category_sub")
            ));
        }
        return results;
    }

    /**
     * 解析本子的主分类或子分类，未提供分类时返回 null。
     */
    private static JmCategoryMeta parseCategoryMeta(JsonObject node, String fieldName) {
        JsonElement value = getField(node, fieldName);
        if (value == null) {
            return null;
        }
        JsonObject category = value.getAsJsonObject();
        return new JmCategoryMeta(getString(category, "id"), getString(category, "title"));
    }

    // == 收藏夹与标签解析 ==

    /**
     * 解析用户收藏夹页面 (Favorite Page) 的API JSON响应。
     *
     * @param json  API返回的JSON字符串。
     * @param query 收藏夹参数
     * @return 一个 JmFavoritePage 对象。
     */
    public static JmFavoritePage parseFavoritePage(String json, FavoriteQuery query) {
        JsonObject obj = parseActionData(json, "获取收藏列表");
        try {
            int totalItems = getInt(obj, "total", 0);
            int totalPages = calculateTotalPages(totalItems, JmConstants.PAGE_SIZE_FAVORITE);

            Map<String, String> folderList = new HashMap<>();
            folderList.put("0", "全部");
            for (JsonElement item : getArrayOrEmpty(obj, "folder_list")) {
                JsonObject node = item.getAsJsonObject();
                String fid = getString(node, "FID");
                if (StringUtils.isNotBlank(fid)) {
                    String name = StringUtils.defaultIfBlank(getString(node, "name"), "");
                    folderList.putIfAbsent(fid, name);
                }
            }

            List<JmAlbumMeta> content = parseAlbumMetaList(getArrayOrEmpty(obj, "list"));
            String folderName = folderList.get(String.valueOf(query.getFolderId()));
            return new JmFavoritePage(folderName, query.getFolderId(), query.getPage(),
                    totalItems, totalPages, content, folderList);
        } catch (IllegalStateException | NumberFormatException | ClassCastException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse favorite API JSON", e);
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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String status = StringUtils.defaultIfBlank(getString(obj, "status"), "");
            String msg = StringUtils.defaultIfBlank(getString(obj, "msg"), "");
            return new JmFavoriteFolderResult(status, msg);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse favorite folder result API JSON", e);
        }
    }

    /**
     * 解析收藏标签列表的API JSON响应。
     * 该接口返回结构为 {"list": [{"tag": "...", "updated_at": "..."}, ...]}。
     *
     * @param json API返回的JSON字符串。
     * @return 一个 JmTagFavorite 列表。
     */
    public static List<JmTagFavorite> parseTagFavoriteList(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            List<JmTagFavorite> result = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(obj, "list")) {
                JsonObject node = item.getAsJsonObject();
                result.add(new JmTagFavorite(
                        StringUtils.defaultIfBlank(getString(node, "tag"), ""),
                        StringUtils.defaultIfBlank(getString(node, "updated_at"), "")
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
                saved.add(requireNonBlankString(item, "屏蔽标签名称无效"));
            }
            for (JsonElement item : root.get("tag_list").getAsJsonArray()) {
                JsonObject node = item.getAsJsonObject();
                tags.add(new JmTagBlock(
                        requireNonBlankString(node.get("tag"), "屏蔽标签名称无效"),
                        requireNonBlankString(node.get("tag_label"), "屏蔽标签名称无效"),
                        parseTagFlag(node, "blocked")
                ));
            }
            return new JmTagBlockStatus(
                    parseTagFlag(root, "editable"), parseTagFlag(root, "unlocked"),
                    Integer.parseInt(root.get("level").getAsString()), parseTagFlag(root, "level_ok"),
                    getString(root, "lock_reason"), getString(root, "last_confirm_at"),
                    getString(root, "next_editable_at"), getString(root, "confirm_next_preview"),
                    getString(root, "updated_at_display"), saved, tags);
        } catch (IllegalStateException | NumberFormatException | UnsupportedOperationException e) {
            throw new ParseResponseException("标签屏蔽表单格式异常", e);
        }
    }

    /**
     * 表单权限和标签状态可能使用布尔值或 0、1 表示。
     */
    private static boolean parseTagFlag(JsonObject node, String field) {
        String value = getString(node, field);
        if ("1".equals(value) || "true".equals(value)) {
            return true;
        }
        if ("0".equals(value) || "false".equals(value)) {
            return false;
        }
        throw new ParseResponseException("标签屏蔽状态无效: " + field);
    }

    // == 评论与投票解析 ==

    /**
     * 解析评论列表的API JSON响应
     *
     * @param json API返回的JSON字符串，格式: {"list": [...], "total": N}
     * @return 一个 JmCommentList 对象
     */
    public static JmCommentList parseCommentList(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int total = getInt(obj, "total", 0);
            List<JmComment> comments = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(obj, "list")) {
                comments.add(parseForumComment(item.getAsJsonObject(), "", "", "", ""));
            }

            return new JmCommentList(total, comments);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse comment list API JSON", e);
        }
    }

    /**
     * 解析论坛评论。嵌套回复缺少作品或章节 ID 时，逐项继承父评论已解析的归属。
     */
    private static JmComment parseForumComment(JsonObject node, String parentAid, String parentBid,
                                               String parentNid, String parentNcid) {
        String cid = getTextOrEmpty(node.get("CID"));
        String userId = getTextOrEmpty(node.get("UID"));
        String nickname = getTextOrEmpty(node.get("nickname"));
        String username = StringUtils.defaultIfBlank(getText(node, "username", null), nickname);
        String contentHtml = getTextOrEmpty(node.get("content"));
        String content = extractCommentContent(contentHtml);
        String addTime = getTextOrEmpty(node.get("addtime"));
        String avatarUrl = parseCommentAvatarUrl(node);
        JmCommentExpInfo expInfo = parseCommentExpInfo(node.get("expinfo"));
        String aid = StringUtils.defaultIfBlank(getText(node, "AID", null), parentAid);
        String bid = StringUtils.defaultIfBlank(getText(node, "BID", null), parentBid);
        String nid = StringUtils.defaultIfBlank(getText(node, "NID", null), parentNid);
        String ncid = StringUtils.defaultIfBlank(getText(node, "NCID", null), parentNcid);
        String name = getTextOrEmpty(node.get("name"));
        String gender = getTextOrEmpty(node.get("gender"));
        String updateAt = getTextOrEmpty(node.get("update_at"));
        String parentCommentId = getTextOrEmpty(node.get("parent_CID"));
        boolean spoiler = "2".equals(getTextOrEmpty(node.get("spoiler")));

        int likes = NumberUtils.toInt(getString(node, "likes"));
        int voteUp = getInt(node, "vote_up", 0);
        int voteDown = getInt(node, "vote_down", 0);

        List<JmComment> replies = new ArrayList<>();
        for (JsonElement reply : getArrayOrEmpty(node, "replys")) {
            replies.add(parseForumComment(reply.getAsJsonObject(), aid, bid, nid, ncid));
        }

        return new JmComment(
                cid, userId, username, nickname, content, contentHtml, addTime, avatarUrl,
                expInfo.raw(), expInfo, aid, bid, nid, ncid, name, likes, gender,
                updateAt, parentCommentId, spoiler, replies, voteUp, voteDown
        );
    }

    /**
     * 将论坛和小说评论中的头像文件名拼成完整地址，未提供头像时返回空字符串。
     */
    private static String parseCommentAvatarUrl(JsonObject node) {
        String photo = getText(node, "photo", "");
        return StringUtils.isNotBlank(photo)
                ? JmConstants.PROTOCOL_HTTPS + randomImageDomain() + "/media/users/" + photo
                : "";
    }

    /**
     * 从评论 HTML 中提取纯文本。
     */
    private static String extractCommentContent(String html) {
        if (StringUtils.isBlank(html)) {
            return "";
        }
        return StringUtils.defaultIfBlank(Jsoup.parseBodyFragment(html).text(), "");
    }

    /**
     * 保留等级信息的原始文本，服务端返回对象时同时解析等级和徽章。
     */
    private static JmCommentExpInfo parseCommentExpInfo(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return JmCommentExpInfo.empty(getTextOrEmpty(element));
        }

        JsonObject obj = element.getAsJsonObject();
        List<String> badges = new ArrayList<>();
        for (JsonElement badge : getArrayOrEmpty(obj, "badges")) {
            badges.add(getTextOrEmpty(badge));
        }

        return new JmCommentExpInfo(
                obj.toString(),
                getTextOrEmpty(obj.get("level_name")),
                parseCommentInteger(getText(obj, "level", null)),
                parseCommentInteger(getText(obj, "nextLevelExp", null)),
                getTextOrEmpty(obj.get("exp")),
                parseCommentDouble(getText(obj, "expPercent", null)),
                getTextOrEmpty(obj.get("uid")),
                badges
        );
    }

    /**
     * 评论等级和升级经验缺失时返回 null，非空但无法解析时按 0 处理。
     */
    private static Integer parseCommentInteger(String value) {
        return StringUtils.isBlank(value) ? null : NumberUtils.toInt(value);
    }

    /**
     * 评论经验百分比缺失或格式无效时返回 null。
     */
    private static Double parseCommentDouble(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return null;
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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String status = StringUtils.defaultIfBlank(getString(obj, "status"), "");
            String msg = StringUtils.defaultIfBlank(getString(obj, "msg"), "");
            int voteUp = getInt(obj, "vote_up", 0);
            int voteDown = getInt(obj, "vote_down", 0);
            return new JmVoteResult(status, msg, voteUp, voteDown);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse vote result API JSON", e);
        }
    }

    /**
     * 解析发表本子评论的回执。
     *
     * @param json        API返回的JSON字符串
     * @param entityId    本子ID
     * @param commentText 评论内容
     * @param username    当前用户名
     * @return 一个 JmComment 对象
     */
    public static JmComment parseCommentSubmitResult(String json, String entityId, String commentText, String username) {
        return parseCommentSubmitResult(json, Map.of("aid", entityId, "comment", commentText), username);
    }

    /**
     * 解析移动端评论回执。新评论 ID 只读取响应中的 cid，缺失时留空。
     * 所属作品和章节取自提交表单，表单中的 comment_id 表示父评论 ID。
     */
    public static JmComment parseCommentSubmitResult(String json, Map<String, String> fields, String username) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            if (!"ok".equalsIgnoreCase(getString(obj, "status"))) {
                throw new ResponseException("Failed to submit comment: " + getString(obj, "msg", ""));
            }

            // 本子顶层评论使用 comment_id=0，回复才有父评论。
            String parentId = fields.getOrDefault("comment_id", "");
            if ("0".equals(parentId)) {
                parentId = "";
            }
            String cid = getString(obj, "cid");
            if (StringUtils.isBlank(cid) || "0".equals(cid) || cid.equals(parentId)) {
                cid = "";
            }

            return new JmComment(
                    cid, "", username, "", fields.get("comment"), "", "", "",
                    "", JmCommentExpInfo.empty(""), fields.getOrDefault("aid", ""), fields.getOrDefault("bid", ""),
                    fields.getOrDefault("nid", ""), fields.getOrDefault("ncid", ""), "", 0, "",
                    "", parentId, false, List.of(), 0, 0
            );
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse comment submit result API JSON", e);
        }
    }

    // == 小说解析 ==

    /**
     * 解析小说列表/搜索的API JSON响应
     */
    public static JmNovelPage parseNovelPage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int total = getInt(obj, "total", 0);
            List<JmNovelMeta> list = parseNovelMetaList(getArrayOrEmpty(obj, "list"));
            return new JmNovelPage(total, list);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse novel page API JSON", e);
        }
    }

    /**
     * 解析小说摘要，保留服务端未提供收藏状态时的 null。
     */
    private static List<JmNovelMeta> parseNovelMetaList(JsonArray array) {
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelMeta> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            results.add(new JmNovelMeta(
                    getString(node, "id", ""),
                    getString(node, "name", ""),
                    getString(node, "author", ""),
                    getString(node, "image", ""),
                    getBoolean(node, "liked"),
                    getNullableBoolean(node, "is_favorite"),
                    getLong(node, "update_at", 0L),
                    getString(node, "likes", "0"),
                    getString(node, "last_chapter_index", ""),
                    getString(node, "last_chapter_title", "")
            ));
        }
        return results;
    }

    /**
     * 根据小说收藏响应和查询条件构造当前页。
     *
     * @param json  API 返回的 JSON 字符串
     * @param query 收藏查询条件
     * @return 小说收藏夹分页结果
     */
    public static JmNovelFavoritePage parseNovelFavoritePage(String json, FavoriteQuery query) {
        JsonObject obj = parseActionData(json, "获取小说收藏列表");
        try {
            // total 是收藏总数，count 仅表示本页条数。
            int totalItems = getInt(obj, "total", 0);
            int totalPages = calculateTotalPages(totalItems, JmConstants.PAGE_SIZE_FAVORITE);

            Map<String, String> folderList = new LinkedHashMap<>();
            folderList.put("0", "全部");
            for (JsonElement item : getArrayOrEmpty(obj, "folder_list")) {
                JsonObject node = item.getAsJsonObject();
                String fid = getString(node, "FID");
                if (StringUtils.isNotBlank(fid)) {
                    String name = StringUtils.defaultIfBlank(getString(node, "name"), "");
                    folderList.putIfAbsent(fid, name);
                }
            }

            List<JmNovelMeta> content = parseNovelMetaList(getArrayOrEmpty(obj, "list"));
            String folderName = folderList.get(String.valueOf(query.getFolderId()));
            return new JmNovelFavoritePage(folderName, query.getFolderId(), query.getPage(),
                    totalItems, totalPages, content, folderList);
        } catch (IllegalStateException | NumberFormatException | ClassCastException | UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse novel favorites page API JSON", e);
        }
    }

    /**
     * 解析小说详情的API JSON响应
     *
     * @param json API返回的JSON字符串
     * @return 一个 JmNovelDetail 对象
     */
    public static JmNovelDetail parseNovelDetail(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();

            String id = getText(obj, "id", "");
            String seriesId = getText(obj, "series_id", "");
            String name = getText(obj, "name", "");
            String images = getText(obj, "images", "");
            long addTime = getLong(obj, "addtime", 0L);
            String description = getText(obj, "description", "");
            String totalViews = getText(obj, "total_views", "0");
            String likes = getText(obj, "likes", "0");
            String isEnd = getText(obj, "is_end", "0");
            String serialStatus = getText(obj, "serial_status", "");
            String author = getText(obj, "author", "");
            List<String> tags = getStringList(obj, "tags");
            boolean liked = getBoolean(obj, "liked");
            Boolean isFavorite = getNullableBoolean(obj, "is_favorite");

            List<JmNovelChapterMeta> series = parseNovelChapterMetaList(getArrayOrEmpty(obj, "series"));
            List<JmRelatedNovel> relatedList = parseRelatedNovelList(getArrayOrEmpty(obj, "related_list"));
            // 小说详情的 comment_total 存放评论列表。
            List<JmNovelComment> commentTotal = parseNovelCommentList(getArrayOrEmpty(obj, "comment_total"));

            return new JmNovelDetail(
                    id, seriesId, name, images, addTime, description,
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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            long ncid = getLong(obj, "ncid", 0L);
            String nid = getText(obj, "nid", "");
            String name = getText(obj, "name", "");
            String title = getText(obj, "title", "");
            String content = getText(obj, "content", "");

            // 将HTML内容解码为纯文本，同时保留段落/换行结构
            String contentText = "";
            if (!content.isEmpty()) {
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
                // 合并多余的空行，保留段落间隔。
                contentText = text.replaceAll("\n{3,}", "\n\n").trim();
            }

            String lastChapterTitle = getText(obj, "last_chapter_title", "");
            String totalFavorites = getText(obj, "total_favorites", "0");
            String totalViews = getText(obj, "total_views", "0");
            String totalLikes = getText(obj, "total_likes", "0");
            String addTime = getText(obj, "addtime", "");
            String adddt = getText(obj, "adddt", "");
            boolean liked = getBoolean(obj, "liked");
            Boolean isFavorite = getNullableBoolean(obj, "is_favorite");
            List<JmRelatedNovel> relatedList = parseRelatedNovelList(getArrayOrEmpty(obj, "related_list"));

            return new JmNovelChapter(
                    ncid, nid, name, title, content, contentText, lastChapterTitle,
                    totalFavorites, totalViews, totalLikes, addTime, adddt,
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
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelChapterMeta> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String ncid = getText(node, "NCID", "");
            String title = getText(node, "title", "");
            String sort = getText(node, "sort", "");
            String createdAt = getText(node, "created_at", "");
            String status = getText(node, "status", "");
            String onAt = getText(node, "on_at", "");
            String buyNc = getText(node, "buy_nc", "0");
            String isNeedBuyNc = getText(node, "is_need_buy_nc", "0");
            String isNeedLogin = getText(node, "is_need_login", "0");
            String id = getText(node, "id", "");
            String name = getText(node, "name", "");
            boolean isNew = getBoolean(node, "new");
            boolean purchased = getBoolean(node, "purchased");

            results.add(new JmNovelChapterMeta(
                    ncid, title, sort, createdAt, status, onAt, buyNc,
                    isNeedBuyNc, isNeedLogin, id, name, isNew, purchased
            ));
        }
        return results;
    }

    /**
     * 解析相关小说列表（related_list 字段）
     */
    private static List<JmRelatedNovel> parseRelatedNovelList(JsonArray array) {
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmRelatedNovel> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String id = getText(node, "id", "");
            String name = getText(node, "name", "");
            String author = getText(node, "author", "");
            // related_list 中 image 和 pic_s 都是封面URL，优先用 image
            String image = getText(node, "image", "");
            if (image.isEmpty()) {
                image = getText(node, "pic_s", "");
            }

            long chapterUpdateAt = getLong(node, "chapter_update_at", 0L);
            String updateAt = getText(node, "update_at", "");
            String lastChapterIndex = getText(node, "last_chapter_index", "");
            String lastChapterTitle = getText(node, "last_chapter_title", "");
            String likes = getText(node, "likes", "0");
            Boolean isFavorite = getNullableBoolean(node, "is_favorite");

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
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmNovelComment> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();

            String commentId = getText(node, "CID", "");
            String novelId = getText(node, "NID", "");
            String chapterId = getText(node, "NCID", "");
            String userId = getText(node, "UID", "");
            String comment = getText(node, "comment", "");
            long addTime = getLong(node, "addtime", 0L);
            String likes = getText(node, "likes", "0");
            String status = getText(node, "status", "");
            String username = getText(node, "username", "");
            String nickname = getText(node, "nickname", "");
            String avatarUrl = parseCommentAvatarUrl(node);
            String gender = getText(node, "gender", "");
            String updateAt = getText(node, "update_at", "0");
            String pinning = getText(node, "pinning", "0");
            String contentHtml = getText(node, "content", "");
            String spoiler = getText(node, "spoiler", "0");

            results.add(new JmNovelComment(
                    commentId, novelId, chapterId, userId, comment, addTime,
                    likes, status, username, nickname, avatarUrl, gender,
                    updateAt, pinning, contentHtml, spoiler
            ));
        }
        return results;
    }

    // == 创作者解析 ==

    /**
     * 解析创作者/作者列表的API JSON响应
     */
    public static JmCreatorPage parseCreatorPage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int total = getInt(obj, "total", 0);
            List<JmCreatorMeta> list = parseCreatorMetaList(getArrayOrEmpty(obj, "content"));
            return new JmCreatorPage(total, list);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator page API JSON", e);
        }
    }

    /**
     * 解析创作者摘要，未提供 author_name 时读取 name。
     */
    private static List<JmCreatorMeta> parseCreatorMetaList(JsonArray array) {
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmCreatorMeta> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            String id = getString(node, "id", "");
            String name = getString(node, "author_name");
            if (name == null) {
                name = getString(node, "name", "");
            }
            results.add(new JmCreatorMeta(
                    id, name,
                    getString(node, "background_image", ""),
                    getString(node, "update_date", ""),
                    getString(node, "author_avatar", "")
            ));
        }
        return results;
    }

    /**
     * 解析创作者作品列表的API JSON响应
     */
    public static JmCreatorWorkPage parseCreatorWorkPage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            int total = Integer.parseInt(getString(obj, "total", "0"));
            List<JmCreatorWorkMeta> list = parseCreatorWorkMetaList(getArrayOrEmpty(obj, "content"));
            Map<String, Object> filters = parseCreatorFilters(obj);
            return new JmCreatorWorkPage(total, list, filters);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work page API JSON", e);
        }
    }

    /**
     * 解析作品摘要，未提供 name 时读取 work_title。
     */
    private static List<JmCreatorWorkMeta> parseCreatorWorkMetaList(JsonArray array) {
        if (array.isEmpty()) {
            return Collections.emptyList();
        }

        List<JmCreatorWorkMeta> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            String id = getString(node, "id", "");
            String name = getString(node, "name");
            if (name == null) {
                name = getString(node, "work_title", "");
            }
            results.add(new JmCreatorWorkMeta(
                    id, name,
                    getString(node, "work_image", ""),
                    getString(node, "platform_name", ""),
                    getString(node, "work_date", ""),
                    getString(node, "author_name", ""),
                    getString(node, "author_id", "")
            ));
        }
        return results;
    }

    /**
     * 解析创作者个人作品列表页（作者详情 + 关联作品）的API JSON响应
     *
     * @param json API返回的JSON字符串（data层）
     * @return JmCreatorAuthorWorksPage 对象
     */
    public static JmCreatorAuthorWorksPage parseCreatorAuthorWorksPage(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String workTitle = getString(obj, "work_title", "");
            String authorName = getString(obj, "author_name", "");
            String workDate = getString(obj, "work_date", "");
            String authorAvatar = getString(obj, "author_avatar", "");
            String backgroundImage = getString(obj, "background_image", "");

            List<JmCreatorSponsor> sponsors = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(obj, "sponsor")) {
                JsonObject node = item.getAsJsonObject();
                sponsors.add(new JmCreatorSponsor(
                        getString(node, "platform_url", ""),
                        getString(node, "platform_name", "")
                ));
            }
            List<JmCreatorRelatedWork> relatedWorks = parseCreatorRelatedWorks(getArrayOrEmpty(obj, "related_works"));
            Map<String, Object> filters = parseCreatorFilters(obj);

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
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            return new JmCreatorWorkInfo(
                    getString(obj, "work_date", ""),
                    getString(obj, "author_name", ""),
                    getString(obj, "work_title", ""),
                    parseCreatorRelatedWorks(getArrayOrEmpty(obj, "related_works"))
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work info API JSON", e);
        }
    }

    /**
     * 解析作者主页和作品弹窗中的关联作品列表。
     */
    private static List<JmCreatorRelatedWork> parseCreatorRelatedWorks(JsonArray array) {
        List<JmCreatorRelatedWork> results = new ArrayList<>(array.size());
        for (JsonElement item : array) {
            JsonObject node = item.getAsJsonObject();
            results.add(new JmCreatorRelatedWork(
                    getString(node, "id", ""),
                    getString(node, "work_image", ""),
                    getString(node, "work_title", ""),
                    getString(node, "work_date", ""),
                    getString(node, "platform_name", "")
            ));
        }
        return results;
    }

    /**
     * 解析作品筛选条件。数组保留列表结构，其他值转为文本，JSON null 保留为字符串 "null"。
     */
    private static Map<String, Object> parseCreatorFilters(JsonObject obj) {
        Map<String, Object> filters = new HashMap<>();
        JsonElement element = obj.get("filters");
        if (element == null || !element.isJsonObject()) {
            return filters;
        }

        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            JsonElement value = entry.getValue();
            if (value.isJsonArray()) {
                List<String> values = new ArrayList<>();
                for (JsonElement item : value.getAsJsonArray()) {
                    values.add(toText(item, "null"));
                }
                filters.put(entry.getKey(), values);
            } else {
                filters.put(entry.getKey(), toText(value, "null"));
            }
        }
        return filters;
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
            String id = getString(obj, "id", "");
            String name = getString(obj, "name", "");
            int totalPage = getInt(obj, "total_page", 0);
            String content = getString(obj, "content", "");
            long addTime = getLong(obj, "addtime", 0L);
            String adddt = getString(obj, "adddt", "");

            // images 可以缺失，提供时必须是数组。
            List<JmCreatorWorkDetail.Image> images = new ArrayList<>();
            JsonElement imageList = getField(obj, "images");
            if (imageList != null) {
                for (JsonElement item : imageList.getAsJsonArray()) {
                    JsonObject node = item.getAsJsonObject();
                    images.add(new JmCreatorWorkDetail.Image(
                            getInt(node, "page", 0),
                            getString(node, "image", "")
                    ));
                }
            }

            return new JmCreatorWorkDetail(id, name, totalPage, images, content, addTime, adddt);
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse creator work detail API JSON", e);
        }
    }

    // == 通知、追更与任务解析 ==

    /**
     * 解析通知列表，兼容裸数组以及包含 total 和 list 的分页对象。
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
                JsonObject obj = root.getAsJsonObject();
                total = getInt(obj, "total", 0);
                listArray = getArrayOrEmpty(obj, "list");
            } else {
                throw new ParseResponseException("Unexpected notification API response format");
            }

            List<JmNotification> list = new ArrayList<>(listArray.size());
            for (JsonElement item : listArray) {
                JsonObject node = item.getAsJsonObject();
                String id = getText(node, "id", "");
                String title = getText(node, "title", "");
                String time = getText(node, "date", "");
                if (time.isEmpty()) {
                    time = getText(node, "time", "");
                }
                boolean read = getBoolean(node, "read");
                String type = getText(node, "type", "");
                // 站点通知为字符串，漫画追更通知的数组内容保留为 JSON 文本。
                String content = getText(node, "content", "");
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

            String totalCnt = getText(root, "totalCnt", "0");

            List<JmTrackingItem> items = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(root, "item")) {
                JsonObject node = item.getAsJsonObject();
                items.add(new JmTrackingItem(
                        getText(node, "id", ""),
                        getText(node, "name", ""),
                        getText(node, "image", ""),
                        getText(node, "update_at", "")
                ));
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

            String msg = getText(root, "msg", "");
            String status = getText(root, "status", "");

            List<JmTaskItem> items = new ArrayList<>();
            for (JsonElement item : getArrayOrEmpty(root, "list")) {
                JsonObject node = item.getAsJsonObject();
                items.add(new JmTaskItem(
                        getText(node, "id", ""),
                        getText(node, "name", ""),
                        getText(node, "type", ""),
                        getText(node, "content", ""),
                        getText(node, "coin", ""),
                        getText(node, "rule", ""),
                        getText(node, "begin_time", ""),
                        getText(node, "end_time", ""),
                        getText(node, "created_at", ""),
                        getText(node, "updated_at", ""),
                        getBoolean(node, "done")
                ));
            }

            return new JmTaskList(msg, status, items);
        } catch (ParseResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse task list API JSON", e);
        }
    }

    // == 每日签到解析 ==

    /**
     * 解析每日签到状态，保留服务端的记录分组、日号和进度原文。
     *
     * @param json 解码后的签到状态 JSON
     * @return 当前活动及签到记录
     */
    public static JmDailyCheckInStatus parseDailyStatus(String json) {
        JsonObject root = parseActionData(json, "签到");
        Integer dailyId = parseDailyInteger(getText(root, "daily_id", null), "daily_id");
        if (dailyId == null) {
            throw new ParseResponseException("签到状态缺少 daily_id");
        }

        return new JmDailyCheckInStatus(dailyId,
                getText(root, "three_days_coin", "0"), getText(root, "three_days_exp", "0"),
                getText(root, "seven_days_coin", "0"), getText(root, "seven_days_exp", "0"),
                getText(root, "event_name", ""), getText(root, "background_pc", ""),
                getText(root, "background_phone", ""), getText(root, "currentProgress", ""),
                parseDailyRecords(root.get("record")),
                parseDailyInteger(getText(root, "makeup_used", null), "makeup_used"),
                parseDailyInteger(getText(root, "makeup_limit", null), "makeup_limit"),
                getDailyBoolean(root, "makeup_available"));
    }

    /**
     * 解析按服务端分组的签到记录，保留未提供的签到状态。
     */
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
                    days.add(new JmDailyCheckInRecordItem(
                            requireNonBlankString(day.get("date"), "签到响应缺少有效的 date"),
                            getDailyBoolean(day, "signed"),
                            Boolean.TRUE.equals(getDailyBoolean(day, "bonus"))
                    ));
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
        JsonObject root = parseActionData(json, "签到");
        String msg = requireNonBlankString(root.get("msg"), "签到响应缺少有效的 msg");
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
            String title = requireNonBlankString(item.getAsJsonObject().get("title"), "签到响应缺少有效的 title");
            options.add(new JmDailyCheckInOption(title));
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
            JsonElement img = getField(month, "img");
            String image = null;
            if (img != null) {
                if (!img.isJsonPrimitive() || !img.getAsJsonPrimitive().isString()) {
                    throw new ParseResponseException("签到月份条目的 img 必须是字符串或 null");
                }
                image = img.getAsString();
            }
            months.add(new JmDailyCheckInMonth(
                    requireNonBlankString(month.get("id"), "签到响应缺少有效的 id"),
                    requireNonBlankString(month.get("year"), "签到响应缺少有效的 year"),
                    requireNonBlankString(month.get("month"), "签到响应缺少有效的 month"),
                    image
            ));
        }
        return months;
    }

    /**
     * 签到数值允许缺失，提供时必须是有效整数。
     */
    private static Integer parseDailyInteger(String value, String field) {
        if (value == null) {
            return null;
        }
        return ParseHelper.parseRequiredInt(value, "签到响应中的 " + field + " 不是有效整数");
    }

    /**
     * 签到状态只接受 JSON 布尔值，字段未提供时返回 null。
     */
    private static Boolean getDailyBoolean(JsonObject obj, String field) {
        JsonElement value = getField(obj, field);
        if (value == null) {
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new ParseResponseException("签到响应中的 " + field + " 不是布尔值");
        }
        return value.getAsBoolean();
    }

    // == 每周必看解析 ==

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
                        getText(node, "id", ""),
                        getText(node, "title", ""),
                        getText(node, "time", "")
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

    // == 用户资料解析 ==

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
                    getText(obj, "username", ""),
                    getText(obj, "email", ""),
                    getText(obj, "nickName", ""),
                    getText(obj, "lastName", ""),
                    getText(obj, "firstName", ""),
                    getText(obj, "birthday", ""),
                    getText(obj, "relations", ""),
                    getText(obj, "sexuality", ""),
                    getText(obj, "website", ""),
                    getText(obj, "birthPlace", ""),
                    getText(obj, "city", ""),
                    getText(obj, "country", ""),
                    getText(obj, "occupation", ""),
                    getText(obj, "company", ""),
                    getText(obj, "school", ""),
                    getText(obj, "aboutMe", ""),
                    getText(obj, "infoHere", ""),
                    getText(obj, "collections", ""),
                    getText(obj, "ideal", ""),
                    getText(obj, "erogenic", ""),
                    getText(obj, "favorite", ""),
                    getText(obj, "hate", "")
            );
        } catch (Exception e) {
            throw new ParseResponseException("Failed to parse user profile API JSON", e);
        }
    }

    // == 域名解析 ==

    /**
     * 提取 jm3_Server 中每个 [host, label] 条目的主机名。
     * 新清单没有可用条目时，兼容旧版 Server 字符串列表。
     *
     * @param json 域名服务器返回的、解密后的JSON字符串
     * @return 域名列表
     */
    public static List<String> parseDomainsFromDomainServer(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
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

    // == 通用业务响应解析 ==

    /**
     * 校验解码后的业务错误，允许仅返回数据的查询省略状态。
     */
    public static JsonObject parseActionData(String json, String action) {
        if (StringUtils.isBlank(json)) {
            throw new ParseResponseException(action + "响应为空");
        }
        JsonObject obj;
        try {
            obj = JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException(action + "响应格式异常", e);
        }
        String error = StringUtils.firstNonBlank(getText(obj, "error", null), getText(obj, "errorMsg", null));
        String status = getText(obj, "status", null);
        String code = getText(obj, "code", null);
        boolean failed = status != null && !"ok".equalsIgnoreCase(status)
                && !"success".equalsIgnoreCase(status) && !"1".equals(status);
        if (error != null || failed || (code != null && !"200".equals(code))) {
            throw new ResponseException(StringUtils.firstNonBlank(error, getText(obj, "msg", null), action + "失败"));
        }
        return obj;
    }

    // == 通用 JSON 字段读取 ==

    /**
     * 读取可选字段，字段缺失或为 JSON null 时返回 null。
     */
    private static JsonElement getField(JsonObject obj, String key) {
        JsonElement value = obj.get(key);
        return value == null || value.isJsonNull() ? null : value;
    }

    /**
     * 按 Gson 的字符串转换规则读取字段，缺失或为 null 时返回 null。
     */
    private static String getString(JsonObject obj, String key) {
        return getString(obj, key, null);
    }

    /**
     * 仅在字段缺失或为 null 时使用默认值，保留服务端返回的空白字符串。
     */
    private static String getString(JsonObject obj, String key, String defaultValue) {
        JsonElement value = getField(obj, key);
        return value == null ? defaultValue : value.getAsString();
    }

    /**
     * 将基本类型转换为字符串，对象和数组保留完整的 JSON 文本。
     */
    private static String toText(JsonElement value, String defaultValue) {
        if (value == null || value.isJsonNull()) {
            return defaultValue;
        }
        return value.isJsonPrimitive() ? value.getAsString() : value.toString();
    }

    /**
     * 读取类型可能变化的字段，兼容基本类型、对象和数组。
     */
    private static String getText(JsonObject obj, String key, String defaultValue) {
        return toText(obj.get(key), defaultValue);
    }

    /**
     * 将缺失、null 和空白内容统一转换为空字符串，保留对象和数组的 JSON 文本。
     */
    private static String getTextOrEmpty(JsonElement value) {
        return StringUtils.defaultIfBlank(toText(value, ""), "");
    }

    /**
     * 读取整数字段，仅在缺失或为 null 时使用默认值。
     */
    private static int getInt(JsonObject obj, String key, int defaultValue) {
        JsonElement value = getField(obj, key);
        return value == null ? defaultValue : value.getAsInt();
    }

    /**
     * 读取长整数字段，仅在缺失或为 null 时使用默认值。
     */
    private static long getLong(JsonObject obj, String key, long defaultValue) {
        JsonElement value = getField(obj, key);
        return value == null ? defaultValue : value.getAsLong();
    }

    /**
     * 按 Gson 的布尔转换规则读取字段，保留服务端未提供状态时的 null。
     */
    private static Boolean getNullableBoolean(JsonObject obj, String key) {
        JsonElement value = getField(obj, key);
        return value == null ? null : value.getAsBoolean();
    }

    /**
     * 读取布尔字段，缺失或为 null 时返回 false。
     */
    private static boolean getBoolean(JsonObject obj, String key) {
        return Boolean.TRUE.equals(getNullableBoolean(obj, key));
    }

    /**
     * 读取可选数组，字段缺失或类型不匹配时返回空数组。
     */
    private static JsonArray getArrayOrEmpty(JsonObject obj, String key) {
        JsonElement value = obj.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
    }

    /**
     * 按原始顺序读取可选字符串数组，保留重复项。
     */
    private static List<String> getStringList(JsonObject obj, String key) {
        JsonArray array = getArrayOrEmpty(obj, key);
        List<String> result = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            result.add(element.getAsString());
        }
        return result;
    }

    /**
     * 读取必填的非空白字符串，拒绝其他 JSON 类型。
     */
    private static String requireNonBlankString(JsonElement value, String errorMessage) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || StringUtils.isBlank(value.getAsString())) {
            throw new ParseResponseException(errorMessage);
        }
        return value.getAsString();
    }

    // == 通用辅助方法 ==

    /**
     * 从默认图片域名列表中随机选择一个域名。
     */
    private static String randomImageDomain() {
        List<String> domains = JmConstants.DEFAULT_IMAGE_DOMAINS;
        return domains.get(RANDOM.nextInt(domains.size()));
    }

    /**
     * 根据服务端返回的总条数和接口的每页条数计算总页数。
     */
    private static int calculateTotalPages(int total, int pageSize) {
        return (int) Math.ceil((double) total / pageSize);
    }
}
