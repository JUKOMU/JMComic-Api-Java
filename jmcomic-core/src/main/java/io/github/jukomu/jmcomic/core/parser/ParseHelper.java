package io.github.jukomu.jmcomic.core.parser;

import io.github.jukomu.jmcomic.api.exception.ParseResponseException;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Entities;

import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * @author JUKOMU
 * @Description: 内部解析辅助工具类，提供通用的解析方法
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class ParseHelper {

    private ParseHelper() {
    }

    /**
     * 从一段文本中用正则表达式提取第一个匹配组的内容
     *
     * @throws ParseResponseException 如果没有找到匹配项
     */
    static String extractByRegex(String text, Pattern pattern, String fieldName) {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        throw new ParseResponseException("Failed to parse " + fieldName + ": Regex did not match. Pattern: " + pattern);
    }

    /**
     * 按页面顺序提取匹配元素的文本，忽略空白项并去重。
     */
    static List<String> selectAllText(Element root, String cssSelector) {
        List<String> values = root.select(cssSelector)
                .stream()
                .map(Element::text)
                .map(String::trim)
                .filter(text -> !text.isBlank())
                .distinct()
                .collect(Collectors.toList());
        return Collections.unmodifiableList(values);
    }

    /**
     * 读取首个匹配元素的文本。元素缺失时返回 {@code null}，与元素存在但内容为空区分。
     */
    static String selectFirstTextOrNull(Element root, String cssSelector) {
        Element element = root.selectFirst(cssSelector);
        return element == null ? null : element.text().trim();
    }

    /**
     * 读取首个匹配元素的文本，缺失时按空字符串处理。
     */
    static String selectFirstTextOrEmpty(Element root, String cssSelector) {
        String text = selectFirstTextOrNull(root, cssSelector);
        return text == null ? "" : text;
    }

    /**
     * 读取首个匹配元素的属性原值。元素或属性缺失时返回空字符串。
     */
    static String selectFirstAttrOrEmpty(Element root, String cssSelector, String attribute) {
        Element element = root.selectFirst(cssSelector);
        return element == null ? "" : element.attr(attribute);
    }

    /**
     * 将章节 HTML 转为纯文本。段落之间保留空行，行内换行保留一行，最后解码文本中的实体。
     */
    static String novelContentText(String content) {
        String text = content
                .replaceAll("(?i)</(?:div|h[1-6]|p|ul|ol|li|blockquote|pre|section|article|header|footer|" +
                        "table|tr|td|th|dl|dt|dd|figure|figcaption|main|nav|aside|" +
                        "details|summary|fieldset)>", "\n\n")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)<hr\\s*/?>", "\n\n")
                .replaceAll("<[^>]+>", "");
        return Entities.unescape(text).replaceAll("\n{3,}", "\n\n").trim();
    }

    /**
     * 严格解析必填整数，避免将缺失、格式错误或溢出的字段当作零。
     *
     * @throws ParseResponseException 数值无效时保留调用方的错误提示和原始异常
     */
    static int parseRequiredInt(String value, String errorMessage) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new ParseResponseException(errorMessage, e);
        }
    }

    static int parseIntOrDefault(String text, Supplier<String> fallbackSupplier) {
        String primaryText = text;
        // 如果主文本为空，则尝试从备用源获取
        if (primaryText == null || primaryText.isEmpty() || primaryText.replaceAll("[^0-9]", "").isEmpty()) {
            if (fallbackSupplier != null) {
                primaryText = fallbackSupplier.get();
            }
        }
        return parseIntOrDefault(primaryText, 0); // 复用已有的解析逻辑
    }

    public static String extractTextAfterKey(Element panel, String key) {
        if (panel == null) return null;
        String text = panel.text();
        int keyIndex = text.indexOf(key);
        if (keyIndex == -1) return null;
        // ... 在这里可以添加更复杂的逻辑来提取后面的数字
        return text.substring(keyIndex + key.length()).trim().split(" ")[0];
    }

    /**
     * 将代表数字的字符串转换为 int，如果失败则返回默认值
     */
    static int parseIntOrDefault(String text, int defaultValue) {
        if (text == null || text.isEmpty()) {
            return defaultValue;
        }
        try {
            // 移除可能存在的逗号等非数字字符
            return Integer.parseInt(text.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
