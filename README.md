# LakeScout – Horgásztó és Vízfelület Kereső Rendszer (Államvizsga Projekt)

A **LakeScout** egy kliens–szerver felépítésű, térinformatikai (GIS) alapú alkalmazásrendszer, amely romániai horgásztavak, víztározók, folyók és egyéb vízfelületek térképes felfedezését, keresését és kezelését támogatja.

A projekt egyetlen Git repository-ban (**monorepo**), de két tisztán elkülönített alprojektben tartalmazza a **REST API backendet** és a natív **Android kliensalkalmazást**.

---

## Miről szól a projekt?

A horgászok számára gyakran nehézkes egy helyen megtalálni a környékbeli tavakat, víztározókat és folyószakaszokat, valamint azok alapadatait és pontos elhelyezkedését. A **LakeScout** erre nyújt megoldást:

- **Automatikus térképi adatgyűjtés:** Az OpenStreetMap (Overpass API) segítségével összegyűjti Románia nevesített vízfelületeit (tavak, tározók, horgászhelyek, folyók, patakok), és térbeli adatbázisban tárolja őket.
- **Gyors térképes megjelenítés:** Az Android alkalmazás csak a képernyőn aktuálisan látható térképrészletben (*bounding box*) lévő pontokat kéri le a szervertől, térbeli indexekre támaszkodva.
- **Keresés és navigáció:** A felhasználó név alapján kereshet tavakra és folyókra, majd egy érintéssel rájuk közelíthet a térképen.
- **Felhasználói fiókok és vendég mód:** Bejelentkezés, regisztráció, titkosított helyi session- és adatkezelés, illetve azonnali vendég hozzáférés a térképhez.
- **Bővíthető adatmodell:** A PostgreSQL/PostGIS séma egységes angol táblanevekkel tartalmaz előkészített táblákat szolgáltatásokhoz (`amenities`), értékelésekhez (`reviews`), fotókhoz (`photos`), kedvencekhez (`favorites`) és vízminőségi jelentésekhez (`water_reports`).

---

## Rendszerarchitektúra és projektfelépítés

Az Android alkalmazás **nem csatlakozik közvetlenül** az adatbázishoz; minden adatlekérdezés és hitelesítés a FastAPI backend HTTP/JSON végpontjain keresztül történik.

```text
[ Android kliens (Kotlin + MVVM + osmdroid + Retrofit) ]
                     │
               HTTP / JSON (REST API)
                     ▼
[ FastAPI Backend (Routers → Repositories → Pool) ] ◄── [ OSM Overpass Scraper ]
                     │
                 psycopg2 / SQL
                     ▼
[ PostgreSQL + PostGIS (Térinformatikai adatbázis) ]
```

### Mappastruktúra

```text
Allamvizsga/
├── README.md                        # Fő projektbemutató és áttekintés (ez a fájl)
├── .gitignore                       # Közös Git kizárási szabályok (Python + Android + IDE)
├── fishing_lake_backend/            # Python FastAPI backend, PostGIS szkriptek, OSM scraper
│   ├── README.md                    # Backend telepítési, adatbázis- és API-dokumentáció
│   ├── requirements.txt             # Futtatási Python függőségek
│   ├── requirements-dev.txt         # Fejlesztői / teszt függőségek
│   ├── .env.example                 # Környezeti változó sablon
│   ├── app/
│   │   ├── main.py                  # FastAPI alkalmazás belépési pont, CORS, lifespan
│   │   ├── core/config.py           # Környezeti változók (.env) betöltése
│   │   ├── db/database.py           # PostgreSQL ThreadedConnectionPool kezelés
│   │   ├── routers/                 # HTTP végpontok (lakes.py, users.py)
│   │   ├── repositories/            # Adatbázis lekérdezések (lake_repository.py, user_repository.py)
│   │   ├── schemas/                 # Pydantic kérés/adatmodellek (lake.py, user.py)
│   │   └── scrapers/                # OpenStreetMap (Overpass) adatimportáló
│   ├── scripts/                     # Adatbázis inicializáló, migrációs és reset SQL szkriptek
│   └── tests/                       # Automatizált API és scraper tesztek
└── fishing_lake_android/            # Natív Android mobilalkalmazás (Kotlin + Gradle)
    ├── README.md                    # Részletes Android technikai és használati dokumentáció
    ├── store-assets/                # Alkalmazás ikon / áruház grafikai elemek
    ├── app/
    │   ├── build.gradle.kts         # Modul build beállítások és BACKEND_BASE_URL konfiguráció
    │   └── src/main/
    │       ├── AndroidManifest.xml  # Jogosultságok és Activity regisztrációk
    │       ├── java/com/lakescout/app/  # Single-Activity + SplashActivity, network/, ui/, utils/
    │       └── res/                 # XML layoutok, strings.xml, ikonok, erőforrások
    └── gradle/                      # Gradle Wrapper és verziókatalógus
```

---

## Használt technológiák

| Réteg | Technológiák |
| --- | --- |
| **Backend API** | Python 3, FastAPI, Uvicorn, Pydantic, `psycopg2` (`ThreadedConnectionPool`), `python-dotenv` |
| **Adatbázis** | PostgreSQL + **PostGIS** (`GEOGRAPHY(Point, 4326)`, GIST térbeli indexek) |
| **Adatgyűjtés** | OpenStreetMap Overpass API, `requests` |
| **Android kliens** | Kotlin, Android SDK 24–34, Gradle (Kotlin DSL), MVVM (`ViewModel` + `StateFlow`), Retrofit 2 + Gson, Coroutines |
| **Térkép & Biztonság** | `osmdroid` (OpenStreetMap csempék), AndroidX Security Crypto (`EncryptedSharedPreferences`) |

---

## Gyors indítás

1. **Adatbázis előkészítése és backend indítása:**
   ```powershell
   cd fishing_lake_backend
   Copy-Item .env.example .env   # majd írd be a saját DB_PASSWORD értéket
   pip install -r requirements.txt
   python -m uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
   ```
   A részletes adatbázis-, scraper-, teszt- és API-leírást lásd itt: **[fishing_lake_backend/README.md](fishing_lake_backend/README.md)**.

2. **Adatok feltöltése OpenStreetMapből (első indításkor / frissítéshez):**
   ```powershell
   cd fishing_lake_backend
   python -m app.scrapers.openstreetmap_scraper
   ```

3. **Android alkalmazás fordítása és futtatása:**
   Nyisd meg a `fishing_lake_android/` mappát Android Studióban, vagy fordítsd parancssorból (alapértelmezett cím emulátorhoz: `http://10.0.2.2:8000/`):
   ```powershell
   cd fishing_lake_android
   .\gradlew.bat assembleDebug
   ```
   A részletes Android dokumentációt, térkép-viselkedést és hálózati beállításokat lásd itt: **[fishing_lake_android/README.md](fishing_lake_android/README.md)**.

---

## Részletes alprojekt dokumentációk

- **Backend & Adatbázis:** [fishing_lake_backend/README.md](fishing_lake_backend/README.md)
- **Android Alkalmazás:** [fishing_lake_android/README.md](fishing_lake_android/README.md)
