-- 为 scam_case 表新增 update_time 列，用于分页排序
ALTER TABLE scam_case ADD COLUMN IF NOT EXISTS update_time TIMESTAMP;

-- 用 create_time 回填存量数据
UPDATE scam_case SET update_time = create_time WHERE update_time IS NULL;

-- 设置默认值和非空约束
ALTER TABLE scam_case ALTER COLUMN update_time SET DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE scam_case ALTER COLUMN update_time SET NOT NULL;

-- 建索引：覆盖排序场景与状态+时间的组合筛选场景
CREATE INDEX IF NOT EXISTS idx_scam_case_update_time ON scam_case (update_time DESC);
CREATE INDEX IF NOT EXISTS idx_scam_case_status_update_time ON scam_case (status, update_time DESC);
