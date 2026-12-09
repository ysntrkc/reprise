CREATE TABLE body_measurements (
    id                uuid          PRIMARY KEY,
    user_id           uuid          NOT NULL,
    measured_on       date          NOT NULL,
    weight_kg         numeric(5,2),
    body_fat_percent  numeric(4,1),
    waist_cm          numeric(5,1),
    chest_cm          numeric(5,1),
    hip_cm            numeric(5,1),
    arm_cm            numeric(5,1),
    thigh_cm          numeric(5,1),
    neck_cm           numeric(5,1),
    note              text,
    version           integer       NOT NULL DEFAULT 1,
    deleted_at        timestamptz,
    created_at        timestamptz   NOT NULL DEFAULT now(),
    updated_at        timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_body_measurements_user FOREIGN KEY (user_id) REFERENCES users (id)
);
-- BR-04: one measurement per user per day, ignoring tombstones
CREATE UNIQUE INDEX idx_measurements_user_date ON body_measurements (user_id, measured_on)
    WHERE deleted_at IS NULL;

CREATE TABLE symptom_entries (
    id                     uuid          PRIMARY KEY,
    user_id                uuid          NOT NULL,
    occurred_on            date          NOT NULL,
    body_region            varchar(40)   NOT NULL,
    severity               smallint      NOT NULL,
    description_encrypted  bytea,
    tags                   text[]        NOT NULL DEFAULT '{}',
    related_session_id     uuid,
    version                integer       NOT NULL DEFAULT 1,
    deleted_at             timestamptz,
    created_at             timestamptz   NOT NULL DEFAULT now(),
    updated_at             timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_symptom_entries_user    FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_symptom_entries_session
        FOREIGN KEY (related_session_id) REFERENCES workout_sessions (id),
    CONSTRAINT chk_symptom_entries_severity CHECK (severity BETWEEN 0 AND 10)
);
CREATE INDEX idx_symptoms_user_date ON symptom_entries (user_id, occurred_on DESC);
