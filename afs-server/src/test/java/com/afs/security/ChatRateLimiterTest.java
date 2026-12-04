package com.afs.security;

import com.afs.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ChatRateLimiter 单元测试。
 *
 * <p>纯 JUnit，不启动 Spring 容器，通过包级可见的 {@code acquire(userId, now)} 注入时间戳，
 * 验证滑动窗口、并发上限、跨用户隔离三大核心规则。</p>
 */
class ChatRateLimiterTest {

    private ChatRateLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter = new ChatRateLimiter();
    }

    @Nested
    @DisplayName("并发流限制（优先于频率触发）")
    class ConcurrentStreams {

        @Test
        void 未release时再次acquire抛429() {
            limiter.acquire(1L, 100L);

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> limiter.acquire(1L, 101L));

            assertEquals(429, ex.getStatus().value());
            assertEquals("同时只能进行一个生成请求，请等待当前回复完成", ex.getMessage());
        }

        @Test
        void release后可再次acquire() {
            limiter.acquire(1L, 100L);
            limiter.release(1L);

            assertDoesNotThrow(() -> limiter.acquire(1L, 101L));
        }
    }

    @Nested
    @DisplayName("滑动窗口频率限制（acquire+release 循环验证）")
    class WindowFrequency {

        @Test
        void 窗口内1到10次acquireRelease循环通过() {
            long now = 1_000_000L;
            for (int i = 0; i < 10; i++) {
                final long time = now + i;
                assertDoesNotThrow(() -> limiter.acquire(1L, time));
                limiter.release(1L);
            }
        }

        @Test
        void 窗口内第11次抛429() {
            long now = 1_000_000L;
            for (int i = 0; i < 10; i++) {
                final long time = now + i;
                limiter.acquire(1L, time);
                limiter.release(1L);
            }

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> limiter.acquire(1L, now + 10));

            assertEquals(429, ex.getStatus().value());
            assertEquals("请求过于频繁，请稍后再试", ex.getMessage());
        }

        @Test
        void 窗口过期后可再次通过() {
            long now = 1_000_000L;
            for (int i = 0; i < 10; i++) {
                final long time = now + i;
                limiter.acquire(1L, time);
                limiter.release(1L);
            }

            // 窗口过去 60_001 ms，所有时间戳过期
            long afterWindow = now + 60_001L;
            assertDoesNotThrow(() -> limiter.acquire(1L, afterWindow));
        }
    }

    @Nested
    @DisplayName("跨用户隔离")
    class UserIsolation {

        @Test
        void 不同用户配额互不影响() {
            long now = 1_000_000L;
            // 用户 1 占满窗口（每次 acquire+release 让并发槽归零）
            for (int i = 0; i < 10; i++) {
                final long time = now + i;
                limiter.acquire(1L, time);
                limiter.release(1L);
            }
            // 用户 2 仍可正常通过
            assertDoesNotThrow(() -> limiter.acquire(2L, now));
            limiter.release(2L);
            assertDoesNotThrow(() -> limiter.acquire(3L, now));
            limiter.release(3L);
        }
    }

    @Nested
    @DisplayName("release 边界行为")
    class ReleaseEdgeCases {

        @Test
        void 无配额时调用release不抛异常() {
            assertDoesNotThrow(() -> limiter.release(999L));
            assertDoesNotThrow(() -> limiter.release(null));
            // 多次 release 也不抛
            limiter.acquire(7L, 100L);
            limiter.release(7L);
            assertDoesNotThrow(() -> limiter.release(7L));
        }
    }
}
