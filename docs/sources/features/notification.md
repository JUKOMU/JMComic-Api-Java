# 通知与追踪

通知仅移动端支持。两端均可查询任务列表、连载追踪和浏览历史。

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

切换追踪状态时，网页端会读取本子详情页上的追更按钮。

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

任务类型包括称号 `title`、勋章 `badge`、金币 `coin` 和经验 `exp`。查询称号或勋章时，第二个参数传空字符串查看已获得的项目，传 `"all"` 查看全部。网页端会合并各页可见的任务，任务规则和起止时间为空字符串。

```java
JmTaskList tasks = client.getTasks("coin", "");
JmTaskList badges = client.getTasks("badge", "all");
```
