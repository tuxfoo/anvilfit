-- Shifts the circles drawn over the hidden ends of a person's shared routes (the same way for all their
-- routes). Random and never sent anywhere, so a coach can't work out the shift and undo it.
ALTER TABLE users ADD COLUMN route_zone_seed BIGINT NOT NULL DEFAULT floor((random() - 0.5) * 9.0e18)::bigint;
