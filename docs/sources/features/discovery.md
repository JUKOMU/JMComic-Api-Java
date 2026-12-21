# 发现与浏览

## 热门标签

```java
List<String> hotTags = client.getHotTags();
System.out.println("热门: " + hotTags);
```

## 最新上架

```java
JmSearchPage latest = client.getLatest(1);
latest.content().forEach(m ->
        System.out.printf("[%s] %s%n", m.id(), m.title()));
```

## 随机推荐

```java
List<JmAlbumMeta> random = client.getRandomRecommend();
```

## 每周必看

```java
// 获取期数列表
JmWeeklyPicksList picks = client.getWeeklyPicksList();
picks.getCategories().forEach(cat ->
        System.out.printf("%s (id=%s)%n", cat.getTitle(), cat.getId()));

// 查询最新一期的日漫分栏
JmWeeklyPicksDetail detail = client.getWeeklyPicksDetail("", "manga", 1);
```

指定期数时传入 `picks.getCategories()` 中的期数 ID。分栏 ID 取自 `picks.getType()`，例如 `manga` 和 `another`。页码从 1 开始。

单页分栏请求后续页时，服务端可能重复返回已有条目。客户端保留每次返回的列表和总数，`detail.currentPage()` 表示请求的页码。自动翻页时，累计条数达到 `detail.total()` 或收到空页即可停止。

原单参数详情方法已改为三参数方法。调用方需补充分栏和页码并重新编译。直接构造结果时使用 `JmWeeklyPicksDetail(total, currentPage, list)`。

## 首页推广

```java
Map promote = client.getPromote();
```

## 连载系列

```java
JmSearchPage serialization = client.getSerialization(1);
```
