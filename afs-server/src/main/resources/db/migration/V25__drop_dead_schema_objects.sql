-- V25__drop_dead_schema_objects.sql
-- 死代码清理批次（2026-12-05 审计拍板）：

-- operation_log 建表（V3）后全代码零引用，LogAspect 只写 slf4j 不落库（审计 P2-1）
DROP TABLE IF EXISTS operation_log;

-- 标签/版本功能全链删除（拍板 T3）：三张表无任何存活代码引用
DROP TABLE IF EXISTS knowledge_tag_relation;
DROP TABLE IF EXISTS knowledge_tag;
DROP TABLE IF EXISTS knowledge_version;

-- chat_message.image 列（V13）建列后全代码零引用
ALTER TABLE chat_message DROP COLUMN IF EXISTS image;

-- 字典幽灵项修正（审计 P2-3）：DRAFT 状态已从枚举删除，清除 V8 种下的死字典项
DELETE FROM sys_dict_item WHERE dict_code = 'knowledge_status' AND item_code = 'DRAFT';
