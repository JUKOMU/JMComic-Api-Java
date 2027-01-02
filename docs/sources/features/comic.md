# 漫画

## 获取本子详情

```java
JmAlbum album = client.getAlbum("540709");
System.out.println("标题: " + album.title());
System.out.println("作者: " + album.authors());
System.out.println("总页数: " + album.pageCount());
System.out.println("章节数: " + album.photoMetas().size());

// 遍历章节
album.photoMetas().forEach(meta ->
        System.out.printf("  [%s] %s%n", meta.getId(), meta.getTitle()));
```

`JmAlbum` 包含本子的完整信息：标题、作者、标签、章节元数据列表等。

## 获取章节详情

```java
// 方式1: 通过章节ID直接获取
JmPhoto photo = client.getPhoto("1064001");

// 方式2: 从本子中获取某个章节
JmAlbum album = client.getAlbum("540709");
JmPhoto photo = client.getPhoto(album.getPhotoMeta(1).getId());

System.out.println("章节标题: " + photo.title());
System.out.println("图片数: " + photo.images().size());
```

`JmPhoto` 包含该章节所有图片的信息（包括下载 URL）。

## 搜索本子

```java
SearchQuery query = new SearchQuery.Builder()
        .text("关键词")
        .page(1)
        .build();

JmSearchPage result = client.search(query);
System.out.println("总页数: " + result.totalPages());
result.content().forEach(m ->
        System.out.printf("[%s] %s%n", m.id(), m.title()));
```

### 搜索参数

`SearchQuery.Builder` 支持的参数：

```java
new SearchQuery.Builder()
        .text("关键词")           // 搜索关键词
        .page(1)                  // 页码（从 1 开始）
        .time(TimeOption.MONTH)   // 时间范围: ALL, TODAY, WEEK, MONTH
        .orderBy(OrderBy.LATEST)  // 排序: LATEST, MOST_VIEWED, MOST_IMAGES, MOST_LIKED
        .category(Category.ALL)   // 搜索时仅网页端使用
        .mainTag(SearchMainTag.SITE_SEARCH)     // 搜索类型
        .build();
```

两端的 `search()` 都支持 `.year(2025).month(1)`，月份取 1 至 12。仅指定年份可查询全年。`getCategories()` 不使用年月参数。

| 查询条件 | 网页端 | 移动端 |
|---|---|---|
| 指定年份 | 使用自订时间 `t=c`，提交 `y` 和 `mo`，全年用 `mo=0` | 独立提交 `y`、`m`，保留 `TimeOption` |
| 未指定年份 | 忽略单独的月份，沿用 `TimeOption` | 单独提交月份或使用旧时间范围时，服务端可能忽略筛选 |
| 最旧优先 | 网页可能仍按最新排序 | `.orderBy(OrderBy.OLDEST)` |

网页端搜索支持主分类和副分类，移动端搜索忽略这两个参数。网页端精确匹配并跳转到详情页时返回一条结果，列表页不计入推荐轮播。

网页端优先读取分页汇总中的总数，其次读取标题中的数量。页面明确提示查无作品时返回空列表。有作品却无法读取总数时，客户端抛出 `ParseResponseException`，避免把本页条数当作总数。

## 分类排行

两端均可通过 `category()` 指定主分类。主分类为 `Category.ALL` 时忽略 `subCategory()`。

```java
SearchQuery query = new SearchQuery.Builder()
        .time(TimeOption.MONTH)
        .page(1)
        .build();

JmSearchPage result = client.getCategories(query);
```

## 分类列表

两端均可获取分类树。网页端逐个查询主分类，主分类和副分类的 ID 为空字符串，可通过 `slug()` 区分。`totalAlbums()` 保留网页显示的数量，如 `10000+`。标签区块仅移动端提供。

```java
JmCategoryList categories = client.getCategoriesList();

// 标签区块（网页端为空列表）
for (JmCategoryBlock block : categories.blocks()) {
    System.out.println("区块: " + block.title());
    block.content().forEach(item ->
            System.out.println("  - " + item));
}

// 分类树
categories.categories().forEach(item ->
        System.out.printf("[%s] %s%n", item.slug(), item.name()));
```
