package io.github.jukomu.jmcomic.api.model;

/**
 * 今日签到和指定日期补签的成功回执。
 *
 * @param msg  服务端原始消息
 * @param coin 本次获得的金币，回执未提供时为 null
 * @param exp  本次获得的经验，回执未提供时为 null
 */
public record JmDailyCheckInResult(String msg, Integer coin, Integer exp) {

    public String getMsg() {
        return msg;
    }

    public Integer getCoin() {
        return coin;
    }

    public Integer getExp() {
        return exp;
    }
}
