package com.afs.module.eval.schedule;

import com.afs.module.eval.service.RagEvalService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时 RAG 评测任务
 *
 * 仅在 eval.schedule.enabled=true 时注册，按 cron 触发一次完整评测。
 * 默认关闭，避免本地开发或测试环境在无模型额度时自动消耗接口。
 *
 * @author guanwx
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "eval.schedule", name = "enabled", havingValue = "true")
public class RagEvalScheduler {

    private final RagEvalService ragEvalService;

    /** 是否执行回答阶段（关闭后只评测检索质量，不消耗模型额度） */
    @Value("${eval.schedule.include-answer:true}")
    private boolean includeAnswer;

    /**
     * 创建定时评测任务。
     *
     * @param ragEvalService 评测服务
     */
    public RagEvalScheduler(RagEvalService ragEvalService) {
        this.ragEvalService = ragEvalService;
    }

    /**
     * 触发一次评测。已有任务在跑时跳过本次，不阻塞调度线程。
     */
    @Scheduled(cron = "${eval.schedule.cron:0 0 3 * * ?}")
    public void runScheduledEval() {
        try {
            String runId = ragEvalService.startRun(includeAnswer);
            log.info("定时 RAG 评测已提交, runId={}, includeAnswer={}", runId, includeAnswer);
        } catch (Exception e) {
            log.warn("定时 RAG 评测未能启动: {}", e.getMessage());
        }
    }
}
