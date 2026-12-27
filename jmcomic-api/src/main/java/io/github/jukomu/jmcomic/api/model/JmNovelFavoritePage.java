package io.github.jukomu.jmcomic.api.model;

import java.util.List;
import java.util.Map;

/**
 * @author JUKOMU
 * @Description: 小说收藏夹分页结果
 * @Project: jmcomic-api-java
 * @Date: 2026/4/26
 */
public record JmNovelFavoritePage(
        /* 当前收藏夹名称 */
        String folderName,
        /* 当前收藏夹 ID，0 表示全部 */
        int folderId,
        /* 当前页码 */
        int currentPage,
        /* 当前收藏夹的小说总数 */
        int totalItems,
        /* 当前收藏夹的总页数 */
        int totalPages,
        /* 当前页的小说摘要列表 */
        List<JmNovelMeta> content,
        /* 收藏夹 ID 到名称的映射，"0" 对应“全部” */
        Map<String, String> folderList
) {

    /**
     * 获取当前收藏夹名称
     *
     * @return 收藏夹名称
     */
    public String getFolderName() {
        return folderName;
    }

    /**
     * 获取当前收藏夹 ID
     *
     * @return 收藏夹 ID，0 表示全部
     */
    public int getFolderId() {
        return folderId;
    }

    /**
     * 获取当前页码
     *
     * @return 当前页码
     */
    public int getCurrentPage() {
        return currentPage;
    }

    /**
     * 获取当前收藏夹的小说总数
     *
     * @return 小说总数
     */
    public int getTotalItems() {
        return totalItems;
    }

    /**
     * 获取当前收藏夹的总页数
     *
     * @return 总页数
     */
    public int getTotalPages() {
        return totalPages;
    }

    /**
     * 获取当前页的小说摘要列表
     *
     * @return 小说摘要列表
     */
    public List<JmNovelMeta> getContent() {
        return content;
    }

    /**
     * 获取用户的所有小说收藏夹
     *
     * @return 收藏夹 ID 到名称的映射
     */
    public Map<String, String> getFolderList() {
        return folderList;
    }
}
