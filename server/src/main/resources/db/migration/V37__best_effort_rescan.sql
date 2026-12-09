-- The change-feed position each workout was scanned at: distance recorded during a workout that
-- arrives after the workout itself (a long history import) gets it scanned again.
ALTER TABLE best_effort_scans ADD COLUMN scanned_seq BIGINT NOT NULL DEFAULT 0;
