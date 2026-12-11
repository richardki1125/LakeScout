-- ============================================================================
-- Cleanup: Remove virtual OSM stream/river centerlines whose pin falls inside
-- a lake/reservoir water polygon (e.g. "Pârâul Roșu" routed inside "Lacul Roșu")
-- and deduplicate nearby same-name OSM records while preferring polygon-backed,
-- enriched, and owner-managed lakes.
-- ============================================================================
BEGIN;

-- 1. If a non-polygon row with the SAME name sits inside (or within 8.5 km of)
--    a polygon-backed lake, migrate its metadata and drop the redundant row.
CREATE TEMP TABLE _same_name_poly_merge ON COMMIT DROP AS
SELECT DISTINCT ON (non_poly.lake_id)
    non_poly.lake_id AS drop_lake_id,
    poly.lake_id AS keep_lake_id
FROM lakes AS non_poly
JOIN lakes AS poly
  ON poly.lake_id <> non_poly.lake_id
 AND poly.boundary IS NOT NULL
 AND lower(btrim(poly.name)) = lower(btrim(non_poly.name))
 AND (
      (ST_Intersects(poly.boundary, non_poly.location)
       AND ST_Covers(poly.boundary::geometry, non_poly.location::geometry))
      OR ST_DWithin(poly.location, non_poly.location, 8500)
 )
WHERE non_poly.owner_id IS NULL
  AND non_poly.boundary IS NULL
ORDER BY
    non_poly.lake_id,
    ST_Covers(poly.boundary::geometry, non_poly.location::geometry) DESC,
    ST_Distance(poly.location, non_poly.location) ASC;

INSERT INTO photos (lake_id, user_id, photo_url, caption, is_approved)
SELECT DISTINCT m.keep_lake_id, p.user_id, p.photo_url, p.caption, p.is_approved
FROM photos p
JOIN _same_name_poly_merge m ON p.lake_id = m.drop_lake_id
WHERE NOT EXISTS (
    SELECT 1 FROM photos existing
    WHERE existing.lake_id = m.keep_lake_id AND existing.photo_url = p.photo_url
);

INSERT INTO favorites (user_id, lake_id, created_at)
SELECT f.user_id, m.keep_lake_id, f.created_at
FROM favorites f
JOIN _same_name_poly_merge m ON f.lake_id = m.drop_lake_id
ON CONFLICT (user_id, lake_id) DO NOTHING;

INSERT INTO lake_amenities (lake_id, amenity_id)
SELECT m.keep_lake_id, la.amenity_id
FROM lake_amenities la
JOIN _same_name_poly_merge m ON la.lake_id = m.drop_lake_id
ON CONFLICT (lake_id, amenity_id) DO NOTHING;

UPDATE water_reports wr
SET lake_id = m.keep_lake_id
FROM _same_name_poly_merge m
WHERE wr.lake_id = m.drop_lake_id;

UPDATE lakes target
SET description = COALESCE(NULLIF(btrim(target.description), ''), src.description)
FROM _same_name_poly_merge m
JOIN lakes src ON src.lake_id = m.drop_lake_id
WHERE target.lake_id = m.keep_lake_id
  AND (target.description IS NULL OR btrim(target.description) = '')
  AND src.description IS NOT NULL AND btrim(src.description) <> '';

DELETE FROM lakes
WHERE lake_id IN (SELECT drop_lake_id FROM _same_name_poly_merge);

-- 2. Remove remaining virtual OSM waterway/point pins (boundary IS NULL,
--    owner_id IS NULL) whose coordinate lies strictly inside any lake polygon.
DELETE FROM lakes AS inner_row
WHERE inner_row.owner_id IS NULL
  AND inner_row.boundary IS NULL
  AND EXISTS (
      SELECT 1
      FROM lakes AS container
      WHERE container.lake_id <> inner_row.lake_id
        AND container.boundary IS NOT NULL
        AND ST_Intersects(container.boundary, inner_row.location)
        AND ST_Covers(container.boundary::geometry, inner_row.location::geometry)
  );

-- 3. Deduplicate remaining nearby same-name OSM records:
--    - Polygon-backed lakes: merge within 1.5 km
--    - Non-polygon waterways/points: merge within 8.5 km
CREATE TEMP TABLE _lake_dedup_map ON COMMIT DROP AS
WITH poly_clustered AS (
    SELECT
        l.lake_id,
        'poly:' || lower(btrim(l.name)) AS grp,
        l.location,
        (l.osm_type IS NOT NULL) AS has_osm,
        (l.description IS NOT NULL AND btrim(l.description) <> '') AS has_desc,
        EXISTS (SELECT 1 FROM photos p WHERE p.lake_id = l.lake_id) AS has_photo,
        ST_Area(l.boundary) AS area_m2,
        ST_ClusterDBSCAN(
            ST_Transform(l.location::geometry, 3857),
            eps := 1500,
            minpoints := 1
        ) OVER (PARTITION BY lower(btrim(l.name))) AS cluster_id
    FROM lakes l
    WHERE l.owner_id IS NULL AND l.boundary IS NOT NULL
),
line_clustered AS (
    SELECT
        l.lake_id,
        'line:' || lower(btrim(l.name)) AS grp,
        l.location,
        (l.osm_type IS NOT NULL) AS has_osm,
        (l.description IS NOT NULL AND btrim(l.description) <> '') AS has_desc,
        EXISTS (SELECT 1 FROM photos p WHERE p.lake_id = l.lake_id) AS has_photo,
        0.0::double precision AS area_m2,
        ST_ClusterDBSCAN(
            ST_Transform(l.location::geometry, 3857),
            eps := 8500,
            minpoints := 1
        ) OVER (PARTITION BY lower(btrim(l.name))) AS cluster_id
    FROM lakes l
    WHERE l.owner_id IS NULL AND l.boundary IS NULL
),
all_clustered AS (
    SELECT * FROM poly_clustered
    UNION ALL
    SELECT * FROM line_clustered
),
cluster_centroids AS (
    SELECT
        grp,
        cluster_id,
        ST_Centroid(ST_Collect(location::geometry))::geography AS centroid
    FROM all_clustered
    GROUP BY grp, cluster_id
),
ranked AS (
    SELECT
        c.lake_id,
        FIRST_VALUE(c.lake_id) OVER (
            PARTITION BY c.grp, c.cluster_id
            ORDER BY
                c.has_desc DESC,
                c.has_photo DESC,
                c.area_m2 DESC,
                c.has_osm DESC,
                ST_Distance(c.location, cc.centroid) ASC,
                c.lake_id ASC
        ) AS keep_lake_id
    FROM all_clustered c
    JOIN cluster_centroids cc
      ON cc.grp = c.grp AND cc.cluster_id = c.cluster_id
)
SELECT lake_id AS dup_lake_id, keep_lake_id
FROM ranked
WHERE lake_id <> keep_lake_id;

INSERT INTO photos (lake_id, user_id, photo_url, caption, is_approved)
SELECT DISTINCT m.keep_lake_id, p.user_id, p.photo_url, p.caption, p.is_approved
FROM photos p
JOIN _lake_dedup_map m ON p.lake_id = m.dup_lake_id
WHERE NOT EXISTS (
    SELECT 1 FROM photos existing
    WHERE existing.lake_id = m.keep_lake_id AND existing.photo_url = p.photo_url
);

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

UPDATE lakes target
SET description = COALESCE(NULLIF(btrim(target.description), ''), src.description)
FROM _lake_dedup_map m
JOIN lakes src ON src.lake_id = m.dup_lake_id
WHERE target.lake_id = m.keep_lake_id
  AND (target.description IS NULL OR btrim(target.description) = '')
  AND src.description IS NOT NULL AND btrim(src.description) <> '';

DELETE FROM lakes
WHERE lake_id IN (SELECT dup_lake_id FROM _lake_dedup_map);

COMMIT;
