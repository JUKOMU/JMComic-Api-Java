import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import io.github.jukomu.jmcomic.api.enums.ClientType;
import io.github.jukomu.jmcomic.api.exception.JmComicException;
import io.github.jukomu.jmcomic.api.exception.NetworkException;
import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import io.github.jukomu.jmcomic.api.exception.ResourceNotFoundException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.core.client.AbstractJmClient;
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient;
import io.github.jukomu.jmcomic.core.client.impl.JmHtmlClient;
import io.github.jukomu.jmcomic.core.config.JmConfiguration;
import io.github.jukomu.jmcomic.core.net.OkHttpBuilder;
import okhttp3.OkHttpClient;
import okhttp3.Response;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 每个进程只检测一种客户端。标准输出是与调度器之间的私有管道，
 * results 仅含固定原因码，samples 只供本轮网页复核使用。
 */
public final class StatusProbe {
    record Result(String outcome, String checkedAt, Long latencyMs) {}

    final Map<String, Result> results = new LinkedHashMap<>();
    final Map<String, String> samples = new LinkedHashMap<>();
    private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
    private String stop;
    private boolean measuring;
    private boolean signedIn;

    public static void main(String[] args) throws InterruptedException {
        StatusProbe probe = new StatusProbe();
        ClientType type = ClientType.valueOf(args[0]);
        boolean account = Boolean.parseBoolean(args[1]);
        boolean heavy = Boolean.parseBoolean(args[2]);
        try (AbstractJmClient client = probe.createClient(type)) {
            try {
                client.initializeAsync().get(75, TimeUnit.SECONDS);
                probe.measuring = true;
                new Checks(probe, client).run(account, heavy);
            } catch (ExecutionException | TimeoutException e) {
                probe.stop = "initialization";
            }
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("results", probe.results);
        report.put("samples", probe.samples);
        report.put("stop", probe.stop);
        System.out.println(new Gson().toJson(report));
    }

    private AbstractJmClient createClient(ClientType type) {
        JmConfiguration config = new JmConfiguration.Builder()
                .clientType(type).cacheSize(0).domainProbeIntervalMs(0).retryTimes(0)
                .timeout(Duration.ofSeconds(12)).imageTimeout(Duration.ofSeconds(15))
                .closeTimeoutMs(5000).build();
        OkHttpBuilder.HttpClientContext context = OkHttpBuilder.build(config);
        // 在 SDK 的重试拦截器处理 403 之前识别受限响应，避免误作网络错误再复测。
        OkHttpClient http = context.getClient().newBuilder()
                .callTimeout(Duration.ofSeconds(20))
                .addInterceptor(chain -> {
                    if (measuring && stopped()) {
                        throw new IOException("Probe stopped");
                    }
                    var url = chain.request().url();
                    if (measuring && type == ClientType.HTML && url.isHttps()
                            && !url.toString().equals(samples.get("image"))) {
                        // 复核沿用 SDK 本轮选择的站点。账号只交给实际处理登录的站点。
                        samples.putIfAbsent("site", url.host());
                        if ("/login".equals(url.encodedPath()) && "POST".equals(chain.request().method())) {
                            samples.put("loginSite", url.host());
                        }
                    }
                    Response response = chain.proceed(chain.request());
                    try {
                        if (measuring && restricted(response)) {
                            stop = "restricted";
                            throw new IOException("Access restricted");
                        }
                        return response;
                    } catch (IOException e) {
                        response.close();
                        throw e;
                    }
                }).build();
        return type == ClientType.API
                ? new JmApiClient(config, http, context.getCookieManager(), context.getDomainManager())
                : new JmHtmlClient(config, http, context.getCookieManager(), context.getDomainManager());
    }

    private static boolean restricted(Response response) throws IOException {
        if (response.code() == 403 || response.code() == 429
                || "challenge".equalsIgnoreCase(response.header("cf-mitigated"))) {
            return true;
        }
        if (!response.header("Content-Type", "").startsWith("text/html")) {
            return false;
        }
        String prefix = response.peekBody(8192).string();
        return prefix.contains("<title>Just a moment...</title>") || prefix.contains("window._cf_chl_opt");
    }

    boolean stopped() {
        if (stop == null && System.nanoTime() >= deadline) {
            stop = "budget";
        }
        return stop != null;
    }

    void skip(String method, String reason) {
        if (!stopped()) {
            results.put(method, new Result(reason, Instant.now().toString(), null));
        }
    }

    /**
     * 每个方法每轮只保留一条记录及对应复核样本。后续目录查询不能覆盖已有成功，
     * 所有样本都未通过时优先保留实际调用错误，避免把网络或解析异常误报成样本失效。
     */
    <T> T candidate(String method, String id, Supplier<T> request, Predicate<T> valid) {
        if (stopped()) return null;
        Result previous = results.get(method);
        T value = check(method, request, valid);
        Result current = results.get(method);
        if (previous != null && ("ok".equals(previous.outcome())
                || ("sample".equals(current.outcome()) && !"sample".equals(previous.outcome())))) {
            results.put(method, previous);
        } else if (current != null) {
            samples.put(method, id);
        }
        return value;
    }

    /** 依赖项只能使用通过业务校验的数据。SDK 抛出的正文、URL 和原始异常均不进入报告。 */
    <T> T check(String method, Supplier<T> request, Predicate<T> valid) {
        return check(method, request, valid, "invalid");
    }

    <T> T check(String method, Supplier<T> request, Predicate<T> valid, String invalidReason) {
        if (stopped()) {
            return null;
        }
        long start = System.nanoTime();
        T value = null;
        String outcome;
        try {
            value = request.get();
            if (value == null) {
                outcome = "invalid";
            } else {
                outcome = valid.test(value) ? "ok" : invalidReason;
            }
        } catch (ResourceNotFoundException e) {
            outcome = "sample";
        } catch (NetworkException e) {
            outcome = "network";
        } catch (ParseResponseException | JsonParseException | NumberFormatException e) {
            outcome = "parse";
        } catch (ResponseException e) {
            outcome = responseOutcome(method, e);
            if (signedIn && "auth".equals(outcome)) {
                // 登录后只剩账号及书库查询，失去会话时不再连续请求受保护页面。
                stop = "auth";
            }
        } catch (JmComicException e) {
            outcome = "response";
        }
        if (stop != null) {
            outcome = stop;
            // 固定 CDN 的限制仅适用于图片请求，后续站点查询不使用该域名。
            if ("fetchImageBytes".equals(method) && "restricted".equals(stop)) {
                stop = null;
            }
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        results.put(method, new Result(outcome, Instant.now().toString(), elapsed));
        if ("login".equals(method)) signedIn = "ok".equals(outcome);
        return "ok".equals(outcome) ? value : null;
    }

    private static String responseOutcome(String method, ResponseException error) {
        if (error.getErrorCode() == 401 || "请先登录网页端".equals(error.getMessage())
                || "請先登入會員（登录状态无效，请重新登录）".equals(error.getMessage())) {
            return "auth";
        }
        return "login".equals(method) ? "login_rejected" : "response";
    }
}
