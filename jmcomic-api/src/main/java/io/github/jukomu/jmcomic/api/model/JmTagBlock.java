package io.github.jukomu.jmcomic.api.model;

/**
 * 屏蔽设置中的一个可选标签。
 *
 * @param tag      标签名称
 * @param tagLabel 标签展示名
 * @param blocked  当前是否屏蔽
 */
public record JmTagBlock(String tag, String tagLabel, boolean blocked) {
    public String getTag() {
        return tag;
    }

    public String getTagLabel() {
        return tagLabel;
    }

    public boolean isBlocked() {
        return blocked;
    }
}
