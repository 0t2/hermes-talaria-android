# 01 — Auth and connection

Server pin: `refs/hermes-agent` at tag `v0.23.5`, commit `a428f5344f777ccafe389c79d5b09384abef1437`.
All `Source:` paths are relative to `refs/hermes-agent`.

## Summary

- The dashboard is one FastAPI app (`hermes_cli/web_server.py`). It runs in one of two auth modes, fixed at process start by the bind host:
  - **Loopback mode** (`--host 127.0.0.1`, the default, and no non-loopback `dashboard.public_url`): no sign-in. Every `/api/*` route except a short public list needs the per-process session token, which the server injects into the SPA's `index.html`. The `Host` header must be a loopback name.
  - **Gated mode** (any other bind host, or a non-loopback `dashboard.public_url`): a `DashboardAuthProvider` must be registered or the server refuses to start. Requests carry either session cookies or `Authorization: Bearer <access token>`. `--insecure` is a no-op in this version; there is no unauthenticated remote mode.
- An Android client on a real network always meets gated mode. `GET /api/health` (public) says which mode is active (`auth_required`).
- The bundled password provider is `basic` (`plugins/dashboard_auth/basic`), configured by `HERMES_DASHBOARD_BASIC_AUTH_*` or `dashboard.basic_auth.*`. Access token lifetime 12 h by default, refresh token 30 days.
- Two ways to hold a gated session:
  - **Cookie session**: `POST /auth/password-login` sets `hermes_session_at` / `hermes_session_rt` / `hermes_session_provider`; the server refreshes transparently and rewrites the cookies.
  - **Native token flow** (RFC 8252 shape, meant for apps): `GET /auth/native/authorize` → sign-in → `POST /auth/native/token` returns the tokens as JSON; `POST /auth/native/refresh` rotates them. No session cookie is ever set.
- WebSocket upgrades never read cookies or `Authorization`. In gated mode they take a single-use 30 s ticket from `POST /api/auth/ws-ticket` (`?ticket=` or a subprotocol) or `?token=<access token>`. In loopback mode they take `?token=<session token>` and the peer must be loopback.
- `web_routers/oauth.py` is model-provider OAuth (`/api/providers/oauth*`), not dashboard sign-in. It belongs to file 04.
- `/api/pairing*` approves messaging-platform users (Telegram and similar). It is not client pairing.
- `/api/webapp-access*` and `/api/gateway-connections*` answer 404 on `hermes dashboard`; they exist only on other launch surfaces.
- There is no relay or pairing for dashboard clients: the user makes the dashboard reachable (LAN, Tailscale Serve or a reverse proxy) and turns sign-in on. See [Reaching the dashboard](#reaching-the-dashboard-what-the-user-sets-up).

## Endpoints

| Method | Path | Priority |
|---|---|---|
| GET | `/api/health` | P0 |
| GET | `/api/status` | P0 |
| GET | `/api/auth/providers` | P0 |
| GET | `/auth/native/authorize` | P0 |
| POST | `/auth/password-login` | P0 |
| POST | `/auth/native/token` | P0 |
| POST | `/auth/native/refresh` | P0 |
| GET | `/api/auth/me` | P0 |
| POST | `/api/auth/ws-ticket` | P0 |
| POST | `/auth/logout` | P1 |
| GET | `/auth/login` | P2 |
| GET | `/auth/callback` | P2 |
| GET | `/api/pairing` | P2 |
| POST | `/api/pairing/approve` | P2 |
| POST | `/api/pairing/revoke` | P2 |
| POST | `/api/pairing/clear-pending` | P2 |
| GET | `/login` | skip |
| GET | `/api/host/identity` | skip |
| GET | `/api/health/idle` | skip |
| POST | `/api/health/retirement` | skip |
| GET | `/api/ssh/ownership` | skip |
| GET, POST | `/api/webapp-access/{status,start,stop,restart}` (4 routes) | skip |
| GET, POST, DELETE | `/api/gateway-connections*` (15 routes) | skip |
| POST | `/api/webapp/socket-ticket`, `/api/webapp/window-ticket` (2 routes) | skip |
| any | `/api/peer/{path}` | skip |

Count by route: P0 9, P1 1, P2 6, skip 27.

Not in this file: the rest of `web_routers/status.py` (`/api/system/stats`, `/api/curator*`, `/api/learning/*`, `/api/portal`, `/api/cloud/agents`, `/api/ops/*`, `/api/logs`) belongs to file 05; `/api/providers/oauth*` belongs to file 04; the `/api/ws` message protocol belongs to file 02 (only its upgrade credentials are specified here).

## How the app is assembled

Source: `hermes_cli/web_server.py`. (`hermes_cli/web_server_dashboard.py` holds the SPA mount, themes and plugin API mounting, not the auth wiring.)

`app = FastAPI(...)` at `web_server.py:213`. Middleware, listed outermost first (Starlette runs the last-registered middleware first):

| Order | Middleware | Source | What it does |
|---|---|---|---|
| 1 | `_LocalOriginCORSMiddleware` | `web_server.py:581-595` | CORS for trusted loopback origins only. Irrelevant to a client that sends no `Origin`. |
| 2 | `_dashboard_health_middleware` | `web_server.py:558` | Counts 5xx; never alters a response. |
| 3 | `_token_auth_seam` | `web_server.py:485` | `/api/peer/*` → peer-pass check. `X-Hermes-Gateway-Ticket` header → same-machine Desktop grant (absent header is inert). Registered "token routes" → machine bearer tokens. |
| 4 | `auth_middleware` (legacy) | `web_server.py:462` | Loopback mode only: 401 on `/api/*` without the session token. |
| 5 | `_dashboard_auth_gate` → `gated_auth_middleware` | `web_server.py:452`, `dashboard_auth/middleware.py:281` | Gated mode only: bearer or cookie session, refresh, 401/redirect. |
| 6 | `PluginApiWebSocketGate`, `_plugin_api_runtime_gate` | `web_server.py:418-449` | Disabled plugin APIs → 404 (file 05). |
| 7 | `host_header_middleware` | `web_server.py:387` | `Host` validation, 400 on mismatch. |
| 8 | `ChatFileUploadLimitMiddleware` | `web_server.py:294` | Body caps for `/api/chat/file-upload` and `/api/chat/image-upload` (file 03). |
| 9 | `AuthBodyLimitMiddleware` | `web_server.py:218`, `dashboard_auth/body_limit.py` | 64 KiB cap on public `POST /auth/*` bodies. |

Routers are included at `web_server.py:829-881`; the dashboard-auth router (`dashboard_auth/routes.py`) is always mounted and the middleware decides enforcement.

### Mode selection

Source: `web_server.py:981` (`_configure_auth_gate`), `web_server_boundary.py:113-125`.

- `auth_required = bind host not in {localhost, 127.0.0.1, ::1}` OR `dashboard.public_url` / `HERMES_DASHBOARD_PUBLIC_URL` names a non-loopback host.
- RFC 1918, CGNAT and link-local binds count as public.
- `--insecure` is accepted and ignored (warning logged).
- Gated with no registered provider → the process exits at start with instructions.
- Exception: a Desktop-owned loopback backend (`HERMES_DESKTOP=1` plus a provisioned token) ignores `public_url`. Not relevant to Android.
- Defaults: `hermes dashboard --host 127.0.0.1` (`subcommands/dashboard.py:19`), port 9119 (`main_dashboard.py:54`).

### Public paths (no credential in either mode)

Source: `dashboard_auth/public_paths.py:9`, `dashboard_auth/middleware.py:44-63`.

- Exact match, both modes: `/api/health`, `/api/status`, `/api/config/defaults`, `/api/config/schema`, `/api/model/info`, `/api/dashboard/themes`, `/api/dashboard/plugins`, `/api/cron/fire` (carries its own JWT).
- Prefix match, gated mode: `/auth/login`, `/auth/callback`, `/auth/native/authorize`, `/auth/native/token`, `/auth/native/refresh`, `/auth/password-login`, `/auth/logout`, `/login`, `/api/auth/providers`, `/api/mcp/oauth/callback/`, `/webapp/gateway-connections/oauth/callback`, `/assets/`, `/dashboard-plugins/`, `/favicon.ico`, `/ds-assets/`, `/fonts/`, `/fonts-terminal/`, and exactly `/apple-touch-icon.png`.
- In loopback mode nothing outside `/api/` is gated (the legacy middleware only looks at `/api/*`), so `/auth/*` and `/` are reachable without a token.
- `/api/status` is matched exactly: `/api/status/anything` is not public.

### Loopback mode credentials

Source: `web_server.py:229-330`, `web_server_session_token.py`, `web_server_dashboard.py:186-234`.

- The session token is `HERMES_DASHBOARD_SESSION_TOKEN` (literal, or `file:<path>`), else `secrets.token_urlsafe(32)` minted per process start.
- Accepted as `X-Hermes-Session-Token: <token>` or `Authorization: Bearer <token>` (constant-time compare). `?token=` is accepted only on `/api/files/download`.
- The token is written into `index.html` as `window.__HERMES_SESSION_TOKEN__="<token>";` together with `window.__HERMES_AUTH_REQUIRED__=false;`. In gated mode the token is not injected and `__HERMES_AUTH_REQUIRED__` is `true`.
- Failure: `401 {"detail": "Unauthorized"}`.
- `POST /api/auth/ws-ticket` answers 401 in this mode (no `Session` exists); WebSockets use `?token=`.

### Gated mode: how a request is authenticated

Source: `dashboard_auth/middleware.py:281-360`.

In order:

1. Public path → served.
2. `Authorization: Bearer <token>` present (scheme case-insensitive) → `verify_session` across all session providers. Valid → served, no cookie read or written, no server-side refresh. Invalid → 401 `session_expired` (see below). A bearer always wins: an invalid bearer is not rescued by valid cookies.
3. No bearer: read the session cookies.
   - Non-safe method with cookies and a `Sec-Fetch-Site` header of `same-site` or `cross-site` → `403 {"detail": "Cookie-authenticated writes must come from this dashboard's own page."}`. A client that sends no `Sec-Fetch-Site` is not judged.
   - No cookies at all: `X-Hermes-Session-Token` is tried against the `session-token` provider only; otherwise 401 `unauthenticated` (HTML paths get a 302 to `/login`, or to `/auth/login` when exactly one non-password provider is registered).
   - Access-token cookie valid → served.
   - Access-token cookie missing or invalid → refresh with the refresh-token cookie (off the event loop, concurrent refreshes of one token coalesced by `dashboard_auth/refresh_singleflight.py`). Success → the request is served and the response carries rotated `Set-Cookie` headers. Failure → 401 `session_expired` and the session cookies are cleared.
4. Provider outage at any step → `503 {"detail": "Auth provider '<name>' unreachable"}`; cookies are kept. This is not a sign-out.

Gate 401 body for `/api/*` paths (`middleware.py:110-125`):

```json
{"error": "unauthenticated" | "session_expired",
 "detail": "Unauthorized",
 "reason": "no_cookie" | "invalid_or_expired_session" | "signed_out",
 "login_url": "/login" | "/login?next=<urlencoded path>"}
```

- `error` is `session_expired` exactly when `reason` is `invalid_or_expired_session`.
- `reason: signed_out` occurs only on the gateway's Webapp surface.
- Non-`/api/` paths get `302 Location: <login_url>` instead.

Route-level 401s raised by handlers (`_require_session`, `_require_token`) are `{"detail": "Unauthorized"}`.

### Cookies

Source: `dashboard_auth/cookies.py`.

| Cookie (bare name) | Value | Max-Age | Notes |
|---|---|---|---|
| `hermes_session_at` | access token | seconds to the token's `exp`, floor 60 | |
| `hermes_session_rt` | refresh token | 30 days | Only set when the provider returned one. |
| `hermes_session_provider` | provider name, e.g. `basic` | 30 days | Non-secret routing hint for refresh. |
| `hermes_session_pkce` | base64url(JSON) without padding: `state`, `verifier`, `provider`, optional `next`, optional `broker` | 10 min | Set on `/auth/login` and `/auth/native/authorize`. |
| `hermes_sso_attempt` | `1` | 60 s | Browser auto-SSO loop guard. |
| `hermes_webapp_signin` | HMAC binding | 30 days | Gateway Webapp surface only. |

- All are `HttpOnly`, `SameSite=Lax`, `Path=/` (or the `X-Forwarded-Prefix` value).
- `Secure` is set only when the request scheme is `https` (`detect_https`, `cookies.py:256`). `X-Forwarded-Proto` is honoured only in gated mode and only from loopback or `dashboard.trusted_proxies` peers (`web_server.py:1087-1095`).
- The cookie **name changes with the scheme** (`_resolved_name`, `cookies.py:58`): bare name over HTTP; `__Host-<name>` over HTTPS with no proxy prefix; `__Secure-<name>` over HTTPS behind `X-Forwarded-Prefix`. Over HTTPS the server reads only the variant it would set; over HTTP it tries all three.
- Over HTTPS the PKCE cookie is `SameSite=None; Secure`.
- On the Gateway Webapp every name gets a `_<16 hex>` suffix derived from the Gateway home path. The standalone Dashboard uses the bare name. For native password sign-in Talaria passes the exact PKCE cookie name and value from the authorize response to the password endpoint. [Hermes Webapp sign-in](https://github.com/NousResearch/hermes-agent/blob/326bc6eabae2c0bdf289fccb41f7b0c443adaf18/hermes_cli/webapp_sign_in.py)
- So over `http://10.0.2.2:9119` the cookies are plain `hermes_session_at=...` with no `Secure` flag. A standard cookie jar stores and returns them.

### Checks that can reject a non-browser client

| Check | Source | Behaviour |
|---|---|---|
| `Host` header | `web_server.py:387`, `web_server_boundary.py:84` | Bound to `0.0.0.0` / `::`: any host accepted. Bound to a loopback name: `Host` must be `localhost`, `127.0.0.1` or `::1` (port ignored). Bound to a specific address: `Host` must equal it. The `dashboard.public_url` hostname is always accepted. Mismatch → `400 {"detail": "Invalid Host header. Dashboard requests must use the bound hostname or the configured public hostname."}` |
| `Host` syntax | `web_server_boundary.py:50` | Must be a bare authority: no scheme, path, userinfo or whitespace; IPv6 only in brackets. |
| Auth body size | `dashboard_auth/body_limit.py` | Public `POST /auth/*` bodies over 64 KiB → `413 {"detail": "Request body too large"}`. |
| Cookie CSRF | `middleware.py:250`, `request_utils.py:55` | Only for cookie-authenticated non-GET requests that carry `Sec-Fetch-Site: same-site/cross-site`. Bearer requests skip it. On the gateway Webapp surface the rule is stricter (own origin only). |
| CORS | `web_server.py:575-595` | Only trusted loopback origins get CORS headers. A client without `Origin` is unaffected. |
| WS `Host` / `Origin` | `web_server_boundary.py:253` | Same `Host` rule. An `Origin` header, if sent with an http(s) scheme, must name an accepted host; no `Origin`, or a non-http(s) scheme, passes. |
| WS peer address | `web_server_boundary.py:176` | Loopback mode: the TCP peer must be loopback. Gated mode: any peer. |
| WS frame size | `web_server.py:1101` | `ws_max_size` 384 MiB. |
| WS keepalive | `web_server.py:1060-1097` | Loopback bind: server sends no pings. Other binds: `dashboard.ws_ping_interval` / `ws_ping_timeout`, default 20 s / 20 s. |
| Path prefix | `dashboard_auth/prefix.py` | Behind `X-Forwarded-Prefix: /hermes` every route lives under the prefix and cookie `Path` is the prefix. A client should treat the base URL as origin plus optional path and append routes to it. |
| Client IP | `request_utils.py:20` | Rate limits and native pending caps key on the ASGI peer. `X-Forwarded-For` is honoured only from trusted proxies, in gated mode. |

`dashboard.public_url` (env `HERMES_DASHBOARD_PUBLIC_URL`): used verbatim for the OAuth `redirect_uri`; its hostname is trusted by the Host and WS Origin checks; a non-loopback value engages gated mode; `/auth/login` and `/auth/native/authorize` started on another hostname 302 to the same path on the public host (adds `public_host_hop=1`).

### The `basic` provider

Source: `plugins/dashboard_auth/basic/__init__.py`.

| Setting | Env | config.yaml | Default |
|---|---|---|---|
| Username | `HERMES_DASHBOARD_BASIC_AUTH_USERNAME` | `dashboard.basic_auth.username` | unset = provider not registered |
| Password hash | `HERMES_DASHBOARD_BASIC_AUTH_PASSWORD_HASH` | `dashboard.basic_auth.password_hash` | `scrypt$n$r$p$salt$dk` |
| Plain password | `HERMES_DASHBOARD_BASIC_AUTH_PASSWORD` | `dashboard.basic_auth.password` | hashed in memory at start; the env value overrides a configured hash |
| Signing secret | `HERMES_DASHBOARD_BASIC_AUTH_SECRET` | `dashboard.basic_auth.secret` | random per process |
| Access TTL | `HERMES_DASHBOARD_BASIC_AUTH_TTL_SECONDS` | `dashboard.basic_auth.session_ttl_seconds` | 43200 s (12 h), minimum 60 |

- Env wins over config when non-empty.
- Provider name `basic`, display name `Username & Password`, one account.
- Tokens are opaque to the client: base64url(JSON claims + HMAC-SHA256). Do not parse them.
- Refresh token lifetime is fixed at 30 days. Each refresh mints a new access token and a new refresh token with a fresh 30-day expiry. The old refresh token stays valid until its own expiry (no reuse detection).
- With no signing secret configured, every session dies when the server restarts.
- Changing the username or password invalidates every session.
- Logout revokes the whole login chain (shared `sid`), persisted in `<hermes home>/dashboard_auth/basic-revoked-sessions.json`.
- Session identity: `user_id` = username, `email` = `""`, `display_name` = username, `org_id` = `""`.

Other bundled providers: `nous` (Nous Portal OAuth), `self_hosted` (OIDC), `session-token` (the deployment token `HERMES_DASHBOARD_SESSION_TOKEN` as a non-interactive bearer; `plugins/dashboard_auth/session_token/__init__.py`), `drain` (machine token, not a session). Token lifetimes of `nous` and `self_hosted` are UNVERIFIED (their plugin code was not traced for this file).

## Endpoint reference

### GET /api/health
- Source: `hermes_cli/web_routers/status.py:124` (`get_health`)
- Auth: none (public in both modes)
- Request: no parameters
- Response: `200 {"ok": true, "version": string, "displayVersion": string, "commit": string, "auth_required": boolean}`. `auth_required` true = gated mode. Cheap: no config, gateway or plugin work.
- Android priority: P0 — first request to a typed address: proves it is Hermes and tells which auth mode applies.

### GET /api/status
- Source: `hermes_cli/web_routers/status.py:591` (`get_status`); auth fields from `status.py:406` (`_auth_gate_status`); redaction in `web_routers/status_public.py`
- Auth: none. A caller that also presents a valid credential (bearer, cookies, or the loopback token) gets unredacted diagnostics.
- Request: query `profile` (string, optional; `""` or `current` = the dashboard's own profile; unknown name → 400/404)
- Response: `200` JSON object:
  - `version` string, `release_date` string
  - `auth_required` boolean
  - `auth_providers` string[] — names of all registered providers, including non-interactive ones such as `session-token`
  - `auth_flows` string[] — `[]` in loopback mode; `["cookie"]` in gated mode, plus `"native_pkce"` when at least one interactive provider exists
  - `peer_access` integer (0 = no peer passes)
  - `gateway_running` boolean, `gateway_state` string or null, `gateway_exit_reason`, `gateway_updated_at`, `gateway_heartbeat_stale_s` number or null, `gateway_shared_with`, `gateway_busy` boolean, `gateway_drainable` boolean, `restart_drain_timeout` number
  - `gateway_platforms` object keyed by platform (entry shape UNVERIFIED here; reduced to bounded codes for unverified callers)
  - `active_agents` integer, `active_sessions` integer
  - `config_version`, `latest_config_version`, `can_update_hermes` boolean, `import_keep_host` 1, `nous_session_valid` string
  - `install_id` string (omitted when unavailable), `shared_profile_warning` boolean
  - `components` object: `gateway {status, state}`, `dashboard {status, recent_unhandled_errors, last_error_at, selftest}`, `storage {status, reason?}`, `platforms {status, configured, connected}`; each `status` is `ok` or `degraded`
  - `overall` `"ok"` or `"degraded"`
  - `memory`, `disk` objects with at least `pressure` (other keys UNVERIFIED), optional `fts_rebuild {pending, total, indexed, percent}`
  - `profiles` string[], `parked_profiles` string[], `isolated_profile`, `gateway_mode` string, `multiplex_standalone_reason` (null for unverified callers)
  - Loopback mode only: `hermes_home`, `config_path`, `env_path`, `gateway_pid`, `gateway_health_url`, `gateways`
  - Verified caller on a gated dashboard of a Hermes Cloud agent: `webapp_state`, optional `webapp_url`
  - Verified caller, Hermes 1.0.0 (`status.py:717`): `fs_rename` boolean, whether `POST /api/fs/rename` works for the profile asked about (`true` for a local backend, the result of a check on the SSH machine for `ssh`, `false` otherwise), and `fs_rename_pending: true` while that check has not finished. Missing on 0.23.6.
- Android priority: P0 — discovers `auth_flows` and `auth_providers` before sign-in; later a cheap liveness and version probe.

### GET /api/auth/providers
- Source: `hermes_cli/dashboard_auth/routes.py:282` (`api_auth_providers`)
- Auth: none in gated mode; session token in loopback mode
- Request: no parameters
- Response: `200 {"providers": [{"name": string, "display_name": string, "supports_password": boolean}]}`. Lists interactive providers only: a deployment that authenticates solely with `session-token` answers `{"providers": []}`. `503 {"detail": "no auth providers registered"}` when no session provider exists. In loopback mode this path is not public: without the session token it answers `401 {"detail": "Unauthorized"}`, so check `auth_required` from `/api/health` first.
- Android priority: P0 — picks the provider name to send to the sign-in routes and tells whether a password form applies.

### GET /auth/native/authorize
- Source: `hermes_cli/dashboard_auth/routes.py:380` (`auth_native_authorize`); store in `dashboard_auth/native_flow.py`
- Auth: none
- Request (query):
  - `code_challenge` string, required — base64url(SHA-256(verifier)) without padding
  - `code_challenge_method` string, required — must be `S256` (case-insensitive)
  - `redirect_uri` string, required — `http://127.0.0.1[:port][/path][?query]` or `http://[::1]...`. `localhost`, https, userinfo, fragments, backslashes and control characters are rejected. The server never connects to it; it only builds the final redirect string from it.
  - `state` string, optional — echoed back on the final redirect
  - `provider` string, optional — empty auto-selects the only interactive provider
- Response:
  - Password provider: `302 Location: /login` and `Set-Cookie: hermes_session_pkce=<base64url JSON {"provider","broker"}>` (10 min).
  - OAuth provider: `302` to the identity provider, PKCE cookie additionally carries `state` and `verifier`.
  - No `provider` and several interactive providers: `200` HTML chooser page (no cookie, nothing allocated).
  - `302` to the public host first when `dashboard.public_url` names another hostname.
  - Errors (`{"detail": string}`): 400 `code_challenge_method must be S256`, 400 `code_challenge required`, 400 `redirect_uri required` or a `native redirect_uri ...` message, 404 `Unknown provider: '<name>'`, 400 `Provider does not support native login: '<name>'`, 503 `native-flow authorization store at capacity` or `too many pending native authorizations from this address`, 503 `Provider unreachable: ...`.
- Limits: a pending authorization lives 600 s; at most 8 pending per client IP and 256 entries overall. A pending entry is consumed only by a successful sign-in.
- Android priority: P0 — first leg of the recommended sign-in. For a password provider the app can call it directly without a browser (see "Recommended Android sign-in flow").

### POST /auth/password-login
- Source: `hermes_cli/dashboard_auth/routes.py:542` (`auth_password_login`); rate limit `routes.py:481-525`
- Auth: none
- Request: JSON body
  - `provider` string, required, max 128 chars
  - `username` string, required
  - `password` string, required
  - `next` string, optional — post-login path for the cookie flow; ignored unless it is a safe same-origin path outside `/login`, `/auth/`, `/api`
  - Optional `Cookie: hermes_session_pkce=...` from `/auth/native/authorize` switches the call to the native flow.
- Response:
  - Cookie flow (no `broker` in the PKCE cookie): `200 {"ok": true, "next": "/" | <safe path>}` with `Set-Cookie` for `hermes_session_at`, `hermes_session_rt`, `hermes_session_provider`.
  - Native flow (`broker` present): `200 {"ok": true, "next": "<redirect_uri>?code=<code>&state=<state>"}`. No session cookies; the PKCE cookie is cleared. The code is single-use and lives 120 s.
  - Errors (`{"detail": string}`): 429 `Too many login attempts. Try again shortly.`; 404 `Unknown provider` (also for a non-password provider); 400 `This native sign-in was started for a different provider; ...`; 401 `Invalid credentials`; 400 `Native login expired or unknown; restart sign-in.`; 503 `Provider unreachable: ...`; 500 `Provider misconfigured`; 413 over 64 KiB; 422 for a malformed body (FastAPI default shape, UNVERIFIED).
- Rate limit: 10 attempts per 60 s per client IP, process-local, sliding window. Successful logins count as attempts.
- Android priority: P0 — the credential check.

### POST /auth/native/token
- Source: `hermes_cli/dashboard_auth/routes.py:682` (`auth_native_token`); `native_flow.py:145` (`redeem_code`)
- Auth: none (the code plus PKCE verifier is the credential)
- Request: JSON `{"code": string, "code_verifier": string}`
- Response: `200`
  ```json
  {"access_token": "...", "refresh_token": "...", "token_type": "Bearer",
   "expires_at": 1767225600, "provider": "basic", "user_id": "admin"}
  ```
  `expires_at` is unix seconds (the access token's expiry). `refresh_token` may be `""` for a provider without refresh. Any failure → `400 {"detail": "Invalid or expired authorization code."}`; the code is consumed even when the verifier is wrong.
- Android priority: P0 — yields the bearer tokens.

### POST /auth/native/refresh
- Source: `hermes_cli/dashboard_auth/routes.py:703` (`auth_native_refresh`)
- Auth: none (the refresh token is the credential)
- Request: JSON `{"refresh_token": string, "provider": string}`; `provider` is optional and only orders the provider lookup
- Response: `200` same shape as `/auth/native/token`. Store both returned tokens. Errors: `400 {"detail": "refresh_token required"}`; `401 {"error": "session_expired", "detail": "Refresh token expired or invalid; start a new sign-in."}`; `503 {"detail": "Auth provider ... unreachable"}` (keep the tokens and retry later).
- Notes: concurrent refreshes of one token are coalesced server-side. On the gateway Webapp surface only tokens issued by the native flow are renewable here; on `hermes dashboard` any refresh token of a session provider works.
- Android priority: P0 — keeps the session alive without the password.

### GET /api/auth/me
- Source: `hermes_cli/dashboard_auth/routes.py:628` (`api_auth_me`)
- Auth: gated mode: bearer or session cookie. Loopback mode: the session token.
- Request: no parameters
- Response: `200 {"user_id": string, "email": string, "display_name": string, "org_id": string, "provider": string, "expires_at": integer}`. Loopback mode returns the fixed identity `{"user_id": "local", "email": "", "display_name": "Local", "org_id": "", "provider": "loopback", "expires_at": 0}`. Errors: gate 401 (see above) or `401 {"detail": "Unauthorized"}`.
- Android priority: P0 — cheapest authenticated call; validates stored tokens at launch and names the signed-in user.

### POST /api/auth/ws-ticket
- Source: `hermes_cli/dashboard_auth/routes.py:660` (`api_auth_ws_ticket`); `dashboard_auth/ws_tickets.py`
- Auth: gated mode only: bearer, session cookie, or `X-Hermes-Session-Token` for the `session-token` provider. In loopback mode it always answers `401 {"detail": "Unauthorized"}`.
- Request: empty body
- Response: `200 {"ticket": string, "ttl_seconds": 30}`. The ticket is 32 random bytes base64url, single-use, valid 30 s, held in process memory (lost on restart). It carries no socket name, so it opens `/api/ws`, `/api/pty`, `/api/events`, `/api/pub`, `/api/console` and the audio streams, but not `/api/host-terminal`.
- Android priority: P0 — one ticket per WebSocket connect or reconnect.

### POST /auth/logout
- Source: `hermes_cli/dashboard_auth/routes.py:592` (`auth_logout`)
- Auth: none (public). It acts only on the session **cookies** it receives; a bearer header is ignored.
- Request: no body. `Cookie: hermes_session_rt=<refresh token>` and/or `hermes_session_at=<access token>` (use the `__Host-` names over HTTPS).
- Response: `302 Location: /login` with cookie deletions. Revocation is best effort on every provider and never fails the request.
- Android priority: P1 — sign-out should revoke server-side; deleting local tokens alone leaves the refresh token valid for up to 30 days.

### GET /auth/login
- Source: `hermes_cli/dashboard_auth/routes.py:301` (`auth_login`)
- Auth: none
- Request: query `provider` string (required), `next` string (optional)
- Response: OAuth provider: `302` to the identity provider plus the PKCE cookie. Password provider: `302` to `/login[?next=]`. `404 {"detail": "Unknown provider: ..."}`, `503 {"detail": "Provider unreachable: ..."}`.
- Android priority: P2 — browser leg of the cookie flow for OAuth providers; not needed with the native flow.

### GET /auth/callback
- Source: `hermes_cli/dashboard_auth/routes.py:433` (`auth_callback`)
- Auth: none (PKCE cookie plus `state`)
- Request: query `code`, `state`, `error`, `error_description` (set by the identity provider)
- Response: cookie flow: `302` to the landing path with session cookies. Native flow (`broker` in the PKCE cookie): `302 Location: <redirect_uri>?code=<code>&state=<state>`, no session cookies. Errors 400 (`Missing PKCE state cookie`, `OAuth state mismatch (CSRF check failed)`, `Invalid code: ...`, `OAuth error from provider: ...`), 503.
- Android priority: P2 — browser leg of OAuth-provider sign-in; the app only receives the final loopback redirect.

### GET /login
- Source: `hermes_cli/dashboard_auth/routes.py:272` (`login_page`); HTML in `dashboard_auth/login_page.py`
- Auth: none
- Request: query `next` (optional)
- Response: `200 text/html` sign-in page. Its script posts `{provider, username, password, next}` to `/auth/password-login` with same-origin cookies and navigates to the returned `next`.
- Android priority: skip — a native form replaces it.

### GET /api/pairing
- Source: `hermes_cli/web_routers/ops.py:84` (`list_pairing`); store in `gateway/pairing.py`
- Auth: bearer or session cookie (gated); session token (loopback)
- Request: query `profile` (optional)
- Response: `200 {"pending": [{"platform": string, "request_id": string, "user_id": string, "user_name": string, "age_minutes": integer}], "approved": [{"platform": string, "user_id": string, "user_name": string, "approved_at": number}]}`
- Android priority: P2 — manages messaging-platform users, not this client; conceptually part of file 05.

### POST /api/pairing/approve
- Source: `hermes_cli/web_routers/ops.py:91` (`approve_pairing`); body model `web_models.py:393`
- Auth: as above
- Request: JSON `{"platform": string, "request_id": string = "", "code": string = "", "profile": string | null}`; one of `request_id` or `code` is required
- Response: `200 {"ok": true, "user": <object>}` (shape of `user` UNVERIFIED: return value of `PairingStore.approve_request` / `approve_code` was not traced). `400 {"detail": "platform and request_id or code are required"}`, `404`, `429` after too many failed code approvals.
- Android priority: P2 — messaging admin.

### POST /api/pairing/revoke
- Source: `hermes_cli/web_routers/ops.py:120` (`revoke_pairing`); body model `web_models.py:399`
- Auth: as above
- Request: JSON `{"platform": string, "user_id": string, "profile": string | null}`
- Response: `200 {"ok": true}`; `400`, `404`
- Android priority: P2 — messaging admin.

### POST /api/pairing/clear-pending
- Source: `hermes_cli/web_routers/ops.py:131` (`clear_pending_pairing`)
- Auth: as above
- Request: query `profile` (optional)
- Response: `200 {"ok": true, "cleared": integer}`
- Android priority: P2 — messaging admin.

### GET /api/host/identity, GET /api/health/idle, POST /api/health/retirement, GET /api/ssh/ownership
- Source: `hermes_cli/web_routers/status.py:138`, `:167`, `:177`, `:114`
- Auth: `_require_token` (loopback session token, or a gated session)
- Request: none, except retirement: JSON `{"action": "prepare" | "commit" | "cancel", "token": string}`
- Response: host identity `{"ok": true, "protocolVersion": 1, "pid": integer, "role": string, "servesSpa": boolean}`; idle `{"ok": true, "idle": boolean, ...}`; ssh ownership `{"ok": true, "sshOwnerNonce": string, "protocolVersion": 1, "runtimeIntact": boolean}` or 404
- Android priority: skip — process-lifecycle plumbing for `hermes serve` and Hermes Desktop.

### /api/webapp-access/{status,start,stop,restart}
- Source: `hermes_cli/web_routers/webapp_access.py:172`, `:198`, `:238`, `:252`
- Auth: a same-machine native Desktop grant only (`owner_on_this_machine`); every other credential → `403 {"detail": "Web Access can only be changed from the Hermes app on this computer."}`. The router is mounted only where the surface policy has `web_access` (`web_server_surface.py:59`): 404 on `hermes dashboard`.
- Request: `GET status?profile=`; `POST start` JSON `{"mode": string, "public_url": string | null}`; `POST stop`, `POST restart`
- Response: UNVERIFIED (returns `webapp_access.access_status()`, not traced)
- Android priority: skip — turns the gateway's own Webapp listener on and off from Hermes Desktop; no remote client can call it.

### /api/gateway-connections*
- Source: `hermes_cli/web_routers/gateway_connections.py:41-90` (7 routes: list, save, delete, `launch-mode`, `last-used`, `{id}/primary`, `{id}/test`) and `gateway_connections_reach.py:73-143` (8 routes: `{id}/oauth` GET/DELETE, `oauth/start`, `oauth/complete`, the OAuth callback page, `{id}/ssh` GET/POST/DELETE)
- Auth: session required; mounted only on the `webapp` surface (`web_server.py:872-873`): 404 on `hermes dashboard`
- Request / Response: `{"ok": true, "registry": ...}` envelope; shapes UNVERIFIED (not traced)
- Android priority: skip — the browser Webapp's list of other saved gateways; it says nothing about how a client reaches this host.

### POST /api/webapp/socket-ticket, POST /api/webapp/window-ticket
- Source: `hermes_cli/web_routers/webapp.py:228`, `:155`
- Auth: Webapp surface only
- Socket ticket: query `socket=host-terminal` mints `{"ticket": string, "ttl_seconds": int}` for a single upgrade to `/api/host-terminal`. The standalone Dashboard returns 404 for this ticket type. Window ticket fields remain unverified here.
- Android: Manage Hermes → Gateway → Open host terminal mints a fresh host-terminal ticket before opening or closing a shell. Android chat uses `/api/auth/ws-ticket`.

### ANY /api/peer/{path}
- Source: `hermes_cli/web_routers/peer.py:277`; guard `dashboard_auth/peer_pass.py`
- Auth: a peer pass bearer minted for this agent (provider with `supports_peer_pass`). No such provider → `404 {"error": "peer_access_unavailable", ...}`. Session cookies and session tokens never open it.
- Request / Response: proxies a fixed route list to the gateway's API server on loopback
- Android priority: skip — agent-to-agent access for Hermes Cloud (`hermes peer`), not a client transport.

## WebSocket authentication

Source: `hermes_cli/web_server_chat.py:204` (`_ws_auth_reason`), `:377` (`_consume_ws_ticket`); route gates in `hermes_cli/web_routers/chat_ws.py:102` and `web_server_chat.py:447`.

HTTP middleware does not run for WebSocket routes. Each route checks, before accepting: credential, then `Host`/`Origin`, then peer address.

Credentials read on the upgrade request, gated mode, in this order:

1. `?internal=<value>` — server-spawned children only.
2. A ticket from `POST /api/auth/ws-ticket`, as either:
   - query `?ticket=<ticket>`, or
   - `Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.<ticket>` (exactly one ticket protocol and `hermes-gateway-v1` must both be offered; the server selects `hermes-gateway-v1`). This keeps the ticket out of the URL.
3. `?token=<access token>` — verified like a bearer, so a native-flow access token or the deployment session token works. The loopback session token is refused in gated mode.

Loopback mode: `?token=<session token>` only, and the peer must be loopback.

Not read: `Cookie`, `Authorization`, `X-Hermes-Session-Token`. (`X-Hermes-Gateway-Ticket`, if present, is judged alone and is refused on core sockets; do not send it.)

Refusal codes sent as a close before accept:

| Socket | Bad credential | Host/Origin or peer refused | Chat disabled |
|---|---|---|---|
| `/api/ws`, `/api/pub`, `/api/events` | 4401 | 4403 | 4403 |
| `/api/console`, `/api/pty`, `/api/host-terminal` | 4401 | 4403 (host/origin), 4408 (peer) | 4404 |

What a client observes for a pre-accept close (an HTTP 403 on the handshake versus a close frame) depends on uvicorn and is UNVERIFIED from this repo.

Ticket rules (`web_session_sockets.py:52`): single use; 30 s; a ticket minted with a display or host-terminal purpose opens only that socket. No check in the auth layer re-validates an open socket when the access token later expires (socket lifetime is file 02's subject).

## Reaching the dashboard: what the user sets up

Hermes has no relay, cloud account or device pairing for dashboard clients. The phone talks straight to the
dashboard, so **the user has to make it reachable and turn sign-in on themselves**; Talaria only takes an
address and signs in. The rules that force this are in "Mode selection" above: the default bind is loopback
(nothing else can connect), and any other bind or a non-loopback `dashboard.public_url` puts the server in
gated mode, which refuses to start without an auth provider. In practice the user sets
`HERMES_DASHBOARD_BASIC_AUTH_USERNAME`, `_PASSWORD` and `_SECRET` (the secret keeps sessions across
restarts) and picks one of the shapes below.

| Shape | Server side | Address in the app | Reaches from |
|---|---|---|---|
| Same network | `hermes dashboard --host 0.0.0.0 --port 9119 --no-open` | `http://<lan-ip>:9119` | that LAN only |
| Tailscale Serve | dashboard on the default `127.0.0.1:9119`; `tailscale serve --bg 9119`; `dashboard.public_url: https://<machine>.<tailnet>.ts.net` | `https://<machine>.<tailnet>.ts.net` | any device on the user's tailnet; nothing opened to the internet |
| Own domain / reverse proxy / tunnel (nginx, Caddy, Cloudflare Tunnel, Pangolin, ...) | proxy → `http://127.0.0.1:9119`; `dashboard.public_url` = the HTTPS address | `https://<their host>[/prefix]` | the internet, behind whatever the proxy adds |
| Container or NAS | as above, with Tailscale installed on the host or NAS, not inside the container; the stock image already binds `0.0.0.0` (see "Emulator and loopback notes") | `http://<host-ip>:9119` or the `ts.net` address | as above |

**Start the dashboard from the folder chats should work in.** `terminal.cwd` in `~/.hermes/config.yaml` is `.` by
default, which means "the session's own folder"; a chat opened without one (as every chat started from Talaria
without choosing a project is) inherits the working directory of the dashboard process. Started from a
project's checkout, `hermes dashboard` therefore puts every such chat, and the agent's terminal and file tools,
inside that checkout. Start it from the home folder (`cd ~ && hermes dashboard ...`), or set `terminal.cwd` to an
absolute path. To see where a running one stands: `lsof -a -p <pid> -d cwd`. Observed on a v0.23.4 host, where a
dashboard started from a repository worktree gave its chats that worktree.

Why `dashboard.public_url` matters for Serve and proxies: the dashboard sees the proxy's `Host`, which is
not its bind name. Bound to `127.0.0.1`, any other `Host` is a 400 unless it is the `public_url` hostname
("Checks that can reject a non-browser client"). Setting it also switches the server into gated mode, so a
loopback-bound dashboard behind Serve still requires sign-in. `X-Forwarded-Proto` is trusted only from
loopback or `dashboard.trusted_proxies`, which decides the HTTPS cookie names; bearer tokens avoid that
question entirely.

The gateway's own web listener (`hermes webapp`, port 9120 by default) also answers, but it serves only the
gateway's own profile's chats. Bot Chats of other profiles need the dashboard.

### What the app must support for these shapes

- **Any base URL**: `http` or `https`, any host, optional port, optional path prefix (append every route to
  it). Never assume "IP + port". WebSocket URL = same base with `ws`/`wss`.
- **Plain HTTP only where it is safe**: allow `http://` only for loopback, RFC 1918
  (`10/8`, `172.16/12`, `192.168/16`) and Tailscale (`*.ts.net`, `100.64.0.0/10`), and require `https://`
  for everything else. Tailnet HTTP is already WireGuard
  encrypted. Talaria's manifest sets `android:usesCleartextTraffic="true"` app-wide, and the host rule is
  applied in code instead: `ServerAddress.parse` refuses `http://` with `NEEDS_HTTPS` unless
  `ServerAddress.isLocalHost` holds (`app/src/main/java/me/zerot2/talaria/net/ServerAddress.kt`). That rule also
  allows `*.localhost`, `*.local`, `169.254/16`, IPv6 ULA and
  link-local, and single-label names (Tailscale MagicDNS short names).
- **Extra headers for proxies** (P2): Cloudflare Access service token as `CF-Access-Client-Id` /
  `CF-Access-Client-Secret`, and user-defined headers for
  Pangolin, Traefik forward-auth or nginx checks. Both are bound to the
  origin they were entered for, sent only over HTTPS/WSS, and go on every request: the sign-in calls,
  REST, and the WebSocket upgrade.
- **A proxy that redirects**: a 3xx to another origin from `GET /api/auth/providers` means an auth proxy
  sits in front of Hermes. Without extra-header support, tell the user that
  this proxy needs a service token or header the app does not have yet.
- **Readable errors** for the setup mistakes: connection refused or timeout (not reachable from this
  network; on Tailscale, is the phone signed in to the same tailnet?), `400 Invalid Host header` (set
  `dashboard.public_url` to the address you typed), HTTPS certificate errors, `auth_required: false`
  from `/api/health` (loopback mode reached through a forward: the server will not sign anyone in).
- **A setup help page** in the app with the table above. The step happens entirely on the user's computer.

## Recommended Android sign-in flow

Recommendation: **use the native token flow and bearer headers**, not a cookie session.

Why:
- Tokens arrive as JSON with an explicit `expires_at`, and renewal is one explicit call with an unambiguous `401 session_expired`. No cookie jar has to persist, and cookie names that change between HTTP (`hermes_session_at`) and HTTPS (`__Host-hermes_session_at`) stop mattering.
- Bearer requests skip the cookie CSRF checks and never receive rotated `Set-Cookie` headers on unrelated responses, so there is no cookie race between parallel requests.
- It is the one model that also covers OAuth providers later (system browser plus loopback listener) and the gateway Webapp surface, where a browser login's tokens are refused as bearers.
- The password does not need to be stored.

Caveat: for a password provider the app drives the flow without a browser. That sequence is derived from the server code (it is what the `/login` page's script does) and is UNVERIFIED in practice. Verify it against the test container first. Fallback if it fails: the cookie sequence (`POST /auth/password-login` → cookies → `POST /api/auth/ws-ticket`).

### P0 request sequence (gated mode, password provider)

1. `GET {base}/api/health` → expect `ok: true`. If `auth_required` is false, the server is in loopback mode: see "Emulator and loopback notes".
2. `GET {base}/api/auth/providers` → pick the provider with `supports_password: true` (normally `basic`). Optionally `GET {base}/api/status` and require `native_pkce` in `auth_flows`.
3. Generate `code_verifier` (43-128 unreserved ASCII chars), `code_challenge = base64url(SHA-256(verifier))` without padding, and a random `state`.
4. `GET {base}/auth/native/authorize?code_challenge=<c>&code_challenge_method=S256&redirect_uri=http%3A%2F%2F127.0.0.1%2Fcallback&state=<s>&provider=basic` with redirect following **off**. Expect `302` to `/login` and a `Set-Cookie` whose name ends in `hermes_session_pkce`. Keep that one cookie in memory. A `302` to the same path on another host with `public_host_hop=1` means the server's `dashboard.public_url` differs from the address used: switch the base URL to that host and restart.
5. `POST {base}/auth/password-login` with `Cookie: <that name>=<value>` and JSON `{"provider": "basic", "username": u, "password": p}`. Expect `200 {"ok": true, "next": "http://127.0.0.1/callback?code=...&state=..."}`. Parse `code`, compare `state`. On `401 Invalid credentials` re-prompt and repeat this step with the same cookie (the pending authorization survives a wrong password for 10 minutes; calling step 4 again each time would hit the 8-pending-per-IP cap).
6. `POST {base}/auth/native/token` with `{"code", "code_verifier"}` → tokens.
7. `GET {base}/api/auth/me` with `Authorization: Bearer <access_token>` → identity; confirms the token works.
8. `POST {base}/api/auth/ws-ticket` with the bearer → `ticket`; open `ws(s)://{base}/api/ws?ticket=<ticket>` (or pass the ticket as a subprotocol). Repeat this step for every reconnect.

All later REST calls: `Authorization: Bearer <access_token>`. Send no cookies and no `Origin` header.

### What to persist
- Base URL as entered (scheme, host, port, optional path prefix).
- `access_token`, `refresh_token`, `expires_at`, `provider`, `user_id`, encrypted with an Android Keystore key.
- Username for pre-filling the form. Not the password in P0.
- Nothing else: tickets, the PKCE cookie, the verifier and the code are one-shot.

### Detecting and recovering from an expired session
- Before a request, if `now >= expires_at - 60 s`, refresh first.
- On `401` whose JSON has `error: "session_expired"` (or any 401 on a bearer request): run one refresh, shared by all waiting requests, then retry. Retry automatically only idempotent requests and the ws-ticket POST.
- Refresh = `POST /auth/native/refresh {"refresh_token", "provider"}`. `200` → replace both tokens atomically. `401 session_expired` → delete the tokens and show sign-in. `503` or a network error → keep the tokens, show "server unreachable", retry later.
- A `503 {"detail": "Auth provider ... unreachable"}` on any request is an outage, not a sign-out.
- WebSocket refused at upgrade: mint a new ticket (refreshing first if needed) and retry once; if ticket minting returns 401 after a refresh, sign in again.
- Expect every session to end when the server restarts without a configured `basic_auth.secret`, when the operator changes the password, or 30 days after the last refresh. All three surface as `401 session_expired` from the refresh call.
- Sign-out: `POST /auth/logout` with `Cookie: hermes_session_rt=<refresh_token>` (`__Host-hermes_session_rt` over HTTPS), do not follow the redirect, then delete local tokens.

### Emulator and loopback notes
- `http://10.0.2.2:9119` works against a dashboard bound to `0.0.0.0` (for example inside a container with a published port): any `Host` is accepted and the server is in gated mode, so the sequence above applies. Cookies there are plain-named and not `Secure`. Android must permit cleartext HTTP to that host (network security config).
- Against a dashboard bound to `127.0.0.1` on the development machine, `Host: 10.0.2.2:9119` is rejected with 400. Use `adb reverse tcp:9119 tcp:9119` and `http://127.0.0.1:9119`. That server is in loopback mode: there is no sign-in; fetch `GET /`, read `window.__HERMES_SESSION_TOKEN__` from the HTML, send it as `X-Hermes-Session-Token`, and open sockets with `?token=<token>`. Treat this as a developer convenience only.
- The project's test container (`docs/dev-environment.md`) uses the stock image, whose dashboard service runs `hermes dashboard --host ${HERMES_DASHBOARD_HOST:-0.0.0.0} --port ${HERMES_DASHBOARD_PORT:-9119}` (`docker/s6-rc.d/dashboard/run:28-53`), with `HERMES_DASHBOARD_BASIC_AUTH_*` in its env file. Unless that env file overrides the host, it is in gated mode with the `basic` provider and accepts `Host: 10.0.2.2:9119`. `GET /api/health` confirms it. Whether the env file sets `HERMES_DASHBOARD_BASIC_AUTH_SECRET` is UNVERIFIED (the file is a gitignored secret and was not read); without it, every container restart signs the app out.

## UNVERIFIED items

1. Driving `/auth/native/authorize` → `/auth/password-login` → `/auth/native/token` without a browser: consistent with the server code, not run against a server.
2. What an HTTP client sees when a WebSocket upgrade is refused before accept (HTTP 403 versus close code 4401/4403): uvicorn behaviour, not in this repo.
3. Whether the local test container sets `HERMES_DASHBOARD_BASIC_AUTH_SECRET` or overrides `HERMES_DASHBOARD_HOST` (its env file is a gitignored secret and was not read). The image defaults give gated mode on `0.0.0.0`.
4. FastAPI's 422 body for malformed JSON on the auth routes (framework default).
5. `/api/status`: entry shape of `gateway_platforms`, and keys of `memory` / `disk` beyond `pressure`.
6. `/api/pairing/approve`: shape of the returned `user`.
7. Response shapes of `/api/webapp-access/*`, `/api/gateway-connections*`, `/api/webapp/socket-ticket`, `/api/webapp/window-ticket` (all `skip`).
8. Token lifetimes and refresh behaviour of the `nous` and `self_hosted` providers.
9. Whether the server closes an open `/api/ws` socket when its access token expires or is revoked (nothing in the auth layer does on the dashboard surface; the socket code was not traced here).
