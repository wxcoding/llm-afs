package com.afs.config;

import com.afs.module.knowledge.service.KnowledgeService;
import com.afs.module.scamcase.service.ScamCaseService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 启动数据补缺配置
 *
 * 预置数据由 Flyway V26 迁移脚本在数据库层插入，
 * 本类仅负责在启动时补齐向量索引；向量库同步失败仅记录警告，不影响应用启动。
 *
 * @author guanwx
 */
@Slf4j
@Configuration
public class DataInitializer {

    /**
     * 启动时检查并补齐向量索引
     *
     * @param scamCaseService 诈骗案例服务
     * @param knowledgeService 知识库服务
     * @return 初始化执行器
     */
    @Bean
    public CommandLineRunner initData(ScamCaseService scamCaseService, KnowledgeService knowledgeService) {
        return args -> {
            log.info("开始检查向量索引...");
            try {
                int knowledgeDispatched = knowledgeService.syncPendingToVectorStore();
                int scamCaseDispatched = scamCaseService.syncMissingToVectorStore();
                log.info("向量索引检查完成，已派发入库任务：知识库 {} 条，案例 {} 条（仅补缺失，异步执行）",
                        knowledgeDispatched, scamCaseDispatched);
            } catch (Exception e) {
                log.warn("向量索引补缺派发失败，已有索引不受影响，下次启动自动重试: {}", e.toString());
            }
        };
    }
}
