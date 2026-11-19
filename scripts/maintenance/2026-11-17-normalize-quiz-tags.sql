-- F12 遗留清理：题目标签一次性归一（2026-11-17，开发库 kaoyan_rag）
--
-- 背景：历史题目把章节编号、目录级词（要点速查/协议栈全景）直接写进了 tag；
-- weak_point 又按 tag 聚合，只改题目会让新旧标签分裂，所以两者必须同一事务处理。
-- 生成侧已由 QuizTagNormalizer 做确定性归一；本脚本只修历史数据。
--
-- 执行前：确认没有正在运行的出题任务；建议先 pg_dump 整库。
-- 执行：
--   Get-Content -Raw .\scripts\maintenance\2026-11-17-normalize-quiz-tags.sql |
--     docker exec -i kaoyan-rag-db psql -U kaoyan -d kaoyan_rag
-- 回滚：见文件末尾注释。

BEGIN;

-- ---------------------------------------------------------------- 1. 备份
DROP TABLE IF EXISTS quiz_question_tag_backup_20261117;
CREATE TABLE quiz_question_tag_backup_20261117 AS
SELECT id, tag, chapter_path FROM quiz_question;

DROP TABLE IF EXISTS weak_point_backup_20261117;
CREATE TABLE weak_point_backup_20261117 AS
SELECT * FROM weak_point;

-- ------------------------------------------------- 2. 题目 id → 新标签
-- 只改仍处于旧标签的行，重复执行不会二次改名。
WITH mapping(id, old_tag, new_tag) AS (
    VALUES
        (52::bigint, '协议栈全景',                         '网络层协议与 IP'),
        (65::bigint, '协议栈全景',                         'PPP 协议'),
        (69::bigint, '协议栈全景',                         'PPP 协议'),
        (76::bigint, '广域网（WAN）',                      'PPP 协议'),
        (67::bigint, '协议栈全景',                         'TCP/IP 协议栈'),
        (75::bigint, '协议栈全景',                         'ICMP 与 IGMP'),
        (82::bigint, '协议栈全景',                         'DNS 与 DHCP'),
        (89::bigint, '广域网（WAN）',                      '广域网特点与任务'),
        (78::bigint, '要点速查',                           'IPv6 地址表示'),
        (96::bigint, '要点速查',                           'ARP 协议'),
        (92::bigint, '1. 数据链路层的功能总览',            '数据链路层功能'),
        (93::bigint, '4.4 例题：128.14.32.128/27',         'CIDR 子网划分'),
        (87::bigint, '5.4.1 ALOHA 协议',                   'ALOHA 协议'),
        (88::bigint, '5.5 轮询访问：令牌传递协议（Token Passing）', '令牌传递协议'),
        (53::bigint, 'IPv6地址分类',                       'IPv6 地址分类'),
        (79::bigint, 'IPv6地址分类',                       'IPv6 地址分类'),
        (66::bigint, 'CSMA协议',                           'CSMA 协议'),
        (55::bigint, '以太网MAC帧',                        '以太网 MAC 帧')
)
UPDATE quiz_question q
SET tag = m.new_tag
FROM mapping m
WHERE q.id = m.id
  AND q.tag = m.old_tag;

-- ------------------------------------------------- 3. weak_point 合并
-- 目标标签已存在时：累加对错次数、取更高掌握度、取更早复习时间，再删旧行；
-- 不存在时直接改名。LEAST/GREATEST 在 PostgreSQL 中会忽略 NULL。
DO $$
DECLARE
    item RECORD;
BEGIN
    FOR item IN
        SELECT * FROM (VALUES
            (39::bigint, '协议栈全景', 'PPP 协议'),
            (38::bigint, 'CSMA协议',   'CSMA 协议')
        ) AS m(id, old_tag, new_tag)
    LOOP
        UPDATE weak_point t
        SET correct_count  = t.correct_count + s.correct_count,
            wrong_count    = t.wrong_count + s.wrong_count,
            mastery        = GREATEST(t.mastery, s.mastery),
            next_review_at = LEAST(t.next_review_at, s.next_review_at),
            last_answered_at = GREATEST(t.last_answered_at, s.last_answered_at),
            updated_at     = NOW()
        FROM weak_point s
        WHERE s.id = item.id
          AND s.tag = item.old_tag
          AND t.user_id = s.user_id
          AND t.knowledge_base_id IS NOT DISTINCT FROM s.knowledge_base_id
          AND t.tag = item.new_tag
          AND t.id <> s.id;

        DELETE FROM weak_point s
        WHERE s.id = item.id
          AND s.tag = item.old_tag
          AND EXISTS (
              SELECT 1 FROM weak_point t
              WHERE t.user_id = s.user_id
                AND t.knowledge_base_id IS NOT DISTINCT FROM s.knowledge_base_id
                AND t.tag = item.new_tag
                AND t.id <> s.id
          );

        UPDATE weak_point s
        SET tag = item.new_tag, updated_at = NOW()
        WHERE s.id = item.id
          AND s.tag = item.old_tag;
    END LOOP;
END $$;

-- ---------------------------------------------------------------- 4. 核对
-- 4.1 应返回 0 行：仍有章节编号 / 目录级词 / 中英文无空格
SELECT 'dirty_tag' AS check_name, id, tag
FROM quiz_question
WHERE tag ~ '^\s*\d'
   OR tag IN ('要点速查', '协议栈全景')
   OR tag ~ '[一-龥][A-Za-z0-9]';

-- 4.2 标签分布
SELECT 'tag_distribution' AS check_name, tag, COUNT(*) AS question_count
FROM quiz_question
GROUP BY tag
ORDER BY tag;

-- 4.3 薄弱点
SELECT 'weak_point' AS check_name, id, user_id, knowledge_base_id, tag,
       mastery, correct_count, wrong_count, next_review_at
FROM weak_point
ORDER BY id;

COMMIT;

-- ---------------------------------------------------------------- 回滚
-- BEGIN;
-- UPDATE quiz_question q
-- SET tag = b.tag, chapter_path = b.chapter_path
-- FROM quiz_question_tag_backup_20261117 b
-- WHERE q.id = b.id;
-- DELETE FROM weak_point;
-- INSERT INTO weak_point SELECT * FROM weak_point_backup_20261117;
-- COMMIT;
