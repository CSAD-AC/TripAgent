import io
import json
import os
import tempfile
import unittest
from contextlib import redirect_stdout
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread
from unittest.mock import patch

from runner.__main__ import main


USERNAME = "eval-fixture-user"
PASSWORD = "eval-fixture-password"
SESSION = "authenticated-fixture-session"
LOGIN_CSRF = "fixture-login-csrf"
CHAT_CSRF = "fixture-chat-csrf"


class LiveRunTest(unittest.TestCase):
    def setUp(self):
        temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(temp_dir.cleanup)
        root = Path(temp_dir.name)
        self.enterContext(patch("runner.__main__.ROOT", root))
        dataset = root / "evalset" / "graph" / "smoke.jsonl"
        dataset.parent.mkdir(parents=True)
        dataset.write_text(json.dumps({
            "id": "graph-login-case",
            "mode": "graph",
            "input": {"history": [{"message": "First turn"}], "message": "Final turn"},
            "expect": {"requiresTool": False, "answerNotContains": []},
        }), encoding="utf-8")
        self.report = root / "report"
        self.requests = []
        self.server = HTTPServer(("127.0.0.1", 0), AuthenticatedStreamHandler)
        self.server.recorded_requests = self.requests
        self.addCleanup(self.server.server_close)
        server_thread = Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.01})
        server_thread.start()
        self.addCleanup(server_thread.join)
        self.addCleanup(self.server.shutdown)
        self.base_url = f"http://127.0.0.1:{self.server.server_port}"

    def test_live_cli_uses_authenticated_session_and_csrf_across_turns(self):
        code, output = self.run_cli(USERNAME, PASSWORD)

        self.assertEqual(0, code)
        self.assertEqual([
            "/api/auth/csrf", "/api/auth/login", "/api/auth/csrf",
            "/api/chat/graph", "/api/chat/graph",
        ], [path for path, _ in self.requests])
        trace = json.loads((self.report / "runs.jsonl").read_text(encoding="utf-8"))
        self.assertEqual("fixture-conversation", trace["conversationId"])
        self.assertEqual("Finished planning", trace["finalAnswer"])
        self.assertTrue(trace["historyTraces"][0]["clarified"])
        for artifact in self.report.iterdir():
            output += artifact.read_text(encoding="utf-8")
        for sensitive in (USERNAME, PASSWORD, SESSION, LOGIN_CSRF, CHAT_CSRF):
            self.assertNotIn(sensitive, output)

    def test_live_cli_rejects_missing_credentials_before_connecting(self):
        code, _ = self.run_cli("", "")

        self.assertIn("TRAVELPAL_EVAL_USERNAME", str(code))
        self.assertIn("TRAVELPAL_EVAL_PASSWORD", str(code))
        self.assertEqual([], self.requests)
        self.assertFalse(self.report.exists())

    def test_live_cli_reports_login_rejection_without_echoing_credentials(self):
        code, output = self.run_cli(USERNAME, "wrong-fixture-password")

        self.assertIn("login", str(code).lower())
        self.assertIn("HTTP 401", str(code))
        self.assertNotIn("wrong-fixture-password", str(code) + output)
        self.assertEqual(["/api/auth/csrf", "/api/auth/login"], [
            path for path, _ in self.requests
        ])
        self.assertFalse(self.report.exists())

    def run_cli(self, username, password):
        output = io.StringIO()
        with (
            patch.dict(os.environ, {
                "TRAVELPAL_EVAL_USERNAME": username,
                "TRAVELPAL_EVAL_PASSWORD": password,
            }),
            redirect_stdout(output),
            self.assertRaises(SystemExit) as exit_info,
        ):
            main([
                "run", "--set", "graph/smoke", "--base-url", self.base_url,
                "--out", str(self.report), "--timeout", "5", "--connect-timeout", "3",
            ])
        return exit_info.exception.code, output.getvalue()


class AuthenticatedStreamHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.recorded_requests.append((self.path, None))
        if self.path != "/api/auth/csrf":
            self.send_error(404)
            return
        token = CHAT_CSRF if self.cookie("SESSION") == SESSION else LOGIN_CSRF
        self.result(200, {"token": token}, cookies=[f"XSRF-TOKEN={token}; Path=/"])

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.server.recorded_requests.append((self.path, body))
        if self.path == "/api/auth/login":
            if not self.valid_csrf(LOGIN_CSRF):
                self.result(403, None)
            elif body != {"username": USERNAME, "password": PASSWORD}:
                self.result(401, None, message=f"rejected: {body.get('password')}")
            else:
                self.result(
                    200,
                    {"id": "user-1", "username": USERNAME, "displayName": "Eval fixture"},
                    cookies=[f"SESSION={SESSION}; Path=/; HttpOnly"],
                )
            return
        if self.path != "/api/chat/graph":
            self.send_error(404)
            return
        if self.cookie("SESSION") != SESSION or not self.valid_csrf(CHAT_CSRF):
            self.result(403, None)
            return

        if body["message"] == "First turn" and "conversationId" not in body:
            events = [
                {"type": "session_init", "conversationId": "fixture-conversation", "traceId": "turn-1"},
                {"type": "clarification_request", "content": "Please clarify"},
            ]
        elif body["message"] == "Final turn" and body.get("conversationId") == "fixture-conversation":
            events = [
                {"type": "session_init", "conversationId": "fixture-conversation", "traceId": "turn-2"},
                {"type": "final", "content": "Finished planning"},
            ]
        else:
            self.result(400, None)
            return

        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        for event in events:
            self.wfile.write(f"data: {json.dumps(event)}\n\n".encode("utf-8"))

    def cookie(self, name):
        cookie = SimpleCookie(self.headers.get("Cookie", "")).get(name)
        return cookie.value if cookie else None

    def valid_csrf(self, token):
        return self.cookie("XSRF-TOKEN") == token and self.headers.get("X-XSRF-TOKEN") == token

    def result(self, status, data, message="success", cookies=()):
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        for cookie in cookies:
            self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(json.dumps({"code": status, "message": message, "data": data}).encode("utf-8"))

    def log_message(self, format, *args):
        pass
