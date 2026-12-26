package io.github.jukomu.jmcomic.core.client.impl;

import com.google.gson.*;
import io.github.jukomu.jmcomic.api.client.JmCreatorClient;
import io.github.jukomu.jmcomic.api.client.JmNovelClient;
import io.github.jukomu.jmcomic.api.client.SessionRecovery;
import io.github.jukomu.jmcomic.api.enums.*;
import io.github.jukomu.jmcomic.api.exception.*;
import io.github.jukomu.jmcomic.api.model.*;
import io.github.jukomu.jmcomic.core.client.AbstractJmClient;
import io.github.jukomu.jmcomic.core.config.JmConfiguration;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.crypto.JmCryptoTool;
import io.github.jukomu.jmcomic.core.net.interceptor.RetryAndDomainRedirectInterceptor;
import io.github.jukomu.jmcomic.core.net.model.JmApiResponse;
import io.github.jukomu.jmcomic.core.net.model.JmHtmlResponse;
import io.github.jukomu.jmcomic.core.net.model.JmResponse;
import io.github.jukomu.jmcomic.core.net.provider.DomainProbe;
import io.github.jukomu.jmcomic.core.net.provider.JmDomainManager;
import io.github.jukomu.jmcomic.core.parser.ApiParser;
import io.github.jukomu.jmcomic.core.util.JsonUtils;
import okhttp3.*;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * @author JUKOMU
 * @Description: JmClient 接口的 API 实现。
 * <p>
 * 调用禁漫移动端 API（与官方 APK 同源），请求要 App 签名认证，响应走 AES/GCM 加密。
 * 功能覆盖面比 HtmlClient 全（评论投票、通知、签到、创作者、小说等），优先用这个。
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class JmApiClient extends AbstractJmClient implements JmNovelClient, JmCreatorClient {

    private static final Logger logger = LoggerFactory.getLogger(JmApiClient.class);
    private final OkHttpClient auxiliaryClient;
    private boolean bindingRequired;
    private boolean loginPending;
    private boolean clientClosed;
    private long authChange;
    private HttpUrl loginUrl;
    // 与登录地址、身份及 Cookie 一起在实例锁内更新，禁止跨客户端或跨会话复用。
    private String loginAvs;
    private String jwt;
    private final ThreadLocal<Boolean> recovering = new ThreadLocal<>();
    // 最近一次绑定保留到会话被替换，以便换号失败后核对已关闭的授权。
    private Binding binding;

    public JmApiClient(JmConfiguration config, OkHttpClient httpClient, CookieManager cookieManager, JmDomainManager domainManager) {
        super(config, httpClient, cookieManager, domainManager);
        auxiliaryClient = httpClient.newBuilder().cookieJar(CookieJar.NO_COOKIES).build();
    }

    /**
     * 非移动端业务请求不读取或更新登录 Cookie，仍复用连接池与线路策略。
     */
    @Override
    protected OkHttpClient auxiliaryClient() {
        return auxiliaryClient;
    }

    /**
     * HEAD 只能确认线路可达。初始化以 GET /setting 返回可用配置为准，
     * 每个候选只尝试一次，手动模式仅访问选定的线路。
     */
    @Override
    protected void initialize() {
        Set<String> remaining = new LinkedHashSet<>(domainManager.getInitializationDomains());
        OkHttpClient client = RetryAndDomainRedirectInterceptor.singleAttemptBuilder(auxiliaryClient)
                .callTimeout(config.getTimeout())
                .build();
        JmClientInitializationException failure = null;
        while (!remaining.isEmpty()) {
            ensureInitializationActive();
            String domain = nextInitializationDomain(remaining);
            if (domain == null) {
                break;
            }
            HttpUrl url = new HttpUrl.Builder().scheme("https").host(domain)
                    .addPathSegment(JmConstants.API_SETTING).build();
            String timestamp = String.valueOf(Instant.now().getEpochSecond());
            Call call = client.newCall(buildApiRequest(url, null, JmConstants.APP_TOKEN_SECRET, timestamp));
            try {
                JsonObject setting = parseInitialSetting(executeApiCall(call, timestamp));
                ensureInitializationActive();
                updateSetting(setting);
                domainManager.reportSuccess(domain);
                return;
            } catch (JmComicException | JsonParseException e) {
                ensureInitializationActive();
                // OkHttp 的整次调用超时也会取消 Call，此时仍可换线。主动取消则立即终止。
                if (call.isCanceled() && !(e.getCause() instanceof InterruptedIOException)) {
                    throw new JmClientInitializationException("GET /setting was cancelled.", e);
                }
                domainManager.reportFailure(domain);
                JmClientInitializationException error = new JmClientInitializationException(
                        "Failed to initialize from /setting on " + domain, e);
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        throw new JmClientInitializationException("No candidate available for /setting.");
    }

    /**
     * 与手动切线共用实例锁，保证选线模式和主机名来自同一次选择。网络请求在锁外执行。
     * 自动模式按探活顺序取下一条，手动模式只允许尚未尝试的指定线路。
     *
     * @param remaining 按优先级排列的未尝试候选，选中后移除
     * @return 本次请求的主机名，指定线路不可再尝试时返回 {@code null}
     */
    private synchronized String nextInitializationDomain(Set<String> remaining) {
        String domain = isManualDomain() ? requestHost() : remaining.iterator().next();
        return remaining.remove(domain) ? domain : null;
    }

    @Override
    public void updateDomains() {
        logger.info("开始获取最新域名列表");

        /*
         * 遍历域名服务器列表，请求拿加密的 HTML -> 解密 -> 解析 JSON 提取域名，
         * 拿到非空列表就停。
         */
        for (String url : JmConstants.API_URL_DOMAIN_SERVER_LIST) {
            if (isClientClosing()) {
                return;
            }
            try {
                Request request = new Request.Builder()
                        .url(url)
                        .get()
                        .build();

                JmResponse jmResponse = executeRequest(request);
                JmHtmlResponse jmHtmlResponse = new JmHtmlResponse(jmResponse);
                String decodedJson = JmCryptoTool.decryptApiResponse(jmHtmlResponse.getHtml(), "", JmConstants.API_DOMAIN_SERVER_SECRET);
                List<String> newDomains = ApiParser.parseDomainsFromDomainServer(decodedJson);

                if (newDomains.isEmpty()) {
                    logger.warn("从 {} 获取的域名列表为空，尝试下一个地址。", url);
                    continue;
                }

                domainManager.mergeDomains(newDomains);
                logger.info("已合并 API 域名，候选共 {} 条", domainManager.getDomains().size());
                return;
            } catch (JmComicException | UncheckedIOException e) {
                logger.warn("从 {} 获取域名列表失败: {}", url, e.getMessage());
            }
        }
        logger.warn("未获取到可用的 API 域名清单，保留已有候选");
    }

    /**
     * 校验设置响应的业务状态和数据类型，避免空数据被通用解密逻辑解释为其他资源。
     */
    private static JsonObject parseInitialSetting(JmApiResponse response) {
        int status = response.getHttpCode();
        if (status < 200 || status >= 300) {
            throw new ResponseException("GET /setting HTTP " + status, status);
        }
        JsonObject envelope = JsonUtils.fromJson(response.getText(), JsonObject.class);
        if (envelope == null || !(envelope.get("code") instanceof JsonPrimitive code) || !code.isNumber()) {
            throw new ResponseException("Invalid /setting response code");
        }
        if (code.getAsDouble() != 200) {
            throw new ResponseException("GET /setting returned code " + code.getAsString(), code.getAsInt());
        }
        if (!(envelope.get("data") instanceof JsonPrimitive data) || !data.isString() || data.getAsString().isBlank()) {
            throw new ParseResponseException("Missing /setting data");
        }
        JsonObject setting = JsonUtils.fromJson(response.getDecodedData(), JsonObject.class);
        if (setting == null) {
            throw new ParseResponseException("Empty /setting object");
        }
        return setting;
    }

    /**
     * 版本和图片域名可单独返回，至少应有一项可用。校验完成后再更新共享配置。
     */
    private static void updateSetting(JsonObject setting) {
        String jm3Version = settingString(setting, "jm3_version");
        String imageHost = normalizeImageHost(settingString(setting, "img_host"));
        if (jm3Version == null && imageHost == null) {
            throw new ParseResponseException("No usable version or image host in /setting");
        }
        if (jm3Version != null) {
            if (!jm3Version.matches("[0-9]+(\\.[0-9]+)*")) {
                throw new ParseResponseException("Invalid jm3_version in /setting");
            }
            // 多个客户端可能并发初始化，版本比较和写入必须保持原子性。
            synchronized (JmConstants.class) {
                try {
                    if (compareVersion(jm3Version, JmConstants.APP_VERSION) > 0) {
                        JmConstants.APP_VERSION = jm3Version;
                    }
                } catch (NumberFormatException e) {
                    throw new ParseResponseException("Invalid jm3_version in /setting", e);
                }
            }
        }
        if (imageHost != null) {
            boolean added;
            synchronized (JmConstants.DEFAULT_IMAGE_DOMAINS) {
                added = !JmConstants.DEFAULT_IMAGE_DOMAINS.contains(imageHost) && JmConstants.DEFAULT_IMAGE_DOMAINS.add(imageHost);
            }
            if (added) {
                logger.info("添加动态图片域名[{}]，当前图片域名列表: {}", imageHost, JmConstants.DEFAULT_IMAGE_DOMAINS);
            }
        }
    }

    /**
     * 可选字段允许缺失或留空，非字符串值表示当前线路返回了不兼容的配置。
     */
    private static String settingString(JsonObject setting, String key) {
        JsonElement value = setting.get(key);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new ParseResponseException("Invalid " + key + " in /setting");
        }
        return StringUtils.trimToNull(value.getAsString());
    }

    /**
     * 标准化图片域名，提取并返回主机名（Host）。
     *
     * @param imgHost 图片URL或主机名，可为任意格式
     * @return 标准化后的主机名
     */
    private static String normalizeImageHost(String imgHost) {
        if (StringUtils.isBlank(imgHost)) {
            return null;
        }

        String value = imgHost.trim();
        try {
            URI uri = URI.create(value);
            if (uri.getScheme() == null) {
                uri = URI.create(JmConstants.PROTOCOL_HTTPS + value);
            }
            return uri.getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 比较两个版本号
     *
     * @param v1 版本号1
     * @param v2 版本号2
     * @return 如果 v1 > v2 返回 1，如果 v1 < v2 返回 -1，相等返回 0
     */
    private static int compareVersion(String v1, String v2) {
        if (v1 == null && v2 == null) {
            return 0;
        }

        if (v1 == null) {
            return -1;
        }

        if (v2 == null) {
            return 1;
        }

        String[] parts1 = v1.split("\\.");
        String[] parts2 = v2.split("\\.");

        int length = Math.max(parts1.length, parts2.length);
        int result = 0;

        for (int i = 0; i < length; i++) {
            // 获取每一段的数值，如果超出数组范围，则默认为 0
            int num1 = (i < parts1.length) ? Integer.parseInt(parts1[i]) : 0;
            int num2 = (i < parts2.length) ? Integer.parseInt(parts2[i]) : 0;

            // 首个不同的分段决定大小，其余分段仍需验证是否为有效整数。
            if (result == 0) {
                result = Integer.compare(num1, num2);
            }
        }

        return result;
    }

    /**
     * 获取API客户端配置
     */
    public Map setting() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_SETTING)
                .build();
        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        String decodedData = jmApiResponse.getDecodedData();
        return JsonUtils.fromJson(decodedData, Map.class);
    }

    // == 核心数据获取层实现 ==

    @Override
    public JmAlbum getAlbum(String albumId) throws AlbumNotFoundException {
        JmAlbum cachedJmAlbum = getCachedJmAlbum(albumId);
        if (cachedJmAlbum != null) {
            return cachedJmAlbum;
        }
        // GET /album?id=...
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_ALBUM)
                .addQueryParameter("id", albumId)
                .build();
        JmApiResponse jmApiResponse;
        try {
            jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        } catch (ResourceNotFoundException e) {
            throw new AlbumNotFoundException(albumId, e);
        }
        String decodedData = jmApiResponse.getDecodedData();
        JmAlbum jmAlbum = ApiParser.parseAlbum(decodedData);
        cacheJmAlbum(jmAlbum);
        return jmAlbum;
    }

    @Override
    public JmAlbum getComicRead(String comicId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMIC_READ)
                .addQueryParameter("id", comicId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        String decodedData = jmApiResponse.getDecodedData();
        return ApiParser.parseComicRead(decodedData);
    }

    @Override
    public JmPhoto getPhoto(String photoId) throws PhotoNotFoundException {
        JmPhoto cachedJmPhoto = getCachedJmPhoto(photoId);
        if (cachedJmPhoto != null) {
            return cachedJmPhoto;
        }

        /*
         * 获取章节详情需要两个请求：
         * 一个拿章节元数据（APP_TOKEN_SECRET），
         * 另一个拿 scramble_id（APP_TOKEN_SECRET_2，另一个密钥），
         * 用来反解被加扰的图片 URL。
         */
        // GET /chapter?id=...
        HttpUrl photoUrl = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CHAPTER)
                .addQueryParameter("id", photoId)
                .build();
        String photoJson;
        JmApiResponse response;
        try {
            response = executeGetRequest(photoUrl, JmConstants.APP_TOKEN_SECRET);
        } catch (ResourceNotFoundException e) {
            throw new PhotoNotFoundException(photoId, e);
        }
        photoJson = response.getDecodedData();
        // 获取 scramble_id 的网页端点（使用不同的密钥和用户代理）
        HttpUrl scrambleUrl = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CHAPTER_VIEW_TEMPLATE)
                .addQueryParameter("id", photoId)
                .addQueryParameter("mode", "vertical")
                .addQueryParameter("page", "0")
                .addQueryParameter("app_img_shunt", "1")
                .addQueryParameter("express", "off")
                .addQueryParameter("v", String.valueOf(Instant.now().getEpochSecond()))
                .build();
        // 这个请求用的是另一个密钥
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String[] token = JmCryptoTool.generateToken(timestamp, JmConstants.APP_TOKEN_SECRET_2, "");
        Request request = addAppHeader(getGetRequestBuilder(scrambleUrl), token[0], token[1]).build();
        JmResponse response1 = executeRequest(request);
        JmHtmlResponse jmHtmlResponse = new JmHtmlResponse(response1);
        String scrambleId = ApiParser.parsePhotoScrambleId(jmHtmlResponse.requireHtml());
        JmPhoto jmPhoto = ApiParser.parsePhoto(photoJson, scrambleId);
        cacheJmPhoto(jmPhoto);
        return jmPhoto;

    }

    @Override
    public JmSearchPage search(SearchQuery query) {
        HttpUrl.Builder url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_SEARCH)
                .addQueryParameter("main_tag", String.valueOf(query.getMainTag().getValue()))
                .addQueryParameter("search_query", query.getSearchQuery())
                .addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("o", query.getOrderBy().getValue())
                .addQueryParameter("t", query.getTimeOption().getValue());
        if (query.getYear() != null) {
            url.addQueryParameter("y", query.getYear().toString());
        }
        if (query.getMonth() != null) {
            url.addQueryParameter("m", query.getMonth().toString());
        }

        JmApiResponse jmApiResponse = executeGetRequest(url.build(), JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseSearchPage(jmApiResponse.getDecodedData(), query.getPage());

    }

    @Override
    public JmFavoritePage getFavorites(FavoriteQuery query) {
        return getFavorites(query, false);
    }

    public JmFavoritePage getFavorites(FavoriteQuery query, boolean useCache) {
        if (useCache) {
            JmFavoritePage cachedJmFavoritePage = getCachedJmFavoritePage(query);
            if (cachedJmFavoritePage != null) {
                return cachedJmFavoritePage;
            }
        }
        int folderId = query.getFolderId();
        int page = query.getPage();
        HttpUrl.Builder url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_FAVORITE)
                .addQueryParameter("page", String.valueOf(page))
                .addQueryParameter("o", query.getOrderBy().getValue());
        if (folderId != 0) {
            url.addQueryParameter("folder_id", String.valueOf(folderId));
        }

        JmApiResponse jmApiResponse = executeGetRequest(url.build(), JmConstants.APP_TOKEN_SECRET);
        JmFavoritePage jmFavoritePage = ApiParser.parseFavoritePage(jmApiResponse.getDecodedData(), query);
        cacheJmFavoritePage(query, jmFavoritePage);
        return jmFavoritePage;
    }

    @Override
    public JmSearchPage getCategories(SearchQuery query) {
        // 移动端将主、副分类合并到 c 参数，全部分类不附加副分类。
        String category = query.getCategory().getValue();
        if (query.getCategory() != Category.ALL && query.getSubCategory() != null) {
            category += "_" + query.getSubCategory().getValue();
        }

        // 分类筛选的排序参数格式是 "排序_时间"
        String orderParam = query.getOrderBy().getValue();
        if (query.getTimeOption() != TimeOption.ALL) {
            orderParam += "_" + query.getTimeOption().getValue();
        }

        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CATEGORIES_LIST)
                .addPathSegment(JmConstants.API_FILTER)
                .addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("order", "")
                .addQueryParameter("c", category)
                .addQueryParameter("o", orderParam)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseSearchPage(jmApiResponse.getDecodedData(), query.getPage());

    }

    // == 会话管理层实现 ==

    /**
     * 在客户端发布给业务线程前调用。此设置对客户端终身有效，关闭绑定后也不会转回隐式续登。
     */
    public synchronized void requireSessionRecoveryBinding() {
        if (!bindingRequired) {
            bindingRequired = true;
            binding = null;
        }
    }

    /**
     * 为当前已登录会话建立新授权。
     * 替换绑定会立即撤销上一次授权。选域函数在请求线程、客户端锁外执行。
     * 需要网络探测时，请使用独立于本客户端续登流程的通道。回调等待的任务也必须能独立完成；
     * 依赖本轮续登的请求会等待回调返回。同线程再次进入本客户端的续登流程会抛出
     * {@link IllegalStateException}。
     *
     * @param selectDomain 根据失效域名选择续登域名；主动续登时传入当前登录域名。
     *                     返回原域名或其他候选域名表示同意续登，返回 {@code null} 表示拒绝
     * @return 供调用方主动续登或撤销本次授权的绑定
     * @throws NullPointerException  选域函数为 {@code null}
     * @throws IllegalStateException 登录尚未提交或当前会话缺少登录凭据
     */
    public synchronized SessionRecovery bindSessionRecovery(Function<String, String> selectDomain) {
        Objects.requireNonNull(selectDomain, "selectDomain");
        if (loginPending || !autoLoginRefreshAllowed) {
            throw new IllegalStateException("No committed login with session credentials");
        }
        requireSessionRecoveryBinding();
        binding = new Binding(selectDomain);
        return binding;
    }

    /**
     * 为换号失败后保留的原会话重新授权。调用方应先确认业务层仍接受该会话。
     * 新绑定只授权之后发出的请求。
     *
     * @param previous     本客户端最近关闭的绑定，用于核对原会话身份
     * @param selectDomain 新绑定的选域函数，语义同 {@link #bindSessionRecovery(Function)}
     * @return 新绑定；原绑定不匹配、登录正在进行或原会话已无法续登时返回 {@code null}
     * @throws NullPointerException 满足重新绑定条件，但选域函数为 {@code null}
     */
    public synchronized SessionRecovery tryRebindSessionRecovery(SessionRecovery previous,
                                                                 Function<String, String> selectDomain) {
        if (binding == null || binding != previous || !binding.closed || loginPending || !autoLoginRefreshAllowed) {
            return null;
        }
        return bindSessionRecovery(selectDomain);
    }

    private final class Binding implements SessionRecovery {
        private final Function<String, String> selectDomain;
        private boolean closed;
        private RecoveryRound round = new RecoveryRound(this);

        Binding(Function<String, String> selectDomain) {
            this.selectDomain = selectDomain;
        }

        boolean isCurrent() {
            synchronized (JmApiClient.this) {
                return binding == this && !closed;
            }
        }

        /**
         * 使用当前登录域名发起续登，与持有本轮授权的请求共享结果。
         */
        @Override
        public boolean recover() {
            RecoveryRound original;
            String host;
            synchronized (JmApiClient.this) {
                if (binding != this || closed) return false;
                original = round;
                host = loginHost;
            }
            return original.recover(host);
        }

        /**
         * 撤销此绑定的主动续登和请求重放授权。重复调用只作用于此绑定。
         */
        @Override
        public void close() {
            synchronized (JmApiClient.this) {
                closed = true;
            }
        }
    }

    // 每次发送都持有当时的轮次，迟到的失效响应和并发等待者共享其结果。
    private final class RecoveryRound {
        private final Binding owner;
        private FutureTask<Boolean> attempt;

        RecoveryRound(Binding owner) {
            this.owner = owner;
        }

        boolean recover(String host) {
            if (Boolean.TRUE.equals(recovering.get())) {
                throw new IllegalStateException("Session recovery cannot re-enter the same client");
            }
            synchronized (this) {
                if (attempt == null) attempt = new FutureTask<>(() -> runRecovery(host));
            }
            attempt.run();
            try {
                return attempt.get() && owner.isCurrent();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new JmComicException("Interrupted while waiting for session recovery", e);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof Error error) throw error;
                if (!owner.isCurrent()) return false;
                if (e.getCause() instanceof RuntimeException failure) throw failure;
                throw new JmComicException("Session recovery failed", e.getCause());
            }
        }

        private boolean runRecovery(String host) {
            recovering.set(true);
            try {
                return restore(owner, host);
            } finally {
                recovering.remove();
                synchronized (JmApiClient.this) {
                    if (owner.round == this) owner.round = new RecoveryRound(owner);
                }
            }
        }
    }

    /**
     * 登录暂存区不继承前一次登录的 AVS，保留默认模式下的线路设置等普通 Cookie。
     */
    private LoginCookies loginCookies(HttpUrl url, Binding authorization) {
        if (bindingRequired) return new LoginCookies(() -> new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        return sessionCookies(url, authorization, true);
    }

    /**
     * 为单次请求隔离 Cookie。自定义容器仅在会话仍有效时按实际路径读取。
     */
    private LoginCookies sessionCookies(HttpUrl url, Binding authorization, boolean login) {
        CookieJar jar = httpClient.cookieJar();
        if (jar instanceof JavaNetCookieJar) {
            return new LoginCookies(() -> {
                CookieManager copy = copyCookies(url);
                if (login) {
                    for (var cookie : List.copyOf(copy.getCookieStore().getCookies())) {
                        if ("AVS".equals(cookie.getName())) copy.getCookieStore().remove(null, cookie);
                    }
                }
                return copy;
            });
        }
        long change = authChange;
        return new LoginCookies(target -> {
            synchronized (this) {
                if (change != authChange || authorization != null && !authorization.isCurrent()) {
                    throw new RecoveryRevokedException();
                }
                List<Cookie> current = jar.loadForRequest(target);
                return login ? current.stream().filter(cookie -> !"AVS".equals(cookie.name())).collect(Collectors.toList())
                        : List.copyOf(current);
            }
        });
    }

    /**
     * 只在登录响应及授权通过校验后提交本次凭据。未返回 JWT 时同时撤下旧令牌。
     */
    private void commitLogin(LoginCookies cookies, LoginResult result) {
        if (bindingRequired) {
            CookieManager next = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
            cookies.commitTo(new JavaNetCookieJar(next));
            replaceCookieManager(next);
        } else {
            cookies.commitTo(httpClient.cookieJar());
        }
        loginUrl = result.url().resolve("/" + JmConstants.API_LOGIN);
        loginHost = loginUrl.host();
        loginAvs = result.avs();
        jwt = result.jwt();
        ++authChange;
    }

    private boolean restore(Binding owner, String failedHost) {
        if (!owner.isCurrent()) return false;
        String chosen = owner.selectDomain == null ? loginHost : owner.selectDomain.apply(failedHost);
        if (chosen == null) return false;

        LoginCookies cookies;
        OkHttpClient client;
        HttpUrl url;
        String username;
        String password;
        synchronized (this) {
            if (binding != owner || owner.closed) return false;
            url = newHttpUrlBuilder().host(chosen).addPathSegment(JmConstants.API_LOGIN).build();
            String host = url.host();
            if (isManualDomain() && !host.equals(newHttpUrlBuilder().build().host())) return false;
            if (bindingRequired) domainManager.requireCandidateDomain(host);
            if (host.equals(loginHost)) url = loginUrl;
            username = cachedUserName;
            password = decryptPasswordFromMemory();
            if (StringUtils.isBlank(password)) return false;
            cookies = loginCookies(url, owner);
            client = sessionClient(url, cookies, owner);
        }

        LoginResult result;
        try {
            result = requestLogin(client, url, username, password);
        } catch (RecoveryRevokedException revoked) {
            return false;
        }
        synchronized (this) {
            if (binding != owner || owner.closed) return false;
            if (!username.equals(result.user().username())) {
                throw new ResponseException("Recovered login belongs to a different user");
            }
            commitLogin(cookies, result);
            owner.round = new RecoveryRound(owner);
            return true;
        }
    }

    /**
     * 使用实际选定的 HTTPS 线路登录，只允许同源跳转。发起登录时撤销旧续登绑定。
     * 成功后一起提交用户、AVS 与可选 JWT；失败则保留原会话。JWT 仅保存在当前实例内存中。
     *
     * @param username 登录用户名
     * @param password 登录密码
     * @return 服务端返回的用户信息
     * @throws ResponseException     登录失败或响应缺少可用的身份、会话信息
     * @throws NetworkException      请求失败或尝试跨源跳转
     * @throws IllegalStateException 客户端已关闭，或本次登录已被后续会话操作取代
     */
    @Override
    public JmUserInfo login(String username, String password) {
        long change;
        OkHttpClient client;
        LoginCookies cookies;
        HttpUrl url;
        synchronized (this) {
            if (clientClosed) throw new IllegalStateException("Client is closed");
            url = newHttpUrlBuilder().addPathSegment(JmConstants.API_LOGIN).build();
            change = ++authChange;
            cookies = loginCookies(url, null);
            client = sessionClient(url, cookies, null);
            if (binding != null) binding.close();
            loginPending = true;
        }
        try {
            LoginResult result = requestLogin(client, url, username, password);
            synchronized (this) {
                if (authChange != change) throw new IllegalStateException("Login was superseded");
                byte[] nextPassword = encryptPasswordInMemory(password);
                commitLogin(cookies, result);
                change = authChange;
                encryptedPassword = nextPassword;
                cacheUsername(result.user().username());
                autoLoginRefreshAllowed = StringUtils.isNotBlank(cachedUserName) && encryptedPassword != null;
                binding = null;
                return result.user();
            }
        } catch (RecoveryRevokedException revoked) {
            throw new IllegalStateException("Login was superseded");
        } finally {
            synchronized (this) {
                if (authChange == change) {
                    loginPending = false;
                    if (!bindingRequired && autoLoginRefreshAllowed) binding = new Binding(null);
                }
            }
        }
    }

    /**
     * 仅用于提交一次登录，避免记录对象时自动展开用户信息和凭据。
     */
    private record LoginResult(JmUserInfo user, HttpUrl url, String avs, String jwt) {
        @Override
        public String toString() {
            return "LoginResult[redacted]";
        }
    }

    /**
     * 解析正常登录和续登共用的响应，登录失败时不向日志或异常转交原始正文。
     */
    private LoginResult requestLogin(OkHttpClient client, HttpUrl url, String username, String password) {
        RequestBody formBody = new FormBody.Builder()
                .add("username", username)
                .add("password", password)
                .build();

        JmApiResponse jmApiResponse = sendApiRequest(client, url, formBody, JmConstants.APP_TOKEN_SECRET);
        HttpUrl actual = jmApiResponse.<Response>getRawResponse().request().url();
        if (!actual.isHttps() || !((LoginCookies) client.cookieJar()).sameOrigin(actual)) {
            throw new ResponseException("Login response requires the selected HTTPS origin");
        }
        try {
            if (!jmApiResponse.isSuccess()) {
                throw new ResponseException("Login failed", jmApiResponse.getHttpCode());
            }
            String decodedData = jmApiResponse.getDecodedData();
            JsonObject jsonObject = JsonParser.parseString(decodedData).getAsJsonObject();

            String uid = jsonObject.has("uid") && !jsonObject.get("uid").isJsonNull() ? jsonObject.get("uid").getAsString() : "";
            String usernameResult = jsonObject.has("username") && !jsonObject.get("username").isJsonNull() ? jsonObject.get("username").getAsString() : "";
            String email = jsonObject.has("email") && !jsonObject.get("email").isJsonNull() ? jsonObject.get("email").getAsString() : "";
            String emailVerifiedStr = jsonObject.has("emailverified") && !jsonObject.get("emailverified").isJsonNull() ? jsonObject.get("emailverified").getAsString() : "";
            String photo = jsonObject.has("photo") && !jsonObject.get("photo").isJsonNull() ? jsonObject.get("photo").getAsString() : "";
            String fname = jsonObject.has("fname") && !jsonObject.get("fname").isJsonNull() ? jsonObject.get("fname").getAsString() : "";
            String gender = jsonObject.has("gender") && !jsonObject.get("gender").isJsonNull() ? jsonObject.get("gender").getAsString() : "";
            String message = jsonObject.has("message") && !jsonObject.get("message").isJsonNull() ? jsonObject.get("message").getAsString() : "";
            int coin = jsonObject.has("coin") && !jsonObject.get("coin").isJsonNull() ? jsonObject.get("coin").getAsInt() : 0;
            int albumFavorites = jsonObject.has("album_favorites") && !jsonObject.get("album_favorites").isJsonNull() ? jsonObject.get("album_favorites").getAsInt() : 0;
            int level = jsonObject.has("level") && !jsonObject.get("level").isJsonNull() ? jsonObject.get("level").getAsInt() : 0;
            String levelName = jsonObject.has("level_name") && !jsonObject.get("level_name").isJsonNull() ? jsonObject.get("level_name").getAsString() : "";
            long nextLevelExp = jsonObject.has("nextLevelExp") && !jsonObject.get("nextLevelExp").isJsonNull() ? jsonObject.get("nextLevelExp").getAsLong() : 0L;
            long exp = jsonObject.has("exp") && !jsonObject.get("exp").isJsonNull() ? jsonObject.get("exp").getAsLong() : 0L;
            double expPercent = jsonObject.has("expPercent") && !jsonObject.get("expPercent").isJsonNull() ? jsonObject.get("expPercent").getAsDouble() : 0.0;
            int albumFavoritesMax = jsonObject.has("album_favorites_max") && !jsonObject.get("album_favorites_max").isJsonNull() ? jsonObject.get("album_favorites_max").getAsInt() : 0;


            JmUserInfo userInfo = new JmUserInfo(
                    StringUtils.defaultIfBlank(uid, ""),
                    StringUtils.defaultIfBlank(usernameResult, ""),
                    StringUtils.defaultIfBlank(email, ""),
                    "yes".equalsIgnoreCase(emailVerifiedStr),
                    JmConstants.PROTOCOL_HTTPS + JmConstants.DEFAULT_IMAGE_DOMAINS.get(new Random().nextInt(JmConstants.DEFAULT_IMAGE_DOMAINS.size())) + "/media/users/" + StringUtils.defaultIfBlank(photo, ""),
                    StringUtils.defaultIfBlank(fname, ""),
                    StringUtils.defaultIfBlank(gender, ""),
                    StringUtils.defaultIfBlank(message, ""),
                    coin,
                    albumFavorites,
                    level,
                    StringUtils.defaultIfBlank(levelName, ""),
                    nextLevelExp,
                    exp,
                    expPercent,
                    albumFavoritesMax
            );

            if (StringUtils.isBlank(usernameResult)) throw new ResponseException("Login response missing username");
            JsonElement session = jsonObject.get("s");
            if (session != null && !session.isJsonNull() && StringUtils.isNotBlank(session.getAsString())) {
                Cookie cookie = new Cookie.Builder().name("AVS").value(session.getAsString())
                        .hostOnlyDomain(actual.host()).secure().path("/").build();
                client.cookieJar().saveFromResponse(actual, List.of(cookie));
            }
            String avs = client.cookieJar().loadForRequest(actual.resolve("/")).stream()
                    .filter(cookie -> "AVS".equals(cookie.name())).map(Cookie::value).findFirst().orElse(null);
            if (StringUtils.isBlank(avs)) throw new ResponseException("Login response missing AVS");
            JsonElement token = jsonObject.get("jwttoken");
            String value = token != null && token.isJsonPrimitive() && token.getAsJsonPrimitive().isString()
                    ? token.getAsString() : null;
            // 服务端令牌不一定是标准 JWT 紧凑格式。只校验请求头安全性，不拆分或改写令牌。
            if (value != null && (!StringUtils.isAsciiPrintable(value) || value.isEmpty() || value.indexOf(' ') >= 0)) {
                value = null;
            }
            return new LoginResult(userInfo, actual, avs, value);
        } catch (JsonParseException | IllegalArgumentException | IllegalStateException |
                 UnsupportedOperationException e) {
            throw new ParseResponseException("Failed to parse login response");
        }
    }

    // == 用户交互层实现 ==

    @Override
    public JmCommentList getComments(ForumQuery query) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_FORUM)
                .addQueryParameter(query.getIdParam(), query.getEntityId())
                .addQueryParameter("mode", query.getMode().getValue())
                .addQueryParameter("page", String.valueOf(query.getPage()));
        if (query.getChapterId() != null && !query.getChapterId().isEmpty()) {
            urlBuilder.addQueryParameter("ncid", query.getChapterId());
        }

        JmApiResponse jmApiResponse = executeGetRequest(urlBuilder.build(), JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseCommentList(jmApiResponse.getDecodedData());
    }

    @Override
    public JmComment postComment(String entityId, String commentText) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("aid", entityId)
                .add("comment", commentText)
                .add("comment_id", "0")
                .build();

        JmApiResponse jmApiResponse = executePostRequest(url, formBody);
        return ApiParser.parseCommentSubmitResult(
                jmApiResponse.getDecodedData(), entityId, commentText,
                getLoggedInUserName() != null ? getLoggedInUserName() : "");
    }

    @Override
    public JmComment replyToComment(String entityId, String commentText, String parentCommentId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("aid", entityId)
                .add("comment", commentText)
                .add("comment_id", parentCommentId)
                .build();

        JmApiResponse jmApiResponse = executePostRequest(url, formBody);
        return ApiParser.parseCommentSubmitResult(
                jmApiResponse.getDecodedData(), entityId, commentText,
                getLoggedInUserName() != null ? getLoggedInUserName() : "");
    }

    @Override
    public JmComment postBlogComment(String albumId, String blogId, String commentText) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("aid", albumId)
                .add("bid", blogId)
                .add("comment", commentText)
                .build();

        JmApiResponse jmApiResponse = executePostRequest(url, formBody);
        return ApiParser.parseCommentSubmitResult(
                jmApiResponse.getDecodedData(), albumId, commentText,
                getLoggedInUserName() != null ? getLoggedInUserName() : "");
    }

    @Override
    public JmComment replyToBlogComment(String albumId, String blogId, String commentText, String parentCommentId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("aid", albumId)
                .add("bid", blogId)
                .add("comment", commentText)
                .add("comment_id", parentCommentId)
                .build();

        JmApiResponse jmApiResponse = executePostRequest(url, formBody);
        return ApiParser.parseCommentSubmitResult(
                jmApiResponse.getDecodedData(), albumId, commentText,
                getLoggedInUserName() != null ? getLoggedInUserName() : "");
    }

    @Override
    public void deleteComment(String commentId) {
        deleteComment(commentId, null, null, null);
    }

    @Override
    public void deleteComment(JmComment comment) {
        Objects.requireNonNull(comment, "请指定待删除的评论");
        deleteComment(comment.commentId(), comment.aid(), comment.bid(), comment.nid());
    }

    /**
     * 删除目标 CID 对应的评论或回复，只附带已知的关联对象。
     */
    private void deleteComment(String commentId, String aid, String bid, String nid) {
        if (StringUtils.isBlank(commentId)) {
            throw new IllegalArgumentException("评论 ID 不能为空");
        }
        FormBody.Builder form = new FormBody.Builder().add("comment_id", commentId);
        if (StringUtils.isNotBlank(aid)) form.add("aid", aid);
        if (StringUtils.isNotBlank(bid)) form.add("bid", bid);
        if (StringUtils.isNotBlank(nid)) form.add("nid", nid);
        HttpUrl url = newHttpUrlBuilder().addPathSegment(JmConstants.API_COMMENT_DELETE).build();
        JsonObject data = ApiParser.parseActionData(executePostRequest(url, form.build()).getDecodedData(), "删除评论");
        // 删除评论必须收到明确的成功状态，不能只依赖外层响应码。
        if (!data.has("status") || data.get("status").isJsonNull()) {
            throw new ResponseException("无法确认删除评论成功");
        }
    }

    @Override
    @Deprecated
    public JmVoteResult voteComment(String commentId, VoteType voteType) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT_VOTE)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("comment_id", commentId)
                .add("vote_type", voteType.getValue())
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            return ApiParser.parseVoteResult(jmApiResponse.getDecodedData());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse vote comment response", e);
        }
    }

    @Override
    public void toggleAlbumLike(String albumId) {
        doToggleLike(albumId, null);
    }

    @Override
    public List<String> getHotTags() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_HOT_TAGS)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        /*
         * hot_tags 响应可能是纯 JSON 数组或者 {"list": [...]} 两种格式，
         * 先试直接解析 List，不行就尝试取 list 字段。
         * 解密也失败就返回空列表，不阻塞调用方。
         */
        try {
            String decodedData = jmApiResponse.getDecodedData();
            try {
                return JsonUtils.fromJson(decodedData, List.class);
            } catch (Exception e) {
                JsonObject jsonObject = JsonParser.parseString(decodedData).getAsJsonObject();
                List<String> tags = new java.util.ArrayList<>();
                if (jsonObject.has("list") && jsonObject.get("list").isJsonArray()) {
                    for (JsonElement item : jsonObject.getAsJsonArray("list")) {
                        tags.add(item.getAsString());
                    }
                }
                return tags;
            }
        } catch (JmComicException e) {
            logger.warn("Failed to decrypt hot_tags response, returning empty list", e);
            return List.of();
        }
    }

    /**
     * @throws IllegalArgumentException 页码小于 1
     */
    @Override
    public JmSearchPage getLatest(int page) {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be greater than or equal to 1");
        }
        // 最新上架的请求页码从 0 开始，返回给调用方的页码仍从 1 开始。
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_LATEST)
                .addQueryParameter("page", String.valueOf(page - 1))
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseLatestList(jmApiResponse.getDecodedData(), page);
    }

    @Override
    public JmAlbumDownloadInfo getAlbumDownloadInfo(String albumId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_ALBUM_DOWNLOAD)
                .addPathSegment(albumId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseAlbumDownloadInfo(jmApiResponse.getDecodedData());
    }

    @Override
    public JmFavoriteFolderResult manageFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String albumId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_FAVORITE_FOLDER)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("type", type.getValue());

        if (folderId != null && !folderId.isEmpty()) {
            formBuilder.add("folder_id", folderId);
        }
        if (folderName != null && !folderName.isEmpty()) {
            formBuilder.add("folder_name", folderName);
        }
        if (albumId != null && !albumId.isEmpty()) {
            formBuilder.add("aid", albumId);
        }

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
            return ApiParser.parseFavoriteFolderResult(jmApiResponse.getDecodedData());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse manage favorite folder response", e);
        }
    }

    // == 会话管理扩展 ==

    @Override
    @Deprecated
    public Map register(String username, String password, String passwordConfirm, String email) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_MEMBER_REGISTER)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("username", username)
                .add("password", password)
                .add("password_confirm", passwordConfirm)
                .add("email", email)
                .add("gender", "")
                .add("adult", "false")
                .add("PrivacyPolicy", "false")
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse register response", e);
        }
    }

    /**
     * 先清理本地会话、凭据和续登授权，再用原会话的独立快照向同源 HTTPS 地址注销。
     * 注销失败或迟到的响应均不会恢复本地凭据。
     */
    @Override
    public void logout() {
        OkHttpClient previous;
        HttpUrl url;
        synchronized (this) {
            url = newHttpUrlBuilder().addPathSegment(JmConstants.API_MEMBER_LOGOUT).build();
            if (loginUrl != null && url.host().equals(loginHost)) {
                url = loginUrl.resolve("/" + JmConstants.API_MEMBER_LOGOUT);
            }
            try {
                CookieManager snapshot = copyCookies(url);
                previous = sessionClient(url, new LoginCookies(() -> snapshot), null);
            } finally {
                clearAllSession();
            }
        }
        sendApiRequest(previous, url, new FormBody.Builder().build(), JmConstants.APP_TOKEN_SECRET)
                .requireSuccess();
    }

    @Override
    protected synchronized void clearActiveSession() {
        ++authChange;
        loginPending = false;
        binding = null;
        loginUrl = null;
        loginAvs = null;
        jwt = null;
        // 受控会话使用独立容器；关闭时也不能清空调用方持有的容器。
        if (bindingRequired || clientClosed) replaceCookieManager(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        super.clearActiveSession();
    }

    /**
     * 替换客户端的 Cookie。默认模式仅在同一登录源保留与原 AVS 匹配的 JWT。
     * 仅导入普通 Cookie 仍可按原账号隐式续登；导入不同 AVS 则撤销原账号凭据和绑定。
     * 受控模式始终撤销原授权。导入的 Cookie 适用于原自动线路时保留该域名。
     *
     * @param cookies 按所属域名导入的 Cookie；传入空列表或 {@code null} 时清空 Cookie
     */
    @Override
    public synchronized void setCookies(List<Cookie> cookies) {
        HttpUrl previous = newHttpUrlBuilder().build();
        boolean hasAvs = false;
        boolean different = false;
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (!"AVS".equals(cookie.name())) continue;
                hasAvs = true;
                if (loginUrl == null || !cookie.matches(loginUrl.resolve("/")) || !cookie.value().equals(loginAvs)) {
                    different = true;
                }
            }
        }
        if (bindingRequired || different) {
            clearAllSession();
            super.setCookies(cookies);
            if (!isManualDomain() && hasCookiesForHost(previous)) loginHost = previous.host();
            return;
        }
        // 即使账号不变，导入前在途的登录、续登和业务响应也不能覆盖导入结果。
        ++authChange;
        loginPending = false;
        binding = autoLoginRefreshAllowed ? new Binding(null) : null;
        if (!hasAvs) {
            loginAvs = null;
            jwt = null;
        }
        super.setCookies(cookies);
    }

    /**
     * 撤销续登授权，清除内存中的登录凭据并释放客户端资源。调用方提供的 Cookie 容器保留其内容。
     */
    @Override
    public void close() {
        synchronized (this) {
            if (!clientClosed) {
                clientClosed = true;
                clearActiveSession();
                cachedUserName = null;
                encryptedPassword = null;
            }
        }
        super.close();
    }

    @Override
    @Deprecated
    public void forgotPassword(String email) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_MEMBER_FORGOT)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("email", email)
                .build();

        executePostRequest(url, formBody);
    }

    @Override
    public JmUserProfile getUserProfile(String uid) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_USEREDIT)
                .addPathSegment(uid)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseUserProfile(jmApiResponse.getDecodedData());
    }

    @Override
    public JmUserProfile editUserProfile(String uid, Map<String, String> params) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_USEREDIT)
                .addPathSegment(uid)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            formBuilder.add(entry.getKey(), entry.getValue());
        }

        JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
        return ApiParser.parseUserProfile(jmApiResponse.getDecodedData());
    }

    // == 历史/推荐/标签/分类 ==

    @Override
    public List<JmAlbumMeta> getWatchHistory() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_HISTORY_LIST)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseHistoryList(jmApiResponse.getDecodedData());
    }

    @Override
    public void deleteWatchHistory(String id) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_HISTORY_LIST)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("id", id)
                .build();

        executePostRequest(url, formBody);
    }

    @Override
    public List<JmAlbumMeta> getRandomRecommend() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMIC_RANDOM_RECOMMEND)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseRandomRecommendList(jmApiResponse.getDecodedData());
    }

    @Override
    public List<JmPromoteCategory> getPromote() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMIC_PROMOTE)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parsePromote(jmApiResponse.getDecodedData());
    }

    @Override
    public JmSearchPage getPromoteList(JmPromoteCategory category, int page) {
        switch (category.getType()) {
            case "promote": {
                HttpUrl url = newHttpUrlBuilder()
                        .addPathSegment(JmConstants.API_COMIC_PROMOTE_LIST)
                        .addQueryParameter("id", category.getId())
                        .addQueryParameter("page", String.valueOf(page))
                        .build();
                JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
                return ApiParser.parsePromoteList(jmApiResponse.getDecodedData(), page);
            }
            case "category_id": {
                Category cat = null;
                for (Category c : Category.values()) {
                    if (c.getValue().equals(category.getSlug())) {
                        cat = c;
                        break;
                    }
                }
                if (cat == null) {
                    throw new UnsupportedOperationException("Unknown category slug: " + category.getSlug());
                }
                SearchQuery searchQuery = new SearchQuery.Builder()
                        .category(cat)
                        .page(page)
                        .orderBy(OrderBy.LATEST)
                        .build();
                return getCategories(searchQuery);
            }
            case "not_in_category_id": {
                SearchQuery searchQuery = new SearchQuery.Builder()
                        .text(category.getTitle())
                        .mainTag(SearchMainTag.SITE_SEARCH)
                        .page(page)
                        .orderBy(OrderBy.LATEST)
                        .build();
                return search(searchQuery);
            }
            default:
                throw new UnsupportedOperationException("Promote type '" + category.getType() + "' is not supported");
        }
    }

    /**
     * 获取全部类型的已完结连载列表，无资料时返回保留请求页码的空页。
     *
     * @throws IllegalArgumentException 页码小于 1
     */
    @Override
    public JmSearchPage getSerialization(int page) {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be greater than or equal to 1");
        }
        // 连载列表默认查询已完结的全部类型，请求页码从 1 开始。
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMIC_SER_MORE_LIST)
                .addQueryParameter("date", "0")
                .addQueryParameter("type", "all")
                .addQueryParameter("page", String.valueOf(page))
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        // 外层 data 为空数组时，通用解码会替换其内容，连载列表需保留空页语义。
        Object rawData = jmApiResponse.getJson().get("data");
        String data = rawData instanceof List<?> list && list.isEmpty() ? "[]" : jmApiResponse.getDecodedData();
        return ApiParser.parseSerializationPage(data, page);
    }

    @Override
    public List<JmTagFavorite> getTagsFavorite() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TAGS_FAVORITE)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseTagFavoriteList(jmApiResponse.getDecodedData());
    }

    @Override
    public void addFavoriteTags(List<String> tags) {
        updateFavoriteTags("add", tags);
    }

    @Override
    public void removeFavoriteTags(List<String> tags) {
        updateFavoriteTags("remove", tags);
    }

    @Override
    public JmTagBlockStatus getTagsBlock() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TAG_BLOCK)
                .addQueryParameter("action", "form")
                .build();
        return ApiParser.parseTagBlockStatus(executeGetRequest(url, JmConstants.APP_TOKEN_SECRET).getDecodedData());
    }

    @Override
    public void setBlockedTags(List<String> tags) {
        if (tags == null) {
            throw new IllegalArgumentException("请提供完整的屏蔽标签列表");
        }
        // 完整提交选择，不能通过过滤无效项把错误输入变成清空请求。
        JsonArray selection = new JsonArray();
        for (String tag : tags) {
            if (StringUtils.isBlank(tag)) {
                throw new IllegalArgumentException("屏蔽标签不能为空");
            }
            selection.add(tag);
        }
        JsonObject payload = new JsonObject();
        payload.add("tags", selection);
        HttpUrl url = newHttpUrlBuilder().addPathSegment(JmConstants.API_TAG_BLOCK).build();
        RequestBody body = RequestBody.create(payload.toString(), MediaType.get("application/json"));
        JsonObject data = ApiParser.parseActionData(executePostRequest(url, body).getDecodedData(), "保存标签屏蔽设置");
        // 保存屏蔽设置必须收到明确的成功状态，不能只依赖外层响应码。
        if (!data.has("status") || data.get("status").isJsonNull()) {
            throw new ResponseException("无法确认保存标签屏蔽设置成功");
        }
    }

    /**
     * 更新收藏标签（内部公共实现）。
     *
     * @param type 操作类型："add" 或 "remove"
     * @param tags 标签名称列表
     * @throws ResponseException 服务器返回 status != "ok" 时
     */
    private void updateFavoriteTags(String type, List<String> tags) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TAGS_FAVORITE_UPDATE)
                .build();
        RequestBody formBody = new FormBody.Builder()
                .add("type", type)
                .add("tags", String.join(",", tags))
                .build();
        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            String decodedData = jmApiResponse.getDecodedData();
            JsonObject jsonObject = JsonParser.parseString(decodedData).getAsJsonObject();
            String status = jsonObject.has("status") && !jsonObject.get("status").isJsonNull()
                    ? jsonObject.get("status").getAsString() : "";
            if (!"ok".equals(status)) {
                String msg = jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()
                        ? jsonObject.get("msg").getAsString() : "";
                throw new ResponseException(msg);
            }
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse update tags favorite response", e);
        }
    }

    @Override
    public JmCategoryList getCategoriesList() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CATEGORIES_LIST)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseCategoryList(jmApiResponse.getDecodedData());
    }

    @Override
    public void toggleAlbumFavorite(String albumId, String folderId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_FAVORITE)
                .build();

        // Toggle 操作：POST { aid }，服务端自动判定收藏/取消收藏
        RequestBody formBody = new FormBody.Builder()
                .add("aid", albumId)
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            JsonObject jsonObject = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();

            String status = "";
            if (jsonObject.has("status") && !jsonObject.get("status").isJsonNull()) {
                status = jsonObject.get("status").getAsString();
            }

            if (!"ok".equalsIgnoreCase(status)) {
                String msg = "";
                if (jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()) {
                    msg = jsonObject.get("msg").getAsString();
                }
                throw new ResponseException("Failed to toggle favorite: " + msg);
            }
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse 'toggle favorite' response", e);
        }

        // 更新缓存
        JmAlbum jmAlbum = getCachedJmAlbum(albumId);
        if (jmAlbum != null) {
            JmAlbum album = new JmAlbum(
                    jmAlbum.getId(),
                    jmAlbum.getTitle(),
                    jmAlbum.getDescription(),
                    jmAlbum.getScrambleId(),
                    jmAlbum.getAddTime(),
                    jmAlbum.getPageCount(),
                    jmAlbum.getLikes(),
                    jmAlbum.getViews(),
                    jmAlbum.getCommentCount(),
                    jmAlbum.getImage(),
                    jmAlbum.getCategory(),
                    jmAlbum.getSubCategory(),
                    jmAlbum.getAuthors(),
                    jmAlbum.getWorks(),
                    jmAlbum.getActors(),
                    jmAlbum.getTags(),
                    jmAlbum.getRelatedAlbums(),
                    jmAlbum.getPhotoMetas(),
                    jmAlbum.getSeriesId(),
                    jmAlbum.getRealLink(),
                    !jmAlbum.isFavorite(),
                    jmAlbum.isLiked(),
                    jmAlbum.isAids(),
                    jmAlbum.getImages(),
                    jmAlbum.getPrice(),
                    jmAlbum.getPurchased()
            );
            cacheJmAlbum(album);
        }
    }

    // == 小说子系统实现 ==

    @Override
    public JmNovelPage getNovelList(OrderBy order, TimeOption timeOption) {
        // 缺少参数时使用默认值
        if (order == null) {
            order = OrderBy.LATEST;
        }
        if (timeOption == null) {
            timeOption = TimeOption.ALL;
        }
        if (order == OrderBy.OLDEST) {
            throw new IllegalArgumentException("Order can not be 'old'");
        }
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_LIST)
                .addQueryParameter("o", order.getValue())
                .addQueryParameter("t", timeOption.getValue())
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNovelPage(jmApiResponse.getDecodedData());
    }

    @Override
    public JmNovelDetail getNovelDetail(String novelId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_DETAIL)
                .addQueryParameter("nid", novelId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNovelDetail(jmApiResponse.getDecodedData());
    }

    @Override
    public JmNovelChapter getNovelChapter(String chapterId, String lang) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_CHAPTERS)
                .addQueryParameter("ncid", chapterId)
                .addQueryParameter("lang", lang)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNovelChapter(jmApiResponse.getDecodedData());
    }

    @Override
    public JmNovelPage searchNovels(String searchQuery) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_SEARCH)
                .addQueryParameter("search_query", searchQuery)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNovelPage(jmApiResponse.getDecodedData());
    }

    @Override
    public void toggleNovelLike(String novelId) {
        doToggleLike(novelId, "novel");
    }

    @Override
    public JmComment postNovelComment(String novelId, String commentText, String chapterId) {
        return doPostNovelComment(novelId, commentText, null, chapterId);
    }

    @Override
    public JmComment replyToNovelComment(String novelId, String commentText, String parentCommentId, String chapterId) {
        return doPostNovelComment(novelId, commentText, parentCommentId, chapterId);
    }

    private JmComment doPostNovelComment(String novelId, String commentText, String parentCommentId, String chapterId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COMMENT)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("nid", novelId)
                .add("comment", commentText);
        if (parentCommentId != null && !parentCommentId.isEmpty()) {
            formBuilder.add("comment_id", parentCommentId);
        }
        if (chapterId != null && !chapterId.isEmpty()) {
            formBuilder.add("ncid", chapterId);
        }

        JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
        return ApiParser.parseCommentSubmitResult(
                jmApiResponse.getDecodedData(), novelId, commentText,
                getLoggedInUserName() != null ? getLoggedInUserName() : "");
    }

    @Override
    public void toggleNovelFavorite(String novelId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_FAVORITES)
                .build();

        // Toggle 操作：POST { nid }，服务端自动判定收藏/取消收藏
        RequestBody formBody = new FormBody.Builder()
                .add("nid", novelId)
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            JsonObject jsonObject = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();

            String status = "";
            if (jsonObject.has("status") && !jsonObject.get("status").isJsonNull()) {
                status = jsonObject.get("status").getAsString();
            }

            if (!"ok".equalsIgnoreCase(status)) {
                String msg = "";
                if (jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()) {
                    msg = jsonObject.get("msg").getAsString();
                }
                throw new ResponseException("Failed to toggle novel favorite: " + msg);
            }
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse 'toggle novel favorite' response", e);
        }
    }

    @Override
    public JmNovelFavoritePage getNovelFavorites(FavoriteQuery query) {
        HttpUrl.Builder url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_FAVORITES)
                .addQueryParameter("page", String.valueOf(query.getPage()))
                .addQueryParameter("o", query.getOrderBy().getValue());
        if (query.getFolderId() != 0) {
            url.addQueryParameter("folder_id", String.valueOf(query.getFolderId()));
        }

        JmApiResponse jmApiResponse = executeGetRequest(url.build(), JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNovelFavoritePage(jmApiResponse.getDecodedData(), query);
    }

    @Override
    public JmFavoriteFolderResult manageNovelFavoriteFolder(FavoriteFolderType type, String folderId, String folderName, String novelId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_EDIT_NOVEL_FAVORITES)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("type", type.getValue());
        if (folderId != null && !folderId.isEmpty()) {
            formBuilder.add("folder_id", folderId);
        }
        if (folderName != null && !folderName.isEmpty()) {
            formBuilder.add("folder_name", folderName);
        }
        if (novelId != null && !novelId.isEmpty()) {
            formBuilder.add("nid", novelId);
        }

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
            return ApiParser.parseFavoriteFolderResult(jmApiResponse.getDecodedData());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse manage novel favorite folder response", e);
        }
    }

    @Override
    @Deprecated
    public Map buyNovelChapter(String chapterId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOVEL_COIN_BUY)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("id", chapterId)
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse buy novel chapter response", e);
        }
    }

    // == 创作者子系统实现 ==

    @Override
    public JmCreatorPage getCreatorAuthors(int page, String searchQuery) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CREATOR_AUTHOR)
                .addQueryParameter("page", String.valueOf(page));
        if (searchQuery != null && !searchQuery.isEmpty()) {
            urlBuilder.addQueryParameter("search_query", searchQuery);
        }

        JmApiResponse jmApiResponse = executeGetRequest(urlBuilder.build(), JmConstants.APP_TOKEN_SECRET);
        // 响应格式: {status, data: {total, content}}
        try {
            JsonObject root = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();
            String innerData = root.getAsJsonObject("data").toString();
            return ApiParser.parseCreatorPage(innerData);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse creator author list response", e);
        }
    }

    @Override
    public JmCreatorWorkPage getCreatorWorks(int page, String searchValue, String lang, String source) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CREATOR_WORK)
                .addQueryParameter("page", String.valueOf(page));
        if (searchValue != null && !searchValue.isEmpty()) {
            urlBuilder.addQueryParameter("search_value", searchValue);
        }
        if (lang != null && !lang.isEmpty()) {
            urlBuilder.addQueryParameter("lang", lang);
        }
        if (source != null && !source.isEmpty()) {
            urlBuilder.addQueryParameter("source", source);
        }

        JmApiResponse jmApiResponse = executeGetRequest(urlBuilder.build(), JmConstants.APP_TOKEN_SECRET);
        // 响应格式: {"status":200, "data":{content, total, filters}}
        try {
            JsonObject root = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();
            String innerData = root.getAsJsonObject("data").toString();
            return ApiParser.parseCreatorWorkPage(innerData);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse creator work list response", e);
        }
    }

    @Override
    public JmCreatorAuthorWorksPage getCreatorAuthorWorks(String creatorId, String language, String source, int page) {
        HttpUrl.Builder urlBuilder = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CREATOR_WORK_DETAIL)
                // APK 用的参数名是 "id" 不是 "creatorId"
                .addQueryParameter("id", creatorId)
                .addQueryParameter("page", String.valueOf(page));
        if (language != null && !language.isEmpty()) {
            // APK 用的是 "lang" 不是 "language"
            urlBuilder.addQueryParameter("lang", language);
        }
        if (source != null && !source.isEmpty()) {
            urlBuilder.addQueryParameter("source", source);
        }

        JmApiResponse jmApiResponse = executeGetRequest(urlBuilder.build(), JmConstants.APP_TOKEN_SECRET);
        // APK 响应路径: e.data.data
        try {
            JsonObject root = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();
            if (root.has("error")) {
                return new JmCreatorAuthorWorksPage("", "", "", "", "", List.of(), List.of(), Map.of("error", root.get("error").getAsString()));
            }
            return ApiParser.parseCreatorAuthorWorksPage(root.getAsJsonObject("data").toString());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse creator author works response", e);
        }
    }

    @Override
    public JmCreatorWorkInfo getCreatorWorkInfo(String workId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CREATOR_WORK_INFO)
                .addQueryParameter("id", workId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        try {
            JsonObject root = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();
            return ApiParser.parseCreatorWorkInfo(root.getAsJsonObject("data").toString());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse creator work info response", e);
        }
    }

    @Override
    public JmCreatorWorkDetail getCreatorWorkDetail(String workId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_CREATOR_WORK_INFO_DETAIL)
                .addQueryParameter("id", workId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        try {
            return ApiParser.parseCreatorWorkDetail(jmApiResponse.getDecodedData());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse creator work detail response", e);
        }
    }

    // == 通知系统实现 ==

    @Override
    public JmNotificationPage getNotifications() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOTIFICATIONS)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseNotificationPage(jmApiResponse.getDecodedData());
    }

    @Override
    public void markNotification(String id, int read) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOTIFICATIONS)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("id", id)
                .add("read", String.valueOf(read))
                .build();

        executePostRequest(url, formBody);
    }

    @Override
    public Map getUnreadCount() {
        HttpUrl url = newHttpUrlBuilder()
                .addEncodedPathSegments(JmConstants.API_NOTIFICATIONS_UNREAD)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
    }

    @Override
    public boolean getAlbumSertracking(String id) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOTIFICATIONS_SERTRACK)
                .addQueryParameter("id", id)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        // 追踪状态直接返回布尔值，无需解密
        Object data = jmApiResponse.getJson().get("data");
        if (data instanceof Boolean tracking) {
            return tracking;
        }
        throw new ParseResponseException("Invalid album tracking status");
    }

    @Override
    public void setAlbumSertracking(String id) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOTIFICATIONS_SERTRACK)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("id", id)
                .build();

        executePostRequest(url, formBody);
    }

    @Override
    public JmTrackingPage getAlbumTrackingList(int page) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_NOTIFICATIONS_TRACK_LIST)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("page", String.valueOf(page))
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            return ApiParser.parseTrackingPage(jmApiResponse.getDecodedData());
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to get tracking list", e);
        }
    }

    // == 任务/硬币系统实现 ==

    @Override
    public JmTaskList getTasks(String type, String filter) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TASKS_LIST)
                .addQueryParameter("type", type)
                .addQueryParameter("filter", filter)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseTaskList(jmApiResponse.getDecodedData());
    }

    @Override
    @Deprecated
    public Map claimTask(Map<String, String> body) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TASKS_LIST)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder();
        if (body != null) {
            body.forEach(formBuilder::add);
        }

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to claim task", e);
        }
    }

    @Override
    @Deprecated
    public Map getCoinBuyList(Map<String, String> body) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_TASKS_BUY_LIST)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder();
        if (body != null) {
            body.forEach(formBuilder::add);
        }

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to get coin buy list", e);
        }
    }

    @Override
    @Deprecated
    public Map buyComicWithCoin(String comicId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COIN_BUY_COMICS)
                .build();

        RequestBody formBody = new FormBody.Builder()
                .add("id", comicId)
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBody);
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to buy comic with coin", e);
        }
    }

    @Override
    @Deprecated
    public Map chargeCoins() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_COIN_BUY_CHARGE)
                .build();

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, new FormBody.Builder().build());
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to charge coins", e);
        }
    }

    @Override
    @Deprecated
    public Map setAdFree(Map<String, String> body) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_AD_FREE)
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder();
        if (body != null) {
            body.forEach(formBuilder::add);
        }

        try {
            JmApiResponse jmApiResponse = executePostRequest(url, formBuilder.build());
            return JsonUtils.fromJson(jmApiResponse.getDecodedData(), Map.class);
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to set ad free", e);
        }
    }

    // == 签到系统实现 ==

    @Override
    public JmDailyCheckInStatus getDailyCheckInStatus(String userId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_DAILY)
                .addQueryParameter("user_id", userId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseDailyStatus(jmApiResponse.getDecodedData());
    }

    @Override
    public JmDailyCheckInResult doDailyCheckin(String userId, int dailyId) {
        return submitCheckin(userId, dailyId, null);
    }

    @Override
    public JmDailyCheckInResult doMakeupCheckin(String userId, int dailyId, LocalDate date) {
        Objects.requireNonNull(date, "请指定补签日期");
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new IllegalArgumentException("补签日期的年份必须在 1 至 9999 之间");
        }
        return submitCheckin(userId, dailyId, date);
    }

    /**
     * 今日签到省略 date，补签使用完整的 ISO 日历日期。
     */
    private JmDailyCheckInResult submitCheckin(String userId, int dailyId, LocalDate date) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_DAILY_CHECK)
                .build();

        FormBody.Builder form = new FormBody.Builder()
                .add("user_id", userId)
                .add("daily_id", String.valueOf(dailyId));
        if (date != null) {
            form.add("date", date.toString());
        }
        JmApiResponse jmApiResponse = executePostRequest(url, form.build());
        return ApiParser.parseDailyCheckInResult(jmApiResponse.getDecodedData());
    }

    @Override
    public List<JmDailyCheckInOption> getDailyCheckInOptions(String userId) {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_DAILY_LIST)
                .addQueryParameter("user_id", userId)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        if (jmApiResponse.getJson().get("data") == null) {
            throw new ParseResponseException("签到年份选项响应缺少 data");
        }
        return ApiParser.parseDailyCheckInOptions(jmApiResponse.getDecodedData());
    }

    @Override
    public List<JmDailyCheckInMonth> filterDailyCheckInList(String filter) {
        if (StringUtils.isBlank(filter)) {
            throw new IllegalArgumentException("签到年份筛选条件不能为空");
        }
        HttpUrl url = newHttpUrlBuilder()
                .addEncodedPathSegments(JmConstants.API_DAILY_LIST_FILTER)
                .build();

        FormBody form = new FormBody.Builder().add("data", filter).build();
        JmApiResponse jmApiResponse = executePostRequest(url, form);
        // 未登录和年份无匹配时都可能返回 data=null，不能据此认定历史为空或会话失效。
        if (jmApiResponse.getJson().get("data") == null) {
            throw new ParseResponseException("签到月份列表响应缺少 data");
        }
        return ApiParser.parseDailyCheckInMonths(jmApiResponse.getDecodedData());
    }

    // == 每周必看系统实现 ==

    @Override
    public JmWeeklyPicksList getWeeklyPicksList() {
        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_WEEK)
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseWeeklyList(jmApiResponse.getDecodedData());
    }

    @Override
    public JmWeeklyPicksDetail getWeeklyPicksDetail(String categoryId, String type, int page) {
        Objects.requireNonNull(categoryId, "请指定期数 ID 或使用空字符串获取最新一期");
        if (StringUtils.isBlank(type) || page < 1) {
            throw new IllegalArgumentException("每周必看的分栏不能为空，页码必须从 1 开始");
        }
        HttpUrl url = newHttpUrlBuilder()
                .addEncodedPathSegments(JmConstants.API_WEEK_FILTER_LIST)
                .addQueryParameter("id", categoryId)
                .addQueryParameter("type", type)
                .addQueryParameter("page", String.valueOf(page))
                .build();

        JmApiResponse jmApiResponse = executeGetRequest(url, JmConstants.APP_TOKEN_SECRET);
        return ApiParser.parseWeeklyDetail(jmApiResponse.getDecodedData(), page);
    }

    // == 辅助方法 ==

    /**
     * 点赞/取消点赞的底层实现，共享端点 /like。
     * <p>
     * 两级校验：
     * 第一级 - executePostRequest → requireSuccess() 校验外层 code == 200
     * 第二级 - 解密 data 中校验 status == "success"
     *
     * @param id       资源ID（本子ID 或 小说ID）
     * @param likeType 类型标识，本子传 null，小说传 "novel"
     * @throws ResponseException 第一级校验失败（requireSuccess）或第二级业务失败时
     */
    private void doToggleLike(String id, String likeType) {
        FormBody.Builder builder = new FormBody.Builder().add("id", id);
        if (likeType != null) {
            builder.add("like_type", likeType);
        }

        HttpUrl url = newHttpUrlBuilder()
                .addPathSegment(JmConstants.API_LIKE)
                .build();

        try {
            // 第一级校验：外层 code == 200，在 executePostRequest → requireSuccess() 内完成
            JmApiResponse jmApiResponse = executePostRequest(url, builder.build());

            // 解密后的 data = { code: 200, msg: "...", status: "success" }
            // 内层 code 与 status 语义重叠，仅校验 status 即可
            JsonObject jsonObject = JsonParser.parseString(jmApiResponse.getDecodedData()).getAsJsonObject();

            String status = jsonObject.has("status") && !jsonObject.get("status").isJsonNull()
                    ? jsonObject.get("status").getAsString() : "";

            // 第二级校验：status == "success"
            if (!"success".equalsIgnoreCase(status)) {
                String msg = jsonObject.has("msg") && !jsonObject.get("msg").isJsonNull()
                        ? jsonObject.get("msg").getAsString() : "";
                throw new ResponseException("Failed to toggle like: status=" + status + ", msg=" + msg);
            }
        } catch (JsonSyntaxException | JsonIOException e) {
            throw new ParseResponseException("Failed to parse toggle like response", e);
        }

        if (likeType == null) {
            // 更新缓存
            JmAlbum jmAlbum = getCachedJmAlbum(id);
            if (jmAlbum != null) {
                JmAlbum album = new JmAlbum(
                        jmAlbum.getId(),
                        jmAlbum.getTitle(),
                        jmAlbum.getDescription(),
                        jmAlbum.getScrambleId(),
                        jmAlbum.getAddTime(),
                        jmAlbum.getPageCount(),
                        jmAlbum.getLikes(),
                        jmAlbum.getViews(),
                        jmAlbum.getCommentCount(),
                        jmAlbum.getImage(),
                        jmAlbum.getCategory(),
                        jmAlbum.getSubCategory(),
                        jmAlbum.getAuthors(),
                        jmAlbum.getWorks(),
                        jmAlbum.getActors(),
                        jmAlbum.getTags(),
                        jmAlbum.getRelatedAlbums(),
                        jmAlbum.getPhotoMetas(),
                        jmAlbum.getSeriesId(),
                        jmAlbum.getRealLink(),
                        jmAlbum.isFavorite(),
                        !jmAlbum.isLiked(),
                        jmAlbum.isAids(),
                        jmAlbum.getImages(),
                        jmAlbum.getPrice(),
                        jmAlbum.getPurchased()
                );
                cacheJmAlbum(album);
            }
        }
    }

    private JmApiResponse executeGetRequest(HttpUrl url, String secret) {
        return executeApiRequest(url, null, secret);
    }

    private JmApiResponse executePostRequest(HttpUrl url, RequestBody body) {
        return executeApiRequest(url, body, JmConstants.APP_TOKEN_SECRET);
    }

    /**
     * 首次请求与续登后的单次重放分别持有独立的 Cookie 和登录版本。
     */
    private JmApiResponse executeApiRequest(HttpUrl url, RequestBody body, String secret) {
        RecoveryRound round;
        OkHttpClient client;
        LoginCookies cookies;
        long change;
        synchronized (this) {
            round = binding != null && !binding.closed ? binding.round : null;
            url = resolveRequestUrl(url);
            change = authChange;
            cookies = sessionCookies(url, null, false);
            client = sessionClient(url, cookies, null);
        }
        JmApiResponse response;
        try {
            response = sendApiRequest(client, url, body, secret);
        } catch (RecoveryRevokedException revoked) {
            ResponseException changed = new ResponseException("Session changed before request could be sent");
            // 首次发送只检查登录版本。若原绑定仍有效，版本变化只能来自该绑定的成功续登。
            if (round == null || cookies.wasSent()) throw changed;
            return sendAfterRecovery(url, body, secret, round.owner, changed);
        }
        ResponseException expired;
        try {
            response.requireSuccess();
            commitResponseCookies(client, change, null);
            return response;
        } catch (ResponseException failure) {
            if (!response.isLoginRequired()) throw failure;
            expired = loginRequired(response, change);
        }
        String host = response.<Response>getRawResponse().request().url().host();
        if (round == null || !round.recover(host)) throw expired;
        return sendAfterRecovery(url, body, secret, round.owner, expired);
    }

    /**
     * 按原绑定续登后的地址和凭据发送一次，供首次出站前遇到续登及收到登录失效响应的请求共用。
     * 授权被撤销或版本再次变化时保留原错误，不再重建请求。
     */
    private JmApiResponse sendAfterRecovery(HttpUrl url, RequestBody body, String secret, Binding owner,
                                            ResponseException originalFailure) {
        OkHttpClient client;
        long change;
        synchronized (this) {
            if (!owner.isCurrent()) throw originalFailure;
            url = url.newBuilder().scheme(loginUrl.scheme()).host(loginUrl.host()).port(loginUrl.port()).build();
            change = authChange;
            client = sessionClient(url, sessionCookies(url, owner, false), owner);
        }
        JmApiResponse retry;
        try {
            retry = sendApiRequest(client, url, body, secret);
        } catch (RecoveryRevokedException revoked) {
            throw originalFailure;
        }
        try {
            retry.requireSuccess();
        } catch (ResponseException failure) {
            if (retry.isLoginRequired()) throw loginRequired(retry, change);
            throw failure;
        }
        commitResponseCookies(client, change, owner);
        return retry;
    }

    /**
     * 撤下本次请求对应的失效令牌。迟到的失败不能撤下续登刚取得的新令牌。
     */
    private synchronized ResponseException loginRequired(JmApiResponse response, long change) {
        if (change == authChange && loginUrl != null
                && sameOrigin(loginUrl, response.<Response>getRawResponse().request().url())) {
            jwt = null;
        }
        return new ResponseException("請先登入會員（登录状态无效，请重新登录）", response.getHttpCode());
    }

    /**
     * 只接收本轮会话的成功响应，避免换号或再次续登后被迟到的 Cookie 覆盖。
     */
    private synchronized void commitResponseCookies(OkHttpClient client, long change, Binding owner) {
        if (authChange != change || owner != null && !owner.isCurrent()) return;
        ((LoginCookies) client.cookieJar()).commitTo(httpClient.cookieJar());
    }

    /**
     * 在发出请求前终止已被换号、切线或撤销授权取代的调用。
     */
    private static final class RecoveryRevokedException extends RuntimeException {
    }

    /**
     * 按规范化的协议、主机和端口判断两个请求是否同源。
     */
    static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.port() == second.port() && first.scheme().equals(second.scheme()) && first.host().equals(second.host());
    }

    /**
     * 请求签名和响应解密共用本次请求的时间戳。
     */
    private Request buildApiRequest(HttpUrl url, RequestBody body, String secret, String timestamp) {
        String[] token = JmCryptoTool.generateToken(timestamp, secret, body == null ? "" : JmConstants.APP_VERSION);
        Request.Builder builder = body == null ? getGetRequestBuilder(url) : getPostRequestBuilder(url, body);
        return addAppHeader(builder, token[0], token[1]).build();
    }

    /**
     * 为一次 API 调用绑定会话。应用拦截器位于自动选线之后，每次尝试以实际目标为源；
     * 网络拦截器逐跳核对授权，只有原 API 路径与登录源、AVS 同时匹配才附加 Bearer。
     * 登录、注销及已授权的续登和重放禁止跨源跳转，普通请求跨源时不共享 Cookie。
     */
    private OkHttpClient sessionClient(HttpUrl url, LoginCookies cookies, Binding authorization) {
        boolean login = url.encodedPath().equals("/" + JmConstants.API_LOGIN);
        boolean logout = url.encodedPath().equals("/" + JmConstants.API_MEMBER_LOGOUT);
        boolean strict = login || logout || authorization != null;
        boolean follow = httpClient.followRedirects();
        long change = authChange;
        String bearer = !login && loginUrl != null && sameOrigin(loginUrl, url) ? jwt : null;
        String avs = loginAvs;
        return httpClient.newBuilder().cookieJar(cookies).followSslRedirects(false)
                .connectionSpecs(httpClient.connectionSpecs().stream().filter(ConnectionSpec::isTls).collect(Collectors.toList()))
                .addInterceptor(chain -> {
                    HttpUrl actual = chain.request().url();
                    if (!actual.isHttps() || actual.port() != url.port()) {
                        throw new NetworkException("API request requires the selected HTTPS port");
                    }
                    if (JmConstants.PLACEHOLDER_HOST.equals(url.host())) {
                        // 自动选线只替换主机，尚未解析的占位地址不能接收登录表单。
                        domainManager.requireCandidateDomain(actual.host());
                    } else if (!sameOrigin(url, actual)) {
                        throw new NetworkException("API request was routed to a different origin");
                    }
                    synchronized (this) {
                        if (!logout && change != authChange) throw new RecoveryRevokedException();
                        cookies.beginAttempt(actual);
                    }
                    return chain.proceed(chain.request());
                })
                .addNetworkInterceptor(chain -> {
                    boolean attach;
                    synchronized (this) {
                        if (!logout && (authChange != change || authorization != null && !authorization.isCurrent())) {
                            throw new RecoveryRevokedException();
                        }
                        attach = bearer != null && (logout || bearer.equals(jwt));
                    }
                    Request request = chain.request();
                    HttpUrl target = request.url();
                    if (strict && !cookies.sameOrigin(target)) {
                        throw new NetworkException("Session request was routed to a different origin");
                    }
                    if (attach && sameOrigin(url, target) && url.encodedPath().equals(target.encodedPath())
                            && request.header("Authorization") == null && matchesAvs(request, avs)) {
                        request = request.newBuilder().header("Authorization", "Bearer " + bearer).build();
                    }
                    cookies.markSent();
                    Response response = chain.proceed(request);
                    String location = response.header("Location");
                    if (strict && follow && response.isRedirect() && location != null) {
                        HttpUrl next = target.resolve(location);
                        // 普通登录和注销遇到降级时由 followSslRedirects(false) 保留原 3xx 响应。
                        if (next != null && (next.isHttps() || authorization != null) && !sameOrigin(target, next)) {
                            response.close();
                            throw new NetworkException("Cross-origin redirect during session request");
                        }
                    }
                    return response;
                }).build();
    }

    /**
     * 按 OkHttp 实际准备发送的 Cookie 校验身份，拒绝缺失、替换或互相冲突的 AVS。
     */
    private static boolean matchesAvs(Request request, String avs) {
        boolean found = false;
        for (String header : request.headers("Cookie")) {
            for (String entry : header.split(";")) {
                String pair = entry.trim();
                if (!pair.startsWith("AVS=")) continue;
                if (!pair.substring(4).equals(avs)) return false;
                found = true;
            }
        }
        return found;
    }

    /**
     * 使用本次调用独立的时间戳签名并读取响应。
     */
    private JmApiResponse sendApiRequest(OkHttpClient client, HttpUrl url, RequestBody body, String secret) {
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        Request request = buildApiRequest(url, body, secret, timestamp);
        return executeApiCall(client.newCall(request), timestamp);
    }

    /**
     * 在释放底层响应前读完正文，业务层可继续校验并解密响应。
     */
    private static JmApiResponse executeApiCall(Call call, String timestamp) {
        try (Response response = call.execute()) {
            JmApiResponse result = new JmApiResponse(response, timestamp);
            result.getContent();
            return result;
        } catch (IOException e) {
            throw new NetworkException("Request failed due to I/O error", e);
        } catch (UncheckedIOException e) {
            throw new NetworkException("Failed to read API response", e.getCause());
        }
    }

    private HttpUrl resolveRequestUrl(HttpUrl url) {
        String host = requestHost();
        if (JmConstants.PLACEHOLDER_HOST.equals(host) || host.equals(url.host())) {
            return url;
        }
        return url.newBuilder().host(host).build();
    }

    /**
     * 给请求添加禁漫 API 认证头（token + token param）。
     *
     * @param builder Request.Builder
     * @param token1  认证令牌
     * @param token2  令牌参数
     */
    private Request.Builder addAppHeader(Request.Builder builder, String token1, String token2) {
        return builder
                .header(JmConstants.APP_HEADER_TOKEN, token1)
                .header(JmConstants.APP_HEADER_TOKEN_PARAM, token2);
    }

    @Override
    protected DomainProbe createDomainProbe() {
        return createDomainProbe(JmConstants.API_SETTING);
    }
}
