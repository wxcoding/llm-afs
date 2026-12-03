-- 诈骗案例向量化处理状态：PENDING 待处理 / PROCESSING 处理中 / SUCCESS 已完成 / FAILED 失败
ALTER TABLE scam_case ADD COLUMN IF NOT EXISTS vector_status VARCHAR(20) NOT NULL DEFAULT 'SUCCESS';

COMMENT ON COLUMN scam_case.vector_status IS '向量化处理状态：PENDING/PROCESSING/SUCCESS/FAILED';

-- 存量案例在旧流程中已完成索引，统一置为 SUCCESS
UPDATE scam_case SET vector_status = 'SUCCESS';
