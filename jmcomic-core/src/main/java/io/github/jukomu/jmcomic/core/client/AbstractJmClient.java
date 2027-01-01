package io.github.jukomu.jmcomic.core.client;

import io.github.jukomu.jmcomic.api.client.JmClient;
import io.github.jukomu.jmcomic.api.client.JmDownloadClient;
import io.github.jukomu.jmcomic.api.download.DownloadProgress;
import io.github.jukomu.jmcomic.api.download.DownloadRequest;
import io.github.jukomu.jmcomic.api.download.DownloadResult;
import io.github.jukomu.jmcomic.api.download.enums.TaskState;
import io.github.jukomu.jmcomic.api.download.enums.TaskType;
import io.github.jukomu.jmcomic.api.download.task.BaseDownloadTask;
import io.github.jukomu.jmcomic.api.enums.ClientType;
import io.github.jukomu.jmcomic.api.exception.JmClientInitializationException;
import io.github.jukomu.jmcomic.api.exception.NetworkException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.api.strategy.IAlbumPathGenerator;
import io.github.jukomu.jmcomic.api.strategy.IDownloadPathGenerator;
import io.github.jukomu.jmcomic.api.strategy.IPhotoPathGenerator;
import io.github.jukomu.jmcomic.core.cache.CacheKey;
import io.github.jukomu.jmcomic.core.cache.CachePool;
import io.github.jukomu.jmcomic.core.config.JmConfiguration;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.crypto.JmImageTool;
import io.github.jukomu.jmcomic.core.download.DownloadManager;
import io.github.jukomu.jmcomic.core.download.task.AlbumDownloadTask;
import io.github.jukomu.jmcomic.core.download.task.ImageDownloadTask;
import io.github.jukomu.jmcomic.core.download.task.PhotoDownloadTask;
import io.github.jukomu.jmcomic.core.net.interceptor.RetryAndDomainRedirectInterceptor;
import io.github.jukomu.jmcomic.core.net.model.JmResponse;
import io.github.jukomu.jmcomic.core.net.provider.DomainProbe;
import io.github.jukomu.jmcomic.core.net.provider.JmDomainManager;
import io.github.jukomu.jmcomic.core.strategy.impl.DefaultAlbumPathGenerator;
import io.github.jukomu.jmcomic.core.strategy.impl.DefaultPhotoPathGenerator;
import io.github.jukomu.jmcomic.core.util.FileUtils;
import okhttp3.*;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import java.io.IOException;
import java.net.*;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * @author JUKOMU
 * @Description: JmClient 接口的抽象基类。
 * <p>
 * 封装了线程池、域名管理、图片下载、本子并行下载等通用逻辑。
 * 子类只需要实现 initialize() 和 updateDomains() 以及具体的数据获取方法。
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public abstract class AbstractJmClient implements JmClient, JmDownloadClient {

    private enum InitializationState {
        INITIALIZING,
        READY,
        FAILED,
        CLOSED
    }

    private final Logger logger = LoggerFactory.getLogger(AbstractJmClient.class);
    protected final JmConfiguration config;
    protected volatile OkHttpClient httpClient;
    private final ExecutorService internalExecutor;
    private final boolean isExternalExecutor;
    protected volatile String loggedInUserName;
    private CookieManager cookieManager;
    protected final JmDomainManager domainManager;
    protected final CachePool<CacheKey, Object> cachePool;
    private final DownloadManager downloadManager;
    protected volatile String loginHost = JmConstants.PLACEHOLDER_HOST;
    protected SecretKey memorySafeKey;
    // 存储加密后的密码
    protected byte[] encryptedPassword;
    protected volatile String cachedUserName;
    protected volatile boolean autoLoginRefreshAllowed;
    private volatile String selectedDomain;
    private final Object initializationLock = new Object();
    private final CompletableFuture<Void> initializationFuture = new CompletableFuture<>();
    private final AtomicBoolean resourcesClosed = new AtomicBoolean(false);
    private volatile InitializationState initializationState = InitializationState.INITIALIZING;
    private boolean initializationStarted;
    private volatile Future<?> initializationTask;
    private volatile Thread initializationThread;

    protected AbstractJmClient(JmConfiguration config, OkHttpClient httpClient, CookieManager cookieManager, JmDomainManager domainManager) {
        this.config = Objects.requireNonNull(config);
        this.httpClient = Objects.requireNonNull(httpClient);
        this.cookieManager = Objects.requireNonNull(cookieManager);
        this.domainManager = Objects.requireNonNull(domainManager);

        /*
         * 线程池优先用用户自定义的，没有就按下载线程池大小配置创建，
         * 未配置时默认取 CPU 核心数。
         */
        if (config.getExecutor() != null) {
            this.internalExecutor = config.getExecutor();
            this.isExternalExecutor = true;
        } else {
            int poolSize = (config.getDownloadThreadPoolSize() > 0)
                    ? config.getDownloadThreadPoolSize()
                    : Runtime.getRuntime().availableProcessors();
            this.internalExecutor = Executors.newFixedThreadPool(poolSize);
            this.isExternalExecutor = false;
        }
        // 根据配置决定 CachePool
        this.cachePool = config.getCachePool();
        // 初始化 DownloadManager
        this.downloadManager = new DownloadManager(Executors.newFixedThreadPool((config.getDownloadThreadPoolSize() > 0) ? config.getDownloadThreadPoolSize() : Runtime.getRuntime().availableProcessors()), config.getCloseTimeoutMs());
        // 生成一个 128位的 AES 随机密钥
        try {
            KeyGenerator keyGen = KeyGenerator.getInstance("AES");
            keyGen.init(128);
            this.memorySafeKey = keyGen.generateKey();
        } catch (Exception e) {
            logger.error("Failed to init memory safe key", e);
        }

        this.initializationFuture.whenComplete((ignored, error) -> {
            if (this.initializationFuture.isCancelled()) {
                close();
            }
        });
    }

    /**
     * 客户端初始化方法
     */
    protected abstract void initialize();

    /**
     * 更新域名列表
     */
    protected abstract void updateDomains();

    /**
     * 启动客户端初始化。
     * 并发或重复调用始终返回同一个 Future，初始化流程只执行一次。
     *
     * @return 客户端初始化结果
     */
    public final CompletableFuture<Void> initializeAsync() {
        Throwable submissionFailure = null;
        synchronized (initializationLock) {
            if (initializationState != InitializationState.INITIALIZING || initializationStarted) {
                return initializationFuture;
            }
            initializationStarted = true;
            try {
                initializationTask = internalExecutor.submit(this::runInitialization);
            } catch (Throwable error) {
                submissionFailure = error;
            }
        }
        if (submissionFailure != null) {
            failInitialization(submissionFailure);
        }
        return initializationFuture;
    }

    private void runInitialization() {
        initializationThread = Thread.currentThread();
        try {
            ensureInitializationActive();
            updateDomains();
            ensureInitializationActive();

            DomainProbe probe = createDomainProbe();
            domainManager.probeAllDomains(probe);
            ensureInitializationActive();

            domainManager.enterInitializationContext();
            try {
                initialize();
            } finally {
                domainManager.exitInitializationContext();
            }
            ensureInitializationActive();

            domainManager.startPeriodicProbe(probe, config.getDomainProbeIntervalMs());
            synchronized (initializationLock) {
                if (initializationState != InitializationState.INITIALIZING) {
                    domainManager.shutdown();
                    return;
                }
                domainManager.setInitialized(true);
                initializationState = InitializationState.READY;
            }
            initializationFuture.complete(null);
        } catch (Throwable error) {
            failInitialization(error);
        } finally {
            initializationThread = null;
        }
    }

    /**
     * 在初始化阶段切换线路或应用结果前，检查客户端是否已关闭或任务是否已中断。
     */
    protected final void ensureInitializationActive() {
        if (initializationState != InitializationState.INITIALIZING || isClientClosing()) {
            throw new CancellationException("Client initialization is no longer active.");
        }
    }

    /**
     * 线路发现也可在初始化完成后调用，关闭或取消后应停止访问后续清单。
     */
    protected final boolean isClientClosing() {
        return initializationState == InitializationState.CLOSED || resourcesClosed.get()
                || initializationFuture.isCancelled() || Thread.currentThread().isInterrupted();
    }

    private void failInitialization(Throwable cause) {
        JmClientInitializationException exception = cause instanceof JmClientInitializationException
                ? (JmClientInitializationException) cause
                : new JmClientInitializationException("Failed to initialize JMComic client.", cause);

        synchronized (initializationLock) {
            if (initializationState != InitializationState.INITIALIZING) {
                return;
            }
            initializationState = InitializationState.FAILED;
        }

        logger.error("客户端初始化失败", exception);
        domainManager.failInitialization(exception);
        try {
            cleanupOwnedResources(false);
        } finally {
            initializationFuture.completeExceptionally(exception);
        }
    }

    /**
     * 获取域名状态
     * key -> 域名
     * value -> 失败计数，0 表示正常，-1 表示不可达
     */
    public Map<String, Integer> getDomainStates() {
        Map<String, Integer> domainStates = new HashMap<>(this.domainManager.getDomainStates());
        boolean allDeadFallback = this.domainManager.isAllDeadFallback();
        if (allDeadFallback) {
            domainStates.replaceAll((domain, count) -> -1);
        }
        return Map.copyOf(domainStates);
    }

    /**
     * 手动选择请求域名。从自动模式切入或更换手动域名时，清理当前活动会话。
     *
     * @param domain 当前候选列表中的域名
     * @throws IllegalArgumentException 域名不在当前候选列表中
     * @throws NullPointerException     域名为 {@code null}
     */
    public synchronized void useDomain(String domain) {
        String candidate = domainManager.requireCandidateDomain(domain);
        if (candidate.equals(this.selectedDomain)) {
            return;
        }
        this.selectedDomain = candidate;
        clearActiveSession();
    }

    /**
     * 当前是否使用调用方手动指定的域名。
     */
    protected final boolean isManualDomain() {
        return selectedDomain != null;
    }

    /**
     * 启用自动选域。从手动模式切回时清理当前活动会话。
     */
    public synchronized void useAutoDomain() {
        if (this.selectedDomain == null) {
            return;
        }
        this.selectedDomain = null;
        clearActiveSession();
    }

    public String getUsedDomain() {
        String selected = this.selectedDomain;
        if (selected != null) {
            return selected;
        }
        String current = this.loginHost;
        return JmConstants.PLACEHOLDER_HOST.equals(current) ? null : current;
    }

    public void recoverNetwork() {
        httpClient.connectionPool().evictAll();
    }

    /**
     * 重新探测所有域名的可达性。
     * 适用场景：网络环境切换后主动刷新域名状态。
     */
    public void reprobeDomains() {
        DomainProbe probe = createDomainProbe();
        this.domainManager.probeAllDomains(probe);
    }

    /**
     * 获取域名请求延迟
     * key -> 域名
     * value -> 延迟(ms)，-1 表示请求超时
     */
    public Map<String, Integer> getDomainLatency() {
        OkHttpClient client = createProbeClient();
        Map<String, Integer> result = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        CopyOnWriteArrayList<String> domains = this.domainManager.getDomains();
        for (String domain : domains) {
            HttpUrl url = new HttpUrl.Builder()
                    .scheme("https")
                    .host(domain)
                    .build();
            Request request = new Request.Builder()
                    .url(url)
                    .head()
                    .build();
            futures.add(CompletableFuture.runAsync(() -> {
                long start = System.nanoTime();
                try (Response ignored = client.newCall(request).execute()) {
                    result.put(domain, (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                } catch (IOException e) {
                    result.put(domain, -1);
                }
            }));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        return result;
    }

    /**
     * 图片、探活及通用 HTTP 请求使用的客户端，移动端可在这里隔离登录会话。
     */
    protected OkHttpClient auxiliaryClient() {
        return httpClient;
    }

    @Override
    public byte[] fetchImageBytes(JmImage image) {
        byte[] content = requestImage(HttpUrl.get(image.getDownloadUrl()));
        return JmImageTool.decryptImage(content, image);
    }

    /**
     * 按图片下载超时读取响应体，保留原始图片数据。
     */
    private byte[] requestImage(HttpUrl url) {
        Request request = new Request.Builder()
                .url(url)
                .get()
                .build();

        /*
         * 图片下载用独立的读超时，避免大图因为全局超时太短下不来。
         */
        OkHttpClient imageClient = auxiliaryClient();
        if (!config.getImageTimeout().equals(config.getTimeout())) {
            imageClient = imageClient.newBuilder()
                    .readTimeout(config.getImageTimeout())
                    .build();
        }

        try (Response response = imageClient.newCall(request).execute()) {
            JmResponse jmResponse = new JmResponse(response);
            jmResponse.requireSuccess();
            return jmResponse.getContent();
        } catch (ResponseException e) {
            throw new ResponseException("Failed to fetch image: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new NetworkException("Failed to fetch image due to I/O error", e);
        }
    }

    /**
     * 根据本子id生成封面url
     *
     * @param albumId 本子id
     * @param size    尺寸后缀，详情页无，搜索页为 “_3x4”
     * @return 封面url
     */
    public String getAlbumCoverUrl(String albumId, String size) {
        String imageDomain = this.domainManager.getBestDomain();
        return getAlbumCoverUrl(albumId, imageDomain, size);
    }

    /**
     * 根据本子id生成封面url
     *
     * @param albumId     本子id
     * @param imageDomain 图片cdn域名
     * @param size        尺寸后缀，详情页无，搜索页为 “_3x4”
     * @return 封面url
     */
    public String getAlbumCoverUrl(String albumId, String imageDomain, String size) {
        String path = "/media/albums/" + albumId + size + ".jpg";
        if (imageDomain.startsWith(JmConstants.PROTOCOL_HTTPS)) {
            return imageDomain + path;
        }
        return JmConstants.PROTOCOL_HTTPS + imageDomain + path;
    }

    /**
     * 获取客户端的类型
     *
     * @return 客户端的类型
     */
    public ClientType getClientType() {
        return config.getClientType();
    }

    // == 会话管理层 (公共实现) ==

    /**
     * 将请求使用的 CookieJar 和本地管理 Cookie 的容器一起切换到新的会话。
     */
    protected final synchronized void replaceCookieManager(CookieManager next) {
        OkHttpClient client = httpClient.newBuilder().cookieJar(new JavaNetCookieJar(next)).build();
        cookieManager = next;
        httpClient = client;
    }

    /**
     * 复制当前会话的 Cookie，供独立请求使用。Java 网络容器中的 Cookie 保留原始作用域和到期时间。
     *
     * @param url 本次请求的地址，自定义 CookieJar 按此地址提供 Cookie
     * @return 可独立读写的 Cookie 容器
     */
    protected final synchronized CookieManager copyCookies(HttpUrl url) {
        CookieManager copy = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        CookieJar original = httpClient.cookieJar();
        if (original instanceof JavaNetCookieJar) {
            CookieStore source = cookieManager.getCookieStore();
            CookieStore target = copy.getCookieStore();
            // CookieStore 允许只按 Domain 保存，不关联任何 URI。
            for (HttpCookie cookie : source.getCookies().toArray(HttpCookie[]::new)) {
                target.add(null, (HttpCookie) cookie.clone());
            }
            for (URI origin : source.getURIs()) {
                // JDK 以 HTTP URI 索引主机，使用 HTTPS 查询才能一并复制 Secure Cookie。
                URI secure = new HttpUrl.Builder().scheme("https").host(origin.getHost()).build().uri();
                for (HttpCookie cookie : source.get(secure)) {
                    target.add(origin, (HttpCookie) cookie.clone());
                }
            }
        } else {
            new JavaNetCookieJar(copy).saveFromResponse(url, original.loadForRequest(url));
        }
        return copy;
    }

    /**
     * 判断当前容器中是否有适用于指定主机的 Cookie，包括仅适用于特定路径的 Cookie。
     */
    protected final synchronized boolean hasCookiesForHost(HttpUrl url) {
        return !cookieManager.getCookieStore().get(url.uri()).isEmpty();
    }

    /**
     * 读取当前请求域名根路径适用的 Cookie。
     *
     * @return CookieJar 为该地址选出的 Cookie 列表
     */
    public synchronized List<Cookie> getCookies() {
        CookieJar cookieJar = httpClient.cookieJar();
        HttpUrl dummyUrl = newHttpUrlBuilder().build();
        return cookieJar.loadForRequest(dummyUrl);
    }

    public synchronized void setCookies(List<Cookie> cookies) {
        // 清除所有 cookies
        this.cookieManager.getCookieStore().removeAll();

        /*
         * 按域名分批加载新 Cookies：先提取域名去重，再按域名批量写入 CookieJar。
         */
        if (cookies != null && !cookies.isEmpty()) {
            CookieJar cookieJar = httpClient.cookieJar();
            cookies.stream()
                    .map(Cookie::domain)
                    .distinct()
                    .forEach(domain -> {
                        HttpUrl urlForDomain = new HttpUrl.Builder().scheme("https").host(domain).build();
                        List<Cookie> cookiesForDomain = cookies.stream()
                                .filter(c -> c.domain().equals(domain))
                                .collect(Collectors.toList());
                        cookieJar.saveFromResponse(urlForDomain, cookiesForDomain);
                    });
        }
    }

    /**
     * 清理当前域名作用域内的活动会话。缓存凭据由 API 客户端自行保留。
     */
    protected void clearActiveSession() {
        this.loginHost = JmConstants.PLACEHOLDER_HOST;
        this.loggedInUserName = null;
        this.autoLoginRefreshAllowed = false;
        this.cookieManager.getCookieStore().removeAll();
    }

    /**
     * 清理活动会话及缓存凭据。
     */
    protected void clearAllSession() {
        clearActiveSession();
        this.cachedUserName = null;
        this.encryptedPassword = null;
        this.cachePool.clear();
    }

    // == 便利操作层实现 ==

    @Override
    public void downloadImage(JmImage image) throws IOException {
        downloadImage(image, Path.of(FileUtils.sanitizeFilename(image.filename())));
    }


    @Override
    public void downloadImage(String imageUrl, Path path) throws IOException {
        HttpUrl url = HttpUrl.get(imageUrl);
        String filename = url.pathSegments().get(url.pathSize() - 1);
        saveImage(filename, path, () -> requestImage(url), JmImageTool::requireImageData);
    }

    @Override
    public void downloadImage(JmImage image, Path path) throws IOException {
        saveImage(image, path);
    }

    private long saveImage(JmImage image, Path path) throws IOException {
        return saveImage(image.getFilename(), path, () -> requestImage(HttpUrl.get(image.getDownloadUrl())),
                data -> JmImageTool.decryptImage(data, image));
    }

    /**
     * 确定目标文件后再请求图片，已有的非空文件直接跳过，零字节文件重新下载。
     *
     * @return 本次成功保存的图片在重组前的字节数，跳过时为 0
     */
    private long saveImage(String filename, Path path, Supplier<byte[]> fetch,
                           Function<byte[], byte[]> process) throws IOException {
        if (Files.isDirectory(path)) {
            if (StringUtils.isBlank(filename)) {
                throw new IllegalArgumentException("An image filename is required when saving to a directory.");
            }
            path = path.resolve(FileUtils.sanitizeFilename(filename));
        }
        // 对路径的最后一级（文件名）统一净化，防止非法字符写入文件系统
        Path parent = path.getParent();
        String safeFilename = FileUtils.sanitizeFilename(path.getFileName().toString());
        path = parent != null ? parent.resolve(safeFilename) : Path.of(safeFilename);

        if (Files.isRegularFile(path) && Files.size(path) > 0) {
            logger.info("图片 {} 已存在，跳过下载", safeFilename);
            // 尝试清理可能残留的 .tmp 文件（如上次下载在 move 前中断）
            Path staleTmp = path.resolveSibling(path.getFileName() + ".tmp");
            if (Files.exists(staleTmp)) {
                try {
                    Files.delete(staleTmp);
                } catch (IOException ignored) {
                    // 删不掉就算了
                }
            }
            return 0;
        }
        logger.info("开始下载图片: {}", safeFilename);
        byte[] content = fetch.get();
        byte[] imageBytes = process.apply(content);
        // 确保路径存在
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        /*
         * 先写到 .tmp 再原子重命名，防止下载中断留下残文件。
         * 跨文件系统不支持原子移动时降级为 REPLACE_EXISTING。
         */
        Path tmpPath = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(tmpPath, imageBytes);
        try {
            Files.move(tmpPath, path, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmpPath, path, StandardCopyOption.REPLACE_EXISTING);
        }
        logger.info("图片 {} 下载完成", safeFilename);
        return content.length;
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo) {
        return downloadPhoto(photo, new DefaultPhotoPathGenerator());
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo, IPhotoPathGenerator pathGenerator) {
        JmAlbum album = getAlbum(photo.getAlbumId());
        // 拼接完整路径
        Path pathAlbum = new DefaultAlbumPathGenerator().generatePath(album);
        Path pathPhoto = pathGenerator.generatePath(photo);
        return downloadPhoto(photo, pathAlbum.resolve(pathPhoto));
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo, Path path) {
        return downloadPhoto(photo, path, this.internalExecutor);
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo, IPhotoPathGenerator pathGenerator, ExecutorService executor) {
        JmAlbum album = getAlbum(photo.getAlbumId());
        // 拼接完整路径
        Path pathAlbum = new DefaultAlbumPathGenerator().generatePath(album);
        Path pathPhoto = pathGenerator.generatePath(photo);
        return downloadPhoto(photo, pathAlbum.resolve(pathPhoto), executor);
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo, Path path, ExecutorService executor) {
        return downloadPhotoInternal(photo, path, executor, null);
    }

    /**
     * 章节图片并行下载的内部实现，支持进度回调。
     *
     * @param photo    章节对象
     * @param path     下载目录
     * @param executor 线程池
     * @param callback 进度回调，可为 null
     */
    private DownloadResult downloadPhotoInternal(JmPhoto photo, Path path, ExecutorService executor,
                                                 Consumer<DownloadProgress> callback) {
        Objects.requireNonNull(path, "Photo path generator returned null for photo " + photo.id());
        DownloadBatch batch = new DownloadBatch(null, executor, callback);
        batch.submit(photo, image -> path.resolve(FileUtils.sanitizeFilename(image.filename())));
        return batch.awaitResult();
    }

    @Override
    public DownloadResult downloadPhoto(JmPhoto photo, IDownloadPathGenerator pathGenerator, ExecutorService executor) {
        JmAlbum cachedAlbum = getCachedJmAlbum(photo.getAlbumId());
        DownloadBatch batch = new DownloadBatch(null, executor, null);
        batch.submit(photo, image -> pathGenerator.generatePath(cachedAlbum, photo, image));
        return batch.awaitResult();
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album) {
        return downloadAlbum(album, new DefaultAlbumPathGenerator());
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album, IAlbumPathGenerator pathGenerator) {
        return downloadAlbum(album, pathGenerator, this.internalExecutor);
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album, Path path) {
        return downloadAlbum(album, path, this.internalExecutor);
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album, IAlbumPathGenerator pathGenerator, ExecutorService executor) {
        return downloadAlbum(album, pathGenerator.generatePath(album), executor);
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album, Path path, ExecutorService executor) {
        return downloadAlbumInternal(album, path, executor, null);
    }

    /**
     * 并发获取章节详情，按完成顺序提交图片，不在下载线程池内阻塞等待子任务。
     */
    private DownloadResult downloadAlbumInternal(JmAlbum album, Path path, ExecutorService executor,
                                                 Consumer<DownloadProgress> callback) {
        Objects.requireNonNull(path, "Album path generator returned null for album: " + album.id());
        DownloadBatch batch = new DownloadBatch(album, executor, callback);
        forEachPhoto(album, executor, photo -> {
            Path directory = photo.isSingleAlbum() ? path : path.resolve(new DefaultPhotoPathGenerator().generatePath(photo));
            batch.submit(photo, image -> directory.resolve(FileUtils.sanitizeFilename(image.filename())));
        }, batch::photoFailed);
        return batch.awaitResult();
    }

    @Override
    public DownloadResult downloadAlbum(JmAlbum album, IDownloadPathGenerator pathGenerator, ExecutorService executor) {
        DownloadBatch batch = new DownloadBatch(album, executor, null);
        forEachPhoto(album, executor, photo ->
                batch.submit(photo, image -> pathGenerator.generatePath(album, photo, image)), batch::photoFailed);
        return batch.awaitResult();
    }

    /**
     * 普通、链式和任务下载共用章节获取逻辑。中断时保留已经提交的图片，
     * 对尚未交付的章节逐一记录中断原因，避免把不完整的目录报告为全部成功。
     */
    private void forEachPhoto(JmAlbum album, ExecutorService executor, Consumer<JmPhoto> onPhoto,
                              BiConsumer<JmPhotoMeta, Exception> onFailure) {
        ExecutorCompletionService<JmPhoto> service = new ExecutorCompletionService<>(executor);
        Map<Future<JmPhoto>, JmPhotoMeta> pending = new LinkedHashMap<>();
        for (JmPhotoMeta meta : album.photoMetas()) {
            pending.put(service.submit(() -> getPhoto(meta.id())), meta);
        }

        try {
            while (!pending.isEmpty()) {
                Future<JmPhoto> future = service.take();
                JmPhotoMeta meta = pending.get(future);
                JmPhoto photo;
                try {
                    photo = future.get();
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof Error error) {
                        throw error;
                    }
                    Exception cause = e.getCause() instanceof Exception ex ? ex : e;
                    logger.warn("获取章节详情失败，章节 ID: {}", meta.id(), cause);
                    onFailure.accept(meta, cause);
                    pending.remove(future);
                    continue;
                }
                pending.remove(future);
                onPhoto.accept(photo);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pending.forEach((future, meta) -> {
                future.cancel(true);
                onFailure.accept(meta, e);
            });
        }
    }

    /**
     * 一次批量下载的结果和进度。图片并行下载，进度按处理完成的顺序串行发布。
     */
    private final class DownloadBatch {
        private final JmAlbum album;
        private final ExecutorService executor;
        private final Consumer<DownloadProgress> callback;
        private final List<CompletableFuture<Path>> futures = new ArrayList<>();
        private final Map<JmImage, Exception> failedImages = new ConcurrentHashMap<>();
        private final Map<JmPhotoMeta, Exception> failedPhotos = new LinkedHashMap<>();
        private int totalImages;
        private int completedImages;
        private int failedImageCount;
        private int completedPhotos;
        private int failedPhotoCount;
        private long downloadedBytes;

        private DownloadBatch(JmAlbum album, ExecutorService executor, Consumer<DownloadProgress> callback) {
            this.album = album;
            this.executor = executor;
            this.callback = callback;
        }

        private synchronized void photoFailed(JmPhotoMeta meta, Exception cause) {
            failedPhotos.put(meta, cause);
            failedPhotoCount++;
            publish(meta.id(), meta.title(), album.id(), album.title());
        }

        private void submit(JmPhoto photo, Function<JmImage, Path> destination) {
            String albumId = album == null ? photo.albumId() : album.id();
            String albumTitle = album == null ? resolveAlbumTitle(albumId) : album.title();
            int count = photo.images().size();
            synchronized (this) {
                totalImages += count;
                if (count == 0 && album != null) {
                    // 详情已取得但无需下载图片，仍要结算该章节。
                    completedPhotos++;
                    publish(photo.id(), photo.title(), albumId, albumTitle);
                }
            }

            PhotoProgress progress = new PhotoProgress();
            for (JmImage image : photo.images()) {
                futures.add(CompletableFuture.supplyAsync(() -> {
                    Path file;
                    long bytes;
                    try {
                        file = destination.apply(image);
                        bytes = saveImage(image, file);
                    } catch (IOException | RuntimeException e) {
                        failedImages.put(image, e);
                        file = null;
                        bytes = 0;
                    }

                    if (callback != null) {
                        imageFinished(photo, albumTitle, progress, file != null, bytes);
                    }
                    return file;
                }, executor));
            }
        }

        /**
         * 章节只在最后一张图片结束时结算一次，部分成功及跳过均计入已完成。
         */
        private synchronized void imageFinished(JmPhoto photo, String albumTitle, PhotoProgress progress,
                                                boolean success, long bytes) {
            if (success) {
                completedImages++;
                downloadedBytes += bytes;
                progress.hasSuccess = true;
            } else {
                failedImageCount++;
            }
            if (++progress.finished == photo.images().size() && album != null) {
                if (progress.hasSuccess) {
                    completedPhotos++;
                } else {
                    failedPhotoCount++;
                }
            }
            publish(photo.id(), photo.title(), album == null ? photo.albumId() : album.id(), albumTitle);
        }

        /**
         * 在同一批次的进度锁内生成完整快照，回调异常不改变已经确定的下载结果。
         */
        private void publish(String photoId, String photoTitle, String albumId, String albumTitle) {
            if (callback == null) {
                return;
            }
            DownloadProgress snapshot = new DownloadProgress(albumId, albumTitle, photoId, photoTitle,
                    completedImages, failedImageCount, totalImages, completedPhotos,
                    failedPhotoCount, album == null ? 0 : album.photoMetas().size(),
                    album != null, downloadedBytes, String.valueOf(System.currentTimeMillis()));
            try {
                callback.accept(snapshot);
            } catch (RuntimeException e) {
                logger.warn("下载进度回调失败，章节 ID: {}", photoId, e);
            }
        }

        private DownloadResult awaitResult() {
            List<Path> files = futures.stream().map(CompletableFuture::join)
                    .filter(Objects::nonNull).collect(Collectors.toList());
            logger.info("下载完成，成功图片 {} 张，失败图片 {} 张，详情获取失败 {} 章",
                    files.size(), failedImages.size(), failedPhotos.size());
            return new DownloadResult(files, failedImages, failedPhotos);
        }
    }

    /**
     * 同一章节的所有图片共用，读写由所属下载批次同步。
     */
    private static final class PhotoProgress {
        private int finished;
        private boolean hasSuccess;
    }

    // == DownloadRequest 入口 ==

    @Override
    public DownloadRequest download(JmAlbum album) {
        return new DownloadRequest(album, req -> {
            Path resolvedPath = req.getPath() != null
                    ? req.getPath()
                    : new DefaultAlbumPathGenerator().generatePath(album);
            ExecutorService exec = req.getExecutorService() != null
                    ? req.getExecutorService()
                    : this.internalExecutor;
            return downloadAlbumInternal(album, resolvedPath, exec, req.getProgressCallback());
        });
    }

    @Override
    public DownloadRequest download(JmPhoto photo) {
        return new DownloadRequest(photo, req -> {
            Path photoPath = req.getPath();
            if (photoPath == null) {
                // 只有默认目录需要本子的作者和标题。
                JmAlbum parentAlbum = getAlbum(photo.getAlbumId());
                Path albumPath = new DefaultAlbumPathGenerator().generatePath(parentAlbum);
                photoPath = albumPath.resolve(new DefaultPhotoPathGenerator().generatePath(photo));
            }
            ExecutorService exec = req.getExecutorService() != null
                    ? req.getExecutorService()
                    : this.internalExecutor;
            return downloadPhotoInternal(photo, photoPath, exec, req.getProgressCallback());
        });
    }

    @Override
    public BaseDownloadTask createDownloadTask(JmAlbum album, Path path) {
        AlbumDownloadTask albumDownloadTask = new AlbumDownloadTask(album, downloadManager);
        Path albumPath = path.resolve(album.getId());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<BaseDownloadTask> childTasks = new ArrayList<>();
            forEachPhoto(album, executor, photo -> {
                BaseDownloadTask task = createDownloadTask(photo, albumPath);
                task.setParentTask(albumDownloadTask);
                task.addObserver(albumDownloadTask);
                childTasks.add(task);
            }, (meta, cause) -> {
                // 详情获取失败也保留原章节信息和异常，不创建图片子任务。
                JmPhoto photo = new JmPhoto(meta.id(), meta.title(), album.id(), "", meta.sortOrder(),
                        "", List.of(), List.of(), album.photoMetas().size() == 1);
                PhotoDownloadTask task = new PhotoDownloadTask(photo, downloadManager);
                task.setType(TaskType.PHOTO);
                task.addFailedPhoto(meta, cause);
                task.transitState(TaskState.PENDING, TaskState.FAILED);
                task.recordEndTimestamp();
                task.setParentTask(albumDownloadTask);
                task.addObserver(albumDownloadTask);
                childTasks.add(task);
            });
            albumDownloadTask.setChildTasks(childTasks);
            albumDownloadTask.setType(TaskType.ALBUM);
            for (BaseDownloadTask task : childTasks) {
                if (task.isState(TaskState.FAILED)) {
                    task.notifyStateChanged(TaskState.FAILED);
                }
            }
            return albumDownloadTask;
        } finally {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(config.getCloseTimeoutMs(), TimeUnit.MILLISECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public BaseDownloadTask createDownloadTask(JmPhoto photo, Path path) {
        PhotoDownloadTask photoDownloadTask = new PhotoDownloadTask(photo, downloadManager);
        path = photo.isSingleAlbum() ? path : path.resolve(photo.getId());
        List<BaseDownloadTask> childTasks = new ArrayList<>();
        for (JmImage image : photo.getImages()) {
            BaseDownloadTask task = createDownloadTask(image, path);
            task.setParentTask(photoDownloadTask);
            task.addObserver(photoDownloadTask);
            childTasks.add(task);
        }
        photoDownloadTask.setChildTasks(childTasks);
        photoDownloadTask.setType(TaskType.PHOTO);
        return photoDownloadTask;
    }

    @Override
    public BaseDownloadTask createDownloadTask(JmImage image, Path path) {
        ImageDownloadTask task = new ImageDownloadTask(image, auxiliaryClient(), path.resolve(image.getFilename()), path.resolve(image.getFilename() + ".tmp"), config.getImageTimeout(), downloadManager);
        task.setType(TaskType.IMAGE);
        return task;
    }

    @Override
    public DownloadManager downloadManager() {
        return this.downloadManager;
    }

    // == 辅助方法==

    /**
     * 通用请求执行方法
     *
     * @param request 请求对象
     * @return 通用禁漫响应类
     */
    public JmResponse executeRequest(Request request) throws ResponseException, NetworkException {
        try (Response response = auxiliaryClient().newCall(request).execute()) {
            JmResponse jmResponse = new JmResponse(response);
            jmResponse.requireSuccess();
            return jmResponse;
        } catch (IOException e) {
            throw new NetworkException("Request failed due to I/O error", e);
        }
    }

    /**
     * 缓存用户名
     *
     * @param username 用户名
     */
    protected void cacheUsername(String username) {
        this.loggedInUserName = username;
        this.cachedUserName = username;
    }

    /**
     * 获取登录用户名
     *
     * @return 当前登录的用户名
     */
    protected String getLoggedInUserName() {
        String username = this.loggedInUserName;
        if (StringUtils.isBlank(username)) {
            throw new IllegalStateException("Username is required for this operation. Please login first.");
        }
        return username;
    }

    /**
     * 构建基础URL构建器
     *
     * @return HttpUrl Builder
     */
    protected HttpUrl.Builder newHttpUrlBuilder() {
        // 手动选择直接使用指定域名；自动模式在尚未确定域名时使用占位符。
        return new HttpUrl.Builder()
                .scheme("https")
                .host(requestHost());
    }

    protected String requestHost() {
        String selected = this.selectedDomain;
        return selected != null ? selected : this.loginHost;
    }

    protected Request.Builder getGetRequestBuilder(HttpUrl url) {
        return new Request.Builder().url(url).get();
    }

    protected Request.Builder getPostRequestBuilder(HttpUrl url, RequestBody requestBody) {
        return new Request.Builder().url(url).post(requestBody);
    }

    /**
     * 加密密码
     */
    protected byte[] encryptPasswordInMemory(String plainPassword) {
        try {
            Cipher cipher = Cipher.getInstance("AES");
            cipher.init(Cipher.ENCRYPT_MODE, memorySafeKey);
            return cipher.doFinal(plainPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            logger.error("Failed to encrypt password in memory", e);
            return null;
        }
    }

    /**
     * 解密密码
     */
    protected String decryptPasswordFromMemory() {
        if (encryptedPassword == null) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES");
            cipher.init(Cipher.DECRYPT_MODE, memorySafeKey);
            byte[] decryptedBytes = cipher.doFinal(encryptedPassword);
            return new String(decryptedBytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            logger.error("Failed to decrypt password", e);
            return null;
        }
    }

    // == 缓存辅助方法 ==

    /**
     * 获取本子缓存
     *
     * @param albumId 本子id
     * @return 本子详情
     */
    protected JmAlbum getCachedJmAlbum(String albumId) {
        return (JmAlbum) cachePool.get(CacheKey.of(JmAlbum.class, albumId));
    }

    /**
     * 获取章节缓存
     *
     * @param photoId 章节id
     * @return 章节详情
     */
    protected JmPhoto getCachedJmPhoto(String photoId) {
        return (JmPhoto) cachePool.get(CacheKey.of(JmPhoto.class, photoId));
    }

    /**
     * 获取收藏夹缓存
     *
     * @return 收藏夹详情
     */
    protected JmFavoritePage getCachedJmFavoritePage(FavoriteQuery query) {
        return (JmFavoritePage) cachePool.get(favoritePageKey(query));
    }

    /**
     * 收藏夹、页码和排序方式共同决定一页的内容。
     */
    private CacheKey favoritePageKey(FavoriteQuery query) {
        String key = query.getFolderId() + "/" + query.getPage() + "/" + query.getOrderBy().getValue();
        return CacheKey.of(JmFavoritePage.class, key);
    }

    /**
     * 缓存本子详情
     *
     * @param album 本子详情
     */
    protected void cacheJmAlbum(JmAlbum album) {
        cachePool.put(CacheKey.of(JmAlbum.class, album.id()), album);
    }

    /**
     * 缓存章节详情
     *
     * @param photo 章节详情
     */
    protected void cacheJmPhoto(JmPhoto photo) {
        cachePool.put(CacheKey.of(JmPhoto.class, photo.id()), photo);
    }

    /**
     * 缓存用户收藏夹详情
     *
     * @param query        获取该页时的查询条件
     * @param favoritePage 收藏夹详情
     */
    protected void cacheJmFavoritePage(FavoriteQuery query, JmFavoritePage favoritePage) {
        cachePool.put(favoritePageKey(query), favoritePage);
    }

    /**
     * 从缓存拿本子标题用于进度回调。album 通常已被缓存，不用额外请求网络。
     *
     * @param albumId 本子ID
     * @return 本子标题，没缓存就返回空串
     */
    private String resolveAlbumTitle(String albumId) {
        if (albumId == null || albumId.isEmpty()) {
            return "";
        }
        JmAlbum cached = getCachedJmAlbum(albumId);
        return cached != null ? cached.getTitle() : "";
    }

    // == 资源管理实现 ==

    /**
     * 单条线路的超时覆盖整个 HEAD 调用，包括连接和读取响应头。
     */
    private OkHttpClient createProbeClient() {
        long timeoutMs = config.getDomainProbeTimeoutMs();
        return RetryAndDomainRedirectInterceptor.singleAttemptBuilder(auxiliaryClient())
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build();
    }

    /**
     * 默认探测网站根路径，API 客户端可指定独立的探活路径。
     */
    protected DomainProbe createDomainProbe() {
        return createDomainProbe("");
    }

    /**
     * 通过 HEAD 判断线路可达性。4xx 说明服务器有响应，业务数据仍需实际请求校验。
     *
     * @param pathSegment 探活路径段，空字符串表示根路径
     * @return 用于初始探活和复探的单线路探测器
     */
    protected final DomainProbe createDomainProbe(String pathSegment) {
        return domain -> {
            if (isClientClosing()) {
                return false;
            }
            try {
                HttpUrl url = new HttpUrl.Builder()
                        .scheme("https")
                        .host(domain)
                        .addPathSegment(pathSegment)
                        .build();
                Request request = new Request.Builder()
                        .url(url)
                        .head()
                        .build();
                try (Response response = createProbeClient().newCall(request).execute()) {
                    return response.code() < 500;
                }
            } catch (IOException e) {
                return false;
            }
        };
    }

    @Override
    public void close() {
        Future<?> task;
        synchronized (initializationLock) {
            if (initializationState == InitializationState.CLOSED) {
                return;
            }
            initializationState = InitializationState.CLOSED;
            task = initializationTask;
        }

        domainManager.closeInitialization();
        if (task != null) {
            task.cancel(true);
        }

        boolean waitForExecutor = Thread.currentThread() != initializationThread;
        try {
            cleanupOwnedResources(waitForExecutor);
        } finally {
            initializationFuture.completeExceptionally(
                    new JmClientInitializationException("Client was closed before initialization completed."));
        }
    }

    private void cleanupOwnedResources(boolean waitForExecutor) {
        if (!resourcesClosed.compareAndSet(false, true)) {
            return;
        }

        httpClient.dispatcher().cancelAll();

        try {
            downloadManager.close();
        } catch (RuntimeException e) {
            logger.warn("关闭 DownloadManager 时发生错误", e);
        }

        domainManager.shutdown();

        /*
         * 只关内部创建的线程池，外部传入的由调用方自己管。
         * 超时强制关闭
         */
        if (!isExternalExecutor && internalExecutor != null && !internalExecutor.isShutdown()) {
            if (!waitForExecutor) {
                internalExecutor.shutdownNow();
            } else {
                internalExecutor.shutdown();
                try {
                    long closeTimeoutMs = config.getCloseTimeoutMs();
                    if (!internalExecutor.awaitTermination(closeTimeoutMs, TimeUnit.MILLISECONDS)) {
                        logger.warn("线程池未在 {}ms 内完成所有任务，强制关闭", closeTimeoutMs);
                        internalExecutor.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    internalExecutor.shutdownNow();
                    Thread.currentThread().interrupt();
                }
            }
        }

        // 清理 OkHttpClient 的线程池、连接池和缓存
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
        try (var cache = httpClient.cache()) {
            if (cache != null) {
                cache.close();
            }
        } catch (IOException e) {
            logger.warn("关闭缓存时发生 I/O 错误", e);
        }
    }
}
