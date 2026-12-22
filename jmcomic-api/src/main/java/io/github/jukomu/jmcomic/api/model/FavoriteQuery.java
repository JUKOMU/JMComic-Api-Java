package io.github.jukomu.jmcomic.api.model;

import io.github.jukomu.jmcomic.api.enums.FavoriteOrderBy;

import java.util.Objects;

/**
 * @author JUKOMU
 * @Description: 封装收藏夹查询的所有参数
 * @Project: jmcomic-api-java
 * @Date: 2025/11/8
 */
public final class FavoriteQuery {
    private final int folderId;
    private final int page;
    private final FavoriteOrderBy orderBy;

    private FavoriteQuery(Builder builder) {
        this.orderBy = Objects.requireNonNull(builder.orderBy, "收藏排序不能为空");
        if (builder.folderId < 0) {
            this.folderId = 0;
        } else {
            this.folderId = builder.folderId;
        }
        if (builder.page < 1) {
            this.page = 1;
        } else {
            this.page = builder.page;
        }
    }

    /**
     * 获取收藏夹ID
     * 0表示全部
     *
     * @return 收藏夹ID
     */
    public int getFolderId() {
        return folderId;
    }

    /**
     * 获取要获取的页码
     *
     * @return 页码
     */
    public int getPage() {
        return page;
    }

    /**
     * 获取移动端收藏列表的排序方式。
     */
    public FavoriteOrderBy getOrderBy() {
        return orderBy;
    }

    /**
     * 用于创建收藏查询的构建器。
     */
    public static class Builder {
        private int folderId = 0;
        private int page = 1;
        private FavoriteOrderBy orderBy = FavoriteOrderBy.FAVORITE_TIME;

        /**
         * 设置移动端收藏排序，默认按收藏时间倒序。
         */
        public Builder orderBy(FavoriteOrderBy orderBy) {
            this.orderBy = orderBy;
            return this;
        }

        /**
         * 设置收藏夹ID
         * 0表示全部
         *
         * @param folderId 收藏夹ID，例如 0
         */
        public Builder folderId(int folderId) {
            this.folderId = folderId;
            return this;
        }

        /**
         * 设置要获取的页码
         *
         * @param page 页码，必须 >= 1
         */
        public Builder page(int page) {
            this.page = page;
            return this;
        }

        /**
         * 构建一个不可变的 FavoriteQuery 对象
         *
         * @return FavoriteQuery 实例
         */
        public FavoriteQuery build() {
            return new FavoriteQuery(this);
        }
    }
}
