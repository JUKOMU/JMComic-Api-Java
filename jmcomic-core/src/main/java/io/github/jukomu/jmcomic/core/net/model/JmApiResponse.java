package io.github.jukomu.jmcomic.core.net.model;

import com.google.gson.JsonParseException;
import io.github.jukomu.jmcomic.api.exception.JmComicException;
import io.github.jukomu.jmcomic.api.exception.ResourceNotFoundException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.crypto.JmCryptoTool;
import okhttp3.Response;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * @author JUKOMU
 * @Description: 禁漫API的JSON响应
 * @Project: jmcomic-api-java
 * @Date: 2025/10/31
 */
public class JmApiResponse extends JmResponse {

    // 请求API时使用的时间戳
    private final String timestamp;
    // 缓存解密后的数据
    private final AtomicReference<String> decodedDataCache = new AtomicReference<>();


    /**
     * 构造函数
     *
     * @param rawResponse 原始OkHttp响应对象
     */
    public JmApiResponse(Response rawResponse, String timestamp) {
        super(rawResponse);
        this.timestamp = timestamp;
    }

    public JmApiResponse(CommonResponse other, String timestamp) {
        super(other);
        this.timestamp = timestamp;
    }

    @Override
    public boolean isSuccess() {
        if (!super.isSuccess()) {
            return false;
        }
        // 检查API返回的code字段
        Object code = getJson().get("code");
        return code instanceof Number && ((Number) code).intValue() == 200;
    }

    /**
     * 判断服务端是否在业务错误消息中明确要求登录。
     *
     * @return 失败响应的消息字段含有会员登录提示时返回 true
     */
    public boolean isLoginRequired() {
        Map<String, Object> fields;
        try {
            fields = getJson();
        } catch (JsonParseException e) {
            // 网关可能返回 HTML，交由调用方传播原 HTTP 错误。
            return false;
        }
        if (fields == null || fields.get("code") instanceof Number code && code.intValue() == 200) return false;
        return isLoginMessage(fields.get("msg")) || isLoginMessage(fields.get("errorMsg"));
    }

    private static boolean isLoginMessage(Object value) {
        return value instanceof String message && message.contains("請先登入會員");
    }

    @Override
    public void requireSuccess() throws ResponseException {
        super.requireSuccess();
        try {
            String decodedData = getDecodedData();
            // 判断本子是否存在（仅当数据能被正确解密时检查）
            if (decodedData.contains("\"name\":null") && decodedData.contains("\"images\":[]")) {
                throw new ResourceNotFoundException("请求的资源不存在", getOriginUrl());
            }
        } catch (JmComicException e) {
            // 某些接口（如 hot_tags）使用不同的加密密钥，此处忽略解密异常
            // 调用方（如 getHotTags）会自行处理失败情况
        }
    }

    /**
     * 获取加密的API数据
     *
     * @return Base64编码的加密数据字符串
     */
    public String getEncodedData() {
        return String.valueOf(getJson().get("data"));
    }

    /**
     * 获取解密后的API数据
     *
     * @return 解密后的数据字符串
     */
    public String getDecodedData() {
        if (decodedDataCache.get() == null) {
            synchronized (decodedDataCache) {
                if (decodedDataCache.get() == null) {
                    decodedDataCache.set(JmCryptoTool.decryptApiResponse(getEncodedData(), timestamp, JmConstants.APP_DATA_SECRET));
                }
            }
        }
        return decodedDataCache.get();
    }
}
