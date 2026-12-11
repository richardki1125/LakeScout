import logging

from fastapi import APIRouter, Depends, HTTPException, status
import psycopg2

from app.core.dependencies import AuthenticatedUser, require_roles
from app.repositories import user_repository
from app.schemas.user import AdminUserUpdate

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/admin", tags=["Admin"])


@router.get("/users")
def list_users(
    _admin: AuthenticatedUser = Depends(require_roles("admin")),
):
    try:
        return user_repository.list_all_users()
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a felhasználók listázása során")
        raise HTTPException(
            status_code=500, detail="Nem sikerült betölteni a felhasználók listáját."
        )


@router.patch("/users/{user_id}")
def update_user_role_or_status(
    user_id: int,
    payload: AdminUserUpdate,
    admin_user: AuthenticatedUser = Depends(require_roles("admin")),
):
    if payload.role is None and payload.is_active is None:
        raise HTTPException(
            status_code=422,
            detail="Legalább a szerepkört vagy az aktív állapotot meg kell adni.",
        )

    if user_id == admin_user.user_id:
        if payload.role is not None and payload.role != "admin":
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Saját magad admin jogosultságát nem vonhatod meg.",
            )
        if payload.is_active is False:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Saját fiókodat nem függesztheted fel.",
            )

    try:
        updated = user_repository.admin_update_user(
            user_id=user_id,
            role=payload.role,
            is_active=payload.is_active,
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a(z) %s felhasználó módosításakor", user_id)
        raise HTTPException(
            status_code=500, detail="Nem sikerült módosítani a felhasználót."
        )

    if not updated:
        raise HTTPException(status_code=404, detail="A felhasználó nem található.")

    return {
        "message": "Felhasználói jogosultság frissítve!",
        "user": updated,
    }
