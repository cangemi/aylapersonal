ALTER TABLE user_agent_settings DROP CONSTRAINT user_agent_settings_chat_route_check;
ALTER TABLE user_agent_settings ADD CONSTRAINT user_agent_settings_chat_route_check
    CHECK (chat_route IN ('HERMES', 'OLLAMA', 'OLLAMA_ONLY'));

ALTER TABLE chat_jobs ADD COLUMN local_only boolean NOT NULL DEFAULT false;
