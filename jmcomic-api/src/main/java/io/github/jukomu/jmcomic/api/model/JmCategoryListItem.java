package io.github.jukomu.jmcomic.api.model;

import java.util.Collections;
import java.util.List;

/**
 * @author JUKOMU
 * @Description: 分类列表项
 * @Project: jmcomic-api-java
 * @Date: 2026/4/27
 */
public record JmCategoryListItem(
        /* 分类 ID，网页端为空字符串 */
        String id,
        /* 分类名称 */
        String name,
        /* 分类标识 */
        String slug,
        /* 分类类型（如 "slug" 或 "search"），网页端为 null */
        String type,
        /* 分类中的本子数量，网页端保留数量上限标记，如 10000+ */
        String totalAlbums,
        /* 子分类列表 */
        List<JmSubCategoryItem> subCategories
) {

    public List<JmSubCategoryItem> subCategories() {
        return subCategories != null ? subCategories : Collections.emptyList();
    }
}
