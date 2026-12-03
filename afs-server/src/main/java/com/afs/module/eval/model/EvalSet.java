package com.afs.module.eval.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * RAG 评测数据集
 *
 * 对应 classpath:eval/rag-eval-set.json，包含评测版本、召回条数与全部用例。
 *
 * @author guanwx
 */
@Data
public class EvalSet {

    /** 评测集版本，写入报告便于追溯 */
    private String version;

    /** 每个问题参与评估的召回条数 */
    private int topK = 5;

    /** 全部评测用例 */
    private List<EvalCase> cases = new ArrayList<>();
}
