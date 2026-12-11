import argparse
from collections import defaultdict
import json
from math import cos, radians, sqrt
from pathlib import Path
import struct
import tempfile
import time
from typing import Any, Iterator, Optional
import zlib

from psycopg2.extras import execute_values
import requests

from app.db.database import close_db_pool, get_db_connection

SAME_WATERBODY_MERGE_KM = 8.5

GEOFABRIK_ROMANIA_SHP_URL = (
    "https://download.geofabrik.de/europe/romania/romania-latest-free.shp.zip"
)
GEOFABRIK_REQUIRED_FILES = {
    "gis_osm_water_a_free_1.shp",
    "gis_osm_water_a_free_1.dbf",
    "gis_osm_waterways_free_1.shp",
    "gis_osm_waterways_free_1.dbf",
}
WATER_POLYGON_FCLASSES = {"water", "reservoir", "riverbank"}
LAKE_MASK_FCLASSES = {"water", "reservoir"}
WATERWAY_FCLASSES = {"river", "stream"}

OVERPASS_ENDPOINTS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass-api.de/api/interpreter",
    "https://lz4.overpass-api.de/api/interpreter",
    "https://z.overpass-api.de/api/interpreter",
    "https://overpass.osm.ch/api/interpreter",
]

HEADERS = {"User-Agent": "LakeScout/1.0 (academic_project)"}

CLEANUP_SQL_PATH = (
    Path(__file__).resolve().parents[2] / "scripts" / "cleanup_in_lake_streams.sql"
)


def build_overpass_query() -> str:
    """Build an Overpass QL query returning full geometries inside Romania."""
    return """
    [out:json][timeout:180];
    area["ISO3166-1"="RO"]["admin_level"="2"]->.romania;
    (
      nwr["natural"="water"]["name"](area.romania);
      nwr["landuse"="reservoir"]["name"](area.romania);
      nwr["leisure"="fishing"]["name"](area.romania);
      way["waterway"~"^(river|stream)$"]["name"](area.romania);
    );
    out geom tags;
    """


def _extract_points(geometry: list[dict[str, Any]]) -> list[tuple[float, float]]:
    return [
        (float(point["lat"]), float(point["lon"]))
        for point in geometry
        if point.get("lat") is not None and point.get("lon") is not None
    ]


def _polyline_length(points: list[tuple[float, float]]) -> float:
    total = 0.0
    for (lat1, lon1), (lat2, lon2) in zip(points, points[1:]):
        mean_lat = radians((lat1 + lat2) / 2.0)
        dx = (lon2 - lon1) * cos(mean_lat)
        dy = lat2 - lat1
        total += sqrt(dx * dx + dy * dy)
    return total


def _line_midpoint_from_points(
    points: list[tuple[float, float]],
) -> Optional[tuple[float, float]]:
    if len(points) < 2:
        return None

    segment_lengths = []
    for (lat1, lon1), (lat2, lon2) in zip(points, points[1:]):
        mean_latitude = radians((lat1 + lat2) / 2.0)
        dx = (lon2 - lon1) * cos(mean_latitude)
        dy = lat2 - lat1
        segment_lengths.append(sqrt(dx * dx + dy * dy))

    total_length = sum(segment_lengths)
    if total_length == 0:
        return points[0]

    target_length = total_length / 2.0
    for index, length in enumerate(segment_lengths):
        if target_length <= length:
            fraction = target_length / length if length else 0.0
            lat1, lon1 = points[index]
            lat2, lon2 = points[index + 1]
            return (
                lat1 + (lat2 - lat1) * fraction,
                lon1 + (lon2 - lon1) * fraction,
            )
        target_length -= length

    return points[-1]


def _line_midpoint(geometry: list[dict[str, Any]]) -> Optional[tuple[float, float]]:
    """Return a point halfway along an OSM way, interpolated on one of its segments."""
    return _line_midpoint_from_points(_extract_points(geometry))


def _format_linestring_ring(points: list[tuple[float, float]], close_ring: bool = False) -> Optional[str]:
    if len(points) < 2:
        return None
    pts = list(points)
    if close_ring:
        if len(pts) < 3:
            return None
        if pts[0] != pts[-1]:
            pts.append(pts[0])
        if len(pts) < 4:
            return None
    return "(" + ", ".join(f"{lon:.7f} {lat:.7f}" for lat, lon in pts) + ")"


def _way_polygon_wkt(geometry: list[dict[str, Any]]) -> Optional[str]:
    """Build MULTILINESTRING WKT from a closed OSM way for PostGIS ST_BuildArea."""
    points = _extract_points(geometry)
    if len(points) < 3:
        return None
    ring = _format_linestring_ring(points, close_ring=True)
    if not ring:
        return None
    return f"MULTILINESTRING({ring})"


def _relation_polygon_wkt(members: list[dict[str, Any]]) -> Optional[str]:
    """Build MULTILINESTRING WKT from an OSM multipolygon relation's way members."""
    segments: list[str] = []
    for member in members:
        if member.get("type") != "way":
            continue
        role = member.get("role", "")
        if role not in {"", "outer", "inner"}:
            continue
        points = _extract_points(member.get("geometry", []))
        ring = _format_linestring_ring(points, close_ring=False)
        if ring:
            segments.append(ring)
    if not segments:
        return None
    return "MULTILINESTRING(" + ", ".join(segments) + ")"


def _points_bbox_center(points: list[tuple[float, float]]) -> Optional[tuple[float, float]]:
    if not points:
        return None
    lats = [p[0] for p in points]
    lons = [p[1] for p in points]
    return ((min(lats) + max(lats)) / 2.0, (min(lons) + max(lons)) / 2.0)


def _element_fallback_center(element: dict[str, Any]) -> Optional[tuple[float, float]]:
    center = element.get("center")
    if isinstance(center, dict) and center.get("lat") is not None and center.get("lon") is not None:
        return (float(center["lat"]), float(center["lon"]))

    bounds = element.get("bounds")
    if isinstance(bounds, dict):
        minlat, maxlat = bounds.get("minlat"), bounds.get("maxlat")
        minlon, maxlon = bounds.get("minlon"), bounds.get("maxlon")
        if None not in (minlat, maxlat, minlon, maxlon):
            return ((float(minlat) + float(maxlat)) / 2.0, (float(minlon) + float(maxlon)) / 2.0)

    if element.get("type") == "way":
        return _points_bbox_center(_extract_points(element.get("geometry", [])))

    if element.get("type") == "relation":
        all_pts: list[tuple[float, float]] = []
        for member in element.get("members", []):
            if member.get("type") == "way":
                all_pts.extend(_extract_points(member.get("geometry", [])))
        return _points_bbox_center(all_pts)

    return None


def _parse_lakes(elements: list[dict[str, Any]]) -> list[dict[str, Any]]:
    lakes: list[dict[str, Any]] = []
    seen = set()

    for element in elements:
        tags = element.get("tags", {})
        name = tags.get("name")
        if not name:
            continue

        osm_type = element.get("type")
        osm_id = element.get("id")
        boundary_wkt: Optional[str] = None
        feature_kind = "water"

        if tags.get("waterway") in WATERWAY_FCLASSES:
            if osm_type != "way":
                continue
            midpoint = _line_midpoint(element.get("geometry", []))
            if midpoint is None:
                continue
            lat, lon = midpoint
            feature_kind = "waterway"
        elif osm_type == "node":
            lat, lon = element.get("lat"), element.get("lon")
            feature_kind = "node"
        elif osm_type == "way":
            boundary_wkt = _way_polygon_wkt(element.get("geometry", []))
            fallback = _element_fallback_center(element)
            if fallback is None:
                continue
            lat, lon = fallback
        elif osm_type == "relation":
            boundary_wkt = _relation_polygon_wkt(element.get("members", []))
            fallback = _element_fallback_center(element)
            if fallback is None:
                continue
            lat, lon = fallback
        else:
            continue

        if lat is None or lon is None:
            continue

        key = (osm_type, osm_id) if osm_type and osm_id is not None else (
            name.casefold().strip(),
            round(float(lat), 5),
            round(float(lon), 5),
        )
        if key in seen:
            continue

        seen.add(key)
        lakes.append(
            {
                "name": name.strip(),
                "lat": float(lat),
                "lon": float(lon),
                "osm_type": osm_type,
                "osm_id": osm_id,
                "boundary_wkt": boundary_wkt,
                "feature_kind": feature_kind,
            }
        )

    return _merge_nearby_same_name_segments(lakes)


def _approx_distance_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    mean_lat = radians((lat1 + lat2) / 2.0)
    dx = (lon2 - lon1) * 111.32 * cos(mean_lat)
    dy = (lat2 - lat1) * 110.57
    return sqrt(dx * dx + dy * dy)


def _merge_nearby_same_name_segments(
    lakes: list[dict[str, Any]],
    max_link_km: float = SAME_WATERBODY_MERGE_KM,
) -> list[dict[str, Any]]:
    """Collapse connected OSM way segments of the same river/lake into one record.

    Two distinct lakes with the same name located far apart (e.g. > 8.5 km) remain
    separate records. When a component mixes polygon and line features, polygon
    entries are preferred over bare line/node segments.
    """
    by_name: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for item in lakes:
        by_name[item["name"].casefold().strip()].append(item)

    merged: list[dict[str, Any]] = []
    for group in by_name.values():
        if len(group) == 1:
            merged.append(group[0])
            continue

        visited = [False] * len(group)
        for start in range(len(group)):
            if visited[start]:
                continue
            component_indices = []
            stack = [start]
            visited[start] = True
            while stack:
                idx = stack.pop()
                component_indices.append(idx)
                a = group[idx]
                for other in range(len(group)):
                    if not visited[other]:
                        b = group[other]
                        if _approx_distance_km(a["lat"], a["lon"], b["lat"], b["lon"]) <= max_link_km:
                            visited[other] = True
                            stack.append(other)

            component = [group[i] for i in component_indices]
            polygon_items = [item for item in component if item.get("boundary_wkt")]
            pool = polygon_items if polygon_items else component
            avg_lat = sum(item["lat"] for item in pool) / len(pool)
            avg_lon = sum(item["lon"] for item in pool) / len(pool)
            representative = min(
                pool,
                key=lambda item: _approx_distance_km(item["lat"], item["lon"], avg_lat, avg_lon),
            )
            merged.append(representative)

    return merged


def fetch_all_romania_lakes() -> list[dict[str, Any]]:
    """Fetch named OSM water features inside Romania via Overpass API."""
    query = build_overpass_query()
    errors = []

    print("Romániai tavak és vízfelületek lekérése az Overpass API-ról...")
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
            print(f"-> A szerver nem válaszolt megfelelően ({endpoint}): {exc}")
            time.sleep(1)

    details = "\n".join(errors)
    raise RuntimeError(f"Egyik Overpass szerverről sem sikerült adatot lekérni:\n{details}")


# ============================================================================
# Geofabrik Romania Shapefile Extractor (pure Python stdlib + HTTP Range)
# ============================================================================

def download_geofabrik_water_layers(
    cache_dir: Path,
    refresh: bool = False,
    url: str = GEOFABRIK_ROMANIA_SHP_URL,
) -> Path:
    """Download only the water polygon and waterway shapefiles from Geofabrik's Romania ZIP."""
    cache_dir.mkdir(parents=True, exist_ok=True)
    missing = {
        name for name in GEOFABRIK_REQUIRED_FILES
        if refresh or not (cache_dir / name).exists()
    }
    if not missing:
        print(f"Geofabrik vízrétegek betöltése gyorsítótárból: {cache_dir}")
        return cache_dir

    print("Geofabrik romániai OSM vízfelület- és vízfolyás-rétegek letöltése...")
    head = requests.head(url, headers=HEADERS, timeout=20, allow_redirects=True)
    head.raise_for_status()
    final_url = head.url
    total_size = int(head.headers["Content-Length"])
    if head.headers.get("Accept-Ranges") != "bytes":
        raise RuntimeError("A Geofabrik szerver nem támogatja a részleges (Range) letöltést.")

    tail_len = min(total_size, 65536)
    tail_resp = requests.get(
        final_url,
        headers={**HEADERS, "Range": f"bytes={total_size - tail_len}-{total_size - 1}"},
        timeout=30,
    )
    tail_resp.raise_for_status()
    tail = tail_resp.content
    eocd = tail.rfind(b"PK\x05\x06")
    if eocd == -1:
        raise RuntimeError("Nem található a ZIP központi katalógus (EOCD).")
    _, _, _, _, _, cd_size, cd_offset, _ = struct.unpack_from("<4sHHHHIIH", tail, eocd)

    cd_resp = requests.get(
        final_url,
        headers={**HEADERS, "Range": f"bytes={cd_offset}-{cd_offset + cd_size - 1}"},
        timeout=30,
    )
    cd_resp.raise_for_status()
    cd = cd_resp.content

    pos = 0
    while pos < len(cd) and missing:
        if cd[pos : pos + 4] != b"PK\x01\x02":
            break
        comp_method = struct.unpack_from("<H", cd, pos + 10)[0]
        comp_size, _uncomp_size, name_len, extra_len, comment_len = struct.unpack_from(
            "<IIHHH", cd, pos + 20
        )
        local_off = struct.unpack_from("<I", cd, pos + 42)[0]
        fname = cd[pos + 46 : pos + 46 + name_len].decode("utf-8", "replace")
        pos += 46 + name_len + extra_len + comment_len

        if fname not in missing:
            continue

        end_byte = min(total_size - 1, local_off + 30 + name_len + 256 + comp_size)
        print(f"  -> {fname} ({comp_size / (1024 * 1024):.2f} MB)...")
        part_resp = requests.get(
            final_url,
            headers={**HEADERS, "Range": f"bytes={local_off}-{end_byte}"},
            timeout=180,
        )
        part_resp.raise_for_status()
        raw = part_resp.content
        l_name_len, l_extra_len = struct.unpack_from("<HH", raw, 26)
        data_start = 30 + l_name_len + l_extra_len
        payload = raw[data_start : data_start + comp_size]
        if comp_method == 8:
            data = zlib.decompress(payload, -zlib.MAX_WBITS)
        elif comp_method == 0:
            data = payload
        else:
            raise ValueError(f"Nem támogatott ZIP tömörítési mód: {comp_method}")
        (cache_dir / fname).write_bytes(data)
        missing.remove(fname)

    if missing:
        raise RuntimeError(f"Hiányzó rétegek a Geofabrik archívumból: {sorted(missing)}")
    return cache_dir


def _read_dbf_records(path: Path) -> list[Optional[dict[str, str]]]:
    """Read an ESRI dBASE (.dbf) attribute table using only the Python standard library."""
    data = path.read_bytes()
    num_records, header_len, rec_len = struct.unpack_from("<IHH", data, 4)
    fields: list[tuple[str, str, int]] = []
    pos = 32
    while pos < header_len - 1 and data[pos] != 0x0D:
        name = data[pos : pos + 11].split(b"\x00", 1)[0].decode("ascii", "replace")
        ftype = chr(data[pos + 11])
        flen = data[pos + 16]
        fields.append((name, ftype, flen))
        pos += 32

    records: list[Optional[dict[str, str]]] = []
    offset = header_len
    for _ in range(num_records):
        rec_bytes = data[offset : offset + rec_len]
        offset += rec_len
        if not rec_bytes or rec_bytes[0:1] == b"*":
            records.append(None)
            continue
        row: dict[str, str] = {}
        fpos = 1
        for fname, _ftype, flen in fields:
            row[fname] = rec_bytes[fpos : fpos + flen].decode("utf-8", "replace").strip()
            fpos += flen
        records.append(row)
    return records


def _iter_shp_polygons_wkt(path: Path) -> Iterator[Optional[str]]:
    """Yield MULTILINESTRING WKT of rings for each Polygon (type 5) record in a .shp file."""
    data = path.read_bytes()
    pos = 100
    total = len(data)
    while pos + 8 <= total:
        _, content_words = struct.unpack_from(">II", data, pos)
        pos += 8
        content_len = content_words * 2
        shape_type = struct.unpack_from("<I", data, pos)[0]
        if shape_type != 5:
            yield None
            pos += content_len
            continue

        num_parts, num_points = struct.unpack_from("<II", data, pos + 36)
        parts_off = pos + 44
        parts = list(struct.unpack_from(f"<{num_parts}I", data, parts_off))
        pts_off = parts_off + 4 * num_parts
        coords = struct.unpack_from(f"<{num_points * 2}d", data, pts_off)

        rings: list[str] = []
        for idx, start in enumerate(parts):
            end = parts[idx + 1] if idx + 1 < num_parts else num_points
            if end - start < 3:
                continue
            pts = [(coords[p * 2], coords[p * 2 + 1]) for p in range(start, end)]
            if pts[0] != pts[-1]:
                pts.append(pts[0])
            if len(pts) < 4:
                continue
            rings.append("(" + ", ".join(f"{x:.7f} {y:.7f}" for x, y in pts) + ")")

        yield ("MULTILINESTRING(" + ", ".join(rings) + ")") if rings else None
        pos += content_len


def _iter_shp_polylines_midpoint(path: Path) -> Iterator[Optional[tuple[float, float]]]:
    """Yield an interpolated (lat, lon) midpoint along the longest part of each PolyLine."""
    data = path.read_bytes()
    pos = 100
    total = len(data)
    while pos + 8 <= total:
        _, content_words = struct.unpack_from(">II", data, pos)
        pos += 8
        content_len = content_words * 2
        shape_type = struct.unpack_from("<I", data, pos)[0]
        if shape_type != 3:
            yield None
            pos += content_len
            continue

        num_parts, num_points = struct.unpack_from("<II", data, pos + 36)
        parts_off = pos + 44
        parts = list(struct.unpack_from(f"<{num_parts}I", data, parts_off))
        pts_off = parts_off + 4 * num_parts
        coords = struct.unpack_from(f"<{num_points * 2}d", data, pts_off)

        best_part: Optional[list[tuple[float, float]]] = None
        best_len = -1.0
        for idx, start in enumerate(parts):
            end = parts[idx + 1] if idx + 1 < num_parts else num_points
            if end - start < 2:
                continue
            # Shapefile stores (lon, lat); _line_midpoint_from_points expects (lat, lon)
            pts = [(coords[p * 2 + 1], coords[p * 2]) for p in range(start, end)]
            part_len = _polyline_length(pts)
            if part_len > best_len:
                best_len = part_len
                best_part = pts

        yield _line_midpoint_from_points(best_part) if best_part else None
        pos += content_len


def _load_romania_counties_temp_table(cursor) -> bool:
    """Populate a temp PostGIS table with Romania's ADM1 county polygons (if reachable)."""
    try:
        from app.scrapers.county_enricher import fetch_romania_county_geojson

        counties = fetch_romania_county_geojson()
        if not counties:
            return False
        cursor.execute(
            """
            CREATE TEMP TABLE _ro_counties (
                county_name VARCHAR(100) NOT NULL,
                geom GEOMETRY(Geometry, 4326) NOT NULL
            ) ON COMMIT DROP;
            """
        )
        execute_values(
            cursor,
            """
            INSERT INTO _ro_counties (county_name, geom)
            VALUES %s
            """,
            [(c["name"], json.dumps(c["geometry"])) for c in counties],
            template="(%s, ST_MakeValid(ST_SetSRID(ST_GeomFromGeoJSON(%s), 4326)))",
        )
        cursor.execute("CREATE INDEX ON _ro_counties USING GIST (geom);")
        cursor.execute("ANALYZE _ro_counties;")
        return True
    except Exception as exc:
        print(f"-> Megyehatár-szűrés kihagyva (geoBoundaries nem elérhető): {exc}")
        return False


def _run_cleanup_sql(cursor) -> None:
    if CLEANUP_SQL_PATH.exists():
        sql_text = CLEANUP_SQL_PATH.read_text(encoding="utf-8")
        # Strip explicit BEGIN;/COMMIT; since we already execute inside an open transaction
        statements = [
            line for line in sql_text.splitlines()
            if line.strip().upper() not in {"BEGIN;", "COMMIT;"}
        ]
        cursor.execute("\n".join(statements))


def sync_geofabrik_to_db(cache_dir: Path, refresh: bool = False) -> dict[str, int]:
    """Import/repair all Romania water polygons and waterways with exact in-water pins.

    - Water polygons (natural=water, landuse=reservoir, riverbank) store their exact
      MultiPolygon geometry in lakes.boundary and compute their pin coordinate via
      PostGIS ST_MaximumInscribedCircle (Pole of Inaccessibility) with ST_PointOnSurface
      fallback — guaranteeing 100% strictly in-water pins even for L-shaped/curved lakes.
    - Virtual stream/river segments whose midpoints fall inside any lake/reservoir
      polygon (named or unnamed) are filtered out before merging, preventing stray
      stream pins in the middle of lakes (e.g. Pârâul Roșu inside Lacul Roșu).
    - Shoreline fishing-pond pins without a polygon (leisure=fishing / osm_node) are
      snapped into their adjacent pond polygon within 150 m when unambiguous.
    """
    download_geofabrik_water_layers(cache_dir, refresh=refresh)

    water_recs = _read_dbf_records(cache_dir / "gis_osm_water_a_free_1.dbf")
    water_wkts = _iter_shp_polygons_wkt(cache_dir / "gis_osm_water_a_free_1.shp")

    all_lake_rows: list[tuple[str, Optional[str], str]] = []
    named_water_rows: list[tuple[int, str, str, str]] = []
    for rec, wkt in zip(water_recs, water_wkts):
        if not rec or not wkt:
            continue
        fclass = rec.get("fclass", "")
        name = rec.get("name", "").strip()
        osm_id_str = rec.get("osm_id", "")
        if fclass in LAKE_MASK_FCLASSES:
            all_lake_rows.append((fclass, name or None, wkt))
        if fclass in WATER_POLYGON_FCLASSES and name and osm_id_str.isdigit():
            named_water_rows.append((int(osm_id_str), fclass, name, wkt))

    ww_recs = _read_dbf_records(cache_dir / "gis_osm_waterways_free_1.dbf")
    ww_mids = _iter_shp_polylines_midpoint(cache_dir / "gis_osm_waterways_free_1.shp")

    waterway_rows: list[tuple[int, str, str, float, float]] = []
    for rec, mid in zip(ww_recs, ww_mids):
        if not rec or not mid:
            continue
        fclass = rec.get("fclass", "")
        name = rec.get("name", "").strip()
        osm_id_str = rec.get("osm_id", "")
        if fclass in WATERWAY_FCLASSES and name and osm_id_str.isdigit():
            lat, lon = mid
            waterway_rows.append((int(osm_id_str), fclass, name, lon, lat))

    print(
        f"-> Beolvasva: {len(named_water_rows)} nevesített vízpoligon, "
        f"{len(all_lake_rows)} összes tó/víztározó maszk-poligon, "
        f"{len(waterway_rows)} nevesített folyó/patak szakasz."
    )

    with get_db_connection() as conn:
        with conn:
            with conn.cursor() as cursor:
                has_counties = _load_romania_counties_temp_table(cursor)

                # 1. Load all water/reservoir polygons (named + unnamed) as a spatial mask
                cursor.execute(
                    """
                    CREATE TEMP TABLE _osm_all_lakes (
                        mask_id SERIAL PRIMARY KEY,
                        fclass TEXT NOT NULL,
                        name TEXT,
                        geom GEOMETRY(Geometry, 4326) NOT NULL
                    ) ON COMMIT DROP;
                    """
                )
                for i in range(0, len(all_lake_rows), 500):
                    batch = all_lake_rows[i : i + 500]
                    execute_values(
                        cursor,
                        """
                        WITH raw AS (
                            SELECT v.fclass, v.name, ST_GeomFromText(v.wkt, 4326) AS g
                            FROM (VALUES %s) AS v(fclass, name, wkt)
                        ),
                        built_raw AS (
                            SELECT fclass, name, g, ST_BuildArea(g) AS area_g
                            FROM raw
                        ),
                        cleaned AS (
                            SELECT
                                fclass,
                                name,
                                ST_Multi(
                                    ST_CollectionExtract(
                                        ST_MakeValid(
                                            CASE
                                                WHEN area_g IS NOT NULL AND NOT ST_IsEmpty(area_g)
                                                THEN area_g
                                                ELSE ST_BuildArea(ST_Node(g))
                                            END
                                        ),
                                        3
                                    )
                                ) AS built
                            FROM built_raw
                        )
                        INSERT INTO _osm_all_lakes (fclass, name, geom)
                        SELECT fclass, name, built
                        FROM cleaned
                        WHERE built IS NOT NULL AND NOT ST_IsEmpty(built);
                        """,
                        batch,
                    )
                cursor.execute("CREATE INDEX ON _osm_all_lakes USING GIST (geom);")
                cursor.execute("ANALYZE _osm_all_lakes;")

                # 2. Load named water polygons & merge adjacent split polygons of the same lake
                cursor.execute(
                    """
                    CREATE TEMP TABLE _osm_named_water (
                        osm_id BIGINT NOT NULL,
                        fclass TEXT NOT NULL,
                        name TEXT NOT NULL,
                        geom GEOMETRY(Geometry, 4326) NOT NULL
                    ) ON COMMIT DROP;
                    """
                )
                for i in range(0, len(named_water_rows), 400):
                    batch = named_water_rows[i : i + 400]
                    execute_values(
                        cursor,
                        """
                        WITH raw AS (
                            SELECT v.osm_id::bigint AS osm_id, v.fclass, v.name,
                                   ST_GeomFromText(v.wkt, 4326) AS g
                            FROM (VALUES %s) AS v(osm_id, fclass, name, wkt)
                        ),
                        built_raw AS (
                            SELECT osm_id, fclass, name, g, ST_BuildArea(g) AS area_g
                            FROM raw
                        ),
                        cleaned AS (
                            SELECT
                                osm_id,
                                fclass,
                                name,
                                ST_Multi(
                                    ST_CollectionExtract(
                                        ST_MakeValid(
                                            CASE
                                                WHEN area_g IS NOT NULL AND NOT ST_IsEmpty(area_g)
                                                THEN area_g
                                                ELSE ST_BuildArea(ST_Node(g))
                                            END
                                        ),
                                        3
                                    )
                                ) AS built
                            FROM built_raw
                        )
                        INSERT INTO _osm_named_water (osm_id, fclass, name, geom)
                        SELECT osm_id, fclass, name, built
                        FROM cleaned
                        WHERE built IS NOT NULL AND NOT ST_IsEmpty(built);
                        """,
                        batch,
                    )
                cursor.execute("CREATE INDEX ON _osm_named_water USING GIST (geom);")
                cursor.execute("ANALYZE _osm_named_water;")

                # Compute merged water bodies + Pole of Inaccessibility (ST_MaximumInscribedCircle)
                cursor.execute(
                    """
                    CREATE TEMP TABLE _osm_water_merged ON COMMIT DROP AS
                    WITH clustered AS (
                        SELECT
                            osm_id,
                            fclass,
                            name,
                            lower(btrim(name)) AS norm_name,
                            geom,
                            ST_Area(geom::geography) AS area_m2,
                            ST_ClusterDBSCAN(
                                ST_Transform(geom, 3857),
                                eps := 1000,
                                minpoints := 1
                            ) OVER (PARTITION BY lower(btrim(name))) AS cluster_id
                        FROM _osm_named_water
                    ),
                    grouped AS (
                        SELECT
                            (ARRAY_AGG(osm_id ORDER BY area_m2 DESC, osm_id ASC))[1] AS osm_id,
                            (ARRAY_AGG(name ORDER BY area_m2 DESC, osm_id ASC))[1] AS name,
                            ST_Multi(
                                ST_CollectionExtract(
                                    ST_MakeValid(ST_UnaryUnion(ST_Collect(geom))),
                                    3
                                )
                            ) AS merged_geom
                        FROM clustered
                        GROUP BY norm_name, cluster_id
                    ),
                    dedup_osm AS (
                        SELECT DISTINCT ON (osm_id)
                            osm_id,
                            name,
                            merged_geom
                        FROM grouped
                        WHERE merged_geom IS NOT NULL AND NOT ST_IsEmpty(merged_geom)
                        ORDER BY osm_id, ST_Area(merged_geom::geography) DESC
                    ),
                    with_mic AS (
                        SELECT
                            osm_id,
                            name,
                            merged_geom,
                            ST_Centroid(ST_Envelope(merged_geom))::geography AS bbox_center,
                            ST_Transform(
                                (ST_MaximumInscribedCircle(ST_Transform(merged_geom, 3857))).center,
                                4326
                            ) AS mic_pt
                        FROM dedup_osm
                    )
                    SELECT
                        osm_id,
                        name,
                        merged_geom,
                        merged_geom::geography AS boundary,
                        bbox_center,
                        COALESCE(
                            CASE
                                WHEN mic_pt IS NOT NULL AND ST_Covers(merged_geom, mic_pt)
                                THEN mic_pt
                                ELSE NULL
                            END,
                            ST_PointOnSurface(merged_geom)
                        ) AS pin_geom
                    FROM with_mic;
                    """
                )
                cursor.execute("CREATE INDEX ON _osm_water_merged USING GIST (merged_geom);")
                cursor.execute("CREATE INDEX ON _osm_water_merged USING GIST (pin_geom);")
                cursor.execute("ANALYZE _osm_water_merged;")

                # Drop foreign border-spillover water bodies outside Romania (~1.5-2 km border buffer)
                if has_counties:
                    cursor.execute(
                        """
                        DELETE FROM _osm_water_merged w
                        WHERE NOT EXISTS (
                            SELECT 1 FROM _ro_counties c
                            WHERE ST_DWithin(w.pin_geom, c.geom, 0.02)
                        );
                        """
                    )

                # 3. Upsert water polygons into lakes (preserving existing lake_id, descriptions, photos, owners)
                cursor.execute(
                    """
                    SELECT osm_id, name,
                           ST_AsEWKT(pin_geom) AS pin_wkt,
                           ST_AsEWKT(merged_geom) AS boundary_wkt,
                           ST_AsEWKT(bbox_center::geometry) AS bbox_wkt
                    FROM _osm_water_merged
                    ORDER BY osm_id;
                    """
                )
                water_candidates = cursor.fetchall()

                poly_updated = 0
                poly_inserted = 0
                update_poly_sql = """
                WITH candidate AS (
                    SELECT %s::bigint AS osm_id,
                           %s::text AS name,
                           ST_GeomFromEWKT(%s)::geography AS location,
                           ST_GeomFromEWKT(%s)::geography AS boundary,
                           ST_GeomFromEWKT(%s)::geography AS bbox_center
                )
                UPDATE lakes AS existing
                SET name = candidate.name,
                    location = candidate.location,
                    boundary = candidate.boundary,
                    osm_type = 'area',
                    osm_id = candidate.osm_id
                FROM candidate
                WHERE existing.lake_id = (
                    SELECT match.lake_id
                    FROM lakes AS match
                    WHERE (match.osm_type = 'area' AND match.osm_id = candidate.osm_id)
                       OR (
                            match.osm_type IN ('way', 'relation')
                            AND match.osm_id = candidate.osm_id
                            AND NOT EXISTS (
                                SELECT 1 FROM lakes conflict
                                WHERE conflict.osm_type = 'area' AND conflict.osm_id = candidate.osm_id
                            )
                       )
                       OR (
                            match.osm_type IS NULL
                            AND match.owner_id IS NULL
                            AND lower(btrim(match.name)) = lower(btrim(candidate.name))
                            AND (
                                ST_DWithin(match.location, candidate.bbox_center, 3500)
                                OR ST_DWithin(match.location, candidate.location, 3500)
                            )
                            AND NOT EXISTS (
                                SELECT 1 FROM lakes conflict
                                WHERE conflict.osm_type = 'area' AND conflict.osm_id = candidate.osm_id
                            )
                       )
                    ORDER BY
                        (match.osm_type = 'area' AND match.osm_id = candidate.osm_id) IS TRUE DESC,
                        (match.osm_id = candidate.osm_id) IS TRUE DESC,
                        ST_Distance(match.location, candidate.bbox_center) ASC,
                        (match.description IS NOT NULL AND btrim(match.description) <> '') DESC,
                        match.lake_id ASC
                    LIMIT 1
                )
                RETURNING existing.lake_id;
                """
                insert_poly_sql = """
                INSERT INTO lakes (name, location, boundary, osm_type, osm_id)
                VALUES (
                    %s,
                    ST_GeomFromEWKT(%s)::geography,
                    ST_GeomFromEWKT(%s)::geography,
                    'area',
                    %s
                );
                """
                for row in water_candidates:
                    cursor.execute(
                        update_poly_sql,
                        (
                            row["osm_id"],
                            row["name"],
                            row["pin_wkt"],
                            row["boundary_wkt"],
                            row["bbox_wkt"],
                        ),
                    )
                    if cursor.rowcount:
                        poly_updated += cursor.rowcount
                    else:
                        cursor.execute(
                            insert_poly_sql,
                            (row["name"], row["pin_wkt"], row["boundary_wkt"], row["osm_id"]),
                        )
                        poly_inserted += cursor.rowcount

                # 4. Snap remaining non-polygon legacy/node fishing ponds onto their nearby
                #    unnamed water polygon (within 150 m) so even shoreline POIs sit in water!
                cursor.execute(
                    """
                    WITH candidate_ponds AS (
                        SELECT DISTINCT ON (l.lake_id)
                            l.lake_id,
                            w.geom AS pond_geom
                        FROM lakes l
                        JOIN _osm_all_lakes w
                          ON ST_DWithin(l.location::geometry, w.geom, 0.0025)
                         AND ST_DWithin(l.location, w.geom::geography, 150)
                        WHERE l.owner_id IS NULL
                          AND l.boundary IS NULL
                          AND (l.osm_type IS NULL OR l.osm_type = 'node')
                          AND (
                              w.name IS NULL
                              OR lower(btrim(w.name)) = lower(btrim(l.name))
                          )
                          AND NOT EXISTS (
                              SELECT 1 FROM lakes claimed
                              WHERE claimed.lake_id <> l.lake_id
                                AND claimed.boundary IS NOT NULL
                                AND ST_Intersects(claimed.boundary::geometry, w.geom)
                                AND lower(btrim(claimed.name)) <> lower(btrim(l.name))
                          )
                        ORDER BY
                            l.lake_id,
                            ST_Covers(w.geom, l.location::geometry) DESC,
                            ST_Distance(l.location, w.geom::geography) ASC,
                            ST_Area(w.geom::geography) DESC
                    ),
                    computed AS (
                        SELECT
                            lake_id,
                            pond_geom,
                            ST_Transform(
                                (ST_MaximumInscribedCircle(ST_Transform(pond_geom, 3857))).center,
                                4326
                            ) AS mic_pt
                        FROM candidate_ponds
                    )
                    UPDATE lakes l
                    SET location = COALESCE(
                            CASE
                                WHEN c.mic_pt IS NOT NULL AND ST_Covers(c.pond_geom, c.mic_pt)
                                THEN c.mic_pt
                                ELSE NULL
                            END,
                            ST_PointOnSurface(c.pond_geom)
                        )::geography,
                        boundary = c.pond_geom::geography
                    FROM computed c
                    WHERE l.lake_id = c.lake_id;
                    """
                )
                ponds_snapped = cursor.rowcount

                # 5. Load waterway segments & filter out ALL segments falling inside any lake/reservoir
                cursor.execute(
                    """
                    CREATE TEMP TABLE _osm_waterway_raw (
                        osm_id BIGINT NOT NULL,
                        fclass TEXT NOT NULL,
                        name TEXT NOT NULL,
                        pt_geom GEOMETRY(Point, 4326) NOT NULL
                    ) ON COMMIT DROP;
                    """
                )
                for i in range(0, len(waterway_rows), 1000):
                    batch = waterway_rows[i : i + 1000]
                    execute_values(
                        cursor,
                        """
                        INSERT INTO _osm_waterway_raw (osm_id, fclass, name, pt_geom)
                        VALUES %s
                        """,
                        batch,
                        template="(%s, %s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326))",
                    )
                cursor.execute("CREATE INDEX ON _osm_waterway_raw USING GIST (pt_geom);")
                cursor.execute("ANALYZE _osm_waterway_raw;")

                # Remove dry-land non-water OSM nodes (tackle shops, offices, viewpoints, springs)
                # that aren't near any water polygon or waterway and carry no user/enriched data.
                cursor.execute(
                    """
                    DELETE FROM lakes l
                    WHERE l.owner_id IS NULL
                      AND l.boundary IS NULL
                      AND l.osm_type = 'node'
                      AND (l.description IS NULL OR btrim(l.description) = '')
                      AND NOT EXISTS (SELECT 1 FROM photos p WHERE p.lake_id = l.lake_id)
                      AND NOT EXISTS (SELECT 1 FROM favorites f WHERE f.lake_id = l.lake_id)
                      AND NOT EXISTS (SELECT 1 FROM reviews r WHERE r.lake_id = l.lake_id)
                      AND NOT EXISTS (
                          SELECT 1 FROM _osm_all_lakes w
                          WHERE ST_DWithin(l.location::geometry, w.geom, 0.0025)
                            AND ST_DWithin(l.location, w.geom::geography, 150)
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM _osm_waterway_raw ww
                          WHERE ST_DWithin(l.location::geometry, ww.pt_geom, 0.0025)
                            AND ST_DWithin(l.location, ww.pt_geom::geography, 150)
                      );
                    """
                )
                dry_nodes_removed = cursor.rowcount

                # Filter out every virtual stream/river segment inside a lake/reservoir polygon!
                cursor.execute(
                    """
                    DELETE FROM _osm_waterway_raw ww
                    WHERE EXISTS (
                        SELECT 1 FROM _osm_all_lakes lake
                        WHERE ST_Covers(lake.geom, ww.pt_geom)
                    )
                    OR EXISTS (
                        SELECT 1 FROM lakes existing_lake
                        WHERE existing_lake.boundary IS NOT NULL
                          AND ST_Intersects(existing_lake.boundary, ww.pt_geom::geography)
                          AND ST_Covers(existing_lake.boundary::geometry, ww.pt_geom)
                    );
                    """
                )
                in_lake_segments_filtered = cursor.rowcount

                # Drop foreign border-spillover waterway segments outside Romania
                if has_counties:
                    cursor.execute(
                        """
                        DELETE FROM _osm_waterway_raw ww
                        WHERE NOT EXISTS (
                            SELECT 1 FROM _ro_counties c
                            WHERE ST_DWithin(ww.pt_geom, c.geom, 0.02)
                        );
                        """
                    )

                # Merge remaining connected same-name waterway segments outside lakes
                cursor.execute(
                    """
                    CREATE TEMP TABLE _osm_waterway_merged ON COMMIT DROP AS
                    WITH clustered AS (
                        SELECT
                            osm_id,
                            name,
                            lower(btrim(name)) AS norm_name,
                            pt_geom,
                            ST_ClusterDBSCAN(
                                ST_Transform(pt_geom, 3857),
                                eps := 8500,
                                minpoints := 1
                            ) OVER (PARTITION BY lower(btrim(name))) AS cluster_id
                        FROM _osm_waterway_raw
                    ),
                    centroids AS (
                        SELECT
                            norm_name,
                            cluster_id,
                            ST_Centroid(ST_Collect(pt_geom))::geography AS centroid
                        FROM clustered
                        GROUP BY norm_name, cluster_id
                    ),
                    picked AS (
                        SELECT DISTINCT ON (c.norm_name, c.cluster_id)
                            c.osm_id,
                            c.name,
                            c.pt_geom
                        FROM clustered c
                        JOIN centroids cc
                          ON cc.norm_name = c.norm_name AND cc.cluster_id = c.cluster_id
                        ORDER BY
                            c.norm_name,
                            c.cluster_id,
                            ST_Distance(c.pt_geom::geography, cc.centroid) ASC,
                            c.osm_id ASC
                    )
                    SELECT DISTINCT ON (osm_id) osm_id, name, pt_geom
                    FROM picked
                    WHERE NOT EXISTS (
                        SELECT 1 FROM lakes poly
                        WHERE poly.boundary IS NOT NULL
                          AND lower(btrim(poly.name)) = lower(btrim(picked.name))
                          AND ST_DWithin(poly.location, picked.pt_geom::geography, 8500)
                    )
                    ORDER BY osm_id;
                    """
                )

                cursor.execute(
                    """
                    SELECT osm_id, name, ST_X(pt_geom) AS lon, ST_Y(pt_geom) AS lat
                    FROM _osm_waterway_merged
                    ORDER BY osm_id;
                    """
                )
                ww_candidates = cursor.fetchall()

                ww_updated = 0
                ww_inserted = 0
                update_ww_sql = """
                WITH candidate AS (
                    SELECT %s::bigint AS osm_id,
                           %s::text AS name,
                           ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography AS location
                )
                UPDATE lakes AS existing
                SET name = candidate.name,
                    location = candidate.location,
                    osm_type = 'way',
                    osm_id = candidate.osm_id
                FROM candidate
                WHERE existing.lake_id = (
                    SELECT match.lake_id
                    FROM lakes AS match
                    WHERE (match.osm_type = 'way' AND match.osm_id = candidate.osm_id)
                       OR (
                            match.osm_type = 'way'
                            AND match.owner_id IS NULL
                            AND match.boundary IS NULL
                            AND lower(btrim(match.name)) = lower(btrim(candidate.name))
                            AND ST_DWithin(match.location, candidate.location, 8500)
                            AND NOT EXISTS (
                                SELECT 1 FROM lakes conflict
                                WHERE conflict.osm_type = 'way' AND conflict.osm_id = candidate.osm_id
                            )
                       )
                    ORDER BY
                        (match.osm_type = 'way' AND match.osm_id = candidate.osm_id) IS TRUE DESC,
                        ST_Distance(match.location, candidate.location) ASC,
                        match.lake_id ASC
                    LIMIT 1
                )
                RETURNING existing.lake_id;
                """
                insert_ww_sql = """
                INSERT INTO lakes (name, location, osm_type, osm_id)
                VALUES (
                    %s,
                    ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography,
                    'way',
                    %s
                );
                """
                for row in ww_candidates:
                    cursor.execute(
                        update_ww_sql,
                        (row["osm_id"], row["name"], row["lon"], row["lat"]),
                    )
                    if cursor.rowcount:
                        ww_updated += cursor.rowcount
                    else:
                        cursor.execute(
                            insert_ww_sql,
                            (row["name"], row["lon"], row["lat"], row["osm_id"]),
                        )
                        ww_inserted += cursor.rowcount

                # 6. Final PostGIS cleanup: remove any remaining in-lake virtual streams
                #    (inside both named lakes and unnamed ponds) & duplicates
                cursor.execute("SELECT COUNT(*) AS cnt FROM lakes;")
                before_cleanup = cursor.fetchone()["cnt"]
                cursor.execute(
                    """
                    DELETE FROM lakes l
                    WHERE l.owner_id IS NULL
                      AND l.boundary IS NULL
                      AND l.osm_type = 'way'
                      AND EXISTS (
                          SELECT 1 FROM _osm_all_lakes mask
                          WHERE ST_Covers(mask.geom, l.location::geometry)
                      );
                    """
                )
                _run_cleanup_sql(cursor)
                cursor.execute("SELECT COUNT(*) AS cnt FROM lakes;")
                after_cleanup = cursor.fetchone()["cnt"]
                cleaned_up = before_cleanup - after_cleanup

                # 7. Fill missing counties for any newly inserted/repositioned rows
                counties_filled = 0
                if has_counties:
                    cursor.execute(
                        """
                        UPDATE lakes l
                        SET county = c.county_name
                        FROM _ro_counties c
                        WHERE (l.county IS NULL OR btrim(l.county) = '')
                          AND ST_Intersects(l.location::geometry, c.geom);
                        """
                    )
                    counties_filled = cursor.rowcount

    summary = {
        "poly_updated": poly_updated,
        "poly_inserted": poly_inserted,
        "ponds_snapped": ponds_snapped,
        "dry_nodes_removed": dry_nodes_removed,
        "in_lake_segments_filtered": in_lake_segments_filtered,
        "ww_updated": ww_updated,
        "ww_inserted": ww_inserted,
        "cleaned_up": cleaned_up,
        "counties_filled": counties_filled,
        "final_total": after_cleanup,
    }
    print(
        f"-> Poligonok: {poly_updated} frissítve, {poly_inserted} új, "
        f"{ponds_snapped} horgásztó pontosítva; "
        f"szárazföldi POI törölve: {dry_nodes_removed}; "
        f"tó belsejében lévő patakszakasz kiszűrve: {in_lake_segments_filtered}; "
        f"vízfolyások: {ww_updated} frissítve, {ww_inserted} új; "
        f"utótisztítás: {cleaned_up} törölve; "
        f"megye kitöltve: {counties_filled}; "
        f"végső rekordok: {after_cleanup}."
    )
    return summary


def save_lakes_to_db(lakes: list[dict[str, Any]]) -> int:
    """Upsert Overpass OSM features, computing ST_MaximumInscribedCircle for polygons."""
    if not lakes:
        print("Nincs menthető tóadat.")
        return 0

    update_sql = """
    WITH parsed_line AS (
        SELECT CASE WHEN %s IS NOT NULL THEN ST_GeomFromText(%s, 4326) ELSE NULL END AS g
    ),
    built_area AS (
        SELECT g, CASE WHEN g IS NOT NULL THEN ST_BuildArea(g) ELSE NULL END AS area_g
        FROM parsed_line
    ),
    raw_boundary AS (
        SELECT CASE
            WHEN g IS NOT NULL THEN
                ST_Multi(
                    ST_CollectionExtract(
                        ST_MakeValid(
                            CASE
                                WHEN area_g IS NOT NULL AND NOT ST_IsEmpty(area_g)
                                THEN area_g
                                ELSE ST_BuildArea(ST_Node(g))
                            END
                        ),
                        3
                    )
                )
            ELSE NULL
        END AS geom
        FROM built_area
    ),
    candidate AS (
        SELECT
            %s::text AS name,
            %s::text AS osm_type,
            %s::bigint AS osm_id,
            ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography AS fallback_location,
            CASE
                WHEN rb.geom IS NOT NULL AND NOT ST_IsEmpty(rb.geom) THEN rb.geom::geography
                ELSE NULL
            END AS boundary,
            CASE
                WHEN rb.geom IS NOT NULL AND NOT ST_IsEmpty(rb.geom) THEN
                    COALESCE(
                        CASE
                            WHEN ST_Covers(
                                rb.geom,
                                ST_Transform((ST_MaximumInscribedCircle(ST_Transform(rb.geom, 3857))).center, 4326)
                            )
                            THEN ST_Transform((ST_MaximumInscribedCircle(ST_Transform(rb.geom, 3857))).center, 4326)
                            ELSE NULL
                        END,
                        ST_PointOnSurface(rb.geom)
                    )::geography
                ELSE ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography
            END AS location
        FROM raw_boundary rb
    )
    UPDATE lakes AS existing
    SET name = candidate.name,
        location = candidate.location,
        boundary = COALESCE(candidate.boundary, existing.boundary),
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
                AND (
                    ST_DWithin(match.location, candidate.fallback_location, 2500)
                    OR ST_DWithin(match.location, candidate.location, 2500)
                )
           )
        ORDER BY
            (match.osm_type = candidate.osm_type AND match.osm_id = candidate.osm_id) IS TRUE DESC,
            ST_Distance(match.location, candidate.fallback_location) ASC
        LIMIT 1
    )
    RETURNING existing.lake_id;
    """
    insert_sql = """
    WITH parsed_line AS (
        SELECT CASE WHEN %s IS NOT NULL THEN ST_GeomFromText(%s, 4326) ELSE NULL END AS g
    ),
    built_area AS (
        SELECT g, CASE WHEN g IS NOT NULL THEN ST_BuildArea(g) ELSE NULL END AS area_g
        FROM parsed_line
    ),
    raw_boundary AS (
        SELECT CASE
            WHEN g IS NOT NULL THEN
                ST_Multi(
                    ST_CollectionExtract(
                        ST_MakeValid(
                            CASE
                                WHEN area_g IS NOT NULL AND NOT ST_IsEmpty(area_g)
                                THEN area_g
                                ELSE ST_BuildArea(ST_Node(g))
                            END
                        ),
                        3
                    )
                )
            ELSE NULL
        END AS geom
        FROM built_area
    )
    INSERT INTO lakes (name, location, boundary, osm_type, osm_id)
    SELECT
        %s,
        CASE
            WHEN rb.geom IS NOT NULL AND NOT ST_IsEmpty(rb.geom) THEN
                COALESCE(
                    CASE
                        WHEN ST_Covers(
                            rb.geom,
                            ST_Transform((ST_MaximumInscribedCircle(ST_Transform(rb.geom, 3857))).center, 4326)
                        )
                        THEN ST_Transform((ST_MaximumInscribedCircle(ST_Transform(rb.geom, 3857))).center, 4326)
                        ELSE NULL
                    END,
                    ST_PointOnSurface(rb.geom)
                )::geography
            ELSE ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography
        END,
        CASE
            WHEN rb.geom IS NOT NULL AND NOT ST_IsEmpty(rb.geom) THEN rb.geom::geography
            ELSE NULL
        END,
        %s,
        %s
    FROM raw_boundary rb;
    """

    with get_db_connection() as conn:
        with conn:
            with conn.cursor() as cursor:
                inserted_count = 0
                updated_count = 0
                for lake in lakes:
                    wkt = lake.get("boundary_wkt")
                    cursor.execute(
                        update_sql,
                        (
                            wkt,
                            wkt,
                            lake["name"],
                            lake.get("osm_type"),
                            lake.get("osm_id"),
                            lake["lon"],
                            lake["lat"],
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
                                wkt,
                                wkt,
                                lake["name"],
                                lake["lon"],
                                lake["lat"],
                                lake.get("osm_type"),
                                lake.get("osm_id"),
                            ),
                        )
                        inserted_count += cursor.rowcount

                _run_cleanup_sql(cursor)

        print(
            f"-> {inserted_count} új vízfelület mentve, "
            f"{updated_count} meglévő rekord frissítve."
        )
        return inserted_count + updated_count


def run_osm_import(
    source: str = "geofabrik",
    cache_dir: Optional[Path] = None,
    refresh: bool = False,
) -> None:
    if source == "overpass":
        lakes = fetch_all_romania_lakes()
        save_lakes_to_db(lakes)
        return

    target_dir = cache_dir or (Path(tempfile.gettempdir()) / "lakescout_geofabrik_ro")
    sync_geofabrik_to_db(target_dir, refresh=refresh)


def _parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Romániai OSM vízfelületek importálása és pontosítása PostGIS poligonokkal."
    )
    parser.add_argument(
        "--source",
        choices=("geofabrik", "overpass"),
        default="geofabrik",
        help="Adatforrás: geofabrik (gyors, megbízható alapértelmezett) vagy overpass.",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=None,
        help="Gyorsítótár mappa a letöltött Geofabrik vízrétegekhez.",
    )
    parser.add_argument(
        "--refresh",
        action="store_true",
        help="Geofabrik fájlok újbóli letöltése akkor is, ha már léteznek a gyorsítótárban.",
    )
    return parser.parse_args()


if __name__ == "__main__":
    args = _parse_args()
    try:
        run_osm_import(
            source=args.source,
            cache_dir=args.cache_dir,
            refresh=args.refresh,
        )
    finally:
        close_db_pool()
