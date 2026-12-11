import json
import unittest
from unittest.mock import patch
from urllib.parse import urlencode

import anyio
import psycopg2
from psycopg2 import errors

from app.main import app


def asgi_request(
    method: str,
    path: str,
    query: dict | None = None,
    json_body: dict | None = None,
) -> tuple[int, dict]:
    """Execute an HTTP request directly against the FastAPI ASGI app."""
    body_bytes = b""
    headers = []
    if json_body is not None:
        body_bytes = json.dumps(json_body).encode("utf-8")
        headers.append((b"content-type", b"application/json"))

    query_string = urlencode(query or {}).encode("utf-8")
    scope = {
        "type": "http",
        "asgi": {"version": "3.0"},
        "http_version": "1.1",
        "method": method.upper(),
        "scheme": "http",
        "path": path,
        "raw_path": path.encode("utf-8"),
        "query_string": query_string,
        "headers": headers,
        "client": ("127.0.0.1", 12345),
        "server": ("testserver", 80),
    }

    sent = False
    status_code = 0
    response_chunks: list[bytes] = []

    async def receive():
        nonlocal sent
        if not sent:
            sent = True
            return {"type": "http.request", "body": body_bytes, "more_body": False}
        return {"type": "http.disconnect"}

    async def send(message):
        nonlocal status_code
        if message["type"] == "http.response.start":
            status_code = message["status"]
        elif message["type"] == "http.response.body":
            response_chunks.append(message.get("body", b""))

    anyio.run(app, scope, receive, send)
    raw = b"".join(response_chunks)
    payload = json.loads(raw.decode("utf-8")) if raw else {}
    return status_code, payload


class TestBackendApi(unittest.TestCase):
    def test_root_returns_online_status(self):
        status_code, body = asgi_request("GET", "/")
        self.assertEqual(status_code, 200)
        self.assertEqual(body["status"], "online")

    def test_get_lakes_rejects_partial_bounds(self):
        status_code, body = asgi_request(
            "GET", "/api/lakes", query={"min_lat": 46.0, "max_lat": 47.0}
        )
        self.assertEqual(status_code, 422)
        self.assertIn("koordinátája", body["detail"])

    def test_get_lakes_rejects_inverted_latitude_bounds(self):
        status_code, _ = asgi_request(
            "GET",
            "/api/lakes",
            query={
                "min_lat": 47.0,
                "min_lon": 24.0,
                "max_lat": 46.0,
                "max_lon": 25.0,
            },
        )
        self.assertEqual(status_code, 422)

    @patch("app.routers.lakes.lake_repository.list_lakes")
    def test_get_lakes_passes_validated_bounds(self, mock_list_lakes):
        mock_list_lakes.return_value = [
            {"lake_id": 1, "name": "Békás-tó", "lat": 46.5, "lon": 25.5}
        ]
        status_code, body = asgi_request(
            "GET",
            "/api/lakes",
            query={
                "min_lat": 46.0,
                "min_lon": 25.0,
                "max_lat": 47.0,
                "max_lon": 26.0,
            },
        )
        self.assertEqual(status_code, 200)
        self.assertEqual(len(body), 1)
        mock_list_lakes.assert_called_once_with((46.0, 25.0, 47.0, 26.0))

    def test_search_lakes_rejects_whitespace_only_query(self):
        status_code, _ = asgi_request("GET", "/api/lakes/search", query={"q": "   "})
        self.assertEqual(status_code, 422)

    @patch("app.routers.lakes.lake_repository.search_lakes")
    def test_search_lakes_trims_query(self, mock_search):
        mock_search.return_value = [
            {"lake_id": 7, "name": "Szent Anna-tó", "lat": 46.12, "lon": 25.88}
        ]
        status_code, body = asgi_request(
            "GET", "/api/lakes/search", query={"q": "  Szent  "}
        )
        self.assertEqual(status_code, 200)
        self.assertEqual(body[0]["name"], "Szent Anna-tó")
        mock_search.assert_called_once_with("Szent")

    @patch("app.routers.lakes.lake_repository.get_lake_by_id")
    def test_get_lake_by_id_does_not_expose_owner_email(self, mock_get_lake):
        mock_get_lake.return_value = {
            "lake_id": 5,
            "name": "Zeteváraljai víztározó",
            "owner_id": 2,
            "owner_username": "togasda",
            "lat": 46.47,
            "lon": 25.40,
        }
        status_code, body = asgi_request("GET", "/api/lakes/5")
        self.assertEqual(status_code, 200)
        self.assertNotIn("owner_email", body)

    @patch("app.routers.lakes.lake_repository.get_lake_by_id", return_value=None)
    def test_get_lake_by_id_returns_404_when_missing(self, _mock_get_lake):
        status_code, _ = asgi_request("GET", "/api/lakes/999")
        self.assertEqual(status_code, 404)

    @patch("app.routers.lakes.lake_repository.create_lake")
    def test_create_lake_hides_internal_db_error_details(self, mock_create):
        mock_create.side_effect = psycopg2.OperationalError("SECRET_INTERNAL_SQL_TEXT")
        status_code, body = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5},
        )
        self.assertEqual(status_code, 500)
        self.assertNotIn("SECRET_INTERNAL_SQL_TEXT", body["detail"])

    @patch("app.routers.lakes.lake_repository.create_lake")
    def test_create_lake_maps_foreign_key_violation_to_400(self, mock_create):
        mock_create.side_effect = errors.ForeignKeyViolation("fk violation")
        status_code, body = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5, "owner_id": 999},
        )
        self.assertEqual(status_code, 400)
        self.assertIn("tulajdonos", body["detail"])

    @patch("app.routers.users.user_repository.create_user")
    @patch("app.routers.users.user_repository.user_exists", return_value=False)
    def test_register_user_success(self, _mock_exists, mock_create_user):
        mock_create_user.return_value = {
            "user_id": 10,
            "username": "horgasz",
            "email": "horgasz@example.com",
            "role": "user",
        }
        status_code, body = asgi_request(
            "POST",
            "/api/users/register",
            json_body={
                "username": "horgasz",
                "email": "horgasz@example.com",
                "password": "secret",
            },
        )
        self.assertEqual(status_code, 201)
        self.assertEqual(body["user"]["username"], "horgasz")

    @patch("app.routers.users.user_repository.get_user_by_email")
    def test_login_rejects_wrong_password(self, mock_get_user):
        mock_get_user.return_value = {
            "user_id": 10,
            "username": "horgasz",
            "email": "horgasz@example.com",
            "role": "user",
            "password_hash": "correct",
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/users/login",
            json_body={"email": "horgasz@example.com", "password": "wrong"},
        )
        self.assertEqual(status_code, 401)


if __name__ == "__main__":
    unittest.main()
