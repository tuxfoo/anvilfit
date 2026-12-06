-- SPDX-License-Identifier: AGPL-3.0-or-later
-- Products looked up by barcode in an outside food database (Open Food Facts), shared by everyone on
-- the server so each product is fetched once. `response` is the database's answer (null = not found).
CREATE TABLE food_products (
    barcode     TEXT PRIMARY KEY,
    response    JSONB,
    fetched_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A member's own food entries by barcode (the next scan of the same product finds them).
CREATE INDEX records_nutrition_barcode_idx ON records (user_id, (payload ->> 'barcode'), start_time DESC)
    WHERE kind = 'nutrition' AND payload ? 'barcode';
