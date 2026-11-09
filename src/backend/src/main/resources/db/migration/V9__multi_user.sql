-- F18 多用户独立空间：账号、登录会话、每用户 LLM 配置、知识库/会话归属
-- 设计：
--   1) 单库单 schema，行级 user_id 隔离；document/chunk 由 knowledge_base_id 派生归属，不冗余 user_id
--   2) 迁移即创建管理员占位行（id=1），密码由 AdminBootstrap 按 ADMIN_PASSWORD 写入
--   3) 现有知识库与会话全部归给管理员；之后由应用层按 user_id 强制过滤
--   4) 知识库唯一约束从全局 name 改为 (user_id, name)

-- 1) 用户表
CREATE TABLE app_user (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(50)  NOT NULL UNIQUE,   -- 应用层统一转小写
    password_hash VARCHAR(100) NOT NULL,          -- BCrypt；'!' 表示尚未设置
    display_name  VARCHAR(50),
    role          VARCHAR(20)  NOT NULL DEFAULT 'USER',   -- ADMIN / USER
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE / DISABLED
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 管理员占位行：密码哈希由 AdminBootstrap 在启动时按 ADMIN_PASSWORD 写入
INSERT INTO app_user (id, username, password_hash, display_name, role)
VALUES (1, 'admin', '!', '管理员', 'ADMIN');
SELECT setval('app_user_id_seq', GREATEST((SELECT MAX(id) FROM app_user), 1));

-- 2) 登录会话：数据库只存 token 的 SHA-256，明文 token 只存在于浏览器 Cookie
CREATE TABLE user_session (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT      NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    token_hash   CHAR(64)    NOT NULL UNIQUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at   TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_user_session_user_id ON user_session(user_id);
CREATE INDEX idx_user_session_expires_at ON user_session(expires_at);

-- 3) 每用户 LLM 配置：api_key 只存密文（AES-256-GCM）
CREATE TABLE user_llm_config (
    user_id        BIGINT PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    provider       VARCHAR(50)  NOT NULL,
    base_url       VARCHAR(255) NOT NULL,
    model          VARCHAR(100) NOT NULL,
    api_key_cipher TEXT         NOT NULL,   -- base64(iv || ciphertext || tag)
    api_key_masked VARCHAR(64)  NOT NULL,   -- 如 sk-****abcd
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- 4) 知识库加 user_id，并把老数据归给管理员
ALTER TABLE knowledge_base ADD COLUMN user_id BIGINT;
UPDATE knowledge_base SET user_id = 1 WHERE user_id IS NULL;
ALTER TABLE knowledge_base ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE knowledge_base
    ADD CONSTRAINT fk_knowledge_base_user
    FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;
ALTER TABLE knowledge_base DROP CONSTRAINT IF EXISTS knowledge_base_name_key;
CREATE UNIQUE INDEX uk_knowledge_base_user_name ON knowledge_base(user_id, name);
CREATE INDEX idx_knowledge_base_user_id ON knowledge_base(user_id);

-- 5) 会话加 user_id：会话在删库后仍保留，必须有独立的归属字段
ALTER TABLE chat_session ADD COLUMN user_id BIGINT;
UPDATE chat_session SET user_id = 1 WHERE user_id IS NULL;
ALTER TABLE chat_session ALTER COLUMN user_id SET NOT NULL;
ALTER TABLE chat_session
    ADD CONSTRAINT fk_chat_session_user
    FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;
CREATE INDEX idx_chat_session_user_id ON chat_session(user_id);
