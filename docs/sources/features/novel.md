# 小说子系统

## 获取小说列表 {#get-novel-list}

两端均可按排序方式和时间范围获取小说列表，无需传入页码。

```java
// 查看本周浏览量最高的小说
JmNovelPage novels = client.getNovelList(OrderBy.MOST_VIEWED, TimeOption.WEEK);
System.out.println("小说总数: " + novels.total());
novels.getList().forEach(n ->
        System.out.printf("[%s] %s%n", n.id(), n.name()));
```

## 获取小说详情

```java
JmNovelDetail detail = client.getNovelDetail("novelId");
System.out.println("标题: " + detail.name());
System.out.println("作者: " + detail.author());
```

## 获取章节内容

网页端忽略 `lang` 并返回原文。`content()` 保留 HTML，`contentText()` 返回纯文本。

```java
JmNovelChapter chapter = client.getNovelChapter("chapterId", "0");
System.out.println("章节正文: " + chapter.contentText());
```

## 搜索小说

```java
JmNovelPage result = client.searchNovels("关键词");
```

## 小说评论

```java
// 获取小说评论
JmCommentList comments = client.getComments(ForumQuery.novel("novelId").page(1).build());

// 发表评论（仅移动端）
client.postNovelComment("novelId", "精彩!", null);

// 回复评论（仅移动端）
client.replyToNovelComment("novelId", "同感", parentCommentId, null);
```
