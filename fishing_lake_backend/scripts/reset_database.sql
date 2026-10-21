-- ============================================================================
-- ADATBÁZIS CSERAPE ÉS MINTA TÖRLÉSE (TÁBLANEVEK FÜGGETLENÜL)
-- ============================================================================

-- 1. A teljes 'public' séma törlése az összes létező táblával együtt
DROP SCHEMA public CASCADE;

-- 2. A 'public' séma újralétrehozása (teljesen tiszta adatbázis)
CREATE SCHEMA public;

-- 3. Hozzáférési jogok visszaállítása
GRANT ALL ON SCHEMA public TO postgres;
GRANT ALL ON SCHEMA public TO public;

-- 4. PostGIS bővítmény újratelepítése
CREATE EXTENSION IF NOT EXISTS postgis;

--igy kell futtatni vs codeban: & "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -d postgres -f fishing_lake_backend/scripts/reset_database.sql
--igy kell egy uj adatbazist letrehozni & "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -d postgres -c "CREATE DATABASE lake_db;"