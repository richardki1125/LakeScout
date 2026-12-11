import logging
import smtplib

from fastapi import APIRouter, Depends, HTTPException, status
import psycopg2
from psycopg2 import errors

from app.core.config import RESET_CODE_EXPIRE_MINUTES, RESET_CODE_MAX_ATTEMPTS
from app.core.dependencies import AuthenticatedUser, get_current_user
from app.core.security import (
    create_access_token,
    generate_reset_code,
    hash_password,
    hash_reset_code,
    permissions_for_role,
    verify_password,
    verify_reset_code,
)
from app.repositories import user_repository
from app.schemas.user import (
    ForgotPasswordRequest,
    ResetPasswordRequest,
    UserLogin,
    UserRegister,
)
from app.services import email_service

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
        password_hash = hash_password(user.password)
        new_user = user_repository.create_user(
            username=user.username.strip(),
            email=user.email.strip(),
            password_hash=password_hash,
            role=user.role,
        )
        token = create_access_token(
            user_id=int(new_user["user_id"]),
            role=new_user["role"],
            username=new_user["username"],
        )
        return {
            "message": "Regisztráció sikeres!",
            "access_token": token,
            "token_type": "bearer",
            "permissions": permissions_for_role(new_user["role"]),
            "user": new_user,
        }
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
        db_user = user_repository.get_user_by_email(user.email.strip())
    except psycopg2.Error:
        logger.exception("Adatbázis hiba bejelentkezés során")
        raise HTTPException(
            status_code=500, detail="Hiba történt a bejelentkezés során."
        )

    if not db_user:
        raise HTTPException(status_code=401, detail="Hibás email cím vagy jelszó.")

    valid, needs_rehash = verify_password(user.password, db_user["password_hash"])
    if not valid:
        raise HTTPException(status_code=401, detail="Hibás email cím vagy jelszó.")

    if not db_user.get("is_active", True):
        raise HTTPException(
            status_code=403,
            detail="Ez a felhasználói fiók fel van függesztve.",
        )

    if needs_rehash:
        try:
            user_repository.update_password_hash(
                int(db_user["user_id"]),
                hash_password(user.password),
            )
        except psycopg2.Error:
            logger.warning("Nem sikerült frissíteni a jelszó hash formátumát.")

    token = create_access_token(
        user_id=int(db_user["user_id"]),
        role=db_user["role"],
        username=db_user["username"],
    )
    return {
        "message": "Sikeres bejelentkezés!",
        "access_token": token,
        "token_type": "bearer",
        "user_id": db_user["user_id"],
        "username": db_user["username"],
        "email": db_user["email"],
        "role": db_user["role"],
        "permissions": permissions_for_role(db_user["role"]),
    }


@router.post("/forgot-password")
def forgot_password(payload: ForgotPasswordRequest):
    generic_message = (
        "Ha létezik fiók ezzel az e-mail címmel, elküldtük a 6 jegyű visszaállító kódot."
    )
    try:
        db_user = user_repository.get_user_by_email(payload.email)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba jelszó-visszaállítás kérésekor")
        raise HTTPException(
            status_code=500,
            detail="Hiba történt a jelszó-visszaállítás során.",
        )

    if not db_user or not db_user.get("is_active", True):
        return {"message": generic_message}

    code = generate_reset_code()
    code_hash = hash_reset_code(code)

    try:
        user_repository.create_password_reset_code(
            user_id=int(db_user["user_id"]),
            code_hash=code_hash,
            expire_minutes=RESET_CODE_EXPIRE_MINUTES,
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba visszaállító kód mentésekor")
        raise HTTPException(
            status_code=500,
            detail="Nem sikerült elmenteni a visszaállító kódot.",
        )

    try:
        email_service.send_password_reset_email(
            to_email=db_user["email"],
            username=db_user["username"],
            code=code,
            expire_minutes=RESET_CODE_EXPIRE_MINUTES,
        )
    except (smtplib.SMTPException, OSError):
        logger.exception("SMTP hiba a jelszó-visszaállító e-mail küldésekor")
        raise HTTPException(
            status_code=502,
            detail="Nem sikerült elküldeni az e-mailt. Ellenőrizd a Gmail SMTP beállításokat (.env).",
        )

    return {"message": generic_message}


@router.post("/reset-password")
def reset_password(payload: ResetPasswordRequest):
    try:
        db_user = user_repository.get_user_by_email(payload.email)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba jelszó-visszaállításkor")
        raise HTTPException(
            status_code=500, detail="Hiba történt a jelszó frissítése során."
        )

    if not db_user or not db_user.get("is_active", True):
        raise HTTPException(
            status_code=400, detail="Érvénytelen vagy lejárt visszaállító kód."
        )

    user_id = int(db_user["user_id"])
    try:
        reset_record = user_repository.get_latest_active_reset_code(user_id)
    except psycopg2.Error:
        logger.exception("Adatbázis hiba a visszaállító kód lekérésekor")
        raise HTTPException(
            status_code=500, detail="Hiba történt a jelszó frissítése során."
        )

    if not reset_record:
        raise HTTPException(
            status_code=400,
            detail="Nincs aktív visszaállító kód ehhez az e-mail címhez. Kérj új kódot!",
        )

    if reset_record.get("is_expired"):
        raise HTTPException(
            status_code=400,
            detail="A visszaállító kód lejárt. Kérj új kódot!",
        )

    if int(reset_record.get("attempts", 0)) >= RESET_CODE_MAX_ATTEMPTS:
        raise HTTPException(
            status_code=400,
            detail="Túl sok hibás próbálkozás. Kérj új visszaállító kódot!",
        )

    reset_id = int(reset_record["reset_id"])
    if not verify_reset_code(payload.code, reset_record["code_hash"]):
        try:
            user_repository.increment_reset_code_attempts(
                reset_id, RESET_CODE_MAX_ATTEMPTS
            )
        except psycopg2.Error:
            logger.warning("Nem sikerült növelni a hibás próbálkozások számát.")
        raise HTTPException(
            status_code=400, detail="Hibás visszaállító kód."
        )

    try:
        user_repository.complete_password_reset(
            user_id=user_id,
            reset_id=reset_id,
            new_password_hash=hash_password(payload.new_password),
        )
    except psycopg2.Error:
        logger.exception("Adatbázis hiba az új jelszó mentésekor")
        raise HTTPException(
            status_code=500, detail="Nem sikerült menteni az új jelszót."
        )

    return {
        "message": "A jelszó sikeresen frissítve! Most már bejelentkezhetsz az új jelszóval."
    }


@router.get("/me")
def get_current_profile(
    current_user: AuthenticatedUser = Depends(get_current_user),
):
    return {
        "user_id": current_user.user_id,
        "username": current_user.username,
        "email": current_user.email,
        "role": current_user.role,
        "is_active": current_user.is_active,
        "permissions": permissions_for_role(current_user.role),
    }
