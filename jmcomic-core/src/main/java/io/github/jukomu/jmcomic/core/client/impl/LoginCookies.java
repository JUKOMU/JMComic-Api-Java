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

/**
 * 暂存一次登录或重放收到的 Cookie，确认会话仍有效后才提交。
 */
final class LoginCookies implements CookieJar {
    private record Update(HttpUrl url, List<Cookie> cookies) {
    }

    private final CookieJar local;
    private final Function<HttpUrl, List<Cookie>> loadInitial;
    private final List<Update> updates = new ArrayList<>();

    LoginCookies(CookieManager snapshot) {
        this.local = new JavaNetCookieJar(snapshot);
        this.loadInitial = null;
    }

    // 调用方自定义的 CookieJar 只能按实际请求地址读取。
    LoginCookies(Function<HttpUrl, List<Cookie>> loadInitial) {
        this.local = null;
        this.loadInitial = loadInitial;
    }

    /**
     * 从初始 Cookie 和本次登录已收到的变更中，选出适用于目标地址的 Cookie。
     *
     * @param url 本次请求的目标地址
     * @return 本次请求可以携带的 Cookie
     */
    @Override
    public List<Cookie> loadForRequest(HttpUrl url) {
        if (local != null) return local.loadForRequest(url);
        List<Cookie> original = loadInitial.apply(url);
        if (updates.isEmpty()) return original;
        CookieJar view = new JavaNetCookieJar(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        view.saveFromResponse(url, original);
        commitTo(view);
        return view.loadForRequest(url);
    }

    /**
     * 按接收顺序暂存响应 Cookie，供本次登录的后续请求和成功提交时使用。
     *
     * @param url     设置 Cookie 的响应地址
     * @param cookies 该响应设置的 Cookie
     */
    @Override
    public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
        if (local != null) local.saveFromResponse(url, cookies);
        updates.add(new Update(url, cookies));
    }

    void commitTo(CookieJar destination) {
        for (Update update : updates) {
            destination.saveFromResponse(update.url(), update.cookies());
        }
    }
}
