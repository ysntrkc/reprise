CREATE TABLE symptom_issues (
    id                 uuid         PRIMARY KEY,
    user_id            uuid         NOT NULL,
    title_encrypted    bytea        NOT NULL,
    body_region        varchar(40),
    opened_on          date         NOT NULL,
    resolved_on        date,
    version            integer      NOT NULL DEFAULT 0,
    deleted_at         timestamptz,
    client_updated_at  timestamptz,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    updated_at         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT fk_symptom_issues_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_symptom_issues_resolved
        CHECK (resolved_on IS NULL OR resolved_on >= opened_on)
);

CREATE INDEX idx_symptom_issues_user ON symptom_issues (user_id);

ALTER TABLE symptom_entries
    ADD COLUMN client_updated_at              timestamptz,
    ADD COLUMN related_exercise_id            uuid,
    ADD COLUMN custom_exercise_name_encrypted bytea,
    ADD COLUMN issue_id                       uuid,
    ADD CONSTRAINT fk_symptoms_exercise
        FOREIGN KEY (related_exercise_id) REFERENCES exercises (id),
    ADD CONSTRAINT fk_symptoms_issue
        FOREIGN KEY (issue_id) REFERENCES symptom_issues (id),
    ADD CONSTRAINT chk_symptoms_exercise_identity
        CHECK (related_exercise_id IS NULL OR custom_exercise_name_encrypted IS NULL);

CREATE INDEX idx_symptoms_exercise ON symptom_entries (related_exercise_id);
CREATE INDEX idx_symptoms_issue ON symptom_entries (issue_id);
