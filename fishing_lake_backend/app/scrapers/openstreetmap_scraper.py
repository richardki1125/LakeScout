import time
import requests
from app.db.database import get_db_connection

# ============================================================================
# OVERPASS API BEÁLLÍTÁSOK (5x5 GRID - SZUPERGYORS CELLÁK)
# ============================================================================
OVERPASS_ENDPOINTS = [
    "https://overpass.openstreetmap.fr/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass-api.de/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
]

HEADERS = {"User-Agent": "FishingLakeApp/1.0 (academic_project)"}

# Románia földrajzi határai
MIN_LAT, MAX_LAT = 43.6, 48.3
MIN_LON, MAX_LON = 20.2, 29.7
STEPS = 5  # 5x5 = 25 kisméretű cella -> 1-3 mp válaszidő cellánként!


def generate_grid():
    """Románia területét 25 apró cellára bontja a gyors válaszidőért."""
    lat_step = (MAX_LAT - MIN_LAT) / STEPS
    lon_step = (MAX_LON - MIN_LON) / STEPS

    boxes = []
    for i in range(STEPS):
        for j in range(STEPS):
            s = MIN_LAT + i * lat_step
            n = s + lat_step
            w = MIN_LON + j * lon_step
            e = w + lon_step
            boxes.append((s, w, n, e))
    return boxes


def fetch_all_romania_lakes():
    """Lekéri Románia összes tavát apró cellákban, kiküszöbölve az időtúllépést."""
    boxes = generate_grid()
    all_lakes = []
    seen_keys = set()

    print(
        f"1. Románia területe {len(boxes)} kis cellára bontva (villámgyors lekérdezés)..."
    )

    for idx, (s, w, n, e) in enumerate(boxes, start=1):
        query = f"""
        [out:json][timeout:60];
        (
          nwr["natural"="water"]["name"]({s:.2f},{w:.2f},{n:.2f},{e:.2f});
          nwr["landuse"="reservoir"]["name"]({s:.2f},{w:.2f},{n:.2f},{e:.2f});
          nwr["leisure"="fishing"]["name"]({s:.2f},{w:.2f},{n:.2f},{e:.2f});
        );
        out center;
        """

        print(f"   [{idx}/{len(boxes)}] Cella feldolgozása...")

        success = False
        for endpoint in OVERPASS_ENDPOINTS:
            try:
                # 10 mp kapcsolódási idő, 120 mp várakozás az adatokra
                res = requests.post(
                    endpoint,
                    data={"data": query},
                    headers=HEADERS,
                    timeout=(10, 120),
                )
                if res.status_code == 200:
                    data = res.json()
                    count = 0
                    for elem in data.get("elements", []):
                        tags = elem.get("tags", {})
                        name = tags.get("name")
                        if not name:
                            continue

                        if elem.get("type") == "node":
                            lat, lon = elem.get("lat"), elem.get("lon")
                        else:
                            center = elem.get("center", {})
                            lat, lon = center.get("lat"), center.get("lon")

                        if lat and lon:
                            dedupe_key = (
                                name.lower().strip(),
                                round(lat, 3),
                                round(lon, 3),
                            )
                            if dedupe_key not in seen_keys:
                                seen_keys.add(dedupe_key)
                                all_lakes.append(
                                    {"name": name, "lat": lat, "lon": lon}
                                )
                                count += 1

                    print(
                        f"      -> Válasz érkezett ({endpoint.split('/')[2]}): +{count} új tó."
                    )
                    success = True
                    break
                else:
                    print(
                        f"      -> {endpoint.split('/')[2]} hiba ({res.status_code}), váltás..."
                    )
            except Exception:
                print(
                    f"      -> {endpoint.split('/')[2]} időtúllépés, váltás a következő szerverre..."
                )

        if not success:
            print(f"   ⚠️ A(z) {idx}. cellát kihagytuk, mert a szerverek nem válaszoltak.")

        time.sleep(0.5)

    print(
        f"\n-> ÖSSZESEN {len(all_lakes)} egyedi tó/vízfelület gyűjtve Romániából!"
    )
    return all_lakes


def save_lakes_to_db(lakes):
    """Betölti a kigyűjtött tavakat a PostGIS adatbázisba."""
    if not lakes:
        print("Nincs menthető tóadat.")
        return

    print("\n2. Adatok mentése a PostGIS 'lakes' táblájába...")
    conn = get_db_connection()
    inserted_count = 0

    insert_sql = """
    INSERT INTO lakes (name, location)
    VALUES (%s, ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography);
    """

    try:
        with conn.cursor() as cursor:
            for lake in lakes:
                try:
                    cursor.execute(
                        insert_sql, (lake["name"], lake["lon"], lake["lat"])
                    )
                    inserted_count += 1
                except Exception:
                    conn.rollback()
                    continue

            conn.commit()
            print(
                f"-> SIKER! {inserted_count} tó elmentve az adatbázisba!"
            )
    finally:
        conn.close()


def run_osm_import():
    lakes = fetch_all_romania_lakes()
    if lakes:
        save_lakes_to_db(lakes)


if __name__ == "__main__":
    run_osm_import()