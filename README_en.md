<p align="center">
  <a href="./README.md">中文</a>
  <span>&nbsp;</span>
  <strong>English</strong>
</p>

# Java API For JMComic

![Java](https://img.shields.io/badge/Java-17+-blue.svg)
![License](https://img.shields.io/badge/License-MIT-yellow.svg)
![Version](https://img.shields.io/badge/Version-v2.1.0-brightgreen.svg)

**A Java API library for fetching data from JMComic**

> Due to my limited experience and ability, this project may still have many areas for improvement, including implementation details, architecture design, and feature planning. Issues, suggestions, and optimization ideas are always welcome to help make the project better.

---

## Reference Project

[![Readme Card](https://github-readme-stats.vercel.app/api/pin/?username=hect0x7&repo=JMComic-Crawler-Python)](https://github.com/hect0x7/JMComic-Crawler-Python)

---

## Features Overview

This project adopts a modular design, separating the **Public API** from the **Core Implementation**.

### `jmcomic-api` Module: Interfaces and Data Models

This module defines the public contracts of the library. It contains no third-party network library dependencies and can be integrated independently.

* **Domain Models**: Provides a set of immutable data objects based on Java `Record`, covering comics (`JmAlbum`, `JmPhoto`, `JmImage`), novels (`JmNovelDetail`, `JmNovelChapter`), creators (`JmCreatorMeta`, `JmCreatorWorkInfo`), comments (`JmComment`, `JmCommentList`), notifications (`JmNotification`), check-in (`JmDailyCheckInStatus`), and more.
* **Client Interface (`JmClient`)**: Defines comic queries, search, user sessions, comments, favorites, check-ins and notifications.
* **Subsystem Interfaces**:
  * `JmNovelClient` — Novel subsystem (listing, detail, chapter reading, comments, favorites)
  * `JmCreatorClient` — Creator subsystem (author listing, work browsing, work detail)
  * `JmDownloadClient` — Download subsystem (chain-style API, progress callbacks, path and thread pool injection)
* **Strategy Interfaces**: Defines `IAlbumPathGenerator`, `IPhotoPathGenerator`, and `IDownloadPathGenerator` strategy interfaces, allowing callers to inject custom logic for external interaction behaviors like file storage.

### `jmcomic-core` Module: Core Implementation

This module contains the specific implementation logic for all features, handling direct interactions with the JMComic server.

* **Client Configuration (`JmConfiguration`)**: Use the `Builder` to configure proxies, timeouts, concurrency and domain probing.
* **Client Implementations**:
  * **API Client**: Interacts by calling the JMComic mobile API (Recommended).
  * **HTML Client**: Interacts by requesting and parsing HTML pages from the JMComic website.
* **Network Processing**:
  * **Dynamic Domains**: Automatically fetches the latest API and HTML domains during client initialization.
  * **Request Retry**: A stateful retry mechanism that polls a preset list of domains when a request fails.
  * **Background Domain Probing**: Periodically checks domain availability with automatic failover.
* **Data Processing**:
  * **API Encryption/Decryption**: Automatically handles Header signature generation for API requests and AES decryption for response bodies.
  * **Image Reassembly**: Implements the de-obfuscation algorithm for JMComic's image slicing, restoring scrambled blocks to the original image.
* **Concurrent Downloading**:
  * Provides `downloadAlbum` and `downloadPhoto` methods with built-in concurrent scheduling based on `ExecutorService` and `CompletableFuture`.
  * New **chain-style download API** (`client.download(album).withProgress(...).execute()`) with real-time progress callbacks.
  * Batch download operations return a `DownloadResult` object with detailed success/failure reports.

### Feature Categories

This overview covers the full library. See the [interface reference](docs/sources/api/jmclient.md) for client-specific support.

**Comics**
* `Album details — chapter metadata, tags and authors`
* `Chapter reading — all images within a chapter with download URLs`
* `Search — filter by keyword, sort order and time range. The HTML client also supports category filters.`
* `Category ranking — browse albums by category ranking`
* `Category list — category tree, with tag blocks on the API client`

**Download**
* `Concurrent download — built-in thread pool scheduling for parallel chapter/album downloads`
* `Chain-style API — `client.download(album).withProgress(cb).withPath(path).execute()`
* `Progress callback — real-time image/chapter completion status via progress callback`
* `Task system — pause/resume/cancel, state machine, observer pattern, task manager`
* `Custom paths — three granularity levels of path generators`
* `Custom thread pool — inject external thread pool for full concurrency control`

**User**
* `Login/logout — sign in with a username and password or sign out of the current account`
* `Profile — view/edit user profile, update nickname and other fields`

**Comments**
* `Comment listing — supports multiple entity types: comic, novel, novel chapter, blog, user`
* `Post/reply — post and reply to comments on comics, blogs, and novels`

**Favorites**
* `Favorites list — browse favorites filtered by folder/page`
* `Folder management — toggle favorites, create, delete or rename folders and move items between folders`
* `Tag management — get/add/remove favorite tags`

**Novels**
* `Novel list — browse with sort criteria`
* `Novel detail — chapter metadata and related info`
* `Chapter reading — chapter content`
* `Novel search — keyword search for novels`
* `Novel comments/favorites — like, favorite, post/reply to comments`

**Creators**
* `Author list — browse creators with pagination`
* `Work browsing — filter works by language and source`
* `Work detail — work information and detail`

**Daily Check-in**
* `Check-in status — daily progress and event information`
* `Perform check-in — complete daily check-in`
* `Check-in history — query historical check-in records`

**Notifications & Tracking**
* `Notification list — system notifications`
* `Read/unread — mark notification status`
* `Serial tracking — browse the tracking list, check or toggle tracking status`

**Discovery**
* `Hot tags — hot search keywords`
* `Latest updates — paginated latest albums`
* `Random recommendations — recommendation list`
* `Weekly picks — weekly picks categories and details`
* `Promotions — featured sections on the home page`

**Other**
* `Watch history — get/delete watch history`
* `Task system — fetch task list`

### Future Plans

| Feature | Implementation Status |
|:---------------------------|:---------------------------------|
| **Cloudflare Bypass Solution** | 🔴 |
| **Android Support** | ✅ |

---

## Design Philosophy

The core of this project is a **data acquisition and management tool**, not a rigid downloader application. Its design is based on the following principles:

* **Inversion of Control**: The library itself is not responsible for specific thread scheduling and file I/O. Callers can fully control concurrency behavior and file storage logic by injecting strategy interfaces like `ExecutorService` and `PathGenerator`.
* **Process Transparency**: Every intermediate data model in the API call chain (`Album` → `Photo` → `Image`) is accessible. This allows developers to inspect, filter, or custom-process data at any stage.
* **Designed for Integration**: The goal of the library is to serve as a reliable underlying module that can be easily integrated into larger applications, such as Android Apps, desktop tools, or backend services.

---

## Installation

* Install jmcomic-api
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-api</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```
* Install jmcomic-core
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-core</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```
* (Android platform) Install jmcomic-android-support
   ```xml
    <dependency>
        <groupId>io.github.jukomu</groupId>
        <artifactId>jmcomic-android-support</artifactId>
        <version>v2.1.0</version>
    </dependency>
   ```

---

## Quick Start

### Download Comics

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

            // Download album with progress callback
            JmAlbum album = client.getAlbum("1064000");
            DownloadResult result = client.download(album)
                    .withProgress(p -> System.out.printf(
                            "Progress: images %d/%d, chapters %d/%d%n",
                            p.completedImages(), p.totalImages(),
                            p.completedPhotos(), p.totalPhotos()))
                    .execute();

            if (result.isAllSuccess()) {
                System.out.println("Download complete! " + result.getSuccessfulFiles().size() + " images");
            } else {
                result.getFailedPhotos().forEach((meta, err) ->
                        System.err.println("Failed to fetch chapter " + meta.getId() + " - " + err.getMessage()));
                result.getFailedTasks().forEach((img, err) ->
                        System.err.println("Failed: " + img.getTag() + " - " + err.getMessage()));
            }
        } catch (CompletionException e) {
            if (e.getCause() instanceof JmClientInitializationException initializationException) {
                System.err.println("Client initialization failed: " + initializationException.getMessage());
                return;
            }
            throw e;
        }
    }
}
```

### Fetch Data

```java
try (AbstractJmClient client = JmComic.newApiClientAsync(config).join()) {
    // Get album details
    JmAlbum album = client.getAlbum("540709");
    System.out.println("Title: " + album.title() + ", Authors: " + album.authors());

    // Search comics
    JmSearchPage result = client.search(
        new SearchQuery.Builder().text("NTR").page(1).build());
    result.content().forEach(m ->
        System.out.printf("[%s] %s%n", m.id(), m.title()));

    // Get hot tags
    List<String> hotTags = client.getHotTags();
    System.out.println("Hot tags: " + hotTags);
}
```

---

## Advanced Usage

### Configuration Reference

```java
JmConfiguration config = new JmConfiguration.Builder()
        .clientType(ClientType.HTML)           // Client type
        .proxy("127.0.0.1", 7890)              // HTTP proxy
        .timeout(Duration.ofSeconds(60))        // Request timeout
        .imageTimeout(Duration.ofSeconds(120))  // Image download timeout
        .retryTimes(10)                         // Max retry attempts
        .downloadThreadPoolSize(12)             // Download thread pool size
        .cacheSize(100 * 1024 * 1024)           // Cache size (Bytes)
        .closeTimeoutMs(30_000)                 // Close timeout (ms)
        .domainProbeIntervalMs(600_000)         // Domain probe interval (ms), 0 disables background probes
        .domainProbeTimeoutMs(3000)             // Domain probe timeout (ms)
        .build();
```

> `concurrentPhotoDownloads` and `concurrentImageDownloads` are deprecated. Concurrency is now uniformly controlled by `downloadThreadPoolSize`.

### Custom Download Paths

Three levels of path strategy granularity:

```java
// Level 1: Album-level path generator
IAlbumPathGenerator albumPath = album ->
    Path.of("downloads", album.getId());

// Level 2: Photo-level path generator
IPhotoPathGenerator photoPath = photo ->
    Path.of(String.format("%03d", photo.getSortOrder()));

// Level 3: Complete path generator (controls album/photo/image all at once)
IDownloadPathGenerator totalPath = (album, photo, image) ->
    Path.of(album.getId(),
            String.format("%03d", photo.getSortOrder()),
            image.getFilename());

// Usage
client.downloadAlbum(album, totalPath, executor);
```

### External Thread Pool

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

### Download Task System

State-machine-based task management with pause/resume/cancel and observer notifications:

```java
import io.github.jukomu.jmcomic.api.download.task.BaseDownloadTask;
import io.github.jukomu.jmcomic.api.download.IDownloadManager;
import io.github.jukomu.jmcomic.api.download.task.TaskObserver;
import io.github.jukomu.jmcomic.api.download.enums.TaskState;

// Create a download task (does not start immediately)
BaseDownloadTask task = client.createDownloadTask(album, Path.of("downloads"));

// Register observers
task.addObserver(new TaskObserver() {
    @Override
    public void onStateChanged(BaseDownloadTask t, TaskState state) {
        System.out.println("State changed: " + state);
    }
    @Override
    public void onProgressUpdate(BaseDownloadTask t, DownloadProgress p) {
        System.out.printf("Progress: %d/%d images%n", p.completedImages(), p.totalImages());
    }
    @Override
    public void onFinished(BaseDownloadTask t, DownloadResult result) {
        System.out.println("Done: " + result.getSuccessfulFiles().size() + " images");
    }
    @Override
    public void onError(BaseDownloadTask t, Exception e) {
        System.err.println("Error: " + e.getMessage());
    }
});

// Submit and control via manager
IDownloadManager manager = client.downloadManager();
manager.submit(task);

// Pause / Resume / Cancel
manager.pause(task.getTaskId());
manager.resume(task.getTaskId());
manager.cancel(task.getTaskId());

// Query tasks
BaseDownloadTask t = manager.getTask(taskId);
List<BaseDownloadTask> active = manager.getActiveTasks();
```

### Comment System

Sign in before posting or replying to comments.

```java
// Get album comments
JmCommentList comments = client.getComments(
    ForumQuery.album("1173049").page(1).build());
comments.getList().forEach(c ->
    System.out.println(c.getUsername() + ": " + c.getContent()));

// Post a comment
JmComment comment = client.postComment("1173049", "Great!");

// Reply to a comment
JmComment reply = client.replyToComment("1173049", "+1", parentCommentId);

// Get novel comments
client.getComments(ForumQuery.novel("12345").page(1).build());

// Get novel chapter comments
client.getComments(ForumQuery.novelChapter("12345", "67890").page(1).build());

// Get blog comments
client.getComments(ForumQuery.blog("blogId").page(1).build());

// Post and reply to blog comments
client.postBlogComment("albumId", "blogId", "Comment");
client.replyToBlogComment("albumId", "blogId", "Reply", parentCommentId);
```

### Favorite Management

```java
// Get favorites
JmFavoritePage favPage = client.getFavorites(
    new FavoriteQuery.Builder().folderId(0).page(1).build());

// Toggle favorite status
client.toggleAlbumFavorite("1064000", "0");

// Manage favorite folders
client.manageFavoriteFolder(FavoriteFolderType.ADD, "0", "New Folder", null);
client.manageFavoriteFolder(FavoriteFolderType.DELETE, "folderId", null, null);

// Read tag blocking settings
JmTagBlockStatus blocked = client.getTagsBlock();

// Favorite tags (API client only)
List<JmTagFavorite> tags = client.getTagsFavorite();
client.addFavoriteTags(List.of("tag1", "tag2"));
client.removeFavoriteTags(List.of("tag1"));
```

### User & Daily Check-in

After HTML login, only the username is populated in `JmUserInfo`, and `user.getUid()` returns `null`. In the example below, the API client uses the current user's ID and the HTML client ignores it.

```java
// Login
JmUserInfo user = client.login("username", "password");

// View profile
JmUserProfile profile = client.getUserProfile(user.getUid());

// Update nickname
client.editUserProfile(user.getUid(), Map.of("nickname", "new_nick"));

// List coin tasks
JmTaskList tasks = client.getTasks("coin", "");

// Daily check-in
JmDailyCheckInStatus status = client.getDailyCheckInStatus(user.getUid());
JmDailyCheckInResult result = client.doDailyCheckin(user.getUid(), status.dailyId());

// List available check-in years
List<JmDailyCheckInOption> options = client.getDailyCheckInOptions(user.getUid());

// List check-in months for a selected year
if (!options.isEmpty()) {
    List<JmDailyCheckInMonth> months = client.filterDailyCheckInList(options.get(0).title());
    months.forEach(item -> System.out.println(item.year() + "-" + item.month()));
}
```

Make-up check-ins require the API client.

`result.msg()` preserves the original check-in receipt. `coin()` and `exp()` return the coins and experience awarded, or `null` if the receipt omits the amounts. Records and progress may take time to update. Avoid resubmitting a successful check-in based on an immediate status query.

### Novel Subsystem

```java
// Get novel list
JmNovelPage novels = client.getNovelList(OrderBy.LATEST, TimeOption.ALL);

// Get novel detail
JmNovelDetail detail = client.getNovelDetail("novelId");

// Search novels
JmNovelPage searchResult = client.searchNovels("keyword");

// Get favorite novels
JmNovelFavoritePage novelFavorites = client.getNovelFavorites(
    new FavoriteQuery.Builder().folderId(0).page(1).build());

// Toggle novel favorite status
client.toggleNovelFavorite("novelId");

// The HTML client ignores the language parameter and returns the original text.
JmNovelChapter chapter = client.getNovelChapter("chapterId", "0");

// Post and reply to novel comments
client.postNovelComment("novelId", "Amazing!", null);
client.replyToNovelComment("novelId", "Agreed", parentCommentId, null);
```

### Creator Subsystem

When the HTML client cannot determine the total number of authors or works, `total()` returns `0`. Use `list()` to read the current page.

```java
// Get authors list
JmCreatorPage authors = client.getCreatorAuthors(1, "");

// Get works list
JmCreatorWorkPage works = client.getCreatorWorks(1, "", "", "");

// Get works by a specific author
JmCreatorAuthorWorksPage authorWorks =
    client.getCreatorAuthorWorks("creatorId", "", "", 1);

// Get work info & detail
JmCreatorWorkInfo info = client.getCreatorWorkInfo("workId");
JmCreatorWorkDetail workDetail = client.getCreatorWorkDetail("workId");
```

### Discovery & Browsing

```java
// Latest updates
JmSearchPage latest = client.getLatest(1);

// Get the category tree
JmCategoryList categories = client.getCategoriesList();

// Both clients support year and month filters. The HTML client ignores TimeOption when a year is set.
JmSearchPage monthly = client.search(new SearchQuery.Builder().text("東方").year(2025).month(1).build());
JmSearchPage serialization = client.getSerialization(1); // HTML returns all completed series on page 1.

// Use an empty ID for the latest issue.
JmWeeklyPicksList picks = client.getWeeklyPicksList();
JmWeeklyPicksDetail pickDetail = client.getWeeklyPicksDetail("", "manga", 1);

// Check and toggle serial tracking
JmTrackingPage tracking = client.getAlbumTrackingList(1);
boolean isTracking = client.getAlbumSertracking("albumId");
client.setAlbumSertracking("albumId");

// Watch history
List<JmAlbumMeta> history = client.getWatchHistory();
client.deleteWatchHistory("albumId");
```

Random recommendations require the API client.

```java
List<JmAlbumMeta> random = client.getRandomRecommend();
```

---

## API vs HTML Client Comparison

| Feature | `API Client` (Recommended) | `HTML Client` |
|:---------------|:------------------|:---------------------------|
| **Stability** | ✅ High (Based on official API) | ⚠️ Medium (Prone to web page updates) |
| **Performance** | ✅ High | ⚠️ Medium (Requires parsing large HTML) |
| **Cloudflare** | 🟢 **Hardly affected** | 🔴 **May be blocked** (No built-in bypass) |
| **Data source** | Fields returned by the mobile API | Fields extracted from web pages and AJAX responses |
| **Usage Scenarios** | Most regular data fetching and downloading | Specific info not in the API, or as fallback |

### Note on Cloudflare (`HTML Client`)

The JMComic website uses Cloudflare for security protection. `HTML Client` requests may be intercepted by Cloudflare's human verification (CAPTCHA), causing requests to fail.

**The current version does not feature a built-in mechanism to automatically bypass Cloudflare.**

---

## Contributing

Contributions of any kind are welcome! If you find a BUG or have new feature suggestions, please feel free to submit an [Issue](https://github.com/jukomu/jmcomic-api-java/issues).

If you want to contribute code, please Fork this project first, make modifications on your branch, and then submit a Pull Request.

---

## License

This project is open-sourced under the [MIT License](LICENSE).

---

## Documentation

Full documentation: [JMComic-Api-Java Docs](https://jmcomic-api-java.readthedocs.io)
