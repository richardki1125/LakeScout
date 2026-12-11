import base64
import hashlib
import hmac
import json
import secrets
import time
from typing import Any, Optional

from app.core.config import JWT_EXPIRE_MINUTES, JWT_SECRET_KEY

PBKDF2_SCHEME = "pbkdf2_sha256"
PBKDF2_ITERATIONS = 260_000

VALID_ROLES = ("user", "owner", "admin")

ROLE_PERMISSIONS: dict[str, list[str]] = {
    "user": [
        "lakes:read",
        "profile:read",
    ],
    "owner": [
        "lakes:read",
        "lakes:create",
        "lakes:update_own",
        "lakes:delete_own",
        "profile:read",
    ],
    "admin": [
        "lakes:read",
        "lakes:create",
        "lakes:update_any",
        "lakes:delete_any",
        "users:read_all",
        "users:manage_roles",
        "profile:read",
    ],
}


def permissions_for_role(role: str) -> list[str]:
    return list(ROLE_PERMISSIONS.get(role, ROLE_PERMISSIONS["user"]))


def is_hashed_password(stored_value: str) -> bool:
    return stored_value.startswith(f"{PBKDF2_SCHEME}$")


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac(
        "sha256",
        password.encode("utf-8"),
        salt,
        PBKDF2_ITERATIONS,
    )
    salt_b64 = base64.urlsafe_b64encode(salt).decode("ascii")
    digest_b64 = base64.urlsafe_b64encode(digest).decode("ascii")
    return f"{PBKDF2_SCHEME}${PBKDF2_ITERATIONS}${salt_b64}${digest_b64}"


def verify_password(plain_password: str, stored_value: str) -> tuple[bool, bool]:
    """Verify password and return (is_valid, needs_rehash).

    Supports transparent upgrade of legacy plain-text rows from earlier prototypes.
    """
    if not is_hashed_password(stored_value):
        matched = hmac.compare_digest(plain_password, stored_value)
        return matched, matched

    parts = stored_value.split("$")
    if len(parts) != 4:
        return False, False

    scheme, iter_str, salt_b64, expected_b64 = parts
    if scheme != PBKDF2_SCHEME:
        return False, False

    try:
        iterations = int(iter_str)
        salt = base64.urlsafe_b64decode(salt_b64.encode("ascii"))
        expected_digest = base64.urlsafe_b64decode(expected_b64.encode("ascii"))
    except (ValueError, TypeError):
        return False, False

    actual_digest = hashlib.pbkdf2_hmac(
        "sha256",
        plain_password.encode("utf-8"),
        salt,
        iterations,
    )
    valid = hmac.compare_digest(actual_digest, expected_digest)
    return valid, (valid and iterations < PBKDF2_ITERATIONS)


def _b64url_encode(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _b64url_decode(encoded: str) -> bytes:
    padding = "=" * (-len(encoded) % 4)
    return base64.urlsafe_b64decode((encoded + padding).encode("ascii"))


def create_access_token(
    user_id: int,
    role: str,
    username: str,
    expires_minutes: Optional[int] = None,
) -> str:
    now = int(time.time())
    exp = now + (expires_minutes if expires_minutes is not None else JWT_EXPIRE_MINUTES) * 60
    header = {"alg": "HS256", "typ": "JWT"}
    payload = {
        "sub": str(user_id),
        "role": role,
        "username": username,
        "iat": now,
        "exp": exp,
    }
    header_segment = _b64url_encode(
        json.dumps(header, separators=(",", ":")).encode("utf-8")
    )
    payload_segment = _b64url_encode(
        json.dumps(payload, separators=(",", ":")).encode("utf-8")
    )
    signing_input = f"{header_segment}.{payload_segment}".encode("ascii")
    signature = hmac.new(
        JWT_SECRET_KEY.encode("utf-8"),
        signing_input,
        hashlib.sha256,
    ).digest()
    return f"{header_segment}.{payload_segment}.{_b64url_encode(signature)}"


def decode_access_token(token: str) -> Optional[dict[str, Any]]:
    parts = token.split(".")
    if len(parts) != 3:
        return None
    header_segment, payload_segment, signature_segment = parts
    signing_input = f"{header_segment}.{payload_segment}".encode("ascii")
    expected_sig = hmac.new(
        JWT_SECRET_KEY.encode("utf-8"),
        signing_input,
        hashlib.sha256,
    ).digest()

    try:
        actual_sig = _b64url_decode(signature_segment)
        if not hmac.compare_digest(actual_sig, expected_sig):
            return None
        header = json.loads(_b64url_decode(header_segment).decode("utf-8"))
        if header.get("alg") != "HS256":
            return None
        payload = json.loads(_b64url_decode(payload_segment).decode("utf-8"))
    except Exception:
        return None

    exp = payload.get("exp")
    if not isinstance(exp, (int, float)) or exp < int(time.time()):
        return None
    return payload


def generate_reset_code() -> str:
    """Generate a cryptographically secure 6-digit numeric reset code."""
    return f"{secrets.randbelow(1_000_000):06d}"


def hash_reset_code(code: str) -> str:
    """Hash a 6-digit reset code with a random salt + HMAC-SHA256."""
    salt = secrets.token_hex(8)
    digest = hmac.new(
        JWT_SECRET_KEY.encode("utf-8"),
        f"{salt}:{code}".encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return f"{salt}${digest}"


def verify_reset_code(code: str, stored_hash: str) -> bool:
    if "$" not in stored_hash:
        return False
    salt, expected_digest = stored_hash.split("$", 1)
    actual_digest = hmac.new(
        JWT_SECRET_KEY.encode("utf-8"),
        f"{salt}:{code}".encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return hmac.compare_digest(actual_digest, expected_digest)
