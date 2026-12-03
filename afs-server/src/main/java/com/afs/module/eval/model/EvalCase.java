package com.afs.module.eval.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 单条评测用例
 *
 * expectedTopics 为期望命中的主题关键词（任一命中即算该问题召回成功），
 * mustMention 为回答中应出现的关键要素（按要素逐项统计覆盖率）。
 *
 * @author guanwx
 */
@Data
public class EvalCase {

    /** 用例编号 */
    private String id;

    /** 用户问题 */
    private String question;

    /** 期望召回主题关键词，任一命中即算召回成功 */
    private List<String> expectedTopics = new ArrayList<>();

    /** 风险等级：HIGH / MEDIUM */
    private String riskLevel;

    /** 回答中应出现的关键要素 */
    private List<String> mustMention = new ArrayList<>();
}
