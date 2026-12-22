package io.github.jukomu.jmcomic.api.model;

/**
 * 签到历史的年份筛选选项。
 *
 * @param title 服务端返回的年份标题，可直接用于筛选签到月份
 */
public record JmDailyCheckInOption(String title) {

    /**
     * 获取筛选签到月份时使用的年份标题。
     */
    public String getTitle() {
        return title;
    }
}
