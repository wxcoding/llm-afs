package com.afs.security;

import com.afs.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * AI 生成端点单机内存限流器。
 *
 * <p>规则：滑动窗口 60 秒内每用户最多 10 次生成请求，同时最多 1 个进行中的流。
 * 用于保护公网 demo 的模型账单，两个生成端点（/api/chat/send、/api/chat/agent/stream）共用同一实例。
 * 多实例部署时配额按实例独立计算，不共享。</p>
 *
 * @author guanwx
 */
@Component
public class ChatRateLimiter {

    /** 窗口时长（毫秒）：60 秒 */
    private static final long WINDOW_MS = 60_000L;

    /** 窗口内每用户最多请求数 */
    private static final int MAX_REQUESTS_PER_WINDOW = 10;

    /** 每用户同时最多进行中的生成流数 */
    private static final int MAX_CONCURRENT_STREAMS = 1;

    /** 每用户独立的窗口时间戳队列 + 进行中流计数；key 为 userId */
    private final ConcurrentMap<Long, UserState> states = new ConcurrentHashMap<>();

    /**
     * 获取用户限流状态（首次访问时创建空状态）。
     *
     * @param userId 用户 ID
     * @return 用户限流状态对象
     */
    private UserState stateOf(Long userId) {
        return states.computeIfAbsent(userId, k -> new UserState());
    }

    /**
     * 发起一次生成请求的配额申请（使用当前系统时间）。
     *
     * @param userId 用户 ID
     * @throws BusinessException 超过并发上限或窗口内请求过于频繁（HTTP 429）
     */
    public void acquire(Long userId) {
        acquire(userId, System.currentTimeMillis());
    }

    /**
     * 发起一次生成请求的配额申请（允许注入时间戳，供测试使用）。
     *
     * @param userId 用户 ID
     * @param now    当前时间戳（毫秒）
     * @throws BusinessException 超过并发上限或窗口内请求过于频繁（HTTP 429）
     */
    void acquire(Long userId, long now) {
        UserState state = stateOf(userId);
        synchronized (state) {
            // 清理窗口外的过期时间戳
            long threshold = now - WINDOW_MS;
            Deque<Long> timestamps = state.timestamps;
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= threshold) {
                timestamps.pollFirst();
            }
            // 并发限制
            if (state.activeStreams >= MAX_CONCURRENT_STREAMS) {
                throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS,
                        "同时只能进行一个生成请求，请等待当前回复完成");
            }
            // 频率限制
            if (timestamps.size() >= MAX_REQUESTS_PER_WINDOW) {
                throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS,
                        "请求过于频繁，请稍后再试");
            }
            // 通过：记录时间戳，占用一个并发槽位
            timestamps.addLast(now);
            state.activeStreams++;
        }
    }

    /**
     * 释放一次生成请求占用的配额（结束时调用）。
     *
     * @param userId 用户 ID
     */
    public void release(Long userId) {
        if (userId == null) {
            return;
        }
        UserState state = states.get(userId);
        if (state == null) {
            return;
        }
        synchronized (state) {
            if (state.activeStreams > 0) {
                state.activeStreams--;
            }
        }
    }

    /**
     * 单用户限流状态。时间戳队列使用双端队列，便于从头部清理过期记录。
     */
    private static class UserState {
        /** 窗口内请求时间戳，按发生时间升序 */
        final Deque<Long> timestamps = new ArrayDeque<>();
        /** 当前进行中的生成流数量 */
        int activeStreams;
    }
}
