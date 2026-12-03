package com.afs.module.eval.service;

import com.afs.module.eval.model.EvalSet;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

/**
 * RAG 评测集加载器
 *
 * 从 classpath 读取评测用例并缓存，评测集随代码发布，保证不同环境评测口径一致。
 *
 * @author guanwx
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalSetLoader {

    /** 评测集资源路径 */
    private static final String RESOURCE_PATH = "eval/rag-eval-set.json";

    private final ObjectMapper objectMapper;

    /** 解析后的评测集，首次读取后缓存 */
    private volatile EvalSet cached;

    /**
     * 获取评测集（首次调用时加载并缓存）。
     *
     * @return 评测集
     */
    public EvalSet get() {
        EvalSet local = cached;
        if (local == null) {
            synchronized (this) {
                if (cached == null) {
                    cached = load();
                }
                local = cached;
            }
        }
        return local;
    }

    /**
     * 从 classpath 解析评测集，用例为空时视为配置错误直接失败。
     *
     * @return 评测集
     */
    public EvalSet load() {
        ClassPathResource resource = new ClassPathResource(RESOURCE_PATH);
        try (InputStream inputStream = resource.getInputStream()) {
            EvalSet evalSet = objectMapper.readValue(inputStream, EvalSet.class);
            if (evalSet.getCases() == null || evalSet.getCases().isEmpty()) {
                throw new IllegalStateException("评测集为空: " + RESOURCE_PATH);
            }
            log.info("加载 RAG 评测集成功，版本: {}，用例数: {}",
                    evalSet.getVersion(), evalSet.getCases().size());
            return evalSet;
        } catch (IOException e) {
            throw new IllegalStateException("加载 RAG 评测集失败: " + RESOURCE_PATH, e);
        }
    }
}
