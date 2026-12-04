-- 会话上下文压缩：长会话超过阈值后，把较早对话压缩为摘要，仅保留最近窗口的完整消息
-- context_summary 保存滚动摘要，summary_until_id 标记摘要已覆盖的最后一条消息
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS context_summary TEXT;
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS summary_until_id BIGINT;

COMMENT ON COLUMN chat_session.context_summary IS '较早对话的压缩摘要（最多约 600 字）';
COMMENT ON COLUMN chat_session.summary_until_id IS '摘要已覆盖的最后一条消息 ID，其后的消息按最近窗口保留全文';
