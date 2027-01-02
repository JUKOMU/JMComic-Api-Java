# JmNovelClient 接口

<div class="jm-status" data-api-status="reference"></div>

[查看接口可用性和检测规则](status.md)

两端均可浏览和搜索小说、读取章节正文、点赞、发表或回复评论及管理收藏。

## 方法列表

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getNovelList(OrderBy order, TimeOption timeOption)` | `JmNovelPage` | 获取小说列表 |
| `getNovelDetail(String)` | `JmNovelDetail` | 获取小说详情 |
| `getNovelChapter(String, String)` | `JmNovelChapter` | 获取章节内容 |
| `searchNovels(String)` | `JmNovelPage` | 搜索小说 |
| `getNovelFavorites(FavoriteQuery)` | `JmNovelFavoritePage` | 获取小说收藏夹 |
| `toggleNovelLike(String)` | `void` | 为小说点赞 |
| `toggleNovelFavorite(String)` | `void` | 收藏或取消收藏小说 |
| `manageNovelFavoriteFolder(...)` | `JmFavoriteFolderResult` | 管理小说收藏文件夹 |
| `postNovelComment(String, String, String)` | `JmComment` | 发表小说评论 |
| `replyToNovelComment(String, String, String, String)` | `JmComment` | 回复小说评论 |

## 使用示例

`getNovelList` 不接收页码。两个参数分别传入 `null` 时，默认使用 `OrderBy.LATEST` 和 `TimeOption.ALL`。小说按章节数排序时使用 `OrderBy.MOST_IMAGES`，传入 `OrderBy.OLDEST` 会抛出 `IllegalArgumentException`。详见[小说列表查询示例](../features/novel.md#get-novel-list)。

```java
// 查询全部时间范围内的小说，按最新排序
JmNovelPage novels = client.getNovelList(OrderBy.LATEST, TimeOption.ALL);

// 获取小说详情
JmNovelDetail detail = client.getNovelDetail("novelId");

// 搜索小说
JmNovelPage result = client.searchNovels("关键词");

// 获取小说收藏夹
JmNovelFavoritePage favorites = client.getNovelFavorites(
        new FavoriteQuery.Builder().folderId(0).page(1).build());

// 获取章节正文，网页端忽略语言参数并返回原文
JmNovelChapter chapter = client.getNovelChapter("chapterId", "0");

// 发表评论
client.postNovelComment("novelId", "精彩!", null);
```
