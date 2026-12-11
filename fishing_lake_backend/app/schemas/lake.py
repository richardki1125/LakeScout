from typing import Optional

from pydantic import BaseModel, Field, field_validator


class LakePhotoCreate(BaseModel):
    photo_url: str = Field(min_length=8, max_length=500)
    caption: Optional[str] = Field(default=None, max_length=255)

    @field_validator("photo_url")
    @classmethod
    def validate_photo_url(cls, value: str) -> str:
        cleaned = value.strip()
        if not (cleaned.startswith("https://") or cleaned.startswith("http://")):
            raise ValueError("A kép címe érvényes http:// vagy https:// URL legyen.")
        return cleaned


class LakeBase(BaseModel):
    name: str
    description: Optional[str] = None
    county: Optional[str] = None
    nearest_settlement: Optional[str] = None
    price_per_day: Optional[float] = None
    fish_types: Optional[str] = None
    contact_phone: Optional[str] = None
    rules: Optional[str] = None


class LakeCreate(LakeBase):
    lat: float
    lon: float
    owner_id: Optional[int] = None


class LakeUpdate(BaseModel):
    name: Optional[str] = None
    description: Optional[str] = None
    county: Optional[str] = None
    nearest_settlement: Optional[str] = None
    price_per_day: Optional[float] = None
    fish_types: Optional[str] = None
    contact_phone: Optional[str] = None
    rules: Optional[str] = None
    owner_id: Optional[int] = None
