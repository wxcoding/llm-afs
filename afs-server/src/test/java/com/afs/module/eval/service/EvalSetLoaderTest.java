package com.afs.module.eval.service;

import com.afs.module.eval.model.EvalCase;
import com.afs.module.eval.model.EvalSet;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EvalSetLoader 单元测试
 *
 * 覆盖：评测集可正常解析、用例数与关键字段完整。
 */
class EvalSetLoaderTest {

    private final EvalSetLoader loader = new EvalSetLoader(new ObjectMapper());

    // 评测集应包含 30 条用例且字段完整
    @Test
    void loadsAllCasesWithRequiredFields() {
        EvalSet evalSet = loader.load();

        assertEquals(30, evalSet.getCases().size());
        assertEquals(5, evalSet.getTopK());
        assertFalse(evalSet.getVersion() == null || evalSet.getVersion().isBlank());
        for (EvalCase evalCase : evalSet.getCases()) {
            assertFalse(evalCase.getId() == null || evalCase.getId().isBlank());
            assertFalse(evalCase.getQuestion() == null || evalCase.getQuestion().isBlank());
            assertFalse(evalCase.getExpectedTopics().isEmpty());
            assertFalse(evalCase.getMustMention().isEmpty());
        }
    }

    // 首次加载后缓存复用
    @Test
    void cachesLoadedSet() {
        assertTrue(loader.get() == loader.get());
    }
}
