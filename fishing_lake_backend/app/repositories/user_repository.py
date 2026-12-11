from typing import Any, Optional

from app.db.database import get_db_connection
from app.schemas.user import UserRegister


def user_exists(email: str, username: str) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                "SELECT user_id FROM users WHERE email = %s OR username = %s;",
                (email, username),
            )
            return cursor.fetchone() is not None


def create_user(user: UserRegister) -> dict[str, Any]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            INSERT INTO users (username, email, password_hash, role)
            VALUES (%s, %s, %s, %s)
            RETURNING user_id, username, email, role;
            """
            cursor.execute(query, (user.username, user.email, user.password, user.role))
            new_user = cursor.fetchone()
            conn.commit()
            return dict(new_user)


def get_user_by_email(email: str) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                "SELECT user_id, username, email, role, password_hash FROM users WHERE email = %s;",
                (email,),
            )
            row = cursor.fetchone()
            return dict(row) if row else None
