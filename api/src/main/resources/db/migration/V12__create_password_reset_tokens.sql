-- Single-use, short-lived password reset tokens. Like refresh_tokens this table has an id
-- and created_at but no updated_at: a row is created once and marked used once.
CREATE TABLE password_reset_tokens (
    id          uuid         PRIMARY KEY,
    user_id     uuid         NOT NULL,
    token_hash  char(64)     NOT NULL,
    expires_at  timestamptz  NOT NULL,
    used_at     timestamptz,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_password_reset_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX idx_password_reset_tokens_hash ON password_reset_tokens (token_hash);
CREATE INDEX        idx_password_reset_tokens_user ON password_reset_tokens (user_id);
