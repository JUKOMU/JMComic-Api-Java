package io.github.jukomu.jmcomic.api.download;

/**
 * 下载进度的值对象，通过 {@link DownloadRequest#withProgress(java.util.function.Consumer)} 注册回调后，
 * 每张图片处理结束时回调一次。仅在下载整本时，章节详情获取失败或取得空章节也会触发回调。
 *
 * @param albumId         本子ID
 * @param albumTitle      本子标题
 * @param photoId         当前章节ID（本子任务汇总时为空）
 * @param photoTitle      当前章节标题（本子任务汇总时为空）
 * @param completedImages 已结束且视为完成的图片数，包含成功/跳过/部分成功
 * @param FailedImages    已结束但未完成的图片数，包含失败/取消
 * @param totalImages     已获取章节详情中的图片总数，随章节加载增加
 * @param completedPhotos 已结束且视为完成的章节数，包含成功/跳过/部分成功
 * @param FailedPhotos    详情获取失败、图片全部失败或取消的章节数，每章只计一次
 * @param totalPhotos     总章节数（本子级进度有效）
 * @param isAlbumLevel    是本子级下载还是章节级下载
 * @param downloadedBytes 链式下载累计成功保存的图片字节数（解压后、重组前），跳过不增加。任务系统按读取进度统计
 * @param createTimestamp 本次进度快照创建时间戳
 */
public record DownloadProgress(
        String albumId,
        String albumTitle,
        String photoId,
        String photoTitle,
        int completedImages,
        int FailedImages,
        int totalImages,
        int completedPhotos,
        int FailedPhotos,
        int totalPhotos,
        boolean isAlbumLevel,
        long downloadedBytes,
        String createTimestamp
) {
}
