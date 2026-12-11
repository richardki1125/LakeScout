-- ============================================================================
-- HORGÁSZTÓ ADATBÁZIS SÉMA (JAVÍTOTT VÁLTOZAT)
-- ============================================================================

-- 1. PostGIS Bővítmény engedélyezése
CREATE EXTENSION IF NOT EXISTS postgis;

-- 2. Felhasználók tábla
CREATE TABLE users (
    user_id BIGSERIAL PRIMARY KEY,
    username VARCHAR(50) UNIQUE NOT NULL,
    email VARCHAR(255) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) DEFAULT 'user' CHECK (role IN ('user', 'admin', 'moderator', 'owner')),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 3. Tavak tábla (Már tartalmazza a tulajdonost és az extra mezőket is)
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
    boundary GEOGRAPHY(Polygon, 4326),
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 4. Szolgáltatások szótár tábla
CREATE TABLE szolgaltatasok (
    amenity_id SERIAL PRIMARY KEY,
    name VARCHAR(50) UNIQUE NOT NULL,
    icon_name VARCHAR(50)
);

-- 5. Szolgáltatások kapcsolótábla (Tó <-> Szolgáltatás)
CREATE TABLE szolgaltatas_kapcsolat (
    lake_id BIGINT REFERENCES lakes(lake_id) ON DELETE CASCADE,
    amenity_id INT REFERENCES szolgaltatasok(amenity_id) ON DELETE CASCADE,
    PRIMARY KEY (lake_id, amenity_id)
);

-- 6. Értékelések tábla
CREATE TABLE ertekelesek (
    review_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    rating SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT unique_user_lake_review UNIQUE (user_id, lake_id)
);

-- 7. Képek tábla
CREATE TABLE kepek (
    photo_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT REFERENCES users(user_id) ON DELETE SET NULL,
    photo_url VARCHAR(500) NOT NULL,
    caption VARCHAR(255),
    is_approved BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- 8. Kedvencek tábla
CREATE TABLE kedvencek (
    user_id BIGINT REFERENCES users(user_id) ON DELETE CASCADE,
    lake_id BIGINT REFERENCES lakes(lake_id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, lake_id)
);

-- 9. Víz adatok / Jelentések tábla
CREATE TABLE viz_adatok (
    report_id BIGSERIAL PRIMARY KEY,
    lake_id BIGINT NOT NULL REFERENCES lakes(lake_id) ON DELETE CASCADE,
    user_id BIGINT REFERENCES users(user_id) ON DELETE SET NULL,
    water_temperature_c NUMERIC(4, 1),
    water_quality_status VARCHAR(50) CHECK (water_quality_status IN ('Kiváló', 'Jó', 'Elfogadható', 'Algás', 'Fürdésre nem javasolt')),
    notes TEXT,
    reported_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP
);

-- ============================================================================
-- INDEXEK (TÉRBELEK ÉS KERESÉSI OPTIMALIZÁLÁS)
-- ============================================================================
CREATE INDEX idx_lakes_location ON lakes USING GIST (location);
CREATE INDEX idx_lakes_normalized_name_id
    ON lakes (lower(btrim(name)), lake_id DESC);
CREATE UNIQUE INDEX idx_lakes_osm_identity
    ON lakes (osm_type, osm_id)
    WHERE osm_type IS NOT NULL AND osm_id IS NOT NULL;
CREATE INDEX idx_lakes_boundary ON lakes USING GIST (boundary);
CREATE INDEX idx_ertekelesek_lake_id ON ertekelesek(lake_id);
CREATE INDEX idx_ertekelesek_user_id ON ertekelesek(user_id);
CREATE INDEX idx_kepek_lake_id ON kepek(lake_id);
CREATE INDEX idx_viz_adatok_lake_id ON viz_adatok(lake_id);

--igy kell lefuttatni vs codeban:& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -d lake_db -f fishing_lake_backend/scripts/init_database.sql