CREATE TABLE routines (
    id                 uuid          PRIMARY KEY,
    owner_id           uuid          NOT NULL,
    name               varchar(120)  NOT NULL,
    description        text,
    place              varchar(30),
    is_archived        boolean       NOT NULL DEFAULT false,
    origin_routine_id  uuid,
    version            integer       NOT NULL DEFAULT 1,
    deleted_at         timestamptz,
    client_updated_at  timestamptz,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_routines_owner  FOREIGN KEY (owner_id)          REFERENCES users (id),
    CONSTRAINT fk_routines_origin FOREIGN KEY (origin_routine_id) REFERENCES routines (id),
    CONSTRAINT chk_routines_place CHECK (place IS NULL OR place IN ('GYM','HOME','OUTDOOR'))
);
CREATE INDEX idx_routines_owner ON routines (owner_id, is_archived);

CREATE TABLE routine_exercises (
    id                   uuid          PRIMARY KEY,
    routine_id           uuid          NOT NULL,
    exercise_id          uuid,
    custom_name          varchar(160),
    order_index          smallint      NOT NULL,
    kind                 varchar(20)   NOT NULL DEFAULT 'STRENGTH',
    target_sets          smallint,
    target_reps          varchar(20),
    target_rest_seconds  smallint,
    note                 text,
    version              integer       NOT NULL DEFAULT 1,
    deleted_at           timestamptz,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    updated_at           timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_routine_exercises_routine  FOREIGN KEY (routine_id)  REFERENCES routines (id),
    CONSTRAINT fk_routine_exercises_exercise FOREIGN KEY (exercise_id) REFERENCES exercises (id),
    CONSTRAINT chk_routine_exercises_kind CHECK (kind IN ('STRENGTH','CARDIO','HOLD')),
    -- BR-01: an exercise must be identified, by catalogue reference or by name
    CONSTRAINT chk_routine_exercises_identity
        CHECK (exercise_id IS NOT NULL OR custom_name IS NOT NULL)
);
CREATE INDEX idx_routine_exercises_routine ON routine_exercises (routine_id, order_index);

CREATE TABLE routine_shares (
    id                    uuid         PRIMARY KEY,
    routine_id            uuid         NOT NULL,
    shared_by_user_id     uuid         NOT NULL,
    shared_with_user_id   uuid,
    share_token           char(32),
    status                varchar(20)  NOT NULL,
    expires_at            timestamptz,
    responded_at          timestamptz,
    created_at            timestamptz  NOT NULL DEFAULT now(),
    updated_at            timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_routine_shares_routine     FOREIGN KEY (routine_id)          REFERENCES routines (id),
    CONSTRAINT fk_routine_shares_shared_by   FOREIGN KEY (shared_by_user_id)   REFERENCES users (id),
    CONSTRAINT fk_routine_shares_shared_with FOREIGN KEY (shared_with_user_id) REFERENCES users (id),
    CONSTRAINT chk_routine_shares_status
        CHECK (status IN ('PENDING','ACCEPTED','DECLINED','REVOKED'))
);
CREATE UNIQUE INDEX idx_routine_shares_token ON routine_shares (share_token)
    WHERE share_token IS NOT NULL;
CREATE INDEX idx_routine_shares_recipient ON routine_shares (shared_with_user_id, status);
