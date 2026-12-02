-- FinRecon schema. Written to run on MySQL 8 (production) and H2 in MySQL mode (tests).
-- Money is DECIMAL(19,4); never floating point. Every business table carries org_id for tenant isolation.

CREATE TABLE organizations (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    name          VARCHAR(160) NOT NULL,
    base_currency VARCHAR(3)   NOT NULL DEFAULT 'INR',
    day_first     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    DATETIME(6)  NOT NULL
);

CREATE TABLE users (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id        BIGINT       NOT NULL,
    email         VARCHAR(190) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    full_name     VARCHAR(160) NOT NULL,
    user_role     VARCHAR(20)  NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    DATETIME(6)  NOT NULL,
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT fk_users_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);

CREATE TABLE sources (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id            BIGINT       NOT NULL,
    name              VARCHAR(120) NOT NULL,
    source_type       VARCHAR(30)  NOT NULL,
    currency          VARCHAR(3)   NOT NULL,
    sign_convention   VARCHAR(30)  NOT NULL,
    invert_direction  BOOLEAN      NOT NULL DEFAULT FALSE,
    analytics_primary BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at        DATETIME(6)  NOT NULL,
    CONSTRAINT uk_sources_name UNIQUE (org_id, name),
    CONSTRAINT fk_sources_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);

CREATE TABLE ingestion_batches (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id               BIGINT        NOT NULL,
    source_id            BIGINT        NOT NULL,
    file_name            VARCHAR(255)  NOT NULL,
    file_hash            VARCHAR(64)   NOT NULL,
    file_size            BIGINT        NOT NULL,
    file_format          VARCHAR(10)   NOT NULL,
    detected_type        VARCHAR(30),
    detection_confidence DECIMAL(5, 2),
    detection_reason     VARCHAR(255),
    storage_key          VARCHAR(255)  NOT NULL,
    status               VARCHAR(20)   NOT NULL,
    headers_json         TEXT,
    header_fingerprint   VARCHAR(64),
    mapping_json         TEXT,
    mapping_confidence   DECIMAL(5, 2),
    mapping_origin       VARCHAR(20),
    total_rows           INT           NOT NULL DEFAULT 0,
    imported_rows        INT           NOT NULL DEFAULT 0,
    duplicate_rows       INT           NOT NULL DEFAULT 0,
    suspect_rows         INT           NOT NULL DEFAULT 0,
    error_rows           INT           NOT NULL DEFAULT 0,
    total_inflow         DECIMAL(19, 4),
    total_outflow        DECIMAL(19, 4),
    period_from          DATE,
    period_to            DATE,
    message              VARCHAR(1000),
    uploaded_by          BIGINT        NOT NULL,
    created_at           DATETIME(6)   NOT NULL,
    completed_at         DATETIME(6),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT fk_batches_source FOREIGN KEY (source_id) REFERENCES sources (id)
);
CREATE INDEX ix_batches_org_hash ON ingestion_batches (org_id, file_hash);
CREATE INDEX ix_batches_org_created ON ingestion_batches (org_id, created_at);

CREATE TABLE ingestion_errors (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    batch_id BIGINT        NOT NULL,
    line_no  INT           NOT NULL,
    kind     VARCHAR(20)   NOT NULL,
    reason   VARCHAR(500)  NOT NULL,
    raw_data TEXT,
    CONSTRAINT fk_errors_batch FOREIGN KEY (batch_id) REFERENCES ingestion_batches (id)
);
CREATE INDEX ix_errors_batch ON ingestion_errors (batch_id);

CREATE TABLE transactions (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id              BIGINT         NOT NULL,
    source_id           BIGINT         NOT NULL,
    batch_id            BIGINT         NOT NULL,
    txn_date            DATE           NOT NULL,
    value_date          DATE,
    period_key          VARCHAR(7)     NOT NULL,
    amount              DECIMAL(19, 4) NOT NULL,
    direction           VARCHAR(10)    NOT NULL,
    currency            VARCHAR(3)     NOT NULL,
    description         VARCHAR(500),
    norm_description    VARCHAR(500),
    counterparty        VARCHAR(255),
    norm_counterparty   VARCHAR(255),
    reference           VARCHAR(120),
    invoice_number      VARCHAR(80),
    account_ref         VARCHAR(80),
    category            VARCHAR(80),
    category_source     VARCHAR(20),
    category_confidence DECIMAL(5, 2),
    ref_tokens          VARCHAR(500),
    fingerprint         VARCHAR(80)    NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    duplicate_of_id     BIGINT,
    duplicate_score     DECIMAL(5, 2),
    line_no             INT,
    raw_data            TEXT,
    created_at          DATETIME(6)    NOT NULL,
    version             BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_txn_fingerprint UNIQUE (org_id, source_id, fingerprint),
    CONSTRAINT fk_txn_source FOREIGN KEY (source_id) REFERENCES sources (id),
    CONSTRAINT fk_txn_batch FOREIGN KEY (batch_id) REFERENCES ingestion_batches (id)
);
CREATE INDEX ix_txn_org_period ON transactions (org_id, period_key);
CREATE INDEX ix_txn_org_source_date ON transactions (org_id, source_id, txn_date);
CREATE INDEX ix_txn_org_status ON transactions (org_id, status);
CREATE INDEX ix_txn_org_amount ON transactions (org_id, amount);

CREATE TABLE accounting_periods (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id     BIGINT      NOT NULL,
    period_key VARCHAR(7)  NOT NULL,
    status     VARCHAR(10) NOT NULL,
    closed_by  BIGINT,
    closed_at  DATETIME(6),
    CONSTRAINT uk_period UNIQUE (org_id, period_key)
);

CREATE TABLE recon_rules (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id                BIGINT         NOT NULL,
    date_tolerance_days   INT            NOT NULL DEFAULT 3,
    amount_tolerance_abs  DECIMAL(19, 4) NOT NULL DEFAULT 1.0000,
    amount_tolerance_pct  DECIMAL(7, 4)  NOT NULL DEFAULT 0.0000,
    auto_match_score      DECIMAL(5, 2)  NOT NULL DEFAULT 85.00,
    suggest_score         DECIMAL(5, 2)  NOT NULL DEFAULT 60.00,
    group_matching        BOOLEAN        NOT NULL DEFAULT TRUE,
    max_group_size        INT            NOT NULL DEFAULT 4,
    duplicate_window_days INT            NOT NULL DEFAULT 3,
    duplicate_threshold   DECIMAL(5, 2)  NOT NULL DEFAULT 0.85,
    high_value_threshold  DECIMAL(19, 4) NOT NULL DEFAULT 100000.0000,
    updated_at            DATETIME(6)    NOT NULL,
    version               BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_rules_org UNIQUE (org_id)
);

CREATE TABLE recon_runs (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id           BIGINT         NOT NULL,
    period_key       VARCHAR(7)     NOT NULL,
    source_a_id      BIGINT         NOT NULL,
    source_b_id      BIGINT         NOT NULL,
    status           VARCHAR(20)    NOT NULL,
    idempotency_key  VARCHAR(100),
    count_a          INT            NOT NULL DEFAULT 0,
    count_b          INT            NOT NULL DEFAULT 0,
    auto_matched     INT            NOT NULL DEFAULT 0,
    suggested        INT            NOT NULL DEFAULT 0,
    unmatched_a      INT            NOT NULL DEFAULT 0,
    unmatched_b      INT            NOT NULL DEFAULT 0,
    inflow_a         DECIMAL(19, 4) NOT NULL DEFAULT 0,
    outflow_a        DECIMAL(19, 4) NOT NULL DEFAULT 0,
    inflow_b         DECIMAL(19, 4) NOT NULL DEFAULT 0,
    outflow_b        DECIMAL(19, 4) NOT NULL DEFAULT 0,
    tally_status     VARCHAR(20),
    rules_snapshot   TEXT,
    message          VARCHAR(1000),
    created_by       BIGINT         NOT NULL,
    started_at       DATETIME(6)    NOT NULL,
    finished_at      DATETIME(6),
    version          BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_run_idem UNIQUE (org_id, idempotency_key)
);
CREATE INDEX ix_runs_org_period ON recon_runs (org_id, period_key);

CREATE TABLE recon_matches (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id               BIGINT         NOT NULL,
    run_id               BIGINT         NOT NULL,
    match_type           VARCHAR(20)    NOT NULL,
    status               VARCHAR(20)    NOT NULL,
    score                DECIMAL(5, 1)  NOT NULL,
    amount_difference    DECIMAL(19, 4) NOT NULL DEFAULT 0,
    date_difference_days INT            NOT NULL DEFAULT 0,
    explanation_json     TEXT,
    note                 VARCHAR(500),
    decided_by           BIGINT,
    decided_at           DATETIME(6),
    created_at           DATETIME(6)    NOT NULL,
    version              BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT fk_match_run FOREIGN KEY (run_id) REFERENCES recon_runs (id)
);
CREATE INDEX ix_match_run ON recon_matches (run_id, status);

CREATE TABLE recon_match_items (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    match_id       BIGINT     NOT NULL,
    transaction_id BIGINT     NOT NULL,
    side           VARCHAR(1) NOT NULL,
    CONSTRAINT fk_mi_match FOREIGN KEY (match_id) REFERENCES recon_matches (id),
    CONSTRAINT fk_mi_txn FOREIGN KEY (transaction_id) REFERENCES transactions (id)
);
CREATE INDEX ix_mi_txn ON recon_match_items (transaction_id);
CREATE INDEX ix_mi_match ON recon_match_items (match_id);

CREATE TABLE recon_exceptions (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id          BIGINT         NOT NULL,
    run_id          BIGINT,
    exception_type  VARCHAR(30)    NOT NULL,
    severity        VARCHAR(10)    NOT NULL,
    status          VARCHAR(20)    NOT NULL,
    transaction_id  BIGINT,
    match_id        BIGINT,
    amount          DECIMAL(19, 4),
    period_key      VARCHAR(7),
    details         VARCHAR(1000),
    assigned_to     BIGINT,
    resolution      VARCHAR(30),
    resolution_note VARCHAR(1000),
    resolved_by     BIGINT,
    resolved_at     DATETIME(6),
    created_at      DATETIME(6)    NOT NULL,
    version         BIGINT         NOT NULL DEFAULT 0
);
CREATE INDEX ix_exc_org_status ON recon_exceptions (org_id, status);
CREATE INDEX ix_exc_run ON recon_exceptions (run_id);
CREATE INDEX ix_exc_txn ON recon_exceptions (transaction_id);

-- Append-only, hash-chained audit trail: row_hash = SHA-256(prev_hash + row content).
CREATE TABLE audit_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id      BIGINT       NOT NULL,
    actor_id    BIGINT,
    actor_email VARCHAR(190),
    action      VARCHAR(60)  NOT NULL,
    entity_type VARCHAR(40)  NOT NULL,
    entity_id   VARCHAR(40),
    details     TEXT,
    prev_hash   VARCHAR(64)  NOT NULL,
    row_hash    VARCHAR(64)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL
);
CREATE INDEX ix_audit_org ON audit_log (org_id, id);

-- Learning tables -----------------------------------------------------------------------------------
CREATE TABLE mapping_templates (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id             BIGINT      NOT NULL,
    source_id          BIGINT,
    header_fingerprint VARCHAR(64) NOT NULL,
    headers_json       TEXT        NOT NULL,
    mapping_json       TEXT        NOT NULL,
    usage_count        INT         NOT NULL DEFAULT 0,
    created_at         DATETIME(6) NOT NULL,
    updated_at         DATETIME(6) NOT NULL,
    CONSTRAINT uk_template UNIQUE (org_id, header_fingerprint)
);

CREATE TABLE learned_synonyms (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id      BIGINT       NOT NULL,
    header_norm VARCHAR(120) NOT NULL,
    field_name  VARCHAR(30)  NOT NULL,
    hits        INT          NOT NULL DEFAULT 1,
    CONSTRAINT uk_synonym UNIQUE (org_id, header_norm, field_name)
);

CREATE TABLE category_rules (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id            BIGINT       NOT NULL,
    norm_counterparty VARCHAR(255) NOT NULL,
    category          VARCHAR(80)  NOT NULL,
    hits              INT          NOT NULL DEFAULT 1,
    rule_origin       VARCHAR(20)  NOT NULL,
    CONSTRAINT uk_cat_rule UNIQUE (org_id, norm_counterparty)
);

CREATE TABLE category_token_stats (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id   BIGINT      NOT NULL,
    token    VARCHAR(80) NOT NULL,
    category VARCHAR(80) NOT NULL,
    hits     INT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_cat_token UNIQUE (org_id, token, category)
);

CREATE TABLE category_doc_stats (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id   BIGINT      NOT NULL,
    category VARCHAR(80) NOT NULL,
    docs     INT         NOT NULL DEFAULT 0,
    CONSTRAINT uk_cat_docs UNIQUE (org_id, category)
);

CREATE TABLE counterparty_aliases (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    org_id        BIGINT       NOT NULL,
    name_a        VARCHAR(255) NOT NULL,
    name_b        VARCHAR(255) NOT NULL,
    confirmations INT          NOT NULL DEFAULT 1,
    CONSTRAINT uk_alias UNIQUE (org_id, name_a, name_b)
);
