from typing import Any, Optional

from app.db.database import get_db_connection
from app.schemas.lake import LakeCreate, LakeUpdate


def _normalize_price(lake: dict[str, Any]) -> dict[str, Any]:
    if lake.get("price_per_day") is not None:
        lake["price_per_day"] = float(lake["price_per_day"])
    return lake


def list_lakes(
    bounds: Optional[tuple[float, float, float, float]] = None,
) -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            outer_predicate = ""
            duplicate_predicate = ""
            parameters: list[Any] = []

            if bounds is not None:
                min_lat, min_lon, max_lat, max_lon = bounds
                if min_lon < max_lon:
                    outer_predicate = """
                    ST_Intersects(
                        lake.location,
                        ST_MakeEnvelope(%s, %s, %s, %s, 4326)::geography
                    )
                    """
                    duplicate_predicate = """
                    ST_Intersects(
                        duplicate.location,
                        ST_MakeEnvelope(%s, %s, %s, %s, 4326)::geography
                    )
                    """
                    envelope_parameters = (min_lon, min_lat, max_lon, max_lat)
                else:
                    outer_predicate = """
                    (
                        ST_Intersects(
                            lake.location,
                            ST_MakeEnvelope(%s, %s, 180, %s, 4326)::geography
                        )
                        OR ST_Intersects(
                            lake.location,
                            ST_MakeEnvelope(-180, %s, %s, %s, 4326)::geography
                        )
                    )
                    """
                    duplicate_predicate = """
                    (
                        ST_Intersects(
                            duplicate.location,
                            ST_MakeEnvelope(%s, %s, 180, %s, 4326)::geography
                        )
                        OR ST_Intersects(
                            duplicate.location,
                            ST_MakeEnvelope(-180, %s, %s, %s, 4326)::geography
                        )
                    )
                    """
                    envelope_parameters = (
                        min_lon,
                        min_lat,
                        max_lat,
                        min_lat,
                        max_lon,
                        max_lat,
                    )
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


def search_lakes(search_term: str) -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT
                    lake.lake_id, lake.name,
                    ST_Y(lake.location::geometry) AS lat,
                    ST_X(lake.location::geometry) AS lon
                FROM lakes AS lake
                WHERE lake.name ILIKE %s
                  AND NOT EXISTS (
                    SELECT 1
                    FROM lakes AS duplicate
                    WHERE duplicate.lake_id > lake.lake_id
                      AND lower(btrim(duplicate.name)) = lower(btrim(lake.name))
                      AND ST_DWithin(duplicate.location, lake.location, 1000)
                  )
                ORDER BY
                    CASE
                        WHEN lower(btrim(lake.name)) = lower(btrim(%s)) THEN 0
                        WHEN lower(btrim(lake.name)) LIKE lower(btrim(%s)) THEN 1
                        ELSE 2
                    END,
                    lake.name
                LIMIT 20;
                """,
                (f"%{search_term}%", search_term, f"{search_term}%"),
            )
            return [dict(row) for row in cursor.fetchall()]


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
            return _normalize_price(dict(lake))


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


def update_lake(lake_id: int, data: LakeUpdate) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            UPDATE lakes
            SET
                name = COALESCE(%s, name),
                description = COALESCE(%s, description),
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
