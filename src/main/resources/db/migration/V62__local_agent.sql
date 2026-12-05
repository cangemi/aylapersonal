ALTER TABLE chat_conversations RENAME COLUMN hermes_session_id TO session_id;
ALTER TABLE hermes_configuration RENAME TO ayla_agent_configuration;
ALTER TABLE proactive_messages ADD COLUMN files_json jsonb NOT NULL DEFAULT '[]';

ALTER TABLE voice_settings ALTER COLUMN voice SET DEFAULT 'female-portuguese';

UPDATE voice_settings
SET voice = CASE WHEN voice = 'pt-BR-AntonioNeural' THEN 'male-portuguese' ELSE 'female-portuguese' END
WHERE voice LIKE 'pt-BR-%';

UPDATE user_agent_settings
SET voice = CASE WHEN voice = 'pt-BR-AntonioNeural' THEN 'male-portuguese' ELSE 'female-portuguese' END
WHERE voice LIKE 'pt-BR-%';

-- Give locally archived turns a visible transcript, preserving existing local messages and notices.
INSERT INTO proactive_messages(id,user_id,conversation_id,role,text,source,source_id,created_at)
SELECT gen_random_uuid(), t.user_id, t.conversation_id, line.role, left(line.text, 4000),
       'archived-turn', t.id, t.created_at + line.delay
FROM conversation_context_turns t
JOIN chat_conversations c ON c.id=t.conversation_id AND c.deleted_at IS NULL
CROSS JOIN LATERAL (VALUES ('user',t.user_message, interval '0'),
                          ('assistant',t.assistant_message, interval '1 microsecond')) AS line(role,text,delay)
WHERE btrim(line.text) <> '' AND NOT EXISTS (
    SELECT 1 FROM proactive_messages p
    WHERE p.conversation_id=t.conversation_id AND p.user_id=t.user_id AND p.source='local-turn'
      AND p.role='assistant' AND left(t.assistant_message,4000)=p.text
      AND p.created_at BETWEEN t.created_at - interval '5 seconds' AND t.created_at + interval '5 seconds'
);
