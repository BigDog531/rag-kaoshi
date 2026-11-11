-- F11 第 3 步：多模型档案
-- 每个用户可以有多个模型档案（同一厂商不同模型、或不同厂商），聊天时按 profileId 选。
CREATE TABLE llm_model_profile (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    name           VARCHAR(50)  NOT NULL,
    provider       VARCHAR(50)  NOT NULL,
    base_url       VARCHAR(255) NOT NULL,
    model          VARCHAR(100) NOT NULL,
    api_key_cipher TEXT         NOT NULL,
    api_key_masked VARCHAR(64)  NOT NULL,
    input_price    NUMERIC(10,4),
    output_price   NUMERIC(10,4),
    enabled        BOOLEAN NOT NULL DEFAULT TRUE,
    is_default     BOOLEAN NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uk_llm_profile_user_name ON llm_model_profile(user_id, name);
-- 每个用户最多一个默认档案；切换默认时先清空再置位，同一事务内完成
CREATE UNIQUE INDEX uk_llm_profile_user_default ON llm_model_profile(user_id) WHERE is_default;

-- 把 F18 的一对一配置迁成第一个档案；旧表保留不删，代码不再读写
INSERT INTO llm_model_profile
    (user_id, name, provider, base_url, model, api_key_cipher, api_key_masked, is_default)
SELECT user_id, LEFT(model, 50), provider, base_url, model, api_key_cipher, api_key_masked, TRUE
FROM user_llm_config;

-- 流水里记录是哪个档案花掉的钱，档案删除后历史仍保留（SET NULL）
ALTER TABLE llm_usage ADD COLUMN profile_id   BIGINT REFERENCES llm_model_profile(id) ON DELETE SET NULL;
ALTER TABLE llm_usage ADD COLUMN profile_name VARCHAR(50);
