import json
from typing import Any

import requests

from app.db.database import close_db_pool, get_db_connection

HEADERS = {"User-Agent": "LakeScout/1.0 (academic_project)"}
GEOBOUNDARIES_META_URL = "https://www.geoboundaries.org/api/current/gbOpen/ROU/ADM1/"


def fetch_romania_county_geojson() -> list[dict[str, Any]]:
    """Fetch official Romania ADM1 (41 counties + Bucharest) polygons from geoBoundaries."""
    meta_resp = requests.get(GEOBOUNDARIES_META_URL, headers=HEADERS, timeout=20)
    meta_resp.raise_for_status()
    meta = meta_resp.json()
    geojson_url = meta.get("simplifiedGeometryGeoJSON") or meta.get("gjDownloadURL")
    if not geojson_url:
        raise RuntimeError("A geoBoundaries válasz nem tartalmaz GeoJSON letöltési linket.")

    gj_resp = requests.get(geojson_url, headers=HEADERS, timeout=30)
    gj_resp.raise_for_status()
    gj = gj_resp.json()

    counties = []
    for feature in gj.get("features", []):
        props = feature.get("properties", {})
        name = (props.get("shapeName") or props.get("name") or "").strip()
        geom = feature.get("geometry")
        if name and geom:
            counties.append({"name": name, "geometry": geom})
    return counties


def populate_lake_counties() -> int:
    counties = fetch_romania_county_geojson()
    print(f"-> {len(counties)} romániai megye poligon letöltve.")

    with get_db_connection() as conn:
        with conn.cursor() as cur:
            cur.execute(
                """
                CREATE TEMP TABLE _ro_counties (
                    county_name VARCHAR(100) NOT NULL,
                    geom GEOMETRY(Geometry, 4326) NOT NULL
                ) ON COMMIT DROP;
                """
            )
            for county in counties:
                cur.execute(
                    """
                    INSERT INTO _ro_counties (county_name, geom)
                    VALUES (%s, ST_MakeValid(ST_SetSRID(ST_GeomFromGeoJSON(%s), 4326)));
                    """,
                    (county["name"], json.dumps(county["geometry"])),
                )

            cur.execute("CREATE INDEX idx_tmp_ro_counties_geom ON _ro_counties USING GIST (geom);")

            cur.execute(
                """
                UPDATE lakes l
                SET county = c.county_name
                FROM _ro_counties c
                WHERE (l.county IS NULL OR btrim(l.county) = '')
                  AND ST_Intersects(l.location::geometry, c.geom);
                """
            )
            updated = cur.rowcount
        conn.commit()

    print(f"-> {updated} vízfelület megyéje (county) sikeresen kitöltve!")
    return updated


if __name__ == "__main__":
    try:
        populate_lake_counties()
    finally:
        close_db_pool()
