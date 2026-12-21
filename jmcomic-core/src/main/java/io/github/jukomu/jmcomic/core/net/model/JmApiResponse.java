package io.github.jukomu.jmcomic.core.net.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.jukomu.jmcomic.api.exception.JmComicException;
import io.github.jukomu.jmcomic.api.exception.ResourceNotFoundException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.crypto.JmCryptoTool;
import okhttp3.Response;

import java.util.List;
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
        Map<String, Object> fields = getJson();
        if (fields == null) return false;
        Object code = fields.get("code");
        return code instanceof Number && ((Number) code).intValue() == 200;
    }

    /**
     * 判断服务端是否在业务错误消息中明确要求登录。
     *
     * @return 业务错误明确要求登录，或 401 响应包含已知的鉴权失败结构时返回 true
     */
    public boolean isLoginRequired() {
        Map<String, Object> fields;
        try {
            fields = getJson();
        } catch (JsonParseException e) {
            // 网关可能返回 HTML，交由调用方传播原 HTTP 错误。
            return false;
        }
        if (fields == null) return false;
        boolean successCode = fields.get("code") instanceof Number code && code.intValue() == 200;
        if (!successCode && (isLoginMessage(fields.get("msg")) || isLoginMessage(fields.get("errorMsg")))) return true;
        if (getHttpCode() != 401 && !(fields.get("code") instanceof Number code && code.doubleValue() == 401)) {
            return false;
        }
        Object data = fields.get("data");
        if (data instanceof List<?> list && list.isEmpty()) {
            return "Authentication fail.".equals(fields.get("errorMsg"));
        }
        if (!(data instanceof String encoded) || encoded.isEmpty()) return false;
        try {
            JsonElement decoded = JsonParser.parseString(getDecodedData());
            if (!decoded.isJsonObject()) return false;
            JsonObject error = decoded.getAsJsonObject();
            if ("auth_fail".equals(stringField(error, "type"))) return true;
            if (!"fail".equals(stringField(error, "status"))) return false;
            String message = stringField(error, "msg");
            return message.contains("請先登入") || message.contains("请先登入") || message.contains("请先登录")
                    || message.contains("尚未登入") || message.contains("尚未登录");
        } catch (JmComicException | JsonParseException e) {
            // 无法解密或解析的错误正文不能作为重放依据，保留原始请求错误。
            return false;
        }
    }

    /**
     * 只读取错误对象的顶层字符串，避免把嵌套业务数据当作登录提示。
     */
    private static String stringField(JsonObject error, String key) {
        JsonElement value = error.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : "";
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
