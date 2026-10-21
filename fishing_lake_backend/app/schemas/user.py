from pydantic import BaseModel
from typing import Optional

class UserRegister(BaseModel):
    username: str
    email: str
    password: str
    role: Optional[str] = "user"  # 'user', 'owner', 'admin'

class UserLogin(BaseModel):
    email: str
    password: str