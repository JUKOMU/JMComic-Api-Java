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

## 随机推荐（仅移动端）

```java
List<JmAlbumMeta> random = client.getRandomRecommend();
```

## 每周必看

```java
// 获取期数列表
JmWeeklyPicksList picks = client.getWeeklyPicksList();
picks.getCategories().forEach(cat ->
        System.out.printf("%s %s (id=%s)%n", cat.getTime(), cat.getTitle(), cat.getId()));

// 查询最新一期的日漫分栏
JmWeeklyPicksDetail detail = client.getWeeklyPicksDetail("", "manga", 1);
```

指定期数时传入 `picks.getCategories()` 中的期数 ID。网页的展示期号与 ID 可能不同，标题可能为空，展示时可使用 `time()`。分栏 ID 取自 `picks.getType()`，例如 `manga` 和 `another`。页码从 1 开始。

网页端的列表和详情使用相同的期数和分栏校验。缺少有效的期数或分栏时，客户端抛出 `ParseResponseException`。导航有效但分栏没有作品时，详情返回空列表。

单页分栏请求后续页时，服务端可能重复返回已有条目。客户端保留每次返回的列表和总数，`detail.currentPage()` 表示请求的页码。自动翻页时，累计条数达到 `detail.total()` 或收到空页即可停止。

原单参数详情方法已改为三参数方法。调用方需补充分栏和页码并重新编译。直接构造结果时使用 `JmWeeklyPicksDetail(total, currentPage, list)`。

## 首页推广

```java
List<JmPromoteCategory> promote = client.getPromote();
```

## 连载系列

```java
JmSearchPage serialization = client.getSerialization(1);
```

默认查询已完结的全部类型。网页端第一页返回全部作品，有数据时 `totalPages()` 为 1，后续页直接返回空列表。移动端按服务端分页读取。

网页端从首页连载推荐进入时，`getPromoteList(category, 1)` 保留链接指定的星期，按同样的单页规则返回当天的连载作品。
