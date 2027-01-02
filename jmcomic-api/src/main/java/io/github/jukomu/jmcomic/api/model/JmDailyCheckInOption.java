package io.github.jukomu.jmcomic.api.model;

/**
 * 签到历史的年份筛选选项。
 *
 * @param title 用于筛选签到月份的年份，例如 "2025"
 */
public record JmDailyCheckInOption(String title) {

    /**
     * 获取年份。
     */
    public String getTitle() {
        return title;
    }
}
