CREATE TABLE `trip_plan` (
    `id`                  VARCHAR(36)  NOT NULL PRIMARY KEY,
    `user_id`             VARCHAR(64)  NOT NULL,
    `conversation_id`     VARCHAR(36)  NULL,
    `title`               VARCHAR(255) NULL,
    `current_version_id`  VARCHAR(36)  NULL,
    `created_at`          DATETIME(3)  NOT NULL,
    `updated_at`          DATETIME(3)  NOT NULL,
    `deleted_at`          DATETIME(3)  NULL,
    KEY `idx_trip_plan_user_updated` (`user_id`, `updated_at`),
    KEY `idx_trip_plan_conversation` (`conversation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `plan_version` (
    `id`                   VARCHAR(36)  NOT NULL PRIMARY KEY,
    `plan_id`              VARCHAR(36)  NOT NULL,
    `user_id`              VARCHAR(64)  NOT NULL,
    `version_no`           INT          NOT NULL,
    `parent_version_id`    VARCHAR(36)  NULL,
    `created_by_run_id`    VARCHAR(36)  NULL,
    `artifact_refs_json`   LONGTEXT     NOT NULL,
    `summary_json`         LONGTEXT     NULL,
    `status`               VARCHAR(32)  NOT NULL,
    `created_at`           DATETIME(3)  NOT NULL,
    UNIQUE KEY `uk_plan_version_no` (`plan_id`, `version_no`),
    KEY `idx_plan_version_user_plan` (`user_id`, `plan_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_run` (
    `id`                         VARCHAR(36)  NOT NULL PRIMARY KEY,
    `user_id`                    VARCHAR(64)  NOT NULL,
    `plan_id`                    VARCHAR(36)  NULL,
    `base_plan_version_id`       VARCHAR(36)  NULL,
    `conversation_id`            VARCHAR(36)  NULL,
    `parent_run_id`              VARCHAR(36)  NULL,
    `fork_after_seq`             BIGINT       NULL,
    `purpose`                    VARCHAR(16)  NOT NULL,
    `graph_version`              VARCHAR(32)  NOT NULL,
    `status`                     VARCHAR(24)  NOT NULL,
    `fact_policy_snapshot_json`  LONGTEXT     NULL,
    `context_snapshot_json`      LONGTEXT     NULL,
    `input_json`                 LONGTEXT     NOT NULL,
    `reuse_plan_json`            LONGTEXT     NULL,
    `idempotency_key`            VARCHAR(128) NULL,
    `error_code`                 VARCHAR(64)  NULL,
    `error_message`              VARCHAR(500) NULL,
    `created_at`                 DATETIME(3)  NOT NULL,
    `finished_at`                DATETIME(3)  NULL,
    UNIQUE KEY `uk_graph_run_idempotency` (`user_id`, `idempotency_key`),
    KEY `idx_graph_run_user_plan` (`user_id`, `plan_id`, `created_at`),
    KEY `idx_graph_run_parent` (`parent_run_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_impact_preview` (
    `id`                    VARCHAR(36)  NOT NULL PRIMARY KEY,
    `user_id`               VARCHAR(64)  NOT NULL,
    `base_run_id`           VARCHAR(36)  NOT NULL,
    `base_plan_version_id`  VARCHAR(36)  NULL,
    `mutation_json`         LONGTEXT     NOT NULL,
    `impact_json`           LONGTEXT     NOT NULL,
    `base_fingerprint`      VARCHAR(64)  NOT NULL,
    `graph_version`         VARCHAR(32)  NOT NULL,
    `expires_at`            DATETIME(3)  NOT NULL,
    `consumed_at`           DATETIME(3)  NULL,
    `consumed_by_run_id`    VARCHAR(36)  NULL,
    `created_at`            DATETIME(3)  NOT NULL,
    KEY `idx_graph_preview_user_expiry` (`user_id`, `expires_at`),
    KEY `idx_graph_preview_base` (`base_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_node_invocation` (
    `id`                     VARCHAR(36)  NOT NULL PRIMARY KEY,
    `run_id`                 VARCHAR(36)  NOT NULL,
    `node_id`                VARCHAR(32)  NOT NULL,
    `invocation_no`          INT          NOT NULL,
    `iteration_no`           INT          NOT NULL DEFAULT 0,
    `invocation_key`         VARCHAR(128) NOT NULL,
    `node_version`           VARCHAR(32)  NOT NULL,
    `input_projection_json`  LONGTEXT     NULL,
    `input_fingerprint`      VARCHAR(64)  NOT NULL,
    `status`                 VARCHAR(24)  NOT NULL,
    `source_artifact_id`     VARCHAR(36)  NULL,
    `output_artifact_id`     VARCHAR(36)  NULL,
    `fact_version_ids_json`  LONGTEXT     NULL,
    `started_at`             DATETIME(3)  NOT NULL,
    `finished_at`            DATETIME(3)  NULL,
    UNIQUE KEY `uk_graph_invocation_no` (`run_id`, `invocation_no`),
    KEY `idx_graph_invocation_node` (`run_id`, `node_id`, `invocation_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_node_attempt` (
    `id`                VARCHAR(36)  NOT NULL PRIMARY KEY,
    `invocation_id`     VARCHAR(36)  NOT NULL,
    `attempt_no`        INT          NOT NULL,
    `status`            VARCHAR(24)  NOT NULL,
    `model_name`        VARCHAR(128) NULL,
    `prompt_version`    VARCHAR(64)  NULL,
    `token_usage_json`  LONGTEXT     NULL,
    `duration_ms`       BIGINT       NULL,
    `error_code`        VARCHAR(64)  NULL,
    `error_message`     VARCHAR(500) NULL,
    `started_at`        DATETIME(3)  NOT NULL,
    `finished_at`       DATETIME(3)  NULL,
    UNIQUE KEY `uk_graph_attempt_no` (`invocation_id`, `attempt_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_node_call` (
    `id`                  VARCHAR(36)  NOT NULL PRIMARY KEY,
    `invocation_id`       VARCHAR(36)  NOT NULL,
    `attempt_id`          VARCHAR(36)  NOT NULL,
    `call_index`          INT          NOT NULL,
    `call_type`           VARCHAR(16)  NOT NULL,
    `provider`            VARCHAR(64)  NULL,
    `model_or_tool_name`  VARCHAR(128) NOT NULL,
    `request_hash`        VARCHAR(64)  NOT NULL,
    `request_json`        LONGTEXT     NULL,
    `response_json`       LONGTEXT     NULL,
    `status`              VARCHAR(24)  NOT NULL,
    `duration_ms`         BIGINT       NULL,
    `token_usage_json`    LONGTEXT     NULL,
    `error_code`          VARCHAR(64)  NULL,
    `created_at`          DATETIME(3)  NOT NULL,
    UNIQUE KEY `uk_graph_call_index` (`attempt_id`, `call_index`),
    KEY `idx_graph_call_invocation` (`invocation_id`, `call_index`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_artifact` (
    `id`                 VARCHAR(36)  NOT NULL PRIMARY KEY,
    `run_id`             VARCHAR(36)  NOT NULL,
    `invocation_id`      VARCHAR(36)  NOT NULL,
    `node_id`            VARCHAR(32)  NOT NULL,
    `artifact_type`      VARCHAR(32)  NOT NULL,
    `schema_version`     VARCHAR(16)  NOT NULL,
    `content_hash`       VARCHAR(64)  NOT NULL,
    `payload_json`       LONGTEXT     NOT NULL,
    `evidence_refs_json` LONGTEXT     NULL,
    `assumptions_json`   LONGTEXT     NULL,
    `created_at`         DATETIME(3)  NOT NULL,
    KEY `idx_graph_artifact_run_node` (`run_id`, `node_id`, `created_at`),
    KEY `idx_graph_artifact_invocation` (`invocation_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `graph_event` (
    `id`            VARCHAR(36)  NOT NULL PRIMARY KEY,
    `run_id`        VARCHAR(36)  NOT NULL,
    `seq`           BIGINT       NOT NULL,
    `event_type`    VARCHAR(48)  NOT NULL,
    `payload_json`  LONGTEXT     NOT NULL,
    `created_at`    DATETIME(3)  NOT NULL,
    UNIQUE KEY `uk_graph_event_seq` (`run_id`, `seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `fact_record` (
    `id`                  VARCHAR(36)  NOT NULL PRIMARY KEY,
    `user_id`             VARCHAR(64)  NOT NULL,
    `logical_key`         VARCHAR(255) NOT NULL,
    `version`             INT          NOT NULL,
    `fact_kind`           VARCHAR(32)  NOT NULL,
    `scope_json`          LONGTEXT     NULL,
    `value_json`          LONGTEXT     NOT NULL,
    `source_type`         VARCHAR(32)  NOT NULL,
    `source_ref`          VARCHAR(512) NOT NULL,
    `fetched_at`          DATETIME(3)  NOT NULL,
    `source_updated_at`   DATETIME(3)  NULL,
    `valid_until`         DATETIME(3)  NULL,
    `validity_status`     VARCHAR(24)  NOT NULL,
    `confidence`          VARCHAR(24)  NOT NULL,
    `supersedes_fact_id`  VARCHAR(36)  NULL,
    `created_at`          DATETIME(3)  NOT NULL,
    UNIQUE KEY `uk_fact_user_key_version` (`user_id`, `logical_key`, `version`),
    KEY `idx_fact_user_key_created` (`user_id`, `logical_key`, `created_at`),
    KEY `idx_fact_user_kind_valid` (`user_id`, `fact_kind`, `valid_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
