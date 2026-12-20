package io.github.jukomu.jmcomic.core.client.impl;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.JavaNetCookieJar;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 暂存一次移动端 API 请求收到的 Cookie，确认会话仍有效后才提交。
 */
final class LoginCookies implements CookieJar {
    private record Update(HttpUrl url, List<Cookie> cookies) {
    }

    private HttpUrl origin;
    private boolean sent;
    private final Supplier<CookieManager> snapshot;
    private CookieJar local;
    private final Function<HttpUrl, List<Cookie>> loadInitial;
    private final List<Update> updates = new ArrayList<>();

    /**
     * 每次线路尝试都从已提交的 Cookie 创建副本，避免继承失败响应的修改。
     */
    LoginCookies(Supplier<CookieManager> snapshot) {
        this.snapshot = snapshot;
        this.loadInitial = null;
    }

    // 调用方自定义的 CookieJar 只能按实际请求地址读取。
    LoginCookies(Function<HttpUrl, List<Cookie>> loadInitial) {
        this.snapshot = null;
        this.loadInitial = loadInitial;
    }

    /**
     * 选线完成后按本次尝试的实际源隔离 Cookie，重定向到其他源时既不读取也不写回。
     */
    void beginAttempt(HttpUrl url) {
        origin = url;
        updates.clear();
        if (snapshot != null) local = new JavaNetCookieJar(snapshot.get());
    }

    /**
     * 记录请求已交给网络层发送。跳转和线路重试不能重置此标记，以免重复提交。
     */
    void markSent() {
        sent = true;
    }

    /**
     * 判断本次调用是否已有任意一次请求可能到达服务端。
     */
    boolean wasSent() {
        return sent;
    }

    /**
     * 校验当前跳转的协议、主机和端口。
     */
    boolean sameOrigin(HttpUrl url) {
        return origin != null && JmApiClient.sameOrigin(origin, url);
    }

    /**
     * 从初始 Cookie 和本次请求已收到的变更中，选出适用于目标地址的 Cookie。
     *
     * @param url 本次请求的目标地址
     * @return 本次请求可以携带的 Cookie
     */
    @Override
    public List<Cookie> loadForRequest(HttpUrl url) {
        if (!sameOrigin(url)) return List.of();
        if (local != null) return local.loadForRequest(url);
        List<Cookie> original = loadInitial.apply(url);
        if (updates.isEmpty()) return original;
        CookieJar view = new JavaNetCookieJar(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        view.saveFromResponse(url, original);
        commitTo(view);
        return view.loadForRequest(url);
    }

    /**
     * 按接收顺序暂存响应 Cookie，供本次请求的后续跳转和成功提交时使用。
     *
     * @param url     设置 Cookie 的响应地址
     * @param cookies 该响应设置的 Cookie
     */
    @Override
    public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
        if (!sameOrigin(url)) return;
        if (local != null) local.saveFromResponse(url, cookies);
        updates.add(new Update(url, cookies));
    }

    /**
     * 按接收顺序写入本次请求的变更，调用方负责确认会话尚未被替换。
     */
    void commitTo(CookieJar destination) {
        for (Update update : updates) {
            destination.saveFromResponse(update.url(), update.cookies());
        }
    }
}
