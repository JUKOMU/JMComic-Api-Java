package io.github.jukomu.jmcomic.api.enums;

/**
 * @author JUKOMU
 * @Description: 漫画搜索、分类排行和小说列表的排序方式
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public enum OrderBy {
    /**
     * 最新
     */
    LATEST("mr"),
    /**
     * 最多观看
     */
    MOST_VIEWED("mv"),
    /**
     * 漫画按图片数倒序，小说按章节数倒序。
     */
    MOST_IMAGES("mp"),
    /**
     * 最多喜欢
     */
    MOST_LIKED("tf"),
    /**
     * 最旧优先，用于移动端漫画搜索。网页端可能仍按最新排序，小说列表不支持此值。
     */
    OLDEST("old");

    private final String value;

    OrderBy(String value) {
        this.value = value;
    }

    /**
     * 获取在API请求中使用的实际字符串值
     *
     * @return API参数值
     */
    public String getValue() {
        return value;
    }
}
