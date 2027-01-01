package io.github.jukomu.jmcomic.core.net.provider;

import io.github.jukomu.jmcomic.api.exception.JmClientInitializationException;
import okhttp3.HttpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 管理和选择域名。跟踪每个域名的失败次数，优先选择状态最佳的域名。
 * 初始化时探测所有域名的可达性。优先使用可达线路，其他线路保留为重试候选。
 *
 * @author JUKOMU
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class JmDomainManager {

    private static final Logger logger = LoggerFactory.getLogger(JmDomainManager.class);

    private enum InitializationState {
        INITIALIZING,
        READY,
        FAILED,
        CLOSED
    }

    /**
     * 用于标记探活失败的域名。取 Integer.MAX_VALUE/2 以避免溢出，同时远大于正常失败计数
     */
    static final int DEAD_MARK = Integer.MAX_VALUE / 2;

    private final CopyOnWriteArrayList<String> domains = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, AtomicInteger> failureCounts = new ConcurrentHashMap<>();
    private final ThreadLocal<Boolean> initializationContext = new ThreadLocal<>();
    private volatile InitializationState initializationState = InitializationState.INITIALIZING;
    private volatile CompletableFuture<Void> initializationFuture = new CompletableFuture<>();

    /**
     * 后台复探定时器，由 startPeriodicProbe 创建
     */
    private volatile ScheduledExecutorService probeScheduler;

    private volatile boolean allDeadFallback;

    public JmDomainManager(List<String> domains) {
        mergeDomains(domains);
    }

    /**
     * 按 OkHttp 的规则规范化主机名，使候选去重和手动选线使用相同的匹配规则。
     *
     * @param domain 不带协议、端口或路径的主机名
     * @return OkHttp 实际请求使用的主机名
     * @throws IllegalArgumentException 主机名无效时抛出
     */
    private static String canonicalHost(String domain) {
        return new HttpUrl.Builder().scheme("https").host(domain).build().host();
    }

    /**
     * 按首次出现的顺序追加候选，保留已有线路的原始写法和失败计数。
     * OkHttp 发出请求时会规范化 host，两种写法共用同一个计数器。
     *
     * @param newDomains 待合并的主机名列表
     */
    public synchronized void mergeDomains(List<String> newDomains) {
        List<String> additions = new ArrayList<>();
        for (String domain : newDomains) {
            String host;
            try {
                host = canonicalHost(domain);
            } catch (IllegalArgumentException e) {
                logger.warn("跳过无效的候选主机名，请仅提供 host");
                continue;
            }
            AtomicInteger count = new AtomicInteger();
            if (failureCounts.putIfAbsent(host, count) == null) {
                if (!host.equals(domain)) {
                    failureCounts.put(domain, count);
                }
                additions.add(domain);
            }
        }
        domains.addAll(additions);
    }

    /**
     * 返回初始化请求的候选快照。失败较少的线路优先，计数相同时保持候选顺序。
     *
     * @return 每条线路最多出现一次的尝试顺序
     */
    public List<String> getInitializationDomains() {
        return domains.stream()
                .sorted(Comparator.comparingInt(domain -> failureCounts.get(domain).get()))
                .collect(Collectors.toList());
    }

    /**
     * 根据当前失败次数选择一个最佳域名。
     * 只有初始化完成后才会返回结果，确保探活已执行。
     *
     * @return 状态最佳的域名。如果没有可用域名则返回 null。
     */
    public String getBestDomain() {
        return getBestDomain(Set.of());
    }

    /**
     * 从本轮尚未尝试的候选中选择失败次数最少的域名。
     * 其他候选均已尝试时，曾经探活失败的域名也有机会通过实际请求恢复。
     *
     * @param attemptedDomains 本轮已选用的候选域名，使用选择时返回的原始名称
     * @return 最佳候选域名，本轮候选已用尽时返回 null
     */
    public String getBestDomain(Set<String> attemptedDomains) {
        if (!Boolean.TRUE.equals(initializationContext.get())) {
            blockUntilInitialized();
        }
        return domains.stream()
                .filter(domain -> !attemptedDomains.contains(domain))
                .min(Comparator.comparingInt(domain -> failureCounts.get(domain).get()))
                .orElse(null);
    }

    /**
     * 报告某个域名请求成功。将失败计数归零。
     *
     * @param domain 请求成功的域名。
     */
    public void reportSuccess(String domain) {
        AtomicInteger count = failureCounts.get(domain);
        if (count != null) {
            count.set(0);
        }
    }

    /**
     * 报告某个域名请求失败，增加其失败计数值。
     *
     * @param domain 请求失败的域名。
     */
    public void reportFailure(String domain) {
        AtomicInteger count = failureCounts.get(domain);
        if (count != null) {
            count.incrementAndGet();
        }
    }

    /**
     * 获取所有域名的当前状态，用于调试。
     */
    public Map<String, Integer> getDomainStates() {
        blockUntilInitialized();
        return domains.stream()
                .collect(Collectors.toMap(
                        domain -> domain,
                        domain -> failureCounts.get(domain).get()
                ));
    }

    /**
     * 更新域名列表并清空所有失败计数。
     */
    public synchronized void updateDomains(List<String> newDomains) {
        domains.clear();
        failureCounts.clear();
        mergeDomains(newDomains);
    }

    public CopyOnWriteArrayList<String> getDomains() {
        return domains;
    }

    /**
     * 按 OkHttp 的主机名规则匹配候选域名，包括大小写和国际化域名。
     *
     * @param domain 目标主机名
     * @return 当前候选列表中匹配的原始域名
     * @throws IllegalArgumentException 主机名无效或未列入候选域
     */
    public String requireCandidateDomain(String domain) {
        String host = canonicalHost(domain);
        for (String candidate : domains) {
            if (canonicalHost(candidate).equals(host)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Domain is not in the current domain list: " + domain);
    }

    public boolean isInitialized() {
        return initializationState == InitializationState.READY;
    }

    /**
     * 设置初始化状态。初始化完成时释放阻塞的 getBestDomain() 调用。
     */
    public synchronized void setInitialized(boolean initialized) {
        if (initialized) {
            if (initializationState == InitializationState.INITIALIZING) {
                initializationState = InitializationState.READY;
                initializationFuture.complete(null);
            }
        } else {
            if (initializationState != InitializationState.INITIALIZING) {
                initializationState = InitializationState.INITIALIZING;
                initializationFuture = new CompletableFuture<>();
            }
        }
    }

    /**
     * 标记初始化失败，并唤醒所有等待域名初始化的调用。
     */
    public synchronized void failInitialization(JmClientInitializationException exception) {
        if (initializationState != InitializationState.INITIALIZING) {
            return;
        }
        initializationState = InitializationState.FAILED;
        initializationFuture.completeExceptionally(exception);
    }

    /**
     * 标记域名管理器已关闭，并使后续等待立即失败。
     */
    public synchronized void closeInitialization() {
        JmClientInitializationException exception =
                new JmClientInitializationException("Client has been closed.");
        initializationState = InitializationState.CLOSED;
        if (initializationFuture.isDone()) {
            initializationFuture = CompletableFuture.failedFuture(exception);
        } else {
            initializationFuture.completeExceptionally(exception);
        }
    }

    /**
     * 允许当前线程在具体客户端初始化期间使用已探活的域名。
     * 其他线程仍需等待完整初始化结果。
     */
    public void enterInitializationContext() {
        initializationContext.set(true);
    }

    /**
     * 清除当前线程的客户端初始化上下文。
     */
    public void exitInitializationContext() {
        initializationContext.remove();
    }

    // == 探活相关 ==

    /**
     * 并行探测所有域名的可达性。
     * <p>
     * 对每个域名调用 {@link DomainProbe#isReachable(String)}。
     * 可达的域名计数归零，不可达的域名计数设为 {@link #DEAD_MARK}。
     * <p>
     * 如果所有域名都不可达（全死），则将所有计数重置为 0，
     * 回退到未探活状态，让后续实际请求自行判断。
     *
     * @param probe 探活实现（由调用方注入，如 HTTP HEAD 请求）
     */
    public void probeAllDomains(DomainProbe probe) {
        this.allDeadFallback = false;
        if (domains.isEmpty()) {
            logger.warn("域名列表为空，跳过探活");
            return;
        }

        logger.info("开始并行探活 {} 个域名...", domains.size());
        long startTime = System.currentTimeMillis();

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String domain : domains) {
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                try {
                    boolean reachable = probe.isReachable(domain);
                    AtomicInteger count = failureCounts.get(domain);
                    if (count != null) {
                        if (reachable) {
                            count.set(0);
                            logger.debug("域名 {} 探活成功", domain);
                        } else {
                            count.set(DEAD_MARK);
                            logger.warn("域名 {} 探活失败，标记为不可达", domain);
                        }
                    }
                } catch (Exception e) {
                    AtomicInteger count = failureCounts.get(domain);
                    if (count != null) {
                        count.set(DEAD_MARK);
                    }
                    logger.warn("域名 {} 探活异常: {}", domain, e.getMessage());
                }
            });
            futures.add(future);
        }

        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        } catch (CompletionException e) {
            logger.warn("探活过程中出现异常，部分域名可能未完成探测", e);
        }

        // 全死降级检查
        boolean allDead = domains.stream()
                .allMatch(d -> failureCounts.get(d).get() >= DEAD_MARK);
        if (allDead) {
            this.allDeadFallback = true;
            logger.warn("所有域名探活失败，回退到未探活状态（重置所有计数为 0）");
            domains.forEach(d -> failureCounts.get(d).set(0));
        }

        long elapsed = System.currentTimeMillis() - startTime;
        long aliveCount = domains.stream()
                .filter(d -> failureCounts.get(d).get() < DEAD_MARK)
                .count();
        logger.info("探活完成 (耗时 {}ms): {}/{} 个域名可达", elapsed, aliveCount, domains.size());
    }

    /**
     * 启动后台定期复探任务。
     * <p>
     * 每隔指定时间，对所有标记为 DEAD_MARK 的域名重新探活。
     * 如果某域名恢复可达，则将其失败计数归零，使其自动回到可用池。
     *
     * @param probe      探活实现
     * @param intervalMs 复探间隔（毫秒），0 表示不启动后台复探
     * @throws IllegalArgumentException 间隔为负数时抛出
     */
    public synchronized void startPeriodicProbe(DomainProbe probe, long intervalMs) {
        if (intervalMs < 0) {
            throw new IllegalArgumentException("Domain probe interval must be non-negative.");
        }
        if (initializationState == InitializationState.FAILED || initializationState == InitializationState.CLOSED) {
            return;
        }
        if (intervalMs == 0 || probeScheduler != null) {
            return;
        }
        probeScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "domain-probe-scheduler");
            t.setDaemon(true);
            return t;
        });

        probeScheduler.scheduleWithFixedDelay(() -> {
            try {
                List<String> deadDomains = domains.stream()
                        .filter(d -> failureCounts.get(d).get() >= DEAD_MARK)
                        .collect(Collectors.toList());

                if (deadDomains.isEmpty()) {
                    return;
                }

                logger.debug("后台复探 {} 个死域名...", deadDomains.size());
                for (String domain : deadDomains) {
                    try {
                        if (probe.isReachable(domain)) {
                            failureCounts.get(domain).set(0);
                            logger.info("域名 {} 已恢复，重新加入可用池", domain);
                        }
                    } catch (Exception e) {
                        logger.debug("后台复探域名 {} 异常: {}", domain, e.getMessage());
                    }
                }
            } catch (Exception e) {
                logger.warn("后台复探任务异常", e);
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);

        logger.info("后台域名复探已启动，间隔 {}ms", intervalMs);
    }

    /**
     * 关闭后台复探定时器。
     */
    public synchronized void shutdown() {
        if (probeScheduler != null && !probeScheduler.isShutdown()) {
            probeScheduler.shutdown();
            logger.info("后台域名复探已关闭");
        }
        probeScheduler = null;
    }

    public boolean isAllDeadFallback() {
        return allDeadFallback;
    }

    // == 内部方法 ==

    private void blockUntilInitialized() {
        CompletableFuture<Void> future = initializationFuture;
        if (initializationState == InitializationState.READY) {
            return;
        }
        try {
            future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JmClientInitializationException(
                    "Wait for client initialization was interrupted.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof JmClientInitializationException initializationException) {
                throw initializationException;
            }
            throw new JmClientInitializationException("Failed while waiting for client initialization.", cause);
        } catch (CancellationException e) {
            throw new JmClientInitializationException("Client initialization was cancelled.", e);
        }
    }
}
