-- ============================================================================
-- Migration: Deduplicate split OpenStreetMap river/lake segments using PostGIS
-- ST_ClusterDBSCAN while preserving user/owner-created lakes and distinct
-- real lakes that happen to share a name in different regions.
-- ============================================================================
BEGIN;

CREATE TEMP TABLE _lake_dedup_map ON COMMIT DROP AS
WITH osm_clustered AS (
    SELECT
        l.lake_id,
        lower(btrim(l.name)) AS norm_name,
        l.location,
        l.osm_type,
        (l.description IS NOT NULL AND btrim(l.description) <> '') AS has_desc,
        EXISTS (SELECT 1 FROM photos p WHERE p.lake_id = l.lake_id) AS has_photo,
        ST_ClusterDBSCAN(
            ST_Transform(l.location::geometry, 3857),
            eps := 12000,
            minpoints := 1
        ) OVER (PARTITION BY lower(btrim(l.name))) AS cluster_id
    FROM lakes l
    WHERE l.owner_id IS NULL
),
cluster_centroids AS (
    SELECT
        norm_name,
        cluster_id,
        ST_Centroid(ST_Collect(location::geometry))::geography AS centroid
    FROM osm_clustered
    GROUP BY norm_name, cluster_id
),
ranked AS (
    SELECT
        c.lake_id,
        c.norm_name,
        c.cluster_id,
        FIRST_VALUE(c.lake_id) OVER (
            PARTITION BY c.norm_name, c.cluster_id
            ORDER BY
                c.has_desc DESC,
                c.has_photo DESC,
                (c.osm_type IS NOT NULL) DESC,
                ST_Distance(c.location, cc.centroid) ASC,
                c.lake_id ASC
        ) AS keep_lake_id
    FROM osm_clustered c
    JOIN cluster_centroids cc
      ON cc.norm_name = c.norm_name AND cc.cluster_id = c.cluster_id
)
SELECT lake_id AS dup_lake_id, keep_lake_id
FROM ranked
WHERE lake_id <> keep_lake_id;

-- Preserve unique photos from duplicate rows before deleting them
INSERT INTO photos (lake_id, user_id, photo_url, caption, is_approved)
SELECT DISTINCT m.keep_lake_id, p.user_id, p.photo_url, p.caption, p.is_approved
FROM photos p
JOIN _lake_dedup_map m ON p.lake_id = m.dup_lake_id
WHERE NOT EXISTS (
    SELECT 1
    FROM photos existing
    WHERE existing.lake_id = m.keep_lake_id
      AND existing.photo_url = p.photo_url
);

-- Preserve favorites, amenities, and water reports
INSERT INTO favorites (user_id, lake_id, created_at)
SELECT f.user_id, m.keep_lake_id, f.created_at
FROM favorites f
JOIN _lake_dedup_map m ON f.lake_id = m.dup_lake_id
ON CONFLICT (user_id, lake_id) DO NOTHING;

INSERT INTO lake_amenities (lake_id, amenity_id)
SELECT m.keep_lake_id, la.amenity_id
FROM lake_amenities la
JOIN _lake_dedup_map m ON la.lake_id = m.dup_lake_id
ON CONFLICT (lake_id, amenity_id) DO NOTHING;

UPDATE water_reports wr
SET lake_id = m.keep_lake_id
FROM _lake_dedup_map m
WHERE wr.lake_id = m.dup_lake_id;

-- Delete redundant duplicate OSM segment rows
DELETE FROM lakes
WHERE lake_id IN (SELECT dup_lake_id FROM _lake_dedup_map);

COMMIT;
