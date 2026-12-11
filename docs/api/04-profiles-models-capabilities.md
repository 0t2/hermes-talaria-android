# 04 — Profiles, models, providers, configuration and capabilities

Server source: `refs/hermes-agent` at tag `v0.23.5` (commit `a428f534`).

## Summary

This file covers the REST routes a client uses to list and manage profiles ("bots"), read and change the model, manage model providers and their credentials, read and write `config.yaml` / `.env`, and inspect or change the agent's capabilities (toolsets, skills, MCP servers, memory).

What an Android implementer needs to know first:

- **Profiles are selected per request, not per connection.** There is no profile header and no profile path prefix. Almost every route here takes an optional `profile` query parameter; write routes also accept `profile` in the JSON body, and the body wins. Omitted, empty or `current` means "the profile the dashboard process was started with". Only the profile-management routes (`/api/profiles/{name}/...`) name the profile in the path. See [Selecting a profile](#selecting-a-profile).
- **The model is switched in two different places.** `POST /api/model/set` (and `PUT /api/profiles/{name}/model`) write the profile's default into `config.yaml` and affect **new sessions only**. Changing the model of a **running chat** is done on the chat WebSocket with the JSON-RPC call `config.set` (`key: "model"`), documented in `02-chat-streaming.md`. The same split applies to reasoning effort. See [Switching the model: REST or WebSocket](#switching-the-model-rest-or-websocket).
- **The API does not publish the reasoning-effort levels a model accepts.** `GET /api/model/options` says only whether a model reasons at all. The server clamps an unsupported level silently before it reaches the provider. See [Per-model constraints](#per-model-constraints).
- The bot roster, a bot's picture and its personality (SOUL.md) are also available over JSON-RPC (`profiles.list`, `profiles.get_asset`, `profiles.describe`, `profiles.configure`). Those methods ship with stock Hermes; they are listed in [Related JSON-RPC methods](#related-json-rpc-methods) and belong to file 02's transport.

## Conventions used in this file

**Auth.** "dashboard" means the normal dashboard credential described in `01-auth-connection.md`: on a loopback/`--insecure` server the session token in `X-Hermes-Session-Token: <token>` (or `Authorization: Bearer <token>`); on a gated server the sign-in session cookie. Enforced by the middlewares in `hermes_cli/web_server.py:452-503`. "dashboard (+ route check)" marks routes that call `_require_token` again inside the handler (`hermes_cli/web_server.py:333`); the same credential satisfies it, so a client needs nothing extra. "none" marks the three routes in `PUBLIC_API_PATHS` (`hermes_cli/dashboard_auth/public_paths.py:9`).

**Errors.** FastAPI shape: `{"detail": "<message>"}` (occasionally `detail` is an object). A body that fails model validation is `422` with FastAPI's `{"detail": [{loc, msg, type}, ...]}`. An unknown `profile` is `404 {"detail": "Profile '<name>' does not exist."}`; an invalid profile name is `400` (`hermes_cli/web_server_profiles.py:187`, `_resolve_profile_dir`).

**Config-write refusals.** Routes that save `config.yaml` can answer `403` (key locked by an administrator/managed scope), `400` or `413` (value refused / too large) and `409` (lost a concurrent-write race) with the backend's message (`hermes_cli/web_routers/_common.py:91`, `config_refusal_http`).

**Background actions.** Long-running operations spawn a `hermes ...` subprocess and return `{"ok": true, "pid": int, "name": "<action name>"}` (`_common.py:135`, `spawn_profile_action`). Progress is read from `GET /api/actions/{name}/status` (see `05-tasks-ops.md`).

**Redacted secrets.** Secret previews are returned as `«redacted:<masked>»`. Sending such a value back to a write route is refused with `400` (`_common.py:153-180`).

## Selecting a profile

Source: `hermes_cli/web_server_profiles.py:208` (`_profile_scope`) and `:222` (`_config_profile_scope`), `hermes_cli/web_routers/_common.py:65` (`destructive_profile`).

| Mechanism | Where | Notes |
|---|---|---|
| `?profile=<name>` query | most routes in this file; each endpoint's Request line says whether it takes `profile` | Optional. Not accepted by the `/api/profiles/{name}` management routes, most `/api/local-models*` routes, the two `validate` probes, the MCP OAuth flow routes, `/api/config/defaults`, `/api/desktop-plugins*` and `/api/ui-preferences`. |
| `"profile": "<name>"` in the JSON body | write routes whose body model declares it (`hermes_cli/web_models.py`) | The handler uses `body.profile or profile`, so the body wins over the query. |
| `{name}` path segment | `/api/profiles/{name}`, `/api/profiles/{name}/soul`, `/model`, `/description`, ... | These manage the named profile itself. |
| Header | none | No `X-Hermes-Profile`-style header exists. |

Rules:

- `None`, `""` and `current` (case-insensitive) mean the dashboard's own profile: the one `hermes dashboard` was launched with (`_is_current_profile`, `web_server_profiles.py:29`). `GET /api/profiles/active` reports it as `current`.
- `default` is a real profile name (the root `~/.hermes` home), not an alias for "current". If the dashboard was started with `hermes -p work dashboard`, an unscoped request hits `work` and `?profile=default` hits the default profile.
- A named profile is validated: `400` for a bad name, `404` if it does not exist.
- Two routes refuse an omitted profile with `400` once the server hosts more than one profile (`destructive_profile`): `DELETE /api/credentials/pool/{provider}/{index}` and `POST /api/memory/reset`.
- A scoped request holds a process-wide lock (`_SKILLS_PROFILE_LOCK`) on many routes, so scoped requests are serialized server-side; do not expect parallel speed-up from firing many at once.
- On the chat WebSocket the profile is a parameter of the RPC (`session.create`/`session.resume` take `profile`; see 02). It is independent of the REST `profile` parameter.

Android sends the profile name explicitly, including `default`. Omitting it when the profile is `default` assumes the dashboard runs as the default profile.

## Endpoint table

Priorities: P0 = needed for first version, P1 = soon, P2 = later, skip = not for a phone client.

### Profiles

| Method | Path | Priority |
|---|---|---|
| GET | `/api/profiles` | P0 |
| GET | `/api/profiles/active` | P0 |
| PUT | `/api/profiles/{name}/model` | P0 |
| GET | `/api/profiles/{name}/soul` | P1 |
| GET | `/api/profiles/sessions` | P1 (owned by 03) |
| POST | `/api/profiles` | P2 |
| PATCH | `/api/profiles/{name}` | P2 |
| DELETE | `/api/profiles/{name}` | P2 |
| PUT | `/api/profiles/{name}/soul` | P2 |
| PUT | `/api/profiles/{name}/description` | P2 |
| POST | `/api/profiles/{name}/describe-auto` | P2 |
| GET | `/api/profiles/sessions/sidebar` | P2 (owned by 03) |
| POST | `/api/profiles/active` | skip |
| GET | `/api/profiles/{name}/setup-command` | skip |
| POST | `/api/profiles/{name}/open-terminal` | skip |
| POST | `/api/profiles/{name}/export` | skip |
| POST | `/api/profiles/import` | skip |
| GET | `/api/profiles/{name}/desktop-overlay` | skip |
| GET | `/api/profiles/projects/tree` | skip |
| POST | `/api/profiles/sessions/pull-requests` | skip |

### Models and providers

| Method | Path | Priority |
|---|---|---|
| GET | `/api/model/options` | P0 |
| POST | `/api/model/set` | P0 |
| GET | `/api/model/info` | P1 |
| GET | `/api/model/auxiliary` | P2 |
| GET | `/api/model/recommended-default` | P2 |
| GET | `/api/model/moa` | skip |
| PUT | `/api/model/moa` | skip |
| GET | `/api/providers/oauth` | P2 |
| POST | `/api/providers/oauth/{provider_id}/start` | P2 |
| GET | `/api/providers/oauth/{provider_id}/poll/{session_id}` | P2 |
| DELETE | `/api/providers/oauth/sessions/{session_id}` | P2 |
| DELETE | `/api/providers/oauth/{provider_id}` | P2 |
| POST | `/api/providers/oauth/{provider_id}/submit` | skip |
| GET | `/api/providers/oauth/nous/handoff` | skip |
| GET | `/api/providers/custom-endpoints` | P2 |
| POST | `/api/providers/custom-endpoints` | P2 |
| POST | `/api/providers/custom-endpoints/{endpoint_id}/activate` | P2 |
| DELETE | `/api/providers/custom-endpoints/{endpoint_id}` | P2 |
| POST | `/api/providers/custom-endpoints/validate` | P2 |
| POST | `/api/providers/validate` | P2 |
| GET | `/api/credentials/pool` | P2 |
| POST | `/api/credentials/pool` | P2 |
| DELETE | `/api/credentials/pool/{provider}/{index}` | P2 |

### Local models

| Method | Path | Priority |
|---|---|---|
| GET | `/api/local-models/status` | P2 |
| GET | `/api/local-models/hardware` | P2 |
| GET | `/api/local-models/catalog` | P2 |
| GET | `/api/local-models/jobs` | P2 |
| GET | `/api/local-models/jobs/{job_id}` | P2 |
| POST | `/api/local-models/quickstart` | P2 |
| POST | `/api/local-models/runtime/install` | P2 |
| POST | `/api/local-models/download` | P2 |
| POST | `/api/local-models/download/pause` | P2 |
| POST | `/api/local-models/download/resume` | P2 |
| DELETE | `/api/local-models/models/{model_id}` | P2 |
| POST | `/api/local-models/server` | P2 |
| POST | `/api/local-models/eject` | P2 |
| POST | `/api/local-models/activate` | P2 |
| GET | `/api/local-models/search` | P2 |
| GET | `/api/local-models/search/files` | P2 |
| POST | `/api/local-models/download-browsed` | P2 |
| POST | `/api/local-models/sideload` | skip |

### Configuration and environment

| Method | Path | Priority |
|---|---|---|
| GET | `/api/config` | P1 |
| PUT | `/api/config` | P2 |
| GET | `/api/config/defaults` | P2 |
| GET | `/api/config/schema` | P2 |
| GET | `/api/config/raw` | P2 |
| PUT | `/api/config/raw` | P2 |
| GET | `/api/config/issues` (1.0.0) | P2 |
| GET | `/api/env` | P2 |
| PUT | `/api/env` | P2 |
| DELETE | `/api/env` | P2 |
| POST | `/api/env/reveal` | Settings → Hermes host → Environment variables |
| GET | `/api/egress/status` | skip |

### Tools

| Method | Path | Priority |
|---|---|---|
| GET | `/api/tools/toolsets` | P1 |
| PUT | `/api/tools/toolsets/{name}` | P2 |
| GET | `/api/tools/toolsets/{name}/config` | P2 |
| GET | `/api/tools/toolsets/{name}/models` | P2 |
| PUT | `/api/tools/toolsets/{name}/model` | P2 |
| PUT | `/api/tools/toolsets/{name}/provider` | P2 |
| PUT | `/api/tools/toolsets/{name}/env` | P2 |
| POST | `/api/tools/toolsets/{name}/post-setup` | P2 |
| GET | `/api/tools/terminal/backends` | P2 |
| PUT | `/api/tools/terminal/backend` | P2 |
| GET | `/api/tools/computer-use/status` | skip |
| POST | `/api/tools/computer-use/permissions/grant` | skip |

### Skills

| Method | Path | Priority |
|---|---|---|
| GET | `/api/skills` | P1 |
| GET | `/api/skills/content` | P1 |
| PUT | `/api/skills/toggle` | P2 |
| PUT | `/api/skills/lock` | P2 |
| POST | `/api/skills` | P2 |
| PUT | `/api/skills/content` | P2 |
| GET | `/api/skills/hub/sources` | P2 |
| GET | `/api/skills/hub/official` | P2 |
| GET | `/api/skills/hub/search` | P2 |
| GET | `/api/skills/hub/preview` | P2 |
| GET | `/api/skills/hub/scan` | P2 |
| POST | `/api/skills/hub/install` | P2 |
| POST | `/api/skills/hub/uninstall` | P2 |
| POST | `/api/skills/hub/update` | P2 |
| GET | `/api/skills/hub/updates` | P2 |

### MCP

| Method | Path | Priority |
|---|---|---|
| GET | `/api/mcp/servers` | P1 |
| POST | `/api/mcp/servers/{name}/test` | P1 |
| POST | `/api/mcp/servers` | P2 |
| PUT | `/api/mcp/servers` | P2 |
| DELETE | `/api/mcp/servers/{name}` | P2 |
| PUT | `/api/mcp/servers/{name}/enabled` | P2 |
| PUT | `/api/mcp/servers/{name}/tools` (1.0.0) | P2 |
| POST | `/api/mcp/servers/{name}/auth` | P2 |
| GET | `/api/mcp/oauth/flows/{flow_id}` | P2 |
| DELETE | `/api/mcp/oauth/flows/{flow_id}` | P2 |
| GET | `/api/mcp/catalog` | P2 |
| POST | `/api/mcp/catalog/install` | P2 |
| GET | `/api/mcp/oauth/callback/{server_name}` | skip |

### Memory

| Method | Path | Priority |
|---|---|---|
| GET | `/api/memory` | P1 |
| PUT | `/api/memory/provider` | P2 |
| POST | `/api/memory/reset` | P2 |
| GET | `/api/memory/providers/{name}/config` | P2 |
| PUT | `/api/memory/providers/{name}/config` | P2 |
| POST | `/api/memory/providers/{name}/setup` | P2 |
| POST | `/api/memory/providers/{provider}/oauth/start` | skip |
| GET | `/api/memory/providers/{provider}/oauth/status` | skip |

### Desktop plugins, display, UI preferences

| Method | Path | Priority |
|---|---|---|
| GET | `/api/desktop-plugins/root` | skip |
| POST | `/api/desktop-plugins/reconcile` | skip |
| GET | `/api/desktop-plugins/list` | skip |
| GET | `/api/desktop-plugins/read` | skip |
| WS | `/api/display/ws` | skip |
| GET | `/api/ui-preferences` | skip |
| PATCH | `/api/ui-preferences` | skip |

Totals: 126 endpoints (125 HTTP routes and 1 WebSocket) — P0 5, P1 10, P2 84, skip 27.

---

## Switching the model: REST or WebSocket

Both exist and they do different things.

| Goal | Transport | Call | Effect |
|---|---|---|---|
| Change a profile's default model | REST (this file) | `POST /api/model/set` with `scope: "main"`, or `PUT /api/profiles/{name}/model` | Writes `model.provider` + `model.default` in that profile's `config.yaml`. Applies to **new sessions only** (docstring at `hermes_cli/web_routers/models.py:401`). |
| Change the model of a running chat | WebSocket JSON-RPC (file 02) | `config.set` with `{"key": "model", "session_id": "<sid>", "value": "<model> --provider <slug> --session"}` | Hot-swaps the live agent, or defers to the next turn if one is streaming (`tui_gateway/methods_config_set.py:176`, `_set_model`). Without a live session the server answers error `4001` ("config.set model requires a live session"). |
| Start a chat on a specific model | WebSocket JSON-RPC (file 02) | `session.create` params `model`, `provider`, `reasoning_effort` | Per-session override, never a config write (`tui_gateway/methods_session_model_guard.py:32`, `create_overrides`). |
| Change default reasoning effort | REST | `PUT /api/config` with `{"config": {"agent": {"reasoning_effort": "<level>"}}}` | There is no dedicated REST route for the main slot; `POST /api/model/set` takes `reasoning_effort` for auxiliary slots only. |
| Change reasoning effort of a running chat | WebSocket JSON-RPC (file 02) | `config.set` with `{"key": "reasoning", "session_id": "<sid>", "value": "<level>"}` | Session-scoped unless `scope: "global"` (`methods_config_set.py:389`, `_set_reasoning`). |

Both transports share one confirmation handshake: a pick the server flags (expensive model, data-policy tier) is **not applied** and comes back with `confirm_required: true` and `confirm_message`; the client shows the message and resends with `confirm_expensive_model: true`.

After `hermes update`, a server process still running the old code refuses model work with a "Restart required" message: `GET /api/model/options` and `POST /api/model/set` answer `503` (`hermes_cli/web_server_config.py:475`, `_dashboard_code_skew_guard`), and the `model.options` RPC answers error `5098` (`tui_gateway/methods_complete.py:302`).

## Per-model constraints

What the API tells a client about a model:

| Fact | Where | Field |
|---|---|---|
| Model supports reasoning at all | `GET /api/model/options` | `providers[].capabilities[<model>].reasoning` (bool; defaults to `true` when the catalog is silent) |
| Reasoning cannot be turned off | `GET /api/model/options` | `providers[].capabilities[<model>].can_disable_reasoning` (bool; present only on `nous` and `openrouter` rows) |
| Model declares specific reasoning-effort levels | `GET /api/model/options` and `model.options` | `providers[].capabilities[<model>].reasoning_efforts` (optional string[]) |
| Fast / priority tier available | `GET /api/model/options` | `capabilities[<model>].fast`, `.ultrafast`, `.daybreak` |
| Model unavailable on the current plan | `GET /api/model/options` | `providers[].unavailable_models` (Nous rows) |
| Tools / vision / context window of the configured model | `GET /api/model/info` | `capabilities.supports_tools`, `.supports_vision`, `.supports_reasoning`, `.context_window`, `.max_output_tokens` |
| Level actually sent for a running chat | WebSocket `session.info` (file 02) | `reasoning_effort_wire` next to `reasoning_effort` (`tui_gateway/server.py:1471`) |

Hermes 1.0.0 can include `reasoning_efforts` for models that declare levels in the provider config or the managed local catalog (`hermes_cli/inventory.py:526`, `agent/reasoning_effort.py:303`). Hermes 0.23.6 omits this field. On both versions the inventory leaves out the catalog's inferred `supported_efforts`.

How the server handles levels (`agent/reasoning_effort.py`):

- The full vocabulary is `none` plus `minimal, low, medium, high, xhigh, max, ultra` (`hermes_constants.py:1198`, `VALID_REASONING_EFFORTS`).
- Before a request reaches the provider the level is clamped to the provider's declared set: unchanged if supported, otherwise the nearest weaker level, otherwise the weakest supported one (`clamp_effort`, line 164). The clamp is silent; no error reaches the client.
- Per-provider sets are hard-coded in the server, for example Kimi K3 `low/high/max` (with `medium` mapped to `high`), OpenCode "Ox Alpha" `low/high/max`, GLM-5.2 `high/max`.
- `reasoning_effort_wire` in `session.info` reflects the entry clamp. Hermes 1.0.0 applies explicitly declared levels there too. A narrower provider-level clamp, such as z.ai's, happens later inside the provider plugin.

The z.ai example. At this commit `plugins/model-providers/zai/__init__.py:31-42` treats every model whose id contains `glm-5.3` (so `glm-5.3-flash` too) as accepting `low, medium, high, max`, maps `xhigh` to `max`, and turns a disabled-reasoning request into `low`. It sends `medium` to z.ai unchanged. `UNVERIFIED`: whether the live z.ai endpoint rejects `medium` for `glm-5.3-flash` (accepting only low/high/max). That cannot be determined from source and no server was contacted; if it does, v0.23.5 has no rule for it and a turn at `medium` would fail upstream rather than be clamped.

Talaria offers the declared levels in the server's order when the list has entries. It uses the full ladder when the list is absent or empty. The control is hidden when `reasoning` is false, and `can_disable_reasoning: false` prevents choosing Off. The current level stays marked in the menu even when it is outside the offered choices.

---

## Profiles

Source file: `hermes_cli/web_routers/profiles.py`. Request models: `hermes_cli/web_models.py:466-514`.

### GET /api/profiles
- Source: `hermes_cli/web_routers/profiles.py:760` (`list_profiles_endpoint`; builder `_read_profiles` :749, row `_profile_to_dict` :84)
- Auth: dashboard
- Request: no parameters. Not profile-scoped: always lists every profile on the host (narrowed to the launch profile only on an "isolated" backend, `hermes_cli/isolated_scope.py:44`).
- Response: `200 {"profiles": [Profile]}`. `Profile`:
  - `name`: string — the profile id; use this value as `profile` everywhere. The root profile is `default`.
  - `path`: string — the profile's home directory on the host.
  - `is_default`: bool — true for the root `default` profile.
  - `model`: string | null — configured default model (`model.default`).
  - `provider`: string | null — configured provider slug.
  - `has_env`: bool — a `.env` file exists.
  - `skill_count`: int — last known count (not recomputed per request).
  - `gateway_running`: bool — a messaging gateway is running for this profile.
  - `description`: string, `description_auto`: bool — role description and whether it was auto-generated.
  - `display_name`: string — presentation name (set when the default profile is "renamed").
  - `bot_title`: string.
  - `ui_meta`: object — opaque per-client metadata (Desktop stores bot appearance under keys such as `hermes-bots`).
  - `distribution_name`, `distribution_version`, `distribution_source`: string | null.
  - `has_alias`: bool — a CLI wrapper script exists.
  - On an internal listing failure the server falls back to a directory scan and still answers `200` (same keys; `display_name` is absent in that fallback, `hermes_cli/web_server_profiles.py:143`).
- Android priority: P0 — the profile list.

### GET /api/profiles/active
- Source: `hermes_cli/web_routers/profiles.py:812` (`get_active_profile_endpoint`)
- Auth: dashboard
- Request: none.
- Response: `200 {"active": string, "current": string}`. `active` is the sticky default written by `hermes profile use` (what new CLI invocations use). `current` is the profile this dashboard process is scoped to, i.e. the target of every request that sends no `profile`; it is `"custom"` when the process home is outside the profiles directory. Both fall back to `"default"`.
- Android priority: P0 — tells the client which profile unscoped requests hit, and which row to preselect.

### POST /api/profiles/active
- Source: `hermes_cli/web_routers/profiles.py:833` (`set_active_profile_endpoint`)
- Auth: dashboard
- Request: body `{"name": string}`.
- Response: `200 {"ok": true, "active": string}` (normalized name). `400` invalid name, `404` unknown profile, `500` other.
- Android priority: skip — only changes the host CLI's sticky default; it does not retarget the dashboard or any request.

### POST /api/profiles
- Source: `hermes_cli/web_routers/profiles.py:765` (`create_profile_endpoint`); body `ProfileCreate` (`web_models.py:466`)
- Auth: dashboard
- Request: JSON body
  - `name`: string, required.
  - `soul`: string | null — initial SOUL.md text.
  - `clone_from`: string | null — source profile to copy config/skills/SOUL from.
  - `clone_from_default`: bool (default false) — legacy spelling of `clone_from: "default"`.
  - `clone_all`: bool (default false) — copy full state; with no `clone_from` it copies `default`.
  - `clone_channels`: bool (default false) — also copy messaging bot tokens/allowlists.
  - `no_skills`: bool (default false).
  - `description`: string | null.
  - `provider`, `model`: string | null — pin the new profile's model.
  - `mcp_servers`: array of MCP server objects (same shape as `POST /api/mcp/servers`), default `[]`.
  - `keep_skills`: string[] — when non-empty, seeded skills not listed are disabled.
  - `mirror_credentials`: bool (default true), `share_auth`: bool (default true) — share keys and accounts with the source.
  - `hub_skills`: string[] — hub identifiers installed asynchronously after creation.
- Response: `200 {"ok": true, "name": string, "path": string, "model_set": bool, "model_error": string (`""` when none), "mcp_written": int, "skills_disabled": int, "hub_installs": [{"identifier": string, "pid": int | null}], "soul_set": bool, "warnings": [string]}`. `400` for a refused create (bad name, exists, bad source); `500` otherwise. Result fields come from `hermes_cli/profile_provision.py:84`.
- Android priority: P2 — creating profiles is not core.

### PATCH /api/profiles/{name}
- Source: `hermes_cli/web_routers/profiles.py:887` (`rename_profile_endpoint`)
- Auth: dashboard
- Request: path `name`; body `{"new_name": string}`.
- Response: `200 {"ok": true, "name": string, "path": string}`; for the default profile `{"ok": true, "name": "default", "display_name": string, "path": string}` (the id stays `default`, only the display name changes). `400` invalid name or target exists, `404` unknown profile, `500` other. Stops a running gateway first and can take up to about 10 s.
- Android priority: P2 — rename.

### DELETE /api/profiles/{name}
- Source: `hermes_cli/web_routers/profiles.py:906` (`delete_profile_endpoint`)
- Auth: dashboard
- Request: path `name`. No confirmation parameter; the client must confirm with the user.
- Response: `200 {"ok": true, "path": string}`, or `200 {"ok": true, "path": string, "identity_settled": false, "settlement_pending": true, "retry_command": string}` when the directory is gone but a follow-up step is pending (treat as success). `400` (deleting `default` is refused: "Cannot delete the default profile"), `404`, `500`. May wait up to about 10 s for a gateway to stop.
- Android priority: P2 — destructive management.

### GET /api/profiles/{name}/soul
- Source: `hermes_cli/web_routers/profiles.py:927` (`get_profile_soul`)
- Auth: dashboard
- Request: path `name`.
- Response: `200 {"content": string, "exists": bool}` (`content` is `""` when SOUL.md is missing). `400`/`404` for the profile; `500 "Could not read SOUL.md: ..."`.
- Android priority: P1 — show a profile's personality.

### PUT /api/profiles/{name}/soul
- Source: `hermes_cli/web_routers/profiles.py:942` (`update_profile_soul`)
- Auth: dashboard
- Request: path `name`; body `{"content": string}` (full replacement, written atomically).
- Response: `200 {"ok": true}`. `500 "Could not write SOUL.md: ..."`.
- Android priority: P2 — editing.

### PUT /api/profiles/{name}/description
- Source: `hermes_cli/web_routers/profiles.py:964` (`update_profile_description_endpoint`)
- Auth: dashboard
- Request: path `name`; body `{"description": string}` (default `""`, which clears it).
- Response: `200 {"ok": true, "description": string, "description_auto": false}`. `500` on write failure.
- Notes: the body is the same in 0.23.6 and 1.0.0 (`ProfileDescriptionUpdate`, `description: str = ""`); the text is trimmed before it is stored. `profiles.list` reports it as the row's `description`.
- Android priority: P2 — editing. Used by the management forms and by a bot's details page (`BotAdmin.setDescription`).

### PUT /api/profiles/{name}/model
- Source: `hermes_cli/web_routers/profiles.py:978` (`update_profile_model_endpoint`); writer `hermes_cli/profile_provision.py` (`write_profile_model`)
- Auth: dashboard
- Request: path `name`; body `{"provider": string, "model": string}`, both required and non-empty.
- Response: `200 {"ok": true, "provider": string, "model": string}`. `400 "provider and model are required"` or a rejected assignment (`ModelAssignmentRejected`: the model/provider pair failed validation); `404` unknown profile; `500` other.
- Notes: writes that profile's `config.yaml` main model. Differences from `POST /api/model/set`: no expensive-model confirmation step, no `base_url`/`api_key`, no stale-code guard, and the response omits `stale_aux`/`gateway_tools`. New sessions only.
- Android priority: P0 — simplest way to change a named profile's default model (use `POST /api/model/set` if the confirmation handshake is wanted).

### POST /api/profiles/{name}/describe-auto
- Source: `hermes_cli/web_routers/profiles.py:994` (`describe_profile_auto_endpoint`)
- Auth: dashboard
- Request: path `name`; body `{"overwrite": bool}` (default false).
- Response: `200 {"ok": bool, "reason": string, "description": string, "description_auto": bool}`. A failed generation is `ok: false` with `reason`, not an HTTP error. Synchronous LLM call, up to 60 s.
- Android priority: P2 — convenience.

### GET /api/profiles/{name}/setup-command
- Source: `hermes_cli/web_routers/profiles.py:844` (`get_profile_setup_command`)
- Auth: dashboard
- Request: path `name`.
- Response: `200 {"command": string}` (`"hermes setup"` for `default`, else `"<name> setup"`).
- Android priority: skip — a shell command for the host.

### POST /api/profiles/{name}/open-terminal
- Source: `hermes_cli/web_routers/profiles.py:865` (`open_profile_terminal_endpoint`)
- Auth: dashboard
- Request: path `name`.
- Response: `200 {"ok": true, "command": string}`; `400 "No supported terminal emulator found"`.
- Android priority: skip — opens a terminal window on the host machine.

### POST /api/profiles/{name}/export
- Source: `hermes_cli/web_routers/profiles.py:1025` (`export_profile_endpoint`)
- Auth: dashboard
- Request: path `name`; body `{"extra_files": {filename: text}, "output": string}` (both optional; `output` is an archive path on the host).
- Response: `200 {"ok": true, "archive": string}` (a host path, no bytes).
- Android priority: skip — exchanges host filesystem paths.

### POST /api/profiles/import
- Source: `hermes_cli/web_routers/profiles.py:1043` (`import_profile_endpoint`)
- Auth: dashboard
- Request: body `{"archive": string (host path, required), "name": string | null}`.
- Response: `200 {"ok": true, "name": string, "path": string, "desktop": any | null}`. `400` missing archive / invalid / exists, `404` archive not found.
- Android priority: skip — host paths.

### GET /api/profiles/{name}/desktop-overlay
- Source: `hermes_cli/web_routers/profiles.py:1072` (`get_profile_desktop_overlay`)
- Auth: dashboard
- Request: path `name`.
- Response: `200 {"exists": bool, "desktop": any | null}` (contents of the profile's `desktop.json`).
- Android priority: skip — Desktop appearance bundle.

### GET /api/profiles/sessions
- Source: `hermes_cli/web_routers/profiles.py:397` (`get_profiles_sessions`)
- Auth: dashboard
- Request: query
  - `limit`: int 0..500 (default 20), `offset`: int >= 0 (default 0).
  - `min_messages`: int (default 0).
  - `archived`: `exclude` | `only` | `include` (default `exclude`).
  - `order`: `recent` | `created` (default `recent`).
  - `profile`: profile name or `all` (default `all`).
  - `source`: string; `sources`, `exclude_sources`: comma-separated strings.
  - `full`: bool (default false) — include `system_prompt` / `model_config` in rows.
- Response: `200 {"sessions": [Session], "total": int, "profile_totals": {profile: int}, "limit": int, "offset": int, "errors": [{"profile": string, "error": string}], "storage": {profile: "corrupt"}}`. Each row is the session row of `/api/sessions` (see 03) plus `profile`: string, `is_default_profile`: bool, `is_active`: bool (no `ended_at` and active in the last 300 s), `archived`: bool, `pinned`: bool. Pinned rows past the page are appended. `400` for a bad `archived`/`order`.
- Notes: a failed read of one profile's store is reported in `errors`, not as an HTTP error; an empty `sessions` with a non-empty `errors` is a failed load, not "no chats".
- Android priority: P1 — cross-profile chat list; `03-sessions-files.md` owns the session row shape and decides which list route is core.

### GET /api/profiles/sessions/sidebar
- Source: `hermes_cli/web_routers/profiles.py:469` (`get_profiles_sessions_sidebar`)
- Auth: dashboard
- Request: query `recents_profile` (name or `all`, default `all`; scopes the whole payload), `recents_limit` (default 20), `recents_exclude` (csv), `cron_limit` (default 50), `messaging_limit` (default 100), `messaging_exclude` (csv). Limits are clamped to 1..500.
- Response: `200 {"recents": {"sessions": [...], "profiles_truncated": {profile: bool}, "profiles_usage": {profile: {"tokens": number, "cost_usd": number}}}, "cron": {"sessions": [...]}, "messaging": {"sessions": [...], "total": int}, "errors": [...], "storage": {...}}`, optionally `profiles_failed`. When the whole scan failed, each slice is `{"failed": true, "retry": true, "errors": [...]}` with **no** `sessions` key. Responses are cached for 5 s.
- Android priority: P2 — one-call sidebar; see 03.

### GET /api/profiles/projects/tree
- Source: `hermes_cli/web_routers/profiles.py:669` (`get_profiles_projects_tree`)
- Auth: dashboard
- Request: query `preview_limit` (default 3), `session_limit` (default 2000), `profile` (optional; limit to one profile).
- Response: `200 {"projects": [Project], "active_id": null, "scoped_session_ids": [string], "errors": [...]}`. `UNVERIFIED`: full `Project` shape — it is built by `tui_gateway/project_tree.py`, which was not read; fields seen in this router are `id`, `path`, `isAuto`, `mergeKey`, `repos[].groups[].sessions[]`, `previewSessions`, `sessionCount`, `totalTokens`, `totalCostUsd`, `lastActive`.
- Android priority: skip — project sidebar for Desktop.

### POST /api/profiles/sessions/pull-requests
- Source: `hermes_cli/web_routers/profiles.py:722` (`post_profiles_sessions_pull_requests`)
- Auth: dashboard
- Request: body `{"ids": [string]}` (up to 2000 session ids); query `profile` optional.
- Response: `200 {"pull_requests": {session_id: {"number": int, "url": string}}, "scanned": [string]}`.
- Android priority: skip — Desktop git integration.

---

## Models

Source file: `hermes_cli/web_routers/models.py`. Payload builder: `hermes_cli/inventory.py`.

### GET /api/model/options
- Source: `hermes_cli/web_routers/models.py:161` (`get_model_options`); payload `hermes_cli/inventory.py:211` (`build_model_options_payload`) and `:76` (`build_models_payload`)
- Auth: dashboard
- Request: query
  - `profile`: string, optional.
  - `refresh`: bool (default false) — drop cached provider model lists and fetch live; slow.
  - `include_unconfigured`: bool (default false) — also return empty setup rows for providers with no credentials.
  - `explicit_only`: bool (default false) — only providers the user configured explicitly (hides ambient credentials).
- Response: `200 {"providers": [Provider], "model": string, "provider": string}`. Top-level `model`/`provider` are the profile's configured current pair. `Provider`:
  - `slug`: string — provider id to send back in `provider`.
  - `name`: string — display name.
  - `is_current`: bool.
  - `is_user_defined`: bool — a custom endpoint from `providers:` config.
  - `models`: string[] — model ids (may be capped; see `total_models`).
  - `total_models`: int.
  - `source`: string — e.g. `canonical`, `configured-current`.
  - `api_url`: string — on user-defined rows.
  - `aliases`: string[] — on user-defined rows; other spellings of the slug (the top-level `provider` may read `custom:<key>` while the row's `slug` is the bare key, so match by membership).
  - `authenticated`: bool; and on unauthenticated skeleton rows `auth_type`: string, `key_env`: string, `warning`: string.
  - `capabilities`: `{<model>: {"fast": bool, "reasoning": bool, "ultrafast"?: true, "daybreak"?: true, "can_disable_reasoning"?: bool, "reasoning_efforts"?: string[]}}`.
  - `featured_models`: string[] — shortlist for aggregator rows (empty elsewhere).
  - `pricing`: `{<model>: {"input": string, "output": string, "cache": string | null, "free": bool}}` — formatted price strings; may be absent while a cache warms.
  - `limit`: `{"scope": "account", "resets_at": ISO8601}` or `{"scope": "models", "models": {<model>: ISO8601}}` — present when the provider's credentials are rate-limited.
  - `usage`: `{"windows": [{"label": string, "used_percent": number, "resets_at": ISO8601 | null, "scope": string}]}` or, for a multi-account pool, `{"accounts": [{"id": string, "label": string, "windows": [...], "state": "ready" | "limited" | "unknown" | "unavailable", "resets_at": ISO8601 | null}]}`.
  - Nous rows only: `free_tier`: bool, `free_tier_pending`: bool, `pricing_pending`: bool, `unavailable_models`: string[], `usage_levels`: `{<model>: "free" | "low" | "medium" | "top_tier"}`, `plan_usage`: `{"kind": "usage_window", "plan": string, "gauges": [{"label", "left_fraction", "style", "resets_at_ms", "scope", "title"}], "top_tier_model_ids": [string], "subscription_model_ids": [string], "featured_model_ids": [string], "paused_reason": ...}`.
  - `native_catalog_empty`: bool — on user-defined rows.
  - `UNVERIFIED`: the complete key set of every row variant (the local-runtime row and the `moa` row add keys through `**extra` in `inventory.py:1048` and `:1123`, not enumerated here). Treat unknown keys as optional.
- Errors: `503 "Restart required: ..."` (stale server code); `500 "Failed to list model options"`; `404` unknown profile.
- Notes: a normal call reads cached catalogs only and never blocks on a provider; a provider with a cold cache can return an empty `models` list on first call and fill in later. Same payload as the `model.options` RPC.
- Android priority: P0 — the model picker's data.

### POST /api/model/set
- Source: `hermes_cli/web_routers/models.py:400` (`set_model_assignment`); body `ModelAssignment` (`web_models.py:116`); apply `hermes_cli/web_server_config.py:662` (`_apply_main_assignment_sync`) and `:771` (`_apply_aux_assignment_sync`)
- Auth: dashboard
- Request: query `profile` optional; JSON body
  - `scope`: `"main"` | `"auxiliary"`, required.
  - `provider`: string, required (non-empty for `main`; required for `auxiliary` unless resetting).
  - `model`: string, required for `main`.
  - `task`: string (default `""`) — auxiliary only: a slot name, `""` for every slot, or `"__reset__"` to reset every slot to `provider: "auto"`.
  - `reasoning_effort`: string | null — auxiliary only. Omitted leaves the slot's override alone; `null` clears it; a level sets it. An unknown level is `400`.
  - `base_url`: string (default `""`), `api_key`: string (default `""`) — for a custom/local endpoint. A submitted key is written to `.env`, never to `config.yaml`.
  - `confirm_expensive_model`: bool (default false).
  - `profile`: string | null — wins over the query.
- Response: three forms, all `200`.
  - `scope: "main"`, applied: `{"ok": true, "scope": "main", "provider": string, "model": string, "base_url": string, "gateway_tools": [...], "stale_aux": [{"task": string, "provider": string, "model": string}], "notice"?: string}`. `provider`/`model` are the normalized values actually stored. `stale_aux` lists helper slots still pinned to a different provider.
  - Confirmation needed, nothing written: `{"ok": false, "scope": string, "provider": string, "model": string, "confirm_required": true, "confirm_message": string}`. Resend with `confirm_expensive_model: true`.
  - `scope: "auxiliary"`: `{"ok": true, "scope": "auxiliary", "tasks": [string], "provider": string, "model": string, "reasoning_effort"?: string | null}`; reset: `{"ok": true, "scope": "auxiliary", "reset": true}`.
- Errors: `400 "scope must be 'main' or 'auxiliary'"`, `"provider and model required for main"`, `"provider required for auxiliary"`, `"unknown auxiliary task: <slot>"`, or the validation reason for a rejected model/provider pair; `409` when the key cannot be stored as a reference; `503 "Restart required: ..."`; `500 "Failed to save model assignment"`; plus the config-write refusals above.
- Notes: applies to new sessions only. The confirmation is a `200` with `ok: false`, so check `ok`/`confirm_required`, not only the status code.
- Android priority: P0 — change the profile's default model.

### GET /api/model/info
- Source: `hermes_cli/web_routers/models.py:113` (`get_model_info`)
- Auth: none (listed in `PUBLIC_API_PATHS`)
- Request: query `profile` optional.
- Response: `200 {"model": string, "provider": string, "auto_context_length": int, "config_context_length": int, "effective_context_length": int, "capabilities": {"supports_tools": bool, "supports_vision": bool, "supports_reasoning": bool, "context_window": int, "max_output_tokens": int, "model_family": string}}`. `capabilities` is `{}` when the catalog does not know the model; individual capability values may be `null`. With no model configured: empty strings and zeros. `auto_context_length` is `0` when the probe (5 s budget) timed out. `404` unknown profile; other failures still answer `200` with the empty shape.
- Android priority: P1 — current model, provider and context window for a header or settings row.

### GET /api/model/auxiliary
- Source: `hermes_cli/web_routers/models.py:242` (`get_auxiliary_models`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"tasks": [Task], "main": {"provider": string, "model": string}}`. `Task`: `task`: string (built-in slots in order: `vision`, `compression`, `approval`, `mcp`, `title_generation`, `review`, `voice_chat`, `triage_specifier`, `kanban_decomposer`, `profile_describer`, `curator`; plugin slots follow), `provider`: string (`"auto"` when unpinned), `model`: string, `base_url`: string, `reasoning_effort`: string | null, `local_endpoint`: bool. Plugin slots add `label`, `hint`, `plugin`: string, `inherit_from`: string | null, and optionally `effective`: `{"provider", "model", "base_url"}`. `500 "Failed to read auxiliary config"`.
- Android priority: P2 — helper-model settings.

### GET /api/model/recommended-default
- Source: `hermes_cli/web_routers/models.py:199` (`get_recommended_default_model`)
- Auth: dashboard
- Request: query `provider`: string (slug), `profile` optional.
- Response: `200 {"provider": string, "model": string, "free_tier": bool | null}`. `model` may be `""`; `free_tier` is set only for `nous`. `404` unknown profile.
- Android priority: P2 — onboarding after connecting a provider.

### GET /api/model/moa
- Source: `hermes_cli/web_routers/models.py:296` (`get_moa_models`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200` normalized Mixture-of-Agents config: `{"default_preset": string, "active_preset": string, "presets": {name: {"reference_models": [{"provider", "model", "reasoning_effort"?, "enabled"}], "aggregator": {...}, "reference_temperature", "aggregator_temperature", "reference_timeout", "degraded_reference_policy", "fanout", "enabled"}}, ...}`. `UNVERIFIED`: exact top-level key set — produced by `hermes_cli/moa_config.py` (`normalize_moa_config`), not read; the keys shown are those of the request model `MoaConfigPayload` (`web_models.py:173`).
- Android priority: skip — advanced multi-model setup.

### PUT /api/model/moa
- Source: `hermes_cli/web_routers/models.py:327` (`set_moa_models`); body `MoaConfigPayload` (`web_models.py:173`)
- Auth: dashboard
- Request: query `profile` optional; body `{"default_preset": string, "active_preset": string, "presets": {name: MoaPreset}, "profile": string | null}` plus legacy flat fields (`reference_models`, `aggregator`, `reference_temperature`, `aggregator_temperature`, `reference_timeout`, `degraded_reference_policy`, `fanout`, `enabled`). The submitted `presets` map is authoritative (omitted presets are deleted).
- Response: `200 {"ok": true, ...normalized config}`. `422 "Invalid MoA config: ..."`; `500 "Failed to save MoA config"`.
- Android priority: skip.

---

## Providers

### Provider accounts (OAuth / device code)

Source file: `hermes_cli/web_routers/oauth.py`. This is model-provider sign-in (Nous Portal, OpenAI Codex, MiniMax, xAI, Qwen, Anthropic and any provider plugin that declares an account card), not dashboard sign-in (file 01) and not MCP OAuth (below). Sessions live in server memory for 15 minutes.

The flow: `GET /api/providers/oauth` → `POST .../{provider_id}/start` → show `user_code` and open `verification_url` in the phone's browser → `GET .../poll/{session_id}` until `status` is no longer `pending` → on `approved` the server has already stored the tokens.

### GET /api/providers/oauth
- Source: `hermes_cli/web_routers/oauth.py:718` (`list_oauth_providers`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"providers": [Account]}`. `Account`:
  - `id`: string, `name`: string.
  - `flow`: `"device_code"` | `"external"` (external = sign-in must be done with a CLI on the host).
  - `cli_command`: string, `docs_url`: string.
  - `disconnect_hint`: string | null, `disconnect_command`: string | null, `disconnectable`: bool.
  - `status`: `{"logged_in": bool, "source"?: string, "source_label"?: string, "token_preview"?: string | null, "expires_at"?: string | null, "has_refresh_token"?: bool, "last_refresh"?: string, "error"?: string}`; Nous adds `free_tier`: bool and `account_tier`. A provider plugin may return its own `status` shape (`status_fn`), so treat everything but `logged_in` as optional.
- Android priority: P2 — provider account management.

### POST /api/providers/oauth/{provider_id}/start
- Source: `hermes_cli/web_routers/oauth.py:841` (`start_oauth_login`)
- Auth: dashboard (+ route check)
- Request: path `provider_id`; query `profile` optional; empty body.
- Response: `200 {"session_id": string, "flow": "device_code", "user_code": string, "verification_url": string, "expires_in": int (seconds), "poll_interval": int (seconds)}`.
- Errors: `400 "Unknown provider <id>"`, `400 "<id> uses an external CLI; run ..."`, `400 "Unsupported flow"`, `504` (provider did not return a code in time), `500`.
- Android priority: P2.

### GET /api/providers/oauth/{provider_id}/poll/{session_id}
- Source: `hermes_cli/web_routers/oauth.py:921` (`poll_oauth_session`)
- Auth: dashboard
- Request: path `provider_id`, `session_id`; query `profile` optional (must match the profile the session was started with), `wait`: float seconds (default 0; long-poll, capped at 25 s).
- Response: `200 {"session_id": string, "status": "pending" | "approved" | "denied" | "expired" | "error", "error_message": string | null, "expires_at": ... | null, "reason": ... | null, "account_email": string | null, "model": string | null, "handoff": ... | null, "handoff_status": ... | null, "retryable": bool | null, "retry_after": ... | null}`. The fields after `expires_at` are filled only by the Nous flow.
- Errors: `404 "Session not found or expired"`, `400 "Provider mismatch for session"`, `400 "OAuth session profile mismatch"`.
- Android priority: P2.

### DELETE /api/providers/oauth/sessions/{session_id}
- Source: `hermes_cli/web_routers/oauth.py:975` (`cancel_oauth_session`)
- Auth: dashboard (+ route check)
- Request: path `session_id`; query `profile` optional (must match).
- Response: `200 {"ok": true, "session_id": string}` or `200 {"ok": false, "message": "session not found"}`. `400` profile mismatch.
- Android priority: P2.

### DELETE /api/providers/oauth/{provider_id}
- Source: `hermes_cli/web_routers/oauth.py:774` (`disconnect_oauth_provider`)
- Auth: dashboard (+ route check)
- Request: path `provider_id`; query `profile` optional.
- Response: `200 {"ok": true, "provider": string}`. `400` unknown provider or one that cannot be disconnected automatically (message includes the hint); `409 "No stored credentials were removed for <name>."`; `500`.
- Android priority: P2.
- Hermes main adds optional `mode` and `sub` for providers with a disconnect hook. The default `disconnect` revokes the grant and `sign_out` removes the local account without revoking it. Talaria offers the two modes when the server advertises split sign-out. [December 2 review](mobile-parity.md#official-dashboard-and-gateway-changes)

### POST /api/providers/oauth/{provider_id}/submit
- Source: `hermes_cli/web_routers/oauth.py:896` (`submit_oauth_code`)
- Auth: dashboard (+ route check)
- Request: body `{"session_id": string, "code": string}`.
- Response: always `400 "submit not supported for <provider_id>"` at this commit (no PKCE flow is implemented).
- Talaria exposes protected callback submission in Providers when the server advertises PKCE support.
- Hermes main accepts the code or callback URL for a PKCE session started by `/start`. The session must belong to the provider and profile in the request. [December 2 review](mobile-parity.md#official-dashboard-and-gateway-changes)

### GET /api/providers/oauth/nous/handoff
- Source: `hermes_cli/web_routers/oauth.py:956` (`nous_handoff_status`)
- Auth: dashboard (+ route check)
- Request: query `profile` optional, `since`: string (the `updated_at` already shown), `wait`: float seconds (long-poll, capped at 25 s).
- Response: `200` the profile's latest Nous free-tier handoff record. `UNVERIFIED`: shape — produced by `hermes_cli/guest_handoff.py` (`wire_status`), not read; it carries at least `updated_at`.
- Android priority: skip — Nous free-tier migration detail.

### Custom endpoints (OpenAI-compatible)

Source file: `hermes_cli/web_routers/config_env.py`. Body model `CustomEndpointUpdate` (`web_models.py:46`). `Endpoint` row (`_endpoint_row`, `config_env.py:475`): `id`: string, `name`: string, `base_url`: string, `model`: string, `models`: string[], `api_mode`: `""` | `"chat_completions"` | `"codex_responses"` | `"anthropic_messages"`, `context_length`: int | null, `discover_models`: bool, `has_api_key`: bool, `api_key_preview`: string | null (a redacted preview or `${ENV_VAR}`), `is_current`: bool, `source`: `"providers"` | `"custom_providers"` | `"direct-config"`.

### GET /api/providers/custom-endpoints
- Source: `hermes_cli/web_routers/config_env.py:847` (`list_custom_endpoints`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"endpoints": [Endpoint], "current": {"provider": string, "model": string, "base_url": string}}`. `500 "Failed to list custom endpoints"`.
- Android priority: P2.

### POST /api/providers/custom-endpoints
- Source: `hermes_cli/web_routers/config_env.py:860` (`upsert_custom_endpoint`)
- Auth: dashboard
- Request: query `profile` optional (this body has no `profile` field); JSON body
  - `id`: string (default `""`; empty derives it from `name`), `name`: string, `base_url`: string, `model`: string — the last three required.
  - `api_key`: string | null — written to `.env`; `config.yaml` stores only a reference.
  - `api_mode`: `""` | `"chat_completions"` | `"codex_responses"` | `"anthropic_messages"` | null (`""` = auto-detect, null = leave as is).
  - `context_length`: int | null, `discover_models`: bool (default true), `make_default`: bool (default false).
  - `models`: string[] | null, `model_details`: `[{"id": string, "canonical_model": string | null, "reasoning_effort": string | null}]` | null.
- Response: `200 {"endpoints": [...], "current": {...}, "ok": true, "id": string}`. `400` rejected model selection (with `make_default`), `500 "Failed to save custom endpoint"`, config-write refusals.
- Android priority: P2.

### POST /api/providers/custom-endpoints/{endpoint_id}/activate
- Source: `hermes_cli/web_routers/config_env.py:894` (`activate_custom_endpoint`)
- Auth: dashboard
- Request: path `endpoint_id`; query `profile` optional.
- Response: `200 {"ok": true, "provider": string, "model": string}`. `404 "custom endpoint not found"`, `400 "custom endpoint is incomplete"`, `500`.
- Android priority: P2 — makes the endpoint the profile's default model provider.

### DELETE /api/providers/custom-endpoints/{endpoint_id}
- Source: `hermes_cli/web_routers/config_env.py:948` (`delete_custom_endpoint`)
- Auth: dashboard
- Request: path `endpoint_id`; query `profile` optional.
- Response: `200 {"endpoints": [...], "current": {...}, "ok": true}`. `404 "custom endpoint not found"`, `500`.
- Android priority: P2.

### POST /api/providers/custom-endpoints/validate
- Source: `hermes_cli/web_routers/config_env.py:980` (`validate_custom_endpoint`)
- Auth: dashboard
- Request: same body as the upsert (only `base_url`, `api_key`, `api_mode`, `model` are read). Not profile-scoped. The **server** makes the probe, so the URL is resolved from the server's network, not the phone's.
- Response: always `200`: `{"ok": bool, "reachable": bool, "message": string, "models": [string], "model_details"?: [{"id", "canonical_model"?, "reasoning_effort"?}], "transport_checked"?: string, "resolved_base_url"?: string}`. `ok: false` + `reachable: true` is a warning (bad key, no models, wrong API mode); `reachable: false` means the server could not connect. Save `resolved_base_url`, not the typed URL, when present.
- Android priority: P2.

### POST /api/providers/validate
- Source: `hermes_cli/web_routers/config_env.py:1125` (`validate_provider_credential`); body `EnvVarUpdate` (`web_models.py:15`)
- Auth: dashboard (+ route check)
- Request: body `{"key": string (env var name), "value": string, "api_key"?: string}`. With `key: "OPENAI_BASE_URL"`, `value` is a URL to probe and `api_key` the optional bearer. Other keys with a live probe: `OPENROUTER_API_KEY`, `OPENAI_API_KEY`, `XAI_API_KEY`, `GEMINI_API_KEY`.
- Response: always `200`: `{"ok": bool, "reachable": bool, "message": string}`; the `OPENAI_BASE_URL` case adds `models`: string[], `model_details`, `resolved_base_url`. A key with no probe answers `{"ok": true, "reachable": false, "message": ""}` (cannot be validated; do not block).
- Android priority: P2 — validate a key before saving it.

### Credential pool

Source file: `hermes_cli/web_routers/ops.py`. The pool lives in the profile's `auth.json` and holds several keys/accounts per provider.

### GET /api/credentials/pool
- Source: `hermes_cli/web_routers/ops.py:365` (`list_credential_pool`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"providers": [{"provider": string, "entries": [Entry]}]}`. `Entry` (`_pool_entry_summary`): `index`: int (1-based), `id`: string, `label`: string, `auth_type`: string, `source`: string, `priority`: int, `last_status`: string | null, `request_count`: int, `token_preview`: string (redacted, `""` when none), `has_refresh`: bool.
- Android priority: P2.

### POST /api/credentials/pool
- Source: `hermes_cli/web_routers/ops.py:394` (`add_credential_pool_entry`); body `CredentialPoolAdd` (`web_models.py:421`)
- Auth: dashboard
- Request: query `profile` optional; body `{"provider": string, "api_key": string, "label"?: string}`. API keys only (OAuth pooling is CLI-only).
- Response: `200 {"ok": true, "provider": string, "count": int}`. `400 "provider and api_key are required"` or the failure text.
- Android priority: P2.

### DELETE /api/credentials/pool/{provider}/{index}
- Source: `hermes_cli/web_routers/ops.py:456` (`remove_credential_pool_entry`)
- Auth: dashboard
- Request: path `provider`, `index` (int, 1-based as listed); query `profile` — **required** when the server hosts more than one profile (`400 "... requires an explicit profile ..."`).
- Response: `200 {"ok": true, "provider": string, "count": int, "cleaned": [string], "hints": [string]}`. `404 "No pool entry at that index"`, `400` on failure.
- Notes: indexes shift after a removal; re-read the list before the next delete.
- Android priority: P2.

---

## Local models

Source file: `hermes_cli/web_routers/local_models.py`. These routes drive the llama.cpp runtime that Hermes manages **on the server's machine** (install engine, download GGUF models, start/stop the local server). Auth for all of them: dashboard. Only three take `profile` (noted below); the rest act on the machine. All are P2 or skip for Android ("local-model management").

Work runs as jobs. `Job` (`_job` :134, `_job_view` :189): `job_id`: string, `kind`: `"runtime-install"` | `"model-download"` | `"quickstart"` | `"model-activate"`, `target`: string, `model_id`: string | null, `status`: `"running"` | `"paused"` | `"done"` | `"error"`, `phase`: string, `detail`: string, `total_bytes`: int | null, `done_bytes`: int, `started_at`: float (epoch s), `error`: string | null, `pause_requested`: bool, `can_pause`: bool, `can_resume`: bool, and when known `percent`: int, `bytes_per_sec`: float, `eta_seconds`: int.

### GET /api/local-models/status
- Source: `hermes_cli/web_routers/local_models.py:545` (`local_models_status`)
- Auth: dashboard
- Request: none.
- Response: `200 {"enabled": bool, "tag": string, "configured_tag": string, "update_available": bool, "runtime_installed": bool, "runtime_backend": string | null, "server_running": bool, "server_base_url": string | null, "active_model_id": string | null, "loaded_models": object, "loading": {model_id: {"stage", "value", "percent"}}, "placement": object, "models": [{"id": string, "size_bytes": int, "size_label": string}], "models_dir": string}`. `UNVERIFIED`: inner shape of `loaded_models` and `placement` (built by `_loaded_models`, not read).
- Android priority: P2.

### GET /api/local-models/hardware
- Source: `hermes_cli/web_routers/local_models.py:597` (`local_models_hardware`)
- Auth: dashboard
- Request: none.
- Response: `200 {"uma": bool, "vram_total_bytes": int, "vram_usable_bytes": int, "ram_total_bytes": int, "ram_available_bytes": int, "vram_label": string, "gpu_name": string | null, "gpu_util_percent": number | null, "vram_used_bytes": int | null}`.
- Android priority: P2.

### GET /api/local-models/catalog
- Source: `hermes_cli/web_routers/local_models.py:676` (`local_models_catalog`; row `_catalog_row` :628)
- Auth: dashboard
- Request: none.
- Response: `200 {"models": [Row]}`. `Row`: `id`, `display_name`, `description`: string; `native_context`: int, `native_context_label`: string; `recommended`: bool, `recommended_reason`: string | null; `downloaded`: bool, `downloaded_model_id`, `downloaded_quant`: string | null; `mtp`, `vision`, `needs_engine`: bool; `min_engine`: string | null; `fits`: bool; `size_bytes`: int, `size_label`: string; `fit_summary`: string. When `fits` is true also `model_id`, `quant`: string, `quant_validated`: bool, `variant_count`: int, `quant_reason`: string, and usually `start_window`: int, `start_window_label`: string, `spilled`: bool. When false also `fit_detail`: string.
- Android priority: P2.

### GET /api/local-models/jobs
- Source: `hermes_cli/web_routers/local_models.py:991` (`local_models_jobs`)
- Auth: dashboard
- Request: none.
- Response: `200 {"jobs": [Job]}` — running/paused first, then the 20 most recent finished.
- Android priority: P2.

### GET /api/local-models/jobs/{job_id}
- Source: `hermes_cli/web_routers/local_models.py:1001` (`local_models_job`)
- Auth: dashboard
- Request: path `job_id`.
- Response: `200 Job`. `404 "job not found"`.
- Android priority: P2.

### POST /api/local-models/quickstart
- Source: `hermes_cli/web_routers/local_models.py:861` (`local_models_quickstart`)
- Auth: dashboard
- Request: query `profile` optional (the profile whose default model is set); body `{"model_id": string | null}` (null = the machine's recommended model).
- Response: `200 {"job_id": string, "model_id": string, "display_name": string, "needs_runtime": bool, "needs_download": bool, "download_bytes": int}`. `409` when no model fits, no recommendation exists, or setup is already running; `404` unknown model.
- Android priority: P2.

### POST /api/local-models/runtime/install
- Source: `hermes_cli/web_routers/local_models.py:722` (`local_models_runtime_install`)
- Auth: dashboard
- Request: query `profile` optional; body `{"backend": string | null}` (null = auto-detect).
- Response: `200 {"job_id": string, "backend": string, "tag": string}`.
- Android priority: P2.

### POST /api/local-models/download
- Source: `hermes_cli/web_routers/local_models.py:768` (`local_models_download`)
- Auth: dashboard
- Request: body `{"model_id": string}` (a catalog family id or an exact variant id).
- Response: `200 {"job_id": string, "model_id": string}` or `200 {"job_id": null, "already_downloaded": true, "model_id": string}`. `404` unknown model; `409` engine too old or no variant fits.
- Android priority: P2.

### POST /api/local-models/download/pause
- Source: `hermes_cli/web_routers/local_models.py:785` (`local_models_download_pause`)
- Auth: dashboard
- Request: body `{"job_id": string}`.
- Response: `200 {"ok": true, "paused": bool}`. `404 "unknown download job"`.
- Android priority: P2.

### POST /api/local-models/download/resume
- Source: `hermes_cli/web_routers/local_models.py:798` (`local_models_download_resume`)
- Auth: dashboard
- Request: body `{"job_id": string}`.
- Response: `200 {"ok": true, "resumed": bool}`. `404 "unknown download job"`.
- Android priority: P2.

### DELETE /api/local-models/models/{model_id}
- Source: `hermes_cli/web_routers/local_models.py:807` (`local_models_delete`)
- Auth: dashboard
- Request: path `model_id`.
- Response: `200 {"ok": true}`. `404 "model not found"`.
- Android priority: P2.

### POST /api/local-models/server
- Source: `hermes_cli/web_routers/local_models.py:929` (`local_models_server`)
- Auth: dashboard
- Request: body `{"action": "stop" | "start"}`.
- Response: `200 {"ok": true, "action": string}`. `400 "action must be 'stop' or 'start'"`, `409` (another process owns the server), `502` (start/stop failed).
- Android priority: P2.

### POST /api/local-models/eject
- Source: `hermes_cli/web_routers/local_models.py:946` (`local_models_eject`)
- Auth: dashboard
- Request: body `{"model_id": string}`.
- Response: `200 {"ok": true}`. `409 "local server is not running"`, `502`.
- Android priority: P2 — free the model's GPU memory.

### POST /api/local-models/activate
- Source: `hermes_cli/web_routers/local_models.py:964` (`local_models_activate`)
- Auth: dashboard
- Request: query `profile` optional; body `{"model_id": string}` (an exact downloaded variant id).
- Response: `200 {"job_id": string}`. `404 "<id> is not downloaded"`.
- Notes: makes the local model that profile's default for new chats (same config write as `POST /api/model/set`).
- Android priority: P2.

### GET /api/local-models/search
- Source: `hermes_cli/web_routers/local_models.py:1011` (`local_models_search`)
- Auth: dashboard
- Request: query `q`: string (required), `limit`: int (default 20).
- Response: `200 {"hits": [{"repo": string, "downloads": int, "likes": int, "updated": string, "gated": bool, ...}]}` (Hugging Face GGUF search; empty `q` gives `{"hits": []}`). `502 "Hugging Face search unavailable: ..."`. `UNVERIFIED`: whether `HFModelHit` has fields beyond those five (`hermes_cli/local_runtime/hf_browse.py:49`, only the first lines read).
- Android priority: P2.

### GET /api/local-models/search/files
- Source: `hermes_cli/web_routers/local_models.py:1020` (`local_models_search_files`)
- Auth: dashboard
- Request: query `repo`: string (required).
- Response: `200 {"files": [{"label": string, "paths": [string], "total_bytes": int, "fit": "fits-gpu" | "needs-ram" | "too-big" | "unknown", ...}]}`. `502 "Could not list <repo>: ..."`.
- Android priority: P2.

### POST /api/local-models/download-browsed
- Source: `hermes_cli/web_routers/local_models.py:1029` (`local_models_download_browsed`)
- Auth: dashboard
- Request: body `{"repo": string, "paths": [string]}` (one `.gguf`, or every part of a split file, in order).
- Response: `200 {"job_id": string, "model_id": string}` or `{"job_id": null, "already_downloaded": true, "model_id": string}`. `422 "no .gguf files given"`.
- Android priority: P2.

### POST /api/local-models/sideload
- Source: `hermes_cli/web_routers/local_models.py:1052` (`local_models_sideload`)
- Auth: dashboard
- Request: body `{"path": string}` (absolute path of a `.gguf` on the server).
- Response: `200 {"ok": true, "model_id": string, "already_present"?: true}`. `422 "Pick a .gguf model file"`.
- Android priority: skip — needs a file path on the host.

---

## Configuration and environment

Source files: `hermes_cli/web_routers/config_env.py`, `hermes_cli/web_routers/analytics.py` (raw YAML), helpers in `hermes_cli/web_server_config.py`.

### GET /api/config
- Source: `hermes_cli/web_routers/config_env.py:82` (`get_config`); shaping `hermes_cli/web_server_config.py:422` (`_normalize_config_for_web`)
- Auth: dashboard
- Request: query `profile` optional; `include_defaults`: bool (default true). With `false` only values saved in the file are returned (to tell user choices from defaults).
- Response: `200` the profile's `config.yaml` as a JSON object (merged over defaults), with two changes: `model` is **flattened to the model id string** (the on-disk `model:` mapping with `provider`, `base_url`, ... is dropped), and `model_context_length`: int is added (0 = auto). Keys beginning with `_` are removed. The key set is the Hermes config schema; fields a phone client is likely to read: `model`: string, `agent.reasoning_effort`: string, `approvals.mode`: string, `display.*`, `mcp_servers`: object, `memory.provider`: string, `terminal.backend`: string.
- Notes: `${VAR}` references are expanded with the profile's secrets, so the response can contain secret values. The provider of the current model is not in this response; read it from `GET /api/model/info` or `GET /api/model/options`.
- Android priority: P1 — read the default reasoning effort and approval mode.

### PUT /api/config
- Source: `hermes_cli/web_routers/config_env.py:140` (`update_config`); body `ConfigUpdate` (`web_models.py:11`); reverse shaping `hermes_cli/web_server_config.py:910` (`_denormalize_config_from_web`)
- Auth: dashboard
- Request: query `profile` optional, `preserve_language`: bool (default false); body `{"config": object, "profile": string | null}`.
- Response: `200 {"ok": true}`. `400` when a changed `model` string is rejected; `500 "Internal server error"`; config-write refusals (`403`/`400`/`413`/`409`).
- Notes: **deep merge** over the file, not a replacement: a partial object such as `{"config": {"agent": {"reasoning_effort": "high"}}}` is valid, and a key can never be deleted through this route. Sending `model` as a string that differs from the stored one re-detects the provider; prefer `POST /api/model/set`. A change of `approvals.mode` on the dashboard's own profile is pushed to live chats as a `session.info` event.
- Android priority: P2 — editing configuration (needed earlier only if the default reasoning effort is to be changed without an open chat).

### GET /api/config/issues
- Source (1.0.0): `hermes_cli/web_routers/config_env.py` (`get_config_issues`); checks `hermes_cli/config.py` (`validate_config_structure`), shape `hermes_cli/config_issues.py` (`ConfigIssue`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"issues": [{"severity": "error" | "warning", "message": string, "hint": string}]}`: the `config.yaml` warnings the gateway and CLI print at start (a custom provider without its URL, a bad timezone, ...), for clients that never see stderr. Empty list when nothing is wrong. `503` with the backend's message when the config backend is unavailable.
- Hermes 0.23.6 has no such route: it answers `404 {"detail": "No such API endpoint: /api/config/issues"}`.
- Talaria shows the list on a bot's details page (Bots → a bot), errors first, and nothing when the list is empty, the route is absent (remembered for the sign-in) or the answer is `503`.

### GET /api/config/defaults
- Source: `hermes_cli/web_routers/config_env.py:96` (`get_defaults`)
- Auth: none (public)
- Request: none.
- Response: `200` the built-in `DEFAULT_CONFIG` object (same nesting as `config.yaml`, `model` in its on-disk form).
- Android priority: P2.

### GET /api/config/schema
- Source: `hermes_cli/web_routers/config_env.py:101` (`get_schema`); builder `hermes_cli/web_server_config.py:242`
- Auth: none (public)
- Request: query `profile` optional (scopes the dynamic option lists).
- Response: `200 {"fields": {"<dot.path>": {"type": string, "description": string, "category": string, ...}}, "category_order": [string]}`. `type` is inferred from the default value: `boolean`, `number`, `list`, `object` or `string` (`web_server_config.py:234`); per-field overrides can replace it (select fields carry `options`). `UNVERIFIED`: the full set of override keys and override `type` names (`_SCHEMA_OVERRIDES` in `web_server_config.py`, not read).
- Android priority: P2 — only for a generic settings editor.

### GET /api/config/raw
- Source: `hermes_cli/web_routers/analytics.py:33` (`get_config_raw`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"yaml": string, "path": string}` (`yaml` is `""` when the file does not exist). `409 "This config backend has no raw config file"`.
- Android priority: P2.

### PUT /api/config/raw
- Source: `hermes_cli/web_routers/analytics.py:56` (`update_config_raw`); body `RawConfigUpdate` (`web_models.py:578`)
- Auth: dashboard
- Request: query `profile` optional; body `{"yaml_text": string, "profile": string | null}`.
- Response: `200 {"ok": true}`. `400 "Invalid YAML: ..."` / `"YAML must be a mapping"`; `500`.
- Notes: replaces the whole document (no merge).
- Android priority: P2.

### GET /api/env
- Source: `hermes_cli/web_routers/config_env.py:283` (`get_env_vars`; `_get_env_vars_sync` :290)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200` an object keyed by environment variable name (known provider/tool variables whether set or not, plus any other key present in the profile's `.env`). Each value: `is_set`: bool, `redacted_value`: string | null, `description`: string, `url`: string | null, `category`: string (`provider`, `tool`, ..., `custom`), `is_password`: bool, `tools`: string[], `advanced`: bool, `channel_managed`: bool, `provider`: string, `provider_label`: string, `provider_profiles`: `[{"provider", "provider_label", "description", "url", "primary"}]`, `provider_primary`: bool, `custom`: bool.
- Android uses this in Providers and in the opt-in environment editor, which reads the selected profile on resume and after mutations. Its list decodes only set status and ownership metadata.

### PUT /api/env
- Source: `hermes_cli/web_routers/config_env.py:352` (`set_env_var`); body `EnvVarUpdate` (`web_models.py:15`)
- Auth: dashboard
- Request: query `profile` optional; body `{"key": string, "value": string, "profile"?: string, "provider_setup"?: bool}` (`api_key` is ignored here).
- Response: `200 {"ok": true, "key": string, "config_updates": [...]}`. `400` for a redacted preview sent back, an invalid/denylisted variable name (`PATH`, `LD_PRELOAD`, ...) or a locked key; `500 "Internal server error"`.
- Android uses this for provider keys and for edits in the opt-in environment editor. The editor pins the profile in the query and preserves spaces in the value.

### DELETE /api/env
- Source: `hermes_cli/web_routers/config_env.py:1194` (`remove_env_var`); body `EnvVarDelete` (`web_models.py:26`)
- Auth: dashboard
- Request: query `profile` optional; **JSON body on a DELETE**: `{"key": string, "profile"?: string}`.
- Response: `200 {"ok": true, "key": string, "removed": bool, "pool_pruned": ..., "providers": [...], "config_scrubbed": [...], "found": true}`. `404 "<key> not found in .env"`, `400`, `500`.
- Android priority: P2.

### POST /api/env/reveal
- Source: `hermes_cli/web_routers/config_env.py:1212` (`reveal_env_var`)
- Auth: dashboard (+ route check)
- Request: query `profile` optional; body `{"key": string, "profile"?: string}`.
- Response: `200 {"key": string, "value": string}` (the unredacted secret). `404` not set; `429 "Too many reveal requests. Try again shortly."` (5 per 30 s, server-wide).
- Android requests a single value after an explicit Reveal action in the opt-in HTTPS editor. The secured dialog closes after 15 seconds, on backgrounding or when leaving the page.

### GET /api/egress/status
- Source: `hermes_cli/web_routers/config_env.py:114` (`get_egress_status`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"text": string}` (human-readable egress proxy status).
- Android priority: skip — host networking diagnostics.

---

## Tools

Source file: `hermes_cli/web_routers/tools.py`. Request models: `hermes_cli/web_models.py:537-566`. A "toolset" is a named group of agent tools (web, terminal, image_gen, tts, ...). Toggles take effect for new sessions.

### GET /api/tools/toolsets
- Source: `hermes_cli/web_routers/tools.py:224` (`get_toolsets`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200` a **top-level JSON array** (not an object) of `{"name": string, "label": string, "description": string, "platform": string, "platform_label": string, "enabled": bool, "available": bool (same value as `enabled`), "configured": bool (required keys present), "tools": [string] (sorted tool names)}`.
- Android priority: P1 — view which toolsets a profile has.

### PUT /api/tools/toolsets/{name}
- Source: `hermes_cli/web_routers/tools.py:274` (`toggle_toolset`); body `ToolsetToggle`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"enabled": bool, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "platform": string, "enabled": bool, "post_setup_started": string | null}` (non-null when enabling started a background install, action name `tools-post-setup`). `400 "Unknown toolset: <name>"`; config-write refusals.
- Android priority: P2.

### GET /api/tools/toolsets/{name}/config
- Source: `hermes_cli/web_routers/tools.py:339` (`get_toolset_config`)
- Auth: dashboard
- Request: path `name`; query `profile` optional.
- Response: `200 {"name": string, "has_category": bool, "providers": [P], "active_provider": string | null}`. `P`: `name`, `badge`, `tag`: string; `env_vars`: `[{"key": string, "prompt": string, "url": string | null, "default": string | null, "is_set": bool}]`; `post_setup`: string | null; `requires_nous_auth`: bool; `managed_nous_feature`: string | null; `is_active`: bool; `status`: string (readiness label). For `web`: per-provider `web_backend`: string and `capabilities`: string[], plus top-level `active_search_backend`, `active_extract_backend`: string | null and `search_via_nous`, `extract_via_nous`: bool. For `tts`: per-provider `tts_provider`. `400` unknown toolset. `UNVERIFIED`: the value set of `status` (from `provider_readiness_status` in `hermes_cli/tools_config.py`, not read).
- Android priority: P2.

### GET /api/tools/toolsets/{name}/models
- Source: `hermes_cli/web_routers/tools.py:425` (`get_toolset_models`)
- Auth: dashboard
- Request: path `name` (`image_gen` or `video_gen`; any other name gets the empty answer); query `provider` (picker row name, default the active one), `profile` optional.
- Response: `200 {"name": string, "has_models": bool, "provider"?: string, "plugin"?: string, "models": [{"id", "display", "speed", "strengths", "price": string}], "current": string | null, "default": string | null}`. No catalog: `{"name", "has_models": false, "models": [], "current": null, "default": null}`.
- Android priority: P2.

### PUT /api/tools/toolsets/{name}/model
- Source: `hermes_cli/web_routers/tools.py:465` (`select_toolset_model`); body `ToolsetModelSelect`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"model": string, "provider"?: string, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "model": string, "plugin": string}`. `400` for a toolset without a catalog, a missing model, no model-capable backend, or an unknown model.
- Android priority: P2.

### PUT /api/tools/toolsets/{name}/provider
- Source: `hermes_cli/web_routers/tools.py:497` (`select_toolset_provider`); body `ToolsetProviderSelect`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"provider": string, "capability"?: "search" | "extract" (only for `web`), "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "provider": string, "capability"?: string, "needs_nous_auth"?: true, "feature"?: string}`. `needs_nous_auth` means the selection was saved but will not work until the user signs in to Nous Portal. `400` unknown toolset/provider/capability.
- Android priority: P2.

### PUT /api/tools/toolsets/{name}/env
- Source: `hermes_cli/web_routers/tools.py:582` (`save_toolset_env`); body `ToolsetEnvUpdate`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"env": {KEY: value}, "profile"?: string}`. Only keys the toolset's providers declare are accepted; a blank value means "leave unchanged".
- Response: `200 {"ok": true, "name": string, "saved": [string], "skipped": [string], "is_set": {KEY: bool}}`. `400` unknown toolset, unknown env var, or a refused write.
- Android priority: P2.

### POST /api/tools/toolsets/{name}/post-setup
- Source: `hermes_cli/web_routers/tools.py:622` (`run_toolset_post_setup`); body `ToolsetPostSetup`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"key": string, "profile"?: string}` (`key` is a provider's `post_setup` value from the config route).
- Response: `200 {"ok": true, "pid": int, "name": "tools-post-setup", "key": string}` (background action). `400` unknown toolset or key; `500 "Failed to run post-setup: ..."`.
- Android priority: P2.

### GET /api/tools/terminal/backends
- Source: `hermes_cli/web_routers/tools.py:646` (`get_terminal_backends`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"active": string, "backends": [{"name": string, "label": string, "description": string, "active": bool, "status": "ready" | "needs_setup" | "unavailable", "detail": string}]}`. Built-in names: `local`, `docker`, `modal`, `daytona`, `ssh`; plugins may add more.
- Android priority: P2 — where the agent's shell commands run.

### PUT /api/tools/terminal/backend
- Source: `hermes_cli/web_routers/tools.py:673` (`select_terminal_backend`); body `TerminalBackendSelect`
- Auth: dashboard
- Request: query `profile` optional; body `{"backend": string, "profile"?: string}`.
- Response: `200 {"ok": true, "backend": string}`. `400 "Unknown terminal backend: ..."`.
- Android priority: P2.

### GET /api/tools/computer-use/status
- Source: `hermes_cli/web_routers/tools.py:697` (`get_computer_use_status`); shape `tools/computer_use/permissions.py:93`
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"platform": string, "platform_supported": bool, "installed": bool, "version": string | null, "ready": bool | null, "can_grant": bool, "checks": [...], "source": string | null, "error": string | null, ...per-permission booleans}`. `UNVERIFIED`: the per-permission key names (`_BOOLS` in that module, not read).
- Android priority: skip — host desktop permissions.

### POST /api/tools/computer-use/permissions/grant
- Source: `hermes_cli/web_routers/tools.py:706` (`grant_computer_use_permissions`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"ok": true, "pid": int, "name": "computer-use-grant"}`. `400` when the host is not macOS.
- Android priority: skip — opens a macOS permission dialog on the host.

---

## Skills

Source file: `hermes_cli/web_routers/skills.py`. Request models: `hermes_cli/web_models.py:455-535`.

### GET /api/skills
- Source: `hermes_cli/web_routers/skills.py:360` (`get_skills`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200` a **top-level JSON array** of `{"name": string, "description": string, "category": string, "locked": bool, "enabled": bool, "usage": int, "provenance": "hub" | "bundled" | "external" | "agent"}`. Disabled skills are included with `enabled: false`.
- Android priority: P1 — view a profile's skills.

### GET /api/skills/content
- Source: `hermes_cli/web_routers/skills.py:453` (`get_skill_content`)
- Auth: dashboard
- Request: query `name`: string (required), `profile` optional.
- Response: `200 {"name": string, "content": string (raw SKILL.md), "path": string}`. `404` skill or its SKILL.md missing; `500` read error.
- Android priority: P1 — skill detail page.

### PUT /api/skills/toggle
- Source: `hermes_cli/web_routers/skills.py:435` (`toggle_skill`); body `SkillToggle`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "enabled": bool, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "enabled": bool}`. The name is not validated; an unknown name is stored as disabled without error.
- Android priority: P2.

### PUT /api/skills/lock
- Source: `hermes_cli/web_routers/skills.py:412` (`lock_skill`); body `SkillLock`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "locked": bool, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "locked": bool}`. `404` unknown skill; `500` when the lock file is damaged.
- Android priority: P2 — protect a skill from agent edits.

### POST /api/skills
- Source: `hermes_cli/web_routers/skills.py:474` (`create_skill`); body `SkillCreate`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "content": string (SKILL.md text), "category"?: string, "profile"?: string}`.
- Response: `200 {"success": true, "message": string, "path": string, "skill_md": string, "_change": {"description": string}, "category"?: string, "hint": string}`. `400` with the validation error.
- Android priority: P2.

### PUT /api/skills/content
- Source: `hermes_cli/web_routers/skills.py:489` (`update_skill_content`); body `SkillContentUpdate`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "content": string, "profile"?: string}` (full rewrite).
- Response: `200 {"success": true, "message": string, "path": string, "_change": {"description": string}}`. `404` unknown skill; `400` other.
- Android priority: P2.

### Skill hub

A hub skill is identified by an `identifier` string. `HubSkill` (`_skill_meta_to_payload`, `skills.py:76`): `name`, `description`, `source`, `identifier`, `trust_level` (`builtin` | `trusted` | `community`): string; `repo`: string | null; `tags`: string[]. `installed` maps (`hermes_cli/web_server_profiles.py:392`): `{identifier: {"name", "trust_level", "scan_verdict"}}`.

### GET /api/skills/hub/sources
- Source: `hermes_cli/web_routers/skills.py:165` (`list_skills_hub_sources`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"sources": [{"id": string, "label": string, "searchable": bool, "rate_limited"?: bool (github), "available"?: bool (hermes-index)}], "index_available": bool, "featured": [HubSkill], "installed": {...}}`. `502 "Hub sources failed: ..."`.
- Android priority: P2.

### GET /api/skills/hub/official
- Source: `hermes_cli/web_routers/skills.py:141` (`list_official_skills`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"skills": [HubSkill + {"category": string, "installed": bool}]}`. `502`.
- Android priority: P2.

### GET /api/skills/hub/search
- Source: `hermes_cli/web_routers/skills.py:203` (`search_skills_hub`)
- Auth: dashboard
- Request: query `q`: string, `source`: string (default `all`), `limit`: int (default 20, clamped 1..50), `profile` optional.
- Response: `200 {"results": [HubSkill], "source_counts": {source: int}, "timed_out": [string], "installed": {...}}`. Empty `q` returns empty collections. `502 "Hub search failed: ..."`. Network-bound, up to 30 s.
- Android priority: P2.

### GET /api/skills/hub/preview
- Source: `hermes_cli/web_routers/skills.py:245` (`preview_skill_hub`)
- Auth: dashboard
- Request: query `identifier`: string (required), `profile` optional.
- Response: `200 HubSkill + {"skill_md": string, "files": [string]}`. `400 "identifier is required"`, `404 "Skill not found: ..."`, `502`.
- Android priority: P2.

### GET /api/skills/hub/scan
- Source: `hermes_cli/web_routers/skills.py:283` (`scan_skill_hub`)
- Auth: dashboard
- Request: query `identifier`: string (required), `profile` optional.
- Response: `200 {"name", "identifier", "source", "trust_level", "verdict", "summary": string, "policy": "allow" | "ask" | "block", "policy_reason": string, "findings": [{"severity", "category", "file", "line", "description"}], "severity_counts": {"critical", "high", "medium", "low": int}, "tier1": null | {"passed": bool, "incomplete_checks": [...], "findings": [{"check", "validator", "severity", "message", "file", "line", "secrets_class"}]}}`. `400`, `404`, `502`. Slow (allow 90 s).
- Android priority: P2 — show before installing.

### POST /api/skills/hub/install
- Source: `hermes_cli/web_routers/skills.py:96` (`install_skill_hub`); body `SkillInstallRequest`
- Auth: dashboard
- Request: query `profile` optional; body `{"identifier": string, "profile"?: string}`.
- Response: `200 {"ok": true, "pid": int, "name": string}` — a background action with a per-skill name `skills-install-<slug>-<hash>`; poll `/api/actions/{name}/status`. `400 "identifier is required"`; `500 "Failed to install skill: ..."`.
- Android priority: P2.

### POST /api/skills/hub/uninstall
- Source: `hermes_cli/web_routers/skills.py:106` (`uninstall_skill_hub`); body `SkillUninstallRequest`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "profile"?: string}`.
- Response: `200 {"ok": true, "pid": int, "name": string}` (action `skills-uninstall-<slug>-<hash>`). `400`, `500`.
- Android priority: P2.

### POST /api/skills/hub/update
- Source: `hermes_cli/web_routers/skills.py:116` (`update_skills_hub`); body `SkillsUpdateRequest` (optional)
- Auth: dashboard
- Request: query `profile` optional; body optional `{"profile"?: string}`.
- Response: `200 {"ok": true, "pid": int, "name": "skills-update"}`. `500`.
- Android priority: P2.

### GET /api/skills/hub/updates
- Source: `hermes_cli/web_routers/skills.py:124` (`list_skill_hub_updates`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"updates": [{"name": string, "identifier": string, "source": string}]}`. `502 "Update check failed: ..."`. Fetches from each skill's source (allow 120 s).
- Android priority: P2.

---

## MCP servers

Source file: `hermes_cli/web_routers/mcp.py`; helpers `hermes_cli/web_server_mcp.py`. Request models: `hermes_cli/web_models.py:367-391`. Changes take effect on the next session or gateway start.

`McpServer` (`_mcp_server_summary`, `web_server_mcp.py:84`): `name`: string, `transport`: `"http"` | `"stdio"` | `"unknown"`, `url`: string | null, `command`: string | null, `args`: string[], `env`: object (values redacted), `auth`: `"oauth"` | `"header"` | string | null, `enabled`: bool, `tools`: object | null (the server's `tools` config: an `include` or `exclude` list of tool names, each an exact name or an `fnmatch` pattern with `*`, `?` or `[`, plus optional capability switches `prompts` and `resources`; null = no filter), `source`: `"config"` | `"plugin"`, `plugin`: string | null. On 0.23.6, servers provided by a plugin are read-only (`409` on every write). On 1.0.0 a plugin's server shows the user's own filter, stored under `plugins.mcp_tools.<name>`, in place of the plugin's (`apply_portable_server_overrides`, `hermes_cli/mcp_config.py`).

### GET /api/mcp/servers
- Source: `hermes_cli/web_routers/mcp.py:94` (`list_mcp_servers`)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"servers": [McpServer]}` sorted by name. It lists configuration only: no connection state and no tool list (use the test route for that).
- Android priority: P1 — view MCP servers.

### POST /api/mcp/servers/{name}/test
- Source: `hermes_cli/web_routers/mcp.py` (`test_mcp_server`), `hermes_cli/mcp_config.py` (`probe_or_live_mcp_server` in 1.0.0)
- Auth: dashboard
- Request: path `name`, optional query `profile`, optional query `refresh` (boolean, default false on 1.0.0), no required body.
- Response: `200` with `{"ok": true, "tools": [{"name": string, "description": string, "schema_chars"?: int}], "prompts"?: int, "resources"?: int}` or `{"ok": false, "error": string, "tools": []}`. A missing server returns `404 "Server '<name>' not found"`.
- Hermes 1.0.0 can return cached tools for a connected server when `refresh` is false and can omit the prompt and resource counts. Talaria sends `refresh=true` to probe the connection and allows 120 s. Live QA confirmed that Hermes 0.23.6 accepts the extra query parameter and probes as usual.
- The list holds **every** tool the server offers, including the ones its filter keeps from the agent: both the live list (`get_live_mcp_server_tools`) and a cold probe (`_probe_single_server`) read the connection's full `tools/list`; the include/exclude filter applies only when tools are registered for the agent (`_make_tool_filter`, `tools/mcp/handlers.py`, 1.0.0).

### POST /api/mcp/servers
- Source: `hermes_cli/web_routers/mcp.py:110` (`add_mcp_server`); body `MCPServerCreate` (`web_models.py:367`); validation `web_server_mcp.py:17`
- Auth: dashboard
- Request: query `profile` optional; body
  - `name`: string, required.
  - Exactly one of `url`: string (HTTP/SSE) or `command`: string (stdio).
  - `args`: string[] and `env`: `{KEY: value}` — stdio only.
  - `auth`: `"none"` | `"oauth"` | `"header"` | null.
  - `bearer_token`: string | null — required with `auth: "header"`, refused otherwise; stored in the profile's `.env`.
  - `profile`: string | null.
- Response: `200 McpServer`. `400` validation text (`"Provide exactly one of URL (HTTP/SSE) or command (stdio)"`, `"Bearer token is required"`, a rejected suspicious command, ...); `409` name exists or is plugin-provided.
- Android priority: P2.

### PUT /api/mcp/servers
- Source: `hermes_cli/web_routers/mcp.py:160` (`replace_mcp_servers`); body `MCPServersReplace`
- Auth: dashboard
- Request: query `profile` optional; body `{"servers": {name: rawConfigObject}, "profile"?: string}` — replaces the **whole** `mcp_servers` map (anything omitted is deleted).
- Response: `200 {"ok": true}`. `400` with the joined issue list.
- Android priority: P2.

### DELETE /api/mcp/servers/{name}
- Source: `hermes_cli/web_routers/mcp.py:183` (`remove_mcp_server`)
- Auth: dashboard
- Request: path `name`; query `profile` optional.
- Response: `200 {"ok": true}`. `404` not found; `409` plugin-provided.
- Android priority: P2.

### PUT /api/mcp/servers/{name}/enabled
- Source: `hermes_cli/web_routers/mcp.py:371` (`set_mcp_server_enabled`); body `MCPEnabledToggle`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"enabled": bool, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "enabled": bool}`. `404`, `409` plugin-provided, `400 "Malformed server config"`.
- Android priority: P2.

### PUT /api/mcp/servers/{name}/tools
- Source (1.0.0): `hermes_cli/web_routers/mcp.py` (`set_mcp_server_tools`); body `MCPServerToolsUpdate`; saving `hermes_cli/mcp_config.py` (`save_mcp_server_tools_filter`, `normalize_mcp_tools_filter`)
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"include"?: string[] | null, "exclude"?: string[] | null, "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "tools": {"include": [...]} | {"exclude": [...]} | null}`, the filter as stored. The server normalises first: entries are trimmed and de-duplicated, include wins over exclude, an empty `exclude` (or no list at all) removes the filter, an empty `include` lets no tool through. `400` for a list with an empty or non-string entry (checked before anything is read or written); `404 "Server '<name>' not found"`; `403` in a managed install or when the key is administrator-managed. Config servers are written at `mcp_servers.<name>.tools` (other keys of that object, such as `prompts`, are kept); a plugin's server at `plugins.mcp_tools.<name>`.
- Hermes 0.23.6 has no such route and answers `405`.
- Talaria asks once per tested server whether the route is there, with `{"include": [""]}`, which 1.0.0 refuses with `400` before it looks at the server or the config. A `405` (or a 404 that is not the route's own) is remembered for the sign-in and the tools are then listed without switches. Each switch saves at once: an `exclude` list, unless the server already has an `include` list, which is then edited instead. A tool decided by a pattern in the list in force cannot be switched by name.
- Android priority: P2.

### POST /api/mcp/servers/{name}/auth
- Source: `hermes_cli/web_routers/mcp.py:254` (`auth_mcp_server`)
- Auth: dashboard (+ route check)
- Request: path `name`; query `profile` optional; no body.
- Response: `200 {"flow_id": string, "server_name": string, "status": string, "authorization_url": string | null, "error": string | null}`. The client opens `authorization_url` in a browser; the provider redirects to the server's own callback route. `status` is one of `starting`, `authorization_required` (waiting for the browser), `approved`, `error` (`tools/mcp_dashboard_oauth.py:45-153`). `404`, `409` (plugin-provided or a flow already in progress), `400` (stdio server, or header-auth server), `429` (8 flows already pending).
- Notes: the redirect goes to the dashboard's public URL or the request's base URL, so the phone's browser must be able to reach the server at that address.
- Android priority: P2.

### GET /api/mcp/oauth/flows/{flow_id}
- Source: `hermes_cli/web_routers/mcp.py:312` (`mcp_oauth_flow_status`)
- Auth: dashboard (+ route check)
- Request: path `flow_id`; query `profile` optional (1.0.0). In 1.0.0 the flow is found only under the profile it was started for, which defaults to the dashboard's own: send the same `profile` as the `POST .../auth`, or a flow started for another profile answers `404`. 0.23.6 takes no `profile` and ignores it.
- Response: `200` the same snapshot plus `tools` (the server's tools once connected). `404 "OAuth flow not found or expired"` (flows expire after 15 min).
- Android priority: P2.

### DELETE /api/mcp/oauth/flows/{flow_id}
- Source: `hermes_cli/web_routers/mcp.py:324` (`cancel_mcp_oauth_flow`)
- Auth: dashboard (+ route check)
- Request: path `flow_id`; query `profile` optional (1.0.0), as for `GET`. Under another profile 1.0.0 answers `{"ok": true, "status": "expired"}` and leaves the flow running. 0.23.6 ignores it.
- Response: `200 {"ok": true, "status": string}` (`"expired"` when the flow is already gone). Idempotent.
- Android priority: P2.

### GET /api/mcp/oauth/callback/{server_name}
- Source: `hermes_cli/web_routers/mcp.py:338` (`mcp_oauth_callback`)
- Auth: none (exempted in `web_server.py:477`; the `state` parameter authenticates the callback)
- Request: path `server_name` (may contain `/`); query `code`, `state`, `error`, `iss`.
- Response: an **HTML** page, not JSON: `200` "Authorization received", `400` failed/invalid, `404` "OAuth flow expired", `409` already used.
- Android priority: skip — a browser redirect target, never called by the app.

### GET /api/mcp/catalog
- Source: `hermes_cli/web_routers/mcp.py:439` (`list_mcp_catalog`; row `_catalog_entry_json` :398)
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"entries": [Entry], "diagnostics": [{"name", "kind", "message"}]}`. `Entry`: `name`, `description`: string; `connector_slug`, `source`: string | null; `transport`: string; `auth_type`: string; `required_env`: `[{"name", "prompt", "required"}]`; `command`: string | null; `args`: string[]; `url`: string | null; `install_url`, `install_ref`: string | null; `bootstrap`: string[]; `default_enabled`: string[] | null; `post_install`: string; `suggest`: `{"keywords", "hosts", "applications", "examples": string[], "requires_app": bool}` | null; `needs_install`, `installed`, `enabled`: bool. `404` unknown profile; `500 "Catalog unavailable: ..."`.
- Android priority: P2.

### POST /api/mcp/catalog/install
- Source: `hermes_cli/web_routers/mcp.py:471` (`install_mcp_catalog_entry`); body `MCPCatalogInstall`
- Auth: dashboard
- Request: query `profile` optional; body `{"name": string, "env"?: {KEY: value} (only variables the entry declares), "enable"?: bool (default true), "profile"?: string}`.
- Response: `200 {"ok": true, "name": string, "background": false}`, or `{"ok": true, "name": string, "background": true, "action": string}` for entries that need a git bootstrap (poll `/api/actions/{action}/status`). `404 "No catalog entry '<name>'"`; `400` undeclared or invalid env var, or an install error; `500 "Install failed: ..."`.
- Android priority: P2.

---

## Memory

Source files: `hermes_cli/web_routers/ops.py` (status, provider selection, reset), `hermes_cli/web_routers/memory_providers.py` (provider config and setup), `hermes_cli/memory_oauth.py` (provider OAuth).

### GET /api/memory
- Source: `hermes_cli/web_routers/ops.py:516` (`get_memory_status`); rows `hermes_cli/web_server_memory.py:335`
- Auth: dashboard
- Request: query `profile` optional.
- Response: `200 {"active": string (`""` = built-in memory), "providers": [{"name": string, "description": string, "available": bool, "configured": bool, "status": "ready" | "needs_config" | "unavailable" | "missing", "setup": Setup}], "builtin_files": {"memory": int, "user": int}}` (`builtin_files` are byte sizes of MEMORY.md and USER.md). `Setup` (`web_server_memory.py:73`): `{"pip_dependencies": [string], "python_dependencies_declared": bool, "external_dependencies": [{"name", "install", "check"}], "required_env": [string], "dependencies_installed": bool}`.
- Notes: there is no REST route that returns the memory text itself in this router.
- Android priority: P1 — show which memory backend is active and how much is stored.

### PUT /api/memory/provider
- Source: `hermes_cli/web_routers/ops.py:532` (`set_memory_provider`); body `MemoryProviderSelect`
- Auth: dashboard
- Request: query `profile` optional; body `{"provider": string}` (`""` or `"built-in"` switches external memory off).
- Response: `200 {"ok": true, "active": string}`. `400 "Unknown memory provider '<name>'."` or `400 "Memory provider '<name>' is not ready (...). Configure it in the dashboard first."` (`web_server_memory.py:380`).
- Android priority: P2.

### POST /api/memory/reset
- Source: `hermes_cli/web_routers/ops.py:553` (`reset_memory`); body `MemoryReset`
- Auth: dashboard
- Request: query `profile` — **required** when the server hosts more than one profile (`400` otherwise); body `{"target": "all" | "memory" | "user"}` (default `all`).
- Response: `200 {"ok": true, "deleted": [string]}` (file names removed). `400 "target must be all, memory, or user"`; `500 "Could not delete <file>: ..."`.
- Android priority: P2 — destructive; confirm with the user.

### GET /api/memory/providers/{name}/config
- Source: `hermes_cli/web_routers/memory_providers.py:499` (`get_memory_provider_config`)
- Auth: dashboard
- Request: path `name` (`[A-Za-z0-9][A-Za-z0-9_-]{0,63}`); query `surface`: `"declared"` or omitted, `profile` optional.
- Response: default surface `200 {"name": string, "label": string, "fields": [{"key", "label", "kind", "description", "placeholder": string, "required": bool, "value": any (`""` for secrets), "is_set": bool, "options": [...], "url": string, "when", "minimum", "maximum", "step"}], "setup": object}`; with `surface=declared` `200 {"name", "label", "docs_url": string, "fields": [{"key", "label", "kind", "description", "info", "placeholder", "inline", "group", "options": [{"value", "label", "description"}], "value", "is_set"}]}`. `404 "Unknown memory provider: <name>"`; `400` on a value error.
- Android priority: P2.

### PUT /api/memory/providers/{name}/config
- Source: `hermes_cli/web_routers/memory_providers.py:543` (`update_memory_provider_config`); body `MemoryProviderConfigUpdate`
- Auth: dashboard
- Request: path `name`; query `surface`, `profile` optional; body `{"values": {key: any}}`. Secrets are write-only; a blank secret leaves the stored one.
- Response: `200 {"ok": true, "active": string}` (the default surface also makes this provider the active one) or `200 {"ok": true}` (`surface=declared`). `404` unknown provider; `400` invalid value.
- Android priority: P2.

### POST /api/memory/providers/{name}/setup
- Source: `hermes_cli/web_routers/memory_providers.py:520` (`setup_memory_provider`); body `MemoryProviderSetupRequest`
- Auth: dashboard
- Request: path `name`; query `profile` optional; body `{"values": {key: any}}` (optional values to save first).
- Response: `200 {"ok": bool, "provider": string, "results": [{"kind", "name", "status", "command", ...}], "status": object | null}`. Runs the provider's declared install commands on the host synchronously (each up to 300 s). `404` unknown provider.
- Android priority: P2.

### POST /api/memory/providers/{provider}/oauth/start
- Source: `hermes_cli/memory_oauth.py:51` (`start_memory_oauth`); router mounted at `web_server.py:224`
- Auth: dashboard
- Request: path `provider`; query `profile` optional.
- Response: `200` whatever the provider plugin's `oauth_flow.start_loopback_flow_background()` returns. `UNVERIFIED`: shape — defined per memory-provider plugin, not read. `404` when the provider has no OAuth support; `500`.
- Notes: the flow opens a browser and a loopback listener **on the host**.
- Android priority: skip — only works at the host machine.

### GET /api/memory/providers/{provider}/oauth/status
- Source: `hermes_cli/memory_oauth.py:65` (`memory_oauth_status`)
- Auth: dashboard
- Request: path `provider`; query `profile` optional.
- Response: `200` the plugin's flow status; the docstring names the states `idle | pending | connected | error`. `UNVERIFIED`: shape — plugin-defined.
- Android priority: skip.

---

## Desktop plugins, display, UI preferences

These exist in the routers named in the task but are not usable by a phone client of stock `hermes dashboard`.

**Surface gating.** `/api/desktop-plugins/*` and `/api/ui-preferences` are mounted with a surface dependency (`hermes_cli/web_server.py:832`, `:871`; policy table `hermes_cli/web_server_surface.py:59`, `route_on` `:92`): they answer `404 "Not Found"` on the `dashboard`, `serve` and `gateway` surfaces and exist only on the `webapp` surface (`hermes webapp`). On the stock dashboard that Talaria signs in to, all six return `404`.

### GET /api/desktop-plugins/root
- Source: `hermes_cli/web_routers/desktop_plugins.py:115` (`desktop_plugins_root_route`)
- Auth: dashboard
- Request: none.
- Response: `200 {"root": string}` (host path); `404` off the webapp surface.
- Android priority: skip — serves Desktop renderer plugins (JavaScript).

### POST /api/desktop-plugins/reconcile
- Source: `hermes_cli/web_routers/desktop_plugins.py:120` (`reconcile_desktop_plugins`)
- Auth: dashboard
- Request: none.
- Response: `200 {"touched": [string], "refused": [{"name": string, "reason": string}]}` (`hermes_cli/desktop_plugin_halves.py:299`).
- Android priority: skip.

### GET /api/desktop-plugins/list
- Source: `hermes_cli/web_routers/desktop_plugins.py:128` (`list_desktop_plugins`)
- Auth: dashboard
- Request: query `path`: string (the root or a path under it).
- Response: `200 {"entries": [{"name": string, "path": string, "isDirectory": bool}]}`; `404` for a path outside the plugins root.
- Android priority: skip.

### GET /api/desktop-plugins/read
- Source: `hermes_cli/web_routers/desktop_plugins.py:133` (`read_desktop_plugin_file`)
- Auth: dashboard
- Request: query `path`: string (`<root>/<plugin>/plugin.js` or one of two marker files).
- Response: `200 {"byteSize": int, "path": string, "text": string, "truncated": false}`; `404`; `413 "Plugin source exceeds 16 MiB"`.
- Android priority: skip.

### WS /api/display/ws
- Source: `hermes_cli/web_routers/display.py:76` (`display_ws`)
- Auth: single-use ticket in the query string: `?display_ticket=<ticket>`. The ticket (30 s lifetime) is obtained with the `display.observe` RPC on the chat WebSocket. Origin/host are checked before the upgrade.
- Request: binary frames only — a raw RFB (VNC) stream of the profile's "Bot Desktop" screen. Keyboard/pointer input is forwarded only for the viewer holding the control lease.
- Response: binary RFB frames. Close codes: `4000` control taken by another viewer, `4001` Bot Desktop not running, `4401` ticket missing/expired/used or signed out, `4403` origin not allowed, `1003` non-binary or malformed frame.
- Android priority: skip — remote-desktop viewer, far outside the first version.

### GET /api/ui-preferences
- Source: `hermes_cli/web_routers/ui_preferences.py:30` (`get_ui_preferences`)
- Auth: dashboard
- Request: none.
- Response: `200 {"exists": bool, "revision": int, "values": {key: string}, "generation"?: string}`; `503` store busy; `404` off the webapp surface.
- Android priority: skip — the browser Webapp's shared UI settings store.

### PATCH /api/ui-preferences
- Source: `hermes_cli/web_routers/ui_preferences.py:38` (`patch_ui_preferences`)
- Auth: dashboard
- Request: body `{"values": {key: string | null}, "seed": bool}` (`null` deletes a key; `seed: true` only adds missing keys).
- Response: `200` the snapshot above; `400` unsupported key/value or store full; `503` busy; `404` off the webapp surface.
- Android priority: skip.

---

## Related JSON-RPC methods

These are **not REST**. They are JSON-RPC methods on the chat WebSocket `/api/ws`, part of stock Hermes (no plugin). The envelope, connection and error format belong to `02-chat-streaming.md`; they are listed here because they cover work in this file, and because the profile picture exists only here.

| Method | Source | Params | Result |
|---|---|---|---|
| `profiles.list` | `tui_gateway/methods_profiles.py:271` | `include_sessions`: bool (default true) | `{"profiles": [Row], "bot_mode_protocol": true, "install_id": string}`. `Row`: `name`, `path`, `is_default`, `model`, `provider`, `description`, `display_name`, `skill_count`, `previous_names`: string[], `ui_meta_revisions`: `{key: int}`, `ui_meta`: object (only when non-empty), `has_avatar`: bool; with sessions also `last_session`, `worker_session`, `canonical_session` (object or null). Error `5061`. |
| `profiles.get_asset` | `methods_profiles.py:451` | `name`, `asset` (only `"avatar"`) | `{"found": true, "mime": string, "size": int, "data": "data:<mime>;base64,..."}` or `{"found": false}`. Errors `4063` name required, `4064` profile not found, `5066`. |
| `profiles.set_asset` | `methods_profiles.py:413` | `name`, `asset`: `"avatar"`, and `data` (data URL or bare base64; PNG/JPEG/WebP, at most 2,000,000 bytes) or `clear: true` | `{"ok": true, "asset": string, "size": int}` (`removed` added on clear). Errors `4063`, `4064`, `4066` unknown asset, `4067` no data, `4068` bad base64, `4069` too large, `4070` unsupported format, `5065`. |
| `profiles.describe` | `methods_profiles.py:350` | `name` | `{"name", "description", "soul": string, "model": {"provider", "default"}, "skills": [{"name", "enabled"}], "toolsets": [...], "toolsets_pinned": bool, "mcp_servers": [{"name", "enabled", "transport"}]}`. Error `5063`. |
| `profiles.configure` | `methods_profiles.py:387` | `name` plus any of: `ui_meta` (+ `ui_meta_expected_revisions`), `soul`, `description`, `model` + `provider` (+ `confirm_expensive_model`), `disabled_skills`, `enabled_toolsets`, `enabled_mcp_servers` | `{"ok": bool, "applied": {section: bool}, "confirm_required"?: true, "confirm_message"?: string}`. Error `5064`. |
| `profiles.create` | `methods_profiles.py:296` | `name`, `description`, `clone_from`, `clone_all`, `clone_channels`, `no_skills`, `soul`, `model`, `provider`, `no_alias`, `share_auth`, `mirror_credentials` | `{"ok": true, "name", "path", "soul_written", "model_set", "mirrored", "warnings"}`. Errors `4061`, `4062` (refused), `5062`. |
| `model.options` | `tui_gateway/methods_complete.py:320` | `explicit_only`, `include_unconfigured`, `refresh`: bool; `session_id` (overlay the live chat's model as current); `profile` | Same payload as `GET /api/model/options`. Errors `5033`, `5098` (stale code). |
| `config.set` (`key: "model"`) | `tui_gateway/methods_config_set.py:176`, `:589` | `session_id`, `value`: `"<model> [--provider <slug>] [--session \| --global \| --once]"`, `confirm_expensive_model`: bool | `{"key", "value": resolved model, "warning", "confirm_required": bool, "confirm_message", "scope"}`; `deferred: true` when queued for the next turn. Errors `4001` (no live session), `4002`, `4030` (administrator-pinned), `5001`, `5032`. |
| `config.set` (`key: "reasoning"`) | `methods_config_set.py:389` | `session_id`, `value`: level or `none`, `scope`: `"global"` to persist to `agent.reasoning_effort` | `{"key", "value"}`. Error `4002` unknown value. |

The `ui_meta` blob is where Hermes Desktop keeps a bot's display colour, emoji and ordering (`ui_meta["hermes-bots"]`). It is client-defined, not interpreted by the server.

`UNVERIFIED`: the shapes of `last_session` / `worker_session` / `canonical_session` beyond what `methods_profiles.py:150-250` shows (`id`, `title`, `preview`, `started_at`, `last_active`, `message_count`, `live_message_count`; `canonical_session` adds `resolved_id`, `root_title`), and the item shape of `profiles.describe` `toolsets` (`_describe_toolsets`, not read).

---

## Minimal Android profile and model switching

Everything below uses stock routes and the dashboard credential from file 01. `<p>` is the chosen profile name.

1. **List profiles.** `GET /api/profiles` → `profiles[]`. Show `display_name` when non-empty, else `name`; show `model` / `provider` as the subtitle.
2. **Find the implicit profile.** `GET /api/profiles/active` → `current` is the profile that unscoped requests hit. Preselect that row on first run. If `current` is `"custom"`, send no `profile` parameter for that selection.
3. **Pick one.** No request is needed. Store the name and from then on send it explicitly:
   - REST: `?profile=<p>` on every route in this file (and `"profile": "<p>"` in write bodies; the body wins).
   - Chat: the `profile` parameter of `session.create` / `session.resume` on the WebSocket (file 02).
   Send `default` explicitly too.
4. **Show the models.** `GET /api/model/options?profile=<p>&explicit_only=true` → for each `providers[]` row list `models[]` under `name`. The current pair is the top-level `provider` + `model`; match a provider row by `slug`, falling back to membership in `aliases`. Use `capabilities[model].reasoning` to decide whether to show a reasoning control. Offer a manual refresh that repeats the call with `&refresh=true`. Handle `503` ("Restart required") by showing the message.
5. **Change the profile's default model.** `POST /api/model/set?profile=<p>` with `{"scope": "main", "provider": "<slug>", "model": "<id>", "profile": "<p>"}`.
   - `ok: true` → done; show the returned `provider` / `model` (they may be normalized).
   - `ok: false` with `confirm_required: true` → show `confirm_message`, and on acceptance resend with `"confirm_expensive_model": true`.
   - This affects **new chats only**.
6. **Change the model of the open chat.** On the WebSocket: `config.set` with `{"key": "model", "session_id": "<sid>", "value": "<id> --provider <slug> --session"}`; same `confirm_required` handshake; `deferred: true` means it applies at the next turn. Details in file 02.
7. **Reasoning effort (optional for v1).** Open chat: `config.set` with `{"key": "reasoning", "session_id": "<sid>", "value": "<level>"}`. Profile default: `PUT /api/config?profile=<p>` with `{"config": {"agent": {"reasoning_effort": "<level>"}}, "profile": "<p>"}`. Read the [model's declared levels](#per-model-constraints) from the model inventory, with the full ladder as the fallback.

Request count for the core path: three GETs to render (profiles, active, model options) and one POST to switch.

## UNVERIFIED items

1. Whether the live z.ai API rejects `medium` for `glm-5.3-flash`; the server at this commit treats all `glm-5.3*` models as accepting low/medium/high/max ([Per-model constraints](#per-model-constraints)).
2. `GET /api/profiles/projects/tree`: full `Project` shape.
3. `GET /api/model/options`: complete key set of the local-runtime and `moa` provider rows.
4. `GET /api/model/moa`: exact top-level keys of the normalized config.
5. `GET /api/providers/oauth/nous/handoff`: response shape.
6. `GET /api/local-models/status`: inner shape of `loaded_models` and `placement`.
7. `GET /api/local-models/search` and `/search/files`: any fields beyond those listed.
8. `GET /api/config/schema`: per-field override keys and override `type` names.
9. `GET /api/tools/toolsets/{name}/config`: value set of a provider's `status`.
10. `GET /api/tools/computer-use/status`: per-permission key names.
11. `POST/GET /api/memory/providers/{provider}/oauth/*`: response shapes (plugin-defined).
12. RPC `profiles.list` session sub-objects and `profiles.describe` `toolsets` items.
