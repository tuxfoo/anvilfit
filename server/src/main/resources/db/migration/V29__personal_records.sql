-- Personal records: each workout's best efforts (fastest 1 km, 5 km… within it), worked out on the
-- server from its route or distance records. Records and their history are read from these, so
-- leaving a workout out of records brings back whatever was best before it.

CREATE TABLE best_efforts (
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- The workout (an exercise_session record), or a hand-entered effort's own id.
    source_id   UUID NOT NULL,
    sport       TEXT NOT NULL,
    distance_m  INT NOT NULL,
    seconds     DOUBLE PRECISION NOT NULL,
    achieved_at TIMESTAMPTZ NOT NULL,
    -- route, distance, average or manual.
    source      TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (source_id, sport, distance_m)
);
CREATE INDEX best_efforts_user_idx ON best_efforts (user_id, sport, distance_m, seconds);

-- Which version of each workout the efforts were worked out from (also workouts with none).
CREATE TABLE best_effort_scans (
    workout_id UUID PRIMARY KEY,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    version    BIGINT NOT NULL
);
CREATE INDEX best_effort_scans_user_idx ON best_effort_scans (user_id);

-- Workouts the member left out of records (a drive saved as a run, a walk saved as a run).
CREATE TABLE best_effort_exclusions (
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    workout_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, workout_id)
);
