-- F8 补丁：生成失败也留痕
-- 模型调用失败（无 Key / 限流 / 超时）时，把错误文案作为 ASSISTANT 消息落库并标 error=true，
-- 这样刷新历史仍能看到“这次提问没答出来”，而不是只剩一条孤零零的提问。
-- 多轮上下文读取时会排除 error=true 的消息，错误文案不会注入 Prompt。
ALTER TABLE chat_message ADD COLUMN error BOOLEAN NOT NULL DEFAULT FALSE;
