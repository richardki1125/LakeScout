-- ============================================================================
-- Migration: Rename Hungarian table and index names to consistent English names
-- Safe to run on an existing database initialized with the previous schema.
-- ============================================================================
BEGIN;

ALTER TABLE IF EXISTS szolgaltatasok RENAME TO amenities;
ALTER TABLE IF EXISTS szolgaltatas_kapcsolat RENAME TO lake_amenities;
ALTER TABLE IF EXISTS ertekelesek RENAME TO reviews;
ALTER TABLE IF EXISTS kepek RENAME TO photos;
ALTER TABLE IF EXISTS kedvencek RENAME TO favorites;
ALTER TABLE IF EXISTS viz_adatok RENAME TO water_reports;

ALTER INDEX IF EXISTS idx_ertekelesek_lake_id RENAME TO idx_reviews_lake_id;
ALTER INDEX IF EXISTS idx_ertekelesek_user_id RENAME TO idx_reviews_user_id;
ALTER INDEX IF EXISTS idx_kepek_lake_id RENAME TO idx_photos_lake_id;
ALTER INDEX IF EXISTS idx_viz_adatok_lake_id RENAME TO idx_water_reports_lake_id;

COMMIT;
