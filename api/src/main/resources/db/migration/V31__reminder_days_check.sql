-- A reminder lists one to seven days, each 1 (Monday) to 7 (Sunday). The service normalises the
-- list; this keeps a bad row out whatever writes it.
ALTER TABLE reminders
    ADD CONSTRAINT chk_reminders_days_of_week
        CHECK (cardinality(days_of_week) BETWEEN 1 AND 7
               AND days_of_week <@ '{1,2,3,4,5,6,7}'::smallint[]);

-- An account has one weekly reminder. The service checks first and answers 409; this closes the
-- race between two requests that both pass the check.
CREATE UNIQUE INDEX idx_reminders_user_id ON reminders (user_id);
