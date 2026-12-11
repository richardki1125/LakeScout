# LakeScout Backend (FastAPI + PostgreSQL/PostGIS)

A `fishing_lake_backend` mappa tartalmazza a **LakeScout** rendszer szerveroldali REST API-ját, a PostgreSQL/PostGIS adatbázis-sémát kezelő SQL szkripteket, az OpenStreetMap vízfelület-importáló szkriptet és az automatizált teszteket.

---

## Mappaszerkezet

```text
fishing_lake_backend/
├── requirements.txt                        # Futtatási függőségek
├── requirements-dev.txt                    # Fejlesztői és teszt függőségek
├── .env.example                            # Környezeti változók sablonja
├── app/
│   ├── main.py                             # FastAPI alkalmazás, CORS, lifespan és routerek regisztrálása
│   ├── core/
│   │   └── config.py                       # .env beolvasása és adatbázis/pool konfiguráció
│   ├── db/
│   │   └── database.py                     # psycopg2 ThreadedConnectionPool + context manager
│   ├── routers/
│   │   ├── lakes.py                        # /api/lakes* végpontok és validáció
│   │   └── users.py                        # /api/users/* végpontok
│   ├── repositories/
│   │   ├── lake_repository.py              # Tavakhoz kapcsolódó SQL lekérdezések
│   │   └── user_repository.py              # Felhasználókhoz kapcsolódó SQL lekérdezések
│   ├── schemas/
│   │   ├── lake.py                         # LakeBase, LakeCreate, LakeUpdate modellek
│   │   └── user.py                         # UserRegister, UserLogin modellek
│   └── scrapers/
│       └── openstreetmap_scraper.py        # Romániai OSM vízfelületek letöltése és upsertje
├── scripts/
│   ├── init_database.sql                   # Teljes adatbázis-séma és indexek létrehozása
│   ├── reset_database.sql                  # public séma törlése és PostGIS újralétrehozása
│   ├── migrate_english_table_names.sql     # Régi magyar táblanevek átnevezése angolra
│   ├── migrate_lake_osm_identity.sql       # osm_type / osm_id mezők és unique index migrációja
│   ├── migrate_lake_query_indexes.sql      # Név-alapú keresési/deduplikációs index migrációja
│   └── clear_lakes.sql                     # lakes tábla ürítése és szekvencia nullázása
└── tests/
    ├── test_api.py                         # REST API végpont- és validációs tesztek
    └── test_scraper.py                     # OpenStreetMap parser és midpoint tesztek
```

---

## Előfeltételek és telepítés

- **Python 3.10+** (ajánlott virtuális környezet: `.venv`)
- **PostgreSQL** telepítve a **PostGIS** bővítménnyel együtt

```powershell
cd fishing_lake_backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
```

---

## Környezeti változók (`.env`)

Másold le a `.env.example` fájlt `.env` néven, és töltsd ki a saját adatbázis-eléréseddel (a `.env` a `.gitignore`-ban szerepel):

```powershell
Copy-Item .env.example .env
```

```env
DB_NAME=lake_db
DB_USER=postgres
DB_PASSWORD=sajat_jelszo
DB_HOST=localhost
DB_PORT=5432
```

A `DB_PASSWORD` értékének megadása kötelező; hiányában a backend egyértelmű hibát jelez adatbázis-kapcsolódáskor. Opcionálisan megadható a `DB_POOL_MIN_CONN` (alapértelmezett: `1`) és a `DB_POOL_MAX_CONN` (alapértelmezett: `10`).

---

## Adatbázis inicializálása

1. Hozd létre az adatbázist PostgreSQL-ben:
   ```powershell
   psql -U postgres -d postgres -c "CREATE DATABASE lake_db;"
   ```

2. Futtasd le a séma létrehozó szkriptet:
   ```powershell
   psql -U postgres -d lake_db -f scripts/init_database.sql
   ```

### Adatbázis táblák áttekintése

Az `init_database.sql` engedélyezi a `postgis` bővítményt, és az alábbi egységes angol elnevezésű táblákat hozza létre:
- `users` – felhasználói fiókok és szerepkörök (`user`, `admin`, `moderator`, `owner`)
- `lakes` – horgásztavak és vízfelületek (`GEOGRAPHY(Point, 4326)` pozícióval, opcionális poligon határral, OSM azonosítóval és tulajdonos referenciával)
- `amenities`, `lake_amenities` – tavi szolgáltatások szótár- és kapcsolótáblája
- `reviews` – felhasználói értékelések (1–5 csillag, felhasználó/tó egyediséggel)
- `photos` – tavakhoz feltöltött fotók
- `favorites` – mentett kedvenc tavak
- `water_reports` – vízminőségi és vízhőmérsékleti jelentések

**Fontosabb indexek:**
- `idx_lakes_location` (`GIST`) – gyors térképi *bounding box* (`ST_Intersects`) és közelségi (`ST_DWithin`) lekérdezésekhez
- `idx_lakes_normalized_name_id` – név alapú kereséshez és duplikációszűréshez
- `idx_lakes_osm_identity` (`UNIQUE` részleges index) – ismételt OpenStreetMap importnál a duplikátumok elkerüléséhez

### Migrációs és karbantartó szkriptek

- **Régi magyar táblanevek migrációja angolra:** `scripts/migrate_english_table_names.sql`
- **OSM azonosító és keresési index migrációk:** `scripts/migrate_lake_osm_identity.sql`, `scripts/migrate_lake_query_indexes.sql`
- **Csak a tavak törlése:** `scripts/clear_lakes.sql`
- **Teljes séma újrahúzása (minden adatot töröl!):** `scripts/reset_database.sql`

---

## OpenStreetMap adatimport (Scraper)

Az `app/scrapers/openstreetmap_scraper.py` lekéri Románia közigazgatási határán belül a nevesített vízfelületeket (`natural=water`, `landuse=reservoir`, `leisure=fishing`, `waterway=river|stream`), több publikus Overpass szerverrel fallback jelleggel, majd idempotens módon frissíti vagy beszúrja őket a `lakes` táblába.

```powershell
python -m app.scrapers.openstreetmap_scraper
```

---

## Szerver indítása és tesztek

### Szerver indítása
```powershell
python -m uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

- **Állapot ellenőrzés:** `http://127.0.0.1:8000/`
- **Interaktív Swagger API dokumentáció:** `http://127.0.0.1:8000/docs`

### Automatizált tesztek futtatása
```powershell
python -m unittest discover -s tests -v
```
*(Ha a `requirements-dev.txt` is telepítve van, `pytest` paranccsal is futtatható.)*

---

## REST API végpontok

### Rendszer
| Metódus | Útvonal | Leírás |
| --- | --- | --- |
| `GET` | `/` | Szerver állapot (`status: "online"`) és dokumentáció link |

### Horgásztavak és vízfelületek
| Metódus | Útvonal | Paraméterek / Törzs | Leírás |
| --- | --- | --- | --- |
| `GET` | `/api/lakes` | Opcionális: `min_lat`, `min_lon`, `max_lat`, `max_lon` | Tavak lekérése; megadott térképi keret esetén csak a látható területet adja vissza (antimeridián támogatással és 1 km-en belüli azonos nevű rekordok deduplikálásával). |
| `GET` | `/api/lakes/search` | Kötelező: `q` (2–100 karakter) | Név alapú keresés (pontos egyezés és prefix előnyben), legfeljebb 20 találat. |
| `GET` | `/api/lakes/{lake_id}` | Path: `lake_id` | Egy adott tó részletes adatai (tulajdonos felhasználónevével, privát e-mail cím kiadása nélkül). |
| `POST` | `/api/lakes` | JSON (`LakeCreate`) | Új horgásztó létrehozása (`201 Created`). |
| `PUT` | `/api/lakes/{lake_id}` | Path: `lake_id`, JSON (`LakeUpdate`) | Meglévő tó adatainak részleges frissítése. |
| `DELETE` | `/api/lakes/{lake_id}` | Path: `lake_id` | Horgásztó törlése. |

### Felhasználók
| Metódus | Útvonal | Törzs | Leírás |
| --- | --- | --- | --- |
| `POST` | `/api/users/register` | JSON (`UserRegister`: `username`, `email`, `password`, opcionális `role`) | Új felhasználó regisztrálása (`201 Created`). |
| `POST` | `/api/users/login` | JSON (`UserLogin`: `email`, `password`) | Bejelentkezés e-mail cím és jelszó alapján. |
