-- F11 扩展：评测结果自动评分（LLM 当裁判）
-- auto_score/auto_note 与人工评分分开存，自动评分永远不覆盖人工结论。
ALTER TABLE eval_result ADD COLUMN auto_score INTEGER;
ALTER TABLE eval_result ADD COLUMN auto_note VARCHAR(500);

-- 自动评分是异步任务：RUNNING 表示进行中，前端轮询它决定何时刷新结果
ALTER TABLE eval_run ADD COLUMN auto_score_status VARCHAR(20);
ALTER TABLE eval_run ADD COLUMN auto_scored_at TIMESTAMPTZ;
