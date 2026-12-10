# 03 — Sessions, messaging, files, media

Source of truth: `refs/hermes-agent` at tag `v0.23.5`, commit `a428f534`. Server paths below are relative to `refs/hermes-agent/`.

## Summary

- **Sessions are read over REST and written mostly over the WebSocket.** REST lists sessions, returns one session row, and pages a stored transcript. There is **no REST route to create a session, send a prompt, or branch/fork**: those are JSON-RPC methods on `/api/ws` (`session.create`, `session.resume`, `prompt.submit`, `session.branch`; see `02-chat-streaming.md`). REST does cover rename, pin, archive, hide, mark read/unread (one `PATCH`) and delete.
- **Every REST session write is fenced.** `PATCH` and `DELETE /api/sessions/{id}` need a client-made `request_id` plus the row's current `runtime_revision` (and for delete, `runtime_generation`), read first from `GET /api/sessions/{id}/mutation-snapshot`. Without them the server answers `409`.
- **There is no per-session "usage" endpoint.** Token counts and cost are columns of the session row (`GET /api/sessions/{id}` and every list row). Live usage arrives as the `session.usage` WebSocket event (file 02).
- **`/api/messaging/*` is channel configuration, not chat.** It sets up Telegram, WhatsApp and the other gateway platforms. Conversations that happened on those platforms are ordinary sessions: they appear in `/api/sessions` with `source` set to the platform id (`telegram`, `bluebubbles` for iMessage, ...).
- **Files have three families.** `/api/fs/*` reads paths the agent names (workspace files, staged attachments, generated media) and is what a chat client needs. `/api/files/*` is the dashboard's "Files" tab (a managed file browser with upload/delete). `/api/media*` returns images as base64 data URLs from a short allowlist of folders or CDNs.
- **A photo can be attached over the WebSocket** (`image.attach_bytes`). The REST alternative `POST /api/chat/image-upload` exists on the stock dashboard; `POST /api/chat/file-upload` and `POST /api/files/ticket` do **not** (they answer 404 on the `dashboard` surface).
- Audio (`/api/audio/*`) supplies Android dictation, read-aloud and live voice. The [native coverage matrix](native-coverage.md) links the Android implementations.

Auth for every route in this file: the dashboard session, as defined in `01-auth-connection.md` (loopback/no gate: header `X-Hermes-Session-Token: <token>` or the legacy `Authorization: Bearer <token>`, `hermes_cli/web_server.py:302`; behind the sign-in gate: the session cookie). Per-route exceptions are stated in the entry. Errors are FastAPI's `{"detail": <string or object>}` unless stated.

Common query parameter: `profile` (string, optional). Omitted, empty or `current` means the profile the dashboard process serves. A named profile opens that profile's own `state.db`. Destructive routes reject an omitted `profile` with `400` when the process hosts more than one profile (`hermes_cli/web_routers/_common.py:65`, `destructive_profile`).

## Endpoint table

71 routes. Priority scale as in `README.md`.

### Sessions

| Method | Path | Priority |
|---|---|---|
| GET | `/api/sessions` | P0 |
| GET | `/api/sessions/{session_id}/messages` | P0 |
| GET | `/api/profiles/sessions` | P1 |
| GET | `/api/sessions/search` | P1 |
| GET | `/api/sessions/{session_id}` | P1 |
| GET | `/api/sessions/{session_id}/mutation-snapshot` | P1 |
| PATCH | `/api/sessions/{session_id}` | P1 |
| DELETE | `/api/sessions/{session_id}` | P1 |
| GET | `/api/sessions/{session_id}/messages/around` | P1 |
| GET | `/api/sessions/{session_id}/timeline` | P2 |
| GET | `/api/sessions/{session_id}/latest-descendant` | P2 |
| GET | `/api/sessions/{session_id}/export` | P2 |
| GET | `/api/sessions/stats` | P2 |
| POST | `/api/sessions/bulk-delete` | P2 |
| GET | `/api/profiles/sessions/sidebar` | P2 |
| POST | `/api/sessions/import` | skip |
| GET | `/api/sessions/empty/count` | skip |
| DELETE | `/api/sessions/empty` | skip |
| POST | `/api/sessions/prune` | skip |
| POST | `/api/sessions/owner-backfill` | skip |

### Messaging (channel setup)

| Method | Path | Priority |
|---|---|---|
| GET | `/api/messaging/platforms` | P2 |
| GET | `/api/messaging/platforms/signature` | skip |
| PUT | `/api/messaging/platforms/{platform_id}` | skip |
| POST | `/api/messaging/platforms/{platform_id}/test` | skip |
| POST | `/api/messaging/catalog/{name}/install` | skip |
| POST | `/api/messaging/telegram/onboarding/start` | skip |
| GET | `/api/messaging/telegram/onboarding/{pairing_id}` | skip |
| POST | `/api/messaging/telegram/onboarding/{pairing_id}/apply` | skip |
| DELETE | `/api/messaging/telegram/onboarding/{pairing_id}` | skip |
| POST | `/api/messaging/whatsapp/onboarding/start` | skip |
| GET | `/api/messaging/whatsapp/onboarding/{pairing_id}` | skip |
| POST | `/api/messaging/whatsapp/onboarding/{pairing_id}/apply` | skip |
| DELETE | `/api/messaging/whatsapp/onboarding/{pairing_id}` | skip |
| GET | `/api/messaging/relay` | skip |
| POST | `/api/messaging/relay/{platform}/link` | skip |
| GET | `/api/messaging/relay/link/{code}` | skip |
| DELETE | `/api/messaging/relay/{platform}/accounts/{platform_user_id}` | skip |

### Files, uploads, media

| Method | Path | Priority |
|---|---|---|
| POST | `/api/chat/image-upload` | P1 |
| GET | `/api/fs/read-data-url` | P1 |
| GET, HEAD | `/api/fs/download` | P1 |
| GET | `/api/fs/list` | P2 |
| GET | `/api/fs/read-text` | P2 |
| GET | `/api/fs/default-cwd` | P2 |
| POST | `/api/fs/rename` (1.0.0) | P2 |
| GET | `/api/chat/workspaces` | P2 |
| GET | `/api/media` | P2 |
| GET | `/api/media/proxy` | P2 |
| GET | `/api/files` | P2 |
| GET | `/api/files/read` | P2 |
| GET | `/api/files/download` | P2 |
| GET, HEAD | `/api/files/stream` | P2 |
| POST | `/api/chat/file-upload` | Webapp attachment staging |
| POST | `/api/files/ticket` | skip |
| POST | `/api/files/upload` | skip |
| POST | `/api/files/upload-stream` | skip |
| POST | `/api/files/mkdir` | skip |
| DELETE | `/api/files` | skip |
| POST | `/api/fs/write-text` | skip |
| GET | `/api/fs/git-root` | skip |

### Backup transfer (`transfer.py`)

| Method | Path | Priority |
|---|---|---|
| GET | `/api/ops/backup/chunk` | skip |
| POST | `/api/ops/transfer/chunk` | skip |
| POST | `/api/ops/transfer/restore` | skip |

### Audio (`audio.py`)

| Method | Path | Priority |
|---|---|---|
| POST | `/api/audio/transcribe` | P2 |
| GET | `/api/audio/voice-config` | P2 |
| GET | `/api/audio/voice-live/status` | P2 |
| POST | `/api/audio/voice-live/session` | P2 |
| GET | `/api/audio/elevenlabs/voices` | P2 |
| POST | `/api/audio/speak` | P2 |
| POST | `/api/audio/tts-lease` | skip |
| POST | `/api/audio/stt-lease` | skip |
| WS | `/api/audio/transcribe-stream` | P2 |
| WS | `/api/audio/speak-stream` | P2 |

Source lines in `hermes_cli/web_routers/audio.py`: 89, 152, 183, 193, 223, 298, 355, 492, 527, 610. Android uses Dashboard speech streams with HTTP fallback and Dashboard WebRTC signaling for live voice. See the [Voice screen notes](../features/chat-controls.md#the-voice-screen) and the [Android workflows](mobile-parity.md#android-workflows).

Count by priority: **P0 2, P1 10, P2 25, skip 34**.

---

## Shared shapes

### Session row

Built by `SessionListEntry.as_list_row()` (`persistence/conversation/sessions.py:564`) for lists and `SessionRecord.as_session_row()` (`:470`) for the detail route, from the column list `SESSION_ROW_COLUMNS` (`:151`). All times are Unix epoch **seconds as floats**.

Identity and origin:

| Field | Type | Notes |
|---|---|---|
| `id` | string | Stored session id. For a conversation that was auto-compressed, a list row carries the id of the newest segment (the "tip"). |
| `source` | string | Where the session came from: `desktop` or `tui` for WebSocket chats (`tui_gateway/agent_factory.py:29`: an explicit `source` param wins, else the server's env decides), `cli`, `cron`, `subagent`, `kanban`, `tool`, `oneshot`, `api_server`, `webhook`, or a messaging platform id (`telegram`, `discord`, `whatsapp`, `slack`, `signal`, `bluebubbles`, `matrix`, `email`, `sms`, ...; `gateway/config.py:238` plus plugin platforms under `plugins/platforms/`). |
| `created_source` | string or null | Surface that created the row. |
| `user_id`, `chat_id`, `chat_type`, `thread_id`, `display_name`, `session_key` | string or null | Set on messaging sessions. `chat_type` is `dm`, `group`, `channel` or `thread`. |
| `origin_json` | string or null | JSON **text** (not an object) describing the messaging origin. UNVERIFIED exact keys: believed to be `SessionSource.to_dict()` (`gateway/session.py:141`: `platform`, `chat_id`, `chat_name`, `chat_type`, `user_id`, `user_name`, `thread_id`, ...); the write path into the column was not traced. |
| `parent_session_id` | string or null | Parent for compression continuations, branches, resets and subagents. |
| `_branched_from`, `_reset_from` | string | Present only when the row is a branch or a reset child. |
| `profile` | string | Added by the route: owning profile name. |
| `is_default_profile` | bool | Added by the route. |
| `profile_name`, `transport_profile` | string or null | Stored owner stamp; may be null on old rows. Prefer `profile`. |

Display:

| Field | Type | Notes |
|---|---|---|
| `title` | string or null | Max 100 chars. Null until titled. |
| `title_source` | string or null | `derived`, `llm` or `user`. |
| `preview` | string | List rows only. Start of the first user turn; `""` when none. Use as the title fallback. |
| `model` | string or null | |
| `cwd`, `git_branch`, `git_repo_root` | string or null | Working folder of the chat. |
| `started_at` | float | |
| `ended_at` | float or null | Null while open. |
| `end_reason` | string or null | e.g. `compression`. |
| `last_active` | float or null | List rows only. Latest activity across the compression chain. Sort key for `order=recent`. |
| `last_activity_at`, `last_activity_description`, `last_activity_provenance` | float/string or null | |
| `is_active` | bool | Added by list routes: `ended_at` is null and `last_active` is under 300 s old (`sessions.py:141`). A heuristic, not "a turn is running"; the live truth is `running` on the WebSocket. |
| `message_count`, `tool_call_count` | int | |
| `unread` | bool | List rows only. |
| `last_read_at` | float or null | |
| `archived`, `pinned` | bool in list rows; **0/1 int in `GET /api/sessions/{id}`** | The list routes convert these two flags to booleans; the detail route does not. |
| `auto_archived`, `hidden`, `expiry_finalized` | 0/1 int everywhere | Not converted. |
| `_lineage_root_id`, `_lineage_ids`, `continuation_kind` | string, string[], `"compression"` | List rows only, present when the row stands for a compression chain. `_lineage_ids` are the other ids the same conversation has had; treat them as aliases of `id`. |

Usage and cost (this is the per-session usage record):

| Field | Type |
|---|---|
| `input_tokens`, `output_tokens`, `cache_read_tokens`, `cache_write_tokens`, `reasoning_tokens`, `api_call_count` | int |
| `estimated_cost_usd`, `actual_cost_usd` | float or null |
| `billing_provider`, `billing_base_url`, `billing_mode`, `cost_status`, `cost_source`, `pricing_version` | string or null |

Write fencing:

| Field | Type | Notes |
|---|---|---|
| `runtime_revision` | int | Bumped by every committed mutation. Send as `expected_revision`. |
| `runtime_generation` | int | Send as `expected_generation`. |
| `transcript_revision` | int | Bumps when stored messages change. |

Other columns present but not needed by a chat client: `handoff_state`, `handoff_platform`, `handoff_error`, `compression_*` (six fields), `rewind_count`, `tool_names`, `prompt_cache_clock`. Heavy columns: `system_prompt` and `model_config` are removed from list rows unless `full=true` (`hermes_cli/web_server_gateway.py:788`); `system_prompt_hash` and `git_metadata_generation` are also absent from compact list rows. The detail route returns all of them, including the full system prompt.

### Stored message row

`GET /api/sessions/{id}/messages` and `.../messages/around` return `TranscriptRow.as_wire_row()` (`persistence/conversation/messages.py:874`, key list at `:832`) passed through `_project_for_display` (`hermes_cli/web_routers/sessions.py:729`).

| Field | Type | Notes |
|---|---|---|
| `id` | int | SQLite row id. Durable; use as the message key and for dedup when paging. |
| `session_id` | string | The segment the row lives in. With compression this differs between rows of one response. |
| `role` | string | `user`, `assistant`, `tool`, `system`. |
| `content` | string, array, object or null | See "Content" below. |
| `timestamp` | float | Unix seconds. |
| `tool_calls` | array or null | Assistant rows. OpenAI function-call shape: `[{"id": string, "type": "function", "function": {"name": string, "arguments": string}}]`, where `arguments` is JSON **text** (parsed with `json.loads` at `sessions.py:683`). UNVERIFIED: extra provider-specific keys on each call. |
| `tool_call_id` | string or null | Tool rows: the `id` of the call this row answers. |
| `tool_name` | string or null | Tool rows. |
| `tool_call_labels` | object | Added by the route, only when non-empty: `{call_id: [{kind, app, action, emoji, text, name, preview}]}` for connector/bridge tools (`sessions.py:670`, `tools/tool_labels.py:56`). Human label for the tool row. |
| `reasoning` | string or null | Assistant thinking text. |
| `reasoning_content` | string or null | Provider variant of the same. |
| `reasoning_details`, `codex_reasoning_items`, `codex_message_items` | string (JSON text) or null | Provider sidecars. UNVERIFIED inner structure; do not render directly. |
| `finish_reason` | string or null | `error`, `agent_error`, `content_filter` mark a failed turn. |
| `token_count` | int or null | |
| `display_kind` | string or null | Display typing, see below. |
| `display_content` | string | Added by the route on some rows. **When present, render this instead of `content`.** |
| `display_metadata` | object or null | Decoded JSON. UNVERIFIED full key set; seen: `title_preview`, `notification_category`, `commentary_withheld`. |
| `display_commentary` | string[] | Added by the route on Codex assistant rows: interim commentary to show as separate assistant text (`agent/history_commentary.py:118`). |
| `display_reasoning` | string | Added with `display_commentary`: `reasoning` with that commentary removed. Prefer over `reasoning` when present. |
| `active` | 0/1 | 1 = part of the live context. |
| `compacted` | 0/1 | 1 = archived by compression, still shown as history when `include_compacted=true`. (`active=0, compacted=0` = rewound; the two message routes never return rewound rows.) |
| `_compressed_summary` | `true` | Present only on a compression summary row. |
| `observed` | 0/1 | UNVERIFIED semantics. |
| `platform_message_id`, `message_uid`, `absorbed_message_uids`, `tool_call_uids`, `tool_call_uid`, `effect_disposition`, `api_content` | string or null | Internal identity/replay columns. UNVERIFIED semantics; ignore. |

**Content.** Stored as the model payload:

- A plain string for most rows. Tool rows hold the tool's result text, usually JSON text.
- An array of parts for multimodal turns: `{"type":"text","text":...}` and `{"type":"image_url","image_url":{"url":"data:image/...;base64,..."}}` (also `input_text`/`output_text`, `input_image`/`image`, `input_audio`/`audio`; `tui_gateway/session_history.py:74`). Stored images are full base64 copies; one chat can carry megabytes.
- With `inline_images=false` the route flattens **every** non-null `content` to a string through `_coerce_message_text` (`tui_gateway/session_history.py:111`): text parts are concatenated and each image part becomes the literal `[image]` on its own line (audio becomes `[audio]`, other kinds `[<type>]`).

**Attachments inside user rows** are text conventions, not fields:

An attached text file can make one stored user row exceed the ordinary Android JSON response budget of 4 MiB. Talaria reads `/api/sessions/{id}/messages` with the existing 24 MiB large-response path, including on the earlier dashboard dialect; `inline_images=false` still keeps images out of that response. `display_content` is preferred when present, and the `--- Attached Context ---` expansion is removed from the bubble when the row includes a file reference.

- `@image:<path>` lines after the caption, one per attached image (`session_history.py:51`). The path is a host path under the profile's `images/` folder; quoted with backticks or quotes when it contains spaces. Older rows use `[Image attached at: <path>]` lines instead (`:137`).
- `@file:<ref>` for a non-image file staged with `file.attach` (file 02).
- To show the picture: `GET /api/fs/read-data-url?path=<path>`, or re-read the one row with images inline via `GET /api/sessions/{id}/messages/around?row_id=<id>&limit=1`.

**Files the agent produced** are also text: when the session's `source` is `desktop`, the system prompt tells the model to write `MEDIA:/absolute/path` in its reply (`agent/prompt_builder.py:685`). The client parses the tag and fetches the path with `/api/fs/read-data-url` (up to 16 MB) or `/api/fs/download`. With `source` `tui` the model is told there is no attachment channel.

**`display_kind` values** (server writers found by grep):

| Value | Meaning | Render as |
|---|---|---|
| `hidden` | Model-facing scaffolding, untyped `[System: ...]` notices, pure compression hand-offs, off-screen prompts | Nothing. Keep the row for paging arithmetic. |
| `model_switch`, `personality_switch` | Stored as `role=user` | A timeline notice, not a user bubble |
| `auto_continue` | Crash-recovery continuation prompt, `role=user` | Notice |
| `async_delegation_complete`, `process_complete`, `internal_notification` | Background completion wake-ups, `role=user` | Notice |
| `steer` | Mid-turn steer; `display_content` holds the user's own words | User bubble with `display_content` |
| `skill_invocation` | Only in the WebSocket `session.resume` projection | n/a for REST |
| `failed_turn`, `content_refused` | Failed or refused turn | Error/greyed block |
| `plugin_card` | Plugin-defined card | UNVERIFIED payload |

An unknown value should get no special treatment, so a future kind cannot hide an ordinary row.

Projection rules the route applies (`sessions.py:729-800`), which the client must respect:

1. `role=user` rows whose text starts with `[System:` and have no `display_kind` get `display_kind: "hidden"`.
2. Compression summary rows: a pure hand-off gets `display_kind: "hidden"`; a carrier that also holds real content gets that content in `display_content` and loses its `display_kind` (except `content_refused`).
3. A vetoed prompt shows what the user typed in `display_content`.
4. Rows are never dropped by the projection, so `pagination.returned` equals the number of stored rows read.

### Stored row to live event mapping

The live protocol is specified in `02-chat-streaming.md`; event names below are from `tui_gateway/` at the pinned commit. A saved transcript renders identically to a live one if each stored row is drawn with the same component as its live counterpart:

| Stored | Live turn |
|---|---|
| `role=user` row, text from `display_content` else `content`; `@image:` refs | The prompt the client sent with `prompt.submit` (optimistic local bubble) plus images staged with `image.attach_bytes` |
| `role=assistant`, `content` | Concatenation of `message.delta` `{text}` chunks, settled by `message.complete` `{text, status}` (`tui_gateway/prompt_turn.py:787`, `:1223`). Interim text between tool calls arrives live as `message.interim` `{text, already_streamed}`; stored, it is typically the `content` of an assistant row that also has `tool_calls`, or `display_commentary` (inferred from the projection code, not traced end to end). |
| `role=assistant`, `reasoning` (or `display_reasoning`) | `reasoning.delta` `{text}` chunks (`tui_gateway/agent_callbacks.py:144`). Emitted only when the session shows reasoning. `thinking.delta` `{text}` is live status text with no stored counterpart. |
| `role=assistant`, `tool_calls[i]` | `tool.start` `{tool_id, name, context, args?, labels?}` (`tui_gateway/tool_progress.py:300`). `tool_id` equals `tool_calls[i].id`; `args` equals `JSON.parse(function.arguments)`; `labels` equals `tool_call_labels[id]`. |
| `role=tool` row with `tool_call_id` | `tool.complete` `{tool_id, name, result, summary?, duration_s?, image_path?, inline_diff?}` (`tool_progress.py:346`). `result` is the stored `content` parsed as JSON when it parses. `duration_s`, `summary` and the 80-character `context` preview are computed live and **not stored**: a reloaded tool row has no duration unless the client recomputes or omits it. |
| `display_kind` notice rows (`model_switch`, `auto_continue`, ...) | No one-to-one live event; live they surface as notices/status updates (file 02). Draw both with the same notice component. |
| Usage columns on the session row | `session.usage` `{usage}` |
| `finish_reason` in the error set, or `display_kind: failed_turn` | `message.complete` with `status: "error"`, or an `error` event |

Two structural differences to plan for:

- **REST returns raw rows; `session.resume` returns a different, compact projection** (`{role, text, name, context, args, labels, row_id, ...}`, `tui_gateway/session_history.py:297`): tool rows there drop their output except for `write_file`, `patch`, `skill_manage` and `clarify`, hidden rows are removed, and empty assistant rows are skipped. Pick one source per screen.
- **Live tool events are optional, stored tool rows are not.** `tool.start`/`tool.complete` are emitted only when tool progress is enabled for the session or the tool needs UI (`tool_progress.py:298`, `:371`); the stored transcript always has the `tool_calls` and `role=tool` rows. A reload can therefore show tool cards the live turn did not.
- **Pending approvals and clarify questions are not stored rows.** They exist only on the live channel; after a reload they come back from `session.resume` / server requests (file 02), not from `/messages`.

---

## Sessions

### GET /api/sessions
- Source: `hermes_cli/web_routers/sessions.py:205` (`get_sessions`)
- Auth: dashboard session
- Request (query):
  - `limit` int, default 20, 0..100 (422 outside)
  - `offset` int, default 0, >= 0
  - `min_messages` int, default 0. Use 1 to hide empty drafts.
  - `archived` `exclude` (default) | `only` | `include`; else 400
  - `order` `created` (default, by `started_at`) | `recent` (by `last_active`, compression-chain aware); else 400
  - `source` string: only this source. Wins over `sources`.
  - `sources` comma-separated list. A chat made in an app is stored as `gui` while its first reply is written (the dashboard relay also turns a `desktop` creation label into `gui`); Hermes then files it as `local`: measured on 0.23.6 and 1.0.0, the row reads `gui` until the first reply ends and `local` after it (1.0.0 names the rewritten labels in `gateway/session_policy.py`, `STORED_AS_LOCAL`). A list of the user's own chats must name `gui`, or a chat begun on another client is missing until its first reply ends.
  - `exclude_sources` comma-separated list
  - `cwd_prefix` string
  - `full` bool, default false: include `system_prompt` and `model_config`
  - `profile` string
- Response `200`: `{"sessions": [SessionRow], "total": int, "limit": int, "offset": int, "storage": {}}`.
  - `total` counts rows matching the filters, children excluded. There is **no `has_more` or `next_offset`**: stop when `offset + sessions.length >= total`.
  - Pinned sessions are included even when they fall outside the page window (`include_pinned=True`), so a page can hold more than `limit` rows and the same pinned row can repeat across pages: dedup by `id`.
  - Hidden sessions and child sessions (subagents, compression ancestors) are not listed. Subagent runs join only when the profile's config has `sessions.show_subagents` and the request names no `source`/`sources`.
  - `storage` is `{"<profile>": "corrupt"}` when the store is damaged, else `{}`: an empty list with a non-empty `storage` is "unavailable", not "no chats".
  - Hermes 1.0.0 tags the answer with a content `ETag` (a SHA-256 of the exact body, so a 304 never hides a change) and `Cache-Control: no-cache`, and answers a matching `If-None-Match` with `304` and no body (`_conditional_list_response`, `hermes_cli/web_routers/sessions.py`). 0.23.6 sends no tag. Talaria keeps the last page decoded for each query (every parameter together) in memory for the sign-in, sends its tag again, and reuses the page on a 304; the HTTP client itself has no cache.
  - Errors: `400` bad `archived`/`order`; `503` store busy (`"Session store is busy (disk I/O or lock). Retry; the list was not cleared."`), not initialised (`"Session store is not initialized. ..."`), or corrupt (`{"error": "state_db_corrupt", "message": ...}`); `500` `"Internal server error"`. **Treat 503 as "keep the cached list and retry", never as empty.**
- Android priority: P0 — the chat list for a single-profile server. Recommended query: `?limit=100&offset=0&min_messages=1&archived=exclude&order=recent&exclude_sources=cron,kanban,oneshot,tool`.

### GET /api/profiles/sessions
- Source: `hermes_cli/web_routers/profiles.py:397` (`get_profiles_sessions`). Lives in the profiles router; documented here because it is a session list. May also be referenced from `04-profiles-models-capabilities.md`.
- Auth: dashboard session
- Request (query): same as `/api/sessions` except: `limit` 0..**500**; `order` default **`recent`**; `profile` default **`all`** (every profile's store, merged); no `cwd_prefix`.
- Response `200`: `{"sessions": [SessionRow], "total": int, "profile_totals": {profile: int}, "limit": int, "offset": int, "errors": [{...}], "storage": {...}}`. Rows are tagged like `/api/sessions` rows (`profile`, `is_default_profile`, `is_active`, boolean `archived`/`pinned`; `profiles.py:180`). Pinned rows past the window are appended (`_pinned_window`, `:194`). With `archived=only`, pinned non-archived rows are appended after the archived window. `errors` lists profiles whose store could not be read, as `{"profile": string, "error": string}` (`profiles.py:230`).
- Android priority: P1 — needed once the app supports several profiles or wants pages above 100 rows. Functionally a superset of `/api/sessions`.

### GET /api/profiles/sessions/sidebar
- Source: `hermes_cli/web_routers/profiles.py:469` (`get_profiles_sessions_sidebar`)
- Auth: dashboard session
- Request (query): `recents_profile` (default `all`; scopes the whole payload), `recents_limit` (20), `recents_exclude` (csv), `cron_limit` (50), `messaging_limit` (100), `messaging_exclude` (csv). Limits are clamped to 1..500.
- Response `200`: `{"recents": {"sessions": [SessionRow], "profiles_truncated": {profile: bool}, "profiles_usage": {profile: {"tokens", "cost_usd"}}}, "cron": {"sessions": [...]}, "messaging": {"sessions": [...], "total": int}, "errors": [{"profile", "error"}], "storage": {...}, "profiles_failed"?: ...}`. All slices use `min_messages=1`, `archived=exclude`, recency order. `profiles_truncated[p] == true` means more recents exist on disk. When a profile's scan failed, its slices are replaced by a failed-load marker without a `sessions` key (UNVERIFIED marker shape, `_failed_load_slice`): a missing `sessions` key is "failed", not "empty".
- Android priority: P2 — one request for a Desktop-style sidebar; cached server-side.

### GET /api/sessions/search
- Source: `hermes_cli/web_routers/sessions.py:314` (`search_sessions`)
- Auth: dashboard session
- Request (query): `q` string (empty returns `{"results": []}`); `limit` int, default 20, clamped to 1..100; `source`, `sources`, `exclude_sources` as above; `profile`.
- Behaviour: session-id matches first, then full-text (FTS5) over message content with each word turned into a prefix (`nimb` matches `nimbus`; quoted phrases kept), then title matches. One result per conversation (compression chains collapse to their tip; branches stay separate). Archived sessions are included.
- Response `200`: `{"results": [Hit]}` where `Hit` has: `session_id` (tip id to open), `id` (same), `lineage_root`, `snippet` (string; FTS excerpt, or the preview, or `"Session ID: ..."`), `role` (string or null: role of the matching message), `source`, `model`, `session_started` (float), `title`, `started_at`, `ended_at`, `last_active` (may be null), `is_active`, `message_count`, `tool_call_count`, `input_tokens`, `output_tokens`, `preview`, `parent_session_id`, `profile`, `is_default_profile`, `archived` (bool). When the session summary cannot be read only `session_id`, `id`, `lineage_root`, `snippet`, `role`, `source`, `model`, `session_started`, `last_active`, `profile`, `is_default_profile` are present.
  - Errors: `500` `"Search failed"`.
- Android priority: P1 — chat search.

### GET /api/sessions/{session_id}
- Source: `hermes_cli/web_routers/sessions.py:613` (`get_session_detail`)
- Auth: dashboard session
- Request: path `session_id` (the exact id, or a prefix that matches exactly one id; `resolve_id`, `persistence/conversation/sessions.py:1107`); query `profile`.
- Response `200`: one full SessionRow (`as_session_row`), including `system_prompt`, `model_config` (JSON text) and all usage/cost columns, plus `profile`, `is_default_profile`. For `source == "cron"` also `cron_job_id`, `cron_execution_id` and possibly `scheduler_owned` (bool). **`archived`, `pinned`, `hidden`, `auto_archived` are 0/1 integers here.** No `preview`, `last_active`, `unread` or `is_active` (those are list-only).
  - Errors: `404` `"Session not found"`; `503` corrupt store.
- Android priority: P1 — per-session usage and cost, and `cwd` for the header.

### GET /api/sessions/{session_id}/messages
- Source: `hermes_cli/web_routers/sessions.py:803` (`get_session_messages`); projection `:729`
- Auth: dashboard session
- Request: path `session_id`; query:
  - `limit` int >= 0, optional. Omitted: 500. Larger values are capped at 500.
  - `offset` int, default 0
  - `order` `oldest` | `latest`; else 400. Omitted: `latest` when `limit` is omitted, `oldest` when `limit` is given.
  - `include_compacted` bool, default false. `true` also returns rows archived by compression. **Without it the transcript silently starts at the last compression boundary.**
  - `inline_images` bool, default true. `false` replaces stored image data with `[image]` and flattens content to strings.
  - `profile`
- Paging semantics: with `order=latest`, `offset` counts back from the **newest** row and the page is still returned oldest-first. Page N is `offset = N * limit`. Rows written while the chat is open shift the origin, so consecutive pages can overlap: dedup by `id`. The read spans the whole compression lineage (`include_lineage=True`), so ancestors' rows are included.
- Response `200`: `{"session_id": string, "profile": string, "messages": [MessageRow], "pagination": {"limit": int, "offset": int, "order": "oldest"|"latest", "returned": int}}`.
  - `session_id` is the **resolved** id (the resume target / compression tip) and may differ from the requested one.
  - No total and no `has_more`: older rows may exist when `returned == limit`.
  - Errors: `400` bad `order`; `404` `"Session not found"`; `503` corrupt store.
- Android priority: P0 — the transcript of an opened chat.

### GET /api/sessions/{session_id}/messages/around
- Source: `hermes_cli/web_routers/sessions.py:891` (`get_session_messages_around`)
- Auth: dashboard session
- Request: path `session_id` (exact id, no prefix matching; must belong to the profile); query `row_id` int >= 1 (required), `limit` int 1..120 (default 120), `profile`.
- Response `200`: `{"session_id", "profile", "messages": [MessageRow], "pagination": {"row_id", "limit", "returned", "order": "oldest", "offset", "total", "has_older": bool, "has_newer": bool}}`. The page starts at the given row. Content keeps inline images (no `inline_images` switch here). `total` is the size of the display set.
  - Errors: `404` `"Session not found"` or `"Prompt not found"`.
- Android priority: P1 — lazy image loading for a transcript read with `inline_images=false`; also jump-to-message.

### GET /api/sessions/{session_id}/timeline
- Source: `hermes_cli/web_routers/sessions.py:866` (`get_session_timeline`)
- Auth: dashboard session
- Request: path `session_id` (exact id); query `limit` 1..500 (default 500), `after_row_id` int (default 0), `profile`.
- Response `200`: `{"session_id", "profile", "entries": [{"row_id": int, "preview": string, "timestamp": float}], "pagination": {"limit", "after_row_id", "returned", "total", "has_more", "next_cursor"}}`. One entry per human prompt, including compacted history. Pass `next_cursor` as `after_row_id`; pass an entry's `row_id` to `messages/around`.
- Android priority: P2 — prompt outline / scrubber.

### GET /api/sessions/{session_id}/mutation-snapshot
- Source: `hermes_cli/web_routers/sessions.py:640` (`get_session_mutation_snapshot`)
- Auth: dashboard session with an identifiable principal (`hermes_cli/web_server_sessions.py:58`); `401` otherwise
- Request: path `session_id` (exact); query `profile`.
- Response `200`: `{"session_id": string, "exists": bool, "runtime_revision": int, "runtime_generation": int or null}`. A missing session answers `exists: false`, `runtime_revision: 0`, not 404.
- Android priority: P1 — prerequisite of rename, pin, archive, delete.

### PATCH /api/sessions/{session_id}
- Source: `hermes_cli/web_routers/sessions.py:996` (`rename_session_endpoint`); model `SessionRename` (`hermes_cli/web_models.py:286`); commit in `persistence/sqlite/authority/_mutation.py:28`
- Auth: dashboard session with a principal
- Request: path `session_id`; JSON body:
  - `request_id` string, required in practice: a fresh unique id per user action (reuse it only to retry the same action)
  - `expected_revision` int >= 0, required in practice: `runtime_revision` from the snapshot
  - `expected_generation` int >= 0, optional for this operation
  - any of `title` string, `archived` bool, `hidden` bool, `pinned` bool, `unread` bool (`true` = mark unread, `false` = mark read now). Strict booleans: `1`/`"true"` are rejected (422).
  - `profile` string. **Read from the body, not the query**, for this route.
- Response `200`: `{"ok": true, "session_id": string, "revision": int, "execution_generation": int, "operation": "sidebar", ...echo of the written fields}` (`title` echoes the stored, sanitised title). Renaming or flagging any segment of a compressed conversation applies to the whole lineage. UNVERIFIED: identical shape when the write is forwarded to a separately running gateway (`session.mutate` over the control socket, `web_server_sessions.py:170`).
  - Errors (`detail` is a reason string):
    - `409` `client_upgrade_required: ...` when none of `request_id`/`expected_revision`/`expected_generation` is sent; `409` `mutation_identity_required` when only some are
    - `409` `revision_conflict` (row changed since the snapshot), `stale_generation`, `admission_conflict` (same `request_id` reused with a different body), `session_busy` (a turn or compression holds the session), or an ownership-lock message
    - `403` `permission_denied` (this sign-in does not own the chat) or `profile_mismatch`
    - `404` `not_found`; `400` `invalid_params` or a title-rule message
    - `503` `storage_unavailable`, `runtime_draining`, `owner_unreachable`, `owner_unavailable: ...`, `session_authority_unavailable`
  - An exact retry (same `request_id`, same body, same expected values) replays the stored result.
- Android priority: P1 — rename, pin, archive, mark read.

### DELETE /api/sessions/{session_id}
- Source: `hermes_cli/web_routers/sessions.py:916` (`delete_session_endpoint`)
- Auth: dashboard session with a principal
- Request: path `session_id`; **query** (no body): `request_id`, `expected_revision`, `expected_generation` (all three needed: delete requires the generation, else `400 invalid_params`), `profile`.
- Response `200`: `{"ok": true, "session_id", "revision", "execution_generation", "operation": "delete", "deleted_ids": [string]}` — the whole compression chain is deleted and listed. Or `{"ok": true, "already_absent": true}` when the session no longer exists (idempotent). Session snapshot files on disk are removed too.
  - Errors: as PATCH. A session with a running turn answers `409 session_busy`.
- Android priority: P1 — delete a chat.

### GET /api/sessions/{session_id}/latest-descendant
- Source: `hermes_cli/web_routers/sessions.py:659`; walk in `hermes_cli/web_server_sessions.py:21`
- Auth: dashboard session
- Request: path `session_id`; query `profile`.
- Response `200`: `{"requested_session_id": string, "session_id": string, "path": [string], "changed": bool}` — the newest continuation of a session (follows continuation children only, not branches or subagents). `404` when unknown.
- Android priority: P2 — only needed if the app caches session ids across compressions without using list rows' `_lineage_ids`.

### GET /api/sessions/{session_id}/export
- Source: `hermes_cli/web_routers/sessions.py:1011`
- Auth: dashboard session
- Request: path `session_id`; query `profile`.
- Response `200` streamed `application/json`: the full session row object with an added `"messages": [raw wire rows]` (every row, including compacted and rewound, **without** the display projection). `404` when unknown.
- Android priority: P2 — "export chat".

### GET /api/sessions/stats
- Source: `hermes_cli/web_routers/sessions.py:589`
- Auth: dashboard session
- Request: query `profile`.
- Response `200`: `{"total": int, "active_store": int, "archived": int, "messages": int, "by_source": {source: int}}`.
- Android priority: P2 — settings/about screen numbers.

### POST /api/sessions/bulk-delete
- Source: `hermes_cli/web_routers/sessions.py:499`; model `BulkDeleteSessions`
- Auth: dashboard session
- Request: JSON `{"ids": [string] (max 500), "profile": string?}`. Not revision-fenced. `profile` is required when the process serves several profiles.
- Response `200`: `{"ok": true, "deleted": int, "skipped_active": [string]}` (ids a live turn still owns). `400` over 500 ids; `409` when a running gateway owns the store.
- Android priority: P2 — multi-select delete.

### POST /api/sessions/import
- Source: `hermes_cli/web_routers/sessions.py:536`; model `SessionImport`
- Auth: dashboard session with a principal
- Request: JSON `{"request_id", "expected_revision", "sessions": [object], "profile"?}`, body capped at 25 MB (`413`). UNVERIFIED per-session schema (`session_rules.imports.validate_import_payload` not read).
- Response: `{"ok": true, ...}` mutation receipt; `400` `"Invalid session import payload"` or `{"errors": [...]}`.
- Android priority: skip — desktop maintenance.

### GET /api/sessions/empty/count
- Source: `hermes_cli/web_routers/sessions.py:555`
- Auth: dashboard session
- Request: query `profile`.
- Response: `{"count": int}` (empty, ended, non-archived sessions).
- Android priority: skip — housekeeping UI.

### DELETE /api/sessions/empty
- Source: `hermes_cli/web_routers/sessions.py:563`
- Auth: dashboard session
- Request: query `profile` (required when multi-profile).
- Response: `{"ok": true, "deleted": int}`.
- Android priority: skip — housekeeping UI.

### POST /api/sessions/prune
- Source: `hermes_cli/web_routers/sessions.py:1046`; model `SessionPrune` (`hermes_cli/web_models.py:304`)
- Auth: dashboard session
- Request: JSON with `older_than_days` (default 90), `source`, `profile`, many optional filters (`started_before/after`, `title_like`, `min/max_messages`, `min/max_tokens`, `min/max_cost`, ...), `include_archived`, `dry_run`.
- Response: `{"ok": true, "removed": int, "skipped_open": int}`; with `dry_run` also `matched`, date bounds and `sessions: [{id, source, title, model, started_at, last_active, message_count}]`.
- Android priority: skip — bulk retention is a desktop/CLI job.

### POST /api/sessions/owner-backfill
- Source: `hermes_cli/web_routers/sessions.py:960`
- Auth: dashboard session
- Request: JSON `{"profile"?: string}`.
- Response: `{"ok": true, "stamped": int, "profile": string}`.
- Android priority: skip — one-time legacy migration run by Hermes Desktop.

### Session operations that are not REST

| Operation | Where |
|---|---|
| Create a session | WebSocket `session.create` (file 02). |
| Open/resume with live state | WebSocket `session.resume` (`omit_messages: true` + REST `/messages`). |
| Branch / fork | WebSocket `session.branch` (live session, `tui_gateway/methods_session.py:2060`) and `session.branch_stored` (`:386`), or the `/branch` slash command. No REST route. The child row carries `_branched_from` and is listed as its own chat. |
| Rename, archive, delete, hide | Also exist as WebSocket `session.title`, `session.archive`, `session.delete`, `session.set_hidden`. |
| Compress, interrupt, rewind | WebSocket only. |

---

## Messaging

`/api/messaging/*` configures the gateway's chat platforms (credentials in the profile's `.env`, enable flags, pairing). It never carries chat messages.

**How Telegram/iMessage/etc. conversations appear:** as session rows with `source` = platform id and `user_id`, `chat_id`, `chat_type`, `thread_id`, `display_name`, `origin_json` filled. They are listed, read and searched through the same `/api/sessions*` routes. To split the list like Hermes Desktop does: recents = `exclude_sources=cron,...`; a cron tab = `source=cron`; a per-platform tab = `source=telegram`. A messaging session can be resumed from the app over the WebSocket like any other; whether the reply is also delivered to the platform is gateway behaviour outside this file. iMessage arrives through the BlueBubbles adapter (`source: "bluebubbles"`); UNVERIFIED whether the `photon` plugin platform uses its own source id.

### GET /api/messaging/platforms
- Source: `hermes_cli/web_routers/messaging.py:996`; payload builder `:230`
- Auth: dashboard session
- Request: query `profile`.
- Response `200`: `{"signature": string, "env_path": string, "gateway_start_command": string, "platforms": [Platform], "available": [object]}`. `Platform`: `id`, `name`, `description`, `docs_url`, `enabled` bool, `configured` bool, `gateway_running` bool, `state` (`connected` and other live adapter states, or `disabled`, `not_configured`, `pending_restart`, `gateway_stopped`, `startup_failed`), `error_code`, `error_message`, `updated_at`, `home_channel`, `env_vars: [{key, required, is_set, redacted_value, value (only for list-type settings), ...info}]`, `disabled_by_relay`, `relay_fronted`, `relay_exclusive`, `ingress_url`; WhatsApp adds `whatsapp_setup: {mode, allowed_users_set, home_channel_set}`. UNVERIFIED: `available` item shape and the extra `info` keys.
- Android priority: P2 — read-only "connected channels" status.

### Other messaging routes (all skip)

Channel setup belongs on the dashboard or desktop, and writes secrets to the host. One-line shapes for reference:

| Route | Source (`messaging.py`) | Request | Response |
|---|---|---|---|
| GET `/api/messaging/platforms/signature` | `:1020` | `profile` | `{"signature"}`; poll to detect list changes |
| PUT `/api/messaging/platforms/{platform_id}` | `:1088` | body `{enabled?: bool, env: {KEY: value}, clear_env: [KEY], profile?}` | `{"ok": true, "platform", "hot_served": bool, "live": {applied, state?, detail?}}`; UNVERIFIED other branches; `409` multiplex conflict |
| POST `/api/messaging/platforms/{platform_id}/test` | `:1345` | `profile` | `{"ok": bool, "state", "message", "auth_posture"?}` |
| POST `/api/messaging/catalog/{name}/install` | `:1033` | body `{profile?}` | installer result; refusal is `ok: false` (UNVERIFIED fields) |
| POST `/api/messaging/telegram/onboarding/start` | `:884` | body `{bot_name?}` | `{"pairing_id", "suggested_username", "deep_link", "qr_payload", "expires_at"}`; `502` on setup-service errors |
| GET `/api/messaging/telegram/onboarding/{pairing_id}` | `:907` | — | `{"status": "waiting", "expires_at"}` or `{"status": "ready", "bot_username", "owner_user_id", "expires_at"}`; `404`, `410` expired |
| POST `/api/messaging/telegram/onboarding/{pairing_id}/apply` | `:946` | body `{allowed_user_ids: [string], profile?}` | `{"ok": true, "platform": "telegram", "bot_username", "needs_restart", ...restart result}` |
| DELETE `/api/messaging/telegram/onboarding/{pairing_id}` | `:986` | — | `{"ok": true}` |
| POST `/api/messaging/whatsapp/onboarding/start` | `:709` | body `{mode?: "bot"|"self-chat", allowed_users?, profile?, reset_session?}` | pairing payload (below); UNVERIFIED exact start response |
| GET `/api/messaging/whatsapp/onboarding/{pairing_id}` | `:759` | — | `{"pairing_id", "status", "qr_payload", "expires_at", "mode", "allowed_users", "account_id", "account_name", "account_phone", "error"}`; `410` expired |
| POST `/api/messaging/whatsapp/onboarding/{pairing_id}/apply` | `:768` | body `{mode?, allowed_users?, profile?}` | `{"ok": true, "platform": "whatsapp", "needs_restart", ...}`; `409` not connected yet |
| DELETE `/api/messaging/whatsapp/onboarding/{pairing_id}` | `:819` | — | `{"ok": true}` |
| GET `/api/messaging/relay` | `messaging_relay.py:44` | — | linked accounts per shared-bot platform; UNVERIFIED body (comes from the gateway's `relay-link` control verb) |
| POST `/api/messaging/relay/{platform}/link` | `messaging_relay.py:50` | — | a one-time `/link <code>`; UNVERIFIED body |
| GET `/api/messaging/relay/link/{code}` | `messaging_relay.py:56` | — | link state; UNVERIFIED body |
| DELETE `/api/messaging/relay/{platform}/accounts/{platform_user_id}` | `messaging_relay.py:61` | — | UNVERIFIED body |

Relay routes answer `503 {"code": "gateway_not_answering", "message"}` when no gateway runs, `503`/`409 {"code", "message"}` on connector refusals. Auth for all: dashboard session.

---

## Files, uploads, media

Size limits at the pinned commit:

| Limit | Value | Defined |
|---|---|---|
| Chat image upload (decoded) | 25 MiB | `hermes_cli/web_upload_limit.py:20` |
| `image.attach_bytes` over WebSocket (decoded) | 25 MiB | `tui_gateway/prompt_attachments.py:21` |
| `/api/fs/read-data-url` file size | 16 MiB | `hermes_constants.py:27` (`WEBAPP_ATTACHMENT_MAX_BYTES`), `web_server.py:673` |
| `/api/chat/file-upload` file size | 16 MiB | same constant |
| `/api/fs/read-text` | file up to 64 MiB, first 512 KiB returned | `files.py:233-234` |
| `/api/fs/write-text` | 8 MiB | `files.py:237` |
| `/api/files/*` read, download, upload | 100 MiB | `web_server.py:672` |
| `/api/media`, `/api/media/proxy` | 25 MiB | `files.py:78` |
| `/api/fs/download`, `/api/files/stream` | no cap | |

Sensitive files are refused everywhere (`403 "Access to sensitive files is not allowed"`): `.env*`, `auth.json`, `config.yaml`, token and credential stores, `~/.ssh`, `~/.aws` and similar trees (`files.py:96-147`). On hosted/locked installs (`HERMES_DASHBOARD_FILES_ROOT` set, or Hermes home at `/opt/data`) reads outside the managed root answer `403 "Path is outside the managed read boundary"`. When the profile's terminal backend is SSH, `/api/fs/*` reads come from the SSH machine and can answer `503 "SSH workspace is unavailable"`.

Path resolution for `/api/fs/*` (`hermes_cli/web_server_files.py:274`, `_agent_fs_path`): `path` may be an absolute host path, a `~` path, a `file:` URL, or a container path the agent printed (`/workspace/...`), which is translated to its host location. Passing `session_id` resolves `/workspace` and relative paths inside that session's own sandbox and checks that the session belongs to `profile` (`404 "Session not found"` otherwise).

### POST /api/chat/image-upload
- Source: `hermes_cli/web_routers/files.py:721` (`upload_chat_image`); model `ChatImageUpload`
- Auth: dashboard session
- Request: query `profile`; JSON `{"data_url": "data:image/<type>;base64,<data>", "filename"?: string}`. Must be base64, MIME must start with `image/`, decoded size <= 25 MiB. The real type is sniffed from magic bytes: PNG, JPEG, GIF, WebP, BMP only. **HEIC is rejected** (`400 "Unsupported image type"`): convert to JPEG first.
- Response `200`: `{"ok": true, "path": string, "name": string, "bytes": int, "mime_type": string}`. `path` is an absolute host path under the profile's image cache (`dashboard_<timestamp>_<hex>_<stem>.<ext>`).
  - Errors: `400` `"Upload payload must be a data URL"` / `"... must be base64 encoded"` / `"... is not valid base64"` / `"... must be an image"` / `"Unsupported image type"`; `413` `"Image is too large; cap is 25 MB"`; `403`/`500` write failures; `404` profile deleted during upload.
- Follow-up: the upload alone attaches nothing. Call WebSocket `image.attach` `{session_id, path}` (`tui_gateway/methods_prompt.py:1037`), then `prompt.submit` (file 02).
- Android priority: P1 — one of two ways to attach a photo; prefer `image.attach_bytes` (one step, same 25 MiB cap). Keep this as the fallback for large images where a WebSocket frame is undesirable.

### POST /api/chat/file-upload

Android probes for Webapp support with an empty request. A missing-file
response selects the stock 16 MiB budget. A standalone Dashboard is
limited to 10 MiB through Android's inline WebSocket transport. On Webapp,
larger files travel as multipart uploads and are attached through
`file.attach` using the returned path and staged receipt when present.

- Source: `hermes_cli/web_routers/uploads.py:22`; mounted with `route_on("browser_files")` (`hermes_cli/web_server.py:831`)
- Auth: dashboard session
- Request: multipart `file`; query `profile`. 16 MiB cap.
- Response: `{"ok": true, "path": string, "size": int, "staged_upload"?: object}` (UNVERIFIED descriptor shape).
- **Availability: answers `404 Not Found` on a stock `hermes dashboard`.** The route exists only on the `webapp` surface (`hermes_cli/web_server_surface.py:60-78`: `browser_files` is false for `dashboard`, `serve` and `gateway`).
- Android priority: skip — not served by the target server; use WebSocket `file.attach` with a `data_url`.

### GET /api/fs/read-data-url
- Source: `hermes_cli/web_routers/files.py:1388` (`fs_read_data_url`)
- Auth: dashboard session
- Request (query): `path` (required), `profile`, `session_id`. Optional header `If-None-Match`.
- Response `200`: `{"dataUrl": "data:<mime>;base64,<data>"}` (camelCase key) with headers `Cache-Control: private, no-cache` and `ETag`. `304` with no body when `If-None-Match` matches. MIME comes from the extension (`files.py:248`, else `mimetypes`, else `application/octet-stream`). Any file type, not only images.
  - Errors: `404` `"File not found"` or `"File not found on the gateway host: the path may live inside the agent sandbox"`; `400` directory / not a regular file; `403` unreadable, sensitive or outside a locked root; `413` `"File too large"` (> 16 MiB); `409` when the file is a live SQLite database.
- Android priority: P1 — show a photo the user attached or a file the agent produced. Cache by `ETag`.

### GET, HEAD /api/fs/download
- Source: `hermes_cli/web_routers/files.py:1559` (`fs_download`)
- Auth: dashboard session header/cookie. A `?ticket=` also authorises it, but tickets cannot be minted on the dashboard surface (see `/api/files/ticket`).
- Request (query): `path` (required), `profile`, `session_id`.
- Response `200`: the file bytes, `Content-Disposition: attachment; filename=...`, `Content-Type` by extension. No size cap. Host-local files are served with Starlette `FileResponse` (pinned `starlette==1.9.0`), which honours `Range` (`206`) and sends `Content-Length`, `ETag`, `Last-Modified`; UNVERIFIED: range behaviour was not re-read in Starlette's source. SSH-workspace files are a plain stream **without** `Range` support and without `Content-Length` on GET (`files.py:1497`).
  - Errors: as `read-data-url` minus the 413.
- Android priority: P1 — save or open video, audio and documents; use for anything over 16 MiB.

### GET /api/fs/list
- Source: `hermes_cli/web_routers/files.py:1174` (`fs_list`)
- Auth: dashboard session
- Request (query): `path` (required), `profile`.
- Response `200`: `{"entries": [{"name": string, "path": string, "isDirectory": bool}]}`, directories first, then by name. No sizes or dates. Hidden: `.git`, `node_modules`, `__pycache__`, `.venv`, `venv`, `dist`, `build`, `target`, `.cache`, `.next`, `.turbo`, `.hg`, `.svn` and sensitive files. **Read failures are `200` with `{"entries": [], "error": "ENOENT" | "ENOTDIR" | "EACCES" | <text>}`**, not an HTTP error. UNVERIFIED: exact listing shape on the SSH backend (`backend.list_dir`).
- Android priority: P2 — workspace folder browser.

### GET /api/fs/read-text
- Source: `hermes_cli/web_routers/files.py:1197` (`fs_read_text`)
- Auth: dashboard session
- Request (query): `path` (required), `profile`, `session_id`.
- Response `200`: `{"binary": bool, "byteSize": int, "language": string, "mimeType": string, "path": string, "text": string, "truncated": bool}`. `text` is the first 512 KiB decoded as UTF-8 with replacement; `truncated` when the file is larger; `binary` is a heuristic on the first 4 KiB; `language` from the extension (`files.py:239`), default `text`.
  - Errors: `413` above 64 MiB; others as `read-data-url`.
- Android priority: P2 — text/code preview.

### GET /api/fs/default-cwd
- Source: `hermes_cli/web_routers/files.py:1603`
- Auth: dashboard session
- Request (query): `profile`.
- Response `200`: `{"cwd": string, "branch": string}` — the folder a new session starts in (`terminal.cwd`, else the home folder) and its git branch (`""` when none).
- Android priority: P2 — root for the folder browser and the "new chat in..." label.

### GET /api/chat/workspaces
- Source: `hermes_cli/web_routers/chat_workspaces.py:72`. Not in the brief's file list; included because it is the server's "where can a chat start" route. May also appear in `05-tasks-ops.md`.
- Auth: dashboard session
- Request (query): `profile`, `scan` bool (rescan discovery roots first).
- Response `200`: `{"projects": [object], "repos": [object], "default_cwd": string, "home": string, "scan_enabled": bool}`. UNVERIFIED item shapes. `500 "Failed to list workspaces"`.
- Android priority: P2 — workspace picker for a new chat.

### GET /api/fs/git-root
- Source: `hermes_cli/web_routers/files.py:1586`
- Auth: dashboard session
- Request (query): `path`, `profile`.
- Response: `{"root": string or null}`.
- Android priority: skip — desktop project grouping.

### POST /api/fs/write-text
- Source: `hermes_cli/web_routers/files.py:1250`; model `FsWriteText`
- Auth: dashboard session
- Request: query `profile`; JSON `{"path": string, "content": string, "session_id"?: string}`. Parent folder must exist; 8 MiB cap.
- Response: `{"ok": true, "path": string, "byteSize": int}`; `403` sensitive or write-denied path; `400` directory/parent missing; `413`.
- Android priority: skip — in-app file editing is out of v1.

### POST /api/fs/rename
- Hermes 1.0.0 only. Source (1.0.0): `hermes_cli/web_routers/files.py:1359` (`fs_rename`), local work in `hermes_cli/web_fs_rename.py:270` (`rename_local`), SSH work through the SSH workspace backend's `rename`.
- Auth: dashboard session
- Request: query `profile`; JSON `{"path": string, "name": string}`. `path` is absolute; `name` is a new name in the same folder, not a path.
- Machine: the same one `/api/fs/list?profile=` lists (both pick `_fs_backend(profile)`): the dashboard host for a local backend, the SSH machine for `ssh`. Other backends answer `501`.
- Response `200`: `{"ok": true, "path": string}`, the new path. The same spelling returns the old path unchanged; a change of case alone is allowed on a case-insensitive disk. Renames the entry itself: a folder with what is in it, a link and not its target. Date and mode are kept.
  - Never overwrites: `409 "Path already exists"` when the name is taken, checked first and enforced by an atomic no-replace rename (`renameat2(RENAME_NOREPLACE)` on Linux, `renamex_np(RENAME_EXCL)` on macOS), on the SSH machine too.
  - `400 "Invalid name"` (empty, `.`, `..`, or containing `/` or `\`); `400` for a relative path, `..`, a parent folder that is a link, or a protected root (home, Hermes home, profile home, locked root); `403` outside the locked root or a sensitive file; `404 "Parent directory not found"` / `"Path not found"`; `409` for a live database in use, and for `EXDEV` or `EBUSY` with the system's words.
  - `501 {"code": "atomic_rename_unsupported"}` when the disk has no atomic no-replace rename; `501 {"code": "rename_backend_unsupported"}` for a backend that is neither local nor `ssh` (`docker`, `modal`, ...). An SSH machine that cannot do it answers `501` with a `detail` and possibly no `code`.
- Announced: `GET /api/status?profile=` has `fs_rename` (and `fs_rename_pending` while the SSH check runs) for a signed-in caller; see `01-auth-connection.md`.
- 0.23.6 has no such route. Measured: `POST` answers `405 {"detail": "Method Not Allowed"}` (the page catch-all takes only `GET`), `GET` answers `404 "No such API endpoint: /api/fs/rename"`. A client tells it from the route's own `404`s by the `detail`.
- Android priority: P2 — rename in the file browser (`ops/FilesApi.kt` `rename`).

### GET /api/media
- Source: `hermes_cli/web_routers/files.py:558` (`get_media`)
- Auth: dashboard session
- Request (query): `path` (required).
- Response `200`: `{"data_url": "data:image/...;base64,..."}` (snake_case key, unlike `read-data-url`). Images only (`.png .jpg .jpeg .gif .webp .svg .bmp .ico`), and only under the serving profile's `images/`, `screenshots/` or `cache/` folders. No `profile` parameter.
  - Errors: `415` not an image extension; `403` `"Path outside media roots"`; `404`; `413` above 25 MiB.
- Android priority: P2 — narrower alternative to `read-data-url`; no reason to prefer it.

### GET /api/media/proxy
- Source: `hermes_cli/web_routers/files.py:625` (`proxy_remote_media`)
- Auth: dashboard session (`_require_token`)
- Request (query): `url` (http/https). Host must be one of `fal.media`, `*.fal.media`, `fal.run`, `*.fal.run`, `v3.fal.media`, `storage.googleapis.com`.
- Response `200`: `{"data_url": ...}`. `400` not a URL; `403` host not allowed; `415` not an image; `413`; `502` upstream failure.
- Android priority: P2 — only if the phone cannot reach an image CDN that the server can.

### GET /api/files
- Source: `hermes_cli/web_routers/files.py:769` (`list_managed_files`); policy in `hermes_cli/web_server_files.py:416`
- Auth: dashboard session
- Request (query): `path` optional. Absolute path, or relative to the locked root when one exists; `..` is rejected. Default: the user's home folder (or the locked root).
- Response `200`: `{"path": string, "parent": string or null, "entries": [Entry], "root": string or null, "locked_root": string or null, "can_change_path": bool}`. `Entry`: `{"name", "path", "is_directory": bool, "size": int or null, "mtime": float or null, "mime_type": string or null, "broken_link"?: true}`, directories first.
  - Errors: `404` `"Path not found"`; `400` not a directory / not absolute / contains `..`; `403` outside the managed root.
- Android priority: P2 — a host file browser with sizes and dates, if `/api/fs/list` is not enough.

### GET /api/files/read
- Source: `hermes_cli/web_routers/files.py:827`
- Auth: dashboard session
- Request (query): `path` (required).
- Response `200`: `{"name", "path", "size": int, "mime_type", "data_url", "root", "locked_root", "can_change_path"}`. `413` above 100 MiB.
- Android priority: P2 — pairs with `/api/files`.

### GET /api/files/download
- Source: `hermes_cli/web_routers/files.py:967`
- Auth: dashboard session. On an ungated (loopback) server this single route also accepts the session token as `?token=<token>` (`hermes_cli/web_server.py:321`); behind the sign-in gate the cookie is still required.
- Request (query): `path` (required).
- Response `200`: file bytes via `FileResponse` (Range-capable, see `/api/fs/download`), `Content-Disposition: attachment`, 100 MiB cap (`413`). With request header `Sec-Fetch-Dest: audio|video` it serves inline, without the cap, media extensions only.
- Android priority: P2 — the only download URL that can be handed to Android's `DownloadManager` without custom headers (loopback servers only).

### GET, HEAD /api/files/stream
- Source: `hermes_cli/web_routers/files.py:987`
- Auth: dashboard session header/cookie, or `?ticket=` (not mintable on the dashboard surface). **The session token is never accepted in this URL.**
- Request (query): `path` (required), `profile`, `session_id`.
- Response: inline audio/video with HTTP Range (`200`/`206`/`416`), `X-Content-Type-Options: nosniff`, no size cap. Extensions: `.avi .flac .m4a .mkv .mov .mp3 .mp4 .ogg .opus .wav .webm`; others `415`.
- Android priority: P2 — source for ExoPlayer (supply the session header through a custom `DataSource`).

### POST /api/files/ticket
- Source: `hermes_cli/web_routers/files.py:920`; model `FileTicketRequest`; tickets in `hermes_cli/web_server_file_tickets.py` (download 60 s, stream 60 min)
- Auth: dashboard session
- Request: JSON `{"route": "download" | "stream", "path": string, "profile"?, "session_id"?}`.
- Response: `{"ticket": string}`, then call `/api/fs/download?...&ticket=` or `/api/files/stream?...&ticket=` with the same query.
- **Availability: `404` on a stock `hermes dashboard`** (`route_on("browser_files")`).
- Android priority: skip — not served by the target server; send the auth header instead.

### Managed-file writes (all skip)

Host file management is a dashboard feature, not a phone chat feature. Auth for all: dashboard session.

| Route | Source (`files.py`) | Request | Response |
|---|---|---|---|
| POST `/api/files/upload` | `:1035` | JSON `{path, data_url, overwrite: true}`; 100 MiB | `{"ok": true, "entry": Entry, "path", root meta}`; `409` exists |
| POST `/api/files/upload-stream` | `:1094` | multipart `file`, `path`, `overwrite` | same |
| POST `/api/files/mkdir` | `:1115` | JSON `{path}` | same |
| DELETE `/api/files` | `:1126` | JSON **body** `{path, recursive: false}` | `{"ok": true, "path", root meta}` |

### Backup transfer (`transfer.py`, all skip)

Moves a whole Hermes backup between dashboards in base64 slices. Not session or attachment transfer.

| Route | Source | Request | Response |
|---|---|---|---|
| GET `/api/ops/backup/chunk` | `transfer.py:83` | `archive`, `offset`, `length` (<= 8 MiB), `profile` | `{"data": base64, "offset", "size", "done"}` |
| POST `/api/ops/transfer/chunk` | `transfer.py:126` | JSON `{upload_id, offset, data}`; `profile` | `{"upload_id", "received"}`; `409` offset gap |
| POST `/api/ops/transfer/restore` | `transfer.py:154` | JSON `{upload_id, size}`; `profile` | import job result + `archive`, `keep_host: true` (UNVERIFIED job fields) |

Android priority: skip — desktop migration tooling. Belongs with the `/api/ops/*` routes of `05-tasks-ops.md`.

---

## Minimal Android session list and transcript

Assumes a signed-in client (file 01) and an open `/api/ws` connection (file 02).

**1. Show the chat list**

```
GET /api/sessions?limit=100&offset=0&min_messages=1&archived=exclude&order=recent&exclude_sources=cron,kanban,oneshot,tool
```

- Render each row: `title ?? preview`, `source` badge, `last_active`, `unread`, `pinned`.
- More rows: repeat with `offset += 100` while `offset + count < total`. Dedup by `id` (pinned rows repeat).
- On `503` or a network error keep the cached list. On pull-to-refresh re-read from offset 0.
- Multi-profile later: switch to `GET /api/profiles/sessions?...&profile=<name>` (limit up to 500).

**2. Open a chat with its history**

```
WS  session.resume {session_id, omit_messages: true, source: "desktop", cols: <n>}      (file 02)
GET /api/sessions/{id}/messages?limit=120&offset=0&order=latest&include_compacted=true&inline_images=false
```

- Use the response's `session_id` (resolved id) for later pages. Draw rows in array order (oldest first).
- Per row: skip `display_kind == "hidden"`; text = `display_content ?? content`; assistant thinking = `display_reasoning ?? reasoning`; each `tool_calls[i]` opens a tool card keyed by its `id`; the `role=tool` row with the matching `tool_call_id` fills its result.
- Scroll up: `offset += returned`; stop when `returned < limit`. Dedup by `id`.
- Live turn state (`running`, pending approval or clarify) comes from `session.resume`, not from REST.
- Images in user rows: parse `@image:<path>` and load `GET /api/fs/read-data-url?path=<path>` lazily. Agent files: parse `MEDIA:/abs/path`, load the same way, or `GET /api/fs/download?path=` when larger than 16 MiB.

**3. Send a photo as an attachment**

Preferred (WebSocket only):

```
WS image.attach_bytes {session_id, content_base64: <JPEG/PNG base64>, filename: "photo.jpg"}  -> {attached, path, count, ...}
WS prompt.submit      {session_id, text: "<caption>"}                                         (file 02)
```

REST alternative on stock Hermes:

```
POST /api/chat/image-upload   {"data_url": "data:image/jpeg;base64,...", "filename": "photo.jpg"}  -> {path}
WS   image.attach             {session_id, path}
WS   prompt.submit            {session_id, text}
```

- Convert HEIC/AVIF to JPEG and keep the decoded size under 25 MiB (downscale camera photos; the stored copy is re-sent in every later full transcript read unless `inline_images=false`).
- After the turn, the stored user row carries `@image:<path>`; the bubble can keep showing the local bitmap and only fall back to `read-data-url` after a reload.

**Optional writes** (P1): `GET /api/sessions/{id}/mutation-snapshot`, then `PATCH /api/sessions/{id}` with `{request_id: <uuid>, expected_revision, title | pinned | archived | unread}` or `DELETE /api/sessions/{id}?request_id=&expected_revision=&expected_generation=`. Retry once with a fresh snapshot on `409 revision_conflict` / `stale_generation`.

---

## UNVERIFIED items

1. `tool_calls[]` elements: only `id`, `function.name`, `function.arguments` are confirmed by server code; extra provider keys unknown.
2. `display_metadata` full key set per `display_kind`; `plugin_card` payload.
3. `origin_json` exact keys (believed `SessionSource.to_dict()`; column writer not traced).
4. Inner structure of `reasoning_details`, `codex_reasoning_items`, `codex_message_items`.
5. Semantics of message columns `observed`, `effect_disposition`, `api_content`, `message_uid`, `absorbed_message_uids`, `tool_call_uids`, `tool_call_uid`, `platform_message_id`.
6. PATCH/DELETE receipt shape when the write is forwarded to a separately running gateway (`session.mutate` RPC); assumed identical to the direct path.
7. `POST /api/sessions/import` per-session schema and result fields.
8. `GET /api/profiles/sessions/sidebar`: shape of the failed-load slice marker and of `profiles_failed`.
9. `scheduler_owned` semantics on cron session detail.
10. `/api/messaging/relay*` response bodies (produced by the gateway's `relay-link` control verb).
11. `PUT /api/messaging/platforms/{id}` responses other than the hot-serve branch; WhatsApp onboarding start response; catalog install result; `available[]` and env `info` keys of the platforms list.
12. `/api/chat/workspaces` `projects[]` / `repos[]` item shapes.
13. `staged_upload` descriptor of `/api/chat/file-upload`.
14. `/api/fs/list` shape on an SSH workspace backend.
15. `/api/ops/transfer/restore` job fields.
16. `Range` handling of host-local `/api/fs/download` and `/api/files/download`: inferred from Starlette `FileResponse` (pinned 1.9.0), not read in Starlette's source. `/api/files/stream` Range is asserted by the server's own docstring.
17. Whether the `photon` iMessage plugin uses a distinct `source` id.
18. Whether a reply typed in the app into a messaging-origin session is also delivered to the platform.
19. Auth details (header vs cookie, principal resolution for mutations) are summarised from `web_server.py` / `web_server_sessions.py` only; `01-auth-connection.md` is authoritative.
20. Live event payload fields in the mapping table were read from `tui_gateway/` but the protocol's owner is `02-chat-streaming.md`; if the two disagree, file 02 wins.
