-- 诈骗案例审核记录表，案例审核流程与知识库对齐
CREATE TABLE IF NOT EXISTS "case_audit" (
    "id" BIGSERIAL PRIMARY KEY,
    "case_id" BIGINT,
    "title" VARCHAR(255),
    "type" VARCHAR(100),
    "content" TEXT,
    "tips" TEXT,
    "audit_status" VARCHAR(20) NOT NULL DEFAULT 'pending',
    "audit_comment" VARCHAR(1000),
    "submit_user_id" BIGINT,
    "audit_user_id" BIGINT,
    "submit_time" TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "audit_time" TIMESTAMP,
    CONSTRAINT "uk_case_audit_case_id" UNIQUE ("case_id", "submit_time")
);

COMMENT ON TABLE "case_audit" IS '诈骗案例审核记录表';
COMMENT ON COLUMN "case_audit"."case_id" IS '关联的案例 ID';
COMMENT ON COLUMN "case_audit"."audit_status" IS '审核状态：pending-待审核，approved-已通过，rejected-已拒绝';

CREATE INDEX IF NOT EXISTS "idx_case_audit_status" ON "case_audit" ("audit_status");
CREATE INDEX IF NOT EXISTS "idx_case_audit_case_id" ON "case_audit" ("case_id");
