package io.github.jukomu.jmcomic.core.client.impl;

import com.google.gson.*;
import io.github.jukomu.jmcomic.api.client.JmCreatorClient;
import io.github.jukomu.jmcomic.api.client.JmNovelClient;
import io.github.jukomu.jmcomic.api.enums.*;
import io.github.jukomu.jmcomic.api.exception.*;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.cache.CacheKey;
import io.github.jukomu.jmcomic.core.client.AbstractJmClient;
import io.github.jukomu.jmcomic.core.config.JmConfiguration;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.net.interceptor.RetryAndDomainRedirectInterceptor;
import io.github.jukomu.jmcomic.core.net.model.JmHtmlResponse;
import io.github.jukomu.jmcomic.core.net.provider.JmDomainManager;
import io.github.jukomu.jmcomic.core.parser.HtmlParser;
import io.github.jukomu.jmcomic.core.util.JsonUtils;
import okhttp3.*;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * @author JUKOMU
 * @Description: JmClient 接口的 HTML 实现。
 * <p>
 * 模拟浏览器访问禁漫网页端（HTML）来获取数据，不需要 App 签名认证。
 * 支持漫画阅读、小说浏览、创作者查询、搜索、收藏、评论、登录和签到等功能。
 * 不支持的操作会抛 UnsupportedOperationException，建议改用 JmApiClient。
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class JmHtmlClient extends AbstractJmClient implements JmNovelClient, JmCreatorClient {

    private static final Logger logger = LoggerFactory.getLogger(JmHtmlClient.class);

    public JmHtmlClient(JmConfiguration config, OkHttpClient httpClient, CookieManager cookieManager, JmDomainManager domainManager) {
        super(config, httpClient, cookieManager, domainManager);
    }

    @Override
    protected void initialize() {
        // HTML 客户端在完成域名探活后即可使用，无需加载 API 设置。
    }

    @Override
    protected void updateDomains() {
        logger.info("开始获取最新域名列表");

        /*
         * HTML 客户端没有专用域名服务器，需要从其他地方捞域名。
         * 首选从 JmPub 页面获取，不行就从 GitHub Pages 拿。
         */
        try {
            logger.info("尝试从 JmPub 页面获取域名...");
            List<String> newDomains = getHtmlDomainAll();
            if (!newDomains.isEmpty()) {
                domainManager.mergeDomains(newDomains);
                logger.info("已合并 JmPub 域名，候选共 {} 条", domainManager.getDomains().size());
                return;
            }
            logger.warn("从 JmPub 获取的域名列表为空。");
        } catch (JmComicException e) {
            logger.warn("从 JmPub 获取域名列表失败: {}", e.getMessage());
        }

        if (isClientClosing()) {
            return;
        }
        try {
            logger.info("尝试从 Github 页面获取域名...");
            List<String> newDomains = getHtmlDomainAllViaGithub();
            if (!newDomains.isEmpty()) {
                domainManager.mergeDomains(newDomains);
                logger.info("已合并 GitHub 域名，候选共 {} 条", domainManager.getDomains().size());
                return;
            }
            logger.warn("从 Github 获取的域名列表为空。");
        } catch (CompletionException e) {
            logger.warn("从 Github 获取域名列表失败: {}", e.getMessage());
        }

        logger.warn("未获取到可用的 HTML 域名清单，保留已有候选");
    }

    // == 核心数据获取层实现 ==

    @Override
    public JmAlbum getAlbum(String albumId) throws AlbumNotFoundException {
        JmAlbum cachedJmAlbum = getCachedJmAlbum(albumId);
        if (cachedJmAlbum != null) {
            return cachedJmAlbum;
        }
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("album")
                .addPathSegment(albumId)
                .build();
        JmHtmlResponse jmHtmlResponse;
        try {
            jmHtmlResponse = executeGetRequest(url);
        } catch (ResourceNotFoundException e) {
            throw new AlbumNotFoundException(albumId, e);
        }
        JmAlbum jmAlbum = HtmlParser.parseAlbum(jmHtmlResponse.requireHtml());
        cacheJmAlbum(jmAlbum);
        return jmAlbum;

    }

    @Override
    public JmAlbum getComicRead(String comicId) throws AlbumNotFoundException {
        // 阅读页只包含当前章的图片，不能用它覆盖整本漫画的详情缓存。
        try {
            return HtmlParser.parseComicRead(getPhotoPage(comicId));
        } catch (ResourceNotFoundException e) {
            throw new AlbumNotFoundException(comicId, e);
        }
    }

    @Override
    public JmPhoto getPhoto(String photoId) throws PhotoNotFoundException {
        JmPhoto cachedJmPhoto = getCachedJmPhoto(photoId);
        if (cachedJmPhoto != null) {
            return cachedJmPhoto;
        }
        String html;
        try {
            html = getPhotoPage(photoId);
        } catch (ResourceNotFoundException e) {
            throw new PhotoNotFoundException(photoId, e);
        }
        JmPhoto jmPhoto = HtmlParser.parsePhoto(html);
        cacheJmPhoto(jmPhoto);
        return jmPhoto;
    }

    private String getPhotoPage(String photoId) {
        HttpUrl url = newHttpUrlBuilder().addPathSegment("photo").addPathSegment(photoId).build();
        return executeGetRequest(url).requireHtml();
    }

    @Override
    public JmSearchPage search(SearchQuery query) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment("search")
                .addPathSegment("photos");

        // 网页搜索通过路径指定主分类和副分类。
        buildCategoryPath(urlBuilder, query.getCategory(), query.getSubCategory());

        urlBuilder.addQueryParameter("main_tag", String.valueOf(query.getMainTag().getValue()))
                .addQueryParameter("search_query", query.getSearchQuery())
                .addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("o", query.getOrderBy().getValue());
        if (query.getYear() == null) {
            urlBuilder.addQueryParameter("t", query.getTimeOption().getValue());
        } else {
            // 网页的自订时间与旧时间范围互斥，月份 0 表示全年。
            urlBuilder.addQueryParameter("t", "c")
                    .addQueryParameter("y", query.getYear().toString())
                    .addQueryParameter("mo", query.getMonth() == null ? "0" : query.getMonth().toString());
        }

        String html = executeGetRequest(urlBuilder.build()).requireHtml();
        /*
         * 搜索条件精确匹配到唯一本子时，禁漫会重定向到详情页，
         * 这时需把详情页包装成单条结果的 SearchPage。
         */
        if (isAlbumDetailPage(html)) {
            JmAlbum album = HtmlParser.parseAlbum(html);
            JmAlbumMeta meta = new JmAlbumMeta(album.id(), album.title(), album.authors(), album.tags(),
                    album.description(), album.image(), album.category(), album.subCategory());
            return new JmSearchPage(1, 1, 1, List.of(meta));
        } else {
            return HtmlParser.parseSearchPage(html, query.getPage());
        }
    }

    @Override
    public JmSearchPage getCategories(SearchQuery query) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment("albums");

        // 网页分类排行通过路径指定主分类和副分类。
        buildCategoryPath(urlBuilder, query.getCategory(), query.getSubCategory());

        urlBuilder.addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("o", query.getOrderBy().getValue())
                .addQueryParameter("t", query.getTimeOption().getValue());

        JmHtmlResponse jmHtmlResponse = executeGetRequest(urlBuilder.build());
        return HtmlParser.parseSearchPage(jmHtmlResponse.requireHtml(), query.getPage());
    }

    @Override
    public JmFavoritePage getFavorites(FavoriteQuery query) {
        String username = getLoggedInUserName();
        JmFavoritePage cachedJmFavoritePage = getCachedJmFavoritePage(query);
        if (cachedJmFavoritePage != null) {
            return cachedJmFavoritePage;
        }
        String html = getFavoritePage(username, "albums", query);
        JmFavoritePage jmFavoritePage = HtmlParser.parseFavoritePage(html, query.getPage());
        cacheJmFavoritePage(query, jmFavoritePage);
        return jmFavoritePage;
    }

    /**
     * 漫画与小说收藏共用文件夹、页码和排序参数。
     */
    private String getFavoritePage(String username, String type, FavoriteQuery query) {
        HttpUrl.Builder url = newHttpUrlBuilder()
                .addPathSegment("user")
                .addPathSegment(username)
                .addPathSegment("favorite")
                .addPathSegment(type)
                .addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("o", query.getOrderBy().getValue());
        // 网页端显式传 folder=0 只查询未分组的收藏，查询全部时省略该参数。
        if (query.getFolderId() != 0) {
            url.addQueryParameter("folder", String.valueOf(query.getFolderId()));
        }
        return executeGetRequest(url.build()).requireAccountContent();
    }

    // == 会话管理层实现 ==

    @Override
    public JmUserInfo login(String username, String password) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("login")
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("username", username)
                .add("password", password)
                .add("id_remember", "on")
                .add("login_remember", "on")
                .add("submit_login", "")
                .build();

        // 登录响应通过业务状态和会话校验后再替换旧会话，避免失败登录污染已有登录态。
        CookieManager next = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        OkHttpClient client = httpClient.newBuilder().cookieJar(new JavaNetCookieJar(next))
                .followRedirects(false).build();
        JmHtmlResponse response = executeHtmlRequest(client, getPostRequestBuilder(url, formBody).build());
        JsonObject data = parseActionResponse(response.requireHtml(), "登录");
        if (!"1".equals(actionField(data, "status"))) {
            throw actionFailure(data, "登录");
        }
        HttpUrl origin = response.<Response>getRawResponse().request().url();
        if (client.cookieJar().loadForRequest(origin).stream()
                .noneMatch(cookie -> "AVS".equals(cookie.name()) && !cookie.value().isBlank())) {
            throw new ResponseException("登录响应缺少有效的 AVS");
        }
        synchronized (this) {
            replaceCookieManager(next);
            cachePool.clear();
            cacheUsername(username);
        }
        return JmUserInfo.partial(username);
    }

    @Override
    public JmComment postComment(String entityId, String commentText) {
        return submitComment(entityId, commentText, null);
    }

    @Override
    public JmComment replyToComment(String entityId, String commentText, String parentCommentId) {
        Objects.requireNonNull(parentCommentId, "Parent comment ID cannot be null for a reply.");
        return submitComment(entityId, commentText, parentCommentId);
    }

    /**
     * 网页回执只提供新评论 ID，所属作品、父评论和纯文本来自本次提交。
     */
    private JmComment submitComment(String albumId, String text, String parentId) {
        String username = Objects.toString(loggedInUserName, "");
        HttpUrl url = newHttpUrlBuilder().addPathSegments("ajax/album_comment").build();
        FormBody.Builder form = new FormBody.Builder()
                .add("video_id", albumId).add("comment", text).add("originator", "");
        if (parentId == null) {
            form.add("status", "true");
        } else {
            form.add("comment_id", parentId).add("is_reply", "1").add("forum_subject", "1");
        }
        JsonObject data = postAction(url, form.build(), "提交评论");
        if (!(data.get("err") instanceof JsonPrimitive err) || !err.isBoolean() || err.getAsBoolean()) {
            throw actionFailure(data, "提交评论");
        }
        // 评论总数来自详情页，发表或回复后需重新读取。
        cachePool.remove(CacheKey.of(JmAlbum.class, albumId));
        String cid = actionField(data, "cid");
        return new JmComment(cid, "", username, "", text, "", "", "", "", JmCommentExpInfo.empty(""),
                albumId, "", "", "", "", 0, "", "", Objects.toString(parentId, ""), false, List.of(), 0, 0);
    }

    @Override
    public JmComment postBlogComment(String albumId, String blogId, String commentText) {
        return submitPageComment(albumId, blogId, "", "", commentText, null);
    }

    @Override
    public JmComment replyToBlogComment(String albumId, String blogId, String commentText, String parentCommentId) {
        return submitPageComment(albumId, blogId, "", "", commentText, requireParentId(parentCommentId));
    }

    private static String requireParentId(String parentId) {
        if (StringUtils.isBlank(parentId) || "0".equals(parentId)) {
            throw new IllegalArgumentException("回复时必须指定父评论 ID");
        }
        return parentId;
    }

    /**
     * 博客和小说共用评论回复表单。顶层评论不带父评论 ID，章节评论另带章节 ID。
     */
    private JmComment submitPageComment(String albumId, String blogId, String novelId, String chapterId,
                                        String text, String parentId) {
        boolean blog = StringUtils.isNotBlank(blogId);
        String id = blog ? blogId : novelId;
        if (StringUtils.isBlank(id)) {
            throw new IllegalArgumentException("评论对象 ID 不能为空");
        }
        HttpUrl url = newHttpUrlBuilder().addPathSegment("ajax")
                .addPathSegment(blog ? "blog_comment" : "novel_comment").build();
        FormBody.Builder form = new FormBody.Builder()
                .add(blog ? "blog_id" : "novel_id", id)
                .add("comment", text);
        if (!blog && StringUtils.isNotBlank(chapterId)) {
            form.add("ncid", chapterId);
        }
        if (parentId == null) {
            form.add("status", "false");
            if (!blog) {
                form.add("originator", "");
            }
        } else {
            form.add("comment_id", parentId).add("is_reply", "1").add("forum_subject", "1")
                    .add("originator", "");
            if (blog || StringUtils.isBlank(chapterId)) {
                form.add("ncid", "0");
            }
        }

        String username = StringUtils.defaultString(loggedInUserName);
        JsonObject result = submitAction(httpClient, url, form.build(), "提交评论");
        String cid = HtmlParser.parseSubmittedCommentId(actionField(result, "cid"), actionField(result, "code"), parentId);
        return new JmComment(cid, "", username, "", text, "", "", "", "", JmCommentExpInfo.empty(""),
                StringUtils.defaultString(albumId), blogId, novelId, StringUtils.defaultString(chapterId),
                "", 0, "", "", StringUtils.defaultString(parentId), false, List.of(), 0, 0);
    }

    @Override
    public void toggleAlbumFavorite(String albumId, String folderId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("ajax")
                .addPathSegment("favorite_album")
                .build();

        RequestBody form = new FormBody.Builder()
                .add("album_id", albumId)
                .add("fid", folderId == null ? "0" : folderId)
                .build();
        JsonObject data = postAction(url, form, "收藏本子");
        // 只有明确返回已收藏状态时才执行取消收藏，缺失或非法状态不得触发删除。
        if ("0".equals(actionField(data, "status"))) {
            HttpUrl remove = newHttpUrlBuilder().addPathSegments("ajax/delete_favorite_album").build();
            data = postAction(remove, new FormBody.Builder().add("album_id", albumId).build(), "取消收藏");
        }
        if (!"1".equals(actionField(data, "status"))) {
            throw actionFailure(data, "切换收藏");
        }
        cachePool.clear();
    }

    /**
     * 小说、小说章节和博客的评论随详情页返回。本子评论单独分页，总数取自本子详情。
     *
     * @param query 论坛查询参数（见 {@link ForumQuery} 静态工厂方法）
     * @return 评论列表的一页结果
     */
    @Override
    public JmCommentList getComments(ForumQuery query) {
        boolean chapter = StringUtils.isNotEmpty(query.getChapterId());
        if (chapter && !"nid".equals(query.getIdParam())) {
            throw new UnsupportedOperationException("网页端仅支持按小说章节查询评论");
        }
        if ("aid".equals(query.getIdParam())) {
            return getAlbumComments(query);
        }
        String path = switch (query.getIdParam()) {
            case "nid" -> chapter ? "novelchapters" : "novel";
            case "bid" -> "blog";
            default -> throw new UnsupportedOperationException("网页端不支持按用户查询评论，请使用 JmApiClient");
        };
        HttpUrl url = newHttpUrlBuilder().addPathSegment(path)
                .addPathSegment(chapter ? query.getChapterId() : query.getEntityId())
                .addQueryParameter("page", String.valueOf(query.getPage())).build();
        JmHtmlResponse response = executeGetRequest(url);
        return HtmlParser.parsePageComments(response.requireHtml(), query, response.getUrl());
    }

    private JmCommentList getAlbumComments(ForumQuery query) {
        String albumId = query.getEntityId();
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("ajax")
                .addPathSegment("album_pagination")
                .build();
        RequestBody body = new FormBody.Builder()
                .add("video_id", albumId)
                .add("page", String.valueOf(query.getPage()))
                .build();

        JmHtmlResponse response = executePostRequest(url, body);
        JmCommentList page = HtmlParser.parseAlbumCommentsAjax(response.requireAccountContent(), albumId, response.getUrl());
        return new JmCommentList(getAlbum(albumId).commentCount(), page.list());
    }

    @Override
    public void deleteComment(String commentId) {
        throw new UnsupportedOperationException("网页端无法仅凭 CID 删除评论，请传入目标 JmComment");
    }

    @Override
    public void deleteComment(JmComment comment) {
        Objects.requireNonNull(comment, "请指定待删除的评论");
        if (StringUtils.isBlank(comment.commentId()) || "0".equals(comment.commentId())) {
            throw new IllegalArgumentException("评论 ID 不能为空或 0");
        }
        // 博客评论可能同时携带所属本子 ID，章节评论的删除目标仍是所属小说。
        boolean blog = StringUtils.isNotBlank(comment.bid()) && !"0".equals(comment.bid());
        boolean novel = StringUtils.isNotBlank(comment.nid()) && !"0".equals(comment.nid());
        String type = blog ? "blog" : novel ? "novel" : "album";
        String id = blog ? comment.bid() : novel ? comment.nid() : comment.aid();
        if ((blog && novel) || StringUtils.isBlank(id) || "0".equals(id)) {
            throw new IllegalArgumentException("无法确定评论所属的本子、博客或小说");
        }
        HttpUrl url = newHttpUrlBuilder().addPathSegment("ajax").addPathSegment(type + "_comment_delete").build();
        FormBody form = new FormBody.Builder().add("comment_id", comment.commentId())
                .add("type_id", id).add("parent_id", StringUtils.defaultIfBlank(comment.parentCommentId(), "0")).build();
        submitAction(httpClient, url, form, "删除评论");
        if ("album".equals(type)) {
            cachePool.remove(CacheKey.of(JmAlbum.class, id));
        }
    }

    @Override
    @Deprecated
    public JmVoteResult voteComment(String commentId, VoteType voteType) {
        throw new UnsupportedOperationException("Voting on comments via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public void toggleAlbumLike(String albumId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("ajax")
                .addPathSegment("vote_album")
                .build();
        RequestBody body = new FormBody.Builder()
                .add("album_id", albumId)
                .add("vote", "likes")
                .build();

        checkLikeResponse(postAction(url, body, "漫画点赞"));
    }

    @Override
    public List<String> getHotTags() {
        HttpUrl url = newHttpUrlBuilder().addPathSegment("albums").build();
        return HtmlParser.parseHotTags(executeGetRequest(url).requireHtml());
    }

    @Override
    public JmSearchPage getLatest(int page) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment("albums");

        urlBuilder.addQueryParameter("page", String.valueOf(page))
                .addQueryParameter("o", OrderBy.LATEST.getValue());

        JmHtmlResponse jmHtmlResponse = executeGetRequest(urlBuilder.build());
        return HtmlParser.parseSearchPage(jmHtmlResponse.requireHtml(), page);
    }

    /**
     * 网页下载入口需要手动输入验证码，HTML 客户端不支持获取下载信息。
     */
    @Override
    public JmAlbumDownloadInfo getAlbumDownloadInfo(String albumId) {
        throw new UnsupportedOperationException("Getting album download info via HTML client is not currently supported. Use JmApiClient instead.");
    }

    /**
     * 移动操作将已收藏的作品移入目标文件夹。删除文件夹前需先清空其中的作品。
     *
     * @param type       操作类型 (add/edit/move/del)
     * @param folderId   文件夹ID
     * @param folderName 文件夹名称（添加/重命名时需要）
     * @param albumId    本子ID（移动时需要）
     * @return 网页确认操作成功后的提示
     */
    @Override
    public JmFavoriteFolderResult manageFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String albumId) {
        return submitFavoriteFolder("albums", type, folderId, folderName, albumId);
    }

    /**
     * 漫画和小说分别提交到自己的收藏页，移动作品的表单字段均为 movefolder-aid。
     */
    private JmFavoriteFolderResult submitFavoriteFolder(String collection, FavoriteFolderType type, String folderId,
                                                        String folderName, String itemId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("user")
                .addPathSegment(getLoggedInUserName())
                .addPathSegment("favorite")
                .addPathSegment(collection).build();

        FormBody.Builder formBuilder = new FormBody.Builder();
        switch (type) {
            case ADD -> formBuilder.add("addfolder-name", folderName);
            case DELETE -> formBuilder.add("deletefolder-name", folderId);
            case EDIT -> formBuilder.add("editfolder-fid", folderId).add("editfolder-name", folderName);
            case MOVE -> formBuilder.add("movefolder-fid", folderId).add("movefolder-aid", itemId);
        }
        String html = submitOnce(httpClient, url, formBuilder.build());
        JmFavoriteFolderResult result = HtmlParser.parseFavoriteFolderResult(html);
        cachePool.clear();
        return result;
    }

    // == 用户资料与浏览历史 ==

    @Override
    @Deprecated
    public Map register(String username, String password, String passwordConfirm, String email) {
        throw new UnsupportedOperationException("Register via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public void logout() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("logout")
                .build();
        executeGetRequest(url);
        clearAllSession();
    }

    @Override
    @Deprecated
    public void forgotPassword(String email) {
        throw new UnsupportedOperationException("Forgot password via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public JmUserProfile getUserProfile(String uid) {
        HttpUrl url = newHttpUrlBuilder().addPathSegments("user/edit").build();
        return HtmlParser.parseUserProfile(executeGetRequest(url).requireAccountContent());
    }

    @Override
    public JmUserProfile editUserProfile(String uid, Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            throw new IllegalArgumentException("请指定需要更新的资料字段");
        }
        OkHttpClient session = httpClient;
        HttpUrl url = newHttpUrlBuilder().addPathSegments("user/edit").build();
        JmHtmlResponse page = executeHtmlRequest(session, getGetRequestBuilder(url).build());
        Map<String, String> fields = HtmlParser.profileFields(page.requireAccountContent());
        Map<String, String> updates = HtmlParser.profileUpdates(params, fields);
        fields.putAll(updates);
        FormBody.Builder body = new FormBody.Builder();
        fields.forEach(body::add);
        HttpUrl target = formUrl(page, "/user/edit");
        HtmlParser.checkProfileSubmission(submitOnce(session, target, body.build()));
        // 回显的表单可能只保留本次输入，重新读取已保存的资料后再返回。
        String saved = executeHtmlRequest(session, getGetRequestBuilder(target).build()).requireAccountContent();
        return HtmlParser.parseSavedProfile(saved, updates);
    }

    @Override
    public List<JmAlbumMeta> getWatchHistory() {
        String userName = getLoggedInUserName();
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment("user")
                .addPathSegment(userName)
                .addPathSegment("favorite")
                .addPathSegment("watchlist");

        JmHtmlResponse jmHtmlResponse = executeGetRequest(urlBuilder.build());
        return HtmlParser.parseWatchHistory(jmHtmlResponse.requireAccountContent());
    }

    @Override
    public void deleteWatchHistory(String id) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("ajax")
                .addPathSegment("remove_album_playlist")
                .build();
        RequestBody body = new FormBody.Builder()
                .add("video_id", id)
                .add("list", "watchlist")
                .build();

        JsonObject data = postAction(url, body, "删除观看历史");
        if (!"1".equals(actionField(data, "status"))) {
            throw actionFailure(data, "删除观看历史");
        }
    }

    @Override
    public List<JmAlbumMeta> getRandomRecommend() {
        throw new UnsupportedOperationException("Get random recommend via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public List<JmPromoteCategory> getPromote() {
        HttpUrl url = newHttpUrlBuilder().build();
        JmHtmlResponse jmHtmlResponse = executeGetRequest(url);
        return HtmlParser.parsePromote(jmHtmlResponse.requireHtml());
    }

    /**
     * 获取首页推荐栏分类详情。连载推广保留推荐链接指定的星期，按连载单页读取。
     *
     * @param category 推荐栏分类
     * @param page     页码（从1开始）
     * @return 推荐栏中的作品列表
     */
    @Override
    public JmSearchPage getPromoteList(JmPromoteCategory category, int page) {
        String urlStr = category.getFilterVal();
        if (urlStr == null || urlStr.isEmpty()) {
            throw new UnsupportedOperationException(
                    "Cannot determine promote list URL. The category must be obtained from getPromote() via HTML client.");
        }
        if (urlStr.startsWith("/novels") || urlStr.startsWith("/blog_library")) {
            throw new UnsupportedOperationException("Promote list for '" + urlStr + "' is not supported via HTML client.");
        }

        HttpUrl parsed = HttpUrl.parse("https://dummy" + urlStr);
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder();
        for (int i = 0; i < parsed.pathSize(); i++) {
            urlBuilder.addEncodedPathSegment(parsed.encodedPathSegments().get(i));
        }
        for (String name : parsed.queryParameterNames()) {
            urlBuilder.addQueryParameter(name, parsed.queryParameter(name));
        }
        if ("serialization".equals(parsed.pathSegments().get(0))) {
            return fetchSerialization(urlBuilder.build(), page);
        }
        urlBuilder.addQueryParameter("page", String.valueOf(page));

        JmHtmlResponse jmHtmlResponse = executeGetRequest(urlBuilder.build());
        return HtmlParser.parseSearchPage(jmHtmlResponse.requireHtml(), page);
    }

    @Override
    public JmSearchPage getSerialization(int page) {
        return fetchSerialization(newHttpUrlBuilder().addPathSegments("serialization/0").build(), page);
    }

    /**
     * 读取已完结或按星期筛选的连载列表。网页一次返回全部作品，后续页直接返回空页。
     *
     * @param url  包含连载筛选条件的网页地址
     * @param page 请求页码，从 1 开始
     * @return 保留请求页码的连载列表
     * @throws IllegalArgumentException 页码小于 1
     */
    private JmSearchPage fetchSerialization(HttpUrl url, int page) {
        if (page < 1) {
            throw new IllegalArgumentException("连载列表页码必须从 1 开始");
        }
        if (page > 1) {
            return new JmSearchPage(page, 0, 0, Collections.emptyList());
        }
        return HtmlParser.parseSerializationPage(executeGetRequest(url).requireHtml());
    }

    @Override
    public List<JmTagFavorite> getTagsFavorite() {
        throw new UnsupportedOperationException("Get tags favorite via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public void addFavoriteTags(List<String> tags) {
        throw new UnsupportedOperationException("Add favorite tags via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public void removeFavoriteTags(List<String> tags) {
        throw new UnsupportedOperationException("Remove favorite tags via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public JmTagBlockStatus getTagsBlock() {
        HttpUrl url = newHttpUrlBuilder().addPathSegment("user")
                .addPathSegment(getLoggedInUserName()).addPathSegment("tag_block").build();
        return HtmlParser.parseTagBlockStatus(executeGetRequest(url).requireAccountContent());
    }

    @Override
    public void setBlockedTags(List<String> tags) {
        if (tags == null || tags.stream().anyMatch(StringUtils::isBlank)) {
            throw new IllegalArgumentException("请提供完整的屏蔽列表，标签不能为空");
        }
        HttpUrl url = newHttpUrlBuilder().addPathSegments("ajax/user_tag_block_save").build();
        FormBody form = new FormBody.Builder().add("tags", JsonUtils.toJson(tags)).build();
        submitAction(httpClient, url, form, "保存标签屏蔽设置");
    }

    @Override
    public JmCategoryList getCategoriesList() {
        HttpUrl albums = newHttpUrlBuilder().addPathSegment("albums").build();
        Map<String, String> menu = HtmlParser.parseCategoryMenu(executeGetRequest(albums).requireHtml());
        // 排行首页只列主分类，副分类菜单随各自的排行页返回。
        List<JmCategoryListItem> categories = new ArrayList<>(menu.size());
        for (Map.Entry<String, String> entry : menu.entrySet()) {
            HttpUrl url = albums.newBuilder().addPathSegment(entry.getKey()).build();
            String html = executeGetRequest(url).requireHtml();
            categories.add(HtmlParser.parseCategoryListItem(html, entry.getKey(), entry.getValue()));
        }
        return new JmCategoryList(categories, List.of());
    }

    // == 小说与创作者 ==

    @Override
    public JmNovelPage getNovelList(OrderBy order, TimeOption timeOption) {
        if (order == OrderBy.OLDEST) {
            throw new IllegalArgumentException("小说列表不支持按最旧优先排序");
        }
        HttpUrl url = newHttpUrlBuilder().addPathSegment("novels")
                .addQueryParameter("o", Objects.requireNonNullElse(order, OrderBy.LATEST).getValue())
                .addQueryParameter("t", Objects.requireNonNullElse(timeOption, TimeOption.ALL).getValue())
                .build();
        return HtmlParser.parseNovelPage(executeGetRequest(url).requireHtml());
    }

    @Override
    public JmNovelDetail getNovelDetail(String novelId) {
        HttpUrl url = newHttpUrlBuilder().addPathSegment("novel").addPathSegment(novelId).build();
        JmHtmlResponse response = executeGetRequest(url);
        return HtmlParser.parseNovelDetail(response.requireHtml(), novelId, response.getUrl());
    }

    @Override
    public JmNovelChapter getNovelChapter(String chapterId, String lang) {
        // 网页的简繁转换由浏览器完成，服务端只返回原文。
        HttpUrl url = newHttpUrlBuilder().addPathSegment("novelchapters").addPathSegment(chapterId).build();
        JmHtmlResponse response = executeGetRequest(url);
        return HtmlParser.parseNovelChapter(response.requireHtml(), chapterId, response.getUrl());
    }

    @Override
    public JmNovelPage searchNovels(String searchQuery) {
        HttpUrl url = newHttpUrlBuilder().addPathSegments("search/novels")
                .addQueryParameter("search_query", searchQuery).build();
        return HtmlParser.parseNovelPage(executeGetRequest(url).requireHtml());
    }

    @Override
    public void toggleNovelLike(String novelId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment("ajax")
                .addPathSegment("vote_novel")
                .build();
        RequestBody body = new FormBody.Builder()
                .add("novel_id", novelId)
                .add("vote", "likes")
                .build();

        checkLikeResponse(postAction(url, body, "小说点赞"));
    }

    @Override
    public JmComment postNovelComment(String novelId, String commentText, String chapterId) {
        return submitPageComment("", "", novelId, chapterId, commentText, null);
    }

    @Override
    public JmComment replyToNovelComment(String novelId, String commentText, String parentCommentId, String chapterId) {
        return submitPageComment("", "", novelId, chapterId, commentText, requireParentId(parentCommentId));
    }

    @Override
    public void toggleNovelFavorite(String novelId) {
        OkHttpClient session = httpClient;
        HttpUrl url = newHttpUrlBuilder().addPathSegment("novel").addPathSegment(novelId).build();
        JmHtmlResponse page = executeHtmlRequest(session, getGetRequestBuilder(url).build());
        boolean favorite = HtmlParser.requireNovelFavorite(page.requireAccountContent(), novelId);
        HttpUrl action = formUrl(page, favorite ? "/ajax/delete_favorite_novel" : "/ajax/favorite_novel");
        FormBody.Builder form = new FormBody.Builder().add("novel_id", novelId);
        if (!favorite) {
            form.add("fid", "0");
        }
        submitAction(session, action, form.build(), favorite ? "取消收藏小说" : "收藏小说");
    }

    @Override
    public JmNovelFavoritePage getNovelFavorites(FavoriteQuery query) {
        String html = getFavoritePage(getLoggedInUserName(), "novels", query);
        return HtmlParser.parseNovelFavoritePage(html, query.getPage());
    }

    @Override
    public JmFavoriteFolderResult manageNovelFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String novelId) {
        return submitFavoriteFolder("novels", type, folderId, folderName, novelId);
    }

    @Override
    @Deprecated
    public Map buyNovelChapter(String chapterId) {
        throw new UnsupportedOperationException("Buy novel chapter via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public JmCreatorPage getCreatorAuthors(int page, String searchQuery) {
        HttpUrl url = creatorListUrl(true, searchQuery).build();
        HtmlParser.LibraryPage<JmCreatorMeta> result = creatorPage(url, page, HtmlParser::parseCreatorAuthors);
        return new JmCreatorPage(result.total(), result.items());
    }

    @Override
    public JmCreatorWorkPage getCreatorWorks(int page, String searchValue, String lang, String source) {
        HttpUrl.Builder url = creatorListUrl(false, searchValue);
        addCreatorFilters(url, lang, source);
        HtmlParser.LibraryPage<JmCreatorWorkMeta> result = creatorPage(url.build(), page, HtmlParser::parseCreatorWorks);
        return new JmCreatorWorkPage(result.total(), result.items(), result.filters());
    }

    @Override
    public JmCreatorAuthorWorksPage getCreatorAuthorWorks(String creatorId, String language, String source, int page) {
        HttpUrl.Builder url = newHttpUrlBuilder().addPathSegment("library").addPathSegment(creatorId);
        addCreatorFilters(url, language, source);
        return HtmlParser.parseCreatorAuthorWorks(getCreatorPage(url.build(), page), creatorId, page);
    }

    @Override
    public JmCreatorWorkInfo getCreatorWorkInfo(String workId) {
        return HtmlParser.parseCreatorWorkInfo(getCreatorWorkPage(workId), workId);
    }

    @Override
    public JmCreatorWorkDetail getCreatorWorkDetail(String workId) {
        return HtmlParser.parseCreatorWorkDetail(getCreatorWorkPage(workId), workId);
    }

    /**
     * 书库的作者和作品共用搜索表单，未指定关键词时直接访问对应列表。
     */
    private HttpUrl.Builder creatorListUrl(boolean authors, String search) {
        if (StringUtils.isNotBlank(search)) {
            return newHttpUrlBuilder().addPathSegment("blog_library.php")
                    .addQueryParameter("category", authors ? "art" : "alb").addQueryParameter("search_value", search);
        }
        return newHttpUrlBuilder().addPathSegment("blog_library").addPathSegment(authors ? "artists" : "albums");
    }

    private static void addCreatorFilters(HttpUrl.Builder url, String language, String source) {
        if (StringUtils.isNotBlank(language)) {
            url.addQueryParameter("language", language);
        }
        if (StringUtils.isNotBlank(source)) {
            url.addQueryParameter("service", source);
        }
    }

    private String getCreatorPage(HttpUrl url, int page) {
        if (page < 1) {
            throw new IllegalArgumentException("书库页码必须从 1 开始");
        }
        if (page > 1) {
            url = url.newBuilder().addQueryParameter("page", String.valueOf(page)).build();
        }
        return executeGetRequest(url).requireAccountContent();
    }

    /**
     * 网页只标注末页页码，需读取末页条数才能计算总数。超过可访问范围时保留当前页数据。
     */
    private <T> HtmlParser.LibraryPage<T> creatorPage(HttpUrl url, int page,
                                                     Function<String, HtmlParser.LibraryPage<T>> parser) {
        HtmlParser.LibraryPage<T> result = parser.apply(getCreatorPage(url, page));
        result.requirePage(page);
        if (result.number() < result.lastPage()) {
            HtmlParser.LibraryPage<T> last = parser.apply(getCreatorPage(url, result.lastPage()));
            result = result.withLastPage(last);
        }
        return result.forRequest(page);
    }

    private String getCreatorWorkPage(String workId) {
        // 作品 ID 可以单独定位作品，作者路径段传 0 时由网页加载实际作者信息。
        HttpUrl url = newHttpUrlBuilder().addPathSegments("library/0").addPathSegment(workId).build();
        return executeGetRequest(url).requireAccountContent();
    }

    // == 通知/任务/签到/每周必看/设置 ==

    @Override
    public JmNotificationPage getNotifications() {
        throw new UnsupportedOperationException("Get notifications via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public void markNotification(String id, int read) {
        throw new UnsupportedOperationException("Post notification via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public Map getUnreadCount() {
        throw new UnsupportedOperationException("Get unread count via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public boolean getAlbumSertracking(String id) {
        // 网页未提供单本查询接口。按追更列表查找，避免访问详情页改动观看历史。
        JmTrackingPage tracking = getAlbumTrackingList(1);
        // 越界空页可能只显示容量上限，只有首页的总数可以作为遍历结束条件。
        int total;
        try {
            total = Integer.parseInt(tracking.totalCnt());
        } catch (NumberFormatException e) {
            throw new ParseResponseException("追更总数无效", e);
        }
        Set<String> seen = new HashSet<>();
        for (int page = 1; ; page++) {
            int previous = seen.size();
            for (JmTrackingItem item : tracking.item()) {
                if (item.id().equals(id)) {
                    return true;
                }
                seen.add(item.id());
            }
            if (seen.size() >= total) {
                return false;
            }
            if (seen.size() == previous) {
                throw new ParseResponseException("追更列表分页未返回新作品，无法确认追更状态");
            }
            tracking = getAlbumTrackingList(page + 1);
        }
    }

    @Override
    public void setAlbumSertracking(String id) {
        OkHttpClient session = httpClient;
        HttpUrl url = newHttpUrlBuilder().addPathSegment("album").addPathSegment(id).build();
        JmHtmlResponse page = executeHtmlRequest(session, getGetRequestBuilder(url).build());
        HtmlParser.TrackingButton button = HtmlParser.parseTrackingButton(page.requireAccountContent(), id);
        FormBody.Builder form = new FormBody.Builder().add("album_id", id).add("track", button.tracked() ? "0" : "1");
        if (!button.tracked()) {
            form.add("sutime", button.updateTime());
        }
        HttpUrl action = formUrl(page, "/ajax/album_sertracking");
        submitAction(session, action, form.build(), button.tracked() ? "取消追更" : "开启追更");
    }

    @Override
    public JmTrackingPage getAlbumTrackingList(int page) {
        if (page < 1) {
            throw new IllegalArgumentException("追更列表页码必须从 1 开始");
        }
        HttpUrl.Builder url = newHttpUrlBuilder().addPathSegment("user")
                .addPathSegment(getLoggedInUserName()).addPathSegment("tracking");
        if (page > 1) {
            url.addQueryParameter("page", String.valueOf(page));
        }
        return HtmlParser.parseTrackingPage(executeGetRequest(url.build()).requireAccountContent());
    }

    @Override
    public JmTaskList getTasks(String type, String filter) {
        HttpUrl.Builder url = newHttpUrlBuilder().addPathSegment("user")
                .addPathSegment(getLoggedInUserName()).addPathSegment("achievements");
        if (StringUtils.isNotBlank(type)) {
            url.addQueryParameter("type", type);
        }
        if (StringUtils.isNotBlank(filter)) {
            url.addQueryParameter("filter", filter);
        }

        // 勋章等列表按页展示，保留网页顺序并防止重复页被当作新任务。
        Map<String, JmTaskItem> tasks = new LinkedHashMap<>();
        int lastPage = 1;
        for (int page = 1; page <= lastPage; page++) {
            if (page > 1) {
                url.setQueryParameter("page", String.valueOf(page));
            }
            String html = executeGetRequest(url.build()).requireAccountContent();
            HtmlParser.TaskPage result = HtmlParser.parseTaskPage(html, type, page);
            if (page == 1) {
                lastPage = result.lastPage();
            }
            int previous = tasks.size();
            for (JmTaskItem item : result.items()) {
                tasks.putIfAbsent(item.id(), item);
            }
            if (lastPage > 1 && tasks.size() == previous) {
                throw new ParseResponseException("任务分页未返回新任务");
            }
        }
        return new JmTaskList("", "", List.copyOf(tasks.values()));
    }

    @Override
    @Deprecated
    public Map claimTask(Map<String, String> body) {
        throw new UnsupportedOperationException("Claim task via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    @Deprecated
    public Map getCoinBuyList(Map<String, String> body) {
        throw new UnsupportedOperationException("Get coin buy list via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    @Deprecated
    public Map buyComicWithCoin(String comicId) {
        throw new UnsupportedOperationException("Buy comic with coin via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    @Deprecated
    public Map chargeCoins() {
        throw new UnsupportedOperationException("Charge coins via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    @Deprecated
    public Map setAdFree(Map<String, String> body) {
        throw new UnsupportedOperationException("Set ad free via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public JmDailyCheckInStatus getDailyCheckInStatus(String userId) {
        DailySession session = new DailySession();
        HtmlParser.DailyActivity activity = session.currentActivity();
        return HtmlParser.parseDailyStatus(activity, session.getEvent(activity.id()));
    }

    @Override
    public JmDailyCheckInResult doDailyCheckin(String userId, int dailyId) {
        DailySession session = new DailySession();
        if (dailyId != session.currentActivity().id()) {
            throw new ResponseException("签到活动已变更，请重新获取签到状态");
        }
        int step = HtmlParser.parseNextDailyStep(session.getEvent(dailyId));
        return HtmlParser.parseDailyCheckInResult(session.submit(dailyId, step));
    }

    /**
     * 一次签到查询或提交使用首页最终响应的源和登录会话。首页允许正常选线和跳转，
     * 之后的日历及提交请求不能换用另一条线路或另一个账号的 Cookie。
     */
    private final class DailySession implements CookieJar {
        private final CookieJar cookies = httpClient.cookieJar();
        private final String selectedDomain = getUsedDomain();
        private final OkHttpClient client = httpClient.newBuilder().cookieJar(this).followSslRedirects(false).build();
        private HttpUrl origin;
        private String avs;

        /**
         * 匿名请求也能取得日历，先从首页确认登录状态和活动。
         */
        private HtmlParser.DailyActivity currentActivity() {
            Request request = getGetRequestBuilder(newHttpUrlBuilder().build()).build();
            JmHtmlResponse home = executeHtmlRequest(client, request);
            origin = home.<Response>getRawResponse().request().url();
            return HtmlParser.parseDailyActivity(home.requireAccountContent());
        }

        /**
         * 只向提供签到入口的站点查询本次活动的日历和连续签到天数。
         */
        private String getEvent(int dailyId) {
            HttpUrl url = origin.resolve("/ajax/user_daily_event").newBuilder()
                    .addQueryParameter("daily_id", String.valueOf(dailyId)).build();
            String event = executeHtmlRequest(client, getGetRequestBuilder(url).build()).requireAccountContent();
            // 日历返回前若已换号，既不能展示旧进度，也不能据此提交。
            loadForRequest(url);
            return event;
        }

        /**
         * 按网页约定提交本次签到后的连续天数。
         */
        private String submit(int dailyId, int step) {
            HttpUrl url = origin.resolve("/ajax/user_daily_sign");
            RequestBody body = new FormBody.Builder()
                    .add("daily_id", String.valueOf(dailyId))
                    .add("oldStep", String.valueOf(step))
                    .build();
            return executeHtmlRequest(client, getPostRequestBuilder(url, body).build()).requireAccountContent();
        }

        /**
         * 每次重试和重定向都按实际目标取 Cookie，核对后直接使用同一份列表。
         */
        @Override
        public List<Cookie> loadForRequest(HttpUrl url) {
            synchronized (JmHtmlClient.this) {
                List<Cookie> current = cookies.loadForRequest(url);
                // 首页可能经过跳转，只有最后一次实际请求的会话与活动页面对应。
                if (origin == null) {
                    avs = sessionId(current);
                }
                if (!isCurrent(url, current)) {
                    throw new ResponseException("网页签到会话或线路已变更，请重新获取签到状态");
                }
                return current;
            }
        }

        /**
         * 切线或换号后，迟到的响应不能覆盖新会话的 Cookie。
         */
        @Override
        public void saveFromResponse(HttpUrl url, List<Cookie> updates) {
            synchronized (JmHtmlClient.this) {
                if (isCurrent(url, cookies.loadForRequest(url))) {
                    cookies.saveFromResponse(url, updates);
                }
            }
        }

        /**
         * 校验当前选线及身份，仅首页尚未确定最终访问地址。
         */
        private boolean isCurrent(HttpUrl url, List<Cookie> current) {
            return !isClientClosing() && Objects.equals(selectedDomain, getUsedDomain())
                    && (origin == null || JmApiClient.sameOrigin(origin, url))
                    && Objects.equals(avs, sessionId(current));
        }

        /**
         * 只比较登录标识，普通站点 Cookie 的更新不影响签到。
         */
        private String sessionId(List<Cookie> values) {
            for (Cookie cookie : values) {
                if ("AVS".equals(cookie.name())) return cookie.value();
            }
            return null;
        }
    }

    @Override
    public JmDailyCheckInResult doMakeupCheckin(String userId, int dailyId, LocalDate date) {
        throw new UnsupportedOperationException("Makeup checkin via HTML client is not currently supported. Use JmApiClient instead.");
    }

    @Override
    public List<JmDailyCheckInOption> getDailyCheckInOptions(String userId) {
        return HtmlParser.parseDailyCheckInOptions(getDailyHistoryPage(null));
    }

    @Override
    public List<JmDailyCheckInMonth> filterDailyCheckInList(String filter) {
        if (StringUtils.isBlank(filter)) {
            throw new IllegalArgumentException("签到年份筛选条件不能为空");
        }
        return HtmlParser.parseDailyCheckInMonths(getDailyHistoryPage(filter), filter);
    }

    private String getDailyHistoryPage(String year) {
        HttpUrl.Builder url = newHttpUrlBuilder().addPathSegment("user")
                .addPathSegment(getLoggedInUserName()).addPathSegment("daily");
        if (year != null) {
            url.addQueryParameter("year", year);
        }
        return executeGetRequest(url.build()).requireAccountContent();
    }

    @Override
    public JmWeeklyPicksList getWeeklyPicksList() {
        HttpUrl url = newHttpUrlBuilder().addPathSegment("week").build();
        return HtmlParser.parseWeeklyList(executeGetRequest(url).requireHtml());
    }

    @Override
    public JmWeeklyPicksDetail getWeeklyPicksDetail(String categoryId, String type, int page) {
        Objects.requireNonNull(categoryId, "请指定期数 ID 或使用空字符串获取最新一期");
        if (StringUtils.isBlank(type) || page < 1) {
            throw new IllegalArgumentException("每周必看的分栏不能为空，页码必须从 1 开始");
        }
        HttpUrl.Builder url = newHttpUrlBuilder().addPathSegment("week");
        if (!categoryId.isEmpty()) {
            url.addPathSegment(categoryId);
        }
        url.addQueryParameter("type", type).addQueryParameter("page", String.valueOf(page));
        return HtmlParser.parseWeeklyDetail(executeGetRequest(url.build()).requireHtml(), page);
    }

    // == 辅助方法 ==

    /**
     * 获取一个可用的禁漫网址
     *
     * @return 可用的禁漫网址
     */
    public String getHtmlUrl() {
        // 永久入口可能经过多次 301 才以 302 指向站点。读取跳转头即可，不访问最终站点。
        OkHttpClient client = httpClient.newBuilder().followRedirects(false).cookieJar(CookieJar.NO_COOKIES).build();
        HttpUrl url = HttpUrl.get(JmConstants.JM_REDIRECT_URL);
        for (int hop = 0; hop < 20; hop++) {
            try (Response response = client.newCall(getGetRequestBuilder(url).build()).execute()) {
                if (response.code() != 301 && response.code() != 302) {
                    throw new ResponseException("域名入口未返回跳转", response.code());
                }
                String location = response.header("Location");
                HttpUrl target = StringUtils.isBlank(location) ? null : response.request().url().resolve(location);
                if (target == null || !target.isHttps()) {
                    throw new ResponseException("域名入口缺少有效的 HTTPS 跳转地址");
                }
                if (response.code() == 302) {
                    return target.toString();
                }
                url = target;
            } catch (IOException e) {
                throw new NetworkException("Failed to get html url", e);
            }
        }
        throw new ResponseException("域名入口跳转次数过多");
    }

    /**
     * 获取一个可用的禁漫域名
     *
     * @return 可用的禁漫域名
     */
    public String getHtmlDomain() {
        return HtmlParser.parseUrlDomain(getHtmlUrl());
    }

    /**
     * 获取所有禁漫网页域名。
     *
     * @return 禁漫网页域名列表
     */
    public List<String> getHtmlDomainAll() {
        try {
            JmHtmlResponse jmHtmlResponse = executeGetRequest(HttpUrl.parse(JmConstants.JM_PUB_URL));
            return HtmlParser.parseJmPubHtml(jmHtmlResponse.getHtml());
        } catch (ResponseException e) {
            throw new ResponseException("Failed to get html domains: " + e.getMessage());
        } catch (NetworkException e) {
            throw new NetworkException("Failed to get html domains", e);
        }
    }

    /**
     * 从 GitHub Pages 并发获取所有禁漫域名。
     * GitHub 上多个索引页（/go/300.html ~ /go/309.html）各列了一些可用域名，
     * 汇总去重后返回，同时过滤掉 jm365 开头的（实测不可用）。
     * 请求不跟随重定向，因为中间域名可能只返回 302。
     *
     * @return 禁漫网页域名列表
     */
    public List<String> getHtmlDomainAllViaGithub() {
        String template = "https://jmcmomic.github.io/go/";
        int[] indexRange = new int[]{300, 309};
        List<String> urlsToFetch = new ArrayList<>();
        for (int i = indexRange[0]; i <= indexRange[1]; i++) {
            urlsToFetch.add(template + i + ".html");
        }

        // 并发数取"URL数量"和"CPU核心数*2"的较小值，避免创建过多线程
        int poolSize = Math.min(urlsToFetch.size(), Runtime.getRuntime().availableProcessors() * 2);
        ExecutorService executor = Executors.newFixedThreadPool(poolSize);

        try {
            // 并发读取，按索引页及页内顺序合并，避免网络响应顺序影响选线。
            List<CompletableFuture<List<String>>> futures = new ArrayList<>();
            for (String url : urlsToFetch) {
                CompletableFuture<List<String>> future = CompletableFuture.supplyAsync(() -> {
                    if (isClientClosing()) {
                        return List.of();
                    }
                    OkHttpClient client = httpClient.newBuilder().followRedirects(false).build();
                    Request request = new Request.Builder()
                            .url(url)
                            .get()
                            .build();
                    try (Response response = client.newCall(request).execute()) {
                        JmHtmlResponse jmHtmlResponse = new JmHtmlResponse(response);
                        jmHtmlResponse.requireSuccess();
                        return HtmlParser.parseJmPubHtml(jmHtmlResponse.getHtml());
                    } catch (IOException e) {
                        throw new NetworkException("Request failed due to I/O error", e);
                    }
                }, executor);
                futures.add(future);
            }

            // 等待所有并发请求完成
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
            return futures.stream()
                    .flatMap(future -> future.join().stream())
                    .filter(domain -> !domain.startsWith("jm365"))
                    .distinct()
                    .collect(Collectors.toList());
        } finally {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(60, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    private JmHtmlResponse executeGetRequest(HttpUrl url) {
        return executeHtmlRequest(httpClient, getGetRequestBuilder(url).build());
    }

    /**
     * 页面可能经过重定向，表单只提交到提供页面的候选站点。
     */
    private HttpUrl formUrl(JmHtmlResponse page, String path) {
        HttpUrl origin = page.<Response>getRawResponse().request().url();
        if (!origin.isHttps() || origin.port() != 443) {
            throw new ResponseException("网页表单来源与站点不符");
        }
        domainManager.requireCandidateDomain(origin.host());
        return origin.resolve(path);
    }

    /**
     * 写操作在连接中断时可能已经生效，不能因未收到回执而重放表单。
     * 从页面取得状态的操作沿用读取该页面的会话和线路。
     */
    private String submitOnce(OkHttpClient session, HttpUrl url, FormBody body) {
        if (session != httpClient) {
            throw new ResponseException("登录会话已变更，请重新读取后再提交");
        }
        if (JmConstants.PLACEHOLDER_HOST.equals(url.host())) {
            String host = domainManager.getBestDomain();
            if (host == null) {
                throw new NetworkException("没有可用的网页线路");
            }
            url = url.newBuilder().host(host).build();
        }
        OkHttpClient client = RetryAndDomainRedirectInterceptor.singleAttemptBuilder(session)
                .followSslRedirects(false).build();
        return executeHtmlRequest(client, getPostRequestBuilder(url, body).build()).requireAccountContent();
    }

    private JsonObject submitAction(OkHttpClient session, HttpUrl url, FormBody body, String action) {
        JsonObject data = parseActionResponse(submitOnce(session, url, body), action);
        if (!"1".equals(actionField(data, "status")) || "true".equals(actionField(data, "err"))) {
            throw actionFailure(data, action);
        }
        return data;
    }

    /**
     * AJAX 写操作可能在 HTTP 200 中返回业务错误。
     */
    private JsonObject postAction(HttpUrl url, RequestBody body, String action) {
        String json = executePostRequest(url, body).requireAccountContent();
        JsonObject data = parseActionResponse(json, action);
        if ("true".equals(actionField(data, "err"))) {
            throw actionFailure(data, action);
        }
        return data;
    }

    private static JsonObject parseActionResponse(String json, String action) {
        try {
            return JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new ParseResponseException(action + "响应格式异常", e);
        }
    }

    private static String actionField(JsonObject data, String name) {
        JsonElement field = data.get(name);
        return field != null && field.isJsonPrimitive() ? field.getAsString() : "";
    }

    private static ResponseException actionFailure(JsonObject data, String action) {
        String message = StringUtils.firstNonBlank(actionField(data, "msg"), actionField(data, "message"));
        if (message == null && data.get("errors") instanceof JsonArray errors
                && !errors.isEmpty() && errors.get(0).isJsonPrimitive()) {
            message = errors.get(0).getAsString();
        }
        String text = message == null ? "" : Jsoup.parseBodyFragment(message).text();
        return new ResponseException(StringUtils.defaultIfBlank(text, action + "失败"));
    }

    /**
     * 点赞成功时可能只返回 likes 和 msg，失败时检查显式状态及网页错误提示。
     */
    private static void checkLikeResponse(JsonObject data) {
        String status = actionField(data, "status");
        if ((!status.isEmpty() && !"1".equals(status))
                || (status.isEmpty() && actionField(data, "likes").isEmpty())
                || Jsoup.parseBodyFragment(actionField(data, "msg")).selectFirst(".alert-danger") != null) {
            throw actionFailure(data, "点赞");
        }
    }

    /**
     * 使用指定客户端发送网页请求，在释放底层响应前读取并校验正文。
     */
    private JmHtmlResponse executeHtmlRequest(OkHttpClient client, Request request) {
        try (Response response = client.newCall(request).execute()) {
            JmHtmlResponse jmHtmlResponse = new JmHtmlResponse(response);
            jmHtmlResponse.requireSuccess();
            return jmHtmlResponse;
        } catch (IOException e) {
            throw new NetworkException("Request failed due to I/O error", e);
        }
    }

    private JmHtmlResponse executePostRequest(HttpUrl url, RequestBody requestBody) {
        return executeHtmlRequest(httpClient, getPostRequestBuilder(url, requestBody).build());
    }

    /**
     * 往 URL 路径里追加分类信息（网页端用路径传分类，和 API 客户端的查询参数不同）。
     *
     * @param builder     URL 构建器
     * @param category    主分类，null 或 ALL 时不追加
     * @param subCategory 子分类，可选
     */
    private void buildCategoryPath(HttpUrl.Builder builder, Category category, SubCategory subCategory) {
        if (category == null || category == Category.ALL) {
            return;
        }
        builder.addPathSegment(category.getValue());
        if (subCategory != null) {
            builder.addPathSegment("sub").addPathSegment(subCategory.getValue());
        }
    }

    /**
     * 判断页面是不是本子详情页。精确匹配时禁漫会 302 到详情页，
     * 详情页有 id="book-name"，列表页没有。
     */
    private boolean isAlbumDetailPage(String html) {
        return html.contains("id=\"book-name\"");
    }
}
