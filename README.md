<p align="center">
  <a href="./README_en.md">English</a>
  <span>&nbsp;</span>
  <strong>中文</strong>
</p>

# Java API For JMComic (禁漫天堂)

![Java](https://img.shields.io/badge/Java-17+-blue.svg)
![License](https://img.shields.io/badge/License-MIT-yellow.svg)
![Version](https://img.shields.io/badge/Version-v2.1.0-brightgreen.svg)

**一个用于获取JMComic(禁漫天堂)数据的Java API库**

> 受限于个人能力与项目经验，当前实现仍有许多可以改进的地方，包括代码实现、架构设计和功能规划等方面。欢迎提出 Issue、建议或优化思路，帮助项目持续完善。

---

## 参考项目

[![hect0x7/JMComic-Crawler-Python - GitHub](https://gh-card.dev/repos/hect0x7/JMComic-Crawler-Python.svg?fullname=)](https://github.com/hect0x7/JMComic-Crawler-Python)

## 基于本项目开发

[![JUKOMU/JQ-Viewer - GitHub](https://gh-card.dev/repos/JUKOMU/JQ-Viewer.svg?fullname=)](https://github.com/JUKOMU/JQ-Viewer)

---

## 功能概述

### 功能分类

以下列出整个库的功能。各客户端的支持范围见[接口文档](docs/sources/api/jmclient.md)。

**漫画**
* `本子详情 — 获取章节元数据、标签、作者等信息`
* `章节阅读 — 获取章节内所有图片及下载URL`
* `搜索本子 — 按关键词、排序和时间范围筛选，网页端还可指定分类`
* `分类排行 — 按分类获取排行列表`
* `分类列表 — 获取分类树，移动端还提供标签区块`

**下载**
* `并发下载 — 内置线程池调度，支持章节/本子并行下载`
* `链式API — client.download(album).withProgress(cb).withPath(path).execute()`
* `进度回调 — 注册进度回调，实时获取图片/章节完成进度`
* `任务系统 — 暂停/恢复/取消、状态机、观察者模式、任务管理器`
* `自定义路径 — 支持三层粒度的路径生成器`
* `自定义线程池 — 注入外部线程池，完全掌控并发模型`

**用户**
* `登录/登出 — 使用用户名和密码登录，退出当前账号`
* `个人资料 — 查看/编辑用户资料，修改昵称等字段`

**评论**
* `评论列表 — 支持漫画、小说、小说章节、博客、用户等多实体类型`
* `发表/回复 — 支持漫画评论、博客评论、小说评论的发表与回复`

**收藏**
* `收藏夹 — 获取收藏列表，按文件夹/页码筛选`
* `收藏管理 — 切换收藏状态，创建、删除、重命名收藏夹及移动作品`
* `标签管理 — 获取/添加/删除收藏标签`

**小说**
* `小说列表 — 按排序条件获取`
* `小说详情 — 获取章节元数据、关联信息`
* `章节阅读 — 获取章节正文`
* `小说搜索 — 关键词搜索小说`
* `小说评论/收藏 — 点赞、收藏、发表/回复评论`

**创作者**
* `作者列表 — 分页浏览创作者`
* `作品浏览 — 按语言、来源筛选作品`
* `作品详情 — 获取作品信息与详情`

**签到**
* `签到状态 — 获取当日签到进度及活动信息`
* `执行签到 — 完成每日签到`
* `签到历史 — 查询历史签到记录`

**通知与追踪**
* `通知列表 — 获取系统通知`
* `已读/未读 — 标记通知状态`
* `连载追踪 — 获取追踪列表，查询或切换追踪状态`

**发现**
* `热门标签 — 获取热门搜索关键词`
* `最新上架 — 分页获取最新本子`
* `随机推荐 — 获取推荐列表`
* `每周必看 — 获取每周期数列表及详情`
* `首页推广 — 获取推荐栏列表`

**其他**
* `浏览历史 — 获取/删除观看历史`
* `任务系统 — 获取任务列表`

本项目采用模块化设计，将 **公共接口(API)** 与 **核心实现(Core)** 分离。

### `jmcomic-api` 模块: 接口与数据模型

此模块定义了库的公共契约，不包含第三方网络库依赖，可独立集成。

* **领域模型**: 提供一套基于Java `Record` 的不可变数据对象，涵盖漫画 (`JmAlbum`, `JmPhoto`, `JmImage`)、小说 (`JmNovelDetail`, `JmNovelChapter`)、创作者 (`JmCreatorMeta`, `JmCreatorWorkInfo`)、评论 (`JmComment`, `JmCommentList`)、通知 (`JmNotification`)、签到 (`JmDailyCheckInStatus`) 等核心实体。
* **客户端接口 (`JmClient`)**: 定义漫画查询、搜索、用户会话、评论、收藏、签到和通知等操作。
* **子系统接口**:
  * `JmNovelClient` — 小说子系统（列表、详情、章节阅读、评论、收藏）
  * `JmCreatorClient` — 创作者子系统（作者列表、作品浏览、作品详情）
  * `JmDownloadClient` — 下载子系统（支持链式API、进度回调、路径和线程池注入）
* **策略接口**: 定义了 `IAlbumPathGenerator`、`IPhotoPathGenerator` 和 `IDownloadPathGenerator` 等策略接口，允许调用者注入自定义逻辑来控制文件存储等外部交互行为。

### `jmcomic-core` 模块: 核心实现

此模块包含了所有功能的具体实现逻辑，处理与JMComic服务端的直接交互。

* **客户端配置 (`JmConfiguration`)**: 通过 `Builder` 设置代理、超时、并发和域名探活等参数。
* **客户端实现**:
  * **API客户端**: 通过调用JMComic移动端API进行数据交互（推荐）。
  * **HTML客户端**: 通过请求和解析JMComic网站的HTML页面进行数据交互。
* **网络处理**:
  * **动态域名**: 包含在客户端初始化时自动获取最新API及HTML域名的机制。
  * **请求重试**: 实现了一套有状态的重试逻辑，当请求失败时能够在预设的域名列表中进行轮询。
  * **域名后台探活**: 定期探测域名可用性，自动切换。
* **数据处理**:
  * **API加解密**: 自动完成API请求的Header签名生成和响应体的AES解密。
  * **图片重组**: 实现了对JMComic特定图片切割的反混淆算法，将分块图片还原为原始图片。
* **并发下载**:
  * 提供了 `downloadAlbum` 和 `downloadPhoto` 等下载方法，内置基于 `ExecutorService` 和 `CompletableFuture` 的并发调度能力。
  * 新增 **链式下载API** (`client.download(album).withProgress(...).execute()`)，支持实时进度回调。
  * 批量下载操作返回 `DownloadResult` 对象，包含成功与失败任务的详细报告。


### 未来规划

| 功能 | 实现情况 |
|:---------------------------|:---------------------------------|
| **Cloudflare 解决方案** | 🔴 |
| **Android 支持** | ✅ |

---

## 设计哲学

本项目的核心是一个**数据获取与管理工具**，而非一个功能固化的下载应用。其设计基于以下原则：

* **控制权移交**: 库本身不负责具体的线程调度和文件I/O。调用者可以通过注入 `ExecutorService` 和 `PathGenerator` 等策略接口，完全掌控并发行为和文件存储逻辑。
* **过程透明化**: API调用链 (`Album` → `Photo` → `Image`) 中的每一个中间数据模型都是可访问的。这允许开发者在下载过程的任何阶段进行检查、过滤或自定义处理。
* **为集成而设计**: 库的目标是作为一个可靠的底层模块，被轻松地集成到其他大型应用中，如Android App、桌面工具或后端服务。

---

## 安装 (Installation)

* 安装 jmcomic-api
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-api</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```
* 安装 jmcomic-core
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-core</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```
* Android平台额外安装 jmcomic-android-support
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-android-support</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```

---

## 快速上手 (Quick Start)

### 下载漫画

```java
import io.github.jukomu.jmcomic.api.download.DownloadProgress;
import io.github.jukomu.jmcomic.api.download.DownloadResult;
import io.github.jukomu.jmcomic.api.enums.ClientType;
import io.github.jukomu.jmcomic.api.exception.JmClientInitializationException;
import io.github.jukomu.jmcomic.api.model.JmAlbum;
import io.github.jukomu.jmcomic.api.model.JmPhoto;
import io.github.jukomu.jmcomic.core.JmComic;
import io.github.jukomu.jmcomic.core.client.AbstractJmClient;
import io.github.jukomu.jmcomic.core.config.JmConfiguration;

import java.util.concurrent.CompletionException;

public class QuickStart {
    public static void main(String[] args) {
        JmConfiguration config = new JmConfiguration.Builder()
                .clientType(ClientType.API)
                .build();

        try (AbstractJmClient client = JmComic.newApiClientAsync(config).join()) {

            // 下载整个本子（含进度回调）
            JmAlbum album = client.getAlbum("1064000");
            DownloadResult result = client.download(album)
                    .withProgress(p -> System.out.printf(
                            "进度: 图片 %d/%d, 章节 %d/%d%n",
                            p.completedImages(), p.totalImages(),
                            p.completedPhotos(), p.totalPhotos()))
                    .execute();

            if (result.isAllSuccess()) {
                System.out.println("下载完成! 共 " + result.getSuccessfulFiles().size() + " 张");
            } else {
                result.getFailedPhotos().forEach((meta, err) ->
                        System.err.println("章节详情获取失败: " + meta.getId() + " - " + err.getMessage()));
                result.getFailedTasks().forEach((img, err) ->
                        System.err.println("失败: " + img.getTag() + " - " + err.getMessage()));
            }
        } catch (CompletionException e) {
            if (e.getCause() instanceof JmClientInitializationException initializationException) {
                System.err.println("客户端初始化失败: " + initializationException.getMessage());
                return;
            }
            throw e;
        }
    }
}
```

### 获取数据

```java
try (AbstractJmClient client = JmComic.newApiClientAsync(config).join()) {
    // 获取本子详情
    JmAlbum album = client.getAlbum("540709");
    System.out.println("标题: " + album.title() + ", 作者: " + album.authors());

    // 搜索漫画
    JmSearchPage result = client.search(
        new SearchQuery.Builder().text("NTR").page(1).build());
    result.content().forEach(m ->
        System.out.printf("[%s] %s%n", m.id(), m.title()));

    // 获取热门标签
    List<String> hotTags = client.getHotTags();
    System.out.println("热门: " + hotTags);
}
```

---

## 进阶用法 (Advanced Usage)

### 配置项一览

```java
JmConfiguration config = new JmConfiguration.Builder()
        .clientType(ClientType.HTML)           // 客户端类型
        .proxy("127.0.0.1", 7890)              // HTTP代理
        .timeout(Duration.ofSeconds(60))        // 请求超时
        .imageTimeout(Duration.ofSeconds(120))  // 图片下载超时
        .retryTimes(10)                         // 重试次数
        .downloadThreadPoolSize(12)             // 下载线程池大小
        .cacheSize(100 * 1024 * 1024)           // 缓存大小 (Byte)
        .closeTimeoutMs(30_000)                 // 关闭超时 (ms)
        .domainProbeIntervalMs(600_000)         // 域名复探间隔 (ms)，0 关闭后台复探
        .domainProbeTimeoutMs(3000)             // 域名探活超时 (ms)
        .build();
```

> `concurrentPhotoDownloads` 和 `concurrentImageDownloads` 已废弃，由统一的 `downloadThreadPoolSize` 控制并发。

### 自定义下载路径

提供三种粒度的路径策略：

```java
// 方式1: 本子级路径生成器
IAlbumPathGenerator albumPath = album ->
    Path.of("downloads", album.getId());

// 方式2: 章节级路径生成器
IPhotoPathGenerator photoPath = photo ->
    Path.of(String.format("%03d", photo.getSortOrder()));

// 方式3: 完整路径生成器（一次性控制 album/photo/image 三层）
IDownloadPathGenerator totalPath = (album, photo, image) ->
    Path.of(album.getId(),
            String.format("%03d", photo.getSortOrder()),
            image.getFilename());

// 使用
client.downloadAlbum(album, totalPath, executor);
```

### 使用外部线程池

```java
ExecutorService myExecutor = Executors.newFixedThreadPool(16);
try (AbstractJmClient client = JmComic.newApiClientAsync(config).join()) {
    DownloadResult result = client.download(album)
            .withExecutor(myExecutor)
            .withProgress(p -> System.out.printf("%d/%d%n",
                    p.completedImages(), p.totalImages()))
            .execute();
} finally {
    myExecutor.shutdown();
    myExecutor.awaitTermination(1, TimeUnit.MINUTES);
}
```

### 下载任务系统

基于状态机的任务管理，支持暂停/恢复/取消和观察者通知：

```java
import io.github.jukomu.jmcomic.api.download.task.BaseDownloadTask;
import io.github.jukomu.jmcomic.api.download.IDownloadManager;
import io.github.jukomu.jmcomic.api.download.task.TaskObserver;
import io.github.jukomu.jmcomic.api.download.enums.TaskState;

// 创建下载任务（不立即开始）
BaseDownloadTask task = client.createDownloadTask(album, Path.of("downloads"));

// 注册观察者
task.addObserver(new TaskObserver() {
    @Override
    public void onStateChanged(BaseDownloadTask t, TaskState state) {
        System.out.println("状态变更: " + state);
    }
    @Override
    public void onProgressUpdate(BaseDownloadTask t, DownloadProgress p) {
        System.out.printf("进度: %d/%d 图片%n", p.completedImages(), p.totalImages());
    }
    @Override
    public void onFinished(BaseDownloadTask t, DownloadResult result) {
        System.out.println("完成: " + result.getSuccessfulFiles().size() + " 张");
    }
    @Override
    public void onError(BaseDownloadTask t, Exception e) {
        System.err.println("错误: " + e.getMessage());
    }
});

// 通过管理器提交和控制
IDownloadManager manager = client.downloadManager();
manager.submit(task);

// 暂停 / 恢复 / 取消
manager.pause(task.getTaskId());
manager.resume(task.getTaskId());
manager.cancel(task.getTaskId());

// 查询任务
BaseDownloadTask t = manager.getTask(taskId);
List<BaseDownloadTask> active = manager.getActiveTasks();
```

### 评论系统

发表和回复评论都需要登录。

```java
// 获取本子评论
JmCommentList comments = client.getComments(
    ForumQuery.album("1173049").page(1).build());
comments.getList().forEach(c ->
    System.out.println(c.getUsername() + ": " + c.getContent()));

// 发表评论
JmComment comment = client.postComment("1173049", "好看!");

// 回复评论
JmComment reply = client.replyToComment("1173049", "+1", parentCommentId);

// 获取小说评论
client.getComments(ForumQuery.novel("12345").page(1).build());

// 获取小说某章评论
client.getComments(ForumQuery.novelChapter("12345", "67890").page(1).build());

// 获取博客评论
client.getComments(ForumQuery.blog("blogId").page(1).build());

// 发表和回复博客评论
client.postBlogComment("albumId", "blogId", "评论内容");
client.replyToBlogComment("albumId", "blogId", "回复内容", parentCommentId);
```

### 收藏管理

```java
// 获取收藏夹
JmFavoritePage favPage = client.getFavorites(
    new FavoriteQuery.Builder().folderId(0).page(1).build());

// 切换收藏状态
client.toggleAlbumFavorite("1064000", "0");

// 管理收藏文件夹
client.manageFavoriteFolder(FavoriteFolderType.ADD, "0", "新文件夹", null);
client.manageFavoriteFolder(FavoriteFolderType.DELETE, "folderId", null, null);

// 查询标签屏蔽设置
JmTagBlockStatus blocked = client.getTagsBlock();

// 收藏标签（仅移动端）
List<JmTagFavorite> tags = client.getTagsFavorite();
client.addFavoriteTags(List.of("标签1", "标签2"));
client.removeFavoriteTags(List.of("标签1"));
```

### 用户与签到

网页端登录返回的 `JmUserInfo` 仅填充用户名，`user.getUid()` 为 `null`。以下示例中，移动端使用当前用户 ID，网页端忽略该参数。

```java
// 登录
JmUserInfo user = client.login("username", "password");

// 获取资料
JmUserProfile profile = client.getUserProfile(user.getUid());

// 修改昵称
client.editUserProfile(user.getUid(), Map.of("nickname", "新昵称"));

// 查询金币任务
JmTaskList tasks = client.getTasks("coin", "");

// 每日签到
JmDailyCheckInStatus status = client.getDailyCheckInStatus(user.getUid());
JmDailyCheckInResult result = client.doDailyCheckin(user.getUid(), status.dailyId());

// 获取签到历史的年份选项
List<JmDailyCheckInOption> options = client.getDailyCheckInOptions(user.getUid());

// 按年份查询签到月份
if (!options.isEmpty()) {
    List<JmDailyCheckInMonth> months = client.filterDailyCheckInList(options.get(0).title());
    months.forEach(item -> System.out.println(item.year() + " 年 " + item.month() + " 月"));
}
```

补签仅移动端支持。

签到成功后，`result.msg()` 保留原始回执，`coin()` 和 `exp()` 分别返回本次获得的金币和经验，未提供时为 `null`。签到记录和进度可能延迟更新，请勿因立即查询仍显示未签而重复提交。

### 小说子系统

```java
// 获取小说列表
JmNovelPage novels = client.getNovelList(OrderBy.LATEST, TimeOption.ALL);

// 获取小说详情
JmNovelDetail detail = client.getNovelDetail("novelId");

// 搜索小说
JmNovelPage searchResult = client.searchNovels("关键词");

// 获取小说收藏夹
JmNovelFavoritePage novelFavorites = client.getNovelFavorites(
    new FavoriteQuery.Builder().folderId(0).page(1).build());

// 切换小说收藏状态
client.toggleNovelFavorite("novelId");

// 获取章节正文，网页端忽略语言参数并返回原文
JmNovelChapter chapter = client.getNovelChapter("chapterId", "0");

// 发表和回复小说评论
client.postNovelComment("novelId", "精彩!", null);
client.replyToNovelComment("novelId", "同感", parentCommentId, null);
```

### 创作者子系统

网页端无法确定作者或作品总数时，`total()` 为 `0`，当前页数据仍可通过 `list()` 获取。

```java
// 获取作者列表
JmCreatorPage authors = client.getCreatorAuthors(1, "");

// 获取作品列表
JmCreatorWorkPage works = client.getCreatorWorks(1, "", "", "");

// 获取指定作者的作品
JmCreatorAuthorWorksPage authorWorks =
    client.getCreatorAuthorWorks("creatorId", "", "", 1);

// 获取作品信息与详情
JmCreatorWorkInfo info = client.getCreatorWorkInfo("workId");
JmCreatorWorkDetail workDetail = client.getCreatorWorkDetail("workId");
```

### 发现与浏览

```java
// 最新上架
JmSearchPage latest = client.getLatest(1);

// 获取分类树
JmCategoryList categories = client.getCategoriesList();

// 两端均可按年月搜索，网页端指定年份后忽略 TimeOption
JmSearchPage monthly = client.search(new SearchQuery.Builder().text("東方").year(2025).month(1).build());
JmSearchPage serialization = client.getSerialization(1); // 网页端一次返回全部已完结作品

// 每周必看，空字符串表示最新一期
JmWeeklyPicksList picks = client.getWeeklyPicksList();
JmWeeklyPicksDetail pickDetail = client.getWeeklyPicksDetail("", "manga", 1);

// 查询和切换连载追踪
JmTrackingPage tracking = client.getAlbumTrackingList(1);
boolean isTracking = client.getAlbumSertracking("albumId");
client.setAlbumSertracking("albumId");

// 浏览历史
List<JmAlbumMeta> history = client.getWatchHistory();
client.deleteWatchHistory("albumId");
```

随机推荐仅移动端支持。

```java
List<JmAlbumMeta> random = client.getRandomRecommend();
```

---

## API vs HTML 客户端对比

| 特性 | `API Client` (推荐) | `HTML Client` |
|:---------------|:------------------|:---------------------------|
| **稳定性** | ✅ 高 (基于官方API) | ⚠️ 中 (易受网页改版影响) |
| **性能** | ✅ 高 | ⚠️ 中 (需解析大量HTML) |
| **Cloudflare** | 🟢 **几乎不受影响** | 🔴 **可能被拦截** (无内置绕过方案) |
| **数据来源** | 移动端接口返回的字段 | 网页和 AJAX 响应中可提取的字段 |
| **使用场景** | 绝大多数常规的数据获取、下载 | 获取API没有的特定信息，或作为备用方案 |

### 关于 Cloudflare 的说明 (`HTML Client`)

JMComic 网站使用 Cloudflare 作为其安全防护，`HTML Client` 请求可能会被 Cloudflare 的人机验证所拦截，导致请求失败。

**当前版本尚未内置自动绕过 Cloudflare 的机制。**

---

## 如何贡献 (Contributing)

欢迎任何形式的贡献！如果您发现了BUG或有新的功能建议，请随时提交 [Issues](https://github.com/jukomu/jmcomic-api-java/issues)。

如果您想贡献代码，请先 Fork 本项目，在您的分支上进行修改，然后提交 Pull Request。

---

## 许可证 (License)

本项目基于 [MIT License](LICENSE) 开源。

---

## 文档 (Documentation)

完整文档请访问：[JMComic-Api-Java 文档](https://jmcomic-api-java.readthedocs.io)
