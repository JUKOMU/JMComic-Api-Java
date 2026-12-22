package io.github.jukomu.jmcomic.api.enums;

/**
 * 收藏列表的排序方式，同名参数在搜索接口中的含义不同。
 */
public enum FavoriteOrderBy {
    /**
     * 按收藏时间倒序。
     */
    FAVORITE_TIME("mr"),
    /**
     * 按漫画更新时间倒序。
     */
    UPDATE_TIME("mp");

    private final String value;

    FavoriteOrderBy(String value) {
        this.value = value;
    }

    /**
     * 获取收藏接口的排序参数值。
     */
    public String getValue() {
        return value;
    }
}
