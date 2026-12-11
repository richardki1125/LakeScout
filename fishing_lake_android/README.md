# LakeScout Android

A `fishing_lake_android` mappa tartalmazza a **LakeScout** natív Android mobilalkalmazást (Kotlin nyelven). Az alkalmazás a FastAPI backend REST API-ján keresztül tölti be a vízfelületeket és kezeli a felhasználói belépést/regisztrációt — közvetlenül nem csatlakozik a PostgreSQL adatbázishoz.

---

## Technikai specifikációk

- **Nyelv:** Kotlin (Java 11 target)
- **Android SDK:** `minSdk = 24` (Android 7.0), `targetSdk = 34`, `compileSdk = 34`
- **Build rendszer:** Gradle 9.3.1 (Kotlin DSL), Android Gradle Plugin 9.1.1, Version Catalog (`gradle/libs.versions.toml`)
- **Hálózati réteg:** Retrofit `2.9.0` + Gson Converter + Kotlin Coroutines (`lifecycleScope`)
- **Térkép:** `osmdroid-android` `6.1.18` (OpenStreetMap raszter csempék)
- **Biztonságos helyi tárolás:** `androidx.security:security-crypto` `1.1.0` (`EncryptedSharedPreferences`, AES-256)
- **UI komponensek:** AndroidX AppCompat, Material Components, ConstraintLayout

---

## Forráskód felépítése

A Kotlin osztályok a `app/src/main/java/com/example/fishing_lake_android/` mappában találhatók:

| Fájl / Osztály | Szerep |
| --- | --- |
| `LoginActivity.kt` | Induló képernyő (`LAUNCHER`). E-mail + jelszó alapú belépés, opcionális titkosított adatmegőrzés, vendég mód, átirányítás a regisztrációra. |
| `RegistrationActivity.kt` (`RegisterActivity`) | Regisztrációs képernyő név, e-mail és jelszó megadásával; sikeres regisztráció után a főképernyőre lép. |
| `MainActivity.kt` | Fő térképes képernyő: helymeghatározási engedélykérés, térkép események kezelése, élő keresőmező, állapotmentés képernyőforgatáskor. |
| `MapManager.kt` | Az `osmdroid` `MapView` beállítása, tile cache konfiguráció, GPS overlay (`MyLocationNewOverlay`), kamera mozgatás és marker diffing. |
| `LakeRepository.kt` | Adatelérési réteg, amely a `RetrofitClient` segítségével hívja a tó-lekérdező és kereső végpontokat. |
| `ApiService.kt` | Retrofit interfész (`/api/lakes`, `/api/lakes/search`, `/api/users/register`, `/api/users/login`), request/response DTO-k és hibaüzenet-feldolgozó extension (`Response.errorMessage`). |
| `RetrofitClient.kt` | Singleton Retrofit példány a build-időben injektált `BuildConfig.BACKEND_BASE_URL` címmel. |
| `Lake.kt` | A térképen megjelenített és a keresőlistában szereplő vízfelület adatmodellje (`lake_id`, `name`, `lat`, `lon`). |

### Layoutok (`app/src/main/res/layout/`)
- `activity_login.xml` – Bejelentkezési képernyő
- `activity_register.xml` – Regisztrációs képernyő
- `activity_main.xml` – Teljes képernyős `MapView`, lebegő `MaterialCardView` keresővel (`AutoCompleteTextView`) és kötelező OSM attribúcióval

---

## Funkcionális és működési részletek

### 1. Felhasználói belépés és mentett adatok
- A `LoginActivity` indításkor betölti a korábban elmentett adatokat, ha a *"Bejelentkezési adatok megőrzése"* opció be volt kapcsolva.
- A mentett adatok tárolása **AndroidX Security Crypto** segítségével titkosítottan történik (`AES256_SIV` kulcs- és `AES256_GCM` értéktitkosítás). A jelölőnégyzet kikapcsolásakor a tárolt adatok azonnal törlődnek.
- A *"Folytatás vendégként"* gombbal bejelentkezés nélkül is megnyitható a térkép.

### 2. Térkép és dinamikus adatbetöltés
- **GPS és indulás:** Engedély megadása után az első sikeres GPS pozícióra (`runOnFirstFix`) a térkép automatikusan ráközelít **16-os zoom szintre**, és elindítja a tavak betöltését.
- **Zoom-küszöb:** A **12-es zoom szint alatt** a markerek rejtve maradnak a túlzsúfoltság és a felesleges terhelés elkerülése érdekében.
- **Viewport (*bounding box*) lekérdezés:** Görgetés (`onScroll`) és nagyítás (`onZoom`) közben **250 ms debounce** után kéri le az alkalmazás az aktuálisan látható koordinátakeretben lévő tavakat (`GET /api/lakes?min_lat=...&min_lon=...&max_lat=...&max_lon=...`).
- **Optimalizált marker-kezelés:** A `MapManager.displayLakes()` nem törli és rajzolja újra az összes markert minden mozgatásnál, hanem csak a kikerülőket távolítja el és az újakat/változottakat frissíti (*diffing*).
- **Állapotmegőrzés forgatáskor:** A `MainActivity.onSaveInstanceState()` elmenti a kamera középpontját, a zoom szintet és az első GPS-központosítás állapotát, így képernyőforgatáskor a térkép nem ugrik el.
- **Tile cache és hálózati teljesítmény:** A `MapManager.configure()` még a `MapView` létrehozása előtt beállítja a hardveres gyorsítást, a **4 párhuzamos csempe-letöltő szálat** és a kibővített memóriagyorsítótárat (64 csempe + 12 overshoot), csökkentve a szürke töltési felületeket.
- **Térkép stílus és attribúció:** Standard OpenStreetMap csempéket használ (`https://tile.openstreetmap.org/`), a jobb alsó sarokban kattintható `© OpenStreetMap contributors` hivatkozással. A helynevek nyelve az OSM helyi adataitól függ.

### 3. Keresés
- A keresőmező legalább **2 karakter** beírása után, **300 ms debounce** késleltetéssel küld kérést a `GET /api/lakes/search?q=...` végpontra.
- Kereshető minden nevesített tó, víztározó, horgászhely, folyó és patak.
- Találat kiválasztásakor a billentyűzet bezárul, a marker megjelenik, és a kamera **15-ös zoom szinttel** a kiválasztott vízfelületre ugrik.

---

## Szükséges jogosultságok (`AndroidManifest.xml`)

- `android.permission.INTERNET` – kommunikáció a backenddel és OSM térképcsempék letöltése
- `android.permission.ACCESS_NETWORK_STATE` – hálózati állapot ellenőrzése (`osmdroid`)
- `android.permission.ACCESS_FINE_LOCATION` és `ACCESS_COARSE_LOCATION` – felhasználó helyzetének megjelenítése és kezdeti fókuszálás

---

## Csatlakozás a helyi backendhez és buildelés

1. Indítsd el a PostgreSQL adatbázist és a FastAPI szervert a `fishing_lake_backend` mappából:
   ```powershell
   python -m uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
   ```

2. Fordítsd az Android alkalmazást a megfelelő `backendBaseUrl` Gradle paraméterrel:

   **Android Emulátorhoz** (a host gép `localhost`-ja az emulátorból `10.0.2.2`):
   ```powershell
   .\gradlew.bat assembleDebug "-PbackendBaseUrl=http://10.0.2.2:8000/"
   ```

   **Fizikai telefonhoz** (ugyanazon a Wi-Fi hálózaton, a fejlesztői gép aktuális LAN IP-címével):
   ```powershell
   .\gradlew.bat assembleDebug "-PbackendBaseUrl=http://192.168.1.10:8000/"
   ```

   *(Ha nem adsz meg `-PbackendBaseUrl` paramétert, a `app/build.gradle.kts` fájlban megadott alapértelmezett címet használja.)*

### Hálózati és biztonsági tudnivalók
- **HTTP vs. HTTPS:** A titkosítatlan HTTP forgalom (`usesCleartextTraffic="true"`) **kizárólag `debug` buildben** engedélyezett. `release` buildben (`usesCleartextTraffic="false"`) az alkalmazás megköveteli a HTTPS kapcsolatot.
- **Tűzfal fizikai eszköznél:** Ha a telefon nem éri el a számítógépen futó backendet, engedélyezd a bejövő **TCP 8000-es portot** a Windows tűzfalban (megbízható privát hálózaton). Nyilvános Wi-Fi hálózatok gyakran tiltják az eszközök közötti közvetlen kommunikációt (*client isolation*).
