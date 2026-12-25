"""Local HTTP fixture for the exact release multipart upload, with no real tokens."""
import contextlib
from email import policy
from email.parser import BytesParser
import http.server
import io
from pathlib import Path
import sys
import threading
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from gitee_upload import request_bytes, upload_attachment


class UploadTest(unittest.TestCase):
    def setUp(self):
        self.captured = []
        self.status = 201
        test = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"]))
                msg = BytesParser(policy=policy.default).parsebytes(
                    b"Content-Type: " + self.headers["Content-Type"].encode()
                    + b"\r\nMIME-Version: 1.0\r\n\r\n" + body
                )
                parts = {
                    part.get_param("name", header="content-disposition"):
                    (part.get_filename(), part.get_content_type(), part.get_payload(decode=True))
                    for part in msg.iter_parts()
                }
                test.captured.append((self.path, parts))
                self.send_response(test.status)
                self.end_headers()
                self.wfile.write(b"{}")

            def do_GET(self):
                test.captured.append((self.path, self.headers.get("Authorization")))
                self.send_response(test.status)
                self.end_headers()
                self.wfile.write(b"fixture")

            def log_message(self, *args):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.api = f"http://127.0.0.1:{self.server.server_port}/api/v5"
        self.name = "prologue-1.0.6-arm64-v8a.apk"
        self.payload = b"x" * 3999104

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()

    def upload(self):
        upload_attachment(self.api, "zanekkz/prologue-tv", "fixture-token",
                          1512094, self.name, self.payload)

    def test_exact_multipart(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            self.upload()
        path, parts = self.captured[0]
        self.assertEqual(path, "/api/v5/repos/zanekkz/prologue-tv/releases/1512094/attach_files")
        self.assertEqual(parts["access_token"][2], b"fixture-token")
        self.assertEqual(parts["owner"][2], b"zanekkz")
        self.assertEqual(parts["repo"][2], b"prologue-tv")
        self.assertEqual(parts["release_id"][2], b"1512094")
        self.assertEqual(parts["file"], (self.name, "application/octet-stream", self.payload))
        self.assertNotIn("fixture-token", output.getvalue())
        self.assertIn("HTTP=201", output.getvalue())

    def test_retryable_http_errors(self):
        for status in (408, 429, 503):
            with self.subTest(status=status):
                self.status = status
                with contextlib.redirect_stdout(io.StringIO()):
                    with self.assertRaisesRegex(ConnectionError, str(status)):
                        self.upload()

    def test_authenticated_request_keeps_token_out_of_logs(self):
        self.status = 200
        status, body = request_bytes(self.api + "/user", token="fixture-token")
        self.assertEqual((status, body), (200, b"fixture"))
        self.assertEqual(self.captured, [("/api/v5/user", "token fixture-token")])
        with self.assertRaises(ValueError):
            request_bytes(self.api + "/user", token="fixture-token", follow=True)

    def test_unauthorized_is_not_retried(self):
        self.status = 401
        with contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError, "401"):
                self.upload()


if __name__ == "__main__":
    unittest.main()
