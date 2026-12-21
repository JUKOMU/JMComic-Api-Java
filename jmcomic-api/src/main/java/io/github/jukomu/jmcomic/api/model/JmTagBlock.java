package io.github.jukomu.jmcomic.api.model;

/**
 * 屏蔽设置中的一个可选标签。
 *
 * @param tag 标签名称
 * @param blocked 当前是否屏蔽
 */
public record JmTagBlock(String tag, boolean blocked) {
    public String getTag() {
        return tag;
    }

    public boolean isBlocked() {
        return blocked;
    }
}
