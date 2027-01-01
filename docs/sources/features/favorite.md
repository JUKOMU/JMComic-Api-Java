# 收藏管理

## 获取收藏夹

```java
JmFavoritePage favPage = client.getFavorites(
        new FavoriteQuery.Builder()
                .folderId(0)   // 0 表示全部收藏
                .page(1)       // 页码
                .orderBy(FavoriteOrderBy.UPDATE_TIME) // 按漫画更新时间倒序
                .build());

System.out.println("总数: " + favPage.getTotalItems());
favPage.getContent().forEach(meta ->
        System.out.printf("[%s] %s%n", meta.id(), meta.title()));
```

两端默认按收藏时间倒序（`FavoriteOrderBy.FAVORITE_TIME`）。网页端默认读取缓存，移动端调用 `getFavorites(query, true)` 时才读取缓存。缓存按收藏夹、页码和排序方式区分。

## 切换收藏状态

网页端收藏时可用第二个参数指定目标收藏夹。移动端忽略该参数。

```java
client.toggleAlbumFavorite("1064000", "0");

// 收藏或取消收藏小说
client.toggleNovelFavorite("novelId");
```

## 管理收藏文件夹

```java
// 添加文件夹
client.manageFavoriteFolder(
        FavoriteFolderType.ADD, "0", "新文件夹名", null);

// 重命名文件夹
client.manageFavoriteFolder(
        FavoriteFolderType.EDIT, "folderId", "新名字", null);

// 删除文件夹
client.manageFavoriteFolder(
        FavoriteFolderType.DELETE, "folderId", null, null);

// 移动本子到指定文件夹
client.manageFavoriteFolder(
        FavoriteFolderType.MOVE, "targetFolderId", null, "albumId");

// 移动小说到指定文件夹
client.manageNovelFavoriteFolder(
        FavoriteFolderType.MOVE, "targetFolderId", null, "novelId");
```

## 收藏标签（仅移动端）

```java
// 获取标签列表
List<JmTagFavorite> tags = client.getTagsFavorite();

// 添加标签
client.addFavoriteTags(List.of("标签1", "标签2"));

// 删除标签
client.removeFavoriteTags(List.of("标签1"));
```

## 标签屏蔽

通过 `JmTagBlockStatus status = client.getTagsBlock()` 获取独立于收藏的屏蔽设置。`status.tagList()` 中的每项包含标签名称 `tag()`、展示名 `tagLabel()` 和屏蔽标记 `blocked()`。`status.savedTags()` 保留已保存的选择。网页端的 `lastConfirmAt()` 和 `nextEditableAt()` 为 `null`。

编辑前可检查 `status.canEdit()`、`status.lockReason()` 和 `status.nextEditableAt()`。调用 `client.setBlockedTags(tags)` 会用传入的完整列表覆盖原有选择，空列表表示清空。保存可能触发冷却，提交前可查看 `status.confirmNextPreview()`。若无法确认写入结果，应重新读取设置核对，避免重复提交。
