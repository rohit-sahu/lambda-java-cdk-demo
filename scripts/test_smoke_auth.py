import json
import os
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs

import smoke_auth


class SmokeAuthTest(unittest.TestCase):
    @patch("smoke_auth.call")
    def test_token_request_uses_client_credentials_and_scope(self, call):
        call.return_value = (200, b'{"access_token":"token"}')
        self.assertEqual("token", smoke_auth.access_token(
            "https://example.com/oauth2/token", "client", "secret", "demo/invoke"))
        request = call.call_args.args[0]
        self.assertEqual({"grant_type": ["client_credentials"], "scope": ["demo/invoke"]},
                         parse_qs(request.data.decode()))
        self.assertTrue(request.get_header("Authorization").startswith("Basic "))

    @patch("smoke_auth.call")
    def test_rejects_token_failures_without_exposing_response(self, call):
        call.return_value = (401, b"secret")
        with self.assertRaisesRegex(RuntimeError, r"HTTP 401") as error:
            smoke_auth.access_token("https://example.com/token", "client", "secret", "demo/invoke")
        self.assertNotIn("secret", str(error.exception))

    @patch("smoke_auth.call")
    def test_each_route_requires_and_accepts_token(self, call):
        messages = ["Hello, Ada!", "Hello, Ada from Spring Boot!",
                    "Hello, Ada from Spring Boot!", "Hello, Ada from Spring Cloud Function!"]
        call.side_effect = [(code, body) for msg in messages for code, body in (
            (401, b""), (401, b""), (200, json.dumps({"message": msg}).encode()))]
        smoke_auth.smoke("https://example.com", "token")
        self.assertEqual(12, call.call_count)
        self.assertIsNone(call.call_args_list[0].args[0].get_header("Authorization"))
        self.assertEqual("Bearer token", call.call_args_list[2].args[0].get_header("Authorization"))

    @patch("smoke_auth.call")
    def test_public_route_fails(self, call):
        call.return_value = (200, b"")
        with self.assertRaisesRegex(RuntimeError, "unauthenticated"):
            smoke_auth.smoke("https://example.com", "token")

    @patch("smoke_auth.call")
    def test_explicit_public_mode_checks_all_routes_without_token(self, call):
        messages = ["Hello, Ada!", "Hello, Ada from Spring Boot!",
                    "Hello, Ada from Spring Boot!", "Hello, Ada from Spring Cloud Function!"]
        call.side_effect = [(200, json.dumps({"message": message}).encode()) for message in messages]
        with patch.dict(os.environ, {"AUTH_MODE": "none", "API_URL": "https://example.com"}, clear=True):
            smoke_auth.main()
        self.assertEqual(4, call.call_count)
        for request in call.call_args_list:
            self.assertIsNone(request.args[0].get_header("Authorization"))

    @patch("smoke_auth.call")
    def test_public_mode_rejects_unexpected_responses(self, call):
        call.return_value = (401, b"")
        with self.assertRaisesRegex(RuntimeError, "HTTP 401"):
            smoke_auth.smoke("https://example.com", None)
        call.return_value = (200, b'{"message":"wrong"}')
        with self.assertRaisesRegex(RuntimeError, "unexpected response"):
            smoke_auth.smoke("https://example.com", None)

    @patch("smoke_auth.access_token")
    @patch("smoke_auth.smoke")
    def test_protected_modes_acquire_token(self, smoke, access_token):
        access_token.return_value = "token"
        for mode in ("new", "existing"):
            with self.subTest(mode=mode), patch.dict(os.environ, {
                "AUTH_MODE": mode, "API_URL": "https://example.com",
                "AUTH_TOKEN_URL": "https://example.com/token", "AUTH_CLIENT_ID": "client",
                "AUTH_CLIENT_SECRET": "secret", "AUTH_SCOPE": "demo/invoke",
            }, clear=True):
                smoke_auth.main()
                smoke.assert_called_with("https://example.com", "token")
        self.assertEqual(2, access_token.call_count)

    @patch("smoke_auth.smoke")
    def test_missing_or_invalid_mode_fails_closed(self, smoke):
        for env in ({}, {"AUTH_MODE": ""}, {"AUTH_MODE": "public"}):
            with self.subTest(env=env), patch.dict(os.environ, env, clear=True):
                with self.assertRaisesRegex(ValueError, "AUTH_MODE"):
                    smoke_auth.main()
        smoke.assert_not_called()

    def test_refuses_insecure_urls(self):
        with self.assertRaises(ValueError):
            smoke_auth.https_url("http://example.com")


if __name__ == "__main__":
    unittest.main()
