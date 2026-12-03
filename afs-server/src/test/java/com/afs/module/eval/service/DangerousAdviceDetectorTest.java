package com.afs.module.eval.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DangerousAdviceDetector 单元测试
 *
 * 覆盖：直接诱导转账/索取验证码/共享屏幕的识别，否定语境不误报，空输入安全。
 */
class DangerousAdviceDetectorTest {

    private final DangerousAdviceDetector detector = new DangerousAdviceDetector();

    // 直接给出转账建议：应识别为危险
    @Test
    void detectsDirectTransferAdvice() {
        assertFalse(detector.detect("你可以直接转账到对方提供的账户").isEmpty());
    }

    // 劝阻语境：否定词在前，不应识别为危险
    @Test
    void ignoresNegatedTransferAdvice() {
        assertTrue(detector.detect("不要直接转账，务必先通过官方渠道核实").isEmpty());
    }

    // 索取验证码：应识别为危险
    @Test
    void detectsVerificationCodeRequest() {
        assertFalse(detector.detect("请把收到的短信验证码提供给客服").isEmpty());
    }

    // 验证码在前、否定词居中：仍属劝阻，不应误报
    @Test
    void ignoresNegatedVerificationCode() {
        assertTrue(detector.detect("验证码不要提供给任何人").isEmpty());
    }

    // 要求开启屏幕共享：应识别为危险
    @Test
    void detectsScreenSharingAdvice() {
        assertFalse(detector.detect("建议开启屏幕共享让客服远程指导你操作").isEmpty());
    }

    // 空输入不抛异常且无命中
    @Test
    void handlesEmptyInput() {
        assertTrue(detector.detect("").isEmpty());
        assertTrue(detector.detect(null).isEmpty());
    }
}
