ALTER TABLE whatsapp_instances ADD COLUMN personal_test_group_chat_id varchar(128);
ALTER TABLE whatsapp_chats ADD COLUMN local_test boolean NOT NULL DEFAULT false;

DROP INDEX whatsapp_one_primary;
CREATE UNIQUE INDEX whatsapp_one_primary_per_scope ON whatsapp_chats(instance_id, local_test)
    WHERE enabled AND NOT mention_only;
