"""Forward QA profile inference to z.ai without storing the provider credential in a profile."""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import requests

PORT = 9281
UPSTREAM = "https://api.z.ai/api/paas/v4"
AUTH = {"Authorization": "Bearer " + os.environ["GLM_API_KEY"]}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/health":
            self.send_response(204)
            self.end_headers()
        elif self.path == "/v1/models":
            body = json.dumps({"object": "list", "data": [{"id": sys.argv[1], "object": "model"}]}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            self.send_error(404)

    def do_POST(self):
        if self.path != "/v1/chat/completions":
            self.send_error(404)
            return
        self.forward("/chat/completions", self.rfile.read(int(self.headers["Content-Length"])))

    def forward(self, path, body=None):
        try:
            response = requests.request(
                self.command, UPSTREAM + path, data=body,
                headers={**AUTH, "Content-Type": "application/json"},
                stream=True, timeout=(10, 120), allow_redirects=False,
            )
        except requests.RequestException:
            self.send_error(502, "QA model upstream unavailable")
            return
        with response:
            if not response.ok:
                self.send_error(response.status_code, "QA model upstream rejected the request")
                return
            self.send_response(response.status_code)
            self.send_header("Content-Type", response.headers.get("Content-Type", "application/json"))
            self.end_headers()
            try:
                for chunk in response.iter_content(4096):
                    self.wfile.write(chunk)
            except (OSError, requests.RequestException):
                # The test can interrupt a turn while the provider is still streaming.
                pass

    def log_message(self, format, *args):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
