-- ============================================================================
-- LAKESCOUT DATABASE SCHEMA (PostgreSQL + PostGIS)
-- ============================================================================

-- 1. Enable PostGIS extension
CREATE EXTENSION IF NOT EXISTS postgis;

-- 2. Users table
CREATE TABLE users (
    user_id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) UNIQUE NOT NULL,
    email VARCHAR(255) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL DEFAULT 'user' CHECK (role IN ('user', 'owner', 'admin')),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 3. Lakes table (includes owner and extended metadata)
CREATE TABLE lakes (
    lake_id BIGSERIAL PRIMARY KEY,
    owner_id BIGINT REFERENCES users(user_id) ON DELETE SET NULL,
    name VARCHAR(150) NOT NULL,
    osm_type VARCHAR(10),
    osm_id BIGINT,
    alternate_names VARCHAR(255),
    description TEXT,
    county VARCHAR(100),
    nearest_settlement VARCHAR(100),
    surface_area_ha NUMERIC(8, 2),
    max_depth_m NUMERIC(5, 2),
    avg_depth_m NUMERIC(5, 2),
    price_per_day NUMERIC(10, 2),
    fish_types TEXT,
    contact_phone VARCHAR(50),
    rules TEXT,
    location GEOGRAPHY(Point, 4326) NOT NULL,
    boundary GEOGRAPHY(Geometry, 4326),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 4. Amenities dictionary table
CREATE TABLE amenities (
    amenity_id SERIAL PRIMARY KEY,
    name VARCHAR(50) UNIQUE NOT NULL,
    icon_name VARCHAR(50)
);

-- 5. Lake <-> Amenity join table
CREATE TABLE lake_amenities (
    lake_id BIGINT REFERENCES lakes(lake_id) ON DELETE CASCADE,
    amenity_id INT REFERENCES amenities(amenity_id) ON DELETE CASCADE,
    PRIMARY KEY (lake_id, amenity_id)
);

-- 6. Reviews table
CREATE TABLE reviews (
    review_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    rating SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT unique_user_lake_review UNIQUE (user_id, lake_id)
);

-- 7. Photos table
CREATE TABLE photos (
    photo_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT REFERENCES users(user_id) ON DELETE SET NULL,
    photo_url VARCHAR(500) NOT NULL,
    caption VARCHAR(255),
    is_approved BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 8. Favorites table
CREATE TABLE favorites (
    user_id BIGINT REFERENCES users(user_id) ON DELETE CASCADE,
    lake_id BIGINT REFERENCES lakes(lake_id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, lake_id)
);

-- 9. Water quality / condition reports table
CREATE TABLE water_reports (
    report_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT REFERENCES users(user_id) ON DELETE SET NULL,
    water_temperature_c NUMERIC(4, 1),
    water_quality_status VARCHAR(50) CHECK (
        water_quality_status IN (
            'Kiváló',
            'Jó',
            'Elfogadható',
            'Algás',
            'Fürdésre nem javasolt'
        )
    ),
    notes TEXT,
    reported_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 10. Password reset verification codes (6-digit OTP, hashed)
CREATE TABLE password_reset_codes (
    reset_id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    code_hash VARCHAR(255) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts SMALLINT NOT NULL DEFAULT 0,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- ============================================================================
-- INDEXES (SPATIAL AND SEARCH OPTIMIZATION)
-- ============================================================================
CREATE INDEX idx_lakes_location ON lakes USING GIST (location);
CREATE INDEX idx_lakes_normalized_name_id
    ON lakes (lower(btrim(name)), lake_id DESC);
CREATE UNIQUE INDEX idx_lakes_osm_identity
    ON lakes (osm_type, osm_id)
    WHERE osm_type IS NOT NULL AND osm_id IS NOT NULL;
CREATE INDEX idx_lakes_boundary ON lakes USING GIST (boundary);
CREATE INDEX idx_reviews_lake_id ON reviews(lake_id);
CREATE INDEX idx_reviews_user_id ON reviews(user_id);
CREATE INDEX idx_photos_lake_id ON photos(lake_id);
CREATE INDEX idx_water_reports_lake_id ON water_reports(lake_id);
CREATE INDEX idx_password_reset_codes_user_active
    ON password_reset_codes (user_id, created_at DESC)
    WHERE used_at IS NULL;
