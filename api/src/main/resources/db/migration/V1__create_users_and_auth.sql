CREATE EXTENSION IF NOT EXISTS citext;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
    id                     uuid         PRIMARY KEY,
    email                  citext       NOT NULL,
    password_hash          text         NOT NULL,
    display_name           varchar(80)  NOT NULL,
    locale                 varchar(10)  NOT NULL DEFAULT 'en-GB',
    unit_system            varchar(10)  NOT NULL DEFAULT 'METRIC',
    timezone               varchar(64)  NOT NULL DEFAULT 'Europe/Istanbul',
    role                   varchar(20)  NOT NULL DEFAULT 'USER',
    email_verified_at      timestamptz,
    deletion_requested_at  timestamptz,
    created_at             timestamptz  NOT NULL DEFAULT now(),
    updated_at             timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_unit_system CHECK (unit_system IN ('METRIC','IMPERIAL')),
    CONSTRAINT chk_users_role        CHECK (role IN ('USER','ADMIN'))
);
CREATE UNIQUE INDEX idx_users_email ON users (email);

CREATE TABLE refresh_tokens (
    id           uuid         PRIMARY KEY,
    user_id      uuid         NOT NULL,
    token_hash   char(64)     NOT NULL,
    family_id    uuid         NOT NULL,
    expires_at   timestamptz  NOT NULL,
    revoked_at   timestamptz,
    user_agent   varchar(255),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX idx_refresh_tokens_hash   ON refresh_tokens (token_hash);
CREATE INDEX        idx_refresh_tokens_user   ON refresh_tokens (user_id);
CREATE INDEX        idx_refresh_tokens_family ON refresh_tokens (family_id);
