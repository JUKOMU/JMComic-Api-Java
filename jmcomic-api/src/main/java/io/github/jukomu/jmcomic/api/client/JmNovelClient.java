package io.github.jukomu.jmcomic.api.client;

import io.github.jukomu.jmcomic.api.enums.FavoriteFolderType;
import io.github.jukomu.jmcomic.api.enums.OrderBy;
import io.github.jukomu.jmcomic.api.enums.TimeOption;
import io.github.jukomu.jmcomic.api.model.*;

import java.util.Map;

/**
 * @author JUKOMU
 * @Description: jmcomic-api-java 的小说子系统客户端公开接口，
 * @Project: JMComic-Api-Java
 * @Date: 2026/4/30
 */
public interface JmNovelClient {

    // == 小说子系统 ==

    /**
     * 获取小说列表
     *
     * @param order      排序方式，默认 {@link OrderBy#LATEST}，按章节数排序使用 {@link OrderBy#MOST_IMAGES}
     * @param timeOption 时间范围，默认 {@link TimeOption#ALL}
     * @return 小说列表
     * @throws IllegalArgumentException 排序方式为 {@link OrderBy#OLDEST}
     */
    JmNovelPage getNovelList(OrderBy order, TimeOption timeOption);

    /**
     * 获取小说详情
     *
     * @param novelId 小说ID
     * @return 小说详情
     */
    JmNovelDetail getNovelDetail(String novelId);

    /**
     * 获取小说章节的原始 HTML 和纯文本。
     *
     * @param chapterId 章节ID
     * @param lang      语言代码，网页端忽略该参数并返回原文
     * @return 小说章节内容
     */
    JmNovelChapter getNovelChapter(String chapterId, String lang);

    /**
     * 搜索小说
     *
     * @param searchQuery 搜索关键词
     * @return 小说搜索结果
     */
    JmNovelPage searchNovels(String searchQuery);

    /**
     * 为小说点赞，不支持取消点赞。
     *
     * @param novelId 小说ID
     */
    void toggleNovelLike(String novelId);

    /**
     * 发表小说或章节评论，仅移动端支持。
     *
     * @param novelId     小说ID
     * @param commentText 评论内容
     * @param chapterId   章节ID，非章节评论时传 null
     * @return 用户评论对象
     */
    JmComment postNovelComment(String novelId, String commentText, String chapterId);

    /**
     * 回复小说或章节评论，仅移动端支持。
     *
     * @param novelId         小说ID
     * @param commentText     评论内容
     * @param parentCommentId 被回复的评论ID
     * @param chapterId       章节ID，非章节评论时传 null
     * @return 用户评论对象
     */
    JmComment replyToNovelComment(String novelId, String commentText, String parentCommentId, String chapterId);

    /**
     * 收藏或取消收藏小说，仅移动端支持。
     *
     * @param novelId 小说ID
     */
    void toggleNovelFavorite(String novelId);

    /**
     * 分页获取收藏的小说。
     *
     * @param query 收藏查询条件，收藏夹 ID 为 0 时查询全部
     * @return 小说收藏夹分页结果
     */
    JmNovelFavoritePage getNovelFavorites(FavoriteQuery query);

    /**
     * 新建、重命名或删除小说收藏夹，或将小说移入指定收藏夹，仅移动端支持。
     *
     * @param type       操作类型
     * @param folderId   文件夹ID
     * @param folderName 文件夹名称
     * @param novelId    小说ID（移动时需要）
     * @return 操作结果
     */
    JmFavoriteFolderResult manageNovelFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String novelId);

    /**
     * 购买小说章节（消耗金币）
     *
     * @param chapterId 章节ID
     * @return 购买结果（原始JSON Map）
     */
    @Deprecated
    Map buyNovelChapter(String chapterId);
}
