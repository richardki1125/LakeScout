import time
from math import cos, radians, sqrt

import requests

from app.db.database import get_db_connection

OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://overpass.openstreetmap.fr/api/interpreter",
]

HEADERS = {"User-Agent": "FishingLakeApp/1.0 (academic_project)"}


def build_overpass_query():
    """Build a query limited to water features inside Romania's OSM boundary."""
    return """
    [out:json][timeout:180];
    area["ISO3166-1"="RO"]["admin_level"="2"]->.romania;
    (
      nwr["natural"="water"]["name"](area.romania);
      nwr["landuse"="reservoir"]["name"](area.romania);
      nwr["leisure"="fishing"]["name"](area.romania);
      way["waterway"~"^(river|stream)$"]["name"](area.romania);
    );
    out center geom tags;
    """


def _line_midpoint(geometry):
    """Return a point halfway along an OSM way, interpolated on one of its segments."""
    points = [
        (point["lat"], point["lon"])
        for point in geometry
        if point.get("lat") is not None and point.get("lon") is not None
    ]
    if len(points) < 2:
        return None

    segment_lengths = []
    for (lat1, lon1), (lat2, lon2) in zip(points, points[1:]):
        mean_latitude = radians((lat1 + lat2) / 2)
        dx = (lon2 - lon1) * cos(mean_latitude)
        dy = lat2 - lat1
        segment_lengths.append(sqrt(dx * dx + dy * dy))

    total_length = sum(segment_lengths)
    if total_length == 0:
        return points[0]

    target_length = total_length / 2
    for index, length in enumerate(segment_lengths):
        if target_length <= length:
            fraction = target_length / length if length else 0
            lat1, lon1 = points[index]
            lat2, lon2 = points[index + 1]
            return (
                lat1 + (lat2 - lat1) * fraction,
                lon1 + (lon2 - lon1) * fraction,
            )
        target_length -= length

    return points[-1]


def _parse_lakes(elements):
    lakes = []
    seen = set()

    for element in elements:
        tags = element.get("tags", {})
        name = tags.get("name")
        if not name:
            continue

        if tags.get("waterway") in {"river", "stream"}:
            if element.get("type") != "way":
                continue
            midpoint = _line_midpoint(element.get("geometry", []))
            if midpoint is None:
                continue
            lat, lon = midpoint
        elif element.get("type") == "node":
            lat, lon = element.get("lat"), element.get("lon")
        else:
            center = element.get("center", {})
            lat, lon = center.get("lat"), center.get("lon")

        if lat is None or lon is None:
            continue

        osm_type = element.get("type")
        osm_id = element.get("id")
        key = (osm_type, osm_id) if osm_type and osm_id is not None else (
            name.casefold().strip(),
            round(lat, 5),
            round(lon, 5),
        )
        if key in seen:
            continue

        seen.add(key)
        lakes.append({
            "name": name.strip(),
            "lat": lat,
            "lon": lon,
            "osm_type": osm_type,
            "osm_id": osm_id,
        })

    return lakes


def fetch_all_romania_lakes():
    """Fetch named OSM water features that fall within Romania."""
    query = build_overpass_query()
    errors = []

    print("Romániai tavak és vízfelületek lekérése az OpenStreetMapből...")
    for endpoint in OVERPASS_ENDPOINTS:
        try:
            response = requests.post(
                endpoint,
                data={"data": query},
                headers=HEADERS,
                timeout=(15, 240),
            )
            response.raise_for_status()
            payload = response.json()
            if not isinstance(payload, dict):
                raise ValueError("Az Overpass válasza nem JSON objektum.")
            if payload.get("remark"):
                raise ValueError(f"Overpass hiba: {payload['remark']}")
            elements = payload.get("elements")
            if not isinstance(elements, list):
                raise ValueError("Az Overpass válaszából hiányzik az elements lista.")

            lakes = _parse_lakes(elements)
            print(f"-> {len(lakes)} egyedi vízfelület érkezett.")
            return lakes
        except (requests.RequestException, ValueError) as exc:
            errors.append(f"{endpoint}: {exc}")
            print(f"-> A szerver nem válaszolt megfelelően: {exc}")
            time.sleep(1)

    details = "\n".join(errors)
    raise RuntimeError(f"Egyik Overpass szerverről sem sikerült adatot lekérni:\n{details}")


def save_lakes_to_db(lakes):
    """Upsert OSM features and repair nearby legacy records by name."""
    if not lakes:
        print("Nincs menthető tóadat.")
        return 0

    update_sql = """
    WITH candidate AS (
        SELECT %s::text AS name,
               %s::text AS osm_type,
               %s::bigint AS osm_id,
               ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography AS location
    )
    UPDATE lakes AS existing
    SET name = candidate.name,
        location = candidate.location,
        osm_type = candidate.osm_type,
        osm_id = candidate.osm_id
    FROM candidate
    WHERE existing.lake_id = (
        SELECT match.lake_id
        FROM lakes AS match
        WHERE (match.osm_type = candidate.osm_type AND match.osm_id = candidate.osm_id)
           OR (
                match.osm_type IS NULL
                AND match.owner_id IS NULL
                AND lower(btrim(match.name)) = lower(btrim(candidate.name))
                AND ST_DWithin(match.location, candidate.location, 1000)
           )
        ORDER BY
            (match.osm_type = candidate.osm_type AND match.osm_id = candidate.osm_id) IS TRUE DESC,
            ST_Distance(match.location, candidate.location)
        LIMIT 1
    )
    RETURNING existing.lake_id;
    """
    insert_sql = """
    INSERT INTO lakes (name, location, osm_type, osm_id)
    VALUES (
        %s,
        ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography,
        %s,
        %s
    );
    """

    conn = get_db_connection()
    try:
        with conn:
            with conn.cursor() as cursor:
                inserted_count = 0
                updated_count = 0
                for lake in lakes:
                    cursor.execute(
                        update_sql,
                        (
                            lake["name"],
                            lake.get("osm_type"),
                            lake.get("osm_id"),
                            lake["lon"],
                            lake["lat"],
                        ),
                    )
                    if cursor.rowcount:
                        updated_count += cursor.rowcount
                    else:
                        cursor.execute(
                            insert_sql,
                            (
                                lake["name"],
                                lake["lon"],
                                lake["lat"],
                                lake.get("osm_type"),
                                lake.get("osm_id"),
                            ),
                        )
                        inserted_count += cursor.rowcount

        print(
            f"-> {inserted_count} új vízfelület mentve, "
            f"{updated_count} meglévő rekord frissítve."
        )
        return inserted_count + updated_count
    finally:
        conn.close()


def run_osm_import():
    lakes = fetch_all_romania_lakes()
    save_lakes_to_db(lakes)


if __name__ == "__main__":
    run_osm_import()
