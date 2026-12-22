# 通知与追踪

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

两端均可读取追更列表。网页端需先调用 `login()` 取得用户名。封面保留原始地址，可能为相对路径，`updateAt` 为空字符串。

网页端保留页面显示的追更总数。空页未显示总数时，`totalCnt()` 返回 `"0"`。有作品却无法读取总数时，客户端抛出 `ParseResponseException`。

```java
// 获取追踪列表
JmTrackingPage tracking = client.getAlbumTrackingList(1);
tracking.getItem().forEach(item ->
        System.out.printf("[%s] %s%n", item.getId(), item.getName()));
```

以下追踪状态操作仅移动端支持。

```java
// 设置追踪
client.setAlbumSertracking("albumId");

// 查询追踪状态
boolean isTracking = client.getAlbumSertracking("albumId");
```

## 浏览历史

```java
// 获取历史
List<JmAlbumMeta> history = client.getWatchHistory(1);

// 删除某条历史
client.deleteWatchHistory("albumId");
```

## 任务系统

```java
JmTaskList tasks = client.getTasks("type", "filter");
```
