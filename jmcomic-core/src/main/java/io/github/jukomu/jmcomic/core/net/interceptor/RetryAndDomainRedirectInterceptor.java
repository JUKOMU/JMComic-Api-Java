package io.github.jukomu.jmcomic.core.net.interceptor;

import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.net.provider.JmDomainManager;
import okhttp3.*;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * @author JUKOMU
 * @Description: 一个OkHttp拦截器，负责实现核心的重试和域名动态切换逻辑
 * 这个拦截器是有状态的，因为它持有一个 JmDomainManager 实例
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class RetryAndDomainRedirectInterceptor implements Interceptor {

    private static final Logger logger = LoggerFactory.getLogger(RetryAndDomainRedirectInterceptor.class);
    private static final String TRANSIENT_MYSQL_ERROR = "Could not connect to mysql!";
    private static final long ERROR_RESPONSE_PEEK_BYTES = 1024L;
    private final JmDomainManager domainManager;
    private final int maxRetriesPerRequest;

    public RetryAndDomainRedirectInterceptor(int maxRetries, JmDomainManager domainManager) {
        this.maxRetriesPerRequest = maxRetries;
        this.domainManager = domainManager;
    }

    /**
     * 派生用于指定线路的单次请求客户端，沿用原有请求头、代理、连接池和调度器。
     * 探活和初始化自行判断线路是否可用，业务重试、超时覆盖及成功计数均不参与。
     *
     * @param client 当前实例的业务客户端
     * @return 可继续配置超时的客户端构建器
     */
    public static OkHttpClient.Builder singleAttemptBuilder(OkHttpClient client) {
        OkHttpClient.Builder builder = client.newBuilder().retryOnConnectionFailure(false);
        Interceptor headersOnly = chain -> {
            Request request = chain.request();
            return chain.proceed(addDomainHeaders(request, request.url().host()));
        };
        builder.interceptors().replaceAll(interceptor ->
                interceptor instanceof RetryAndDomainRedirectInterceptor ? headersOnly : interceptor);
        return builder;
    }

    @NotNull
    @Override
    public Response intercept(@NotNull Chain chain) throws IOException {
        Request originalRequest = chain.request();
        final boolean isPlaceholder = isPlaceholderRequest(originalRequest);
        // 尝试记录只属于当前请求，其他并发请求仍按各自的线路状态选线。
        Set<String> attemptedDomains = new HashSet<>();
        IOException lastException = null;
        // MySQL 临时错误有独立的一次重试机会，不占用配置的普通重试次数。
        boolean transientMysqlRetryUsed = false;
        int maxAttempts = maxRetriesPerRequest + 1;

        for (int tryCount = 0; tryCount < maxAttempts; tryCount++) {
            Request requestToProceed;

            if (isPlaceholder) {
                String bestDomain = domainManager.getBestDomain(attemptedDomains);
                if (bestDomain == null && !attemptedDomains.isEmpty()) {
                    // 所有候选均已尝试，剩余重试次数可用于下一轮。
                    attemptedDomains.clear();
                    bestDomain = domainManager.getBestDomain();
                }
                if (bestDomain == null) {
                    throw new IOException("No available domains to try. All domains have been marked as failed.", lastException);
                }
                attemptedDomains.add(bestDomain);
                Request requestToProceed1 = replaceHost(originalRequest, bestDomain);
                requestToProceed = addDomainHeaders(requestToProceed1, bestDomain);
            } else {
                requestToProceed = addDomainHeaders(originalRequest, originalRequest.url().host());
            }

            HttpUrl requestUrl = requestToProceed.url();
            String currentHost = requestUrl.host();

            if (tryCount == 0) {
                logger.info("Sending request to {}", requestUrl);
            } else {
                logger.warn("Retrying request to {} (Attempt {}/{})", requestUrl, tryCount, maxAttempts - 1);
            }

            try {
                Response response = chain.withConnectTimeout(5, TimeUnit.SECONDS).proceed(requestToProceed);

                boolean transientMysqlFailure;
                try {
                    transientMysqlFailure = isPlaceholder && isTransientMysqlFailure(response);
                } catch (IOException e) {
                    response.close();
                    throw e;
                }

                if (transientMysqlFailure) {
                    // 虽然 HTTP 状态为成功，但响应内容表明当前域名的上游数据库暂时不可用。
                    domainManager.reportFailure(currentHost);

                    if (transientMysqlRetryUsed) {
                        // 第二次仍失败时交给上层按原响应处理，避免对同类错误持续重试。
                        logger.error("Request to {} still returned a transient MySQL connection error after retry.", requestUrl);
                        return response;
                    }

                    transientMysqlRetryUsed = true;
                    // 扩充一次循环上限，确保普通重试次数为 0 时也会真正执行这次额外重试。
                    maxAttempts++;
                    response.close();
                    lastException = new IOException("Transient MySQL connection error for host " + currentHost);
                    logger.warn("Request to {} returned a transient MySQL connection error. Retrying once with another domain.", requestUrl);
                    continue;
                }

                if (response.isSuccessful()) {
                    domainManager.reportSuccess(currentHost);
                    return response;
                }

                // 服务端错误 (HTTP 5xx)，报告失败，关闭响应，然后继续循环重试
                if (response.code() >= 500) {
                    domainManager.reportFailure(currentHost);
                    response.close();
                    lastException = new IOException("Server error: " + response.code() + " for host " + currentHost);
                    logger.warn("Request to {} failed with server error: {}", requestUrl, response.code());
                    continue;
                }

                // 403错误，报告失败，关闭响应，然后继续循环重试
                if (response.code() == 403) {
                    domainManager.reportFailure(currentHost);
                    response.close();
                    lastException = new IOException("Server error: " + response.code() + " for host " + currentHost);
                    logger.warn("Request to {} failed with server error: {}", requestUrl, response.code());
                    continue;
                }

                // 其他非成功响应 (4xx, 3xx)，不重试，直接返回
                logger.error("Request to {} failed with client error: {}. No retry will be attempted.", requestUrl, response.code());
                return response;

            } catch (IOException e) {
                if (isCancellation(e, chain)) {
                    logger.info("Request to {} was canceled", requestUrl);
                    throw e;
                }

                domainManager.reportFailure(currentHost);
                lastException = e;
                logger.warn("Request to {} failed with IOException: {}", requestUrl, e.getMessage());
            }
        }

        // 如果循环结束仍未成功，抛出最后一次记录的异常
        int retriesAttempted = maxAttempts - 1;
        logger.error("Request for {} failed after {} retries.", originalRequest.url(), retriesAttempted, lastException);
        throw new IOException("Request failed after " + retriesAttempted + " retries for URL: " + originalRequest.url(), lastException);
    }

    private boolean isTransientMysqlFailure(Response response) throws IOException {
        // peekBody 只读取响应体副本，不影响上层随后读取完整响应。
        return response.isSuccessful()
                && response.peekBody(ERROR_RESPONSE_PEEK_BYTES).string().contains(TRANSIENT_MYSQL_ERROR);
    }

    /**
     * 检查请求是否使用了占位符
     */
    private boolean isPlaceholderRequest(Request request) {
        return JmConstants.PLACEHOLDER_HOST.equals(request.url().host());
    }

    /**
     * 将请求的 host 替换为指定的域名。
     */
    private Request replaceHost(Request request, String newHost) {
        HttpUrl newUrl = request.url().newBuilder()
                .host(newHost)
                .build();
        return request.newBuilder()
                .url(newUrl)
                .header("Host", newHost) // 确保Host头被正确设置
                .build();
    }

    private static Request addDomainHeaders(Request request, String newHost) {
        String origin = "https://" + newHost;
        return request.newBuilder()
                .header("Authority", newHost)
                .header("Origin", origin)
                .header("Referer", origin)
                .build();
    }

    private boolean isCancellation(IOException e, Chain chain) {
        if (chain.call().isCanceled()) {
            return true;
        }
        String message = e.getMessage();
        if (message == null) {
            return false;
        }
        String normalized = message.toLowerCase();
        return normalized.equals("canceled")
                || normalized.contains("stream was reset: cancel");
    }
}
