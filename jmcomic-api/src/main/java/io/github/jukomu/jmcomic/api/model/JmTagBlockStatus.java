package io.github.jukomu.jmcomic.api.model;

import java.util.List;

/**
 * 标签屏蔽表单。保留服务端提供的时间文本及已保存选择，供编辑前核对。
 *
 * @param editable           当前是否允许编辑
 * @param unlocked           是否已解锁
 * @param level              用户等级，网页未显示时为 0
 * @param levelOk            是否达到等级要求
 * @param lockReason         锁定原因
 * @param lastConfirmAt      上次确认时间，网页端为 null
 * @param nextEditableAt     下次允许编辑的时间，网页端为 null
 * @param confirmNextPreview 本次确认后预计可再次编辑的时间
 * @param updatedAtDisplay   更新时间的展示文本
 * @param savedTags          已保存的完整选择
 * @param tagList            可选标签及其屏蔽状态
 */
public record JmTagBlockStatus(
        boolean editable, boolean unlocked, int level, boolean levelOk, String lockReason,
        String lastConfirmAt, String nextEditableAt, String confirmNextPreview, String updatedAtDisplay,
        List<String> savedTags, List<JmTagBlock> tagList
) {
    /**
     * 按等级、解锁及冷却条件判断表单是否可编辑。仅移动端支持提交修改。
     */
    public boolean canEdit() {
        return editable && unlocked && levelOk && level >= 8;
    }

    public boolean isEditable() {
        return editable;
    }

    public boolean isUnlocked() {
        return unlocked;
    }

    public int getLevel() {
        return level;
    }

    public boolean isLevelOk() {
        return levelOk;
    }

    public String getLockReason() {
        return lockReason;
    }

    public String getLastConfirmAt() {
        return lastConfirmAt;
    }

    public String getNextEditableAt() {
        return nextEditableAt;
    }

    public String getConfirmNextPreview() {
        return confirmNextPreview;
    }

    public String getUpdatedAtDisplay() {
        return updatedAtDisplay;
    }

    public List<String> getSavedTags() {
        return savedTags;
    }

    public List<JmTagBlock> getTagList() {
        return tagList;
    }
}
