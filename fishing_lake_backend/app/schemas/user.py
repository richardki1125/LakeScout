import re
from typing import Literal, Optional

from pydantic import BaseModel, Field, field_validator

UserRole = Literal["user", "owner", "admin"]
RegisterableRole = Literal["user", "owner"]

EMAIL_PATTERN = re.compile(r"^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$")
RESET_CODE_PATTERN = re.compile(r"^\d{6}$")
MIN_PASSWORD_LENGTH = 8


def _validate_email_value(value: str) -> str:
    cleaned = value.strip()
    if not EMAIL_PATTERN.match(cleaned):
        raise ValueError("Érvénytelen e-mail cím formátum.")
    return cleaned


class UserRegister(BaseModel):
    username: str = Field(min_length=2, max_length=50)
    email: str = Field(min_length=5, max_length=255)
    password: str = Field(min_length=MIN_PASSWORD_LENGTH, max_length=128)
    # Public registration allows 'user' or 'owner' only; 'admin' can only be granted by an admin.
    role: RegisterableRole = "user"

    @field_validator("username")
    @classmethod
    def validate_username(cls, value: str) -> str:
        cleaned = value.strip()
        if len(cleaned) < 2:
            raise ValueError("A felhasználónév legalább 2 karakter legyen.")
        return cleaned

    @field_validator("email")
    @classmethod
    def validate_email(cls, value: str) -> str:
        return _validate_email_value(value)

    @field_validator("password")
    @classmethod
    def validate_password(cls, value: str) -> str:
        if len(value) < MIN_PASSWORD_LENGTH:
            raise ValueError("A jelszónak legalább 8 karakter hosszúnak kell lennie.")
        return value


class UserLogin(BaseModel):
    email: str
    password: str


class ForgotPasswordRequest(BaseModel):
    email: str = Field(min_length=5, max_length=255)

    @field_validator("email")
    @classmethod
    def validate_email(cls, value: str) -> str:
        return _validate_email_value(value)


class ResetPasswordRequest(BaseModel):
    email: str = Field(min_length=5, max_length=255)
    code: str = Field(min_length=6, max_length=6)
    new_password: str = Field(min_length=MIN_PASSWORD_LENGTH, max_length=128)

    @field_validator("email")
    @classmethod
    def validate_email(cls, value: str) -> str:
        return _validate_email_value(value)

    @field_validator("code")
    @classmethod
    def validate_code(cls, value: str) -> str:
        cleaned = value.strip()
        if not RESET_CODE_PATTERN.match(cleaned):
            raise ValueError("A visszaállító kódnak pontosan 6 számjegyből kell állnia.")
        return cleaned

    @field_validator("new_password")
    @classmethod
    def validate_new_password(cls, value: str) -> str:
        if len(value) < MIN_PASSWORD_LENGTH:
            raise ValueError("Az új jelszónak legalább 8 karakter hosszúnak kell lennie.")
        return value


class AdminUserUpdate(BaseModel):
    role: Optional[UserRole] = None
    is_active: Optional[bool] = None
