# LakeScout Backend (FastAPI + PostgreSQL/PostGIS)

A `fishing_lake_backend` mappa tartalmazza a **LakeScout** rendszer szerveroldali REST API-ját, a PostgreSQL/PostGIS adatbázis-sémát kezelő SQL szkripteket, valamint az OpenStreetMap vízfelület-importáló szkriptet.

---

## Mappaszerkezet

```text
fishing_lake_backend/
├── app/
│   ├── main.py                             # FastAPI alkalmazás, CORS és REST végpontok
│   ├── core/
│   │   └── config.py                       # .env beolvasása és adatbázis konfiguráció
│   ├── db/
│   │   └── database.py                     # psycopg2 kapcsolat (RealDictCursor)
│   ├── schemas/
│   │   ├── lake.py                         # LakeBase, LakeCreate, LakeUpdate modellek
│   │   └── user.py                         # UserRegister, UserLogin modellek
│   └── scrapers/
│       └── openstreetmap_scraper.py        # Romániai OSM vízfelületek letöltése és upsertje
├── scripts/
│   ├── init_database.sql                   # Teljes adatbázis-séma és indexek létrehozása
│   ├── reset_database.sql                  # public séma törlése és PostGIS újralétrehozása
│   ├── migrate_lake_osm_identity.sql       # osm_type / osm_id mezők és unique index migrációja
│   ├── migrate_lake_query_indexes.sql      # Név-alapú keresési/deduplikációs index migrációja
│   └── clear_lakes.sql                     # lakes tábla ürítése és szekvencia nullázása
└── tests/                                  # Tesztek helye
```

---

## Előfeltételek

- **Python 3.10+** (ajánlott virtuális környezet: `venv`)
- **PostgreSQL** telepítve a **PostGIS** bővítménnyel együtt
- Szükséges Python csomagok:
  - `fastapi`
  - `uvicorn`
  - `psycopg2` (vagy `psycopg2-binary`)
  - `python-dotenv`
  - `requests`

Telepítés virtuális környezetbe:

```powershell
cd fishing_lake_backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install fastapi uvicorn psycopg2-binary python-dotenv requests
```

---

## Környezeti változók (`.env`)

Hozz létre egy `.env` fájlt a `fishing_lake_backend/` mappában (a `.env` szerepel a `.gitignore`-ban, így nem kerül Gitbe):

```env
DB_NAME=lake_db
DB_USER=postgres
DB_PASSWORD=sajat_jelszo
DB_HOST=localhost
DB_PORT=5432
```

A beállításokat az `app/core/config.py` tölti be a `python-dotenv` segítségével.

---

## Adatbázis inicializálása

1. Hozd létre az adatbázist PostgreSQL-ben (példa Windows `psql` parancsra):
   ```powershell
   psql -U postgres -d postgres -c "CREATE DATABASE lake_db;"
   ```

2. Futtasd le a séma létrehozó szkriptet:
   ```powershell
   psql -U postgres -d lake_db -f scripts/init_database.sql
   ```

### Adatbázis táblák áttekintése

Az `init_database.sql` engedélyezi a `postgis` bővítményt, és az alábbi táblákat hozza létre:
- `users` – felhasználói fiókok és szerepkörök (`user`, `admin`, `moderator`, `owner`)
- `lakes` – horgásztavak és vízfelületek (`GEOGRAPHY(Point, 4326)` pozícióval, opcionális poligon határral, OSM azonosítóval és tulajdonos referenciával)
- `szolgaltatasok`, `szolgaltatas_kapcsolat` – tavi szolgáltatások és kapcsolótábla
- `ertekelesek` – felhasználói értékelések (1–5 csillag, egy felhasználó/tó korláttal)
- `kepek` – tavakhoz feltöltött fotók
- `kedvencek` – mentett kedvenc tavak
- `viz_adatok` – vízminőségi és vízhőmérsékleti jelentések

**Fontosabb indexek:**
- `idx_lakes_location` (`GIST`) – gyors térképi *bounding box* (`ST_Intersects`) és közelségi (`ST_DWithin`) lekérdezésekhez
- `idx_lakes_normalized_name_id` – név alapú kereséshez és duplikációszűréshez
- `idx_lakes_osm_identity` (`UNIQUE` részleges index) – ismételt OpenStreetMap importnál a duplikátumok elkerüléséhez

### Migrációs és karbantartó szkriptek

- **Régi adatbázis frissítése:** `scripts/migrate_lake_osm_identity.sql`, `scripts/migrate_lake_query_indexes.sql`
- **Csak a tavak törlése:** `scripts/clear_lakes.sql`
- **Teljes séma újrahúzása (figyelem: minden adatot töröl!):** `scripts/reset_database.sql`

---

## OpenStreetMap adatimport (Scraper)

Az `app/scrapers/openstreetmap_scraper.py` lekéri Románia közigazgatási határán belül a nevesített vízfelületeket:
- `natural=water`
- `landuse=reservoir`
- `leisure=fishing`
- `waterway=river|stream` (folyók/patakok esetén a vonalgeometria menti felezőpontot számolja ki)

Több publikus Overpass szerverrel próbálkozik fallback jelleggel, majd idempotens módon frissíti vagy beszúrja a rekordokat a `lakes` táblába.

Futtatás a `fishing_lake_backend/` mappából:

```powershell
python -m app.scrapers.openstreetmap_scraper
```

---

## Szerver indítása

Futtatás a `fishing_lake_backend/` mappából:

```powershell
python -m uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

- **Állapot ellenőrzés:** `http://127.0.0.1:8000/`
- **Interaktív Swagger API dokumentáció:** `http://127.0.0.1:8000/docs`

> A `--host 0.0.0.0` azért szükséges, hogy az Android emulátor (`10.0.2.2`) és a helyi hálózaton lévő fizikai telefon is el tudja érni a szervert.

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
| `GET` | `/api/lakes/{lake_id}` | Path: `lake_id` | Egy adott tó részletes adatai (tulajdonos adataival együtt). |
| `POST` | `/api/lakes` | JSON (`LakeCreate`) | Új horgásztó létrehozása (`201 Created`). |
| `PUT` | `/api/lakes/{lake_id}` | Path: `lake_id`, JSON (`LakeUpdate`) | Meglévő tó adatainak részleges frissítése. |
| `DELETE` | `/api/lakes/{lake_id}` | Path: `lake_id` | Horgásztó törlése. |

### Felhasználók
| Metódus | Útvonal | Törzs | Leírás |
| --- | --- | --- | --- |
| `POST` | `/api/users/register` | JSON (`UserRegister`: `username`, `email`, `password`, opcionális `role`) | Új felhasználó regisztrálása (`201 Created`). |
| `POST` | `/api/users/login` | JSON (`UserLogin`: `email`, `password`) | Bejelentkezés e-mail cím és jelszó alapján. |
