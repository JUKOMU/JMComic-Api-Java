package io.github.jukomu.jmcomic.api.client;

/**
 * 当前登录会话的一次续登授权。
 */
public interface SessionRecovery extends AutoCloseable {
    /**
     * 按绑定的策略主动续登。并发请求可复用同一次续登，登录或网络错误传播给调用方。
     *
     * @return 本轮成功恢复会话时返回 {@code true}；授权失效、策略拒绝、
     * 选域与手动线路冲突或缺少可用凭据时返回 {@code false}
     * @throws IllegalArgumentException 选域函数返回了无效域名，或恢复目标不在候选列表中
     * @throws IllegalStateException    在同一线程中重入本客户端的续登流程
     */
    boolean recover();

    /**
     * 立即撤销本次授权，可重复调用。当前登录会话和之后建立的绑定均可继续使用。
     */
    @Override
    void close();
}
