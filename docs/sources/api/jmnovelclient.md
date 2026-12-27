# JmNovelClient 接口

`JmNovelClient` 提供小说相关的操作。

## 方法列表

| 方法 | 返回类型 | 说明 |
|------|----------|------|
| `getNovelList(OrderBy order, TimeOption timeOption)` | `JmNovelPage` | 获取小说列表 |
| `getNovelDetail(String)` | `JmNovelDetail` | 获取小说详情 |
| `getNovelChapter(String, String)` | `JmNovelChapter` | 获取章节内容 |
| `searchNovels(String)` | `JmNovelPage` | 搜索小说 |
| `getNovelFavorites(FavoriteQuery)` | `JmNovelFavoritePage` | 获取小说收藏夹 |
| `postNovelComment(String, String, String)` | `JmComment` | 发表小说评论 |
| `replyToNovelComment(String, String, String, String)` | `JmComment` | 回复小说评论 |

## 使用示例

`getNovelList` 不接收页码。两个参数分别传入 `null` 时，默认使用 `OrderBy.LATEST` 和 `TimeOption.ALL`。小说按章节数排序时使用 `OrderBy.MOST_IMAGES`，传入 `OrderBy.OLDEST` 会抛出 `IllegalArgumentException`。详见[小说列表查询示例](../features/novel.md#get-novel-list)。

```java
// 查询全部时间范围内的小说，按最新排序
JmNovelPage novels = client.getNovelList(OrderBy.LATEST, TimeOption.ALL);

// 获取小说详情
JmNovelDetail detail = client.getNovelDetail("novelId");

// 获取章节内容
JmNovelChapter chapter = client.getNovelChapter("chapterId", "0");

// 搜索小说
JmNovelPage result = client.searchNovels("关键词");

// 获取小说收藏夹
JmNovelFavoritePage favorites = client.getNovelFavorites(
        new FavoriteQuery.Builder().folderId(0).page(1).build());

// 评论
client.postNovelComment("novelId", "精彩!", null);
```
