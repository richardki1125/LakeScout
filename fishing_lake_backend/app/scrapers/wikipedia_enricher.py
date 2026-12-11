import argparse
from math import cos, radians, sqrt
import re
import time
import unicodedata
from typing import Any, Optional

import requests

from app.db.database import close_db_pool, get_db_connection

MAX_LAKE_WIKI_DISTANCE_KM = 35.0

HEADERS = {"User-Agent": "LakeScout/1.0 (academic_project; https://github.com/richardki1125/LakeScout)"}
WIKI_API = {
    "ro": "https://ro.wikipedia.org/w/api.php",
    "hu": "https://hu.wikipedia.org/w/api.php",
}

GENERIC_WATER_WORDS = {
    "lac",
    "lacul",
    "lacuri",
    "balta",
    "balti",
    "baraj",
    "barajul",
    "iaz",
    "iazul",
    "rau",
    "raul",
    "parau",
    "paraul",
    "valea",
    "acumulare",
    "acumularea",
    "helesteu",
    "to",
    "tava",
    "viztarozo",
    "folyo",
    "patak",
    "csatorna",
    "de",
    "din",
    "la",
    "cu",
    "si",
    "a",
    "az",
    "i",
    "ii",
    "iii",
}

WATER_EXTRACT_KEYWORDS = (
    "lac ",
    "lacul ",
    "râu",
    "râul",
    "pârâu",
    "fluviu",
    "baraj",
    "acumulare",
    "baltă",
    "iaz",
    "afluent",
    "curs de apă",
    "bazin hidrografic",
    "tó",
    "tava",
    "víztározó",
    "folyó",
    "patak",
    "mellékfolyó",
    "vízfolyás",
    "vízfelület",
    "krátertó",
    "gyűjtőtó",
    "halastó",
)

BAD_IMAGE_SUBSTRINGS = (
    ".svg",
    "flag_of_",
    "coat_of_arms",
    "stema_",
    "locator_map",
    "location_map",
    "harta_",
    "blank_map",
    "icon",
    "logo",
)


def normalize_text(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text.lower())
    without_accents = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    cleaned = re.sub(r"[^a-z0-9\s]", " ", without_accents)
    return re.sub(r"\s+", " ", cleaned).strip()


def significant_tokens(name: str) -> set[str]:
    tokens = {
        tok
        for tok in normalize_text(name).split()
        if len(tok) >= 3 and tok not in GENERIC_WATER_WORDS
    }
    if tokens:
        return tokens
    return {tok for tok in normalize_text(name).split() if len(tok) >= 2}


def titles_match(lake_name: str, wiki_title: str) -> bool:
    lake_norm = normalize_text(lake_name)
    title_norm = normalize_text(wiki_title)
    if not lake_norm or not title_norm:
        return False
    if lake_norm == title_norm:
        return True

    lake_tokens = significant_tokens(lake_name)
    title_tokens = significant_tokens(wiki_title)
    if not lake_tokens or not title_tokens:
        return False

    overlap = lake_tokens & title_tokens
    if not overlap:
        return False

    # Require every core token of the lake name to appear in the article title
    # (prevents matching a nearby village when only a generic word matches).
    return lake_tokens.issubset(title_tokens) or (
        len(overlap) >= 2 and len(overlap) / len(lake_tokens) >= 0.75
    )


def is_water_article(title: str, extract: str) -> bool:
    combined = f"{title} {extract}".lower()
    return any(keyword in combined for keyword in WATER_EXTRACT_KEYWORDS)


def is_usable_photo_url(url: Optional[str]) -> bool:
    if not url:
        return False
    lowered = url.lower()
    return not any(bad in lowered for bad in BAD_IMAGE_SUBSTRINGS)


def clean_extract(extract: Optional[str], max_chars: int = 420) -> Optional[str]:
    if not extract:
        return None
    text = re.sub(r"\s+", " ", extract).strip()
    if not text:
        return None
    if len(text) <= max_chars:
        return text
    truncated = text[: max_chars - 1].rsplit(" ", 1)[0].rstrip(" ,;:")
    return f"{truncated}…"


def _wiki_get(session: requests.Session, lang: str, params: dict[str, Any]) -> dict[str, Any]:
    full_params = {"format": "json", "formatversion": 2, **params}
    resp = session.get(WIKI_API[lang], params=full_params, headers=HEADERS, timeout=12)
    resp.raise_for_status()
    return resp.json()


def _approx_distance_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    mean_lat = radians((lat1 + lat2) / 2.0)
    dx = (lon2 - lon1) * 111.32 * cos(mean_lat)
    dy = (lat2 - lat1) * 110.57
    return sqrt(dx * dx + dy * dy)


def _fetch_page_details(
    session: requests.Session,
    lang: str,
    title: str,
    include_hu_langlink: bool = False,
) -> Optional[dict[str, Any]]:
    props = (
        "extracts|pageimages|coordinates|langlinks"
        if include_hu_langlink
        else "extracts|pageimages|coordinates"
    )
    params: dict[str, Any] = {
        "action": "query",
        "titles": title,
        "redirects": 1,
        "prop": props,
        "exintro": 1,
        "explaintext": 1,
        "exsentences": 3,
        "piprop": "thumbnail",
        "pithumbsize": 900,
    }
    if include_hu_langlink:
        params["lllang"] = "hu"

    data = _wiki_get(session, lang, params)
    pages = data.get("query", {}).get("pages", [])
    if not pages or pages[0].get("missing"):
        return None
    page = pages[0]
    extract = clean_extract(page.get("extract"))
    thumb = page.get("thumbnail", {}).get("source")
    if not is_usable_photo_url(thumb):
        thumb = None
    coords = page.get("coordinates", [])
    wiki_lat = coords[0].get("lat") if coords else None
    wiki_lon = coords[0].get("lon") if coords else None
    hu_title = None
    for ll in page.get("langlinks", []):
        if ll.get("lang") == "hu" and ll.get("title"):
            hu_title = ll["title"]
            break
    return {
        "title": page.get("title", title),
        "extract": extract,
        "photo_url": thumb,
        "wiki_lat": wiki_lat,
        "wiki_lon": wiki_lon,
        "hu_title": hu_title,
        "lang": lang,
    }


def _is_coordinate_compatible(
    candidate: dict[str, Any],
    lat: float,
    lon: float,
) -> bool:
    wiki_lat = candidate.get("wiki_lat")
    wiki_lon = candidate.get("wiki_lon")
    if wiki_lat is None or wiki_lon is None:
        return True
    extract_lower = f"{candidate.get('title', '')} {candidate.get('extract', '')}".lower()
    is_major_river = any(
        kw in extract_lower for kw in ("râu", "fluviu", "folyó", "afluent", "mellékfolyó")
    )
    max_km = 250.0 if is_major_river else MAX_LAKE_WIKI_DISTANCE_KM
    return _approx_distance_km(lat, lon, float(wiki_lat), float(wiki_lon)) <= max_km


def _find_wiki_title_by_geosearch(
    session: requests.Session,
    lang: str,
    name: str,
    lat: float,
    lon: float,
) -> Optional[str]:
    data = _wiki_get(
        session,
        lang,
        {
            "action": "query",
            "list": "geosearch",
            "gscoord": f"{lat:.5f}|{lon:.5f}",
            "gsradius": 3500,
            "gslimit": 10,
        },
    )
    for item in data.get("query", {}).get("geosearch", []):
        title = item.get("title", "")
        if titles_match(name, title):
            return title
    return None


def _find_wiki_title_by_search(
    session: requests.Session,
    lang: str,
    name: str,
) -> Optional[str]:
    queries = [name]
    norm = normalize_text(name)
    if lang == "ro" and not any(
        norm.startswith(prefix)
        for prefix in ("lac", "balta", "baraj", "raul", "rau", "paraul", "iaz")
    ):
        queries.extend([f"Lacul {name}", f"Râul {name}"])

    for query in queries:
        data = _wiki_get(
            session,
            lang,
            {
                "action": "query",
                "list": "search",
                "srsearch": query,
                "srlimit": 5,
            },
        )
        for hit in data.get("query", {}).get("search", []):
            title = hit.get("title", "")
            if titles_match(name, title):
                return title
    return None


def lookup_water_enrichment(
    session: requests.Session,
    name: str,
    lat: float,
    lon: float,
) -> Optional[dict[str, Any]]:
    """Find a verified Wikipedia description (HU preferred, RO fallback) and photo URL."""
    matched_ro: Optional[dict[str, Any]] = None
    matched_hu: Optional[dict[str, Any]] = None

    # 1. Try Romanian Wikipedia (matches Romanian OSM names best), geosearch first then search
    ro_title = _find_wiki_title_by_geosearch(session, "ro", name, lat, lon)
    if not ro_title:
        ro_title = _find_wiki_title_by_search(session, "ro", name)

    if ro_title:
        candidate = _fetch_page_details(session, "ro", ro_title, include_hu_langlink=True)
        if (
            candidate
            and candidate.get("extract")
            and is_water_article(candidate["title"], candidate["extract"])
            and _is_coordinate_compatible(candidate, lat, lon)
        ):
            matched_ro = candidate
            if candidate.get("hu_title"):
                hu_linked = _fetch_page_details(
                    session, "hu", candidate["hu_title"], include_hu_langlink=False
                )
                if hu_linked and hu_linked.get("extract"):
                    matched_hu = hu_linked

    # 2. If no Hungarian article found via langlink, also check Hungarian Wikipedia directly
    if matched_hu is None:
        hu_title = _find_wiki_title_by_geosearch(session, "hu", name, lat, lon)
        if not hu_title and matched_ro is None:
            hu_title = _find_wiki_title_by_search(session, "hu", name)
        if hu_title:
            candidate = _fetch_page_details(session, "hu", hu_title, include_hu_langlink=False)
            if (
                candidate
                and candidate.get("extract")
                and is_water_article(candidate["title"], candidate["extract"])
                and _is_coordinate_compatible(candidate, lat, lon)
            ):
                matched_hu = candidate

    if not matched_hu and not matched_ro:
        return None

    description = (matched_hu or {}).get("extract") or (matched_ro or {}).get("extract")
    photo_url = (matched_hu or {}).get("photo_url") or (matched_ro or {}).get("photo_url")
    source_title = (matched_hu or matched_ro)["title"]
    source_lang = "hu" if matched_hu else "ro"

    if not description and not photo_url:
        return None

    return {
        "description": description,
        "photo_url": photo_url,
        "caption": f"{source_title} (Forrás: Wikipedia / Wikimedia Commons)",
        "source_lang": source_lang,
    }


def fetch_candidate_water_groups(
    limit: int = 60,
    specific_names: Optional[list[str]] = None,
) -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            if specific_names:
                patterns = [f"%{n.strip()}%" for n in specific_names if n.strip()]
                cursor.execute(
                    """
                    WITH clustered AS (
                        SELECT
                            l.lake_id,
                            l.name,
                            ST_Y(l.location::geometry) AS lat,
                            ST_X(l.location::geometry) AS lon,
                            ST_ClusterDBSCAN(
                                ST_Transform(l.location::geometry, 3857),
                                eps := 12000,
                                minpoints := 1
                            ) OVER (PARTITION BY lower(btrim(l.name))) AS cid
                        FROM lakes l
                        WHERE l.name ILIKE ANY (%s)
                    )
                    SELECT
                        MIN(name) AS name,
                        AVG(lat) AS lat,
                        AVG(lon) AS lon,
                        ARRAY_AGG(lake_id ORDER BY lake_id) AS lake_ids,
                        COUNT(*)::int AS segment_count
                    FROM clustered
                    GROUP BY lower(btrim(name)), cid
                    ORDER BY segment_count DESC, MIN(name)
                    LIMIT %s;
                    """,
                    (patterns, limit),
                )
            else:
                # Prioritize named lakes/reservoirs and distinct spatial water bodies
                # that still lack either a description or a photo.
                cursor.execute(
                    """
                    WITH unenriched AS (
                        SELECT
                            l.lake_id,
                            l.name,
                            ST_Y(l.location::geometry) AS lat,
                            ST_X(l.location::geometry) AS lon,
                            ST_ClusterDBSCAN(
                                ST_Transform(l.location::geometry, 3857),
                                eps := 12000,
                                minpoints := 1
                            ) OVER (PARTITION BY lower(btrim(l.name))) AS cid
                        FROM lakes l
                        WHERE length(btrim(l.name)) >= 3
                          AND (
                              (l.description IS NULL OR btrim(l.description) = '')
                              OR NOT EXISTS (
                                  SELECT 1 FROM photos p WHERE p.lake_id = l.lake_id
                              )
                          )
                    )
                    SELECT
                        MIN(name) AS name,
                        AVG(lat) AS lat,
                        AVG(lon) AS lon,
                        ARRAY_AGG(lake_id ORDER BY lake_id) AS lake_ids,
                        COUNT(*)::int AS segment_count
                    FROM unenriched
                    GROUP BY lower(btrim(name)), cid
                    ORDER BY
                        (
                            lower(btrim(MIN(name))) ~ '^(lac(ul)? |balta |baraj|iaz )'
                            OR lower(btrim(MIN(name))) ~ '(-tó| tó)$'
                        ) DESC,
                        segment_count DESC,
                        MIN(name)
                    LIMIT %s;
                    """,
                    (limit,),
                )
            return [dict(row) for row in cursor.fetchall()]


def save_enrichment_for_group(
    lake_ids: list[int],
    description: Optional[str],
    photo_url: Optional[str],
    caption: str,
) -> tuple[int, int]:
    """Save description & photo for all matching lake_ids without overwriting manual edits."""
    updated_descriptions = 0
    inserted_photos = 0
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            if description:
                cursor.execute(
                    """
                    UPDATE lakes
                    SET description = %s
                    WHERE lake_id = ANY(%s)
                      AND (description IS NULL OR btrim(description) = '');
                    """,
                    (description, lake_ids),
                )
                updated_descriptions = cursor.rowcount

            if photo_url:
                cursor.execute(
                    """
                    INSERT INTO photos (lake_id, photo_url, caption, is_approved)
                    SELECT lid, %s, %s, TRUE
                    FROM UNNEST(%s::bigint[]) AS lid
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM photos p
                        WHERE p.lake_id = lid AND p.photo_url = %s
                    );
                    """,
                    (photo_url, caption, lake_ids, photo_url),
                )
                inserted_photos = cursor.rowcount
        conn.commit()
    return updated_descriptions, inserted_photos


def run_enrichment(
    limit: int = 60,
    specific_names: Optional[list[str]] = None,
    delay_seconds: float = 0.2,
) -> dict[str, int]:
    groups = fetch_candidate_water_groups(limit=limit, specific_names=specific_names)
    print(f"Feldolgozandó egyedi vízfelület-nevek száma: {len(groups)}")

    session = requests.Session()
    matched_groups = 0
    total_descriptions = 0
    total_photos = 0

    try:
        for idx, group in enumerate(groups, start=1):
            name = group["name"]
            lat = float(group["lat"])
            lon = float(group["lon"])
            lake_ids = [int(lid) for lid in group["lake_ids"]]

            try:
                result = lookup_water_enrichment(session, name, lat, lon)
            except requests.RequestException as exc:
                print(f"[{idx}/{len(groups)}] {name} -> Hálózati hiba: {exc}")
                time.sleep(delay_seconds)
                continue

            if result:
                desc_count, photo_count = save_enrichment_for_group(
                    lake_ids=lake_ids,
                    description=result["description"],
                    photo_url=result["photo_url"],
                    caption=result["caption"],
                )
                matched_groups += 1
                total_descriptions += desc_count
                total_photos += photo_count
                has_img = "képpel" if result["photo_url"] else "kép nélkül"
                print(
                    f"[{idx}/{len(groups)}] OK ({result['source_lang'].upper()}, {has_img}): "
                    f"{name} -> {len(lake_ids)} rekord (leírás: +{desc_count}, fotó: +{photo_count})"
                )
            else:
                print(f"[{idx}/{len(groups)}] - nincs egyezés: {name}")

            if delay_seconds > 0:
                time.sleep(delay_seconds)
    finally:
        session.close()

    summary = {
        "checked_groups": len(groups),
        "matched_groups": matched_groups,
        "updated_descriptions": total_descriptions,
        "inserted_photos": total_photos,
    }
    print(f"Kész! Összesítés: {summary}")
    return summary


if __name__ == "__main__":
    parser = argparse.ArgumentParser(
        description="Tavak és folyók leírásának és képeinek gyűjtése Wikipedia/Wikimedia API-ból."
    )
    parser.add_argument(
        "--limit",
        type=int,
        default=60,
        help="Legfeljebb hány egyedi vízfelület-nevet ellenőrizzen egy futtatásban.",
    )
    parser.add_argument(
        "--names",
        nargs="*",
        default=None,
        help="Opcionális konkrét névrészletek (pl. --names 'Sfânta Ana' 'Roșu' 'Olt').",
    )
    parser.add_argument(
        "--delay",
        type=float,
        default=0.2,
        help="Késleltetés másodpercben két kérés között (Wikipedia udvariassági korlát).",
    )
    args = parser.parse_args()
    try:
        run_enrichment(limit=args.limit, specific_names=args.names, delay_seconds=args.delay)
    finally:
        close_db_pool()
