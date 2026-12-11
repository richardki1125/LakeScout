import logging
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query, status
import psycopg2
from psycopg2 import errors

from app.core.dependencies import AuthenticatedUser, require_roles
from app.repositories import lake_repository
from app.schemas.lake import LakeCreate, LakePhotoCreate, LakeUpdate

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/lakes", tags=["Lakes"])


def _validate_bounds(
    min_lat: Optional[float],
    min_lon: Optional[float],
    max_lat: Optional[float],
    max_lon: Optional[float],
    required: bool = False,
) -> Optional[tuple[float, float, float, float]]:
    bounds = (min_lat, min_lon, max_lat, max_lon)
    has_any_bound = any(value is not None for value in bounds)
    if required and not all(value is not None for value in bounds):
        raise HTTPException(
            status_code=422,
            detail="A térképi terület mind a négy koordinátája kötelező.",
        )
    if has_any_bound and any(value is None for value in bounds):
        raise HTTPException(
            status_code=422,
            detail="A térképi terület mind a négy koordinátája kötelező.",
        )
    if min_lat is not None and max_lat is not None and min_lat >= max_lat:
        raise HTTPException(status_code=422, detail="Érvénytelen térképi terület.")
    if min_lon is not None and max_lon is not None and min_lon == max_lon:
        raise HTTPException(status_code=422, detail="Érvénytelen térképi terület.")

    if not has_any_bound:
        return None
    assert min_lat is not None and min_lon is not None
    assert max_lat is not None and max_lon is not None
    return (min_lat, min_lon, max_lat, max_lon)


@router.get("")
def get_all_lakes(
    min_lat: Optional[float] = Query(default=None, ge=-90, le=90),
    min_lon: Optional[float] = Query(default=None, ge=-180, le=180),
    max_lat: Optional[float] = Query(default=None, ge=-90, le=90),
    max_lon: Optional[float] = Query(default=None, ge=-180, le=180),
):
    validated_bounds = _validate_bounds(min_lat, min_lon, max_lat, max_lon)
    try:
        return lake_repository.list_lakes(validated_bounds)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a tavak lekérdezése során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a tavak listáját."
        )


@router.get("/map")
def get_map_lakes(
    min_lat: float = Query(ge=-90, le=90),
    min_lon: float = Query(ge=-180, le=180),
    max_lat: float = Query(ge=-90, le=90),
    max_lon: float = Query(ge=-180, le=180),
    zoom: float = Query(ge=0, le=22),
):
    validated_bounds = _validate_bounds(
        min_lat, min_lon, max_lat, max_lon, required=True
    )
    assert validated_bounds is not None
    try:
        return lake_repository.list_map_items(validated_bounds, zoom)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a térképi klaszterek lekérdezése során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a térképi adatokat."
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


@router.get("/mine")
def get_my_lakes(
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    try:
        return lake_repository.list_lakes_by_owner(current_user.user_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a saját tavak lekérése során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a saját tavakat."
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
def create_lake(
    lake: LakeCreate,
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    effective_owner_id = (
        current_user.user_id if current_user.role == "owner" else lake.owner_id
    )
    payload = lake.model_copy(update={"owner_id": effective_owner_id})
    try:
        new_id = lake_repository.create_lake(payload)
        return {
            "message": "Tó sikeresen létrehozva!",
            "lake_id": new_id,
            "owner_id": effective_owner_id,
        }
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
def update_lake(
    lake_id: int,
    data: LakeUpdate,
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    try:
        existing = lake_repository.get_lake_by_id(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s azonosítójú tó ellenőrzésekor", lake_id)
        raise HTTPException(
            status_code=500, detail="Hiba történt a tó adatainak frissítése során."
        )

    if not existing:
        raise HTTPException(status_code=404, detail="A tó nem található.")

    if current_user.role == "owner" and existing.get("owner_id") != current_user.user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Csak a saját tulajdonodban lévő horgásztavat módosíthatod.",
        )

    effective_data = (
        data.model_copy(update={"owner_id": None})
        if current_user.role == "owner"
        else data
    )

    try:
        updated = lake_repository.update_lake(lake_id, effective_data)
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
def delete_lake(
    lake_id: int,
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    try:
        existing = lake_repository.get_lake_by_id(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s azonosítójú tó ellenőrzésekor", lake_id)
        raise HTTPException(
            status_code=500, detail="Hiba történt a horgásztó törlése során."
        )

    if not existing:
        raise HTTPException(status_code=404, detail="A tó nem található.")

    if current_user.role == "owner" and existing.get("owner_id") != current_user.user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Csak a saját tulajdonodban lévő horgásztavat törölheted.",
        )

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


@router.post("/{lake_id}/photos", status_code=status.HTTP_201_CREATED)
def add_lake_photo(
    lake_id: int,
    payload: LakePhotoCreate,
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    try:
        existing = lake_repository.get_lake_by_id(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s tó fotó hozzáadásakor", lake_id)
        raise HTTPException(
            status_code=500, detail="Nem sikerült menteni a fotót."
        )

    if not existing:
        raise HTTPException(status_code=404, detail="A horgásztó nem található.")

    if current_user.role == "owner" and existing.get("owner_id") != current_user.user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Csak a saját horgásztavadhoz adhatsz hozzá fotót.",
        )

    try:
        photo = lake_repository.add_lake_photo(
            lake_id=lake_id,
            photo_url=payload.photo_url,
            caption=payload.caption,
            user_id=current_user.user_id,
        )
        return {"message": "Fotó sikeresen hozzáadva!", "photo": photo}
    except psycopg2.Error:
        logger.exception("Adatbázis hiba fotó mentésekor")
        raise HTTPException(
            status_code=500, detail="Nem sikerült menteni a fotót."
        )


@router.delete("/{lake_id}/photos/{photo_id}")
def delete_lake_photo(
    lake_id: int,
    photo_id: int,
    current_user: AuthenticatedUser = Depends(require_roles("owner", "admin")),
):
    try:
        existing = lake_repository.get_lake_by_id(lake_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba fotó törlésekor")
        raise HTTPException(
            status_code=500, detail="Nem sikerült törölni a fotót."
        )

    if not existing:
        raise HTTPException(status_code=404, detail="A horgásztó nem található.")

    if current_user.role == "owner" and existing.get("owner_id") != current_user.user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Csak a saját horgásztavad fotóját törölheted.",
        )

    try:
        deleted = lake_repository.delete_lake_photo(lake_id, photo_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba fotó törlésekor")
        raise HTTPException(
            status_code=500, detail="Nem sikerült törölni a fotót."
        )

    if not deleted:
        raise HTTPException(status_code=404, detail="A fotó nem található.")
    return {"message": "Fotó törölve."}
