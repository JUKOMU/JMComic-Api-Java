# 用户与签到

## 登录

```java
JmUserInfo user = client.login("username", "password");
System.out.println("用户ID: " + user.getUid());
```

## 登出

```java
client.logout();
```

## 获取用户资料

```java
JmUserProfile profile = client.getUserProfile(user.getUid());
```

## 编辑用户资料

```java
client.editUserProfile(user.getUid(),
        Map.of("nickname", "新昵称"));
```

## 每日签到

使用 `JmApiClient` 获取当前活动，再将活动 ID 直接传给签到方法。`JmHtmlClient` 不支持这两个操作。

```java
// 获取签到状态
JmDailyCheckInStatus status = client.getDailyCheckInStatus(user.getUid());

// 执行签到
JmDailyCheckInResult result = client.doDailyCheckin(user.getUid(), status.dailyId());
```

`result.msg()` 保留服务端原始消息。收到 `Jcoin:70 EXP:70` 时，`result.coin()` 和 `result.exp()` 均为 `70`。为兼容旧版，收到“签到成功”时两项奖励均为 `null`。

服务端更新签到记录和进度可能有延迟。方法直接返回回执，不等待或轮询状态。成功后立即查询仍可能看到旧记录，请勿据此重复签到。

### 指定日期补签

移动端使用 `client.doMakeupCheckin(user.getUid(), status.dailyId(), date)`，其中 `date` 为 `java.time.LocalDate`，指定要补签的完整日历日期。提交前可检查补签额度及签到记录，服务端决定该日期能否补签。成功时返回 `JmDailyCheckInResult`，回执未提供的奖励数值为 `null`。

### 状态字段

| 字段 | 含义 |
|------|------|
| `record` | 保留服务端分组。例如从 01 日起每七天一组，31 天分为 7、7、7、7、3 天。请勿按自然周重新解释。 |
| `date`、`signed` | `date` 是两位日号。`true` 表示已签，`false` 表示未签。当天尚未签到和未来日期都可能返回 `null`。 |
| `bonus` | 服务端独立返回的奖励日标记，不能据此判断是否已签。 |
| `currentProgress` | 服务端进度原文，如 `14.3%`。统计周期尚未确认，不能据此推断月签到率。 |
| `backgroundPc`、`backgroundPhone` | 背景图原始地址，可能是相对路径。 |
| `makeupUsed`、`makeupLimit`、`makeupAvailable` | 已用补签次数、次数上限和当前是否可补签，各字段缺失时为 `null`。 |

### 异常与迁移

服务端返回业务错误、重复签到或消息无法确认成功时，抛出 `ResponseException`。缺少活动 ID、回执消息为空或响应格式异常时，抛出 `ParseResponseException`。

原签到方法已更改签名。调用方需传入 `int` 类型的活动 ID，第三方 `JmClient` 实现还需返回 `JmDailyCheckInResult`，升级后均需重新编译。状态模型保留原十参数构造器，使用该构造器时三个补签字段均为 `null`。

## 签到历史

```java
// 获取可筛选的年份选项
List options = client.getDailyCheckInOptions(user.getUid());

// 按年份筛选签到记录
List records = client.filterDailyCheckInList("2025");
```
