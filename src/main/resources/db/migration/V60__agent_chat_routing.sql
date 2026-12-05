ALTER TABLE user_agent_settings ADD COLUMN chat_route varchar(16)
    CHECK (chat_route IN ('HERMES', 'OLLAMA'));
