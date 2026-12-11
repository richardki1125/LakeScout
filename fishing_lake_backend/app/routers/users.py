import logging

from fastapi import APIRouter, HTTPException, status
import psycopg2
from psycopg2 import errors

from app.repositories import user_repository
from app.schemas.user import UserLogin, UserRegister

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api/users", tags=["Users"])


@router.post("/register", status_code=status.HTTP_201_CREATED)
def register_user(user: UserRegister):
    try:
        if user_repository.user_exists(user.email, user.username):
            raise HTTPException(
                status_code=400,
                detail="Ezzel az email címmel vagy felhasználónévvel már regisztráltak.",
            )
        new_user = user_repository.create_user(user)
        return {"message": "Regisztráció sikeres!", "user": new_user}
    except HTTPException:
        raise
    except errors.UniqueViolation:
        raise HTTPException(
            status_code=400,
            detail="Ezzel az email címmel vagy felhasználónévvel már regisztráltak.",
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba regisztráció során")
        raise HTTPException(
            status_code=500, detail="Hiba történt a regisztráció során."
        )


@router.post("/login")
def login_user(user: UserLogin):
    try:
        db_user = user_repository.get_user_by_email(user.email)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba bejelentkezés során")
        raise HTTPException(
            status_code=500, detail="Hiba történt a bejelentkezés során."
        )

    if not db_user or db_user["password_hash"] != user.password:
        raise HTTPException(status_code=401, detail="Hibás email cím vagy jelszó.")

    return {
        "message": "Sikeres bejelentkezés!",
        "user_id": db_user["user_id"],
        "username": db_user["username"],
        "email": db_user["email"],
        "role": db_user["role"],
    }
