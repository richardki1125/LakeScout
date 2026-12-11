from math import floor
from typing import Any, Optional

from app.db.database import get_db_connection
from app.schemas.lake import LakeCreate, LakeUpdate

MAX_UNCLUSTERED_MARKERS = 400
NO_CLUSTER_MIN_ZOOM = 14.5


def _normalize_price(lake: dict[str, Any]) -> dict[str, Any]:
    if lake.get("price_per_day") is not None:
        lake["price_per_day"] = float(lake["price_per_day"])
    return lake


def cluster_cell_size(zoom: float) -> Optional[float]:
    """Return geographic grid cell size (in degrees) for the given zoom level.

    Returns None when the user is zoomed in closely enough that every water body
    should be rendered as an individual marker.
    """
    if zoom >= NO_CLUSTER_MIN_ZOOM:
        return None
    if zoom >= 13.5:
        return 0.004
    if zoom >= 12.0:
        return 0.012
    if zoom >= 11.0:
        return 0.05
    if zoom >= 10.0:
        return 0.10
    if zoom >= 9.0:
        return 0.20
    if zoom >= 7.5:
        return 0.45
    if zoom >= 6.0:
        return 0.85
    return 1.60


def _build_viewport_predicate(
    alias: str, bounds: tuple[float, float, float, float]
) -> tuple[str, tuple[float, ...]]:
    min_lat, min_lon, max_lat, max_lon = bounds
    if min_lon < max_lon:
        predicate = f"""
        ST_Intersects(
            {alias}.location,
            ST_MakeEnvelope(%s, %s, %s, %s, 4326)::geography
        )
        """
        return predicate, (min_lon, min_lat, max_lon, max_lat)

    predicate = f"""
    (
        ST_Intersects(
            {alias}.location,
            ST_MakeEnvelope(%s, %s, 180, %s, 4326)::geography
        )
        OR ST_Intersects(
            {alias}.location,
            ST_MakeEnvelope(-180, %s, %s, %s, 4326)::geography
        )
    )
    """
    return predicate, (min_lon, min_lat, max_lat, min_lat, max_lon, max_lat)


def list_lakes(
    bounds: Optional[tuple[float, float, float, float]] = None,
) -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            outer_predicate = ""
            duplicate_predicate = ""
            parameters: list[Any] = []

            if bounds is not None:
                outer_predicate, envelope_parameters = _build_viewport_predicate(
                    "lake", bounds
                )
                duplicate_predicate, _ = _build_viewport_predicate("duplicate", bounds)
                parameters.extend(envelope_parameters)

            duplicate_viewport_filter = (
                f"AND {duplicate_predicate}" if duplicate_predicate else ""
            )
            if duplicate_predicate:
                parameters.extend(envelope_parameters)

            query = f"""
            SELECT
                lake.lake_id, lake.name, lake.description, lake.county,
                lake.nearest_settlement, lake.price_per_day, lake.fish_types,
                lake.contact_phone, lake.rules, lake.owner_id,
                ST_Y(lake.location::geometry) AS lat,
                ST_X(lake.location::geometry) AS lon
            FROM lakes AS lake
            {"WHERE " + outer_predicate if outer_predicate else ""}
            {"AND" if outer_predicate else "WHERE"} NOT EXISTS (
                SELECT 1
                FROM lakes AS duplicate
                WHERE duplicate.lake_id > lake.lake_id
                  AND lower(btrim(duplicate.name)) = lower(btrim(lake.name))
                  AND ST_DWithin(duplicate.location, lake.location, 1000)
                  {duplicate_viewport_filter}
            )
            ORDER BY lake.lake_id DESC;
            """
            cursor.execute(query, parameters)
            lakes = cursor.fetchall()
            return [_normalize_price(dict(lake)) for lake in lakes]


def list_map_items(
    bounds: tuple[float, float, float, float],
    zoom: float,
) -> dict[str, Any]:
    """Return zoom-adaptive map items (PostGIS grid clusters or individual lakes)."""
    cell_size = cluster_cell_size(zoom)
    viewport_predicate, envelope_parameters = _build_viewport_predicate("lake", bounds)

    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            if cell_size is None:
                # Very close zoom: show individual deduplicated water bodies directly.
                duplicate_predicate, _ = _build_viewport_predicate("duplicate", bounds)
                query = f"""
                SELECT
                    lake.lake_id,
                    lake.name,
                    lake.county,
                    lake.price_per_day,
                    lake.owner_id,
                    ST_Y(lake.location::geometry) AS lat,
                    ST_X(lake.location::geometry) AS lon
                FROM lakes AS lake
                WHERE {viewport_predicate}
                  AND NOT EXISTS (
                    SELECT 1
                    FROM lakes AS duplicate
                    WHERE duplicate.lake_id > lake.lake_id
                      AND lower(btrim(duplicate.name)) = lower(btrim(lake.name))
                      AND ST_DWithin(duplicate.location, lake.location, 1000)
                      AND {duplicate_predicate}
                  )
                ORDER BY (lake.owner_id IS NOT NULL) DESC, lake.lake_id DESC
                LIMIT %s;
                """
                params = (*envelope_parameters, *envelope_parameters, MAX_UNCLUSTERED_MARKERS)
                cursor.execute(query, params)
                rows = cursor.fetchall()

                items = []
                for row in rows:
                    price = (
                        float(row["price_per_day"])
                        if row.get("price_per_day") is not None
                        else None
                    )
                    items.append(
                        {
                            "type": "lake",
                            "id": f"lake:{row['lake_id']}",
                            "lake_id": row["lake_id"],
                            "name": row["name"],
                            "county": row.get("county"),
                            "price_per_day": price,
                            "owner_id": row.get("owner_id"),
                            "count": 1,
                            "lat": float(row["lat"]),
                            "lon": float(row["lon"]),
                        }
                    )
                return {
                    "zoom": zoom,
                    "total_count": len(items),
                    "items": items,
                }

            # Clustered zoom levels: deduplicate near-identical named entries in a fast
            # O(N log N) pass, then aggregate into geographic grid cells.
            zoom_bucket = floor(zoom)
            query = f"""
            WITH viewport_lakes AS (
                SELECT DISTINCT ON (
                    lower(btrim(lake.name)),
                    FLOOR(ST_X(lake.location::geometry) / 0.01),
                    FLOOR(ST_Y(lake.location::geometry) / 0.01)
                )
                    lake.lake_id,
                    lake.name,
                    lake.county,
                    lake.price_per_day,
                    lake.owner_id,
                    ST_Y(lake.location::geometry) AS lat,
                    ST_X(lake.location::geometry) AS lon
                FROM lakes AS lake
                WHERE {viewport_predicate}
                ORDER BY
                    lower(btrim(lake.name)),
                    FLOOR(ST_X(lake.location::geometry) / 0.01),
                    FLOOR(ST_Y(lake.location::geometry) / 0.01),
                    lake.lake_id DESC
            ),
            clustered AS (
                SELECT
                    FLOOR(lon / %s)::bigint AS cell_x,
                    FLOOR(lat / %s)::bigint AS cell_y,
                    COUNT(*)::int AS item_count,
                    AVG(lat) AS center_lat,
                    AVG(lon) AS center_lon,
                    MIN(lat) AS min_lat,
                    MIN(lon) AS min_lon,
                    MAX(lat) AS max_lat,
                    MAX(lon) AS max_lon,
                    MIN(lake_id) AS single_lake_id,
                    MIN(name) AS single_name,
                    MIN(county) AS single_county,
                    MIN(price_per_day) AS single_price,
                    MIN(owner_id) AS single_owner_id
                FROM viewport_lakes
                GROUP BY cell_x, cell_y
            )
            SELECT
                cell_x, cell_y, item_count,
                center_lat, center_lon,
                min_lat, min_lon, max_lat, max_lon,
                single_lake_id, single_name, single_county, single_price, single_owner_id
            FROM clustered
            ORDER BY item_count DESC, cell_x, cell_y
            LIMIT 250;
            """
            params = (*envelope_parameters, cell_size, cell_size)
            cursor.execute(query, params)
            rows = cursor.fetchall()

            items = []
            total_count = 0
            for row in rows:
                count = int(row["item_count"])
                total_count += count
                if count == 1:
                    price = (
                        float(row["single_price"])
                        if row.get("single_price") is not None
                        else None
                    )
                    items.append(
                        {
                            "type": "lake",
                            "id": f"lake:{row['single_lake_id']}",
                            "lake_id": row["single_lake_id"],
                            "name": row["single_name"],
                            "county": row.get("single_county"),
                            "price_per_day": price,
                            "owner_id": row.get("single_owner_id"),
                            "count": 1,
                            "lat": float(row["center_lat"]),
                            "lon": float(row["center_lon"]),
                        }
                    )
                else:
                    items.append(
                        {
                            "type": "cluster",
                            "id": f"cluster:{zoom_bucket}:{row['cell_x']}:{row['cell_y']}",
                            "count": count,
                            "lat": float(row["center_lat"]),
                            "lon": float(row["center_lon"]),
                            "min_lat": float(row["min_lat"]),
                            "min_lon": float(row["min_lon"]),
                            "max_lat": float(row["max_lat"]),
                            "max_lon": float(row["max_lon"]),
                        }
                    )

            return {
                "zoom": zoom,
                "total_count": total_count,
                "items": items,
            }


def search_lakes(search_term: str) -> list[dict[str, Any]]:
    # Accent-insensitive normalization in SQL (supports Romanian & Hungarian diacritics
    # without requiring the PostgreSQL unaccent extension).
    accent_from = "ăâîșşțţáéíóöőúüű"
    accent_to = "aaissttaeiooouuu"
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                WITH norm_query AS (
                    SELECT translate(lower(btrim(%s)), %s, %s) AS q
                ),
                deduped AS (
                    SELECT DISTINCT ON (
                        lower(btrim(lake.name)),
                        lower(COALESCE(btrim(lake.county), ''))
                    )
                        lake.lake_id,
                        lake.name,
                        lake.county,
                        lake.nearest_settlement,
                        lake.price_per_day,
                        lake.owner_id,
                        (lake.description IS NOT NULL AND btrim(lake.description) <> '') AS has_desc,
                        ST_Y(lake.location::geometry) AS lat,
                        ST_X(lake.location::geometry) AS lon
                    FROM lakes AS lake
                    CROSS JOIN norm_query
                    WHERE translate(lower(lake.name), %s, %s) LIKE ('%%' || norm_query.q || '%%')
                    ORDER BY
                        lower(btrim(lake.name)),
                        lower(COALESCE(btrim(lake.county), '')),
                        (lake.owner_id IS NOT NULL) DESC,
                        (lake.description IS NOT NULL AND btrim(lake.description) <> '') DESC,
                        lake.lake_id ASC
                )
                SELECT
                    d.lake_id,
                    d.name,
                    d.county,
                    d.nearest_settlement,
                    d.price_per_day,
                    d.owner_id,
                    d.lat,
                    d.lon
                FROM deduped AS d
                CROSS JOIN norm_query
                ORDER BY
                    CASE
                        WHEN translate(lower(btrim(d.name)), %s, %s) = norm_query.q THEN 0
                        WHEN translate(lower(btrim(d.name)), %s, %s) LIKE (norm_query.q || '%%') THEN 1
                        WHEN translate(lower(btrim(d.name)), %s, %s) LIKE ('%% ' || norm_query.q || '%%') THEN 2
                        ELSE 3
                    END,
                    d.has_desc DESC,
                    length(d.name),
                    d.name,
                    d.county NULLS LAST
                LIMIT 20;
                """,
                (
                    search_term,
                    accent_from,
                    accent_to,
                    accent_from,
                    accent_to,
                    accent_from,
                    accent_to,
                    accent_from,
                    accent_to,
                    accent_from,
                    accent_to,
                ),
            )
            return [_normalize_price(dict(row)) for row in cursor.fetchall()]


def get_lake_by_id(lake_id: int) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            SELECT
                l.lake_id, l.name, l.description, l.county, l.nearest_settlement,
                l.price_per_day, l.fish_types, l.contact_phone, l.rules, l.owner_id,
                u.username AS owner_username,
                ST_Y(l.location::geometry) AS lat,
                ST_X(l.location::geometry) AS lon
            FROM lakes l
            LEFT JOIN users u ON l.owner_id = u.user_id
            WHERE l.lake_id = %s;
            """
            cursor.execute(query, (lake_id,))
            lake = cursor.fetchone()
            if not lake:
                return None

            cursor.execute(
                """
                SELECT photo_id, photo_url, caption
                FROM photos
                WHERE lake_id = %s AND is_approved = TRUE
                ORDER BY photo_id ASC
                LIMIT 10;
                """,
                (lake_id,),
            )
            photos = [dict(row) for row in cursor.fetchall()]

            result = _normalize_price(dict(lake))
            result["photos"] = photos
            result["primary_photo_url"] = photos[0]["photo_url"] if photos else None
            return result


def add_lake_photo(
    lake_id: int,
    photo_url: str,
    caption: Optional[str],
    user_id: Optional[int],
) -> dict[str, Any]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                INSERT INTO photos (lake_id, user_id, photo_url, caption, is_approved)
                VALUES (%s, %s, %s, %s, TRUE)
                RETURNING photo_id, lake_id, photo_url, caption;
                """,
                (lake_id, user_id, photo_url, caption),
            )
            photo = dict(cursor.fetchone())
            conn.commit()
            return photo


def delete_lake_photo(lake_id: int, photo_id: int) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                "DELETE FROM photos WHERE lake_id = %s AND photo_id = %s;",
                (lake_id, photo_id),
            )
            deleted = cursor.rowcount > 0
            if deleted:
                conn.commit()
            return deleted


def create_lake(lake: LakeCreate) -> int:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            INSERT INTO lakes (
                name, description, county, nearest_settlement, price_per_day,
                fish_types, contact_phone, rules, owner_id, location
            )
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography)
            RETURNING lake_id;
            """
            cursor.execute(
                query,
                (
                    lake.name,
                    lake.description,
                    lake.county,
                    lake.nearest_settlement,
                    lake.price_per_day,
                    lake.fish_types,
                    lake.contact_phone,
                    lake.rules,
                    lake.owner_id,
                    lake.lon,
                    lake.lat,
                ),
            )
            new_id = cursor.fetchone()["lake_id"]
            conn.commit()
            return new_id


def list_lakes_by_owner(owner_id: int) -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT
                    lake_id, name, description, county, nearest_settlement,
                    price_per_day, fish_types, contact_phone, rules, owner_id,
                    ST_Y(location::geometry) AS lat,
                    ST_X(location::geometry) AS lon
                FROM lakes
                WHERE owner_id = %s
                ORDER BY lake_id DESC;
                """,
                (owner_id,),
            )
            return [_normalize_price(dict(row)) for row in cursor.fetchall()]


def update_lake(lake_id: int, data: LakeUpdate) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            UPDATE lakes
            SET
                name = COALESCE(%s, name),
                description = COALESCE(%s, description),
                county = COALESCE(%s, county),
                nearest_settlement = COALESCE(%s, nearest_settlement),
                price_per_day = COALESCE(%s, price_per_day),
                fish_types = COALESCE(%s, fish_types),
                contact_phone = COALESCE(%s, contact_phone),
                rules = COALESCE(%s, rules),
                owner_id = COALESCE(%s, owner_id)
            WHERE lake_id = %s;
            """
            cursor.execute(
                query,
                (
                    data.name,
                    data.description,
                    data.county,
                    data.nearest_settlement,
                    data.price_per_day,
                    data.fish_types,
                    data.contact_phone,
                    data.rules,
                    data.owner_id,
                    lake_id,
                ),
            )
            updated = cursor.rowcount > 0
            if updated:
                conn.commit()
            return updated


def delete_lake(lake_id: int) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute("DELETE FROM lakes WHERE lake_id = %s;", (lake_id,))
            deleted = cursor.rowcount > 0
            if deleted:
                conn.commit()
            return deleted
