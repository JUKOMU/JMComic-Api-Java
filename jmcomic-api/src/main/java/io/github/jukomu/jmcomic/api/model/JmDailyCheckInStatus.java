package io.github.jukomu.jmcomic.api.model;

import java.util.List;

/**
 * @author JUKOMU
 * @Description: 每日签到状态响应
 * @Project: jmcomic-api-java
 * @Date: 2026/4/28
 */
public record JmDailyCheckInStatus(
        /* 签到活动ID */
        int dailyId,
        /* 三天签到总金币 */
        String threeDaysCoin,
        /* 三天签到总经验 */
        String threeDaysExp,
        /* 七天签到总金币 */
        String sevenDaysCoin,
        /* 七天签到总经验 */
        String sevenDaysExp,
        /* 活动名称 */
        String eventName,
        /* PC 背景图地址，可能是相对路径 */
        String backgroundPc,
        /* 手机背景图地址，可能是相对路径 */
        String backgroundPhone,
        /* 服务端返回的进度原文（如 "14.3%"），统计周期未确认 */
        String currentProgress,
        /* 移动端保留原始分组，网页端从 01 日起每七天一组 */
        List<List<JmDailyCheckInRecordItem>> record,
        /* 已用补签次数，未提供时为 null */
        Integer makeupUsed,
        /* 补签次数上限，未提供时为 null */
        Integer makeupLimit,
        /* 当前是否可补签，未提供时为 null */
        Boolean makeupAvailable
) {

    /**
     * 兼容未提供补签信息的旧构造方式。
     */
    public JmDailyCheckInStatus(int dailyId, String threeDaysCoin, String threeDaysExp,
                                String sevenDaysCoin, String sevenDaysExp, String eventName,
                                String backgroundPc, String backgroundPhone, String currentProgress,
                                List<List<JmDailyCheckInRecordItem>> record) {
        this(dailyId, threeDaysCoin, threeDaysExp, sevenDaysCoin, sevenDaysExp, eventName,
                backgroundPc, backgroundPhone, currentProgress, record, null, null, null);
    }

    /**
     * 获取签到活动ID
     *
     * @return 签到活动ID
     */
    public int getDailyId() {
        return dailyId;
    }

    /**
     * 获取三天签到总金币
     *
     * @return 三天签到总金币
     */
    public String getThreeDaysCoin() {
        return threeDaysCoin;
    }

    /**
     * 获取三天签到总经验
     *
     * @return 三天签到总经验
     */
    public String getThreeDaysExp() {
        return threeDaysExp;
    }

    /**
     * 获取七天签到总金币
     *
     * @return 七天签到总金币
     */
    public String getSevenDaysCoin() {
        return sevenDaysCoin;
    }

    /**
     * 获取七天签到总经验
     *
     * @return 七天签到总经验
     */
    public String getSevenDaysExp() {
        return sevenDaysExp;
    }

    /**
     * 获取活动名称
     *
     * @return 活动名称
     */
    public String getEventName() {
        return eventName;
    }

    /**
     * 获取 PC 背景图地址
     *
     * @return 服务端原始地址，可能是相对路径
     */
    public String getBackgroundPc() {
        return backgroundPc;
    }

    /**
     * 获取手机背景图地址
     *
     * @return 服务端原始地址，可能是相对路径
     */
    public String getBackgroundPhone() {
        return backgroundPhone;
    }

    /**
     * 获取当前进度
     *
     * @return 服务端进度原文，网页端未提供时为空字符串，不能据此推断月签到率
     */
    public String getCurrentProgress() {
        return currentProgress;
    }

    /**
     * 获取签到记录。移动端保留服务端分组，网页端从 01 日起每七天分组，最后一组可能不足七天。
     *
     * @return 签到记录二维列表
     */
    public List<List<JmDailyCheckInRecordItem>> getRecord() {
        return record;
    }

    /**
     * @return 已用补签次数，未提供时为 null
     */
    public Integer getMakeupUsed() {
        return makeupUsed;
    }

    /**
     * @return 补签次数上限，未提供时为 null
     */
    public Integer getMakeupLimit() {
        return makeupLimit;
    }

    /**
     * @return 当前是否可补签，未提供时为 null
     */
    public Boolean getMakeupAvailable() {
        return makeupAvailable;
    }
}
