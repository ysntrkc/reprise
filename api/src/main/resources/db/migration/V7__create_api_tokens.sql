CREATE TABLE api_tokens (
    id            uuid         PRIMARY KEY,
    user_id       uuid         NOT NULL,
    name          varchar(80)  NOT NULL,
    token_hash    char(64)     NOT NULL,
    token_prefix  char(8)      NOT NULL,
    expires_at    timestamptz,
    last_used_at  timestamptz,
    revoked_at    timestamptz,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_api_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE UNIQUE INDEX idx_api_tokens_hash ON api_tokens (token_hash);
CREATE INDEX        idx_api_tokens_user ON api_tokens (user_id);

CREATE TABLE api_token_scopes (
    token_id  uuid         NOT NULL,
    scope     varchar(40)  NOT NULL,
    CONSTRAINT pk_api_token_scopes PRIMARY KEY (token_id, scope),
    CONSTRAINT fk_api_token_scopes_token FOREIGN KEY (token_id) REFERENCES api_tokens (id),
    CONSTRAINT chk_api_token_scopes_scope CHECK (scope IN (
        'exercises:read','exercises:write',
        'sessions:read','sessions:write',
        'routines:read','routines:write',
        'measurements:read','measurements:write',
        'symptoms:read','symptoms:write',
        'analytics:read'
    ))
);
