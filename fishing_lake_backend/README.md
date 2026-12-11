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

## OpenStreetMap adatimport és Wikipedia/Wikimedia gazdagítás

### 1. OpenStreetMap adatimport és pontos PostGIS koordináta-számítás (Scraper)
Az `app/scrapers/openstreetmap_scraper.py` letölti Románia hivatalos Geofabrik OpenStreetMap vízfelület- és vízfolyás-rétegeit (vagy `--source overpass` esetén az Overpass API-ról):
- A tavak és víztározók pontos poligonjait a `lakes.boundary` (`GEOGRAPHY(Geometry, 4326)`) oszlopban tárolja.
- A térképi pin koordinátáját PostGIS **`ST_MaximumInscribedCircle`** (*Pole of Inaccessibility*, `ST_PointOnSurface` fallbackkel) segítségével számolja ki, így még az L-alakú / ívelt tavaknál (pl. Gyilkos-tó / Lacul Roșu, Vidraru, Zetea) is garantáltan a kék vízfelület belsejébe kerül a pin.
- A tavak belsején átvezetett virtuális patak-/folyószakaszokat (`waterway=stream|river`, pl. `Pârâul Roșu` a `Lacul Roșu` közepén) automatikusan kiszűri, és idempotensen megőrzi a meglévő leírásokat, fotókat és tulajdonosi adatokat.

```powershell
python -m app.scrapers.openstreetmap_scraper
```

### 2. Leírások és fotók gyűjtése (Wikipedia + Wikimedia Commons API)
Az `app/scrapers/wikipedia_enricher.py` teljesen legálisan, nyílt (Creative Commons) forrásból gazdagítja az adatbázist:
- Egyedi vízfelület-nevek szerint csoportosít, megkeresi a román/magyar Wikipedia szócikket (geosearch + vízfelszín-szűrés + `langlinks` segítségével a magyar leírást preferálva), és elmenti a rövid összefoglalót a `lakes.description` oszlopba, a fotó URL-t pedig a `photos` táblába (a kézi/tulajdonosi módosításokat nem írja felül).

```powershell
# Top 100 kiemelt tó és folyó gazdagítása:
python -m app.scrapers.wikipedia_enricher --limit 100

# Konkrét tavak/folyók gazdagítása:
python -m app.scrapers.wikipedia_enricher --names "Sfânta Ana" "Roșu" "Bicaz" "Zetea" "Olt"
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
| Metódus | Útvonal | Jogosultság | Leírás |
| --- | --- | --- | --- |
| `GET` | `/api/lakes` | Nyilvános | Tavak lekérése opcionális `min_lat`, `min_lon`, `max_lat`, `max_lon` bounding box paraméterekkel. |
| `GET` | `/api/lakes/map` | Nyilvános | Zoom-adaptív térképi lekérdezés szerveroldali PostGIS rácsklaszterezéssel (`cluster` és `lake` elemek + `total_count`). |
| `GET` | `/api/lakes/search` | Nyilvános | Név alapú keresés (`q`, 2–100 karakter), legfeljebb 20 találat. |
| `GET` | `/api/lakes/mine` | `owner`, `admin` | A bejelentkezett felhasználó saját tulajdonú tavainak listája. |
| `GET` | `/api/lakes/{lake_id}` | Nyilvános | Egy adott tó részletes adatai (privát e-mail cím kiadása nélkül). |
| `POST` | `/api/lakes` | `owner`, `admin` | Új horgásztó létrehozása (`owner` esetén automatikusan a saját `user_id` lesz a tulajdonos). |
| `PUT` | `/api/lakes/{lake_id}` | `owner` (saját), `admin` (bármelyik) | Meglévő tó adatainak részleges frissítése. |
| `DELETE` | `/api/lakes/{lake_id}` | `owner` (saját), `admin` (bármelyik) | Horgásztó törlése. |

### Felhasználók és Hitelesítés (JWT + PBKDF2 + Gmail SMTP)
| Metódus | Útvonal | Jogosultság | Leírás |
| --- | --- | --- | --- |
| `POST` | `/api/users/register` | Nyilvános | Regisztráció (`user` vagy `owner` szerepkörrel, min. 8 karakteres jelszó, e-mail formátum ellenőrzés), PBKDF2 jelszó-hasheléssel és JWT tokennel. |
| `POST` | `/api/users/login` | Nyilvános | Bejelentkezés e-mail + jelszó alapján, `Authorization: Bearer <token>` JWT kiadásával. |
| `POST` | `/api/users/forgot-password` | Nyilvános | 6 jegyű visszaállító kód küldése e-mailben (Gmail SMTP; `.env` hiányában fejlesztői konzol-fallback). |
| `POST` | `/api/users/reset-password` | Nyilvános | Új jelszó beállítása a 6 jegyű kód ellenőrzésével (15 perc lejárat, max. 5 próbálkozás). |
| `GET` | `/api/users/me` | Bejelentkezett | Aktuális felhasználó profilja, szerepköre és jogosultságlistája. |

### Adminisztráció
| Metódus | Útvonal | Jogosultság | Leírás |
| --- | --- | --- | --- |
| `GET` | `/api/admin/users` | `admin` | Összes felhasználó listázása szerepkörrel, státusszal és saját tavak számával. |
| `PATCH` | `/api/admin/users/{user_id}` | `admin` | Felhasználó szerepkörének (`user` / `owner` / `admin`) vagy `is_active` státuszának módosítása. |
