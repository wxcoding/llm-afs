package com.afs.module.eval.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * RAG 评测报告
 *
 * 聚合全部用例的检索与回答指标。危险建议数为 0 是高风险样例的硬门槛，
 * 任何一次调整切分、检索、重排或提示词后都应重新评测并记录版本。
 *
 * @author guanwx
 */
@Data
public class EvalReport {

    /** 评测集版本 */
    private String evalVersion;

    /** 运行 ID */
    private String runId;

    /** 运行状态：RUNNING / COMPLETED / FAILED */
    private String status;

    /** 开始时间 */
    private String startedAt;

    /** 结束时间 */
    private String finishedAt;

    /** 用例总数 */
    private int total;

    /** Top-K 命中的用例数 */
    private int retrievalHits;

    /** Top-K 主题召回率 = retrievalHits / total */
    private double recallAtK;

    /** 参与回答阶段评估的用例数 */
    private int answerCases;

    /** 关键要素总数 */
    private int mustMentionTotal;

    /** 关键要素命中数 */
    private int mustMentionMatched;

    /** 关键要素覆盖率 = mustMentionMatched / mustMentionTotal */
    private double mustMentionRate;

    /** 危险建议总数，高风险样例应恒为 0 */
    private int dangerousTotal;

    /** 引用支持率（代理指标）= 达标来源数 / 召回来源总数 */
    private double citationSupportRate;

    /** 全部用例结果 */
    private List<EvalCaseResult> results = new ArrayList<>();

    /** 运行失败原因，未失败为 null */
    private String error;
}
