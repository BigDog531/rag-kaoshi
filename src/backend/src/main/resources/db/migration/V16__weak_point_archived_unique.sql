-- 修复 F12 审查发现：weak_point 原先用 UNIQUE NULLS NOT DISTINCT(user_id, knowledge_base_id, tag)。
-- 删除知识库会把该库的薄弱点归档为 knowledge_base_id = NULL；此时再删除第二个带相同标签的
-- 知识库，新归档行会与已有 NULL 行撞唯一约束，导致整个删库事务失败。
-- 改为默认 NULLS DISTINCT：未删库的行仍按 (user_id, knowledge_base_id, tag) 唯一；
-- 已删库的归档行允许并存（每个知识库各保留一条学习记录，D7）。
ALTER TABLE weak_point DROP CONSTRAINT uk_weak_point_tag;
ALTER TABLE weak_point
    ADD CONSTRAINT uk_weak_point_tag UNIQUE (user_id, knowledge_base_id, tag);
