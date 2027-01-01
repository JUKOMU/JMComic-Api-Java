# 通知与追踪

通知和任务仅移动端支持。两端均可查询连载追踪和浏览历史。

## 通知列表

```java
JmNotificationPage notifications = client.getNotifications();
```

## 标记通知

```java
// 标记为已读
client.markNotification("notificationId", 1);

// 标记为未读
client.markNotification("notificationId", 0);
```

## 未读通知数量

```java
Map unreadCount = client.getUnreadCount();
```

## 连载追踪

网页端查询单本追踪状态时会逐页查找追更列表。网页端返回的封面地址可能为相对路径，`updateAt` 为空字符串。

网页端保留页面显示的追更总数。空页未显示总数时，`totalCnt()` 返回 `"0"`。有作品却无法读取总数时，客户端抛出 `ParseResponseException`。

```java
// 获取追踪列表
JmTrackingPage tracking = client.getAlbumTrackingList(1);
tracking.getItem().forEach(item ->
        System.out.printf("[%s] %s%n", item.getId(), item.getName()));

// 查询追踪状态
boolean isTracking = client.getAlbumSertracking("albumId");
```

仅移动端支持切换追踪状态。

```java
// 已追踪时取消追踪，未追踪时添加追踪
client.setAlbumSertracking("albumId");
```

## 浏览历史

```java
// 获取历史
List<JmAlbumMeta> history = client.getWatchHistory();

// 删除某条历史
client.deleteWatchHistory("albumId");
```

## 任务系统

```java
JmTaskList tasks = client.getTasks("type", "filter");
```
