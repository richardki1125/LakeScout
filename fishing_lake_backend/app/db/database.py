from contextlib import contextmanager
import threading
from typing import Iterator, Optional

from psycopg2.extras import RealDictCursor
from psycopg2.pool import ThreadedConnectionPool

from app.core.config import DB_CONFIG, DB_POOL_MAX_CONN, DB_POOL_MIN_CONN

_pool_lock = threading.Lock()
_connection_pool: Optional[ThreadedConnectionPool] = None


def _get_pool() -> ThreadedConnectionPool:
    global _connection_pool
    if _connection_pool is None:
        with _pool_lock:
            if _connection_pool is None:
                if not DB_CONFIG.get("password"):
                    raise RuntimeError(
                        "A DB_PASSWORD környezeti változó nincs beállítva (.env)."
                    )
                _connection_pool = ThreadedConnectionPool(
                    minconn=DB_POOL_MIN_CONN,
                    maxconn=DB_POOL_MAX_CONN,
                    cursor_factory=RealDictCursor,
                    **DB_CONFIG,
                )
    return _connection_pool


@contextmanager
def get_db_connection() -> Iterator:
    """Borrow a pooled PostgreSQL connection and return it cleanly after use."""
    pool = _get_pool()
    conn = pool.getconn()
    try:
        yield conn
    except Exception:
        if not conn.closed:
            conn.rollback()
        raise
    finally:
        pool.putconn(conn, close=bool(conn.closed))


def close_db_pool() -> None:
    """Close all pooled PostgreSQL connections on application shutdown."""
    global _connection_pool
    with _pool_lock:
        if _connection_pool is not None:
            _connection_pool.closeall()
            _connection_pool = None
