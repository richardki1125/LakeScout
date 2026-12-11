import json
import unittest
from unittest.mock import patch
from urllib.parse import urlencode

import anyio
import psycopg2
from psycopg2 import errors

from app.core.security import (
    create_access_token,
    decode_access_token,
    generate_reset_code,
    hash_password,
    hash_reset_code,
    verify_password,
    verify_reset_code,
)
from app.main import app


def asgi_request(
    method: str,
    path: str,
    query: dict | None = None,
    json_body: dict | None = None,
    token: str | None = None,
) -> tuple[int, dict]:
    """Execute an HTTP request directly against the FastAPI ASGI app."""
    body_bytes = b""
    headers = []
    if json_body is not None:
        body_bytes = json.dumps(json_body).encode("utf-8")
        headers.append((b"content-type", b"application/json"))
    if token is not None:
        headers.append((b"authorization", f"Bearer {token}".encode("ascii")))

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


class TestSecurityPrimitives(unittest.TestCase):
    def test_password_hash_and_verify(self):
        hashed = hash_password("Titkos123!")
        self.assertTrue(hashed.startswith("pbkdf2_sha256$"))
        valid, needs_rehash = verify_password("Titkos123!", hashed)
        self.assertTrue(valid)
        self.assertFalse(needs_rehash)

        wrong, _ = verify_password("MasikJelszo", hashed)
        self.assertFalse(wrong)

    def test_legacy_plaintext_password_triggers_rehash(self):
        valid, needs_rehash = verify_password("legacy123", "legacy123")
        self.assertTrue(valid)
        self.assertTrue(needs_rehash)

    def test_jwt_roundtrip_and_tamper_rejection(self):
        token = create_access_token(user_id=42, role="owner", username="togazda")
        payload = decode_access_token(token)
        self.assertIsNotNone(payload)
        self.assertEqual(payload["sub"], "42")
        self.assertEqual(payload["role"], "owner")

        tampered = token[:-2] + ("AA" if not token.endswith("AA") else "BB")
        self.assertIsNone(decode_access_token(tampered))

    def test_reset_code_generation_and_hash_verification(self):
        code = generate_reset_code()
        self.assertEqual(len(code), 6)
        self.assertTrue(code.isdigit())

        hashed = hash_reset_code(code)
        self.assertTrue(verify_reset_code(code, hashed))
        self.assertFalse(verify_reset_code("000000" if code != "000000" else "999999", hashed))


class TestBackendApi(unittest.TestCase):
    def _token_for(self, user_id: int, role: str, username: str = "tester") -> str:
        return create_access_token(user_id=user_id, role=role, username=username)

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

    @patch("app.routers.lakes.lake_repository.list_map_items")
    def test_get_map_lakes_passes_bounds_and_zoom(self, mock_list_map):
        mock_list_map.return_value = {
            "zoom": 10.5,
            "total_count": 12,
            "items": [
                {
                    "type": "cluster",
                    "id": "cluster:10:250:460",
                    "count": 12,
                    "lat": 46.5,
                    "lon": 25.5,
                    "min_lat": 46.4,
                    "min_lon": 25.4,
                    "max_lat": 46.6,
                    "max_lon": 25.6,
                }
            ],
        }
        status_code, body = asgi_request(
            "GET",
            "/api/lakes/map",
            query={
                "min_lat": 46.0,
                "min_lon": 25.0,
                "max_lat": 47.0,
                "max_lon": 26.0,
                "zoom": 10.5,
            },
        )
        self.assertEqual(status_code, 200)
        self.assertEqual(body["total_count"], 12)
        mock_list_map.assert_called_once_with((46.0, 25.0, 47.0, 26.0), 10.5)

    def test_get_map_lakes_rejects_missing_zoom(self):
        status_code, _ = asgi_request(
            "GET",
            "/api/lakes/map",
            query={
                "min_lat": 46.0,
                "min_lon": 25.0,
                "max_lat": 47.0,
                "max_lon": 26.0,
            },
        )
        self.assertEqual(status_code, 422)

    def test_cluster_cell_size_scales_with_zoom(self):
        from app.repositories.lake_repository import cluster_cell_size

        self.assertIsNotNone(cluster_cell_size(6.0))
        self.assertGreater(cluster_cell_size(7.0), cluster_cell_size(10.0))
        self.assertGreater(cluster_cell_size(10.0), cluster_cell_size(13.0))
        self.assertIsNone(cluster_cell_size(14.5))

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

    def test_register_rejects_admin_self_assignment(self):
        status_code, _ = asgi_request(
            "POST",
            "/api/users/register",
            json_body={
                "username": "hacker",
                "email": "hacker@example.com",
                "password": "secret123",
                "role": "admin",
            },
        )
        self.assertEqual(status_code, 422)

    def test_register_rejects_invalid_email_format(self):
        status_code, _ = asgi_request(
            "POST",
            "/api/users/register",
            json_body={
                "username": "horgasz",
                "email": "nem-email-cim",
                "password": "secret123",
                "role": "user",
            },
        )
        self.assertEqual(status_code, 422)

    def test_register_rejects_short_password(self):
        status_code, _ = asgi_request(
            "POST",
            "/api/users/register",
            json_body={
                "username": "horgasz",
                "email": "horgasz@example.com",
                "password": "short",
                "role": "user",
            },
        )
        self.assertEqual(status_code, 422)

    @patch("app.routers.users.user_repository.create_user")
    @patch("app.routers.users.user_repository.user_exists", return_value=False)
    def test_register_owner_hashes_password_and_returns_token(
        self, _mock_exists, mock_create_user
    ):
        mock_create_user.return_value = {
            "user_id": 10,
            "username": "togazda",
            "email": "togazda@example.com",
            "role": "owner",
            "is_active": True,
        }
        status_code, body = asgi_request(
            "POST",
            "/api/users/register",
            json_body={
                "username": "togazda",
                "email": "togazda@example.com",
                "password": "secret123",
                "role": "owner",
            },
        )
        self.assertEqual(status_code, 201)
        self.assertIn("access_token", body)
        self.assertEqual(body["user"]["role"], "owner")
        self.assertIn("lakes:create", body["permissions"])
        saved_hash = mock_create_user.call_args.kwargs["password_hash"]
        self.assertTrue(saved_hash.startswith("pbkdf2_sha256$"))

    @patch("app.routers.users.user_repository.get_user_by_email")
    def test_login_rejects_wrong_password(self, mock_get_user):
        mock_get_user.return_value = {
            "user_id": 10,
            "username": "horgasz",
            "email": "horgasz@example.com",
            "role": "user",
            "is_active": True,
            "password_hash": hash_password("correct"),
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/users/login",
            json_body={"email": "horgasz@example.com", "password": "wrong"},
        )
        self.assertEqual(status_code, 401)

    def test_create_lake_requires_authentication(self):
        status_code, _ = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5},
        )
        self.assertEqual(status_code, 401)

    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_regular_user_cannot_create_lake(self, mock_get_user):
        mock_get_user.return_value = {
            "user_id": 1,
            "username": "horgasz",
            "email": "u@example.com",
            "role": "user",
            "is_active": True,
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5},
            token=self._token_for(1, "user"),
        )
        self.assertEqual(status_code, 403)

    @patch("app.routers.lakes.lake_repository.create_lake", return_value=88)
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_owner_create_lake_forces_own_owner_id(self, mock_get_user, mock_create):
        mock_get_user.return_value = {
            "user_id": 20,
            "username": "togazda",
            "email": "o@example.com",
            "role": "owner",
            "is_active": True,
        }
        status_code, body = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Saját tó", "lat": 46.5, "lon": 25.5, "owner_id": 999},
            token=self._token_for(20, "owner"),
        )
        self.assertEqual(status_code, 201)
        self.assertEqual(body["owner_id"], 20)
        self.assertEqual(mock_create.call_args.args[0].owner_id, 20)

    @patch("app.routers.lakes.lake_repository.create_lake")
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_create_lake_hides_internal_db_error_details(self, mock_get_user, mock_create):
        mock_get_user.return_value = {
            "user_id": 2,
            "username": "admin",
            "email": "a@example.com",
            "role": "admin",
            "is_active": True,
        }
        mock_create.side_effect = psycopg2.OperationalError("SECRET_INTERNAL_SQL_TEXT")
        status_code, body = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5},
            token=self._token_for(2, "admin"),
        )
        self.assertEqual(status_code, 500)
        self.assertNotIn("SECRET_INTERNAL_SQL_TEXT", body["detail"])

    @patch("app.routers.lakes.lake_repository.create_lake")
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_create_lake_maps_foreign_key_violation_to_400(self, mock_get_user, mock_create):
        mock_get_user.return_value = {
            "user_id": 2,
            "username": "admin",
            "email": "a@example.com",
            "role": "admin",
            "is_active": True,
        }
        mock_create.side_effect = errors.ForeignKeyViolation("fk violation")
        status_code, body = asgi_request(
            "POST",
            "/api/lakes",
            json_body={"name": "Teszt tó", "lat": 46.5, "lon": 25.5, "owner_id": 999},
            token=self._token_for(2, "admin"),
        )
        self.assertEqual(status_code, 400)
        self.assertIn("tulajdonos", body["detail"])

    @patch("app.routers.lakes.lake_repository.get_lake_by_id")
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_owner_cannot_edit_another_owners_lake(self, mock_get_user, mock_get_lake):
        mock_get_user.return_value = {
            "user_id": 20,
            "username": "togazda",
            "email": "o@example.com",
            "role": "owner",
            "is_active": True,
        }
        mock_get_lake.return_value = {"lake_id": 5, "name": "Másé", "owner_id": 99}
        status_code, _ = asgi_request(
            "PUT",
            "/api/lakes/5",
            json_body={"name": "Átírva"},
            token=self._token_for(20, "owner"),
        )
        self.assertEqual(status_code, 403)

    @patch("app.routers.lakes.lake_repository.delete_lake", return_value=True)
    @patch("app.routers.lakes.lake_repository.get_lake_by_id")
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_admin_can_delete_any_lake(self, mock_get_user, mock_get_lake, _mock_delete):
        mock_get_user.return_value = {
            "user_id": 2,
            "username": "admin",
            "email": "a@example.com",
            "role": "admin",
            "is_active": True,
        }
        mock_get_lake.return_value = {"lake_id": 5, "name": "Bárkié", "owner_id": 99}
        status_code, _ = asgi_request(
            "DELETE",
            "/api/lakes/5",
            token=self._token_for(2, "admin"),
        )
        self.assertEqual(status_code, 200)

    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_non_admin_cannot_access_admin_users(self, mock_get_user):
        mock_get_user.return_value = {
            "user_id": 20,
            "username": "togazda",
            "email": "o@example.com",
            "role": "owner",
            "is_active": True,
        }
        status_code, _ = asgi_request(
            "GET",
            "/api/admin/users",
            token=self._token_for(20, "owner"),
        )
        self.assertEqual(status_code, 403)

    @patch("app.routers.admin.user_repository.admin_update_user")
    @patch("app.core.dependencies.user_repository.get_user_by_id")
    def test_admin_can_change_other_users_role_but_not_demote_self(
        self, mock_get_user, mock_update
    ):
        mock_get_user.return_value = {
            "user_id": 2,
            "username": "admin",
            "email": "a@example.com",
            "role": "admin",
            "is_active": True,
        }
        self_status, _ = asgi_request(
            "PATCH",
            "/api/admin/users/2",
            json_body={"role": "user"},
            token=self._token_for(2, "admin"),
        )
        self.assertEqual(self_status, 400)

        mock_update.return_value = {
            "user_id": 7,
            "username": "ujtulaj",
            "email": "uj@example.com",
            "role": "owner",
            "is_active": True,
        }
        other_status, body = asgi_request(
            "PATCH",
            "/api/admin/users/7",
            json_body={"role": "owner"},
            token=self._token_for(2, "admin"),
        )
        self.assertEqual(other_status, 200)
        self.assertEqual(body["user"]["role"], "owner")

    @patch("app.routers.users.email_service.send_password_reset_email")
    @patch("app.routers.users.user_repository.get_user_by_email", return_value=None)
    def test_forgot_password_unknown_email_returns_generic_200(
        self, _mock_user, mock_send_email
    ):
        status_code, body = asgi_request(
            "POST",
            "/api/users/forgot-password",
            json_body={"email": "nincsilyen@example.com"},
        )
        self.assertEqual(status_code, 200)
        self.assertIn("6 jegyű", body["message"])
        mock_send_email.assert_not_called()

    @patch("app.routers.users.email_service.send_password_reset_email")
    @patch("app.routers.users.user_repository.create_password_reset_code", return_value=1)
    @patch("app.routers.users.user_repository.get_user_by_email")
    def test_forgot_password_sends_6_digit_code_and_stores_hash(
        self, mock_user, mock_create_code, mock_send_email
    ):
        mock_user.return_value = {
            "user_id": 1,
            "username": "Nagy Richard",
            "email": "ricsi456@yahoo.com",
            "role": "user",
            "is_active": True,
            "password_hash": hash_password("RegiJelszo123"),
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/users/forgot-password",
            json_body={"email": "ricsi456@yahoo.com"},
        )
        self.assertEqual(status_code, 200)
        sent_code = mock_send_email.call_args.kwargs["code"]
        stored_hash = mock_create_code.call_args.kwargs["code_hash"]
        self.assertEqual(len(sent_code), 6)
        self.assertTrue(sent_code.isdigit())
        self.assertTrue(verify_reset_code(sent_code, stored_hash))

    @patch("app.routers.users.user_repository.increment_reset_code_attempts")
    @patch("app.routers.users.user_repository.get_latest_active_reset_code")
    @patch("app.routers.users.user_repository.get_user_by_email")
    def test_reset_password_rejects_wrong_code_and_increments_attempts(
        self, mock_user, mock_code, mock_inc
    ):
        mock_user.return_value = {
            "user_id": 1,
            "username": "Nagy Richard",
            "email": "ricsi456@yahoo.com",
            "role": "user",
            "is_active": True,
            "password_hash": hash_password("RegiJelszo123"),
        }
        mock_code.return_value = {
            "reset_id": 9,
            "user_id": 1,
            "code_hash": hash_reset_code("123456"),
            "attempts": 0,
            "is_expired": False,
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/users/reset-password",
            json_body={
                "email": "ricsi456@yahoo.com",
                "code": "654321",
                "new_password": "UjJelszo1234",
            },
        )
        self.assertEqual(status_code, 400)
        mock_inc.assert_called_once()

    @patch("app.routers.users.user_repository.complete_password_reset")
    @patch("app.routers.users.user_repository.get_latest_active_reset_code")
    @patch("app.routers.users.user_repository.get_user_by_email")
    def test_reset_password_succeeds_with_valid_code_and_hashes_password(
        self, mock_user, mock_code, mock_complete
    ):
        mock_user.return_value = {
            "user_id": 1,
            "username": "Nagy Richard",
            "email": "ricsi456@yahoo.com",
            "role": "user",
            "is_active": True,
            "password_hash": hash_password("RegiJelszo123"),
        }
        mock_code.return_value = {
            "reset_id": 9,
            "user_id": 1,
            "code_hash": hash_reset_code("482910"),
            "attempts": 0,
            "is_expired": False,
        }
        status_code, _ = asgi_request(
            "POST",
            "/api/users/reset-password",
            json_body={
                "email": "ricsi456@yahoo.com",
                "code": "482910",
                "new_password": "UjJelszo1234",
            },
        )
        self.assertEqual(status_code, 200)
        saved_hash = mock_complete.call_args.kwargs["new_password_hash"]
        self.assertTrue(saved_hash.startswith("pbkdf2_sha256$"))
        valid, _ = verify_password("UjJelszo1234", saved_hash)
        self.assertTrue(valid)


if __name__ == "__main__":
    unittest.main()
