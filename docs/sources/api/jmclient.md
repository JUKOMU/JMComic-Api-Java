# JmClient 接口

<div class="jm-status" data-api-status="reference"></div>

[查看接口可用性和检测规则](status.md)

`JmClient` 定义漫画、评论、收藏和用户等通用操作。调用 `JmComic.newApiClientAsync(config)` 或 `JmComic.newHtmlClientAsync(config)` 后，通过返回的 Future 获取初始化完成的客户端。

## 获取实例

```java
JmConfiguration config = new JmConfiguration.Builder()
        .clientType(ClientType.API)
        .build();

try (AbstractJmClient client = JmComic.newApiClientAsync(config).join()) {
    // 使用已经完成初始化的 client
} catch (CompletionException e) {
    if (e.getCause() instanceof JmClientInitializationException initializationException) {
        System.err.println("客户端初始化失败: " + initializationException.getMessage());
    } else {
        throw e;
    }
}
```

`newApiClient()` 和 `newHtmlClient()` 为兼容旧代码继续保留，但已弃用。它们仍会立即返回；初始化失败不会抛给 executor 线程的默认未捕获异常处理器。新代码应使用异步工厂观察初始化结果。

## 漫画相关

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getAlbum(String albumId)` | `JmAlbum` | 获取本子详情 |
| `getComicRead(String comicId)` | `JmAlbum` | 获取阅读数据（含图片列表） |
| `getPhoto(String photoId)` | `JmPhoto` | 获取章节详情 |
| `search(SearchQuery query)` | `JmSearchPage` | 搜索本子，网页端指定年份后忽略 `TimeOption` |
| `getCategories(SearchQuery query)` | `JmSearchPage` | 获取分类排行 |
| `getCategoriesList()` | `JmCategoryList` | 获取分类列表 |
| `fetchImageBytes(JmImage image)` | `byte[]` | 获取图片二进制数据 |
| `getAlbumDownloadInfo(String albumId)` | `JmAlbumDownloadInfo` | 获取整包下载信息，仅移动端保留此接口。需要手动输入验证码，不参与自动检测 |

## 用户与会话

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `login(String, String)` | `JmUserInfo` | 登录，网页端返回的用户信息仅填充用户名 |
| `logout()` | `void` | 登出 |
| `getUserProfile(String uid)` | `JmUserProfile` | 获取当前用户资料。移动端响应可不含用户名和邮箱，网页端忽略 `uid` |
| `editUserProfile(String uid, Map)` | `JmUserProfile` | 编辑当前用户资料，网页端忽略 `uid` |

## 评论

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getComments(ForumQuery)` | `JmCommentList` | 获取评论列表，按用户查询仅移动端支持 |
| `postComment(String, String)` | `JmComment` | 发表本子评论 |
| `replyToComment(String, String, String)` | `JmComment` | 回复本子评论 |
| `deleteComment(String)` | `void` | 按评论或回复自身的 CID 删除，仅移动端 |
| `deleteComment(JmComment)` | `void` | 删除指定评论或回复 |
| `postBlogComment(String, String, String)` | `JmComment` | 发表博客评论 |
| `replyToBlogComment(String, String, String, String)` | `JmComment` | 回复博客评论 |

## 收藏

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getFavorites(FavoriteQuery)` | `JmFavoritePage` | 按收藏夹和页码查询，支持按收藏时间或更新时间排序 |
| `toggleAlbumFavorite(String, String)` | `void` | 切换收藏状态，移动端忽略收藏夹 ID |
| `manageFavoriteFolder(...)` | `JmFavoriteFolderResult` | 管理收藏文件夹 |
| `getTagsFavorite()` | `List<JmTagFavorite>` | 获取收藏标签，仅移动端 |
| `addFavoriteTags(List)` | `void` | 添加收藏标签，仅移动端 |
| `removeFavoriteTags(List)` | `void` | 删除收藏标签，仅移动端 |
| `getTagsBlock()` | `JmTagBlockStatus` | 获取屏蔽选择、可选标签和编辑权限 |
| `setBlockedTags(List<String>)` | `void` | 覆盖全部屏蔽选择，空列表表示清空 |

## 发现

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getHotTags()` | `List<String>` | 热门标签 |
| `getLatest(int page)` | `JmSearchPage` | 最新上架 |
| `getRandomRecommend()` | `List<JmAlbumMeta>` | 随机推荐，仅移动端 |
| `getPromote()` | `List<JmPromoteCategory>` | 首页推荐栏 |
| `getPromoteList(JmPromoteCategory, int)` | `JmSearchPage` | 查询指定推荐栏的作品列表 |
| `getWeeklyPicksList()` | `JmWeeklyPicksList` | 每周必看列表 |
| `getWeeklyPicksDetail(String, String, int)` | `JmWeeklyPicksDetail` | 按期数 ID、分栏 ID 和页码查询，空字符串表示最新一期，保留服务端重复返回的条目 |
| `getSerialization(int page)` | `JmSearchPage` | 已完结的全部类型连载，网页端仅第一页有数据 |

## 通知与追踪

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getNotifications()` | `JmNotificationPage` | 通知列表，仅移动端 |
| `markNotification(String, int)` | `void` | 标记通知，仅移动端 |
| `getUnreadCount()` | `Map` | 未读数量，仅移动端 |
| `getAlbumTrackingList(int)` | `JmTrackingPage` | 追踪列表 |
| `getAlbumSertracking(String)` | `boolean` | 查询追踪状态 |
| `setAlbumSertracking(String)` | `void` | 切换追踪状态 |

## 签到

查询签到状态、今日签到和获取签到年份时，移动端传入当前用户 ID，网页端忽略该参数，可传 `null`。仅移动端支持补签。

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getDailyCheckInStatus(String)` | `JmDailyCheckInStatus` | 签到状态 |
| `doDailyCheckin(String, int)` | `JmDailyCheckInResult` | 使用活动 ID 签到，返回原始消息和奖励 |
| `doMakeupCheckin(String, int, LocalDate)` | `JmDailyCheckInResult` | 使用用户 ID、活动 ID 和指定日期补签 |
| `getDailyCheckInOptions(String)` | `List<JmDailyCheckInOption>` | 获取签到历史的年份选项 |
| `filterDailyCheckInList(String)` | `List<JmDailyCheckInMonth>` | 按选项标题获取该年份的签到月份 |

## 其他

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getWatchHistory()` | `List<JmAlbumMeta>` | 获取服务器保留的最近 20 条浏览历史 |
| `deleteWatchHistory(String)` | `void` | 删除历史 |
| `toggleAlbumLike(String)` | `void` | 为本子点赞，不支持取消点赞 |
| `getTasks(String, String)` | `JmTaskList` | 任务列表 |
