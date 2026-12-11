import logging
from typing import Optional

from fastapi import APIRouter, HTTPException, Query, status
import psycopg2
from psycopg2 import errors

from app.repositories import lake_repository
from app.schemas.lake import LakeCreate, LakeUpdate

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/lakes", tags=["Lakes"])


@router.get("")
def get_all_lakes(
    min_lat: Optional[float] = Query(default=None, ge=-90, le=90),
    min_lon: Optional[float] = Query(default=None, ge=-180, le=180),
    max_lat: Optional[float] = Query(default=None, ge=-90, le=90),
    max_lon: Optional[float] = Query(default=None, ge=-180, le=180),
):
    bounds = (min_lat, min_lon, max_lat, max_lon)
    has_any_bound = any(value is not None for value in bounds)
    if has_any_bound and any(value is None for value in bounds):
        raise HTTPException(
            status_code=422,
            detail="A térképi terület mind a négy koordinátája kötelező.",
        )
    if min_lat is not None and max_lat is not None and min_lat >= max_lat:
        raise HTTPException(status_code=422, detail="Érvénytelen térképi terület.")
    if min_lon is not None and max_lon is not None and min_lon == max_lon:
        raise HTTPException(status_code=422, detail="Érvénytelen térképi terület.")

    validated_bounds = (
        (min_lat, min_lon, max_lat, max_lon) if has_any_bound else None
    )
    try:
        return lake_repository.list_lakes(validated_bounds)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a tavak lekérdezése során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a tavak listáját."
        )


@router.get("/search")
def search_lakes(q: str = Query(min_length=2, max_length=100)):
    search_term = q.strip()
    if len(search_term) < 2:
        raise HTTPException(
            status_code=422,
            detail="A kereséshez legalább két karakter szükséges.",
        )

    try:
        return lake_repository.search_lakes(search_term)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a tavak keresése során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült végrehajtani a keresést."
        )


@router.get("/{lake_id}")
def get_lake_by_id(lake_id: int):
    try:
        lake = lake_repository.get_lake_by_id(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s azonosítójú tó lekérésekor", lake_id)
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a horgásztó adatait."
        )

    if not lake:
        raise HTTPException(status_code=404, detail="A horgásztó nem található.")
    return lake


@router.post("", status_code=status.HTTP_201_CREATED)
def create_lake(lake: LakeCreate):
    try:
        new_id = lake_repository.create_lake(lake)
        return {"message": "Tó sikeresen létrehozva!", "lake_id": new_id}
    except errors.ForeignKeyViolation:
        raise HTTPException(
            status_code=400, detail="A megadott tulajdonos nem létezik."
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba új tó létrehozása során")
        raise HTTPException(
            status_code=500, detail="Hiba történt a horgásztó mentése során."
        )


@router.put("/{lake_id}")
def update_lake(lake_id: int, data: LakeUpdate):
    try:
        updated = lake_repository.update_lake(lake_id, data)
    except errors.ForeignKeyViolation:
        raise HTTPException(
            status_code=400, detail="A megadott tulajdonos nem létezik."
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s azonosítójú tó módosításakor", lake_id)
        raise HTTPException(
            status_code=500, detail="Hiba történt a tó adatainak frissítése során."
        )

    if not updated:
        raise HTTPException(status_code=404, detail="A tó nem található.")
    return {"message": "A tó adatai sikeresen frissültek!"}


@router.delete("/{lake_id}")
def delete_lake(lake_id: int):
    try:
        deleted = lake_repository.delete_lake(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s azonosítójú tó törlésekor", lake_id)
        raise HTTPException(
            status_code=500, detail="Hiba történt a horgásztó törlése során."
        )

    if not deleted:
        raise HTTPException(status_code=404, detail="A tó nem található.")
    return {"message": "Horgásztó törölve."}
