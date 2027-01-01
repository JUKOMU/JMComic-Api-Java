package io.github.jukomu.jmcomic.core.download.task;

import io.github.jukomu.jmcomic.api.download.DownloadProgress;
import io.github.jukomu.jmcomic.api.download.DownloadResult;
import io.github.jukomu.jmcomic.api.download.enums.TaskState;
import io.github.jukomu.jmcomic.api.download.task.BaseDownloadTask;
import io.github.jukomu.jmcomic.api.download.task.TaskObserver;
import io.github.jukomu.jmcomic.api.model.JmAlbum;
import io.github.jukomu.jmcomic.api.model.JmImage;
import io.github.jukomu.jmcomic.core.download.DownloadManager;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author JUKOMU
 * @Description: 本子下载任务
 * @Project: JMComic-Api-Java
 * @Date: 2026/5/4
 */
public class AlbumDownloadTask extends BaseDownloadTask implements TaskObserver {

    private final JmAlbum album;
    private final DownloadManager downloadManager;
    private final Set<String> countedTerminalTasks = ConcurrentHashMap.newKeySet();

    public AlbumDownloadTask(JmAlbum album, DownloadManager downloadManager) {
        super();
        this.album = album;
        this.downloadManager = downloadManager;
    }

    @Override
    public void start() {
        if (transitState(TaskState.QUEUED, TaskState.RUNNING)) {
            recordStartTimestamp();
            notifyStateChanged(TaskState.RUNNING);
            // 创建任务时可能已有章节获取失败，此时调用方尚未注册观察者。
            if (failedCount > 0) {
                publishProgress();
            }
            for (BaseDownloadTask childTask : this.childTasks) {
                downloadManager.submit(childTask);
            }
            finishIfReady();
        }
    }

    @Override
    public void pause() {
        if (transitState(TaskState.QUEUED, TaskState.PAUSED) ||
                transitState(TaskState.RUNNING, TaskState.PAUSED)) {
            notifyStateChanged(TaskState.PAUSED);
            for (BaseDownloadTask childTask : this.childTasks) {
                childTask.pause();
            }
        }
    }

    @Override
    public void resume() {
        if (isState(TaskState.PAUSED)) {
            downloadManager.submit(this);
        }
    }

    @Override
    public void cancel() {
        cancelChildren();
    }

    public JmAlbum getAlbum() {
        return this.album;
    }

    @Override
    public void onStateChanged(BaseDownloadTask task, TaskState newState) {
        if (!newState.isTerminal() || !countedTerminalTasks.add(task.getTaskId())) {
            return;
        }
        recordChildResult(task, newState);
        if (isState(TaskState.PENDING)) {
            return;
        }

        // 最后一次字节通知早于子任务终态，计数更新后再发送进度。
        publishProgress();
        finishIfReady();
    }

    @Override
    public void onProgressUpdate(BaseDownloadTask task, DownloadProgress progress) {
        publishProgress();
    }

    private void publishProgress() {
        synchronized (progressLock) {
            long totalDownloadedBytes = 0;
            long totalBytes = 0;
            int totalImageCompleted = 0;
            int totalImageFailed = 0;
            int totalImage = 0;
            for (BaseDownloadTask childTask : childTasks) {
                long bytes = childTask.getDownloadedBytes();
                long childTotalBytes = childTask.getTotalBytes();
                // 统计总字节数
                if (childTotalBytes == -1) {
                    childTotalBytes = bytes;
                }
                totalDownloadedBytes += bytes;
                totalBytes += childTotalBytes;

                // 统计图片
                int imageCompleted = childTask.getCompletedCount();
                int imageSkipped = childTask.getSkippedCount();
                int imageFailed = childTask.getFailedCount();
                int imageCancelled = childTask.getCancelledCount();
                int imageCompletedWithErrors = childTask.getCompletedWithErrorsCount();
                totalImageCompleted += imageCompleted + imageSkipped + imageCompletedWithErrors;
                totalImageFailed += imageFailed + imageCancelled;
                totalImage += childTask.getChildTasks().size();
            }
            this.downloadedBytes = totalDownloadedBytes;
            this.totalBytes = totalBytes;
            DownloadProgress partialProgress = new DownloadProgress(
                    this.album.getId(),
                    this.album.getTitle(),
                    null,
                    null,
                    totalImageCompleted,
                    totalImageFailed,
                    totalImage,
                    this.completedCount + this.completedWithErrorsCount + this.skippedCount,
                    this.failedCount + this.cancelledCount,
                    this.childTasks.size(),
                    true,
                    totalDownloadedBytes,
                    String.valueOf(System.currentTimeMillis())
            );
            notifyProgressUpdate(partialProgress);
        }
    }

    @Override
    public void onFinished(BaseDownloadTask task, DownloadResult result) {
        for (Path path : result.getSuccessfulFiles()) {
            addSuccessfulFile(path);
        }
        for (Map.Entry<JmImage, Exception> entry : result.getFailedTasks().entrySet()) {
            addFailedTask(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public void onError(BaseDownloadTask task, Exception e) {
        DownloadResult result = task.getCurrentDownloadResult();
        for (Map.Entry<JmImage, Exception> entry : result.getFailedTasks().entrySet()) {
            addFailedTask(entry.getKey(), entry.getValue());
        }
    }
}
