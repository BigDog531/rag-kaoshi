-- F10：知识库按四学科组织（2026-11-09 拍板）
-- 幂等：目标名已存在则跳过改名，避免唯一索引冲突；只改名字，id 与文档归属不变
UPDATE knowledge_base
   SET name = '四大件',
       description = '计算机考研 408 四门课备考资料（数据结构、计算机组成原理、操作系统、计算机网络）'
 WHERE name = '考研408'
   AND NOT EXISTS (SELECT 1 FROM knowledge_base WHERE name = '四大件');

INSERT INTO knowledge_base (name, description)
SELECT '数学', '考研数学备考资料（高等数学、线性代数、概率统计）'
 WHERE NOT EXISTS (SELECT 1 FROM knowledge_base WHERE name = '数学');

INSERT INTO knowledge_base (name, description)
SELECT '英语', '考研英语备考资料（词汇、阅读、写作、翻译）'
 WHERE NOT EXISTS (SELECT 1 FROM knowledge_base WHERE name = '英语');

INSERT INTO knowledge_base (name, description)
SELECT '政治', '考研政治备考资料（马原、毛中特、史纲、思修法基）'
 WHERE NOT EXISTS (SELECT 1 FROM knowledge_base WHERE name = '政治');
