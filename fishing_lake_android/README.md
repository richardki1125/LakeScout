# LakeScout Android

A `fishing_lake_android` mappa tartalmazza a **LakeScout** natív Android mobilalkalmazást (Kotlin nyelven). Az alkalmazás a FastAPI backend REST API-ján keresztül tölti be a vízfelületeket és kezeli a felhasználói belépést/regisztrációt — közvetlenül nem csatlakozik a PostgreSQL adatbázishoz.

---

## Technikai specifikációk

- **Alkalmazás azonosító (`applicationId` / `namespace`):** `com.lakescout.app`
- **Nyelv:** Kotlin (Java 11 target)
- **Android SDK:** `minSdk = 24` (Android 7.0), `targetSdk = 34`, `compileSdk = 34`
- **Build rendszer:** Gradle 9.3.1 (Kotlin DSL), Android Gradle Plugin 9.1.1, Version Catalog (`gradle/libs.versions.toml`)
- **Architektúra:** Rétegzett MVVM (`ViewModel` + `StateFlow` / `SharedFlow`, `Repository`, `SessionManager`)
- **Hálózati réteg:** Retrofit `2.9.0` + Gson Converter + Kotlin Coroutines (`viewModelScope` / `lifecycleScope`)
- **Térkép:** `osmdroid-android` `6.1.18` (OpenStreetMap raszter csempék)
- **Biztonságos helyi tárolás:** `androidx.security:security-crypto` `1.1.0` (`EncryptedSharedPreferences`, AES-256)
- **UI komponensek:** AndroidX AppCompat, Material Components, ConstraintLayout

---

## Forráskód felépítése

A Kotlin forráskód a `app/src/main/java/com/lakescout/app/` csomag alatt rétegek szerint szervezett:

```text
com.lakescout.app/
├── data/
│   ├── api/
│   │   ├── ApiService.kt        # Retrofit végpontok és hibaüzenet-feldolgozás
│   │   └── RetrofitClient.kt    # Singleton Retrofit kliens (BuildConfig.BACKEND_BASE_URL)
│   ├── model/
│   │   ├── AuthModels.kt        # Request/Response DTO-k és UserSession modell
│   │   └── Lake.kt              # Vízfelület adatmodell
│   ├── repository/
│   │   ├── AuthRepository.kt    # Bejelentkezés és regisztráció adatelérési rétege
│   │   └── LakeRepository.kt    # Tavak lekérdezése és keresése
│   └── session/
│       └── SessionManager.kt    # Titkosított session- és belépési adatkezelés (AES-256)
├── map/
│   └── MapManager.kt            # osmdroid MapView, tile cache, GPS overlay, marker diffing
└── ui/
    ├── login/
    │   └── LoginActivity.kt     # Induló képernyő (bejelentkezés, mentett adatok, vendég mód)
    ├── register/
    │   └── RegisterActivity.kt  # Regisztrációs képernyő
    └── map/
        ├── MainActivity.kt      # Fő térképes képernyő és jogosultságkezelés
        └── MainViewModel.kt     # Térkép/keresés állapotkezelés és debounce logika
```

### Erőforrások és grafikai elemek
- `app/src/main/res/layout/` – `activity_login.xml`, `activity_register.xml`, `activity_main.xml`
- `app/src/main/res/values/strings.xml` – Minden felhasználói felületi szöveg és hibaüzenet központosítva
- `store-assets/` – Play Store / alkalmazás bemutató képek (`hatter1-playstore.png`, `icon1-playstore.png`)

---

## Funkcionális és működési részletek

### 1. Felhasználói belépés, session és adatbiztonság
- A `LoginActivity` és a `RegisterActivity` sikeres válasz után a `SessionManager` segítségével elmenti az aktív felhasználói munkamenetet (`userId`, `username`, `email`, `role`), vendég mód esetén pedig vendég sessiont rögzít.
- A mentett adatok tárolása **AndroidX Security Crypto** segítségével titkosítottan történik (`AES256_SIV` kulcs- és `AES256_GCM` értéktitkosítás), sérült kulcs/fájl esetén biztonságos visszaállítással.
- Az `AndroidManifest.xml`-ben `android:allowBackup="false"` van beállítva, továbbá a `backup_rules.xml` és `data_extraction_rules.xml` expliciten kizárja a `saved_login.xml` és `user_session.xml` fájlokat.

### 2. Térkép és dinamikus adatbetöltés
- **GPS és indulás:** Engedély megadása után az első sikeres GPS pozícióra (`runOnFirstFix`) a térkép automatikusan ráközelít **16-os zoom szintre**, és elindítja a tavak betöltését.
- **Zoom-küszöb:** A **12-es zoom szint alatt** a markerek rejtve maradnak a túlzsúfoltság és a felesleges terhelés elkerülése érdekében.
- **Viewport (*bounding box*) lekérdezés:** Görgetés (`onScroll`) és nagyítás (`onZoom`) közben a `MainViewModel` **250 ms debounce** után kéri le az aktuálisan látható koordinátakeretben lévő tavakat (`GET /api/lakes?min_lat=...&min_lon=...&max_lat=...&max_lon=...`).
- **Optimalizált marker-kezelés:** A `MapManager.displayLakes()` csak a kikerülő markereket távolítja el és az újakat/változottakat frissíti (*diffing*).
- **Állapotmegőrzés forgatáskor:** A `MainActivity.onSaveInstanceState()` elmenti a kamera középpontját, a zoom szintet és az első GPS-központosítás állapotát.
- **Tile cache:** A `MapManager.configure()` a `MapView` létrehozása előtt beállítja a hardveres gyorsítást, a **4 párhuzamos csempe-letöltő szálat** és a kibővített memóriagyorsítótárat (64 csempe + 12 overshoot).
- **Térkép stílus és attribúció:** Standard OpenStreetMap csempék (`https://tile.openstreetmap.org/`), jobb alsó sarokban kattintható `© OpenStreetMap contributors` hivatkozással.

### 3. Keresés
- A keresőmező legalább **2 karakter** beírása után, **300 ms debounce** késleltetéssel küld kérést a `GET /api/lakes/search?q=...` végpontra.
- Találat kiválasztásakor nem indul felesleges újrakeresés (`suppressNextSearch` / `isPerformingCompletion`), a billentyűzet bezárul, a marker megjelenik, és a kamera **15-ös zoom szinttel** a kiválasztott vízfelületre ugrik.

---

## Szükséges jogosultságok (`AndroidManifest.xml`)

- `android.permission.INTERNET` – kommunikáció a backenddel és OSM térképcsempék letöltése
- `android.permission.ACCESS_NETWORK_STATE` – hálózati állapot ellenőrzése (`osmdroid`)
- `android.permission.ACCESS_FINE_LOCATION` és `android.permission.ACCESS_COARSE_LOCATION` – felhasználó helyzetének megjelenítése és kezdeti fókuszálás

---

## Csatlakozás a helyi backendhez, build és tesztek

A backend URL feloldási sorrendje (`app/build.gradle.kts`):
1. Gradle parancssori paraméter: `-PbackendBaseUrl=...`
2. A nem verziókezelt `local.properties` fájlban megadott `backendBaseUrl=...` kulcs (ajánlott fizikai telefonnál saját LAN IP-hez!)
3. Alapértelmezett cím: `http://10.0.2.2:8000/` (Android Emulátor host gép)

### Példa parancsok (`fishing_lake_android` mappából)

**Emulátorhoz (alapértelmezett `http://10.0.2.2:8000/`):**
```powershell
.\gradlew.bat assembleDebug
```

**Fizikai telefonhoz (parancssorból vagy `local.properties`-ben `backendBaseUrl=http://192.168.1.10:8000/`):**
```powershell
.\gradlew.bat assembleDebug "-PbackendBaseUrl=http://192.168.1.10:8000/"
```

**Unit tesztek futtatása:**
```powershell
.\gradlew.bat testDebugUnitTest
```

### Hálózati és biztonsági tudnivalók
- **HTTP vs. HTTPS:** A titkosítatlan HTTP forgalom (`usesCleartextTraffic="true"`) **kizárólag `debug` buildben** engedélyezett. `release` buildben (`usesCleartextTraffic="false"`) az alkalmazás megköveteli a HTTPS kapcsolatot.
- **Tűzfal fizikai eszköznél:** Ha a telefon nem éri el a számítógépen futó backendet, engedélyezd a bejövő **TCP 8000-es portot** a Windows tűzfalban (megbízható privát hálózaton).
