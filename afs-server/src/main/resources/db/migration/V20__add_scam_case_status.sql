-- ScamCase 加业务状态字段，对齐 Knowledge 的发布/审核语义
-- ACTIVE：已发布，参与 RAG 检索
-- PENDING_REVIEW：待审核，不参与检索（Phase 2 审核流程启用）
-- 存量 7 条预置案例一律视为 ACTIVE，可立即参与检索
ALTER TABLE scam_case ADD COLUMN IF NOT EXISTS status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';

COMMENT ON COLUMN scam_case.status IS '业务状态：ACTIVE-已发布，PENDING_REVIEW-待审核';

UPDATE scam_case SET status = 'ACTIVE';
