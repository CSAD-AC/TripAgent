CREATE TABLE IF NOT EXISTS conversation (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL DEFAULT 'anonymous',
    title VARCHAR(255),
    mode VARCHAR(16) NOT NULL DEFAULT 'react',
    status VARCHAR(16) NOT NULL DEFAULT 'active',
    message_count INT NOT NULL DEFAULT 0,
    model VARCHAR(128),
    first_message VARCHAR(500),
    summary CLOB,
    created_at TIMESTAMP(3) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_conversation_user ON conversation(user_id);
CREATE INDEX IF NOT EXISTS idx_conversation_updated ON conversation(updated_at);

CREATE TABLE IF NOT EXISTS message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    conversation_id VARCHAR(36) NOT NULL,
    role VARCHAR(16) NOT NULL,
    content CLOB,
    metadata CLOB,
    model VARCHAR(128),
    token_count INT,
    prompt_tokens INT,
    completion_tokens INT,
    trace_id VARCHAR(64),
    sequence_num INT NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_message_conversation_seq UNIQUE (conversation_id, sequence_num)
);

CREATE INDEX IF NOT EXISTS idx_message_conversation ON message(conversation_id, sequence_num);

DROP TABLE IF EXISTS memory_revision;
DROP TABLE IF EXISTS memory_ingest_event;
DROP TABLE IF EXISTS memory_item;
DROP TABLE IF EXISTS user_memory;

CREATE TABLE IF NOT EXISTS memory_block (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    block_type VARCHAR(16) NOT NULL,
    content CLOB NOT NULL,
    char_count INT NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 0,
    generated_edited_at TIMESTAMP(3),
    last_change_source VARCHAR(24) NOT NULL DEFAULT 'INIT',
    last_changed_at TIMESTAMP(3),
    created_at TIMESTAMP(3) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_memory_block UNIQUE (user_id, block_type)
);

CREATE TABLE IF NOT EXISTS memory_user_prompt (
    user_id VARCHAR(64) PRIMARY KEY,
    content CLOB NOT NULL,
    char_count INT NOT NULL DEFAULT 0,
    version INT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP(3) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL
);

CREATE TABLE IF NOT EXISTS memory_raw_event (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(64),
    message_id BIGINT,
    event_key VARCHAR(64) NOT NULL,
    content VARCHAR(2000) NOT NULL,
    candidate_json CLOB,
    source VARCHAR(16) NOT NULL,
    event_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    result_status VARCHAR(24),
    result_json CLOB,
    error_message VARCHAR(500),
    attempt_count INT NOT NULL DEFAULT 0,
    processed_at TIMESTAMP(3),
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_raw_event_key UNIQUE (user_id, event_key)
);

CREATE INDEX IF NOT EXISTS idx_raw_event_pending ON memory_raw_event(event_status, created_at);
CREATE INDEX IF NOT EXISTS idx_raw_event_user_status ON memory_raw_event(user_id, event_status, created_at);

CREATE TABLE IF NOT EXISTS memory_block_revision (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    block_type VARCHAR(16) NOT NULL,
    old_content CLOB,
    new_content CLOB NOT NULL,
    change_source VARCHAR(16) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_block_revision ON memory_block_revision(user_id, block_type, created_at);

CREATE TABLE IF NOT EXISTS memory_consolidation_watermark (
    user_id VARCHAR(64) PRIMARY KEY,
    last_message_id BIGINT,
    last_run_at TIMESTAMP(3)
);

CREATE TABLE IF NOT EXISTS trip_plan (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(36),
    title VARCHAR(255),
    current_version_id VARCHAR(36),
    created_at TIMESTAMP(3) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL,
    deleted_at TIMESTAMP(3)
);

CREATE INDEX IF NOT EXISTS idx_trip_plan_user_updated ON trip_plan(user_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_trip_plan_conversation ON trip_plan(conversation_id);

CREATE TABLE IF NOT EXISTS plan_version (
    id VARCHAR(36) PRIMARY KEY,
    plan_id VARCHAR(36) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    version_no INT NOT NULL,
    parent_version_id VARCHAR(36),
    created_by_run_id VARCHAR(36),
    artifact_refs_json CLOB NOT NULL,
    summary_json CLOB,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_plan_version_no UNIQUE (plan_id, version_no)
);

CREATE INDEX IF NOT EXISTS idx_plan_version_user_plan ON plan_version(user_id, plan_id, created_at);

CREATE TABLE IF NOT EXISTS graph_run (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    plan_id VARCHAR(36),
    base_plan_version_id VARCHAR(36),
    conversation_id VARCHAR(36),
    parent_run_id VARCHAR(36),
    fork_after_seq BIGINT,
    purpose VARCHAR(16) NOT NULL,
    graph_version VARCHAR(32) NOT NULL,
    status VARCHAR(24) NOT NULL,
    fact_policy_snapshot_json CLOB,
    context_snapshot_json CLOB,
    input_json CLOB NOT NULL,
    reuse_plan_json CLOB,
    idempotency_key VARCHAR(128),
    error_code VARCHAR(64),
    error_message VARCHAR(500),
    created_at TIMESTAMP(3) NOT NULL,
    finished_at TIMESTAMP(3),
    CONSTRAINT uk_graph_run_idempotency UNIQUE (user_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_graph_run_user_plan ON graph_run(user_id, plan_id, created_at);
CREATE INDEX IF NOT EXISTS idx_graph_run_parent ON graph_run(parent_run_id, created_at);

CREATE TABLE IF NOT EXISTS graph_impact_preview (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    base_run_id VARCHAR(36) NOT NULL,
    base_plan_version_id VARCHAR(36),
    mutation_json CLOB NOT NULL,
    impact_json CLOB NOT NULL,
    base_fingerprint VARCHAR(64) NOT NULL,
    graph_version VARCHAR(32) NOT NULL,
    expires_at TIMESTAMP(3) NOT NULL,
    consumed_at TIMESTAMP(3),
    consumed_by_run_id VARCHAR(36),
    created_at TIMESTAMP(3) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_graph_preview_user_expiry ON graph_impact_preview(user_id, expires_at);
CREATE INDEX IF NOT EXISTS idx_graph_preview_base ON graph_impact_preview(base_run_id);

CREATE TABLE IF NOT EXISTS graph_node_invocation (
    id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    node_id VARCHAR(32) NOT NULL,
    invocation_no INT NOT NULL,
    iteration_no INT NOT NULL DEFAULT 0,
    invocation_key VARCHAR(128) NOT NULL,
    node_version VARCHAR(32) NOT NULL,
    input_projection_json CLOB,
    input_fingerprint VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL,
    source_artifact_id VARCHAR(36),
    output_artifact_id VARCHAR(36),
    fact_version_ids_json CLOB,
    started_at TIMESTAMP(3) NOT NULL,
    finished_at TIMESTAMP(3),
    CONSTRAINT uk_graph_invocation_no UNIQUE (run_id, invocation_no)
);

CREATE INDEX IF NOT EXISTS idx_graph_invocation_node ON graph_node_invocation(run_id, node_id, invocation_no);

CREATE TABLE IF NOT EXISTS graph_node_attempt (
    id VARCHAR(36) PRIMARY KEY,
    invocation_id VARCHAR(36) NOT NULL,
    attempt_no INT NOT NULL,
    status VARCHAR(24) NOT NULL,
    model_name VARCHAR(128),
    prompt_version VARCHAR(64),
    token_usage_json CLOB,
    duration_ms BIGINT,
    error_code VARCHAR(64),
    error_message VARCHAR(500),
    started_at TIMESTAMP(3) NOT NULL,
    finished_at TIMESTAMP(3),
    CONSTRAINT uk_graph_attempt_no UNIQUE (invocation_id, attempt_no)
);

CREATE TABLE IF NOT EXISTS graph_node_call (
    id VARCHAR(36) PRIMARY KEY,
    invocation_id VARCHAR(36) NOT NULL,
    attempt_id VARCHAR(36) NOT NULL,
    call_index INT NOT NULL,
    call_type VARCHAR(16) NOT NULL,
    provider VARCHAR(64),
    model_or_tool_name VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    request_json CLOB,
    response_json CLOB,
    status VARCHAR(24) NOT NULL,
    duration_ms BIGINT,
    token_usage_json CLOB,
    error_code VARCHAR(64),
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_graph_call_index UNIQUE (attempt_id, call_index)
);

CREATE INDEX IF NOT EXISTS idx_graph_call_invocation ON graph_node_call(invocation_id, call_index);

CREATE TABLE IF NOT EXISTS graph_artifact (
    id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    invocation_id VARCHAR(36) NOT NULL,
    node_id VARCHAR(32) NOT NULL,
    artifact_type VARCHAR(32) NOT NULL,
    schema_version VARCHAR(16) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    payload_json CLOB NOT NULL,
    evidence_refs_json CLOB,
    assumptions_json CLOB,
    created_at TIMESTAMP(3) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_graph_artifact_run_node ON graph_artifact(run_id, node_id, created_at);
CREATE INDEX IF NOT EXISTS idx_graph_artifact_invocation ON graph_artifact(invocation_id);

CREATE TABLE IF NOT EXISTS graph_event (
    id VARCHAR(36) PRIMARY KEY,
    run_id VARCHAR(36) NOT NULL,
    seq BIGINT NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    payload_json CLOB NOT NULL,
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_graph_event_seq UNIQUE (run_id, seq)
);

CREATE TABLE IF NOT EXISTS fact_record (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    logical_key VARCHAR(255) NOT NULL,
    version INT NOT NULL,
    fact_kind VARCHAR(32) NOT NULL,
    scope_json CLOB,
    value_json CLOB NOT NULL,
    source_type VARCHAR(32) NOT NULL,
    source_ref VARCHAR(512) NOT NULL,
    fetched_at TIMESTAMP(3) NOT NULL,
    source_updated_at TIMESTAMP(3),
    valid_until TIMESTAMP(3),
    validity_status VARCHAR(24) NOT NULL,
    confidence VARCHAR(24) NOT NULL,
    supersedes_fact_id VARCHAR(36),
    created_at TIMESTAMP(3) NOT NULL,
    CONSTRAINT uk_fact_user_key_version UNIQUE (user_id, logical_key, version)
);

CREATE INDEX IF NOT EXISTS idx_fact_user_key_created ON fact_record(user_id, logical_key, created_at);
CREATE INDEX IF NOT EXISTS idx_fact_user_kind_valid ON fact_record(user_id, fact_kind, valid_until);
