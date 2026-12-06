-- A comment thread on one whole day of a member's (their food, activity and check-ins together).
-- Comments on it are rows in comments (record_id = the day thread's id, member_id = the member).
CREATE TABLE day_threads (
    id        UUID PRIMARY KEY,
    member_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    day       DATE NOT NULL,
    UNIQUE (member_id, day)
);
