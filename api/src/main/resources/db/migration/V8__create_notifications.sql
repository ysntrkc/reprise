CREATE TABLE push_subscriptions (
    id                uuid          PRIMARY KEY,
    user_id           uuid          NOT NULL,
    endpoint          text          NOT NULL,
    p256dh_key        text          NOT NULL,
    auth_key          text          NOT NULL,
    user_agent        varchar(255),
    last_success_at   timestamptz,
    last_failure_at   timestamptz,
    created_at        timestamptz   NOT NULL DEFAULT now(),
    updated_at        timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_push_subscriptions_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX idx_push_subscriptions_endpoint ON push_subscriptions (endpoint);
CREATE INDEX        idx_push_subscriptions_user     ON push_subscriptions (user_id);

CREATE TABLE reminders (
    id            uuid          PRIMARY KEY,
    user_id       uuid          NOT NULL,
    days_of_week  smallint[]    NOT NULL,
    time_of_day   time          NOT NULL,
    timezone      varchar(64)   NOT NULL,
    message       varchar(160),
    is_enabled    boolean       NOT NULL DEFAULT true,
    last_sent_at  timestamptz,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_reminders_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX idx_reminders_user ON reminders (user_id, is_enabled);

CREATE TABLE data_export_requests (
    id               uuid         PRIMARY KEY,
    user_id          uuid         NOT NULL,
    status           varchar(20)  NOT NULL,
    file_path        text,
    file_size_bytes  bigint,
    requested_at     timestamptz  NOT NULL,
    completed_at     timestamptz,
    expires_at       timestamptz,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    updated_at       timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_data_export_requests_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_data_export_requests_status
        CHECK (status IN ('PENDING','PROCESSING','READY','EXPIRED','FAILED'))
);
CREATE INDEX idx_data_export_requests_user ON data_export_requests (user_id, status);
