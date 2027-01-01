package io.github.jukomu.jmcomic.api.download.task;

import io.github.jukomu.jmcomic.api.download.DownloadProgress;
import io.github.jukomu.jmcomic.api.download.DownloadResult;
import io.github.jukomu.jmcomic.api.download.enums.TaskState;
import io.github.jukomu.jmcomic.api.download.enums.TaskType;
import io.github.jukomu.jmcomic.api.model.JmImage;
import io.github.jukomu.jmcomic.api.model.JmPhotoMeta;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * @author JUKOMU
 * @Description: 下载任务基类
 * @Project: JMComic-Api-Java
 * @Date: 2026/5/4
 */
public abstract class BaseDownloadTask implements Runnable {

    // 任务编号
    protected final String taskId;
    // 任务类型
    protected TaskType type;
    // 任务状态
    protected TaskState state = TaskState.PENDING;
    // 关联的父任务
    protected BaseDownloadTask parentTask = null;
    // 关联的子任务
    protected List<BaseDownloadTask> childTasks = new ArrayList<>();
    // 注册的观察者
    protected List<TaskObserver> observers = new CopyOnWriteArrayList<>();
    // 预计需要处理的总字节数，未知时为 -1，不保证等于最终文件大小
    protected volatile long totalBytes = -1;
    // 已读取并处理的字节数，用于进度/速度统计
    protected volatile long downloadedBytes = 0;
    // 任务创建时间
    protected final String createTimestamp;
    // 任务开始运行时间
    protected String startTimestamp;
    // 任务结束时间(处于任意终态)
    protected String endTimestamp;
    // 成功的任务数
    protected volatile int completedCount = 0;
    // 失败的任务数
    protected volatile int failedCount = 0;
    // 取消的任务数
    protected volatile int cancelledCount = 0;
    // 跳过的任务数
    protected volatile int skippedCount = 0;
    // 部分成功的任务数
    protected volatile int completedWithErrorsCount = 0;
    // 下载结果
    protected List<Path> successfulFiles = new ArrayList<>();
    protected Map<JmImage, Exception> failedTasks = new HashMap<>();
    private final Map<JmPhotoMeta, Exception> failedPhotos = new HashMap<>();

    // 状态锁
    protected final Object stateLock = new Object();
    // 子任务可能在收到取消请求时同步回调，待取消通知发完再汇总。
    private boolean cancellingChildren;
    // 计数器锁
    protected final Object counterLock = new Object();
    // 进度锁
    protected final Object progressLock = new Object();
    // 仅汇总子任务的父任务需要进度队列，正在通知的快照保留在队首。
    private Deque<DownloadProgress> pendingProgress;
    // 结果锁
    protected final Object resultLock = new Object();

    public BaseDownloadTask() {
        this.createTimestamp = String.valueOf(System.currentTimeMillis());
        // 生成任务编号
        this.taskId = System.currentTimeMillis() + UUID.randomUUID().toString().replace("-", "");
    }

    public String getTaskId() {
        return this.taskId;
    }

    public TaskType getType() {
        return this.type;
    }

    public void setType(TaskType type) {
        this.type = type;
    }

    public BaseDownloadTask getParentTask() {
        return this.parentTask;
    }

    public void setParentTask(BaseDownloadTask parent) {
        this.parentTask = parent;
    }

    public List<BaseDownloadTask> getChildTasks() {
        return this.childTasks;
    }

    public void setChildTasks(List<BaseDownloadTask> childTasks) {
        this.childTasks = childTasks;
    }

    public List<TaskObserver> getObservers() {
        return this.observers;
    }

    public long getTotalBytes() {
        return this.totalBytes;
    }

    public long getDownloadedBytes() {
        return this.downloadedBytes;
    }

    public String getCreateTimestamp() {
        return this.createTimestamp;
    }

    public String getStartTimestamp() {
        return startTimestamp;
    }

    protected void recordStartTimestamp() {
        this.startTimestamp = String.valueOf(System.currentTimeMillis());
    }

    public String getEndTimestamp() {
        return endTimestamp;
    }

    public void recordEndTimestamp() {
        this.endTimestamp = String.valueOf(System.currentTimeMillis());
    }

    public int getCompletedCount() {
        return completedCount;
    }

    public void setCompletedCount(int completedCount) {
        this.completedCount = completedCount;
    }

    public int getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(int failedCount) {
        this.failedCount = failedCount;
    }

    public int getCancelledCount() {
        return cancelledCount;
    }

    public void setCancelledCount(int cancelledCount) {
        this.cancelledCount = cancelledCount;
    }

    public int getSkippedCount() {
        return skippedCount;
    }

    public void setSkippedCount(int skippedCount) {
        this.skippedCount = skippedCount;
    }

    public int getCompletedWithErrorsCount() {
        return completedWithErrorsCount;
    }

    public void setCompletedWithErrorsCount(int completedWithErrorsCount) {
        this.completedWithErrorsCount = completedWithErrorsCount;
    }

    public void addSuccessfulFile(Path path) {
        synchronized (resultLock) {
            if (!this.successfulFiles.contains(path)) {
                this.successfulFiles.add(path);
            }
        }
    }

    public void addFailedTask(JmImage jmImage, Exception e) {
        synchronized (resultLock) {
            if (!this.failedTasks.containsKey(jmImage)) {
                this.failedTasks.put(jmImage, e);
            }
        }
    }

    /**
     * 保留章节详情获取失败的原因，不构造虚拟图片。
     */
    public void addFailedPhoto(JmPhotoMeta photo, Exception error) {
        synchronized (resultLock) {
            failedPhotos.putIfAbsent(photo, error);
        }
    }

    public DownloadResult getCurrentDownloadResult() {
        TaskState current = currentState();
        boolean incomplete = current == TaskState.CANCELLED || current == TaskState.CANCELLING
                || current == TaskState.FAILED || current == TaskState.COMPLETED_WITH_ERRORS || cancelledCount > 0;
        synchronized (resultLock) {
            return new DownloadResult(List.copyOf(successfulFiles), Map.copyOf(failedTasks),
                    Map.copyOf(failedPhotos), incomplete);
        }
    }

    public void addObserver(TaskObserver observer) {
        if (!observers.contains(observer)) {
            observers.add(observer);
        }
    }

    public void removeObserver(TaskObserver observer) {
        observers.remove(observer);
    }

    // 任务管理
    public abstract void start();

    public abstract void pause();

    public abstract void resume();

    public abstract void cancel();

    /**
     * 运行中的父任务等待所有子任务结束，未运行的父任务可以直接取消。
     */
    protected void cancelChildren() {
        TaskState target;
        synchronized (stateLock) {
            if (state == TaskState.CANCELLING || state.isTerminal()) {
                return;
            }
            target = state == TaskState.RUNNING ? TaskState.CANCELLING : TaskState.CANCELLED;
            state = target;
            cancellingChildren = true;
        }
        try {
            if (target == TaskState.CANCELLING) {
                notifyStateChanged(target);
            }
            for (BaseDownloadTask child : childTasks) {
                child.cancel();
            }
        } finally {
            synchronized (stateLock) {
                cancellingChildren = false;
            }
        }
        if (target == TaskState.CANCELLED) {
            recordEndTimestamp();
            notifyStateChanged(target);
            notifyFinish(getCurrentDownloadResult());
        } else {
            finishIfReady();
        }
    }

    // 状态迁移
    protected boolean canTransit(TaskState from, TaskState to) {
        switch (from) {
            case PENDING:
                return to == TaskState.QUEUED
                        || to == TaskState.CANCELLED
                        || to == TaskState.SKIPPED
                        || to == TaskState.FAILED;

            case QUEUED:
                // 通知入队后，执行器仍可能拒绝接收任务。
                return to == TaskState.RUNNING
                        || to == TaskState.PAUSED
                        || to == TaskState.CANCELLING
                        || to == TaskState.CANCELLED
                        || to == TaskState.FAILED
                        || to == TaskState.SKIPPED;

            case RUNNING:
                return to == TaskState.PAUSED
                        || to == TaskState.CANCELLING
                        || to == TaskState.CANCELLED
                        || to == TaskState.COMPLETED
                        || to == TaskState.COMPLETED_WITH_ERRORS
                        || to == TaskState.FAILED
                        || to == TaskState.SKIPPED;

            case PAUSED:
                return to == TaskState.QUEUED
                        || to == TaskState.CANCELLING
                        || to == TaskState.CANCELLED;

            case CANCELLING:
                return to == TaskState.CANCELLED;

            case CANCELLED:
            case COMPLETED:
            case COMPLETED_WITH_ERRORS:
            case FAILED:
            case SKIPPED:
            default:
                return false;
        }
    }

    public boolean transitState(TaskState expected, TaskState target) {
        synchronized (stateLock) {
            if (this.state != expected) {
                return false;
            }
            if (!canTransit(expected, target)) {
                return false;
            }
            this.state = target;
            return true;
        }
    }

    public boolean isState(TaskState state) {
        synchronized (stateLock) {
            return this.state == state;
        }
    }

    public TaskState currentState() {
        synchronized (stateLock) {
            return this.state;
        }
    }

    /**
     * 子任务的结果先于计数合并，最后一个子任务结束时即可取得完整报告。
     */
    protected void recordChildResult(BaseDownloadTask task, TaskState terminalState) {
        DownloadResult result = task.getCurrentDownloadResult();
        result.getSuccessfulFiles().forEach(this::addSuccessfulFile);
        result.getFailedTasks().forEach(this::addFailedTask);
        result.getFailedPhotos().forEach(this::addFailedPhoto);
        synchronized (counterLock) {
            switch (terminalState) {
                case COMPLETED -> completedCount++;
                case FAILED -> failedCount++;
                case CANCELLED -> cancelledCount++;
                case SKIPPED -> skippedCount++;
                case COMPLETED_WITH_ERRORS -> completedWithErrorsCount++;
                default -> throw new IllegalArgumentException("子任务尚未结束");
            }
        }
    }

    // 聚合状态判断
    protected TaskState aggregateTerminalState() {
        synchronized (counterLock) {
            int total = childTasks.size();
            // 判断子任务是否全部终态
            if (completedCount + completedWithErrorsCount + failedCount + cancelledCount + skippedCount != total) {
                return null;
            }

            if (total > 0 && skippedCount == total) {
                return TaskState.SKIPPED;
            } else if (completedCount + skippedCount == total) {
                return TaskState.COMPLETED;
            } else if (failedCount == total) {
                return TaskState.FAILED;
            } else if (cancelledCount == total) {
                return TaskState.CANCELLED;
            }
            return TaskState.COMPLETED_WITH_ERRORS;
        }
    }

    /**
     * 子任务全部结束后提交父任务终态。取消请求与最后一个子任务完成可能并发发生，
     * 在同一把状态锁内决定终态，保留取消前已经完成的文件和失败记录。
     */
    protected boolean doAggregateTerminalState(TaskState terminalState) {
        synchronized (stateLock) {
            if (cancellingChildren || !terminalState.isTerminal()) {
                return false;
            }
            if (state == TaskState.CANCELLING) {
                terminalState = TaskState.CANCELLED;
            } else if (state != TaskState.RUNNING) {
                return false;
            }
            state = terminalState;
            recordEndTimestamp();
        }
        notifyStateChanged(terminalState);
        return true;
    }

    /**
     * 在进度锁内更新子任务计数并生成快照，锁外按顺序通知观察者。
     * 并发上报或回调中取消产生的新进度由当前通知线程继续发送，避免父子任务互相等待。
     */
    protected void publishProgress(Supplier<DownloadProgress> snapshot) {
        DownloadProgress next;
        synchronized (progressLock) {
            next = snapshot.get();
            if (pendingProgress == null) {
                pendingProgress = new ArrayDeque<>();
            }
            pendingProgress.addLast(next);
            if (pendingProgress.size() > 1) {
                return;
            }
        }
        while (next != null) {
            notifyProgressUpdate(next);
            synchronized (progressLock) {
                pendingProgress.removeFirst();
                next = pendingProgress.peekFirst();
            }
        }
        finishIfReady();
    }

    /**
     * 启动、取消和最后一次进度回调都可能触发汇总。进度尚未发完时，由通知线程负责收尾。
     */
    protected void finishIfReady() {
        TaskState terminal;
        synchronized (progressLock) {
            if (pendingProgress != null && !pendingProgress.isEmpty()) {
                return;
            }
            terminal = aggregateTerminalState();
        }
        if (terminal != null && doAggregateTerminalState(terminal)) {
            notifyFinish(getCurrentDownloadResult());
        }
    }

    // 广播方法

    public void notifyStateChanged(TaskState newState) {
        for (TaskObserver observer : observers) {
            observer.onStateChanged(this, newState);
        }
    }

    public void notifyProgressUpdate(DownloadProgress progress) {
        for (TaskObserver observer : observers) {
            try {
                observer.onProgressUpdate(this, progress);
            } catch (RuntimeException e) {
                // 单个观察者的异常不能改变文件结果或阻止其他观察者接收进度。
                Logger.getLogger(BaseDownloadTask.class.getName()).log(Level.WARNING, "下载进度通知失败", e);
            }
        }
    }

    public void notifyFinish(DownloadResult result) {
        for (TaskObserver observer : observers) {
            observer.onFinished(this, result);
        }
    }

    public void notifyError(Exception e) {
        for (TaskObserver observer : observers) {
            observer.onError(this, e);
        }
    }

    @Override
    public void run() {
        start();
    }
}
