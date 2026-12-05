CREATE TABLE account_chat_provider (
    user_id varchar(255) PRIMARY KEY REFERENCES chat_users(user_id) ON DELETE CASCADE,
    openai_enabled boolean NOT NULL DEFAULT false,
    openai_model varchar(150) NOT NULL,
    openai_key_encrypted text NOT NULL
);
