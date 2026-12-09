"""A stand-in OpenID Connect provider, for testing browser sign-in to a Hermes dashboard.

It signs anybody in as one fixed test user: never run it anywhere that matters. It implements
just what the dashboard's `self_hosted` provider uses: discovery, the authorization endpoint
(a page with one button), the token endpoint (authorization code with PKCE, and refresh), JWKS.

Run it with the Python of the Hermes image, which has PyJWT and cryptography
(docs/dev-environment.md, "Browser sign-in"):

    python mock-oidc.py [port]      # default 9300; the issuer is http://127.0.0.1:<port>
"""

import base64
import hashlib
import html
import json
import secrets
import sys
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 9300
ISSUER = f"http://127.0.0.1:{PORT}"
KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)
KEY_ID = "mock-1"
USER = {"sub": "test-user-1", "email": "tester@example.test", "name": "Test User", "preferred_username": "tester"}

codes = {}    # authorization code -> {client_id, redirect_uri, code_challenge, nonce}
refresh = {}  # refresh token -> client_id


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def id_token(client_id: str, nonce: str | None) -> str:
    now = int(time.time())
    claims = {"iss": ISSUER, "aud": client_id, "iat": now, "exp": now + 300, **USER}
    if nonce:
        claims["nonce"] = nonce
    return jwt.encode(claims, KEY, algorithm="RS256", headers={"kid": KEY_ID})


def tokens(client_id: str, nonce: str | None = None) -> dict:
    token = secrets.token_urlsafe(24)
    refresh[token] = client_id
    return {
        "token_type": "Bearer", "expires_in": 300, "access_token": secrets.token_urlsafe(24),
        "id_token": id_token(client_id, nonce), "refresh_token": token}


class Handler(BaseHTTPRequestHandler):
    def send(self, status: int, body, content_type="application/json", headers=()):
        data = body.encode() if isinstance(body, str) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        for name, value in headers:
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        url = urllib.parse.urlsplit(self.path)
        query = dict(urllib.parse.parse_qsl(url.query))
        if url.path == "/.well-known/openid-configuration":
            self.send(200, {
                "issuer": ISSUER,
                "authorization_endpoint": f"{ISSUER}/authorize",
                "token_endpoint": f"{ISSUER}/token",
                "jwks_uri": f"{ISSUER}/jwks",
                "response_types_supported": ["code"],
                "subject_types_supported": ["public"],
                "id_token_signing_alg_values_supported": ["RS256"],
                "code_challenge_methods_supported": ["S256"],
                "token_endpoint_auth_methods_supported": ["none"]})
        elif url.path == "/jwks":
            numbers = KEY.public_key().public_numbers()
            self.send(200, {"keys": [{
                "kty": "RSA", "use": "sig", "alg": "RS256", "kid": KEY_ID,
                "n": b64url(numbers.n.to_bytes((numbers.n.bit_length() + 7) // 8, "big")),
                "e": b64url(numbers.e.to_bytes(3, "big"))}]})
        elif url.path == "/authorize":
            # The sign-in page: one button. Approving sends the browser back with a code.
            if not query.get("redirect_uri") or query.get("response_type") != "code":
                return self.send(400, "bad authorization request", "text/plain")
            approve = "/approve?" + urllib.parse.urlencode(query)
            self.send(200, f"""<!doctype html><meta name=viewport content="width=device-width,initial-scale=1">
<title>Mock sign-in</title><body style="font-family:sans-serif;margin:2em">
<h1>Mock identity provider</h1><p>Client: {html.escape(query.get("client_id", ""))}</p>
<p><a id=approve href="{html.escape(approve)}" style="font-size:1.4em">Sign in as Test User</a></p>
<p><a id=deny href="{html.escape(query["redirect_uri"])}?error=access_denied&state={html.escape(query.get("state", ""))}">Cancel</a></p>
""", "text/html; charset=utf-8")
        elif url.path == "/approve":
            code = secrets.token_urlsafe(16)
            codes[code] = {k: query.get(k) for k in ("client_id", "redirect_uri", "code_challenge", "nonce")}
            target = query["redirect_uri"] + "?" + urllib.parse.urlencode({"code": code, "state": query.get("state", "")})
            self.send(302, "", "text/plain", [("Location", target)])
        else:
            self.send(404, {"error": "not_found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        form = dict(urllib.parse.parse_qsl(self.rfile.read(length).decode()))
        if urllib.parse.urlsplit(self.path).path != "/token":
            return self.send(404, {"error": "not_found"})
        if form.get("grant_type") == "authorization_code":
            grant = codes.pop(form.get("code", ""), None)
            challenge = b64url(hashlib.sha256(form.get("code_verifier", "").encode()).digest())
            if grant is None or grant["redirect_uri"] != form.get("redirect_uri") or grant["code_challenge"] != challenge:
                return self.send(400, {"error": "invalid_grant"})
            self.send(200, tokens(grant["client_id"], grant["nonce"]))
        elif form.get("grant_type") == "refresh_token":
            client_id = refresh.pop(form.get("refresh_token", ""), None)
            if client_id is None:
                return self.send(400, {"error": "invalid_grant"})
            self.send(200, tokens(client_id))
        else:
            self.send(400, {"error": "unsupported_grant_type"})

    def log_request(self, code="-", size="-"):
        print(self.command, urllib.parse.urlsplit(self.path).path, code, flush=True)


if __name__ == "__main__":
    print(f"Mock OIDC provider at {ISSUER}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
