package io.github.jukomu.jmcomic.api.model;

/**
 * 签到历史的年份筛选选项。
 *
 * @param title 年份，例如 "2025"。移动端可用该值筛选签到月份。
 */
public record JmDailyCheckInOption(String title) {

    /**
     * 获取年份。
     */
    public String getTitle() {
        return title;
    }
}
