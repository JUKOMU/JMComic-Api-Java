package io.github.jukomu.jmcomic.api.client;

import io.github.jukomu.jmcomic.api.enums.FavoriteFolderType;
import io.github.jukomu.jmcomic.api.enums.VoteType;
import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * @author JUKOMU
 * @Description: jmcomic-api-java 的核心客户端公开接口，
 * 定义核心业务操作
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public interface JmClient {

    // == 核心数据获取层 ==

    /**
     * 根据本子id获取本子详情
     *
     * @param albumId 本子id
     * @return 本子详情对象
     */
    JmAlbum getAlbum(String albumId);

    /**
     * 获取指定章节的阅读数据，包含该章的图片列表。
     *
     * @param comicId 章节 ID，单行本使用本子 ID
     * @return 阅读数据（包含图片列表的 JmAlbum）
     */
    JmAlbum getComicRead(String comicId);

    /**
     * 根据章节id获取章节详情
     *
     * @param photoId 章节id
     * @return 章节详情对象
     */
    JmPhoto getPhoto(String photoId);

    /**
     * 搜索本子。移动端分别提交年份和月份，保留时间范围。
     * 网页端指定年份时忽略时间范围，未指定年份时忽略月份。
     *
     * @param query 搜索的参数
     * @return 搜索页的一页结果
     */
    JmSearchPage search(SearchQuery query);

    /**
     * 获取图片数据，按章节元数据重组图片，GIF 保留原始数据。
     *
     * @param image 图片信息
     * @return 图片的二进制数据
     * @throws ResponseException 响应为空或无法识别图片文件头
     */
    byte[] fetchImageBytes(JmImage image);

    /**
     * 获取分类排行
     *
     * @param query 分类的参数
     * @return 分类列表页的一页结果
     */
    JmSearchPage getCategories(SearchQuery query);

    /**
     * 获取主分类和副分类。网页端按主分类分别查询，分类 ID 为空字符串，标签区块为空列表。
     *
     * @return 分类列表
     */
    JmCategoryList getCategoriesList();

    /**
     * 获取本子下载信息，仅移动端支持。
     *
     * @param albumId 本子ID
     * @return 下载信息
     */
    JmAlbumDownloadInfo getAlbumDownloadInfo(String albumId);

    // == 会话/用户管理 ==

    /**
     * 登录
     *
     * @param username 用户名
     * @param password 密码
     * @return 登录用户信息，网页端仅填充用户名
     */
    JmUserInfo login(String username, String password);

    /**
     * 注册新用户
     *
     * @param username        用户名
     * @param password        密码
     * @param passwordConfirm 确认密码
     * @param email           邮箱
     * @return 注册结果（原始JSON Map）
     */
    @Deprecated
    Map register(String username, String password, String passwordConfirm, String email);

    /**
     * 登出
     */
    void logout();

    /**
     * 忘记密码（发送重置邮件）
     *
     * @param email 邮箱
     */
    @Deprecated
    void forgotPassword(String email);

    /**
     * 获取当前用户的个人资料。
     *
     * @param uid 当前用户 ID，网页端忽略该参数，可传 {@code null}
     * @return 用户个人资料
     */
    JmUserProfile getUserProfile(String uid);

    /**
     * 编辑当前用户的个人资料，未指定的字段保留原值。
     *
     * @param uid    当前用户 ID，网页端忽略该参数，可传 {@code null}
     * @param params 要更新的字段键值对，例如 {@code Map.of("nickname", "新昵称")}
     * @return 更新后的用户个人资料
     */
    JmUserProfile editUserProfile(String uid, Map<String, String> params);

    // == 评论系统 ==

    /**
     * 获取本子、小说、小说章节或博客的评论列表。按用户查询仅移动端支持。
     * <p>使用示例：
     * <pre>{@code
     *   // 获取本子评论
     *   client.getComments(ForumQuery.album("1173049").page(1).build());
     *   // 获取小说评论
     *   client.getComments(ForumQuery.novel("12345").page(1).build());
     *   // 获取小说某章评论
     *   client.getComments(ForumQuery.novelChapter("12345", "67890").page(1).build());
     * }</pre>
     *
     * @param query 论坛查询参数（见 {@link ForumQuery} 静态工厂方法）
     * @return 评论列表的一页结果
     */
    JmCommentList getComments(ForumQuery query);

    /**
     * 发表本子评论
     *
     * @param entityId    本子ID
     * @param commentText 评论内容
     * @return 用户评论对象
     */
    JmComment postComment(String entityId, String commentText);

    /**
     * 回复本子评论
     *
     * @param entityId        本子ID
     * @param commentText     评论内容
     * @param parentCommentId 被回复评论的id
     * @return 用户评论对象
     */
    JmComment replyToComment(String entityId, String commentText, String parentCommentId);

    /**
     * 对博客发表评论。
     *
     * @param albumId     博客所属本子ID
     * @param blogId      博客ID
     * @param commentText 评论内容
     * @return 用户评论对象
     */
    JmComment postBlogComment(String albumId, String blogId, String commentText);

    /**
     * 回复博客下的评论。
     *
     * @param albumId         博客所属本子ID
     * @param blogId          博客ID
     * @param commentText     评论内容
     * @param parentCommentId 被回复的评论ID
     * @return 用户评论对象
     */
    JmComment replyToBlogComment(String albumId, String blogId, String commentText, String parentCommentId);

    /**
     * 按目标评论或回复自身的 CID 删除，仅移动端支持。权限由服务端校验。
     *
     * @param commentId 目标 CID，不能使用回复的父评论 ID 代替
     * @throws ResponseException 服务端拒绝删除或未确认成功
     */
    void deleteComment(String commentId);

    /**
     * 删除指定评论或回复。网页端根据评论中的关联 ID 确定所属漫画、博客或小说。
     *
     * @param comment 从评论列表取得的目标项，必须包含自身 CID
     * @throws ResponseException 服务端拒绝删除或未确认成功
     */
    void deleteComment(JmComment comment);

    /**
     * 对评论进行投票（点赞/点踩）
     *
     * @param commentId 评论ID
     * @param voteType  投票类型（赞/踩）
     * @return 投票结果
     * @deprecated 该功能已被 JM 平台停用，服务端返回"评价已停用"
     */
    @Deprecated
    JmVoteResult voteComment(String commentId, VoteType voteType);

    // == 收藏系统 ==

    /**
     * 获取收藏夹
     *
     * @param query 收藏夹的参数
     * @return 收藏夹的一页结果
     */
    JmFavoritePage getFavorites(FavoriteQuery query);

    /**
     * 新建、重命名或删除收藏夹，或将已收藏的本子移入指定收藏夹。
     *
     * @param type       操作类型 (add/edit/move/del)
     * @param folderId   文件夹ID
     * @param folderName 文件夹名称（添加/重命名时需要）
     * @param albumId    本子ID（移动时需要）
     * @return 操作结果
     */
    JmFavoriteFolderResult manageFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String albumId);

    /**
     * 切换本子的收藏状态（收藏/取消收藏）。
     *
     * @param albumId  本子/章节的id
     * @param folderId 目标收藏夹 ID，移动端忽略该参数
     */
    void toggleAlbumFavorite(String albumId, String folderId);

    /**
     * 获取收藏标签列表，仅移动端支持。
     *
     * @return 收藏标签列表
     */
    List<JmTagFavorite> getTagsFavorite();

    /**
     * 添加收藏标签，仅移动端支持。
     *
     * @param tags 标签名称列表
     */
    void addFavoriteTags(List<String> tags);

    /**
     * 删除收藏标签，仅移动端支持。
     *
     * @param tags 标签名称列表
     */
    void removeFavoriteTags(List<String> tags);

    /**
     * 获取当前账号的标签屏蔽设置，包含可选标签、已保存选择和编辑权限。
     * 网页端不提供上次确认时间和下次可编辑时间。
     */
    JmTagBlockStatus getTagsBlock();

    /**
     * 使用完整的标签选择覆盖当前屏蔽设置。写入结果不确定时应重新读取设置核对。
     *
     * @param tags 要屏蔽的全部标签，空列表表示清空屏蔽
     * @throws IllegalArgumentException 列表为 null 或含空白、null 标签
     * @throws ResponseException        服务端拒绝保存或未确认成功
     */
    void setBlockedTags(List<String> tags);

    // == 点赞 ==

    /**
     * 为本子点赞，不支持取消点赞。
     *
     * @param albumId 本子ID
     */
    void toggleAlbumLike(String albumId);

    // == 浏览历史 ==

    /**
     * 获取最近 20 条观看历史，不分页。
     *
     * @return 观看历史列表
     */
    List<JmAlbumMeta> getWatchHistory();

    /**
     * 删除观看历史记录
     *
     * @param id 要删除的漫画ID
     */
    void deleteWatchHistory(String id);

    // == 发现与浏览 ==

    /**
     * 获取热门搜索标签
     *
     * @return 热门标签列表（每个元素为标签文本）
     */
    List<String> getHotTags();

    /**
     * 获取最新上架的本子
     *
     * @param page 页码（从1开始）
     * @return 搜索分页结果
     */
    JmSearchPage getLatest(int page);

    /**
     * 获取随机推荐，仅移动端支持。
     *
     * @return 随机推荐列表
     */
    List<JmAlbumMeta> getRandomRecommend();

    /**
     * 获取首页推荐栏分类
     *
     * @return 首页推荐栏分类列表
     */
    List<JmPromoteCategory> getPromote();

    /**
     * 获取首页推荐栏分类详情（分页）
     *
     * @param category 推荐栏分类
     * @param page     页码（从1开始）
     * @return 分页结果
     */
    JmSearchPage getPromoteList(JmPromoteCategory category, int page);

    /**
     * 获取已完结的全部类型连载。网页端第一页返回全部作品，后续页为空。
     *
     * @param page 页码（从1开始）
     * @return 连载列表分页结果
     */
    JmSearchPage getSerialization(int page);

    /**
     * 获取每周必看列表。期数标题可能为空，查询详情时使用期数 ID。
     *
     * @return 每周必看列表数据
     */
    JmWeeklyPicksList getWeeklyPicksList();

    /**
     * 按期数和分栏获取每周必看的一页内容。服务端在越界时可能重复返回已有条目，
     * 客户端保留返回的列表，调用方可在累计条数达到总数时停止翻页。
     *
     * @param categoryId 期数 ID，空字符串表示最新一期
     * @param type       分栏 ID，取自 {@link #getWeeklyPicksList()}，如 manga 或 another
     * @param page       页码，从 1 开始
     * @return 当前页及该分栏的总条数
     */
    JmWeeklyPicksDetail getWeeklyPicksDetail(String categoryId, String type, int page);

    // == 通知与活动 ==

    /**
     * 获取通知列表，仅移动端支持。
     *
     * @return 通知列表分页结果
     */
    JmNotificationPage getNotifications();

    /**
     * 标记通知，仅移动端支持。
     *
     * @param id   通知ID
     * @param read 0=标记为未读, 1=标记为已读
     */
    void markNotification(String id, int read);

    /**
     * 获取未读通知数量，仅移动端支持。
     *
     * @return 未读通知数量（原始JSON Map）
     */
    Map getUnreadCount();

    /**
     * 获取本子的连载跟踪状态
     *
     * @param id 本子ID
     * @return true=已跟踪, false=未跟踪
     */
    boolean getAlbumSertracking(String id);

    /**
     * 切换本子的连载跟踪状态。网页端会读取本子详情以确认当前状态。
     *
     * @param id 本子ID
     */
    void setAlbumSertracking(String id);

    /**
     * 获取连载跟踪列表。网页端返回的封面地址可能为相对路径，更新时间为空字符串。
     *
     * @param page 页码（从1开始）
     * @return 跟踪列表分页结果
     */
    JmTrackingPage getAlbumTrackingList(int page);

    /**
     * 获取任务列表。网页端合并各页可见的任务，不提供任务规则和起止时间。
     *
     * @param type   任务类型，称号为 {@code title}，勋章为 {@code badge}，金币为 {@code coin}，经验为 {@code exp}
     * @param filter 筛选条件，查询称号或勋章时，空字符串表示我的，{@code all} 表示全部
     * @return 任务列表
     */
    JmTaskList getTasks(String type, String filter);

    /**
     * 领取任务奖励
     *
     * @param body 任务提交数据键值对
     * @return 领取结果（原始JSON Map）
     */
    @Deprecated
    Map claimTask(Map<String, String> body);

    /**
     * 获取金币购买列表（兑换商店）
     *
     * @param body 请求参数键值对
     * @return 购买列表（原始JSON Map）
     */
    @Deprecated
    Map getCoinBuyList(Map<String, String> body);

    /**
     * 使用金币购买漫画
     *
     * @param comicId 漫画ID
     * @return 购买结果（原始JSON Map）
     */
    @Deprecated
    Map buyComicWithCoin(String comicId);

    /**
     * 充值金币
     *
     * @return 充值结果（原始JSON Map）
     */
    @Deprecated
    Map chargeCoins();

    /**
     * 设置免广告状态
     *
     * @param body 请求参数键值对
     * @return 设置结果（原始JSON Map）
     */
    @Deprecated
    Map setAdFree(Map<String, String> body);

    /**
     * 获取当前签到活动及记录。签到成功后，服务端的记录和进度可能延迟更新。
     *
     * @param userId 当前用户 ID，网页端忽略该参数，可传 {@code null}
     * @return 签到状态
     * @throws ResponseException      服务端返回业务错误
     * @throws ParseResponseException 响应结构异常或缺少活动 ID
     */
    JmDailyCheckInStatus getDailyCheckInStatus(String userId);

    /**
     * 执行每日签到，直接返回本次签到回执，不等待签到状态更新。
     *
     * @param userId  当前用户 ID，网页端忽略该参数，可传 {@code null}
     * @param dailyId 签到活动 ID，取自 {@link JmDailyCheckInStatus#dailyId()}
     * @return 签到回执，未提供奖励数值时金币和经验为 null
     * @throws ResponseException      重复签到、服务端返回业务错误或无法确认签到成功
     * @throws ParseResponseException 回执缺少有效消息或格式异常
     */
    JmDailyCheckInResult doDailyCheckin(String userId, int dailyId);

    /**
     * 为指定日期补签，仅移动端支持。可用额度见 {@link JmDailyCheckInStatus}，最终资格由服务端判断。
     *
     * @param userId  当前登录用户的 uid
     * @param dailyId 签到活动 ID
     * @param date    补签日期，按日历日期直接提交，不作时区转换
     * @return 补签回执，未提供奖励数值时金币和经验为 null
     * @throws ResponseException 额度不足、重复签到或无法确认补签成功
     */
    JmDailyCheckInResult doMakeupCheckin(String userId, int dailyId, LocalDate date);

    /**
     * 获取签到历史可筛选的年份。
     *
     * @param userId 当前用户 ID，网页端忽略该参数，可传 {@code null}
     * @return 按服务端顺序排列的年份选项，可将标题传给 {@link #filterDailyCheckInList(String)}
     * @throws ResponseException      服务端返回业务错误
     * @throws ParseResponseException 响应数据缺失或选项格式异常
     */
    List<JmDailyCheckInOption> getDailyCheckInOptions(String userId);

    /**
     * 按年份筛选签到历史中的月份。网页端的月份条目 ID 为空字符串。
     *
     * @param filter 年份选项的 {@link JmDailyCheckInOption#title()}，例如 "2025"
     * @return 按服务端顺序排列的月份条目
     * @throws IllegalArgumentException 筛选条件为 null 或空白
     * @throws ResponseException        服务端返回业务错误
     * @throws ParseResponseException   响应数据缺失或月份条目格式异常
     */
    List<JmDailyCheckInMonth> filterDailyCheckInList(String filter);
}
