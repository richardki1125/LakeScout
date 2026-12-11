-- ============================================================================
-- Migration: Allow both Polygon and MultiPolygon water boundaries in lakes.boundary
-- so concave lakes, multi-basin reservoirs, and lakes with islands can store
-- their exact OpenStreetMap water geometry in PostGIS.
-- ============================================================================
BEGIN;

ALTER TABLE lakes
    ALTER COLUMN boundary TYPE GEOGRAPHY(Geometry, 4326)
    USING boundary::geography;

CREATE INDEX IF NOT EXISTS idx_lakes_boundary
    ON lakes USING GIST (boundary);

COMMIT;
