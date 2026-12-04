-- 会话模式隔离：chat 为快速 RAG 问答，agent 为深度研判
-- 历史会话统一回填为 chat，避免升级后混入研判列表
ALTER TABLE chat_session ADD COLUMN IF NOT EXISTS mode VARCHAR(16) NOT NULL DEFAULT 'chat';

COMMENT ON COLUMN chat_session.mode IS '会话模式：chat-快速问答，agent-深度研判';

CREATE INDEX IF NOT EXISTS idx_chat_session_user_mode ON chat_session (user_id, mode);
