from typing import Any, Optional

from app.db.database import get_db_connection


def user_exists(email: str, username: str) -> bool:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                "SELECT user_id FROM users WHERE email = %s OR username = %s;",
                (email, username),
            )
            return cursor.fetchone() is not None


def create_user(
    username: str,
    email: str,
    password_hash: str,
    role: str,
) -> dict[str, Any]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            query = """
            INSERT INTO users (username, email, password_hash, role)
            VALUES (%s, %s, %s, %s)
            RETURNING user_id, username, email, role, is_active;
            """
            cursor.execute(query, (username, email, password_hash, role))
            new_user = cursor.fetchone()
            conn.commit()
            return dict(new_user)


def get_user_by_email(email: str) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT user_id, username, email, role, is_active, password_hash
                FROM users
                WHERE lower(email) = lower(%s);
                """,
                (email,),
            )
            row = cursor.fetchone()
            return dict(row) if row else None


def get_user_by_id(user_id: int) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT user_id, username, email, role, is_active
                FROM users
                WHERE user_id = %s;
                """,
                (user_id,),
            )
            row = cursor.fetchone()
            return dict(row) if row else None


def update_password_hash(user_id: int, new_password_hash: str) -> None:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                UPDATE users
                SET password_hash = %s, updated_at = CURRENT_TIMESTAMP
                WHERE user_id = %s;
                """,
                (new_password_hash, user_id),
            )
            conn.commit()


def list_all_users() -> list[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT
                    u.user_id,
                    u.username,
                    u.email,
                    u.role,
                    u.is_active,
                    u.created_at,
                    COUNT(l.lake_id)::int AS owned_lakes_count
                FROM users u
                LEFT JOIN lakes l ON l.owner_id = u.user_id
                GROUP BY u.user_id
                ORDER BY
                    CASE u.role
                        WHEN 'admin' THEN 0
                        WHEN 'owner' THEN 1
                        ELSE 2
                    END,
                    u.user_id ASC;
                """
            )
            rows = []
            for row in cursor.fetchall():
                item = dict(row)
                if item.get("created_at") is not None:
                    item["created_at"] = item["created_at"].isoformat()
                rows.append(item)
            return rows


def admin_update_user(
    user_id: int,
    role: Optional[str],
    is_active: Optional[bool],
) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                UPDATE users
                SET
                    role = COALESCE(%s, role),
                    is_active = COALESCE(%s, is_active),
                    updated_at = CURRENT_TIMESTAMP
                WHERE user_id = %s
                RETURNING user_id, username, email, role, is_active;
                """,
                (role, is_active, user_id),
            )
            updated = cursor.fetchone()
            if updated:
                conn.commit()
                return dict(updated)
            return None


def create_password_reset_code(
    user_id: int,
    code_hash: str,
    expire_minutes: int,
) -> int:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                UPDATE password_reset_codes
                SET used_at = CURRENT_TIMESTAMP
                WHERE user_id = %s AND used_at IS NULL;
                """,
                (user_id,),
            )
            cursor.execute(
                """
                INSERT INTO password_reset_codes (user_id, code_hash, expires_at)
                VALUES (%s, %s, CURRENT_TIMESTAMP + (%s * INTERVAL '1 minute'))
                RETURNING reset_id;
                """,
                (user_id, code_hash, expire_minutes),
            )
            reset_id = int(cursor.fetchone()["reset_id"])
            conn.commit()
            return reset_id


def get_latest_active_reset_code(user_id: int) -> Optional[dict[str, Any]]:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                SELECT
                    reset_id,
                    user_id,
                    code_hash,
                    expires_at,
                    attempts,
                    (expires_at <= CURRENT_TIMESTAMP) AS is_expired
                FROM password_reset_codes
                WHERE user_id = %s AND used_at IS NULL
                ORDER BY created_at DESC, reset_id DESC
                LIMIT 1;
                """,
                (user_id,),
            )
            row = cursor.fetchone()
            return dict(row) if row else None


def increment_reset_code_attempts(reset_id: int, max_attempts: int) -> int:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                UPDATE password_reset_codes
                SET
                    attempts = attempts + 1,
                    used_at = CASE
                        WHEN attempts + 1 >= %s THEN CURRENT_TIMESTAMP
                        ELSE used_at
                    END
                WHERE reset_id = %s
                RETURNING attempts;
                """,
                (max_attempts, reset_id),
            )
            row = cursor.fetchone()
            conn.commit()
            return int(row["attempts"]) if row else max_attempts


def complete_password_reset(
    user_id: int,
    reset_id: int,
    new_password_hash: str,
) -> None:
    with get_db_connection() as conn:
        with conn.cursor() as cursor:
            cursor.execute(
                """
                UPDATE users
                SET password_hash = %s, updated_at = CURRENT_TIMESTAMP
                WHERE user_id = %s;
                """,
                (new_password_hash, user_id),
            )
            cursor.execute(
                """
                UPDATE password_reset_codes
                SET used_at = CURRENT_TIMESTAMP
                WHERE user_id = %s AND (reset_id = %s OR used_at IS NULL);
                """,
                (user_id, reset_id),
            )
            conn.commit()
