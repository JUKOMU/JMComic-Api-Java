# 评论系统

## 获取评论列表

两端均可查询本子、小说、小说章节和博客评论。按用户查询和指定 `ForumMode` 仅移动端支持。

```java
// 获取本子评论
JmCommentList comments = client.getComments(
        ForumQuery.album("1173049")
                .mode(ForumMode.ALL)
                .page(1)
                .build());

System.out.println("总评论数: " + comments.getTotal());
comments.getList().forEach(c ->
        System.out.println(c.getUsername() + ": " + c.getContent()));
```

网页端的本子评论总数取自本子详情，未命中缓存时会额外请求详情页。网页端的小说和小说章节每页 10 条主评论，博客每页 5 条，回复不占页数。

`ForumQuery` 静态工厂方法：

```java
ForumQuery.album("albumId")              // 本子评论
ForumQuery.novel("novelId")              // 小说评论，默认 NOVEL
ForumQuery.novelChapter("novelId", "ch") // 小说章节评论，默认 NOVEL
ForumQuery.blog("blogId")                // 博客评论，默认 BLOG
ForumQuery.user("userId")                // 用户评论，仅移动端
```

## 发表评论

```java
// 发表本子评论
JmComment comment = client.postComment("1173049", "好看!");
```

发表和回复评论都需要登录。若服务端未返回新评论的 ID，`commentId()` 为空字符串。回复的父评论 ID 可通过 `parentCommentId()` 获取。

## 回复评论

```java
JmComment reply = client.replyToComment(
        "1173049",       // 本子ID
        "+1",            // 评论内容
        parentCommentId  // 被回复的评论ID
);
```

## 删除评论

仅移动端支持删除评论。调用 `client.deleteComment(target)` 时，`target` 可以是列表中选中的 `JmComment`，也可以是目标自身的 CID 字符串。删除回复时使用回复的 CID，传入父评论的 CID 将指向父评论。删除权限由服务端校验。

## 博客评论

```java
// 发表博客评论（仅移动端）
client.postBlogComment("albumId", "blogId", "评论内容");

// 回复博客下的评论（仅移动端）
client.replyToBlogComment("albumId", "blogId", "内容", parentCommentId);
```
