package io.github.jukomu.jmcomic.core.client.impl;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.JavaNetCookieJar;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.util.ArrayList;
import java.util.List;

/**
 * 单次同步登录的 Cookie 变更，解析并接受登录结果后才提交给活动会话。
 */
final class LoginCookies implements CookieJar {
    private record Update(HttpUrl url, List<Cookie> cookies) {
    }

    private final CookieJar initial;
    private final List<Update> updates = new ArrayList<>();

    LoginCookies(CookieJar initial) {
        this.initial = initial;
    }

    /**
     * 从初始 Cookie 和本次登录已收到的变更中，选出适用于目标地址的 Cookie。
     *
     * @param url 本次请求的目标地址
     * @return 本次请求可以携带的 Cookie
     */
    @Override
    public List<Cookie> loadForRequest(HttpUrl url) {
        List<Cookie> original = initial.loadForRequest(url);
        if (updates.isEmpty()) return original;
        // 登录过程中的重定向或传输重试也要看到前一个响应设置的 Cookie。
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
        updates.add(new Update(url, cookies));
    }

    void commitTo(CookieJar destination) {
        for (Update update : updates) {
            destination.saveFromResponse(update.url(), update.cookies());
        }
    }
}
