CREATE TABLE workout_sessions (
    id                 uuid          PRIMARY KEY,
    user_id            uuid          NOT NULL,
    routine_id         uuid,
    performed_on       date          NOT NULL,
    place              varchar(30),
    status             varchar(20)   NOT NULL DEFAULT 'DRAFT',
    started_at         timestamptz,
    completed_at       timestamptz,
    duration_seconds   integer,
    perceived_effort   smallint,
    note               text,
    version            integer       NOT NULL DEFAULT 1,
    deleted_at         timestamptz,
    client_updated_at  timestamptz,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_sessions_user    FOREIGN KEY (user_id)    REFERENCES users (id),
    CONSTRAINT fk_sessions_routine FOREIGN KEY (routine_id) REFERENCES routines (id),
    CONSTRAINT chk_sessions_status CHECK (status IN ('DRAFT','COMPLETED')),
    CONSTRAINT chk_sessions_effort
        CHECK (perceived_effort IS NULL OR perceived_effort BETWEEN 1 AND 10),
    -- BR-02: a completed session must record when it completed
    CONSTRAINT chk_sessions_completed
        CHECK (status <> 'COMPLETED' OR completed_at IS NOT NULL)
);
CREATE INDEX idx_sessions_user_performed ON workout_sessions (user_id, performed_on DESC);
CREATE INDEX idx_sessions_sync           ON workout_sessions (user_id, updated_at);
CREATE INDEX idx_sessions_status         ON workout_sessions (user_id, status)
    WHERE status = 'DRAFT';

CREATE TABLE session_exercises (
    id            uuid          PRIMARY KEY,
    session_id    uuid          NOT NULL,
    exercise_id   uuid,
    custom_name   varchar(160),
    order_index   smallint      NOT NULL,
    kind          varchar(20)   NOT NULL,
    note          text,
    version       integer       NOT NULL DEFAULT 1,
    deleted_at    timestamptz,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_session_exercises_session  FOREIGN KEY (session_id)  REFERENCES workout_sessions (id),
    CONSTRAINT fk_session_exercises_exercise FOREIGN KEY (exercise_id) REFERENCES exercises (id),
    CONSTRAINT chk_session_exercises_kind CHECK (kind IN ('STRENGTH','CARDIO','HOLD')),
    -- BR-01
    CONSTRAINT chk_session_exercises_identity
        CHECK (exercise_id IS NOT NULL OR custom_name IS NOT NULL)
);
CREATE INDEX idx_session_exercises_session  ON session_exercises (session_id, order_index);
CREATE INDEX idx_session_exercises_exercise ON session_exercises (exercise_id);

CREATE TABLE exercise_sets (
    id                   uuid           PRIMARY KEY,
    session_exercise_id  uuid           NOT NULL,
    set_index            smallint       NOT NULL,
    set_type             varchar(20)    NOT NULL DEFAULT 'WORKING',
    reps                 smallint,
    reps_label           varchar(20),
    weight_kg            numeric(6,2),
    per_side             boolean        NOT NULL DEFAULT false,
    duration_seconds     integer,
    distance_km          numeric(6,3),
    rpm                  smallint,
    rir                  smallint,
    rest_seconds         smallint,
    is_completed         boolean        NOT NULL DEFAULT true,
    note                 varchar(255),
    version              integer        NOT NULL DEFAULT 1,
    deleted_at           timestamptz,
    created_at           timestamptz    NOT NULL DEFAULT now(),
    updated_at           timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT fk_sets_session_exercise
        FOREIGN KEY (session_exercise_id) REFERENCES session_exercises (id),
    CONSTRAINT chk_sets_type CHECK (set_type IN ('WARMUP','WORKING','DROP','FAILURE')),
    CONSTRAINT chk_sets_rir  CHECK (rir IS NULL OR rir BETWEEN 0 AND 10)
);
CREATE INDEX idx_sets_session_exercise ON exercise_sets (session_exercise_id, set_index);
