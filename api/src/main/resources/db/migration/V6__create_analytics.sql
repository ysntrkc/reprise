CREATE TABLE personal_records (
    id             uuid           PRIMARY KEY,
    user_id        uuid           NOT NULL,
    exercise_id    uuid,
    exercise_name  varchar(160)   NOT NULL,
    record_type    varchar(30)    NOT NULL,
    value          numeric(10,3)  NOT NULL,
    achieved_on    date           NOT NULL,
    session_id     uuid,
    created_at     timestamptz    NOT NULL DEFAULT now(),
    updated_at     timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT fk_personal_records_user     FOREIGN KEY (user_id)     REFERENCES users (id),
    CONSTRAINT fk_personal_records_exercise FOREIGN KEY (exercise_id) REFERENCES exercises (id),
    CONSTRAINT fk_personal_records_session  FOREIGN KEY (session_id)  REFERENCES workout_sessions (id),
    CONSTRAINT chk_personal_records_type
        CHECK (record_type IN ('MAX_WEIGHT','MAX_REPS','MAX_VOLUME','EST_1RM','MAX_DURATION'))
);
CREATE UNIQUE INDEX idx_pr_user_exercise
    ON personal_records (user_id, exercise_name, record_type);
