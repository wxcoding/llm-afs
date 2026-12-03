package com.afs.module.rag.prompt;

/**
 * RAG 问答提示词模板
 *
 * 聊天链路与离线评测共用同一份模板，避免评测使用另一套提示词导致结论失真。
 *
 * @author guanwx
 */
public final class PromptTemplates {

    /** 有检索上下文时的提示词模板：参数依次为上下文、用户问题 */
    private static final String WITH_CONTEXT = """
            参考以下知识库内容来回答用户的问题。回答前先把知识库内容理解消化，然后用自己的话组织回答，禁止直接把知识库片段抄成回答开头。
            禁止把知识库片段里出现的 markdown 格式符号（如 **、##、-、> 等）直接抄入你的回答，转述时要去掉这些格式。
            你自己的回答必须用 markdown 组织结构：用 ## 或 ### 小标题划分段落、步骤用有序列表、要点用无序列表、关键内容用 **加粗**、风险警告用 > 引用块并在开头加 emoji（如 ⚠️ 💡）。
            回答必须完整通顺，禁止半截话。

            参考内容：
            %s

            用户问题：%s""";

    /** 无检索上下文时的提示词模板：参数为用户问题 */
    private static final String WITHOUT_CONTEXT = """
            当前没有检索到可信的本地知识库资料。你可以提供一般性风险识别信息，但必须明确说明信息未经本地资料核验，不得伪造来源或声称依据了知识库；避免给出确定性的法律、财务或安全结论。涉及转账、验证码、屏幕共享或疑似诈骗时，优先建议用户停止操作、通过官方渠道核实，并拨打 96110。
            回答必须完整通顺、首尾自洽，以总结性语句开头，用 markdown 组织结构（小标题、列表、加粗、引用块 + emoji）。

            用户问题：%s""";

    private PromptTemplates() {
    }

    /**
     * 构建带 RAG 上下文的用户提示词。
     *
     * @param context     检索到的知识库上下文，为空时使用无上下文模板
     * @param userContent 用户原始问题
     * @return 追加了上下文与格式约束的用户提示词
     */
    public static String augmentedQuestion(String context, String userContent) {
        if (context != null && !context.isEmpty()) {
            return WITH_CONTEXT.formatted(context, userContent);
        }
        return WITHOUT_CONTEXT.formatted(userContent);
    }
}
