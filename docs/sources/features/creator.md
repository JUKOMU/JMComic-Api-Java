# 创作者子系统

两端均可查询创作者和作品。网页端的书库页面可能要求登录。作者列表和作品列表每页 30 条，网页端会额外读取末页以计算总数。若站点将末页请求回退到其他页，`total()` 为 `0`，仍可通过 `list()` 获取当前页数据。

## 获取作者列表

```java
JmCreatorPage authors = client.getCreatorAuthors(1, "");
authors.getList().forEach(a ->
        System.out.printf("[%s] %s%n", a.id(), a.name()));
```

## 获取作品列表

```java
JmCreatorWorkPage works = client.getCreatorWorks(1, "", "", "");
```

## 获取指定作者的作品

网页端的语言参数传 `"1"` 筛选汉化作品，传 `"0"` 筛选原文。来源平台可传 `"fanbox"`、`"patreon"` 等，空字符串表示不筛选。

```java
JmCreatorAuthorWorksPage authorWorks =
        client.getCreatorAuthorWorks("creatorId", "", "", 1);
```

## 获取作品信息与详情

```java
// 作品基本信息
JmCreatorWorkInfo info = client.getCreatorWorkInfo("workId");

// 作品详情（含更多字段）
JmCreatorWorkDetail detail = client.getCreatorWorkDetail("workId");
```
