# 用户与签到

## 登录

两端查询个人收藏、追踪列表和签到记录时，都使用当前客户端的登录会话。

```java
JmUserInfo user = client.login("username", "password");
```

网页端登录返回的 `JmUserInfo` 仅填充用户名，`user.getUid()` 为 `null`。读取或编辑资料、查询签到状态、签到和获取签到年份时，移动端传入当前用户 ID，网页端忽略该参数。

## 登出

```java
client.logout();
```

## 获取用户资料

```java
JmUserProfile profile = client.getUserProfile(user.getUid());
```

网页端未设置生日时，`birthday()` 保留页面上的 `0000-00-00`。

## 编辑用户资料

只需传入要修改的字段。网页端会保留表单中未指定的值，提交后重新读取资料并核对修改结果。

```java
client.editUserProfile(user.getUid(),
        Map.of("nickname", "新昵称"));
```

## 每日签到

两端均可先获取当前活动，再将活动 ID 传给签到方法。网页端提交前会重新检查登录、活动 ID 和签到状态，按当前连续签到天数加一提交。活动变更或今日已签时停止提交。

```java
// 获取签到状态
JmDailyCheckInStatus status = client.getDailyCheckInStatus(user.getUid());

// 执行签到
JmDailyCheckInResult result = client.doDailyCheckin(user.getUid(), status.dailyId());
```

`result.msg()` 保留服务端原始消息。两端的签到成功回执格式不同。

- 移动端收到 `Jcoin:70 EXP:70` 时，`result.coin()` 和 `result.exp()` 均为 `70`。
- 网页端要求消息以明确的签到成功提示开头。例如，收到 `签到成功！Jcoin:70 EXP:70` 时，两项奖励均为 `70`。仅收到 `Jcoin:70 EXP:70` 时会抛出 `ResponseException`。

为兼容旧版，两端收到仅含 `签到成功` 的消息时，两项奖励均为 `null`。

服务端更新签到记录和进度可能有延迟。方法直接返回回执，不等待或轮询状态。成功后立即查询仍可能看到旧记录，请勿据此重复签到。

网页签到沿用客户端的请求重试配置。网络中断时，服务端可能已收到提交。如果没有拿到明确回执，应先核实签到状态。

### 指定日期补签（仅移动端）

移动端使用 `client.doMakeupCheckin(user.getUid(), status.dailyId(), date)`，其中 `date` 为 `java.time.LocalDate`，指定要补签的完整日历日期。提交前可检查补签额度及签到记录，服务端决定该日期能否补签。成功时返回 `JmDailyCheckInResult`，回执未提供的奖励数值为 `null`。

### 状态字段

| 字段 | 含义 |
|------|------|
| `record` | 移动端保留原始分组。网页端从 01 日起每七天一组，依据奖励日的年月确定月份长度。没有奖励日时只展开到记录中的最后一个日号。 |
| `date`、`signed` | `date` 是两位日号。`true` 表示已签，`false` 表示未签。当天尚未签到和未来日期都可能返回 `null`。 |
| `bonus` | 服务端独立返回的奖励日标记，不能据此判断是否已签。 |
| `currentProgress` | 移动端保留服务端原文，如 `14.3%`，不能据此推断月签到率。网页端返回空字符串。 |
| `backgroundPc`、`backgroundPhone` | 背景图原始地址，可能是相对路径。 |
| `makeupUsed`、`makeupLimit`、`makeupAvailable` | 已用补签次数、次数上限和当前是否可补签，各字段缺失时为 `null`。网页端均为 `null`。 |

### 异常与迁移

服务端返回业务错误、重复签到或消息无法确认成功时，抛出 `ResponseException`。缺少活动 ID、回执消息为空或响应格式异常时，抛出 `ParseResponseException`。

原签到方法已更改签名。调用方需传入 `int` 类型的活动 ID，第三方 `JmClient` 实现还需返回 `JmDailyCheckInResult`，升级后均需重新编译。状态模型保留原十参数构造器，使用该构造器时三个补签字段均为 `null`。

## 签到历史

两端均可获取签到年份。

```java
List<JmDailyCheckInOption> options = client.getDailyCheckInOptions(user.getUid());
```

将年份选项的 `title()` 传给 `filterDailyCheckInList` 查询该年的签到月份。

```java
if (!options.isEmpty()) {
    // 以服务端返回的第一个年份为例
    String year = options.get(0).title();
    List<JmDailyCheckInMonth> months = client.filterDailyCheckInList(year);
    for (JmDailyCheckInMonth item : months) {
        System.out.printf("%s 年 %s 月%n", item.year(), item.month());
    }
}
```

两个列表均保留服务端顺序。月份条目的 `id`、`year`、`month` 均为字符串，网页端的 `id` 为空字符串。未提供图片或仅显示占位图时，`img` 为 `null`。旧代码若按 `Map` 读取元素，升级后请改用模型访问器，例如 `option.title()` 或 `option.getTitle()`。

筛选条件为 `null` 或空白时抛出 `IllegalArgumentException`。业务错误抛出 `ResponseException`。响应数据缺失、列表结构异常或网页选中的年份与请求不符时抛出 `ParseResponseException`。
