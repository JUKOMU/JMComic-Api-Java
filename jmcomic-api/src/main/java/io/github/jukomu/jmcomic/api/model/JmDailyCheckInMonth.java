package io.github.jukomu.jmcomic.api.model;

/**
 * 签到历史中的月份条目，保留服务端返回的年月格式。
 *
 * @param id    月份条目 ID，网页端为空字符串
 * @param year  年份
 * @param month 月份
 * @param img   图片信息，未提供时为 null
 */
public record JmDailyCheckInMonth(String id, String year, String month, String img) {

    /**
     * 获取签到月份条目 ID。
     */
    public String getId() {
        return id;
    }

    /**
     * 获取年份。
     */
    public String getYear() {
        return year;
    }

    /**
     * 获取月份原文。
     */
    public String getMonth() {
        return month;
    }

    /**
     * 获取图片信息，未提供时返回 null。
     */
    public String getImg() {
        return img;
    }
}
