from pydantic import BaseModel
from typing import Optional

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
    price_per_day: Optional[float] = None
    fish_types: Optional[str] = None
    contact_phone: Optional[str] = None
    rules: Optional[str] = None
    owner_id: Optional[int] = None