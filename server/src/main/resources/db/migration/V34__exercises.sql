-- The exercise library: seeded from the bundled open datasets (seed_id set), plus exercises coaches
-- write or copy (seed_id null). Coaches choose which ones members see.
CREATE TABLE exercises (
    id          UUID PRIMARY KEY,
    -- "fedb:<id>" or "wger:<uuid>" for the bundled ones.
    seed_id     TEXT UNIQUE,
    name        TEXT NOT NULL,
    data        JSONB NOT NULL,
    published   BOOLEAN NOT NULL DEFAULT TRUE,
    -- The exercise this one was copied from.
    based_on    UUID REFERENCES exercises (id) ON DELETE SET NULL,
    created_by  UUID REFERENCES users (id) ON DELETE SET NULL,
    -- Kept for workouts that use it, but out of the library.
    deleted     BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX exercises_name_idx ON exercises (lower(name));

-- Which version of each bundled dataset is loaded.
CREATE TABLE library_seed (
    key     TEXT PRIMARY KEY,
    version TEXT NOT NULL
);
