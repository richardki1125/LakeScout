# LakeScout Android

A `fishing_lake_android` mappa tartalmazza a **LakeScout** natív Android mobilalkalmazást (Kotlin nyelven). Az alkalmazás a FastAPI backend REST API-ján keresztül tölti be a vízfelületeket és kezeli a felhasználói belépést/regisztrációt — közvetlenül nem csatlakozik a PostgreSQL adatbázishoz.

---

## Technikai specifikációk

- **Alkalmazás azonosító (`applicationId` / `namespace`):** `com.lakescout.app`
- **Nyelv:** Kotlin (Java 11 target)
- **Android SDK:** `minSdk = 24` (Android 7.0), `targetSdk = 34`, `compileSdk = 34`
- **Build rendszer:** Gradle 9.3.1 (Kotlin DSL), Android Gradle Plugin 9.1.1, Version Catalog (`gradle/libs.versions.toml`)
- **Architektúra:** Single-Activity (`MainActivity`) + `SplashActivity`, Fragment + MVVM (`ViewModel` + `StateFlow` / `SharedFlow`), `network/` API & Repository réteg
- **Hálózati réteg:** Retrofit `2.9.0` + Gson Converter + Kotlin Coroutines (`viewModelScope` / `lifecycleScope`)
- **Térkép:** `osmdroid-android` `6.1.18` (OpenStreetMap raszter csempék)
- **Biztonságos helyi tárolás:** `androidx.security:security-crypto` `1.1.0` (`EncryptedSharedPreferences`, AES-256)
- **UI komponensek:** AndroidX AppCompat, Fragment, Material Components, ConstraintLayout

---

## Forráskód felépítése

A Kotlin forráskód a `app/src/main/java/com/lakescout/app/` csomag alatt funkcionális és rétegszintű felosztásban található:

```text
com.lakescout.app/
├── network/
│   ├── models/
│   │   ├── AuthModels.kt        # Request/Response DTO-k és UserSession modell
│   │   ├── Lake.kt              # Keresési vízfelület adatmodell
│   │   └── MapModels.kt         # MapResponse, MapItem (cluster/lake), LakeDetail modellek
│   ├── ApiResponseUtils.kt      # Backend JSON hibaüzenetek feldolgozása
│   ├── AuthApi.kt               # Retrofit végpontok bejelentkezéshez és regisztrációhoz
│   ├── AuthRepository.kt        # Autentikációs adatelérési réteg
│   ├── LakeApi.kt               # Retrofit végpontok (/api/lakes/map, /search, /{id})
│   ├── LakeRepository.kt        # Tavak és térképi klaszterek adatelérési rétege
│   └── RetrofitClient.kt        # Singleton Retrofit kliens (authApi, lakeApi)
├── ui/
│   ├── auth/
│   │   ├── LoginFragment.kt     # Bejelentkezési képernyő (mentett adatok, vendég mód)
│   │   ├── LoginViewModel.kt    # Bejelentkezési logika és állapotkezelés
│   │   ├── RegisterFragment.kt  # Regisztrációs képernyő
│   │   └── RegisterViewModel.kt # Regisztrációs logika és állapotkezelés
│   └── map/
│       ├── MapFragment.kt       # Térkép, keresés, Bottom Sheet előnézet, Saját helyzet FAB
│       ├── MapIconFactory.kt    # Canvas + LruCache vektoros klaszterek, csepp-pinek és pill címkék
│       ├── MapManager.kt        # 4-szintű LOD renderelés, címke-ütközéskerülés, klaszter zoom
│       └── MapViewModel.kt      # Viewport puffer (+20%), klaszter/részlet állapotkezelés és debounce
├── utils/
│   └── SessionManager.kt        # Titkosított session- és belépési adatkezelés (AES-256)
├── MainActivity.kt              # Single-Activity host FragmentContainerView-val
├── SplashActivity.kt            # Induló (LAUNCHER) Splash képernyő
└── SplashViewModel.kt           # Kezdő útvonal és session előkészítés
```

### Erőforrások és design rendszer
- **Színrendszer és téma (`res/values/colors.xml`, `res/values-night/colors.xml`, `themes.xml`):** Az alkalmazás logójából építkező LakeScout Material 3 Day/Night téma (mély tókék `#144B5E`, vízkék `#2A9D8F`, napfelkelte korall/borostyán `#E76F51` / `#F4A261`, lágy `#F2F7F9` háttér és sötét mód `#0C1920`).
- **Layoutok (`app/src/main/res/layout/`):** `activity_splash.xml`, `activity_main.xml`, `fragment_login.xml`, `fragment_register.xml`, `fragment_map.xml`, `dialog_profile_sheet.xml`
- **Szövegek (`app/src/main/res/values/strings.xml`):** Minden felhasználói felületi szöveg és hibaüzenet központosítva
- **Grafikai elemek (`store-assets/`):** `hatter1-playstore.png`, `icon1-playstore.png`

---

## Funkcionális és működési részletek

### 1. Indulás és képernyő-navigáció
- Az alkalmazás a `SplashActivity`-vel indul, amely megjeleníti a **LakeScout** logót, a `SplashViewModel` előkészíti a `SessionManager`-t, majd megnyitja a `MainActivity`-t.
- A `MainActivity` egyetlen `FragmentContainerView`-ban cseréli a képernyőket (`LoginFragment` → `RegisterFragment` / `MapFragment`), tiszta back-stack kezeléssel.

### 2. 3-szintű jogosultságkezelés (RBAC), session és adatbiztonság
- **Szerepkörök (`UserRole`):**
  - **Sima felhasználó (`user` / Horgász):** térkép böngészés, keresés, navigáció és saját profil.
  - **Tótulajdonos (`owner`):** új horgásztavak hozzáadása a térképen (`+ Új tó` gomb), valamint a **saját tavai** szerkesztése és törlése.
  - **Adminisztrátor (`admin`):** teljes hozzáférés — bármelyik tó létrehozása, szerkesztése, törlése, továbbá a **Felhasználók kezelése** képernyő (`AdminUsersFragment`) a szerepkörök módosítására és fiókok felfüggesztésére/aktiválására.
- A `RegisterFragment` regisztrációkor **Horgász (`user`)** vagy **Tótulajdonos (`owner`)** fiók választását teszi lehetővé (`admin` szerepkör csak meglévő admin által adható).
- A bejelentkezéskor/regisztrációkor kapott **JWT access token** titkosítva tárolódik a `SessionManager`-ben, és az `AuthInterceptor` automatikusan `Authorization: Bearer <token>` fejléccel csatolja a hálózati kérésekhez.
- Az `AndroidManifest.xml`-ben `android:allowBackup="false"` van beállítva, továbbá a `backup_rules.xml` és `data_extraction_rules.xml` expliciten kizárja a `saved_login.xml` és `user_session.xml` fájlokat.

### 3. Térkép, 4-szintű LOD megjelenítés és modern UX (`MapFragment`)
- **Indulás és GPS:** A térkép induláskor Romániára fókuszál (`zoom 6.8`), így már GPS-fix előtt is láthatók a régiós klaszterek. Helymeghatározási engedély után az első GPS pozícióra (`runOnFirstFix`) **15-ös zoomra** közelít. A jobb alsó **Saját helyzet (FAB)** gombbal bármikor visszaugorhatsz a GPS pozíciódra.
- **4 fokozatú zoom-adaptív pin megjelenítés (`GET /api/lakes/map` + `MapIconFactory`):**
  - **`zoom < 9` (Országos):** Nagy régiós klaszter buborékok darabszámmal (`412`, `1.2k`), koppintásra ráközelít a klaszter befoglaló területére.
  - **`zoom 9 – 11.9` (Megyei):** Finomabb klaszterek és elszigetelt tavaknál mini pont-markerek.
  - **`zoom 12 – 14.4` (Helyi):** Egyedi LakeScout vízcsepp-pinek (csak a szinte fedésben lévők állnak össze mini-klaszterré).
  - **`zoom >= 14.5` (Közeli):** Minden vízfelület egyedi pin + lekerekített fehér névcímke (*pill label*), képernyő-koordinátás **ütközéskerüléssel** (*label collision avoidance*).
- **Viewport puffer (+20%) és 220 ms debounce:** A lekérdezett keret minden irányban +20%-kal bővített, hogy mozgatáskor a széleken ne ugráljanak be a pinek.
- **Bottom Sheet előnézeti kártya és navigáció:** Egyedi tóra koppintva a pin narancs kiemelést kap, alulról pedig felcsúszik az előnézeti kártya (távolság a GPS helyzetedtől, `/api/lakes/{id}` részletek betöltése, **Navigáció** külső térképappal és **Ráközelítés** gomb). Üres térképre koppintva a kártya bezárul.
- **Állapot-pill:** A keresőmező alatt folyamatosan jelzi az adott területen lévő vízfelületek számát és a betöltési állapotot.
- **Állapotmegőrzés és tile cache:** Forgatáskor megmarad a kamera pozíciója és zoomja; a `MapManager.configure()` hardveres gyorsítást, 4 letöltő szálat és kibővített memóriagyorsítótárat állít be.

### 4. Keresés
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
