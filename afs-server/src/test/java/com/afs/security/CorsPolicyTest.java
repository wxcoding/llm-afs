package com.afs.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.CrossOrigin;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CORS 策略回归测试
 *
 * 断言全部 9 个 Controller 类均未标注 {@code @CrossOrigin}，
 * CORS 统一交由 WebConfig 全局白名单（allowedOriginPatterns + allowCredentials）处理。
 *
 * 修复前 5 个类带注解，该测试失败；修复后通过。
 *
 * @author guanwx
 */
class CorsPolicyTest {

    /** 全部 9 个 Controller 类全名（不含重复，覆盖所有模块） */
    private static final String[] CONTROLLER_CLASSES = {
            "com.afs.module.user.controller.UserController",
            "com.afs.module.knowledge.controller.KnowledgeController",
            "com.afs.module.scamcase.controller.ScamCaseController",
            "com.afs.module.chat.controller.ChatController",
            "com.afs.module.agent.controller.AgentChatController",
            "com.afs.module.eval.controller.EvalController",
            "com.afs.module.stats.controller.StatsController",
            "com.afs.module.sysconfig.controller.SystemConfigController",
            "com.afs.module.system.controller.SysDictController"
    };

    /**
     * 断言每个 Controller 类均未标注 @CrossOrigin。
     * 反射 Class.forName 触发类加载，isAnnotationPresent 检查注解存在性，
     * 不启 Spring 上下文，不引入额外依赖。
     */
    @Test
    void noControllerShouldHaveCrossOriginAnnotation() throws Exception {
        for (String className : CONTROLLER_CLASSES) {
            Class<?> clazz = Class.forName(className);
            assertThat(clazz.isAnnotationPresent(CrossOrigin.class))
                    .as("%s should not be annotated with @CrossOrigin", className)
                    .isFalse();
        }
    }
}
