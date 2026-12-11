# 05 — Tasks and ops: cron, Kanban, gateway, ops, and the full route inventory

Source of truth: `refs/hermes-agent` at tag `v0.23.5` (commit `a428f534`). All `file:line` references are relative to that clone.

## Summary

This file covers everything the dashboard serves that is not auth (01), chat (02), sessions/files (03) or profiles/models/capabilities (04):

- **Scheduled jobs (cron)** — `hermes_cli/web_routers/cron.py`, 14 routes under `/api/cron/*`. P1.
- **Kanban** — the bundled dashboard plugin `plugins/kanban/dashboard/plugin_api.py`, 48 routes mounted under `/api/plugins/kanban/*` (47 HTTP + 1 WebSocket). P1 for the board/task core, P2 for the rest.
- **Gateway and ops** — gateway restart/start/stop/drain/migrate, `hermes update`, action logs, webhooks, hooks, backup/import, doctor, checkpoints, usage analytics, delegation routing, git review, curator, learning graph, dashboard themes/plugins, Webapp launch routes, the saved-connection relay proxy, the Achievements plugin and the SPA/static routes. Mostly P2 or skip.
- **Route inventory** — every HTTP and WebSocket route the dashboard app registers, with the spec file that owns it (last section).

Findings that differ from what the work plan for this file assumed:

1. **There is no "pin model" or "mute" cron route.** Pinning a model is a field edit through `PUT /api/cron/jobs/{job_id}` (`updates.pinned`, or `updates.model`/`provider`). There is no per-job notification mute in stock Hermes. The stock routes are: list, get, runs, create, delivery targets, edit, pause, resume, trigger (run now), cancel (stop the live run), delete, the Chronos fire webhook, and blueprints.
2. **Kanban is a plugin, not a core router.** It is bundled and mounted by default, but a profile can disable it (`plugins.disabled`), in which case every `/api/plugins/kanban/*` request answers `404 {"detail": "Plugin not found"}`. The client must treat Kanban as optional.
3. **There are no `cron.list` / `cron.runs` JSON-RPC methods in stock Hermes** (`tui_gateway` only has `cron.manage`). Android should use the HTTP routes.
4. **`tui_gateway/` registers no HTTP or WebSocket routes of its own.** It is the JSON-RPC handler that `hermes_cli/web_routers/chat_ws.py` attaches to `/api/ws`.

### Conventions used in this file

- **Auth: standard** means the dashboard's normal `/api/*` gate, specified in `01-auth-connection.md`. In short (`hermes_cli/web_server.py:463` `auth_middleware`, `:453` `_dashboard_auth_gate`): on a loopback/ungated bind every `/api/*` path except the public list needs the session token (`X-Hermes-Session-Token: <token>` or `Authorization: Bearer <token>`); on a gated bind (`auth_required`) it needs the signed-in session cookie or a native bearer token. Failure is `401 {"detail": "Unauthorized"}`.
- **Public** means the path is in `PUBLIC_API_PATHS` (`hermes_cli/dashboard_auth/public_paths.py:9`) and skips that gate.
- **`_require_token`** (`hermes_cli/web_server.py:333`) is an extra per-route check some sensitive routes run. It accepts the same credentials as the standard gate, so for a signed-in client it adds nothing; it is noted where present.
- **`?profile=`**: most routes accept an optional `profile` query parameter naming the Hermes profile to act on. Unknown profile → `404`, invalid name → `400`. Rules for it are in `04-profiles-models-capabilities.md`.
- Errors are FastAPI's default shape `{"detail": <string or object>}` unless a route says otherwise. Body validation failures are `422` with FastAPI's `{"detail": [{loc, msg, type}, ...]}`.
- Timestamps: cron uses ISO-8601 strings for job fields and float epoch seconds for run rows; Kanban uses integer epoch seconds everywhere.

## Endpoint table (this file's own area)

182 route registrations: 19 P1, 52 P2, 111 skip, no P0. None of them is needed to sign in, list sessions, chat, approve tools or switch model.

**Scheduled jobs (Part 1)** — 14 routes (9 P1, 4 P2, 1 skip)

| Method | Path | Priority |
|---|---|---|
| GET | `/api/cron/blueprints` | P2 |
| POST | `/api/cron/blueprints/instantiate` | P2 |
| GET | `/api/cron/delivery-targets` | P1 |
| POST | `/api/cron/fire` | skip |
| GET | `/api/cron/jobs` | P1 |
| POST | `/api/cron/jobs` | P1 |
| DELETE | `/api/cron/jobs/{job_id}` | P1 |
| GET | `/api/cron/jobs/{job_id}` | P2 |
| PUT | `/api/cron/jobs/{job_id}` | P1 |
| POST | `/api/cron/jobs/{job_id}/cancel` | P2 |
| POST | `/api/cron/jobs/{job_id}/pause` | P1 |
| POST | `/api/cron/jobs/{job_id}/resume` | P1 |
| GET | `/api/cron/jobs/{job_id}/runs` | P1 |
| POST | `/api/cron/jobs/{job_id}/trigger` | P1 |

**Kanban plugin (Part 2)** — 48 routes (9 P1, 31 P2, 8 skip)

| Method | Path | Priority |
|---|---|---|
| GET | `/api/plugins/kanban/assignees` | P2 |
| DELETE | `/api/plugins/kanban/attachments/{attachment_id}` | P2 |
| GET | `/api/plugins/kanban/attachments/{attachment_id}` | P2 |
| GET | `/api/plugins/kanban/board` | P1 |
| GET | `/api/plugins/kanban/boards` | P1 |
| POST | `/api/plugins/kanban/boards` | P2 |
| POST | `/api/plugins/kanban/boards/import` | skip |
| DELETE | `/api/plugins/kanban/boards/{slug}` | P2 |
| PATCH | `/api/plugins/kanban/boards/{slug}` | P2 |
| POST | `/api/plugins/kanban/boards/{slug}/export` | skip |
| POST | `/api/plugins/kanban/boards/{slug}/switch` | skip |
| GET | `/api/plugins/kanban/config` | P2 |
| GET | `/api/plugins/kanban/diagnostics` | P2 |
| POST | `/api/plugins/kanban/dispatch` | P1 |
| POST | `/api/plugins/kanban/estimate` | skip |
| WS | `/api/plugins/kanban/events` | P2 |
| GET | `/api/plugins/kanban/home-channels` | P2 |
| DELETE | `/api/plugins/kanban/links` | P2 |
| POST | `/api/plugins/kanban/links` | P2 |
| GET | `/api/plugins/kanban/model-options` | P2 |
| GET | `/api/plugins/kanban/orchestration` | P2 |
| PUT | `/api/plugins/kanban/orchestration` | P2 |
| GET | `/api/plugins/kanban/profiles` | P1 |
| PATCH | `/api/plugins/kanban/profiles/{profile_name}` | P2 |
| POST | `/api/plugins/kanban/profiles/{profile_name}/describe-auto` | skip |
| GET | `/api/plugins/kanban/projects` | P2 |
| GET | `/api/plugins/kanban/runs/{run_id}` | P2 |
| GET | `/api/plugins/kanban/runs/{run_id}/inspect` | skip |
| POST | `/api/plugins/kanban/runs/{run_id}/terminate` | skip |
| GET | `/api/plugins/kanban/stats` | P2 |
| POST | `/api/plugins/kanban/tasks` | P1 |
| POST | `/api/plugins/kanban/tasks/bulk` | P2 |
| DELETE | `/api/plugins/kanban/tasks/{task_id}` | P1 |
| GET | `/api/plugins/kanban/tasks/{task_id}` | P1 |
| PATCH | `/api/plugins/kanban/tasks/{task_id}` | P1 |
| GET | `/api/plugins/kanban/tasks/{task_id}/attachments` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/attachments` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/comments` | P1 |
| POST | `/api/plugins/kanban/tasks/{task_id}/decompose` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/estimate` | skip |
| DELETE | `/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}` | P2 |
| GET | `/api/plugins/kanban/tasks/{task_id}/log` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/reassign` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/reclaim` | P2 |
| POST | `/api/plugins/kanban/tasks/{task_id}/specify` | P2 |
| GET | `/api/plugins/kanban/workers/active` | P2 |
| GET | `/api/plugins/kanban/workflow` | P2 |

**Gateway, ops and everything else (Part 3)** — 120 routes (1 P1, 17 P2, 102 skip)

| Method | Path | Priority |
|---|---|---|
| GET | `/api/actions/{name}/status` | P2 |
| GET | `/api/analytics/models` | P2 |
| GET | `/api/analytics/usage` | P2 |
| GET | `/api/config/raw` | skip |
| PUT | `/api/config/raw` | skip |
| GET | `/api/curator` | skip |
| PUT | `/api/curator/paused` | skip |
| POST | `/api/curator/run` | skip |
| POST | `/api/dashboard/agent-plugins/activate` | skip |
| POST | `/api/dashboard/agent-plugins/install` | skip |
| POST | `/api/dashboard/agent-plugins/update-all` | skip |
| DELETE | `/api/dashboard/agent-plugins/{name:path}` | skip |
| POST | `/api/dashboard/agent-plugins/{name:path}/disable` | skip |
| POST | `/api/dashboard/agent-plugins/{name:path}/enable` | skip |
| POST | `/api/dashboard/agent-plugins/{name:path}/update` | skip |
| GET | `/api/dashboard/font` | skip |
| PUT | `/api/dashboard/font` | skip |
| PUT | `/api/dashboard/plugin-providers` | P2 |
| GET | `/api/dashboard/plugins` | P1 |
| GET | `/api/dashboard/plugins/auto-update` | skip |
| PUT | `/api/dashboard/plugins/auto-update` | skip |
| GET | `/api/dashboard/plugins/catalog` | skip |
| GET | `/api/dashboard/plugins/hub` | P2 |
| GET | `/api/dashboard/plugins/rescan` | skip |
| POST | `/api/dashboard/plugins/{name:path}/visibility` | skip |
| PUT | `/api/dashboard/theme` | skip |
| GET | `/api/dashboard/themes` | skip |
| PUT | `/api/delegation/backend` | P2 |
| PUT | `/api/delegation/backends/model_map` | P2 |
| PUT | `/api/delegation/backends/profile_routes` | P2 |
| GET | `/api/delegation/routing` | P2 |
| POST | `/api/gateway/drain` | skip |
| POST | `/api/gateway/migrate` | skip |
| POST | `/api/gateway/migrate/backends/apply` | skip |
| GET | `/api/gateway/migrate/backends/plan` | skip |
| POST | `/api/gateway/migrate/backends/restore` | skip |
| GET | `/api/gateway/migrate/backends/status` | skip |
| GET | `/api/gateway/migrate/plan` | skip |
| POST | `/api/gateway/restart` | P2 |
| POST | `/api/gateway/start` | P2 |
| POST | `/api/gateway/stop` | P2 |
| GET | `/api/git/base-branches` | skip |
| POST | `/api/git/branch/switch` | skip |
| GET | `/api/git/branches` | skip |
| GET | `/api/git/file-diff` | skip |
| GET | `/api/git/gh-auth` | skip |
| POST | `/api/git/review/commit` | skip |
| GET | `/api/git/review/commit-context` | skip |
| POST | `/api/git/review/create-pr` | skip |
| GET | `/api/git/review/diff` | skip |
| GET | `/api/git/review/list` | skip |
| POST | `/api/git/review/pr-list` | skip |
| POST | `/api/git/review/push` | skip |
| GET | `/api/git/review/rev-parse` | skip |
| POST | `/api/git/review/revert` | skip |
| GET | `/api/git/review/ship-info` | skip |
| POST | `/api/git/review/stage` | skip |
| POST | `/api/git/review/unstage` | skip |
| GET | `/api/git/status` | skip |
| POST | `/api/git/worktree/add` | skip |
| POST | `/api/git/worktree/remove` | skip |
| GET | `/api/git/worktrees` | skip |
| POST | `/api/hermes/update` | P2 |
| GET | `/api/hermes/update/check` | P2 |
| GET | `/api/hermes/update/receipt` | P2 |
| WS | `/api/host-terminal` | skip |
| GET | `/api/learning/graph` | skip |
| DELETE | `/api/learning/node` | skip |
| GET | `/api/learning/node` | skip |
| PUT | `/api/learning/node` | skip |
| GET | `/api/memory` | P2 |
| PUT | `/api/memory/provider` | P2 |
| POST | `/api/memory/providers/{provider}/oauth/start` | skip |
| GET | `/api/memory/providers/{provider}/oauth/status` | skip |
| POST | `/api/memory/reset` | skip |
| POST | `/api/ops/backup` | skip |
| GET | `/api/ops/backup/download` | skip |
| GET | `/api/ops/checkpoints` | skip |
| POST | `/api/ops/checkpoints/prune` | skip |
| POST | `/api/ops/config-migrate` | skip |
| POST | `/api/ops/debug-share` | skip |
| POST | `/api/ops/doctor` | skip |
| POST | `/api/ops/dump` | skip |
| DELETE | `/api/ops/hooks` | skip |
| GET | `/api/ops/hooks` | skip |
| POST | `/api/ops/hooks` | skip |
| POST | `/api/ops/import` | skip |
| POST | `/api/ops/import-upload` | skip |
| POST | `/api/ops/prompt-size` | skip |
| POST | `/api/ops/security-audit` | skip |
| GET | `/api/plugins/hermes-achievements/achievements` | skip |
| GET | `/api/plugins/hermes-achievements/recent-unlocks` | skip |
| POST | `/api/plugins/hermes-achievements/rescan` | skip |
| POST | `/api/plugins/hermes-achievements/reset-state` | skip |
| GET | `/api/plugins/hermes-achievements/scan-status` | skip |
| GET | `/api/plugins/hermes-achievements/sessions/{session_id}/badges` | skip |
| GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD | `/api/plugins/{name}/{path:path}` | skip |
| GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS | `/api/relay/{connection_id}/{path:path}` | skip |
| WS | `/api/relay/{connection_id}/{path:path}` | skip |
| GET | `/api/shared-metrics/consent` | skip |
| PUT | `/api/shared-metrics/consent` | skip |
| POST | `/api/webapp/socket-ticket` | skip |
| POST | `/api/webapp/window-ticket` | skip |
| GET | `/api/webhooks` | skip |
| POST | `/api/webhooks` | skip |
| POST | `/api/webhooks/enable` | skip |
| DELETE | `/api/webhooks/{name}` | skip |
| PUT | `/api/webhooks/{name}/enabled` | skip |
| MOUNT | `/assets` | skip |
| GET | `/assets/webapp-guest.html` | skip |
| GET | `/assets/webapp-preview.html` | skip |
| GET | `/assets/webapp-preview.js` | skip |
| GET | `/assets/{filename}.css` | skip |
| GET | `/dashboard-plugins/@{profile}/{plugin_name}/{file_path:path}` | skip |
| GET | `/dashboard-plugins/{plugin_name}/{file_path:path}` | skip |
| GET | `/webapp/launch` | skip |
| GET | `/webapp/window` | skip |
| POST | `/webapp/window-session` | skip |
| GET | `/{full_path:path}` | skip |
| GET | `/{full_path:path}` | skip |

---

# Part 1 — Scheduled jobs (cron)

Router: `hermes_cli/web_routers/cron.py`, included at `hermes_cli/web_server.py:852` with no prefix. Helpers: `hermes_cli/web_server_cron.py`. Storage and scheduling: `cron/jobs.py`, `cron/executions.py`.

## Shared behaviour

**Profile resolution.** Every route takes `?profile=`. For the list it defaults to `"all"`. For single-job routes it is a *hint*: the server first checks that profile, then searches every profile for the job id (`cron.py:122` `_job_owner_profile`), so a wrong hint does not 404. When no profile holds the job the answer is `404 {"detail": "Job not found"}`. Profile errors from `web_server_cron.py:176` `_cron_profile_home`: `400` invalid name, `404 "Profile '<name>' does not exist."`, `409` when the profile is marked as run by another host.

**`job_id`** in a path may be the 12-hex id or the job's name (case-insensitive for trigger/cancel via `resolve_job_ref`). Use the id.

**Job object.** Returned by list, get, create, update, pause, resume and trigger. Built in `cron/jobs.py:1775` `create_job`, read through `cron/jobs.py:511` `_normalize_job_record`, and annotated by `web_server_cron.py:197` `_annotate_cron_job`.

| Field | Type | Notes |
|---|---|---|
| `id` | string | 12 hex chars. Legacy records without one read as `"unknown"`. |
| `name` | string | Never empty on read (falls back to the first 50 chars of the prompt). |
| `prompt` | string | May be `""` for skill/script jobs. |
| `skills` | string[] | |
| `skill` | string \| null | First of `skills`. |
| `model`, `provider`, `base_url` | string \| null | Per-job model pin. All null = follow the profile's main model. |
| `reasoning_effort` | string | Present only when set. |
| `script` | string \| null | Path relative to `<profile home>/scripts`. |
| `no_agent` | bool | `true` = script-only job (stdout is the output, no agent session). |
| `monitor_script`, `monitor_url` | string \| null | |
| `monitor_state` | any \| null | Scheduler bookkeeping. |
| `context_from` | string[] \| null | Job ids whose last output is injected; may contain `"self"`. |
| `schedule` | object | `{"kind": "cron", "expr", "display"}` \| `{"kind": "interval", "minutes", "display"}` \| `{"kind": "once", "run_at": ISO, "display"}`. |
| `schedule_display` | string | Human-readable schedule. |
| `repeat` | object | `{"times": int \| null, "completed": int}`; `times: null` = forever. |
| `enabled` | bool | The flag the scheduler honours. |
| `state` | string | `"scheduled"` \| `"paused"` \| `"completed"` \| `"error"` (derived, `cron/jobs.py:546`). |
| `paused_at` | ISO string \| null | |
| `paused_reason` | string \| null | |
| `created_at` | ISO string | |
| `next_run_at` | ISO string \| null | Null while paused or finished. |
| `last_run_at` | ISO string \| null | |
| `last_status` | string \| null | e.g. `"ok"`, `"error"`. Exact value set is `UNVERIFIED` (written by `cron/jobs.py:2451` `mark_job_run`, not traced). |
| `last_error`, `last_delivery_error` | string \| null | |
| `last_delivery_unverified` | any \| null | |
| `last_failure` | `{at, detail}` \| null | Not cleared by a later success. |
| `failure_streak` | int | |
| `deliver` | string | `"local"`, `"origin"`, a platform id, or a comma-joined list. |
| `failure_deliver` | string | Present only when set. |
| `origin` | object \| null | Where the job was created (chat). |
| `enabled_toolsets` | string[] \| null | `[]` = no tools; `null` = unrestricted. |
| `workdir` | string \| null | |
| `attach_to_session`, `interpreter`, `timezone`, `grace_minutes`, `catch_up`, `wrap_response` | various | Present only when set. |
| `profile`, `profile_name` | string | Owning profile (same value twice). |
| `hermes_home` | string | Absolute path on the host. |
| `is_default_profile` | bool | |
| `scheduler_heartbeat_age_s` | number \| null | Seconds since that profile's scheduler last ticked; null = never/unknown. |
| `latest_execution`, `live_execution` | object \| null | **List route only.** Rows of the execution ledger (`cron/executions.py:66`): `{id, job_id, source, process_id, pid, process_started_at, status, handoff_pending, handoff_started_at, claimed_at, started_at, finished_at, error}`; `status` is `claimed` \| `running` \| `completed` \| `failed` \| `unknown` \| `cancelled` \| `missed`. `live_execution` non-null means a run is in flight (show a Stop button). |

Stored records can carry additional scheduler bookkeeping keys; decode leniently and ignore unknown fields.

### GET /api/cron/jobs
- Source: hermes_cli/web_routers/cron.py:778 (`list_cron_jobs` → `:157` `_list_cron_jobs_sync`)
- Auth: standard
- Request: query `profile` (string, default `"all"`). `all` aggregates every profile and de-duplicates by job id, preferring the default profile's copy. Paused/disabled jobs are included.
- Response: `200` — a bare JSON **array** of job objects (not wrapped in an object). Errors: `400`/`404`/`409` from profile resolution when a specific profile is named.
- Android priority: P1 — the scheduled-jobs list.

### GET /api/cron/jobs/{job_id}
- Source: hermes_cli/web_routers/cron.py:783 (`get_cron_job` → `:200` `_get_cron_job_sync`)
- Auth: standard
- Request: path `job_id`; query `profile` (optional hint).
- Response: `200` job object (without `latest_execution`/`live_execution`). `404 {"detail": "Job not found"}`.
- Android priority: P2 — the list already carries the full object.

### GET /api/cron/jobs/{job_id}/runs
- Source: hermes_cli/web_routers/cron.py:788 (`list_cron_job_runs` → `:526` `_list_cron_job_runs_sync`, `:587` `_reconcile_cron_runs`)
- Auth: standard
- Request: path `job_id`; query `profile` (optional hint), `limit` (int, default 20, clamped to 1–100).
- Response: `200 {"runs": [run, ...], "limit": int}`, newest first, one row per execution. An unknown job id does **not** 404; it returns `{"runs": [], ...}`. Two kinds of row:
  - **Agent run** — a session row in the `/api/sessions` list shape (see `03-sessions-files.md`) with `source: "cron"`, plus `cron_job_id` (string), `cron_execution_id` (string \| null), `last_active` (float), `preview`, `is_active` (bool: not ended and active in the last 300 s), `scheduler_owned` (bool: the scheduler still holds this run), `archived` (bool), `profile` (string). `id` is a real session id and can be opened as a chat. A cancelled run's `title` is rewritten to `"CANCELLED · <reason>"`.
  - **Script-only run** (`cron.py:305` `_cron_output_run_row`) — `{"id": "cron_output:<job_id>:<stamp>" | "cron_output:<job_id>:exec:<n>" | "cron_output:<job_id>:latest", "title", "preview": string | null, "source": "cron_output", "started_at": float, "last_active": float, "ended_at": float, "input_tokens": 0, "output_tokens": 0, "message_count": 0, "tool_call_count": 0, "model": null, "cwd": null, "archived": false, "is_active": false}`. These ids are **not** sessions and cannot be opened.
- Android priority: P1 — run history of a job; tapping an agent run opens its session.

### POST /api/cron/jobs
- Source: hermes_cli/web_routers/cron.py:793 (`create_cron_job` → hermes_cli/web_server_cron.py:315 `_create_cron_job_sync`); body model `CronJobCreate` at hermes_cli/web_models.py:331
- Auth: standard
- Request: query `profile` (optional; default is the backend's own profile). JSON body:
  - `schedule` (string, **required**) — a cron expression (`"0 9 * * *"`), an interval (`"every 30m"`, `"2h"`), natural `"every day at 9am"` forms, or an ISO timestamp / duration for a one-shot. Parsed by `cron/jobs.py:791` `parse_schedule`.
  - `prompt` (string, default `""`), `name` (string, default `""`), `deliver` (string, default `"local"`).
  - `repeat` (int \| string \| null) — positive int, or `"forever"` / `"once"` / `"3"`. Non-positive int → 400.
  - `skills` (string[] \| null), `model`, `provider`, `base_url`, `script`, `workdir`, `timezone` (string \| null), `context_from` (list or delimited string \| null), `enabled_toolsets` (string[] \| null; `[]` = no tools), `no_agent` (bool, default false), `grace_minutes` (int \| string \| null), `catch_up` (strict bool \| null), `wrap_response` (strict bool \| null), `paused` (strict bool, default false), `paused_reason` (string \| null, requires `paused`).
  - Not accepted on create: `reasoning_effort`, `pinned`, `failure_deliver` (set them with a follow-up PUT).
  - A job needs at least one of prompt / skills / script; `no_agent: true` requires `script`.
- Response: `200` the created job object. Errors: `400 {"detail": "<reason>"}` (bad schedule, empty payload, script outside `<profile>/scripts`, unknown `context_from` job, prompt-scan or delivery-target refusal, unsafe `provider`+`base_url`); `424 {"detail": {...}}` when the job was saved but an external scheduler registration failed (`web_server_cron.py:307`); `422` body validation.
- Android priority: P1 — create a scheduled job.

### PUT /api/cron/jobs/{job_id}
- Source: hermes_cli/web_routers/cron.py:824 (`update_cron_job` → `:699` `_update_cron_job_sync`); body model `CronJobUpdate` at hermes_cli/web_models.py:360
- Auth: standard
- Request: path `job_id`; query `profile` (optional hint). JSON body `{"updates": {...}}` — a partial patch; only the keys sent change. Allowed keys (`cron.py:59` `_DASHBOARD_UPDATABLE_FIELDS`): `name`, `prompt`, `schedule`, `deliver`, `failure_deliver`, `skills`, `skill`, `repeat`, `enabled`, `model`, `provider`, `base_url`, `reasoning_effort`, `pinned`, `script`, `monitor_script`, `monitor_url`, `interpreter`, `context_from`, `enabled_toolsets`, `attach_to_session`, `workdir`, `no_agent`, `timezone`, `grace_minutes`, `catch_up`, `wrap_response`. Any other key → `400 "Cron job field(s) cannot be updated: ..."`.
  - **Pin model:** `{"updates": {"pinned": true}}` locks the profile's current main provider+model onto the job; `{"pinned": false}` clears both. `pinned` is not stored; it is rewritten into `provider`/`model` (`cron/jobs.py:1988` `_apply_pin_update`). An explicit `model` in the same patch wins. To pin a specific model send `{"model": "...", "provider": "...", "base_url": ""}`; to unpin send empty strings (empty → null).
  - `reasoning_effort: ""` clears the per-job level.
  - `deliver` accepts a string or a list (joined with commas); empty becomes `"local"`.
- Response: `200` the updated job object. Errors: `400` (unknown field, validation, same guards as create), `404` job not found.
- Android priority: P1 — edit a job, including its model pin.

### POST /api/cron/jobs/{job_id}/pause
- Source: hermes_cli/web_routers/cron.py:829 (`pause_cron_job` → `:722`; `cron/jobs.py:2141` `pause_job`)
- Auth: standard
- Request: path `job_id`; query `profile` (optional hint). No body is read (a `{"profile": ...}` body is ignored).
- Response: `200` the job object, now `enabled: false`, `state: "paused"`. `404` job not found.
- Android priority: P1

### POST /api/cron/jobs/{job_id}/resume
- Source: hermes_cli/web_routers/cron.py:834 (`resume_cron_job` → `:726`; `cron/jobs.py:2154` `resume_job`)
- Auth: standard
- Request: as pause.
- Response: `200` the job object, re-enabled with a fresh `next_run_at`. `404` job not found.
- Android priority: P1

### POST /api/cron/jobs/{job_id}/trigger
- Source: hermes_cli/web_routers/cron.py:839 (`trigger_cron_job` → `:730` `_trigger_cron_job_sync`)
- Auth: standard
- Request: as pause. "Run now". **The handler runs the job inside the request** (`fire_due` → `cron/scheduler.py:2744` `run_one_job`, in a worker thread) and compares `last_run_at` before and after, so the response normally arrives only when the run has finished: use a long read timeout (minutes) and do not retry on timeout. `run_one_job` can hand the run to a restart-safe external worker; whether the request then still waits for the end is `UNVERIFIED` (`_launch_external_cron_worker` not traced). A paused job is force-fired.
- Response: `200` the refreshed job object (compare `last_run_at`). A one-shot that removed itself returns the pre-run object with `enabled: false, state: "completed"`. Errors: `409 {"detail": "Job is already running or was claimed by another scheduler"}`; `409` when the scheduler provider cannot force-fire a paused job; `404` job not found.
- Android priority: P1 — "Run now".

### POST /api/cron/jobs/{job_id}/cancel
- Source: hermes_cli/web_routers/cron.py:844 (`cancel_cron_job` → `:752`; `cron/cancellation.py:224` `cancel_run`)
- Auth: standard
- Request: as pause. Stops the job's live run; the schedule is untouched.
- Response: `200 {"success": true, "cancelled": bool, "execution_id": string | null, "detail": string, "job_id": string}` plus `status` and `pid` when `cancelled` is true. Nothing in flight is not an error (`cancelled: false`). `404` job not found.
- Android priority: P2 — a Stop button for a running job.

### DELETE /api/cron/jobs/{job_id}
- Source: hermes_cli/web_routers/cron.py:849 (`delete_cron_job` → `:761`)
- Auth: standard
- Request: path `job_id`; query `profile` (optional hint).
- Response: `200 {"ok": true}`. `404` job not found; `400` on a store refusal. Past run sessions are kept.
- Android priority: P1

### GET /api/cron/delivery-targets
- Source: hermes_cli/web_routers/cron.py:798 (`get_cron_delivery_targets`); `cron/scheduler_delivery.py:587` `cron_delivery_targets`
- Auth: standard
- Request: query `profile` (optional).
- Response: `200 {"targets": [{"id": string, "name": string, "home_target_set": bool, "home_env_var": string | null}, ...]}`. The first entry is always `{"id": "local", "name": "Local (save only)", "home_target_set": true, "home_env_var": null}`; then one per configured gateway platform (a platform without a home channel is listed with `home_target_set: false`), and possibly `bot-chat:<profile>` entries. A failure reading platforms is swallowed (only `local` is returned). `404` for an unknown profile.
- Android priority: P1 — the "Deliver to" picker of the job editor.

### GET /api/cron/blueprints
- Source: hermes_cli/web_routers/cron.py:973 (`list_cron_blueprints`); entry shape `cron/blueprint_catalog.py:673`
- Auth: standard
- Request: query `profile` (optional).
- Response: `200 {"blueprints": [entry, ...]}` where entry = `{"key", "title", "description", "category", "tags": string[], "fields": [{"name", "type", "label", "default", "options": string[], "optional": bool, "strict": bool, "help"}], "source": "builtin" | "plugin", "plugin": string | null, "schedule": string (template), "scheduleHuman": string, "command": string, "appUrl": string}`. Note the camelCase keys `scheduleHuman` and `appUrl`. The `deliver` field's `options` are rewritten to `["origin", "local", <platforms>]`. `500 {"detail": ...}` on failure.
- Android priority: P2 — ready-made job templates.

### POST /api/cron/blueprints/instantiate
- Source: hermes_cli/web_routers/cron.py:992 (`instantiate_blueprint`); body model `AutomationBlueprintInstantiate` at hermes_cli/web_models.py:363
- Auth: standard
- Request: query `profile` (string, default `"default"` — unlike the other routes this one does not default to the backend's own profile, so always send it). JSON body `{"blueprint": "<key>", "values": {"<field name>": <value>, ...}}`.
- Response: `200` the created job object. Errors: `404 "Unknown blueprint: <key>"`; `422 {"detail": "<field error>"}` (a string, for inline display); `424` scheduler registration failed; `400` anything else.
- Android priority: P2

### POST /api/cron/fire
- Source: hermes_cli/web_routers/cron.py:854 (`cron_fire_webhook`)
- Auth: **public path**, but requires its own `Authorization: Bearer <JWT>` minted by the Nous portal (Chronos managed cron); verified by `plugins/cron_providers/chronos/verify.py`. Not a dashboard credential.
- Request: JSON `{"job_id": string}`.
- Response: forwards to the gateway's own `/api/cron/fire` on loopback and passes its status/body through. Own answers: `401 {"error": "invalid fire token"}`, `400 {"error": "missing job_id"}`, `200 {"status": "gone", "job_id"}`, `200 {"status": "gateway_stopped", ...}`, `503 {"error": "gateway unreachable; retry", ...}` with `Retry-After: 60`.
- Android priority: skip — server-to-server webhook.

## Cron-related things outside this router

- **JSON-RPC `cron.manage`** (`tui_gateway/methods_tools.py:1313`) — list/add/remove/pause/resume over the chat WebSocket. Owned by `02-chat-streaming.md`. Android does not need it; the HTTP routes are a superset.
- **JSON-RPC event `cron.changed`** (`tui_gateway/contracts/events.py:880`) — pushed on `/api/ws` when `cron/jobs.json` changes. Useful as a "refetch the list" signal (owned by 02).
- **Cron run sessions in the session list** — `GET /api/profiles/sessions?...&source=cron` (owned by 03).

---

# Part 2 — Kanban (bundled dashboard plugin)

Source: `plugins/kanban/dashboard/plugin_api.py`. Manifest: `plugins/kanban/dashboard/manifest.json` (`"name": "kanban"`, `"api": "plugin_api.py"`).

## How plugin routes are mounted

- At import time `hermes_cli/web_server.py:878` calls `_mount_plugin_api_routes()` (`hermes_cli/web_server_dashboard.py:1235`). For each discovered dashboard plugin whose manifest declares an `api` file, the file is imported and its module-level `router` is included with **prefix `/api/plugins/<manifest name>`** (`web_server_dashboard.py:1411`). So the plugin's `@router.get("/board")` is served at `GET /api/plugins/kanban/board`.
- Trust gates (`web_server_dashboard.py:1001` `_plugin_api_mount_skip_reason`): **bundled** plugins (Kanban, Achievements) mount by default unless listed in `plugins.disabled`; **user** plugins (`~/.hermes/plugins/`) mount only when listed in `plugins.enabled`; **project** plugins never get their Python imported.
- Every plugin request is re-checked at request time (`web_server.py:419` `_plugin_api_runtime_gate`): a plugin disabled for the request's profile answers `404 {"detail": "Plugin not found"}`. An unauthenticated request gets the standard `401` first.
- A plugin enabled after startup is mounted on its first request by the fallback route `/api/plugins/{name}/{path:path}` (`web_server_dashboard.py:1351`). A plugin name the server does not know, or a user plugin that is not enabled, is refused earlier by the runtime gate with `404 {"detail": "Plugin not found"}`; an enabled plugin without the requested sub-path gets `404 {"detail": "Not Found"}`.
- With `plugins.isolation: host`, user plugins are not mounted in-process: one catch-all `/api/plugins/<name>/{path:path}` forwards to a per-profile plugin host (`web_server_dashboard.py:1177`, route added at `:1200`); WebSockets are not available in that mode. This does not apply to bundled plugins.
- All plugin routes get the dependency `_plugin_route_secret_scope` (`web_server_dashboard.py:1155`), which accepts `?profile=` and binds that profile's config/secrets.
- Static plugin UI assets are served separately by `GET /dashboard-plugins/{plugin_name}/{file_path}` (Part 3).

## Shared behaviour

- **Auth:** standard for HTTP (the paths are under `/api/`). The WebSocket runs its own check (see `/events`).
- **`?board=<slug>`** on most routes selects the board; omitted = the server's current board. Malformed slug → `400`; unknown or archived board → `404 {"detail": "board '<slug>' does not exist"}` / `"... is archived"`. The board data is shared by all profiles (one store under the root Hermes home), so a `profile` is not needed here.
- **Statuses / columns:** `triage`, `todo`, `scheduled`, `ready`, `running`, `blocked`, `review`, `done`, plus `archived` (a filter, not a column).
- **Task object** (`plugin_api.py:179` `_task_dict` over `hermes_cli/kanban_db.py:595` `Task`): `id` (string), `title` (string), `body` (string \| null), `assignee` (profile name \| null), `status` (string), `priority` (int), `created_by` (string \| null), `created_at`, `started_at`, `completed_at` (int epoch \| null), `workspace_kind` (`"scratch"` \| `"worktree"` \| `"dir"`), `workspace_path` (string \| null), `claim_lock` (string \| null), `claim_expires` (int \| null), `tenant` (string \| null), `branch_name`, `project_id`, `result`, `idempotency_key` (string \| null), `consecutive_failures` (int), `worker_pid` (int \| null), `last_failure_error` (string \| null), `max_runtime_seconds`, `last_heartbeat_at`, `current_run_id` (int \| null), `workflow_template_id`, `current_step_key` (string \| null), `skills` (string[] \| null), `model_override`, `provider_override`, `reasoning_effort` (string \| null), `max_retries` (int \| null), `goal_mode` (bool), `goal_max_turns` (int \| null), `session_id` (string \| null), `block_kind` (string \| null), `block_recurrences` (int), `completion_contract` (string \| null); plus derived `age` (`{created_age_seconds, started_age_seconds, time_to_complete_seconds}`, each int \| null), `latest_summary` (string \| null), `current_run_started_at` (int \| null); and, only when the task has active diagnostics, `diagnostics` (Diagnostic[]) and `warnings` (`{count, kinds: {kind: n}, latest_at, highest_severity}`).
- **Run object** (`kanban_db.py:681`): `{id: int, task_id, profile, step_key, status, claim_lock, claim_expires, worker_pid, max_runtime_seconds, last_heartbeat_at, started_at: int, ended_at: int | null, outcome, summary, metadata: object | null, error}`.
- **Comment:** `{id: int, task_id, author, body, created_at: int}`. **Event:** `{id: int, task_id, kind, payload: object | null, created_at: int, run_id: int | null}`. **Attachment:** `{id: int, task_id, filename, content_type, size: int, uploaded_by, stored_path, created_at: int}`.
- **Diagnostic** (`hermes_cli/kanban_diagnostics.py:49`): `{kind, severity: "warning" | "error" | "critical", title, detail, actions: [{kind, label, payload: object, suggested: bool}], first_seen_at, last_seen_at, count, run_id: int | null, data: object}`.

## Boards and the board view

### GET /api/plugins/kanban/boards
- Source: plugins/kanban/dashboard/plugin_api.py:1409 (`list_boards`)
- Auth: standard
- Request: query `include_archived` (bool, default false).
- Response: `200 {"boards": [board, ...], "current": "<slug>"}`; board = `{slug, name, description, icon, color, default_workdir: string | null, project_id: string | null, created_at, archived: bool, db_path, is_current: bool, counts: {status: n}, total: int (non-archived tasks), default_workspace_kind: "scratch" | "worktree" | "dir", project_name: string | null}`. The `default` board is always first.
- Android priority: P1 — board switcher.

### GET /api/plugins/kanban/board
- Source: plugins/kanban/dashboard/plugin_api.py:357 (`get_board_endpoint` → `:288` `get_board`)
- Auth: standard
- Request: query `board` (slug), `tenant` (string), `include_archived` (bool, default false), `workflow_template_id` (string), `current_step_key` (string). All optional.
- Response: `200 {"columns": [{"name": "<status>", "tasks": [task, ...]}, ...], "tenants": string[], "assignees": string[], "latest_event_id": int, "now": int}`. Columns come in workflow order (plus `archived` when requested). Each task is the task object plus `link_counts` (`{parents, children}`), `comment_count` (int), `progress` (`{done, total}` \| null); `latest_summary` is cut to 200 chars here. `latest_event_id` is the cursor to pass as `since` to the event stream.
- Android priority: P1 — the board itself.

### POST /api/plugins/kanban/boards
- Source: plugins/kanban/dashboard/plugin_api.py:1438 (`create_board_endpoint`)
- Auth: standard
- Request: JSON `{"slug": string (required), "name", "description", "icon", "color", "default_workdir" (absolute existing dir on the host), "project_id" (id or slug): string | null, "switch": bool = false}`.
- Response: `200 {"board": <board metadata + default_workspace_kind + project_name>, "current": "<slug>"}`. Idempotent on slug. `400` invalid slug/workdir/project.
- Android priority: P2

### PATCH /api/plugins/kanban/boards/{slug}
- Source: plugins/kanban/dashboard/plugin_api.py:1455 (`rename_board`)
- Auth: standard
- Request: JSON, all optional: `name`, `description`, `icon`, `color`, `default_workdir` (`""` clears), `project_id` (`""` clears). The slug is immutable.
- Response: `200 {"board": {...}}`. `404` unknown board; `400` invalid values.
- Android priority: P2

### DELETE /api/plugins/kanban/boards/{slug}
- Source: plugins/kanban/dashboard/plugin_api.py:1478 (`delete_board`)
- Auth: standard
- Request: query `delete` (bool, default false = archive; true = hard delete).
- Response: `200 {"result": {"slug", "action", "new_path"}, "current": "<slug>"}`. `400` for `default` or an unknown board.
- Android priority: P2

### POST /api/plugins/kanban/boards/{slug}/switch
- Source: plugins/kanban/dashboard/plugin_api.py:1532 (`switch_board`)
- Auth: standard
- Request: none. Persists the server-wide "current board" (affects the CLI too).
- Response: `200 {"current": "<slug>"}`. `404` unknown board.
- Android priority: skip — pass `?board=` instead of changing global state.

### POST /api/plugins/kanban/boards/{slug}/export
- Source: plugins/kanban/dashboard/plugin_api.py:1500 (`export_board_endpoint`)
- Auth: standard
- Request: JSON `{"output": string = "" (host path; empty = staging dir), "attachments": bool = true, "logs": bool = false}`.
- Response: `200 {"board", "archive": "<host path>", "size": int, "counts": {...}}`. Writes a file on the host; no bytes are returned. `404`/`400`/`500`.
- Android priority: skip — host-filesystem operation.

### POST /api/plugins/kanban/boards/import
- Source: plugins/kanban/dashboard/plugin_api.py:1518 (`import_board_endpoint`)
- Auth: standard
- Request: JSON `{"archive": "<host path to .tar.gz>" (required), "slug": string | null, "switch": bool = false}`.
- Response: `200 {"board", "requested_board", "renamed": bool, "name", "path", "db_path", "source": {...}, ..., "current"}` (remaining keys `UNVERIFIED`: the tail of `hermes_cli/kanban_transfer.py:354` was not read).
- Android priority: skip — host-filesystem operation.

### GET /api/plugins/kanban/workflow
- Source: plugins/kanban/dashboard/plugin_api.py:1623 (`get_workflow`); shape `hermes_cli/kanban_workflow.py:81`
- Auth: standard
- Request: none.
- Response: `200 {"columns": [{"key", "label", "icon", "drag_target": bool}, ...], "manual": {"<from status>": ["<allowed to status>", ...]}, "archived": "archived"}`. `manual` is the allow-list of user moves; `drag_target: false` columns (`scheduled`, `running`, `review`) cannot be dropped into.
- Android priority: P2 — drive the "move to" menu from the server instead of hardcoding.

### GET /api/plugins/kanban/config
- Source: plugins/kanban/dashboard/plugin_api.py:1147 (`get_config`)
- Auth: standard
- Request: none.
- Response: `200 {"default_tenant": string, "lane_by_profile": bool, "include_archived_by_default": bool, "render_markdown": bool}`.
- Android priority: P2

### GET /api/plugins/kanban/stats
- Source: plugins/kanban/dashboard/plugin_api.py:1238 (`get_stats`); `hermes_cli/kanban_db.py:3922`
- Auth: standard
- Request: query `board`.
- Response: `200 {"by_status": {status: n}, "by_assignee": {assignee: {status: n}}, "oldest_ready_age_seconds": int | null, "now": int}`.
- Android priority: P2 — cheap badge counts.

### GET /api/plugins/kanban/assignees
- Source: plugins/kanban/dashboard/plugin_api.py:1245 (`get_assignees`)
- Auth: standard
- Request: query `board`.
- Response: `200 {"assignees": [{"name": string, "on_disk": bool, "counts": {status: n}}, ...]}`.
- Android priority: P2 — assignee picker.

### GET /api/plugins/kanban/projects
- Source: plugins/kanban/dashboard/plugin_api.py:1396 (`list_kanban_projects`)
- Auth: standard
- Request: none.
- Response: `200 {"projects": [{"id", "slug", "name", "primary_path", "icon", "color"}, ...]}` (strings; empty string when unset). `500` when the projects store is unavailable.
- Android priority: P2 — only for board creation.

## Tasks

### GET /api/plugins/kanban/tasks/{task_id}
- Source: plugins/kanban/dashboard/plugin_api.py:377 (`get_task`)
- Auth: standard
- Request: query `board`; optional `run_state_type` (`"status"` \| `"outcome"`) with `run_state_name` (must be sent together, else `400`).
- Response: `200 {"task": task (full `latest_summary`), "comments": Comment[], "events": Event[], "attachments": Attachment[], "links": {"parents": string[], "children": string[]}, "link_tasks": [{"id", "title", "status"}], "child_results": [{"id", "title", "status", "latest_summary", "result"}], "runs": Run[]}`. `404 {"detail": "task <id> not found"}`.
- Android priority: P1 — task detail.

### POST /api/plugins/kanban/tasks
- Source: plugins/kanban/dashboard/plugin_api.py:433 (`create_task`); body `CreateTaskBody` at `:412`
- Auth: standard
- Request: query `board`. JSON: `title` (string, required), `body`, `assignee`, `tenant` (string \| null), `priority` (int, default 0), `workspace_kind`, `workspace_path` (string \| null), `parents` (string[], default `[]`), `triage` (bool, default false), `idempotency_key` (string \| null), `max_runtime_seconds` (int \| null), `skills` (string[] \| null), `goal_mode` (bool, default false), `goal_max_turns` (int \| null), `model_override`, `provider_override`, `reasoning_effort` (string \| null), `project_id` (string \| null).
- Response: `200 {"task": task | null, "warning"?: string}` — `warning` is present when the task is ready and assigned but no dispatcher is running. `400` on validation refusals.
- Android priority: P1 — create a task.

### PATCH /api/plugins/kanban/tasks/{task_id}
- Source: plugins/kanban/dashboard/plugin_api.py:690 (`update_task`); body `UpdateTaskBody` at `:531`
- Auth: standard
- Request: query `board`. JSON, all optional; `null`/absent = unchanged: `status`, `assignee` (`""` = unassign), `priority` (int), `title`, `body`, `result`, `block_reason`, `summary`, `metadata` (object), `model_override`, `provider_override`, `clear_model_override` (bool), `reasoning_effort`, `clear_reasoning_effort` (bool).
  - `status` values: `done`, `blocked`, `scheduled`, `review`, `ready`, `todo`, `triage`, `archived`. `running` is refused (`400`). `summary`/`result`/`metadata` are used when moving to `done`/`review`; `block_reason` with `blocked`/`scheduled`.
- Response: `200 {"task": task | null}`. Errors: `400` unknown/forbidden status, empty title, bad override; `404` task not found; `409 {"detail": "..."}` when the transition is refused — the text names the blocking parent task(s) and is meant to be shown to the user.
- Android priority: P1 — move/edit a task.

### DELETE /api/plugins/kanban/tasks/{task_id}
- Source: plugins/kanban/dashboard/plugin_api.py:717 (`delete_task`)
- Auth: standard
- Request: query `board`.
- Response: `200 {"deleted": true, "task_id": string}`. `404`.
- Android priority: P1

### POST /api/plugins/kanban/tasks/bulk
- Source: plugins/kanban/dashboard/plugin_api.py:856 (`bulk_update`); body `BulkTaskBody` at `:552`
- Auth: standard
- Request: query `board`. JSON: `ids` (string[], required, non-empty), plus optional `status`, `assignee`, `priority`, `archive` (bool), `result`, `summary`, `metadata`, `reclaim_first` (bool), and the same four override fields as PATCH.
- Response: `200 {"results": [{"id", "ok": bool, "error"?: string}, ...]}` — per-task outcome; one failure does not abort the rest. `400` when `ids` is empty.
- Android priority: P2 — multi-select.

### POST /api/plugins/kanban/tasks/{task_id}/comments
- Source: plugins/kanban/dashboard/plugin_api.py:800 (`add_comment`)
- Auth: standard
- Request: query `board`. JSON `{"body": string (required, non-blank), "author": string = "dashboard"}`.
- Response: `200 {"ok": true}` (the comment itself is not returned; refetch the task). `400` blank body; `404` task.
- Android priority: P1

### GET /api/plugins/kanban/tasks/{task_id}/log
- Source: plugins/kanban/dashboard/plugin_api.py:1253 (`get_task_log`)
- Auth: standard
- Request: query `board`, `tail` (int, 1–2,000,000 bytes, optional).
- Response: `200 {"task_id", "path": "<host path>", "exists": bool, "size_bytes": int, "content": string, "truncated": bool}`. `404` task.
- Android priority: P2 — worker log viewer.

### POST /api/plugins/kanban/tasks/{task_id}/reclaim
- Source: plugins/kanban/dashboard/plugin_api.py:1006 (`reclaim_task_endpoint`)
- Auth: standard
- Request: query `board`. JSON `{"reason": string | null}` (a body is required; send `{}`).
- Response: `200 {"ok": true, "task_id"}`. `409` when not running / unknown id.
- Android priority: P2 — stop a stuck worker.

### POST /api/plugins/kanban/tasks/{task_id}/reassign
- Source: plugins/kanban/dashboard/plugin_api.py:1037 (`reassign_task_endpoint`)
- Auth: standard
- Request: query `board`. JSON `{"profile": string | null (empty = unassign), "reclaim_first": bool = false, "reason": string | null}`.
- Response: `200 {"ok": true, "task_id", "assignee": string | null}`. `409` unknown id or still running without `reclaim_first`.
- Android priority: P2

### POST /api/plugins/kanban/tasks/{task_id}/specify
- Source: plugins/kanban/dashboard/plugin_api.py:1023 (`specify_task_endpoint`)
- Auth: standard
- Request: query `board`. JSON `{"author": string | null}`. Runs an auxiliary LLM call; slow (use a long timeout).
- Response: always `200 {"ok": bool, "task_id", "reason": string | null, "new_title": string | null}` — a failure is `ok: false` with a reason, not an HTTP error.
- Android priority: P2

### POST /api/plugins/kanban/tasks/{task_id}/decompose
- Source: plugins/kanban/dashboard/plugin_api.py:1600 (`decompose_task_endpoint`)
- Auth: standard
- Request: query `board`. JSON `{"author": string | null}`. LLM call; slow.
- Response: always `200 {"ok": bool, "task_id", "reason", "fanout": bool, "child_ids": string[], "new_title"}`.
- Android priority: P2

### POST /api/plugins/kanban/estimate
- Source: plugins/kanban/dashboard/plugin_api.py:1069 (`estimate_text_endpoint`)
- Auth: standard
- Request: JSON `{"title": string = "", "body": string | null}`. LLM call.
- Response: always `200`: `{"ok": true, "est_tokens": int, "complexity": "S" | "M" | "L" | null, "rationale": string | null, "model": string | null}` or `{"ok": false, "reason": string}`.
- Android priority: skip

### POST /api/plugins/kanban/tasks/{task_id}/estimate
- Source: plugins/kanban/dashboard/plugin_api.py:1075 (`estimate_task_endpoint`)
- Auth: standard
- Request: query `board`; no body.
- Response: as `/estimate`. `404` task.
- Android priority: skip

### POST /api/plugins/kanban/links
- Source: plugins/kanban/dashboard/plugin_api.py:815 (`add_link`)
- Auth: standard
- Request: query `board`. JSON `{"parent_id": string, "child_id": string}`.
- Response: `200 {"ok": true, "gated": bool}` — `gated: true` means the link moved a `ready` child back to `todo` because the new parent is not finished (`hermes_cli/kanban_db.py:1534`). `400` on a refused link (cycle, unknown id).
- Android priority: P2

### DELETE /api/plugins/kanban/links
- Source: plugins/kanban/dashboard/plugin_api.py:822 (`delete_link`)
- Auth: standard
- Request: query `parent_id` (required), `child_id` (required), `board`.
- Response: `200 {"ok": bool}`.
- Android priority: P2

### GET /api/plugins/kanban/tasks/{task_id}/attachments
- Source: plugins/kanban/dashboard/plugin_api.py:462 (`list_task_attachments`)
- Auth: standard
- Request: query `board`.
- Response: `200 {"attachments": Attachment[]}`. `404` task.
- Android priority: P2

### POST /api/plugins/kanban/tasks/{task_id}/attachments
- Source: plugins/kanban/dashboard/plugin_api.py:469 (`upload_task_attachment`)
- Auth: standard
- Request: query `board`. `multipart/form-data` with `file` (required) and optional form field `uploaded_by`.
- Response: `200 {"attachment": Attachment | null}`. `400` bad filename; `404` task; `413` over the 25 MB cap (`KANBAN_ATTACHMENT_MAX_BYTES`, `hermes_cli/kanban_db.py:136`); `500` store failure.
- Android priority: P2

### GET /api/plugins/kanban/attachments/{attachment_id}
- Source: plugins/kanban/dashboard/plugin_api.py:503 (`download_attachment`)
- Auth: standard
- Request: path `attachment_id` (int); query `board`.
- Response: `200` the file bytes (`Content-Type` from the record or `application/octet-stream`, `Content-Disposition` with the filename). `404` when missing.
- Android priority: P2 — open a task attachment.

### DELETE /api/plugins/kanban/attachments/{attachment_id}
- Source: plugins/kanban/dashboard/plugin_api.py:521 (`remove_attachment`)
- Auth: standard
- Request: none.
- Response: `200 {"ok": true, "id": int}`. `404`.
- Android priority: P2

### GET /api/plugins/kanban/home-channels
- Source: plugins/kanban/dashboard/plugin_api.py:1194 (`get_home_channels`)
- Auth: standard
- Request: query `task_id` (optional), `board`.
- Response: `200 {"home_channels": [{"platform", "chat_id", "thread_id", "name", "subscribed": bool}, ...]}`.
- Android priority: P2 — "notify me on Telegram/..." toggle per task.

### POST /api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}
- Source: plugins/kanban/dashboard/plugin_api.py:1209 (`subscribe_home`)
- Auth: standard
- Request: query `board`; no body.
- Response: `200 {"ok": true, "task_id", "home_channel": {platform, chat_id, thread_id, name}}`. `404` no home channel for the platform, or unknown task.
- Android priority: P2

### DELETE /api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}
- Source: plugins/kanban/dashboard/plugin_api.py:1226 (`unsubscribe_home`)
- Auth: standard
- Request: none.
- Response: `200 {"ok": true, "task_id", "home_channel": {...}}`. `404` no home channel.
- Android priority: P2

## Runs, workers, dispatch

### GET /api/plugins/kanban/runs/{run_id}
- Source: plugins/kanban/dashboard/plugin_api.py:934 (`get_run_endpoint`)
- Auth: standard
- Request: path `run_id` (int); query `board`.
- Response: `200 {"run": Run}`. `404 {"detail": "run <id> not found"}`.
- Android priority: P2

### GET /api/plugins/kanban/runs/{run_id}/inspect
- Source: plugins/kanban/dashboard/plugin_api.py:941 (`inspect_run_endpoint`)
- Auth: standard
- Request: none.
- Response: `200` — alive: `{"run_id", "alive": true, "pid", "cpu_percent", "memory_rss_bytes", "memory_vms_bytes", "num_threads", "num_fds", "status", "create_time", "cmdline": string[]}`; not alive: `{"run_id", "alive": false, "pid"?, "reason": string}`; access denied: `{"run_id", "alive": true, "pid", "error": "access denied"}`. `404` run.
- Android priority: skip — host process stats.

### POST /api/plugins/kanban/runs/{run_id}/terminate
- Source: plugins/kanban/dashboard/plugin_api.py:983 (`terminate_run_endpoint`)
- Auth: standard
- Request: JSON `{"reason": string | null}`; query `board`.
- Response: `200 {"ok": true, "run_id", "task_id"}`. `404` run; `409` already ended / not reclaimable.
- Android priority: skip — same effect as reclaim.

### GET /api/plugins/kanban/workers/active
- Source: plugins/kanban/dashboard/plugin_api.py:918 (`list_active_workers`)
- Auth: standard
- Request: query `board`.
- Response: `200 {"workers": [{"run_id", "task_id", "task_title", "task_status", "task_assignee", "profile", "worker_pid", "started_at", "claim_lock", "claim_expires", "last_heartbeat_at", "max_runtime_seconds"}, ...], "count": int, "checked_at": int}`.
- Android priority: P2 — "what is running now".

### GET /api/plugins/kanban/diagnostics
- Source: plugins/kanban/dashboard/plugin_api.py:880 (`list_diagnostics`)
- Auth: standard
- Request: query `board`, `severity` (`warning` \| `error` \| `critical`, minimum level).
- Response: `200 {"diagnostics": [{"task_id", "task_title", "task_status", "task_assignee", "diagnostics": Diagnostic[]}, ...], "count": int}`.
- Android priority: P2

### POST /api/plugins/kanban/dispatch
- Source: plugins/kanban/dashboard/plugin_api.py:1267 (`dispatch`)
- Auth: standard
- Request: query `dry_run` (bool, default false), `max` (int, default 8), `board`. No body.
- Response: `200` the `DispatchResult` dataclass as JSON (`hermes_cli/kanban_db_dispatch.py:91`): `{"reclaimed": int, "promoted": int, "reconciled_orphans": string[], "reaped_terminal_workers": string[], "spawned": [[task_id, assignee, workspace_path], ...], "skipped_unassigned": string[], "auto_assigned_default": string[], "skipped_nonspawnable": string[], "skipped_per_profile_capped": [[task_id, assignee, n], ...], "crashed": string[], "auto_blocked": string[], "timed_out": string[], "stale": string[], "respawn_guarded": [[...], ...], "rate_limited": string[], "skipped_locked": bool, "memory_pressure": string | null}` (tuples serialise as arrays).
- Android priority: P1 — send after create/move, ignore the body.

## Orchestration and profiles

### GET /api/plugins/kanban/orchestration
- Source: plugins/kanban/dashboard/plugin_api.py:1631 (`get_orchestration_settings`)
- Auth: standard
- Request: none.
- Response: `200 {"orchestrator_profile": string, "default_assignee": string, "auto_decompose": bool, "auto_promote_children": bool, "resolved_orchestrator_profile": string, "resolved_default_assignee": string, "active_profile": string}` (the first two are `""` when unset).
- Android priority: P2

### PUT /api/plugins/kanban/orchestration
- Source: plugins/kanban/dashboard/plugin_api.py:1673 (`set_orchestration_settings`)
- Auth: standard
- Request: JSON, all optional: `orchestrator_profile`, `default_assignee` (string; `""` clears), `auto_decompose`, `auto_promote_children` (bool). Writes `config.yaml`.
- Response: `200` the same shape as GET. `400` unknown profile; `500` config load/save failure.
- Android priority: P2

### GET /api/plugins/kanban/profiles
- Source: plugins/kanban/dashboard/plugin_api.py:1551 (`list_profile_roster`)
- Auth: standard
- Request: none.
- Response: `200 {"profiles": [{"name", "is_default": bool, "model", "provider", "description", "description_auto": bool, "skill_count": int}, ...]}`.
- Android priority: P1 — assignee picker with descriptions (or use `/assignees`).

### PATCH /api/plugins/kanban/profiles/{profile_name}
- Source: plugins/kanban/dashboard/plugin_api.py:1565 (`update_profile_description`)
- Auth: standard
- Request: JSON `{"description": string | null}` (empty clears).
- Response: `200 {"ok": true, "profile": string, "description": string}`. `404` unknown profile.
- Android priority: P2

### POST /api/plugins/kanban/profiles/{profile_name}/describe-auto
- Source: plugins/kanban/dashboard/plugin_api.py:1584 (`auto_describe_profile`)
- Auth: standard
- Request: JSON `{"overwrite": bool = false}`. LLM call.
- Response: always `200 {"ok": bool, "profile", "reason", "description"}`.
- Android priority: skip

### GET /api/plugins/kanban/model-options
- Source: plugins/kanban/dashboard/plugin_api.py:1278 (`model_options`)
- Auth: standard
- Request: none.
- Response: `200 {"providers": [{"slug", "label", "models": [...]}, ...]}`; `{"providers": []}` on any failure. Element shape of `models` is `UNVERIFIED` here (it is whatever `hermes_cli/inventory.build_models_payload` emits — see `GET /api/model/options` in 04).
- Android priority: P2 — per-task model override picker.

## Live updates

### WebSocket /api/plugins/kanban/events
- Source: plugins/kanban/dashboard/plugin_api.py:1800 (`stream_events`)
- Auth: checked in the handler (`:50` `_ws_upgrade_authorized`) with the same gates as the core sockets: a credential in the query string (`?token=<session token>` on a loopback bind, or `?ticket=<single-use ticket>` from `POST /api/auth/ws-ticket` on a gated bind — see 01) plus the Host/Origin check. The outer `PluginApiWebSocketGate` (`hermes_cli/web_server_dashboard.py:1086`) refuses a disabled plugin. Refusal = close before accept (`1008` or `4403`), which a client sees as a failed handshake.
- Request: query `board` (slug; an archived/unknown board closes with `1008`), `since` (int event id; omit to start at the current tail; `0` replays all history).
- Response: server → client JSON text frames `{"events": [{"id", "task_id", "run_id", "kind", "payload", "created_at"}, ...], "cursor": int}`, at most 200 events per frame, polled every 300 ms; nothing is sent while idle (no keepalive). Client → server messages are ignored. The board is fixed for the life of the socket; open a new one to switch boards.
- Android priority: P2 — polling `GET /board` is enough for a first version; add the stream for live boards.

---

# Part 3 — Gateway, ops and everything else

Documented more briefly: purpose, request, response, priority. Families whose routes share auth, caller and priority are grouped under one heading with a table; everything else uses the standard per-endpoint format.

## Background actions (the pattern most ops routes use)

Long-running commands are not run inside the request. The route spawns a detached `hermes [-p <profile>] <subcommand>` child, returns `{"ok": true, "pid": int, "name": "<action name>"}` immediately (`hermes_cli/web_routers/_common.py:135` `spawn_profile_action`; spawn failure → `500`), and the client polls `GET /api/actions/{name}/status` for the log tail and exit code. Action names (`hermes_cli/web_server_gateway.py:298`, `hermes_cli/web_server.py:764`): `gateway-restart`, `gateway-start`, `gateway-stop`, `gateway-migrate`, `hermes-update`, `doctor`, `security-audit`, `backup`, `import`, `checkpoints-prune`, `skills-install`, `skills-uninstall`, `skills-update`, `curator-run`, `prompt-size`, `dump`, `config-migrate`, `tools-post-setup`, `computer-use-grant`.

### GET /api/actions/{name}/status
- Source: hermes_cli/web_routers/actions.py:419 (`get_action_status`)
- Auth: standard
- Request: path `name` (one of the action names above); query `lines` (int, default 200, clamped 1–2000).
- Response: `200 {"name": string, "running": bool, "exit_code": int | null, "pid": int | null, "lines": string[]}`. Extra keys: for `import`, `undo_archive` (string \| null), optional `messaging_off` (string[]), `gateway_down` (string); for `hermes-update`, optional `action_id` (string) and `receipt` (summary object). `404 {"detail": "Unknown action: <name>"}`. State is per server process: after a dashboard restart `running` is false and `exit_code` may be null.
- Android priority: P2 — needed by any "restart gateway" or "update Hermes" button.

## Gateway lifecycle

### POST /api/gateway/restart
- Source: hermes_cli/web_routers/actions.py:160 (`restart_gateway`); spawner hermes_cli/web_server.py:703 (`_spawn_gateway_restart`)
- Auth: standard
- Request: query `profile` (optional). No body. Runs `hermes gateway restart --interrupt` (interrupts live sessions).
- Response: `200 {"ok": true, "pid": int, "name": "gateway-restart"}`. A restart already in flight, or one started in the last 10 s for the same profile, is reused (same shape). Any spawn failure, including "gateway restart already in progress for another profile", is `500 {"detail": "Failed to restart gateway..."}`.
- Android priority: P2 — recover a stuck gateway from the phone.
- Following it (0.23.6 and 1.0.0, read in both images): the end of the `gateway-restart` job does not mean a new gateway runs.
  - Under s6 (the Docker image) the job only sends SIGTERM and ends at once. The old gateway keeps its PID file, so `/api/status` says `gateway_running: true` (and `gateway_state` `draining`, then `running`) until its teardown ends: up to `cron_drain_timeout`, 30 s, with work in flight.
  - On a host with no service manager the job itself runs the new gateway (no `--detach`), so `running` stays true for as long as that gateway lives, and later restarts are coalesced onto it.
  - `memory.boot_id` in `/api/status` tells the lives apart: the lifecycle sentinel's `started_at`, written by each new gateway just after its PID claim, dropped (null) when it exits cleanly. Android reports the gateway back only when it runs with a `boot_id` other than the one before the request (or, with none, after a read found it stopped), and gives up waiting 120 s after the request.

### POST /api/gateway/start
- Source: hermes_cli/web_routers/ops.py:310 (`start_gateway`)
- Auth: standard
- Request: query `profile` (optional).
- Response: `200 {"ok": true, "pid": int, "name": "gateway-start"}`; `409 {"detail": "<why it was refused>"}`.
- Android priority: P2

### POST /api/gateway/stop
- Source: hermes_cli/web_routers/ops.py:323 (`stop_gateway`)
- Auth: standard
- Request: query `profile` (optional), `interrupt` (bool, default false — false refuses while sessions are live).
- Response: `200 {"ok": true, "pid": int, "name": "gateway-stop"}`; `409` refusal.
- Android priority: P2

### POST /api/gateway/drain
- Source: hermes_cli/web_routers/actions.py:193 (`gateway_drain`)
- Auth: standard, or a bearer secret when the optional `dashboard_auth/drain` plugin registers the path as a token route.
- Request: JSON `{"action": "drain" | "cancel"}` (default `drain`).
- Response: `200 {"ok": true, "action": "drain", "requested_at", "draining": bool, "suppress_notification"}` or `{"ok": true, "action": "cancel", "was_draining": bool}`; `400` unknown action.
- Android priority: skip — hosting-platform control channel.

### Gateway migration (6 routes)
- Source: hermes_cli/web_routers/actions.py:169, :177 and hermes_cli/web_routers/backend_migration.py:572–670 (router included into `actions.router` at actions.py:190)
- Auth: standard; the four `backends/*` routes also run `_require_token` (backend_migration.py:56).
- Routes:

  | Method | Path | Purpose / response |
  |---|---|---|
  | GET | `/api/gateway/migrate/plan` | Preflight for folding per-profile gateways into one multiplexing gateway; returns the CLI's plan JSON (`plan.to_dict()`, shape `UNVERIFIED` — not traced). |
  | POST | `/api/gateway/migrate` | Spawns `hermes gateway migrate --multiplex --yes`; `{"ok", "pid", "name": "gateway-migrate"}`. |
  | GET | `/api/gateway/migrate/backends/plan` | Query `address`, `keep_webapp_address`, `force_interrupt`, `profile`. Returns `{"applied": false, "dry_run": true, "exit_code", "plan", "report", "run", "profile", "commands"}`. |
  | POST | `/api/gateway/migrate/backends/apply` | Starts the move; `409 {reason codes: already_running, nothing_to_do, plan_changed, unsupported, blocked}`, `500 spawn_failed`. |
  | POST | `/api/gateway/migrate/backends/restore` | Undo a finished move; `409 already_running / nothing_to_restore`. |
  | GET | `/api/gateway/migrate/backends/status` | Status of the last run (`alive`, `reason`, log tail, `served_by`). |

- Request/response detail beyond the table is `UNVERIFIED` (helper views `_plan_view`, `_report_view`, `_refuse`, `_launched` in backend_migration.py were not traced; Android does not need them).
- Android priority: skip — one-time host maintenance, done from the desktop.

## Hermes update

### GET /api/hermes/update/check
- Source: hermes_cli/web_routers/actions.py:295 (`check_hermes_update`)
- Auth: standard
- Request: query `force` (bool, default false — bypass the 24 h cache), `profile` (optional).
- Response: `200 {"install_method": "git" | "apt" | "docker" | "nix" | "nixos" | "desktop-app" | "managed-runtime" | "unknown", "current_version": string, "behind": int | null (0 = up to date, -1 = unknown count, null = check failed), "update_available": bool, "can_apply": bool (git only), "update_command": string, "message": string | null}`; when behind, also `channel`, `branch`, `source_version`, `commits: [{sha (7 chars), summary, author, at (epoch seconds)}]` (max 20), optionally `rollback_to`; when held, `held` and `source_version`.
- Android priority: P2 — "update available" hint.

### POST /api/hermes/update
- Source: hermes_cli/web_routers/actions.py:247 (`update_hermes`)
- Auth: standard
- Request: none.
- Response: always `200`. Started: `{"ok": true, "pid": int, "name": "hermes-update", "action_id": string}` (or `"already_running": true`). Refused: `{"ok": false, "pid": null, "name": "hermes-update", "error": "<code>", "message": string, "update_command": string}`. The update restarts the dashboard, so the connection drops mid-way; poll `GET /api/actions/hermes-update/status` and then the receipt.
- Android priority: P2

### GET /api/hermes/update/receipt
- Source: hermes_cli/web_routers/actions.py:527 (`get_update_receipt`)
- Auth: standard
- Request: none.
- Response: `200 {"receipt": {...}, "summary": {...}}` (receipt fields `UNVERIFIED` — written by `hermes_cli/update_contract`, not traced); `404` when no update has run.
- Android priority: P2 — only with the update button.

## Usage analytics and raw config (`analytics.py`)

### GET /api/analytics/usage
- Source: hermes_cli/web_routers/analytics.py:115 (`get_usage_analytics` → `:80`)
- Auth: standard
- Request: query `days` (int 1–365, default 30; out of range → `422`), `profile` (optional).
- Response: `200 {"daily": [{"day": "YYYY-MM-DD", "input_tokens", "output_tokens", "cache_read_tokens", "reasoning_tokens", "estimated_cost", "actual_cost", "sessions", "api_calls"}], "by_model": [{"model", "input_tokens", "output_tokens", "estimated_cost", "sessions", "api_calls", ...}], "by_task": [...], "totals": {...}, "period_days": int, "skills": ..., "tools": ...}`. Shapes of `by_task`, `totals`, `skills`, `tools` are `UNVERIFIED` (built in `agent/insights.py` and `persistence/`, not traced).
- Android priority: P2 — usage screen.

### GET /api/analytics/models
- Source: hermes_cli/web_routers/analytics.py:332 (`get_models_analytics` → `:270`)
- Auth: standard
- Request: as above.
- Response: `200 {"models": [{"model", "provider", <token/cost/session counters>, "capabilities": {"supports_tools", "supports_vision", "supports_reasoning", "context_window", "max_output_tokens", "model_family"} | {}}], "totals": {..., "distinct_models": int}, "period_days": int}`. The counter key list (`_MODEL_CARD_KEYS`) is `UNVERIFIED` (constant not read).
- Android priority: P2

### GET /api/config/raw
- Source: hermes_cli/web_routers/analytics.py:33 (`get_config_raw`)
- Auth: standard
- Request: query `profile`.
- Response: `200 {"yaml": string, "path": string}`; `409` when the config backend has no file.
- Android priority: skip — raw YAML editor. Structured config (`GET/PUT /api/config`) is in 04.

### PUT /api/config/raw
- Source: hermes_cli/web_routers/analytics.py:56 (`update_config_raw`)
- Auth: standard
- Request: JSON `{"yaml_text": string, "profile": string | null}`. Replaces the whole file.
- Response: `200 {"ok": true}`; `400` invalid YAML / not a mapping; `500`.
- Android priority: skip

## Delegation routing (`delegation.py`)

### GET /api/delegation/routing
- Source: hermes_cli/web_routers/delegation.py:92 (`get_delegation_routing`)
- Auth: standard
- Request: query `profile`.
- Response: `200 {"configured": string, "blocked_reason": string | null, "backends": [{"name", "description", "builtin": bool, "route_keys"?, ...}], "model_map": {"options": [{"name", ..., "api_key": "<redacted preview>"}], "default": string | null}, "profile_routes": {"profiles": [object], "default": string | null}, "profiles": string[]}`. Backend rows are `asdict()` of a dataclass in `agent/delegation_backends` — full field list `UNVERIFIED`.
- Android priority: P2 — settings for how subagents are routed.

### PUT /api/delegation/backend
- Source: hermes_cli/web_routers/delegation.py:119 (`select_delegation_backend`)
- Auth: standard
- Request: JSON `{"backend": string, "profile": string | null}`; query `profile`.
- Response: `200 {"ok": true, "backend": string}`; `400` unknown/unusable backend; a managed install refuses (status from `_managed_install`, `UNVERIFIED`).
- Android priority: P2

### PUT /api/delegation/backends/model_map
- Source: hermes_cli/web_routers/delegation.py:228 (`save_model_routes`)
- Auth: standard
- Request: JSON `{"options": [object, ...] (each with a unique `name`), "default": string | null, "profile": string | null}`. Replaces the block.
- Response: `200 {"ok": true, "model_map": {"options": [...redacted...], "default": string | null}}`; `400` validation.
- Android priority: P2

### PUT /api/delegation/backends/profile_routes
- Source: hermes_cli/web_routers/delegation.py:250 (`save_profile_routes`)
- Auth: standard
- Request: JSON `{"profiles": [object, ...], "default": string | null, "profile": string | null}`; every named profile must exist.
- Response: `200 {"ok": true, "profile_routes": {"profiles": [...], "default": string | null}}`; `400`.
- Android priority: P2

## Memory (the parts outside `memory_providers.py`)

### GET /api/memory
- Source: hermes_cli/web_routers/ops.py:516 (`get_memory_status`)
- Auth: standard
- Request: query `profile`.
- Response: `200 {"active": string ("" = built-in), "providers": [provider status, ...], "builtin_files": {"<key>": <size in bytes>}}`. Provider status rows come from `hermes_cli/web_server_memory.py` `_discover_memory_provider_statuses` (shape documented with the memory providers in 04; `UNVERIFIED` here).
- Android priority: P2 — which memory provider is active.

### PUT /api/memory/provider
- Source: hermes_cli/web_routers/ops.py:532 (`set_memory_provider`)
- Auth: standard
- Request: JSON `{"provider": string}` (`""` or `"built-in"` disables the external provider); query `profile`.
- Response: `200 {"ok": true, "active": string}`.
- Android priority: P2

### POST /api/memory/reset
- Source: hermes_cli/web_routers/ops.py:553 (`reset_memory`)
- Auth: standard
- Request: JSON `{"target": "all" | "memory" | "user"}` (default `all`). Deletes built-in memory files.
- Response: `200 {"ok": true, "deleted": [...]}`; `400` bad target; `500`.
- Android priority: skip — destructive, desktop-only.

### POST /api/memory/providers/{provider}/oauth/start
- Source: hermes_cli/memory_oauth.py:51 (router prefix `/api/memory/providers`, included at hermes_cli/web_server.py:224)
- Auth: standard
- Request: path `provider` (a memory provider name); query `profile` (optional).
- Response: `200` whatever the provider's `oauth_flow.start_loopback_flow_background()` returns (provider-defined, `UNVERIFIED`); `404` unknown provider or no OAuth support; `400`/`404` bad profile; `500`. The flow opens a browser and a loopback listener **on the Hermes host**.
- Android priority: skip — the flow completes in a browser on the host machine, not on the phone.

### GET /api/memory/providers/{provider}/oauth/status
- Source: hermes_cli/memory_oauth.py:65
- Auth: standard
- Request: as above.
- Response: `200` the provider's `get_flow_status()` (state is one of `idle`, `pending`, `connected`, `error`; other keys provider-defined, `UNVERIFIED`); errors as above.
- Android priority: skip

## Webhooks (5 routes)

- Source: hermes_cli/web_routers/ops.py:159–288; row shape `:140` `_webhook_route_summary`; body `WebhookCreate` hermes_cli/web_models.py:404
- Auth: standard. All take `?profile=`.
- Routes:

  | Method | Path | Request | Response |
  |---|---|---|---|
  | GET | `/api/webhooks` | — | `{"enabled": bool, "base_url": string, "subscriptions": [row]}` |
  | POST | `/api/webhooks/enable` | — | `{"ok": true, "platform": "webhook", "enabled": true, "needs_restart": bool, "restart_started": bool, ...}` |
  | POST | `/api/webhooks` | `{"name" (required), "description", "events": string[], "prompt", "script", "skills": string[], "deliver": string = "log", "deliver_only": bool, "deliver_chat_id", "secret"}` | the row; the HMAC secret is shown only in this response (key name `UNVERIFIED`). `400` not enabled / bad name; `409` conflict |
  | DELETE | `/api/webhooks/{name}` | — | `{"ok": true}` |
  | PUT | `/api/webhooks/{name}/enabled` | `{"enabled": bool}` | `{"ok": true, "name", "enabled"}` |

  row = `{"name", "description", "events": string[], "deliver", "deliver_only": bool, "prompt", "script", "skills": string[], "created_at", "url": "<base_url>/webhooks/<name>", "signature", "secret_set": bool, "enabled": bool}`.
- Android priority: skip — inbound-webhook administration.

## Ops and diagnostics (`/api/ops/*`, 15 routes)

- Source: hermes_cli/web_routers/ops.py:581–869 and hermes_cli/web_routers/status.py:945–960
- Auth: standard. All take `?profile=`.
- Routes:

  | Method | Path | Request | Response |
  |---|---|---|---|
  | POST | `/api/ops/doctor` | — | action `doctor` |
  | POST | `/api/ops/security-audit` | — | action `security-audit` |
  | POST | `/api/ops/prompt-size` | — | action `prompt-size` |
  | POST | `/api/ops/dump` | — | action `dump` |
  | POST | `/api/ops/config-migrate` | — | action `config-migrate` |
  | POST | `/api/ops/checkpoints/prune` | — | action `checkpoints-prune` |
  | GET | `/api/ops/checkpoints` | — | `{"sessions": [{"session", "files": int, "bytes": int}], "total_bytes": int}` |
  | POST | `/api/ops/backup` | `{"output": string \| null}` | action `backup`, plus `"archive": "<host path>"` when the default location is used |
  | GET | `/api/ops/backup/download` | query `archive` (host path inside `<profile home>/backups`) | the zip (`application/zip`, attachment); `400`/`403`/`404` |
  | POST | `/api/ops/import` | `{"archive": "<host path>", "force": bool, "keep_host": bool}` | action `import`; `400`/`404` |
  | POST | `/api/ops/import-upload` | multipart `file`, form `force` | action `import` + `"archive"`, `"uploaded_bytes"`; `400` not a zip |
  | GET | `/api/ops/hooks` | — | `{"hooks": [{"event", "matcher", "command", "timeout", "allowed": bool, "approved_at", "executable": bool}], "valid_events": string[]}` |
  | POST | `/api/ops/hooks` | `{"event", "command", "matcher"?, "timeout"?, "approve": bool = true}` | `{"ok": true, "event", "command", "approved": bool}`; `400` unknown event |
  | DELETE | `/api/ops/hooks` | JSON body `{"event", "command"}` | `{"ok": true}`; `404` |
  | POST | `/api/ops/debug-share` | `{"consent": bool (must be true), "redact": bool, "lines": int = 200}` | `{"ok": true, "urls", "failures", "redacted", "auto_delete_seconds"}`; `400` no consent; `502` upload failed |

  "action X" means the background-action answer `{"ok": true, "pid": int, "name": "X"}`, followed with `GET /api/actions/X/status`. The chunked backup/transfer routes (`/api/ops/backup/chunk`, `/api/ops/transfer/*`) live in `transfer.py` and belong to 03.
- Android priority: skip — host administration; shell hooks run arbitrary commands and should not be editable from a phone in a first version.

## Curator and learning graph (`status.py`, 7 routes)

- Source: hermes_cli/web_routers/status.py:780–873; bodies `CuratorPause`, `LearningNodeRef`, `LearningNodeEdit` at hermes_cli/web_models.py:230–240
- Auth: standard. All take `?profile=`.
- Routes:

  | Method | Path | Request | Response |
  |---|---|---|---|
  | GET | `/api/curator` | — | `{"enabled": bool, "paused": bool, "interval_hours", "last_run_at", "min_idle_hours", "stale_after_days", "archive_after_days"}`; `500` unavailable |
  | PUT | `/api/curator/paused` | `{"paused": bool}` | `{"ok": true, "paused": bool}` |
  | POST | `/api/curator/run` | — | action `curator-run` |
  | GET | `/api/learning/graph` | — | graph of learned skills and memory chunks from `agent/learning_graph.py:218` (`build_learning_graph`); shape `UNVERIFIED` (not traced) |
  | GET | `/api/learning/node` | query `id` | node content; `404` |
  | PUT | `/api/learning/node` | `{"id", "content", "profile"?}` | result of `edit_node`; `400` |
  | DELETE | `/api/learning/node` | JSON body `{"id", "profile"?}` | result of `delete_node`; `400` |

- Android priority: skip — the skill curator and the desktop "learning" panel.

## Git review (`git.py`, 21 routes)

- Source: hermes_cli/web_routers/git.py:50–219; bodies at hermes_cli/web_models.py:193–228
- Auth: standard. No `profile` parameter. Every route takes a repository `path` on the host (query for GET, JSON for POST), resolved through the same path policy as the `/api/fs/*` routes (03). A failed git mutation is `400 {"detail": "<git message>"}`.
- Routes: GET `/api/git/status`, `/api/git/gh-auth` (`{"available": bool, "authenticated": bool}`), `/api/git/worktrees` (`{"worktrees": [...]}`), `/api/git/branches`, `/api/git/base-branches` (`{"branches": [...]}`), `/api/git/review/list` (query `scope` = `uncommitted` by default, `base`), `/api/git/review/diff` (query `file`, `scope`, `base`, `staged`; `{"diff": string}`), `/api/git/file-diff` (`{"diff": string}`), `/api/git/review/commit-context`, `/api/git/review/rev-parse` (`{"sha": string}`), `/api/git/review/ship-info`; POST `/api/git/review/pr-list` (`{path, branches[], numbers[]}`), `/api/git/review/stage`, `/unstage`, `/revert` (`{path, file?}`), `/api/git/review/commit` (`{path, message, push}`), `/api/git/review/push`, `/api/git/review/create-pr` (`{path}`), `/api/git/worktree/add` (`{path, name?, branch?, base?, existingBranch?}`), `/api/git/worktree/remove` (`{path, worktreePath, force}`), `/api/git/branch/switch` (`{path, branch}`).
- Response shapes other than those shown are `UNVERIFIED` (they are whatever `hermes_cli/web_git.py` returns; not traced because the family is out of scope).
- Android priority: skip — the desktop app's code-review panel.

## Shared metrics consent (2 routes)

### GET /api/shared-metrics/consent
- Source: hermes_cli/web_routers/shared_metrics.py:34
- Auth: standard
- Request: none.
- Response: `200 {"enabled": bool, "send": bool, "decided": bool, "managed": bool}`.
- Android priority: skip — telemetry consent belongs to the desktop onboarding.

### PUT /api/shared-metrics/consent
- Source: hermes_cli/web_routers/shared_metrics.py:39
- Auth: standard
- Request: JSON `{"enabled": bool, "send": bool = false}`.
- Response: the same shape as GET.
- Android priority: skip

## Dashboard UI: themes, plugins, plugin assets (`dashboard_ui.py`, 21 routes)

### GET /api/dashboard/plugins
- Source: hermes_cli/web_routers/dashboard_ui.py:111 (`get_dashboard_plugins`)
- Auth: **public**
- Request: query `profile` (optional).
- Response: `200` — a bare JSON array, one entry per dashboard plugin that is enabled for the profile and not hidden (`hermes_cli/web_server_dashboard.py:597` `_dashboard_plugin_entry`): `{"name": string, "label": string, "description": string, "icon": string, "version": string, "tab": {"path": string, "position": string, "override"?: string, "hidden"?: true}, "slots": string[], "entry": string, "css": string | null, "has_api": bool, "source": "bundled" | "user" | "project"}`. On a stock install the array contains `kanban` and `hermes-achievements`.
- Android priority: P1 — the cheapest way to learn whether Kanban is available before showing the tab (`name == "kanban"` present).

### GET /api/dashboard/plugins/hub
- Source: hermes_cli/web_routers/dashboard_ui.py:132 (`get_plugins_hub`); builder hermes_cli/web_server_dashboard.py:885 (`_merged_plugins_hub`)
- Auth: standard + `_require_token`
- Request: query `profile`.
- Response: `200 {"plugins": [{"name", "version", "description", "source", "runtime_status", "has_dashboard_manifest": bool, "dashboard_manifest": object | null, "path", "can_remove": bool, "can_update_git": bool, "auth_required": bool, "auth_command", "user_hidden": bool, "removed_reason"}], "orphan_dashboard_plugins": [...], "providers": {"memory_provider", "memory_options": [...], "context_engine", "context_options": [{"name", "description"}]}}`; `500`.
- Android priority: P2 — installed-plugins list.

### PUT /api/dashboard/plugin-providers
- Source: hermes_cli/web_routers/dashboard_ui.py:335 (`put_plugin_providers`)
- Auth: standard + `_require_token`
- Request: JSON `{"memory_provider": string | null, "context_engine": string | null}`; query `profile`.
- Response: `200 {"ok": true}`.
- Android priority: P2 — pick the memory provider / context engine.

### Agent plugin management (7 routes)
- Source: hermes_cli/web_routers/dashboard_ui.py:202–308; install body `_AgentPluginInstallBody` hermes_cli/web_models.py:588
- Auth: standard + `_require_token`
- Routes: POST `/api/dashboard/agent-plugins/install` (`{"identifier": string, "force": bool, "enable": bool = true, "catalog_name": string | null, "ref": "<40-hex sha>" | null}`), POST `/api/dashboard/agent-plugins/update-all`, POST `/api/dashboard/agent-plugins/{name}/enable`, POST `.../{name}/disable`, POST `.../{name}/update`, DELETE `/api/dashboard/agent-plugins/{name}`, POST `/api/dashboard/agent-plugins/activate` (internal: another Hermes process asks this backend to load a plugin). `{name}` is a path-type parameter (may contain `/`). Install/update clone from git and can take minutes (allow 180 s).
- Response: a result object from `hermes_cli/plugins_cmd` (`UNVERIFIED` — not traced); `400` on bad input.
- Android priority: skip — installing server plugins (Talaria targets stock Hermes).

### Other dashboard UI routes (11 routes)
- Source: hermes_cli/web_routers/dashboard_ui.py:53–408
- Routes:

  | Method | Path | Auth | Purpose / response |
  |---|---|---|---|
  | GET | `/api/dashboard/themes` | **public** | `{"themes": [{"name", "label", "description", "definition"?}], "active": string}` |
  | PUT | `/api/dashboard/theme` | standard | `{"name"}` → `{"ok": true, "theme"}` |
  | GET | `/api/dashboard/font` | standard | `{"font": string}` |
  | PUT | `/api/dashboard/font` | standard | `{"font"}` → `{"ok": true, "font"}` |
  | GET | `/api/dashboard/plugins/rescan` | standard | `{"ok": true, "count": int}` |
  | GET | `/api/dashboard/plugins/catalog` | standard + `_require_token` | curated plugin catalog merged with installed state (shape `UNVERIFIED`) |
  | GET | `/api/dashboard/plugins/auto-update` | standard + `_require_token` | auto-update state (shape `UNVERIFIED`) |
  | PUT | `/api/dashboard/plugins/auto-update` | standard + `_require_token` | `{"enabled": bool}` |
  | POST | `/api/dashboard/plugins/{name}/visibility` | standard + `_require_token` | `{"hidden": bool}` → `{"ok": true, "name", "hidden"}` |
  | GET | `/dashboard-plugins/{plugin_name}/{file_path}` | **none** on a loopback bind (not under `/api/`; suffix allow-list) | a plugin's static JS/CSS/asset; `403`/`404` |
  | GET | `/dashboard-plugins/@{profile}/{plugin_name}/{file_path}` | **none** | the same, for a named profile |

- Android priority: skip — the web dashboard's own skin and plugin UI loader.

## Webapp launch routes and host terminal (`webapp.py`, 6 routes)

- Source: hermes_cli/web_routers/webapp.py:41–403
- These serve the browser "Webapp" surface (the gateway-hosted web UI). Most answer only there: surface policy `hermes_cli/web_server_surface.py:59`.
- Routes:

  | Method | Path | Purpose |
  |---|---|---|
  | WS | `/api/host-terminal` | A shell on the host. Only on the authenticated Webapp surface. Talaria binds the socket to the selected profile, resizes the shell to the Android terminal, and can reattach to its current shell. Closing it explicitly uses `attach=<terminalId>&action=close` on a fresh ticket. |
  | POST | `/api/webapp/window-ticket` | Mint a one-use ticket for opening a second browser window → `{"ticket": string}`. |
  | POST | `/api/webapp/socket-ticket` | Query `socket` (`gateway`, `host-terminal`, `speak-stream`, `transcribe-stream` or the relay socket), `profile`. Mint a one-use WebSocket ticket → `{"ticket": string, "ttl_seconds": int}`. `400` unknown socket; `404` on a surface that does not offer it (the plain dashboard offers none). |
  | POST | `/webapp/window-session` | Redeem a window ticket → `{"token": string}`; `403`. |
  | GET | `/webapp/launch` | HTML hand-off page for the operator's launch link. |
  | GET | `/webapp/window` | HTML hand-off page for a child window. |

- Android priority: skip — browser-only. A native client gets its WebSocket ticket from `POST /api/auth/ws-ticket` (01).

## Saved-connection relay proxy (`webapp_relay_proxy.py`, 2 routes)

- Source: hermes_cli/web_routers/webapp_relay_proxy.py:189 (HTTP), :293 (WebSocket)
- Routes: `GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS /api/relay/{connection_id}/{path:path}` and `WS /api/relay/{connection_id}/{path:path}`.
- Purpose: lets the Webapp reach *another* Hermes gateway saved in `/api/gateway-connections` (01) through this one, using the saved credential. Responses are passed through with a sandboxing header set; own errors are `404 "No such connection"`, `400 "Not a route this relay carries"`, `409` (`relay_reconnect`), `502` (`relay_unreachable`, `relay_redirect`).
- Auth: signed-in Webapp session, checked per request (`_signed_in`).
- Android priority: skip — the Android app connects to each server directly.

## Achievements plugin (bundled, 6 routes)

- Source: plugins/hermes-achievements/dashboard/plugin_api.py:855–891; mounted at `/api/plugins/hermes-achievements` by the same mechanism as Kanban.
- Auth: standard
- Routes: GET `/api/plugins/hermes-achievements/achievements` (full payload), GET `/scan-status`, GET `/recent-unlocks` (array, max 20, newest first), GET `/sessions/{session_id}/badges` (`{"session_id", "badges": [...]}`), POST `/rescan` (`{"ok": true, ...}`), POST `/reset-state` (`{"ok": true}`). Achievement object shape is `UNVERIFIED` (not traced).
- Android priority: skip — gamification extra.

## Plugin fallback, SPA and static routes (7 registrations)

| Method | Path | Source | Purpose |
|---|---|---|---|
| GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD | `/api/plugins/{name}/{path:path}` | hermes_cli/web_server_dashboard.py:1351 | Fallback behind all mounted plugin routers: hot-mounts a plugin enabled after start, else `404 {"detail": "Not Found"}`. (Unknown or disabled plugin names never reach it: the runtime gate answers `404 {"detail": "Plugin not found"}` first.) |
| GET | `/assets/{filename}.css` | hermes_cli/web_server_dashboard.py:258 | Built CSS, rewritten for a reverse-proxy prefix. |
| MOUNT | `/assets` | hermes_cli/web_server_dashboard.py:294 | Static files of the built web UI. |
| GET | `/assets/webapp-preview.html`, `/assets/webapp-guest.html`, `/assets/webapp-preview.js` | hermes_cli/webapp_previews.py:116–134 | Webapp preview frames. |
| GET | `/{full_path:path}` | hermes_cli/web_server_dashboard.py:296 | SPA catch-all: serves a file from the build or `index.html`. For an unmatched `/api/*` path it returns `404 {"detail": "No such API endpoint: /<path>"}` — this is what a client sees when it calls a route that does not exist in this Hermes version. |
| GET | `/{full_path:path}` (headless) | hermes_cli/web_server_dashboard.py:154 | Registered *instead of* all the rows above when `HERMES_SERVE_HEADLESS=1` (`hermes serve`): `404 {"error": "Headless backend ..."}`; at exactly `/` on an ungated bind it returns a tiny HTML page that carries the session token. |

- Auth: none on a loopback bind (not under `/api/`), except the plugin fallback (standard). On a gated bind the sign-in gate decides what an anonymous browser sees (01).
- Android priority: skip. Worth knowing: a missing API route answers `404` JSON, never HTML, so "feature not available on this server" can be detected by status code.

## Routes in this file's source files that another spec file owns

These live in `ops.py`, which this file covers, but their topics are assigned to other spec files. They are summarised here so nothing is lost; the owning file is authoritative.

### Messaging pairing (owner: 01) — 4 routes
- Source: hermes_cli/web_routers/ops.py:84–131; bodies `PairingApprove`, `PairingRevoke` at hermes_cli/web_models.py:393–402
- Note: this is **messaging-user pairing** (approving a Telegram/Discord/... user who sent the bot a pairing code, `gateway/pairing.py`), not device pairing for a mobile client.
- Auth: standard
- Routes: GET `/api/pairing` (query `profile`) → `{"pending": [...], "approved": [...]}` (row shapes `UNVERIFIED`, from `gateway.pairing.PairingStore`); POST `/api/pairing/approve` `{"platform", "code" | "request_id", "profile"?}` → `{"ok": true, "user": ...}`, `400`/`404`/`429`; POST `/api/pairing/revoke` `{"platform", "user_id", "profile"?}` → `{"ok": true}`, `400`/`404`; POST `/api/pairing/clear-pending` → `{"ok": true, "cleared": ...}`.
- Android priority: P2 (suggested) — approve a new messaging user from the phone.

### Credential pool (owner: 04) — 3 routes
- Source: hermes_cli/web_routers/ops.py:365–456; body `CredentialPoolAdd` at hermes_cli/web_models.py:421
- Auth: standard
- Routes: GET `/api/credentials/pool` → `{"providers": ...}` with entries `{"index" (1-based), "id", "label", "auth_type", "source", "priority", "last_status", "request_count", "token_preview", "has_refresh"}` (`ops.py:347`); POST `/api/credentials/pool` `{"provider", "api_key", "label"?}` → `{"ok": true, "provider", "count"}`, `400`; DELETE `/api/credentials/pool/{provider}/{index}` → `{"ok": true, "provider", "count", "cleaned", "hints"}`, `400`/`404`.
- Android priority: see 04.

## Other servers that are not the dashboard

For orientation only; none of these are routes of the dashboard app:

- The **gateway API server** (`gateway/platforms/api_server.py`, default port 8642, aiohttp): `/v1/chat/completions`, `/v1/responses`, `/v1/runs/*`, `/api/sessions/*`, `/api/jobs/*`, `/health`. The dashboard reaches a subset of it for peers through `/api/peer/{path}` (01), and forwards `/api/cron/fire` to it.
- The **webhook adapter** (`gateway/platforms/webhook.py`): receives `/webhooks/<name>`.
- The **local model proxy** (`hermes_cli/proxy/server.py`): `/v1/{tail}`.
- A **plugin host child** (`hermes_cli/plugin_host_child.py:348`): a private FastAPI app that serves one user plugin's router when `plugins.isolation: host`.

---

# Part 4 — Route inventory

Every route the dashboard app (`hermes_cli.web_server:app`) registers at `v0.23.5`, with the spec file that owns it.

## How it was produced

1. An AST walk over every `.py` file under `hermes_cli/`, `tui_gateway/` and `plugins/` (tests excluded) collected each function decorated with `.get/.post/.put/.patch/.delete/.head/.options/.websocket/.api_route/.route` on any router or app object: 420 decorators in 50 router objects.
2. Prefixes were resolved by reading how each router reaches the app:
   - `hermes_cli/web_server.py:829–873` has 43 `include_router` calls for the routers of `hermes_cli/web_routers/` with **no prefix** (the paths in the decorators are already absolute). Six of them are included with a surface dependency (`route_on(...)`: 404 on a surface that does not offer them): `uploads` (`browser_files`), `desktop_plugins`, `webapp_access` (`web_access`), `ui_preferences` and the two `gateway_connections*` routers. On the plain `hermes dashboard` surface all six families answer 404 (`hermes_cli/web_server_surface.py:59`).
   - `hermes_cli/web_routers/actions.py:190` nests `backend_migration.router` into `actions.router` (no prefix).
   - `hermes_cli/web_server.py:224` includes `hermes_cli/memory_oauth.py`, whose router has `prefix="/api/memory/providers"`.
   - `hermes_cli/web_server.py:881` includes `hermes_cli/dashboard_auth/routes.py` (no prefix).
   - `hermes_cli/web_server_dashboard.py:1411` includes each plugin's `router` with `prefix="/api/plugins/<manifest name>"`. Two plugins ship an `api` file: `kanban` and `hermes-achievements`.
   - `hermes_cli/web_server.py:882` `mount_spa(app)` registers the SPA routes of `web_server_dashboard.py` and `webapp_previews.py` directly on the app.
   - Three paths are built from constants: `/api/peer/{path:path}` (`dashboard_auth/peer_pass.py:27`), `/api/relay/{connection_id}/{path:path}` (`webapp_relay_proxy.py:40`), `/webapp/gateway-connections/oauth/callback` (`gateway_connections_oauth.py:35`).
3. Two registrations are not decorators and were added by hand: the plugin fallback `app.router.add_route("/api/plugins/{name}/{path:path}", ...)` (`web_server_dashboard.py:1351`) and the mount `/assets` (`web_server_dashboard.py:294`).
4. `tui_gateway/` contributes **no** routes (no decorators, no `include_router`); it is the JSON-RPC handler behind `/api/ws`.

Counting rules: one row per registered route object. A multi-method `api_route` is one row; a function with two stacked decorators (GET + HEAD in `files.py`) is two rows. Middlewares (`@app.middleware`) are not routes.

Not in the table because it is not registered on a stock install: with `plugins.isolation: host`, each enabled *user* plugin gets one catch-all `GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD /api/plugins/<name>/{path:path}` (`web_server_dashboard.py:1200`).

## Totals

- **422 registrations**: 410 HTTP routes, 11 WebSocket routes, 1 static mount. Two of the HTTP rows (`GET /{full_path:path}`) are alternatives of which only one is registered in a given process, so a running server has 422 − 1 = 421 (and far fewer in headless mode, which skips the other SPA routes too).
- By owner: **01** 45 · **02** 6 · **03** 70 · **04** 119 · **05** 182 · **UNOWNED** 0.
- This file's 182: 19 P1, 52 P2, 111 skip.

## Ownership rules applied

Ownership follows the source file, using the split agreed for the five spec files (01 auth/status/connections, 02 chat, 03 sessions/messaging/files/audio, 04 profiles/models/config/tools/skills/MCP, 05 everything else), with these exceptions and judgment calls (each is a place where two spec files could both claim or both miss a route — reconcile when merging):

| Routes | Lives in | Owner here | Why / risk |
|---|---|---|---|
| `/api/curator*` (3), `/api/learning/*` (4) | `status.py` | 05 | Assigned to 05 by path family although `status.py` is 01's. |
| `/api/ops/prompt-size`, `/dump`, `/config-migrate`, `/debug-share` | `status.py` | 05 | Ops actions, documented with the other `/api/ops/*` routes. 01 may also list them (file rule). |
| `/api/logs`, `/api/portal`, `/api/cloud/agents`, `/api/system/stats`, `/api/host/identity`, `/api/ssh/ownership`, `/api/health*`, `/api/status` | `status.py` | 01 | File rule. Not documented in this file. Make sure 01 covers `/api/logs`. |
| `/api/pairing*` (4) | `ops.py` | 01 | "Pairing" is assigned to 01. Note it is messaging-user pairing, not device pairing; summarised in Part 3 as a backstop. |
| `/api/credentials/pool*` (3) | `ops.py` | 04 | "Credentials" are assigned to 04; summarised in Part 3 as a backstop. |
| `/api/memory`, `/api/memory/provider`, `/api/memory/reset` | `ops.py` | 05 | Not in `memory_providers.py`, so not on 04's file list. Thematically 04's ("memory"). |
| `/api/memory/providers/{provider}/oauth/*` (2) | `hermes_cli/memory_oauth.py` | 05 | Same reason. |
| `/api/config/raw` (2) | `analytics.py` | 05 | Raw YAML twin of 04's `/api/config`. |
| `/api/profiles/sessions`, `/sidebar`, `/pull-requests`, `/api/profiles/projects/tree` | `profiles.py` (`sessions_router`) | 04 | File rule, but this is the **cross-profile session list** a chat list is built on (P0 material). Make sure 03 or 04 documents it. |
| `/api/chat/image-upload`, `/api/chat/file-upload` | `files.py`, `uploads.py` | 03 | File rule (paths look like chat). |
| `/api/chat/workspaces` | `chat_workspaces.py` | 02 | File rule. |
| `/api/ops/backup/chunk`, `/api/ops/transfer/chunk`, `/api/ops/transfer/restore` | `transfer.py` | 03 | File rule (paths look like ops). |
| `/api/display/ws` | `display.py` | 04 | File rule (a WebSocket; remote display bridge). |
| `/webapp/gateway-connections/oauth/callback` | `gateway_connections_reach.py` | 01 | File rule. |
| `/api/webapp/*`, `/webapp/launch`, `/webapp/window*`, `/api/host-terminal` | `webapp.py` | 05 | "Everything else". Related to 01's Webapp access routes. |
| SPA catch-all, `/assets*`, `/dashboard-plugins/*`, plugin fallback | `web_server_dashboard.py`, `dashboard_ui.py`, `webapp_previews.py` | 05 | Fit no topical file; kept here under "everything else" rather than marked `UNOWNED`. |

The split lists `/api/chat` under 02: no route with exactly that path exists at this version (only the three `/api/chat/*` routes above). No route is left `UNOWNED`.

## Inventory

`WS` = WebSocket, `MOUNT` = ASGI sub-application. Path parameters are shown as declared (`{name:path}` matches across slashes). Sorted by path.

| Method | Path | Source | Owner |
|---|---|---|---|
| GET | `/api/actions/{name}/status` | hermes_cli/web_routers/actions.py:419 | 05 |
| GET | `/api/analytics/models` | hermes_cli/web_routers/analytics.py:332 | 05 |
| GET | `/api/analytics/usage` | hermes_cli/web_routers/analytics.py:115 | 05 |
| GET | `/api/audio/elevenlabs/voices` | hermes_cli/web_routers/audio.py:223 | 03 |
| POST | `/api/audio/speak` | hermes_cli/web_routers/audio.py:298 | 03 |
| WS | `/api/audio/speak-stream` | hermes_cli/web_routers/audio.py:610 | 03 |
| POST | `/api/audio/stt-lease` | hermes_cli/web_routers/audio.py:492 | 03 |
| POST | `/api/audio/transcribe` | hermes_cli/web_routers/audio.py:89 | 03 |
| WS | `/api/audio/transcribe-stream` | hermes_cli/web_routers/audio.py:527 | 03 |
| POST | `/api/audio/tts-lease` | hermes_cli/web_routers/audio.py:355 | 03 |
| GET | `/api/audio/voice-config` | hermes_cli/web_routers/audio.py:152 | 03 |
| POST | `/api/audio/voice-live/session` | hermes_cli/web_routers/audio.py:193 | 03 |
| GET | `/api/audio/voice-live/status` | hermes_cli/web_routers/audio.py:183 | 03 |
| GET | `/api/auth/me` | hermes_cli/dashboard_auth/routes.py:628 | 01 |
| GET | `/api/auth/providers` | hermes_cli/dashboard_auth/routes.py:282 | 01 |
| POST | `/api/auth/ws-ticket` | hermes_cli/dashboard_auth/routes.py:660 | 01 |
| POST | `/api/chat/file-upload` | hermes_cli/web_routers/uploads.py:22 | 03 |
| POST | `/api/chat/image-upload` | hermes_cli/web_routers/files.py:721 | 03 |
| GET | `/api/chat/workspaces` | hermes_cli/web_routers/chat_workspaces.py:72 | 02 |
| GET | `/api/cloud/agents` | hermes_cli/web_routers/status.py:891 | 01 |
| GET | `/api/config` | hermes_cli/web_routers/config_env.py:82 | 04 |
| PUT | `/api/config` | hermes_cli/web_routers/config_env.py:140 | 04 |
| GET | `/api/config/defaults` | hermes_cli/web_routers/config_env.py:96 | 04 |
| GET | `/api/config/raw` | hermes_cli/web_routers/analytics.py:33 | 05 |
| PUT | `/api/config/raw` | hermes_cli/web_routers/analytics.py:56 | 05 |
| GET | `/api/config/schema` | hermes_cli/web_routers/config_env.py:101 | 04 |
| WS | `/api/console` | hermes_cli/web_routers/chat_ws.py:241 | 02 |
| GET | `/api/credentials/pool` | hermes_cli/web_routers/ops.py:365 | 04 |
| POST | `/api/credentials/pool` | hermes_cli/web_routers/ops.py:394 | 04 |
| DELETE | `/api/credentials/pool/{provider}/{index}` | hermes_cli/web_routers/ops.py:456 | 04 |
| GET | `/api/cron/blueprints` | hermes_cli/web_routers/cron.py:973 | 05 |
| POST | `/api/cron/blueprints/instantiate` | hermes_cli/web_routers/cron.py:992 | 05 |
| GET | `/api/cron/delivery-targets` | hermes_cli/web_routers/cron.py:798 | 05 |
| POST | `/api/cron/fire` | hermes_cli/web_routers/cron.py:854 | 05 |
| GET | `/api/cron/jobs` | hermes_cli/web_routers/cron.py:778 | 05 |
| POST | `/api/cron/jobs` | hermes_cli/web_routers/cron.py:793 | 05 |
| DELETE | `/api/cron/jobs/{job_id}` | hermes_cli/web_routers/cron.py:849 | 05 |
| GET | `/api/cron/jobs/{job_id}` | hermes_cli/web_routers/cron.py:783 | 05 |
| PUT | `/api/cron/jobs/{job_id}` | hermes_cli/web_routers/cron.py:824 | 05 |
| POST | `/api/cron/jobs/{job_id}/cancel` | hermes_cli/web_routers/cron.py:844 | 05 |
| POST | `/api/cron/jobs/{job_id}/pause` | hermes_cli/web_routers/cron.py:829 | 05 |
| POST | `/api/cron/jobs/{job_id}/resume` | hermes_cli/web_routers/cron.py:834 | 05 |
| GET | `/api/cron/jobs/{job_id}/runs` | hermes_cli/web_routers/cron.py:788 | 05 |
| POST | `/api/cron/jobs/{job_id}/trigger` | hermes_cli/web_routers/cron.py:839 | 05 |
| GET | `/api/curator` | hermes_cli/web_routers/status.py:780 | 05 |
| PUT | `/api/curator/paused` | hermes_cli/web_routers/status.py:800 | 05 |
| POST | `/api/curator/run` | hermes_cli/web_routers/status.py:819 | 05 |
| POST | `/api/dashboard/agent-plugins/activate` | hermes_cli/web_routers/dashboard_ui.py:308 | 05 |
| POST | `/api/dashboard/agent-plugins/install` | hermes_cli/web_routers/dashboard_ui.py:202 | 05 |
| POST | `/api/dashboard/agent-plugins/update-all` | hermes_cli/web_routers/dashboard_ui.py:236 | 05 |
| DELETE | `/api/dashboard/agent-plugins/{name:path}` | hermes_cli/web_routers/dashboard_ui.py:302 | 05 |
| POST | `/api/dashboard/agent-plugins/{name:path}/disable` | hermes_cli/web_routers/dashboard_ui.py:278 | 05 |
| POST | `/api/dashboard/agent-plugins/{name:path}/enable` | hermes_cli/web_routers/dashboard_ui.py:271 | 05 |
| POST | `/api/dashboard/agent-plugins/{name:path}/update` | hermes_cli/web_routers/dashboard_ui.py:285 | 05 |
| GET | `/api/dashboard/font` | hermes_cli/web_routers/dashboard_ui.py:92 | 05 |
| PUT | `/api/dashboard/font` | hermes_cli/web_routers/dashboard_ui.py:102 | 05 |
| PUT | `/api/dashboard/plugin-providers` | hermes_cli/web_routers/dashboard_ui.py:335 | 05 |
| GET | `/api/dashboard/plugins` | hermes_cli/web_routers/dashboard_ui.py:111 | 05 |
| GET | `/api/dashboard/plugins/auto-update` | hermes_cli/web_routers/dashboard_ui.py:253 | 05 |
| PUT | `/api/dashboard/plugins/auto-update` | hermes_cli/web_routers/dashboard_ui.py:260 | 05 |
| GET | `/api/dashboard/plugins/catalog` | hermes_cli/web_routers/dashboard_ui.py:161 | 05 |
| GET | `/api/dashboard/plugins/hub` | hermes_cli/web_routers/dashboard_ui.py:132 | 05 |
| GET | `/api/dashboard/plugins/rescan` | hermes_cli/web_routers/dashboard_ui.py:125 | 05 |
| POST | `/api/dashboard/plugins/{name:path}/visibility` | hermes_cli/web_routers/dashboard_ui.py:363 | 05 |
| PUT | `/api/dashboard/theme` | hermes_cli/web_routers/dashboard_ui.py:73 | 05 |
| GET | `/api/dashboard/themes` | hermes_cli/web_routers/dashboard_ui.py:53 | 05 |
| PUT | `/api/delegation/backend` | hermes_cli/web_routers/delegation.py:119 | 05 |
| PUT | `/api/delegation/backends/model_map` | hermes_cli/web_routers/delegation.py:228 | 05 |
| PUT | `/api/delegation/backends/profile_routes` | hermes_cli/web_routers/delegation.py:250 | 05 |
| GET | `/api/delegation/routing` | hermes_cli/web_routers/delegation.py:92 | 05 |
| GET | `/api/desktop-plugins/list` | hermes_cli/web_routers/desktop_plugins.py:128 | 04 |
| GET | `/api/desktop-plugins/read` | hermes_cli/web_routers/desktop_plugins.py:133 | 04 |
| POST | `/api/desktop-plugins/reconcile` | hermes_cli/web_routers/desktop_plugins.py:120 | 04 |
| GET | `/api/desktop-plugins/root` | hermes_cli/web_routers/desktop_plugins.py:115 | 04 |
| WS | `/api/display/ws` | hermes_cli/web_routers/display.py:76 | 04 |
| GET | `/api/egress/status` | hermes_cli/web_routers/config_env.py:114 | 04 |
| DELETE | `/api/env` | hermes_cli/web_routers/config_env.py:1194 | 04 |
| GET | `/api/env` | hermes_cli/web_routers/config_env.py:283 | 04 |
| PUT | `/api/env` | hermes_cli/web_routers/config_env.py:352 | 04 |
| POST | `/api/env/reveal` | hermes_cli/web_routers/config_env.py:1212 | 04 |
| WS | `/api/events` | hermes_cli/web_routers/chat_ws.py:740 | 02 |
| DELETE | `/api/files` | hermes_cli/web_routers/files.py:1126 | 03 |
| GET | `/api/files` | hermes_cli/web_routers/files.py:769 | 03 |
| GET | `/api/files/download` | hermes_cli/web_routers/files.py:967 | 03 |
| POST | `/api/files/mkdir` | hermes_cli/web_routers/files.py:1115 | 03 |
| GET | `/api/files/read` | hermes_cli/web_routers/files.py:827 | 03 |
| GET | `/api/files/stream` | hermes_cli/web_routers/files.py:987 | 03 |
| HEAD | `/api/files/stream` | hermes_cli/web_routers/files.py:988 | 03 |
| POST | `/api/files/ticket` | hermes_cli/web_routers/files.py:920 | 03 |
| POST | `/api/files/upload` | hermes_cli/web_routers/files.py:1035 | 03 |
| POST | `/api/files/upload-stream` | hermes_cli/web_routers/files.py:1094 | 03 |
| GET | `/api/fs/default-cwd` | hermes_cli/web_routers/files.py:1603 | 03 |
| GET | `/api/fs/download` | hermes_cli/web_routers/files.py:1559 | 03 |
| HEAD | `/api/fs/download` | hermes_cli/web_routers/files.py:1560 | 03 |
| GET | `/api/fs/git-root` | hermes_cli/web_routers/files.py:1586 | 03 |
| GET | `/api/fs/list` | hermes_cli/web_routers/files.py:1174 | 03 |
| GET | `/api/fs/read-data-url` | hermes_cli/web_routers/files.py:1388 | 03 |
| GET | `/api/fs/read-text` | hermes_cli/web_routers/files.py:1197 | 03 |
| POST | `/api/fs/write-text` | hermes_cli/web_routers/files.py:1250 | 03 |
| GET | `/api/gateway-connections` | hermes_cli/web_routers/gateway_connections.py:41 | 01 |
| POST | `/api/gateway-connections` | hermes_cli/web_routers/gateway_connections.py:51 | 01 |
| POST | `/api/gateway-connections/last-used` | hermes_cli/web_routers/gateway_connections.py:80 | 01 |
| POST | `/api/gateway-connections/launch-mode` | hermes_cli/web_routers/gateway_connections.py:75 | 01 |
| DELETE | `/api/gateway-connections/{connection_id}` | hermes_cli/web_routers/gateway_connections.py:63 | 01 |
| DELETE | `/api/gateway-connections/{connection_id}/oauth` | hermes_cli/web_routers/gateway_connections_reach.py:99 | 01 |
| GET | `/api/gateway-connections/{connection_id}/oauth` | hermes_cli/web_routers/gateway_connections_reach.py:73 | 01 |
| POST | `/api/gateway-connections/{connection_id}/oauth/complete` | hermes_cli/web_routers/gateway_connections_reach.py:91 | 01 |
| POST | `/api/gateway-connections/{connection_id}/oauth/start` | hermes_cli/web_routers/gateway_connections_reach.py:78 | 01 |
| POST | `/api/gateway-connections/{connection_id}/primary` | hermes_cli/web_routers/gateway_connections.py:85 | 01 |
| DELETE | `/api/gateway-connections/{connection_id}/ssh` | hermes_cli/web_routers/gateway_connections_reach.py:143 | 01 |
| GET | `/api/gateway-connections/{connection_id}/ssh` | hermes_cli/web_routers/gateway_connections_reach.py:133 | 01 |
| POST | `/api/gateway-connections/{connection_id}/ssh` | hermes_cli/web_routers/gateway_connections_reach.py:138 | 01 |
| POST | `/api/gateway-connections/{connection_id}/test` | hermes_cli/web_routers/gateway_connections.py:90 | 01 |
| POST | `/api/gateway/drain` | hermes_cli/web_routers/actions.py:193 | 05 |
| POST | `/api/gateway/migrate` | hermes_cli/web_routers/actions.py:177 | 05 |
| POST | `/api/gateway/migrate/backends/apply` | hermes_cli/web_routers/backend_migration.py:589 | 05 |
| GET | `/api/gateway/migrate/backends/plan` | hermes_cli/web_routers/backend_migration.py:572 | 05 |
| POST | `/api/gateway/migrate/backends/restore` | hermes_cli/web_routers/backend_migration.py:641 | 05 |
| GET | `/api/gateway/migrate/backends/status` | hermes_cli/web_routers/backend_migration.py:670 | 05 |
| GET | `/api/gateway/migrate/plan` | hermes_cli/web_routers/actions.py:169 | 05 |
| POST | `/api/gateway/restart` | hermes_cli/web_routers/actions.py:160 | 05 |
| POST | `/api/gateway/start` | hermes_cli/web_routers/ops.py:310 | 05 |
| POST | `/api/gateway/stop` | hermes_cli/web_routers/ops.py:323 | 05 |
| GET | `/api/git/base-branches` | hermes_cli/web_routers/git.py:120 | 05 |
| POST | `/api/git/branch/switch` | hermes_cli/web_routers/git.py:219 | 05 |
| GET | `/api/git/branches` | hermes_cli/web_routers/git.py:115 | 05 |
| GET | `/api/git/file-diff` | hermes_cli/web_routers/git.py:141 | 05 |
| GET | `/api/git/gh-auth` | hermes_cli/web_routers/git.py:84 | 05 |
| POST | `/api/git/review/commit` | hermes_cli/web_routers/git.py:187 | 05 |
| GET | `/api/git/review/commit-context` | hermes_cli/web_routers/git.py:149 | 05 |
| POST | `/api/git/review/create-pr` | hermes_cli/web_routers/git.py:197 | 05 |
| GET | `/api/git/review/diff` | hermes_cli/web_routers/git.py:130 | 05 |
| GET | `/api/git/review/list` | hermes_cli/web_routers/git.py:125 | 05 |
| POST | `/api/git/review/pr-list` | hermes_cli/web_routers/git.py:167 | 05 |
| POST | `/api/git/review/push` | hermes_cli/web_routers/git.py:192 | 05 |
| GET | `/api/git/review/rev-parse` | hermes_cli/web_routers/git.py:157 | 05 |
| POST | `/api/git/review/revert` | hermes_cli/web_routers/git.py:182 | 05 |
| GET | `/api/git/review/ship-info` | hermes_cli/web_routers/git.py:162 | 05 |
| POST | `/api/git/review/stage` | hermes_cli/web_routers/git.py:172 | 05 |
| POST | `/api/git/review/unstage` | hermes_cli/web_routers/git.py:177 | 05 |
| GET | `/api/git/status` | hermes_cli/web_routers/git.py:50 | 05 |
| POST | `/api/git/worktree/add` | hermes_cli/web_routers/git.py:202 | 05 |
| POST | `/api/git/worktree/remove` | hermes_cli/web_routers/git.py:212 | 05 |
| GET | `/api/git/worktrees` | hermes_cli/web_routers/git.py:110 | 05 |
| GET | `/api/health` | hermes_cli/web_routers/status.py:124 | 01 |
| GET | `/api/health/idle` | hermes_cli/web_routers/status.py:167 | 01 |
| POST | `/api/health/retirement` | hermes_cli/web_routers/status.py:177 | 01 |
| POST | `/api/hermes/update` | hermes_cli/web_routers/actions.py:247 | 05 |
| GET | `/api/hermes/update/check` | hermes_cli/web_routers/actions.py:295 | 05 |
| GET | `/api/hermes/update/receipt` | hermes_cli/web_routers/actions.py:527 | 05 |
| WS | `/api/host-terminal` | hermes_cli/web_routers/webapp.py:41 | 05 |
| GET | `/api/host/identity` | hermes_cli/web_routers/status.py:138 | 01 |
| GET | `/api/learning/graph` | hermes_cli/web_routers/status.py:828 | 05 |
| DELETE | `/api/learning/node` | hermes_cli/web_routers/status.py:862 | 05 |
| GET | `/api/learning/node` | hermes_cli/web_routers/status.py:855 | 05 |
| PUT | `/api/learning/node` | hermes_cli/web_routers/status.py:873 | 05 |
| POST | `/api/local-models/activate` | hermes_cli/web_routers/local_models.py:964 | 04 |
| GET | `/api/local-models/catalog` | hermes_cli/web_routers/local_models.py:676 | 04 |
| POST | `/api/local-models/download` | hermes_cli/web_routers/local_models.py:768 | 04 |
| POST | `/api/local-models/download-browsed` | hermes_cli/web_routers/local_models.py:1029 | 04 |
| POST | `/api/local-models/download/pause` | hermes_cli/web_routers/local_models.py:785 | 04 |
| POST | `/api/local-models/download/resume` | hermes_cli/web_routers/local_models.py:798 | 04 |
| POST | `/api/local-models/eject` | hermes_cli/web_routers/local_models.py:946 | 04 |
| GET | `/api/local-models/hardware` | hermes_cli/web_routers/local_models.py:597 | 04 |
| GET | `/api/local-models/jobs` | hermes_cli/web_routers/local_models.py:991 | 04 |
| GET | `/api/local-models/jobs/{job_id}` | hermes_cli/web_routers/local_models.py:1001 | 04 |
| DELETE | `/api/local-models/models/{model_id}` | hermes_cli/web_routers/local_models.py:807 | 04 |
| POST | `/api/local-models/quickstart` | hermes_cli/web_routers/local_models.py:861 | 04 |
| POST | `/api/local-models/runtime/install` | hermes_cli/web_routers/local_models.py:722 | 04 |
| GET | `/api/local-models/search` | hermes_cli/web_routers/local_models.py:1011 | 04 |
| GET | `/api/local-models/search/files` | hermes_cli/web_routers/local_models.py:1020 | 04 |
| POST | `/api/local-models/server` | hermes_cli/web_routers/local_models.py:929 | 04 |
| POST | `/api/local-models/sideload` | hermes_cli/web_routers/local_models.py:1052 | 04 |
| GET | `/api/local-models/status` | hermes_cli/web_routers/local_models.py:545 | 04 |
| GET | `/api/logs` | hermes_cli/web_routers/status.py:992 | 01 |
| GET | `/api/mcp/catalog` | hermes_cli/web_routers/mcp.py:439 | 04 |
| POST | `/api/mcp/catalog/install` | hermes_cli/web_routers/mcp.py:471 | 04 |
| GET | `/api/mcp/oauth/callback/{server_name:path}` | hermes_cli/web_routers/mcp.py:338 | 04 |
| DELETE | `/api/mcp/oauth/flows/{flow_id}` | hermes_cli/web_routers/mcp.py:324 | 04 |
| GET | `/api/mcp/oauth/flows/{flow_id}` | hermes_cli/web_routers/mcp.py:312 | 04 |
| GET | `/api/mcp/servers` | hermes_cli/web_routers/mcp.py:94 | 04 |
| POST | `/api/mcp/servers` | hermes_cli/web_routers/mcp.py:110 | 04 |
| PUT | `/api/mcp/servers` | hermes_cli/web_routers/mcp.py:160 | 04 |
| DELETE | `/api/mcp/servers/{name}` | hermes_cli/web_routers/mcp.py:183 | 04 |
| POST | `/api/mcp/servers/{name}/auth` | hermes_cli/web_routers/mcp.py:254 | 04 |
| PUT | `/api/mcp/servers/{name}/enabled` | hermes_cli/web_routers/mcp.py:371 | 04 |
| POST | `/api/mcp/servers/{name}/test` | hermes_cli/web_routers/mcp.py:204 | 04 |
| GET | `/api/media` | hermes_cli/web_routers/files.py:558 | 03 |
| GET | `/api/media/proxy` | hermes_cli/web_routers/files.py:625 | 03 |
| GET | `/api/memory` | hermes_cli/web_routers/ops.py:516 | 05 |
| PUT | `/api/memory/provider` | hermes_cli/web_routers/ops.py:532 | 05 |
| GET | `/api/memory/providers/{name}/config` | hermes_cli/web_routers/memory_providers.py:499 | 04 |
| PUT | `/api/memory/providers/{name}/config` | hermes_cli/web_routers/memory_providers.py:543 | 04 |
| POST | `/api/memory/providers/{name}/setup` | hermes_cli/web_routers/memory_providers.py:520 | 04 |
| POST | `/api/memory/providers/{provider}/oauth/start` | hermes_cli/memory_oauth.py:51 | 05 |
| GET | `/api/memory/providers/{provider}/oauth/status` | hermes_cli/memory_oauth.py:65 | 05 |
| POST | `/api/memory/reset` | hermes_cli/web_routers/ops.py:553 | 05 |
| POST | `/api/messaging/catalog/{name}/install` | hermes_cli/web_routers/messaging.py:1033 | 03 |
| GET | `/api/messaging/platforms` | hermes_cli/web_routers/messaging.py:996 | 03 |
| GET | `/api/messaging/platforms/signature` | hermes_cli/web_routers/messaging.py:1020 | 03 |
| PUT | `/api/messaging/platforms/{platform_id}` | hermes_cli/web_routers/messaging.py:1088 | 03 |
| POST | `/api/messaging/platforms/{platform_id}/test` | hermes_cli/web_routers/messaging.py:1345 | 03 |
| GET | `/api/messaging/relay` | hermes_cli/web_routers/messaging_relay.py:44 | 03 |
| GET | `/api/messaging/relay/link/{code}` | hermes_cli/web_routers/messaging_relay.py:56 | 03 |
| DELETE | `/api/messaging/relay/{platform}/accounts/{platform_user_id}` | hermes_cli/web_routers/messaging_relay.py:61 | 03 |
| POST | `/api/messaging/relay/{platform}/link` | hermes_cli/web_routers/messaging_relay.py:50 | 03 |
| POST | `/api/messaging/telegram/onboarding/start` | hermes_cli/web_routers/messaging.py:884 | 03 |
| DELETE | `/api/messaging/telegram/onboarding/{pairing_id}` | hermes_cli/web_routers/messaging.py:986 | 03 |
| GET | `/api/messaging/telegram/onboarding/{pairing_id}` | hermes_cli/web_routers/messaging.py:907 | 03 |
| POST | `/api/messaging/telegram/onboarding/{pairing_id}/apply` | hermes_cli/web_routers/messaging.py:946 | 03 |
| POST | `/api/messaging/whatsapp/onboarding/start` | hermes_cli/web_routers/messaging.py:709 | 03 |
| DELETE | `/api/messaging/whatsapp/onboarding/{pairing_id}` | hermes_cli/web_routers/messaging.py:819 | 03 |
| GET | `/api/messaging/whatsapp/onboarding/{pairing_id}` | hermes_cli/web_routers/messaging.py:759 | 03 |
| POST | `/api/messaging/whatsapp/onboarding/{pairing_id}/apply` | hermes_cli/web_routers/messaging.py:768 | 03 |
| GET | `/api/model/auxiliary` | hermes_cli/web_routers/models.py:242 | 04 |
| GET | `/api/model/info` | hermes_cli/web_routers/models.py:113 | 04 |
| GET | `/api/model/moa` | hermes_cli/web_routers/models.py:296 | 04 |
| PUT | `/api/model/moa` | hermes_cli/web_routers/models.py:327 | 04 |
| GET | `/api/model/options` | hermes_cli/web_routers/models.py:161 | 04 |
| GET | `/api/model/recommended-default` | hermes_cli/web_routers/models.py:199 | 04 |
| POST | `/api/model/set` | hermes_cli/web_routers/models.py:400 | 04 |
| POST | `/api/ops/backup` | hermes_cli/web_routers/ops.py:601 | 05 |
| GET | `/api/ops/backup/chunk` | hermes_cli/web_routers/transfer.py:83 | 03 |
| GET | `/api/ops/backup/download` | hermes_cli/web_routers/ops.py:636 | 05 |
| GET | `/api/ops/checkpoints` | hermes_cli/web_routers/ops.py:839 | 05 |
| POST | `/api/ops/checkpoints/prune` | hermes_cli/web_routers/ops.py:869 | 05 |
| POST | `/api/ops/config-migrate` | hermes_cli/web_routers/status.py:955 | 05 |
| POST | `/api/ops/debug-share` | hermes_cli/web_routers/status.py:960 | 05 |
| POST | `/api/ops/doctor` | hermes_cli/web_routers/ops.py:581 | 05 |
| POST | `/api/ops/dump` | hermes_cli/web_routers/status.py:950 | 05 |
| DELETE | `/api/ops/hooks` | hermes_cli/web_routers/ops.py:804 | 05 |
| GET | `/api/ops/hooks` | hermes_cli/web_routers/ops.py:704 | 05 |
| POST | `/api/ops/hooks` | hermes_cli/web_routers/ops.py:753 | 05 |
| POST | `/api/ops/import` | hermes_cli/web_routers/ops.py:660 | 05 |
| POST | `/api/ops/import-upload` | hermes_cli/web_routers/ops.py:679 | 05 |
| POST | `/api/ops/prompt-size` | hermes_cli/web_routers/status.py:945 | 05 |
| POST | `/api/ops/security-audit` | hermes_cli/web_routers/ops.py:587 | 05 |
| POST | `/api/ops/transfer/chunk` | hermes_cli/web_routers/transfer.py:126 | 03 |
| POST | `/api/ops/transfer/restore` | hermes_cli/web_routers/transfer.py:154 | 03 |
| GET | `/api/pairing` | hermes_cli/web_routers/ops.py:84 | 01 |
| POST | `/api/pairing/approve` | hermes_cli/web_routers/ops.py:91 | 01 |
| POST | `/api/pairing/clear-pending` | hermes_cli/web_routers/ops.py:131 | 01 |
| POST | `/api/pairing/revoke` | hermes_cli/web_routers/ops.py:120 | 01 |
| DELETE, GET, PATCH, POST | `/api/peer/{path:path}` | hermes_cli/web_routers/peer.py:277 | 01 |
| GET | `/api/plugins/hermes-achievements/achievements` | plugins/hermes-achievements/dashboard/plugin_api.py:855 | 05 |
| GET | `/api/plugins/hermes-achievements/recent-unlocks` | plugins/hermes-achievements/dashboard/plugin_api.py:869 | 05 |
| POST | `/api/plugins/hermes-achievements/rescan` | plugins/hermes-achievements/dashboard/plugin_api.py:886 | 05 |
| POST | `/api/plugins/hermes-achievements/reset-state` | plugins/hermes-achievements/dashboard/plugin_api.py:891 | 05 |
| GET | `/api/plugins/hermes-achievements/scan-status` | plugins/hermes-achievements/dashboard/plugin_api.py:864 | 05 |
| GET | `/api/plugins/hermes-achievements/sessions/{session_id}/badges` | plugins/hermes-achievements/dashboard/plugin_api.py:875 | 05 |
| GET | `/api/plugins/kanban/assignees` | plugins/kanban/dashboard/plugin_api.py:1245 | 05 |
| DELETE | `/api/plugins/kanban/attachments/{attachment_id}` | plugins/kanban/dashboard/plugin_api.py:521 | 05 |
| GET | `/api/plugins/kanban/attachments/{attachment_id}` | plugins/kanban/dashboard/plugin_api.py:503 | 05 |
| GET | `/api/plugins/kanban/board` | plugins/kanban/dashboard/plugin_api.py:357 | 05 |
| GET | `/api/plugins/kanban/boards` | plugins/kanban/dashboard/plugin_api.py:1409 | 05 |
| POST | `/api/plugins/kanban/boards` | plugins/kanban/dashboard/plugin_api.py:1438 | 05 |
| POST | `/api/plugins/kanban/boards/import` | plugins/kanban/dashboard/plugin_api.py:1518 | 05 |
| DELETE | `/api/plugins/kanban/boards/{slug}` | plugins/kanban/dashboard/plugin_api.py:1478 | 05 |
| PATCH | `/api/plugins/kanban/boards/{slug}` | plugins/kanban/dashboard/plugin_api.py:1455 | 05 |
| POST | `/api/plugins/kanban/boards/{slug}/export` | plugins/kanban/dashboard/plugin_api.py:1500 | 05 |
| POST | `/api/plugins/kanban/boards/{slug}/switch` | plugins/kanban/dashboard/plugin_api.py:1532 | 05 |
| GET | `/api/plugins/kanban/config` | plugins/kanban/dashboard/plugin_api.py:1147 | 05 |
| GET | `/api/plugins/kanban/diagnostics` | plugins/kanban/dashboard/plugin_api.py:880 | 05 |
| POST | `/api/plugins/kanban/dispatch` | plugins/kanban/dashboard/plugin_api.py:1267 | 05 |
| POST | `/api/plugins/kanban/estimate` | plugins/kanban/dashboard/plugin_api.py:1069 | 05 |
| WS | `/api/plugins/kanban/events` | plugins/kanban/dashboard/plugin_api.py:1800 | 05 |
| GET | `/api/plugins/kanban/home-channels` | plugins/kanban/dashboard/plugin_api.py:1194 | 05 |
| DELETE | `/api/plugins/kanban/links` | plugins/kanban/dashboard/plugin_api.py:822 | 05 |
| POST | `/api/plugins/kanban/links` | plugins/kanban/dashboard/plugin_api.py:815 | 05 |
| GET | `/api/plugins/kanban/model-options` | plugins/kanban/dashboard/plugin_api.py:1278 | 05 |
| GET | `/api/plugins/kanban/orchestration` | plugins/kanban/dashboard/plugin_api.py:1631 | 05 |
| PUT | `/api/plugins/kanban/orchestration` | plugins/kanban/dashboard/plugin_api.py:1673 | 05 |
| GET | `/api/plugins/kanban/profiles` | plugins/kanban/dashboard/plugin_api.py:1551 | 05 |
| PATCH | `/api/plugins/kanban/profiles/{profile_name}` | plugins/kanban/dashboard/plugin_api.py:1565 | 05 |
| POST | `/api/plugins/kanban/profiles/{profile_name}/describe-auto` | plugins/kanban/dashboard/plugin_api.py:1584 | 05 |
| GET | `/api/plugins/kanban/projects` | plugins/kanban/dashboard/plugin_api.py:1396 | 05 |
| GET | `/api/plugins/kanban/runs/{run_id}` | plugins/kanban/dashboard/plugin_api.py:934 | 05 |
| GET | `/api/plugins/kanban/runs/{run_id}/inspect` | plugins/kanban/dashboard/plugin_api.py:941 | 05 |
| POST | `/api/plugins/kanban/runs/{run_id}/terminate` | plugins/kanban/dashboard/plugin_api.py:983 | 05 |
| GET | `/api/plugins/kanban/stats` | plugins/kanban/dashboard/plugin_api.py:1238 | 05 |
| POST | `/api/plugins/kanban/tasks` | plugins/kanban/dashboard/plugin_api.py:433 | 05 |
| POST | `/api/plugins/kanban/tasks/bulk` | plugins/kanban/dashboard/plugin_api.py:856 | 05 |
| DELETE | `/api/plugins/kanban/tasks/{task_id}` | plugins/kanban/dashboard/plugin_api.py:717 | 05 |
| GET | `/api/plugins/kanban/tasks/{task_id}` | plugins/kanban/dashboard/plugin_api.py:377 | 05 |
| PATCH | `/api/plugins/kanban/tasks/{task_id}` | plugins/kanban/dashboard/plugin_api.py:690 | 05 |
| GET | `/api/plugins/kanban/tasks/{task_id}/attachments` | plugins/kanban/dashboard/plugin_api.py:462 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/attachments` | plugins/kanban/dashboard/plugin_api.py:469 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/comments` | plugins/kanban/dashboard/plugin_api.py:800 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/decompose` | plugins/kanban/dashboard/plugin_api.py:1600 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/estimate` | plugins/kanban/dashboard/plugin_api.py:1075 | 05 |
| DELETE | `/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}` | plugins/kanban/dashboard/plugin_api.py:1226 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}` | plugins/kanban/dashboard/plugin_api.py:1209 | 05 |
| GET | `/api/plugins/kanban/tasks/{task_id}/log` | plugins/kanban/dashboard/plugin_api.py:1253 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/reassign` | plugins/kanban/dashboard/plugin_api.py:1037 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/reclaim` | plugins/kanban/dashboard/plugin_api.py:1006 | 05 |
| POST | `/api/plugins/kanban/tasks/{task_id}/specify` | plugins/kanban/dashboard/plugin_api.py:1023 | 05 |
| GET | `/api/plugins/kanban/workers/active` | plugins/kanban/dashboard/plugin_api.py:918 | 05 |
| GET | `/api/plugins/kanban/workflow` | plugins/kanban/dashboard/plugin_api.py:1623 | 05 |
| GET, POST, PUT, PATCH, DELETE, OPTIONS, HEAD | `/api/plugins/{name}/{path:path}` (fallback: hot-mounts a plugin enabled after start, else 404) | hermes_cli/web_server_dashboard.py:1351 | 05 |
| GET | `/api/portal` | hermes_cli/web_routers/status.py:884 | 01 |
| GET | `/api/profiles` | hermes_cli/web_routers/profiles.py:760 | 04 |
| POST | `/api/profiles` | hermes_cli/web_routers/profiles.py:765 | 04 |
| GET | `/api/profiles/active` | hermes_cli/web_routers/profiles.py:812 | 04 |
| POST | `/api/profiles/active` | hermes_cli/web_routers/profiles.py:833 | 04 |
| POST | `/api/profiles/import` | hermes_cli/web_routers/profiles.py:1043 | 04 |
| GET | `/api/profiles/projects/tree` | hermes_cli/web_routers/profiles.py:669 | 04 |
| GET | `/api/profiles/sessions` | hermes_cli/web_routers/profiles.py:397 | 04 |
| POST | `/api/profiles/sessions/pull-requests` | hermes_cli/web_routers/profiles.py:722 | 04 |
| GET | `/api/profiles/sessions/sidebar` | hermes_cli/web_routers/profiles.py:469 | 04 |
| DELETE | `/api/profiles/{name}` | hermes_cli/web_routers/profiles.py:906 | 04 |
| PATCH | `/api/profiles/{name}` | hermes_cli/web_routers/profiles.py:887 | 04 |
| POST | `/api/profiles/{name}/describe-auto` | hermes_cli/web_routers/profiles.py:994 | 04 |
| PUT | `/api/profiles/{name}/description` | hermes_cli/web_routers/profiles.py:964 | 04 |
| GET | `/api/profiles/{name}/desktop-overlay` | hermes_cli/web_routers/profiles.py:1072 | 04 |
| POST | `/api/profiles/{name}/export` | hermes_cli/web_routers/profiles.py:1025 | 04 |
| PUT | `/api/profiles/{name}/model` | hermes_cli/web_routers/profiles.py:978 | 04 |
| POST | `/api/profiles/{name}/open-terminal` | hermes_cli/web_routers/profiles.py:865 | 04 |
| GET | `/api/profiles/{name}/setup-command` | hermes_cli/web_routers/profiles.py:844 | 04 |
| GET | `/api/profiles/{name}/soul` | hermes_cli/web_routers/profiles.py:927 | 04 |
| PUT | `/api/profiles/{name}/soul` | hermes_cli/web_routers/profiles.py:942 | 04 |
| GET | `/api/providers/custom-endpoints` | hermes_cli/web_routers/config_env.py:847 | 04 |
| POST | `/api/providers/custom-endpoints` | hermes_cli/web_routers/config_env.py:860 | 04 |
| POST | `/api/providers/custom-endpoints/validate` | hermes_cli/web_routers/config_env.py:980 | 04 |
| DELETE | `/api/providers/custom-endpoints/{endpoint_id}` | hermes_cli/web_routers/config_env.py:948 | 04 |
| POST | `/api/providers/custom-endpoints/{endpoint_id}/activate` | hermes_cli/web_routers/config_env.py:894 | 04 |
| GET | `/api/providers/oauth` | hermes_cli/web_routers/oauth.py:718 | 04 |
| GET | `/api/providers/oauth/nous/handoff` | hermes_cli/web_routers/oauth.py:956 | 04 |
| DELETE | `/api/providers/oauth/sessions/{session_id}` | hermes_cli/web_routers/oauth.py:975 | 04 |
| DELETE | `/api/providers/oauth/{provider_id}` | hermes_cli/web_routers/oauth.py:774 | 04 |
| GET | `/api/providers/oauth/{provider_id}/poll/{session_id}` | hermes_cli/web_routers/oauth.py:921 | 04 |
| POST | `/api/providers/oauth/{provider_id}/start` | hermes_cli/web_routers/oauth.py:841 | 04 |
| POST | `/api/providers/oauth/{provider_id}/submit` | hermes_cli/web_routers/oauth.py:896 | 04 |
| POST | `/api/providers/validate` | hermes_cli/web_routers/config_env.py:1125 | 04 |
| WS | `/api/pty` | hermes_cli/web_routers/chat_ws.py:475 | 02 |
| WS | `/api/pub` | hermes_cli/web_routers/chat_ws.py:728 | 02 |
| GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS | `/api/relay/{connection_id}/{path:path}` | hermes_cli/web_routers/webapp_relay_proxy.py:189 | 05 |
| WS | `/api/relay/{connection_id}/{path:path}` | hermes_cli/web_routers/webapp_relay_proxy.py:293 | 05 |
| GET | `/api/sessions` | hermes_cli/web_routers/sessions.py:205 | 03 |
| POST | `/api/sessions/bulk-delete` | hermes_cli/web_routers/sessions.py:499 | 03 |
| DELETE | `/api/sessions/empty` | hermes_cli/web_routers/sessions.py:563 | 03 |
| GET | `/api/sessions/empty/count` | hermes_cli/web_routers/sessions.py:555 | 03 |
| POST | `/api/sessions/import` | hermes_cli/web_routers/sessions.py:536 | 03 |
| POST | `/api/sessions/owner-backfill` | hermes_cli/web_routers/sessions.py:960 | 03 |
| POST | `/api/sessions/prune` | hermes_cli/web_routers/sessions.py:1046 | 03 |
| GET | `/api/sessions/search` | hermes_cli/web_routers/sessions.py:314 | 03 |
| GET | `/api/sessions/stats` | hermes_cli/web_routers/sessions.py:589 | 03 |
| DELETE | `/api/sessions/{session_id}` | hermes_cli/web_routers/sessions.py:916 | 03 |
| GET | `/api/sessions/{session_id}` | hermes_cli/web_routers/sessions.py:613 | 03 |
| PATCH | `/api/sessions/{session_id}` | hermes_cli/web_routers/sessions.py:996 | 03 |
| GET | `/api/sessions/{session_id}/export` | hermes_cli/web_routers/sessions.py:1011 | 03 |
| GET | `/api/sessions/{session_id}/latest-descendant` | hermes_cli/web_routers/sessions.py:659 | 03 |
| GET | `/api/sessions/{session_id}/messages` | hermes_cli/web_routers/sessions.py:803 | 03 |
| GET | `/api/sessions/{session_id}/messages/around` | hermes_cli/web_routers/sessions.py:891 | 03 |
| GET | `/api/sessions/{session_id}/mutation-snapshot` | hermes_cli/web_routers/sessions.py:640 | 03 |
| GET | `/api/sessions/{session_id}/timeline` | hermes_cli/web_routers/sessions.py:866 | 03 |
| GET | `/api/shared-metrics/consent` | hermes_cli/web_routers/shared_metrics.py:34 | 05 |
| PUT | `/api/shared-metrics/consent` | hermes_cli/web_routers/shared_metrics.py:39 | 05 |
| GET | `/api/skills` | hermes_cli/web_routers/skills.py:360 | 04 |
| POST | `/api/skills` | hermes_cli/web_routers/skills.py:474 | 04 |
| GET | `/api/skills/content` | hermes_cli/web_routers/skills.py:453 | 04 |
| PUT | `/api/skills/content` | hermes_cli/web_routers/skills.py:489 | 04 |
| POST | `/api/skills/hub/install` | hermes_cli/web_routers/skills.py:96 | 04 |
| GET | `/api/skills/hub/official` | hermes_cli/web_routers/skills.py:141 | 04 |
| GET | `/api/skills/hub/preview` | hermes_cli/web_routers/skills.py:245 | 04 |
| GET | `/api/skills/hub/scan` | hermes_cli/web_routers/skills.py:283 | 04 |
| GET | `/api/skills/hub/search` | hermes_cli/web_routers/skills.py:203 | 04 |
| GET | `/api/skills/hub/sources` | hermes_cli/web_routers/skills.py:165 | 04 |
| POST | `/api/skills/hub/uninstall` | hermes_cli/web_routers/skills.py:106 | 04 |
| POST | `/api/skills/hub/update` | hermes_cli/web_routers/skills.py:116 | 04 |
| GET | `/api/skills/hub/updates` | hermes_cli/web_routers/skills.py:124 | 04 |
| PUT | `/api/skills/lock` | hermes_cli/web_routers/skills.py:412 | 04 |
| PUT | `/api/skills/toggle` | hermes_cli/web_routers/skills.py:435 | 04 |
| GET | `/api/ssh/ownership` | hermes_cli/web_routers/status.py:114 | 01 |
| GET | `/api/status` | hermes_cli/web_routers/status.py:591 | 01 |
| GET | `/api/system/stats` | hermes_cli/web_routers/status.py:720 | 01 |
| POST | `/api/tools/computer-use/permissions/grant` | hermes_cli/web_routers/tools.py:706 | 04 |
| GET | `/api/tools/computer-use/status` | hermes_cli/web_routers/tools.py:697 | 04 |
| PUT | `/api/tools/terminal/backend` | hermes_cli/web_routers/tools.py:673 | 04 |
| GET | `/api/tools/terminal/backends` | hermes_cli/web_routers/tools.py:646 | 04 |
| GET | `/api/tools/toolsets` | hermes_cli/web_routers/tools.py:224 | 04 |
| PUT | `/api/tools/toolsets/{name}` | hermes_cli/web_routers/tools.py:274 | 04 |
| GET | `/api/tools/toolsets/{name}/config` | hermes_cli/web_routers/tools.py:339 | 04 |
| PUT | `/api/tools/toolsets/{name}/env` | hermes_cli/web_routers/tools.py:582 | 04 |
| PUT | `/api/tools/toolsets/{name}/model` | hermes_cli/web_routers/tools.py:465 | 04 |
| GET | `/api/tools/toolsets/{name}/models` | hermes_cli/web_routers/tools.py:425 | 04 |
| POST | `/api/tools/toolsets/{name}/post-setup` | hermes_cli/web_routers/tools.py:622 | 04 |
| PUT | `/api/tools/toolsets/{name}/provider` | hermes_cli/web_routers/tools.py:497 | 04 |
| GET | `/api/ui-preferences` | hermes_cli/web_routers/ui_preferences.py:30 | 04 |
| PATCH | `/api/ui-preferences` | hermes_cli/web_routers/ui_preferences.py:38 | 04 |
| POST | `/api/webapp-access/restart` | hermes_cli/web_routers/webapp_access.py:252 | 01 |
| POST | `/api/webapp-access/start` | hermes_cli/web_routers/webapp_access.py:198 | 01 |
| GET | `/api/webapp-access/status` | hermes_cli/web_routers/webapp_access.py:172 | 01 |
| POST | `/api/webapp-access/stop` | hermes_cli/web_routers/webapp_access.py:238 | 01 |
| POST | `/api/webapp/socket-ticket` | hermes_cli/web_routers/webapp.py:228 | 05 |
| POST | `/api/webapp/window-ticket` | hermes_cli/web_routers/webapp.py:155 | 05 |
| GET | `/api/webhooks` | hermes_cli/web_routers/ops.py:159 | 05 |
| POST | `/api/webhooks` | hermes_cli/web_routers/ops.py:207 | 05 |
| POST | `/api/webhooks/enable` | hermes_cli/web_routers/ops.py:177 | 05 |
| DELETE | `/api/webhooks/{name}` | hermes_cli/web_routers/ops.py:272 | 05 |
| PUT | `/api/webhooks/{name}/enabled` | hermes_cli/web_routers/ops.py:288 | 05 |
| WS | `/api/ws` | hermes_cli/web_routers/chat_ws.py:650 | 02 |
| MOUNT | `/assets` (ASGI mount (StaticFiles of the built SPA)) | hermes_cli/web_server_dashboard.py:294 | 05 |
| GET | `/assets/webapp-guest.html` | hermes_cli/webapp_previews.py:125 | 05 |
| GET | `/assets/webapp-preview.html` | hermes_cli/webapp_previews.py:116 | 05 |
| GET | `/assets/webapp-preview.js` | hermes_cli/webapp_previews.py:134 | 05 |
| GET | `/assets/{filename}.css` | hermes_cli/web_server_dashboard.py:258 | 05 |
| GET | `/auth/callback` | hermes_cli/dashboard_auth/routes.py:433 | 01 |
| GET | `/auth/login` | hermes_cli/dashboard_auth/routes.py:301 | 01 |
| POST | `/auth/logout` | hermes_cli/dashboard_auth/routes.py:592 | 01 |
| GET | `/auth/native/authorize` | hermes_cli/dashboard_auth/routes.py:380 | 01 |
| POST | `/auth/native/refresh` | hermes_cli/dashboard_auth/routes.py:703 | 01 |
| POST | `/auth/native/token` | hermes_cli/dashboard_auth/routes.py:682 | 01 |
| POST | `/auth/password-login` | hermes_cli/dashboard_auth/routes.py:542 | 01 |
| GET | `/dashboard-plugins/@{profile}/{plugin_name}/{file_path:path}` | hermes_cli/web_routers/dashboard_ui.py:401 | 05 |
| GET | `/dashboard-plugins/{plugin_name}/{file_path:path}` | hermes_cli/web_routers/dashboard_ui.py:408 | 05 |
| GET | `/login` | hermes_cli/dashboard_auth/routes.py:272 | 01 |
| GET | `/webapp/gateway-connections/oauth/callback` | hermes_cli/web_routers/gateway_connections_reach.py:110 | 01 |
| GET | `/webapp/launch` | hermes_cli/web_routers/webapp.py:338 | 05 |
| GET | `/webapp/window` | hermes_cli/web_routers/webapp.py:403 | 05 |
| POST | `/webapp/window-session` | hermes_cli/web_routers/webapp.py:254 | 05 |
| GET | `/{full_path:path}` (only when HERMES_SERVE_HEADLESS=1 (replaces the SPA routes)) | hermes_cli/web_server_dashboard.py:154 | 05 |
| GET | `/{full_path:path}` (SPA catch-all (not registered in headless mode)) | hermes_cli/web_server_dashboard.py:296 | 05 |

## Open items in this file

Everything marked `UNVERIFIED` above, in one place:

1. Cron job `last_status` value set (`cron/jobs.py:2451` not traced).
2. `POST /api/cron/jobs/{job_id}/trigger` — whether the request always blocks until the run ends when the run is handed to an external worker (`cron/scheduler.py` `_launch_external_cron_worker`).
3. Kanban `POST /boards/import` — tail of the result object (`hermes_cli/kanban_transfer.py:354`).
4. Kanban `GET /model-options` — element shape of each provider's `models` list (`hermes_cli/inventory.build_models_payload`; see 04).
5. `GET /api/gateway/migrate/plan` and the four `/api/gateway/migrate/backends/*` bodies (helper views not traced; all skip).
6. `GET /api/hermes/update/receipt` — receipt and summary fields.
7. `GET /api/analytics/usage` — shapes of `by_task`, `totals`, `skills`, `tools`; `GET /api/analytics/models` — the per-model counter key list (`_MODEL_CARD_KEYS`).
8. `GET /api/delegation/routing` — full field list of a backend row; status code of a managed-install refusal on `PUT /api/delegation/backend`.
9. `GET /api/memory` — provider status row shape (see 04); memory OAuth start/status bodies (provider-defined).
10. `POST /api/webhooks` — name of the one-time secret field in the create response.
11. `GET /api/learning/graph` and the learning node read/edit/delete result shapes.
12. Git review response shapes (whole family is skip).
13. Agent-plugin install/update result objects; plugin catalog and auto-update shapes (all skip).
14. Achievements payload shapes (skip).
15. `GET /api/pairing` row shapes (owner 01).
