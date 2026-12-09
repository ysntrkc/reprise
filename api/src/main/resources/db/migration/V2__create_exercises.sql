CREATE TABLE exercises (
    id                 uuid          PRIMARY KEY,
    owner_id           uuid,
    external_id        varchar(120),
    name               varchar(160)  NOT NULL,
    name_normalized    varchar(160)  NOT NULL,
    force              varchar(20),
    level              varchar(20),
    mechanic           varchar(20),
    equipment          varchar(40),
    category           varchar(30),
    primary_muscles    text[]        NOT NULL DEFAULT '{}',
    secondary_muscles  text[]        NOT NULL DEFAULT '{}',
    instructions       jsonb,
    image_paths        text[]        NOT NULL DEFAULT '{}',
    source             varchar(30)   NOT NULL DEFAULT 'FREE_EXERCISE_DB',
    version            integer       NOT NULL DEFAULT 1,
    deleted_at         timestamptz,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_exercises_owner  FOREIGN KEY (owner_id) REFERENCES users (id),
    CONSTRAINT chk_exercises_source CHECK (source IN ('FREE_EXERCISE_DB','USER'))
);

CREATE UNIQUE INDEX idx_exercises_external  ON exercises (external_id)
    WHERE external_id IS NOT NULL;
CREATE INDEX        idx_exercises_owner     ON exercises (owner_id);
CREATE INDEX        idx_exercises_search    ON exercises
    USING GIN (to_tsvector('simple', name_normalized));
CREATE INDEX        idx_exercises_muscles   ON exercises USING GIN (primary_muscles);
CREATE INDEX        idx_exercises_equipment ON exercises (equipment);
