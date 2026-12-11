BEGIN;

ALTER TABLE lakes
    ADD COLUMN IF NOT EXISTS osm_type VARCHAR(10),
    ADD COLUMN IF NOT EXISTS osm_id BIGINT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_lakes_osm_identity
    ON lakes (osm_type, osm_id)
    WHERE osm_type IS NOT NULL AND osm_id IS NOT NULL;

COMMIT;
