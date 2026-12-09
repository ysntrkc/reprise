CREATE TABLE oauth_grants (
    id            uuid         PRIMARY KEY,
    user_id       uuid         NOT NULL,
    client_id     text         NOT NULL,
    client_name   varchar(80)  NOT NULL,
    redirect_uri  text         NOT NULL,
    resource      text         NOT NULL,
    last_used_at  timestamptz,
    revoked_at    timestamptz,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_oauth_grants_user FOREIGN KEY (user_id) REFERENCES users (id)
);
CREATE INDEX idx_oauth_grants_user ON oauth_grants (user_id);

CREATE TABLE oauth_grant_scopes (
    grant_id  uuid         NOT NULL,
    scope     varchar(40)  NOT NULL,
    CONSTRAINT pk_oauth_grant_scopes PRIMARY KEY (grant_id, scope),
    CONSTRAINT fk_oauth_grant_scopes_grant FOREIGN KEY (grant_id) REFERENCES oauth_grants (id),
    -- The api_token_scopes list without the symptom scopes: OAuth never grants them (Key Decision 6).
    CONSTRAINT chk_oauth_grant_scopes_scope CHECK (scope IN (
        'exercises:read','exercises:write',
        'sessions:read','sessions:write',
        'routines:read','routines:write',
        'measurements:read','measurements:write',
        'analytics:read',
        'places:read'
    ))
);

CREATE TABLE oauth_tokens (
    id          uuid         PRIMARY KEY,
    grant_id    uuid         NOT NULL,
    kind        varchar(8)   NOT NULL,
    token_hash  char(64)     NOT NULL,
    expires_at  timestamptz  NOT NULL,
    spent_at    timestamptz,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_oauth_tokens_grant FOREIGN KEY (grant_id) REFERENCES oauth_grants (id),
    CONSTRAINT chk_oauth_tokens_kind CHECK (kind IN ('ACCESS','REFRESH'))
);
CREATE UNIQUE INDEX idx_oauth_tokens_hash ON oauth_tokens (token_hash);
CREATE INDEX        idx_oauth_tokens_grant ON oauth_tokens (grant_id);
