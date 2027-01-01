package io.github.jukomu.jmcomic.api.download;

import io.github.jukomu.jmcomic.api.model.JmImage;
import io.github.jukomu.jmcomic.api.model.JmPhotoMeta;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * @author JUKOMU
 * @Description: 封装批量下载操作的执行结果报告
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class DownloadResult {
    private final List<Path> successfulFiles;
    private final Map<JmImage, Exception> failedTasks;
    private final Map<JmPhotoMeta, Exception> failedPhotos;
    private final boolean incomplete;

    public DownloadResult(List<Path> successfulFiles, Map<JmImage, Exception> failedTasks) {
        this(successfulFiles, failedTasks, Map.of());
    }

    public DownloadResult(List<Path> successfulFiles, Map<JmImage, Exception> failedTasks,
                          Map<JmPhotoMeta, Exception> failedPhotos) {
        this(successfulFiles, failedTasks, failedPhotos, false);
    }

    /**
     * @param incomplete 任务本身未成功结束，例如被取消或未能提交到线程池
     */
    public DownloadResult(List<Path> successfulFiles, Map<JmImage, Exception> failedTasks,
                          Map<JmPhotoMeta, Exception> failedPhotos, boolean incomplete) {
        this.successfulFiles = Collections.unmodifiableList(successfulFiles);
        this.failedTasks = Collections.unmodifiableMap(failedTasks);
        this.failedPhotos = Collections.unmodifiableMap(failedPhotos);
        this.incomplete = incomplete;
    }

    /**
     * 获取所有成功下载并保存的文件路径列表
     */
    public List<Path> getSuccessfulFiles() {
        return successfulFiles;
    }

    /**
     * 获取下载失败的图片，不包含未能获取详情的章节。
     * Map 的 Key 是尝试下载的 JmImage，Value 是导致失败的异常
     */
    public Map<JmImage, Exception> getFailedTasks() {
        return failedTasks;
    }

    /**
     * 获取未能取得详情的章节及其原始异常。
     */
    public Map<JmPhotoMeta, Exception> getFailedPhotos() {
        return failedPhotos;
    }

    /**
     * 下载未被取消且任务、章节详情获取和图片下载均未失败时返回 true。
     */
    public boolean isAllSuccess() {
        return !incomplete && failedPhotos.isEmpty() && failedTasks.isEmpty();
    }

    @Override
    public String toString() {
        return "DownloadResult{" +
                "successfulFiles=" + successfulFiles +
                ", failedTasks=" + failedTasks +
                ", failedPhotos=" + failedPhotos +
                ", incomplete=" + incomplete +
                '}';
    }
}
