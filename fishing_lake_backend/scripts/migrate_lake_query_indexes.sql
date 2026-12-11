CREATE INDEX IF NOT EXISTS idx_lakes_normalized_name_id
    ON lakes (lower(btrim(name)), lake_id DESC);
