# 进度回调

每张图片成功、跳过或失败时都会回调。下载整本时，章节详情获取失败或章节没有图片也会回调。回调抛出的运行时异常不影响下载结果。

## 基本用法

```java
client.download(album)
        .withProgress(p -> System.out.printf(
                "进度: %d/%d 图片, %d/%d 章节%n",
                p.completedImages(), p.totalImages(),
                p.completedPhotos(), p.totalPhotos()))
        .execute();
```

## `DownloadProgress` 字段

| 字段 | 类型 | 说明 |
|------|------|------|
| `completedImages()` | `int` | 已完成的图片数（含跳过） |
| `FailedImages()` | `int` | 已结束但未完成的图片数（含失败/取消） |
| `totalImages()` | `int` | 已获取章节详情中的图片总数，随章节加载增加 |
| `completedPhotos()` | `int` | 已完成的章节数（含跳过、部分成功和空章节） |
| `FailedPhotos()` | `int` | 详情获取失败、图片全部失败或取消的章节数，每章只计一次 |
| `totalPhotos()` | `int` | 总章节数 |
| `albumId()` | `String` | 本子ID |
| `albumTitle()` | `String` | 本子标题 |
| `photoId()` | `String` | 当前章节ID |
| `photoTitle()` | `String` | 当前章节标题 |
| `isAlbumLevel()` | `boolean` | 是否为本子级下载 |
| `downloadedBytes()` | `long` | 链式下载累计成功保存的图片字节数（解压后、重组前），跳过已有文件不增加 |
| `createTimestamp()` | `String` | 进度快照创建时间戳 |

## 完整示例

```java
private static void downloadWithProgress(AbstractJmClient client, String albumId) {
    JmAlbum album = client.getAlbum(albumId);
    System.out.println("本子: " + album.getTitle());

    DownloadResult result = client.download(album)
            .withProgress(p -> {
                int finished = p.completedImages() + p.FailedImages();
                double pct = p.totalImages() == 0 ? 0 : (double) finished / p.totalImages();
                System.out.printf("[%.0f%%] 已处理图片 %d/%d, 失败 %d, 章节 %d/%d%n",
                        pct * 100,
                        finished, p.totalImages(), p.FailedImages(),
                        p.completedPhotos(), p.totalPhotos());
            })
            .execute();

    if (result.isAllSuccess()) {
        System.out.println("完成! 共 " + result.getSuccessfulFiles().size() + " 张");
    }
}
```
