-- Foods a member keeps to log again with one tap: a copy of one of their food entries (without its
-- photos and note), so it stays when that entry is deleted. One per barcode, or per name without one.
CREATE TABLE food_favourites (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    food_key    TEXT NOT NULL,
    payload     JSONB NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, food_key)
);
