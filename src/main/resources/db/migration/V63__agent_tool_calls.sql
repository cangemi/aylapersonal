CREATE TABLE agent_tool_calls (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES chat_jobs(id) ON DELETE CASCADE,
    tool_name varchar(100) NOT NULL,
    started_at timestamptz NOT NULL,
    duration_ms bigint NOT NULL CHECK (duration_ms >= 0),
    status varchar(12) NOT NULL CHECK (status IN ('SUCCESS', 'ERROR', 'CACHED')),
    payload jsonb,
    response jsonb
);

CREATE INDEX agent_tool_calls_job ON agent_tool_calls(job_id, id);

ALTER TABLE ai_usage_events
    ADD COLUMN model_load_ms bigint,
    ADD COLUMN prompt_ms bigint,
    ADD COLUMN generation_ms bigint;
