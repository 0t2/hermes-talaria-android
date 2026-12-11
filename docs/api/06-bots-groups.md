# 06 — Bots, Bot Chat, group chats and bot relay

Server source: `refs/hermes-agent` at tag `v0.23.5` (commit `a428f534`). Desktop reference: `refs/hermes-agent/apps/desktop/src/plugins/hermes-bots/`.

## Summary

Everything a client needs to implement Hermes Desktop's **Bot Mode**: the bot roster, each bot's one canonical **Bot Chat**, **gateway-owned group chats** ("hosted rooms"), and the bot-to-bot relay. All of it is JSON-RPC on the chat WebSocket `/api/ws`. The envelope, ticket, framing, error frame and event frame are in [02-chat-streaming.md](02-chat-streaming.md); they are not repeated here.

What an Android implementer needs to know first:

- **A bot is a profile.** The roster is `profiles.list`, already documented in [04, Related JSON-RPC methods](04-profiles-models-capabilities.md#related-json-rpc-methods) together with `profiles.create/configure/describe/get_asset/set_asset`. This file only adds the Bot Mode parts: the `canonical_session` sub-object, `bot_mode_protocol`, and the `ui_meta["hermes-bots"]` keys Desktop writes ([section 1](#1-roster-additions-to-04)).
- **A bot's Bot Chat is identified by its NAME, never by a stored id.** It is the session titled exactly `Bot Chat` in that profile's store; the store's unique title index makes that a registry of at most one row. Resolve it every time with `session.list {profile, title: "Bot Chat", include_hidden: true}`; if absent, create it hidden and titled `Bot Chat`, adopting a concurrent winner on a title conflict ([section 2](#2-bot-chat-recipe)). After that it is an ordinary chat (`session.resume`, `prompt.submit`, approvals: file 02).
- **Group chats are server-run.** The gateway owns the room log and runs the members' turns with no client attached. The client creates a room, appends user messages (`groups.send`), polls `groups.state` + `groups.log` (pushed by `groups.changed`), and answers pending actions (`groups.approve`, `groups.stop`, `groups.retry`). Offer a control **only when `groups.capabilities.methods` lists it** ([section 3](#3-groupscapabilities-gate)).
- **Two server surfaces answer `groups.*`.** Standalone `hermes dashboard`/`hermes serve` answers through `tui_gateway/methods_groups.py` (numeric codes 4110-5126, room errors carry `data.reason`) and forwards to a running gateway that owns the room. A gateway-hosted listener (`session_authority: true`, file 02 [1.7](02-chat-streaming.md#17-two-dialects-on-the-same-route)) answers through `gateway/session_group_controls.py` (code `4001`, `message` = reason, `data.reason`). Each method notes the difference. The dev container runs `hermes gateway run` (see `../dev-environment.md`); read `gateway.ready.payload.session_authority` and handle both. **Checked:** on the dev container the socket is the legacy dialect (no `session_authority` in `gateway.ready`), yet every `groups.*` call is forwarded to the gateway and comes back in the authority shape (`4001` + `data.reason`, the authority `features` list, `seatable_profiles`). So handle `4001` + `data.reason` for groups whichever dialect the socket announces ([section 12](#12-checked-against-a-running-server)).
- **Send is idempotent and can prove non-admission.** `groups.send` takes a client `event_id`; resending the same id never posts twice. Only an error whose `data.admitted === false` proves nothing was posted, so the composer may hand the words back ([section 6](#6-send-idempotency)).
- **RoomLink and takeover controls** are available under Manage Hermes → Rooms when the selected Gateway advertises them. The replication page is a gateway transport. The two tested dialects and their different method sets are recorded in the [mobile coverage review](mobile-parity.md#room-management-recheck).

Priority legend: **P0** core, **P1** soon, **P2** later, **skip** not for a phone client.

## Index

### JSON-RPC methods (on `/api/ws`)

| Method | Purpose | Priority |
|---|---|---|
| `profiles.list` (+ `canonical_session`) | Roster with each bot's Bot Chat summary — documented in 04 | P0 |
| `session.list` `{title, include_hidden}` | Resolve a bot's Bot Chat by name | P0 |
| `session.create` `{title, hidden, follow_profile_config}` | Mint a missing Bot Chat | P0 |
| `session.title` | Eager title write that materializes the new Bot Chat | P0 |
| `profiles.configure` `ui_meta["hermes-bots"]` | Bot display metadata (title, colour, hidden, sections) — documented in 04 | P1 |
| `profiles.set_asset` | Bot avatar upload — documented in 04 | P2 |
| `groups.capabilities` | Feature gate: driver, methods, seatable profiles | P1 |
| `groups.list` | Rooms hosted on this gateway | P1 |
| `groups.state` | One room: authority/cursor, context, live driver status, pending actions | P1 |
| `groups.log` | Room event log after a cursor | P1 |
| `groups.send` | Post a user message (idempotent) | P1 |
| `groups.stop` | Cancel the room's work | P1 |
| `groups.approve` | Answer one member's pending approval | P1 |
| `groups.create` | Create a same-gateway room | P1 |
| `groups.retry` | Retry an indeterminate member turn | P2 |
| `groups.discard` | Discard an indeterminate member turn (gateway-owned rooms only) | P2 |
| `groups.continue` | Give a capped discussion one more budget | P2 |
| `groups.rename` | Rename a room | P2 |
| `groups.members.update` | Replace a room's roster: add and remove bots (1.0.0) | P2 |
| `groups.context` | Set purpose, notes, routing, lead | P2 |
| `groups.disband` | Permanently end a room | P2 |
| `groups.attachment.upload` | Stage a file for a later `groups.send` | P2 |
| `groups.attachment.download` | Read a committed room file | P2 |
| `bot_delivery.list` | A bot's unsettled teammate deliveries (read-only) | P2 |
| `groups.peer.invite` | Mint a RoomLink grant on a lending gateway | Rooms menu, when advertised |
| `groups.peer.revoke` | Revoke a RoomLink grant | Rooms menu, when advertised |
| `groups.peer.register` | Register a peer member route on the room home | Rooms menu, when advertised |
| `groups.replicate` | Ingest a replay page into a local replica | skip |
| `groups.replica_state` | A replica's coverage | Rooms menu, when advertised |
| `groups.promote` | Take over a replicated room's authority | Rooms menu, when advertised |
| `groups.demote` | Fence a stale authority | Rooms menu, when advertised |
| `bot_relay.roster.sync` | Push other connections' agents | skip |
| `bot_relay.outbox.drain` | Claim queued cross-connection DMs | skip |
| `bot_relay.deliver` | Deliver one relayed DM to a target bot | skip |
| `bot_relay.reply` | Write a relayed reply for the sender's waiter | skip |
| `bot_relay.settle` (authority only) | Finalize a non-admitted delivery | skip |
| `bot_relay.cancel` (authority only) | Cancel a delivery by id | skip |

### Server → client events

| Event | Purpose | Priority |
|---|---|---|
| `groups.changed` | A room's log/tasks/status moved; re-read it | P1 |
| `bot_relay.outbox.pending` | Relay envelope queued; drain it | skip (ignore) |

### REST (not JSON-RPC)

| Method | Path | Priority |
|---|---|---|
| POST | `/api/sessions/{id}/chat`, `/api/sessions/{id}/chat/stream` (gateway API server) | skip |
| POST/GET | `/v1/runs`, `/v1/runs/{id}`, `/v1/runs/{id}/events`, `/stop`, `/approval`, ... (gateway API server) | skip |
| any | `/api/peer/...` (`hermes_cli/web_routers/peer.py`) | skip |
| POST/GET | `/v1/room-members/*` (RoomLink, gateway to gateway) | skip |

---

## 1. Roster additions to 04

`profiles.list` itself is in [04](04-profiles-models-capabilities.md#related-json-rpc-methods). Bot Mode reads these parts of it.

### `profiles.list` — `canonical_session`, `bot_mode_protocol`

- Source: `tui_gateway/methods_profiles.py:271` (legacy), `:150` (`_canonical_session_row`), `:223` (`_profile_session_fields`); contract `tui_gateway/contracts/profiles_vault_complete_foreign_subagents.py:139` (`ProfileCanonicalSession`), `:153` (`ProfileRow`), `:177` (`ProfilesListResult`). Session authority: `gateway/session_group_controls.py:427` (`_profiles`), `:387` (`_bot_sessions`); contract `tui_gateway/contracts/canonical_projections.py:41-50`.
- Auth: the `/api/ws` ticket (file 01/02).
- Request: `include_sessions`: bool, default true. Under session authority only `include_sessions` and `profile` are accepted (`session_group_controls.py:58`); a non-bool `include_sessions` is `invalid_params`.
- Response additions:
  - `bot_mode_protocol`: bool, always `true` — the server injects the teammate-messaging protocol into every session; a client must **not** append it to SOUL.md (`methods_profiles.py:289-291`).
  - `install_id`: string — the answering machine (same value as `/api/status`).
  - per row `canonical_session`: object or null, present only with `include_sessions`:
    - `id`: string — the registry row titled `Bot Chat`.
    - `resolved_id`: string — the live compression tip (open this one).
    - `root_title`: string, `title`: string (tip's title), `preview`: string, `started_at`: number, `last_active`: number, `message_count`: int, `live_message_count`: int (optional).
    - null when there is no such row, the row's source is a denied worker source, the row was deliberately archived, or any read failed (the reader swallows errors, `methods_profiles.py:183`). A row archived by the ws-orphan reaper is unarchived on read (`:172`).
  - per row `last_session` (`ProfileSessionPreview`: `id`, `title`, `preview`, `started_at`, `last_active`, `message_count`, `live_message_count`) and `worker_session` (`id`, `source`, `title`, `last_active`): the newest human session and newest kanban/tool worker. **Never use `last_session` as the bot row's click target** (Desktop `src/AGENTS.md:82-90`).
  - Session authority differences: rows have no `previous_names`; session fields are read only for the caller's own profile and served siblings this socket may route to; other discovered profiles are metadata-only rows (`session_group_controls.py:454-497`). Session fields are filtered by owner unless the actor holds `session:operator` (`:394`).
- Caching: session fields are memoized per profile store and invalidated when `state.db`/`state.db-wal` move (`tui_gateway/profile_roster_cache.py:70-100`). Desktop polls every 5 s; that is cheap.
- Android priority: P0 — the roster and the row's preview.

### `ui_meta["hermes-bots"]` (client-defined, stored by `profiles.configure`)

- Source (server storage): `tui_gateway/methods_profiles.py:496` (`_configure_ui_meta`): key-wise merge into `profile.yaml`, `null` deletes a key, 64 KB cap on the whole `ui_meta` param (silently `applied.ui_meta: false` above it), per-key CAS via `ui_meta_expected_revisions: {"hermes-bots": <int>}`. On mismatch the reply is `applied: {ui_meta: false, ui_meta_conflicts: {key: {expected, actual}}, ui_meta_revisions: {...}}`; on success `applied.ui_meta_revisions` carries the new revision. Revisions survive deletion.
- Keys Desktop writes (`apps/desktop/src/plugins/hermes-bots/types.ts:66-96`, `BotMeta`): `title`: string (display name), `color`: string, `shape`: string, `imageKind`: `"photo"|"shape"`, `custom`: bool, `description`: string, `hidden`: bool (roster display only, `hidden-bots.ts`), `pinned`: bool, `sectionId`/`sectionName`: string|null, `groups`: string[], `group`: string|null (legacy), `screenAutoOpen`: bool, `created`: number (ms). `image` is stripped before the write (the avatar goes through `profiles.set_asset`); a legacy `chat` key (old session-id pin) is ignored and dropped (`data.ts:388-389`, `src/AGENTS.md:78-81`).
- Write recipe (`data.ts:372-420`): read `profiles.list {include_sessions:false}`, take the row's `ui_meta["hermes-bots"]` and `ui_meta_revisions["hermes-bots"]` (default 0), send `profiles.configure {name, ui_meta: {"hermes-bots": {...server, ...patch}}, ui_meta_expected_revisions: {"hermes-bots": rev}}`, re-read and retry on `ui_meta_conflicts` (Desktop: 3 attempts). Always write the whole namespace object, based on the server's current value, never on a local cache.
- Android priority: P1 read (`title`, `color`, `hidden`), P2 write. Android writes `title`, `pinned` (`false` to unpin), `hidden` (`false` to show again) and `color` with `custom: true` (`null` for Automatic; colour picks as `#rrggbb`, because Talaria web and Android read only hex; Desktop stores `hsl(...)` for a new bot's random colour and its classic picker, and its 1.0.0 default look picks from eight hex hues and draws any colour rounded to the nearest of them). Talaria web reads `title`, `color`, `hidden` and `pinned` and writes only `title` and `pinned` (it unpins by removing the key).
- Clearing a setting (both Desktop versions; v1.0.0 `profile-ops-*.js` `z()`/`V()` and `bot-state-*.js` `q()`, v0.23.6 `profile-ops-*.js` `Rn()`/`Sn()`): Desktop lays the server's `hermes-bots` object over the copy it keeps locally (`{...local, ...server}`), so a key missing on the server keeps the local value. Desktop itself clears explicitly: unhide writes `hidden: false`, unpin `pinned: false` (the bot menu in `main-*.js`), and v1.0.0's colour reset writes `color: null` with `custom: true` (`settings-general-*.js` `bp()`); its write (`data-*.js` `tt()`, v0.23.6 `Qe()`) is `{...serverMeta, ...patch}`, so `false` and `null` are stored. A client that removes the key instead leaves a Desktop that has the bot hidden, pinned or coloured as before. Android therefore writes `false` and `null`; every reader (Android, Talaria web, Desktop) reads a missing key, `false` and `null` alike. On the server only `title` (and whether the namespace exists) is read: `hermes_cli/profiles.py` `read_profile_meta`, `bots/roster_probe.py` `_bots_meta`, `tui_gateway/methods_profiles.py` `_bots_title`. The bot's description is the profile's (`PUT /api/profiles/{name}/description`, file 04), not this namespace's `description`.
- Storage detail (`_configure_ui_meta`, same in 0.23.6 and 1.0.0): each top-level `ui_meta` key is replaced whole, so a key left out of the `hermes-bots` object is removed.

`profiles.set_asset` is already in 04 (`methods_profiles.py:413`); nothing to add.

---

## 2. Bot Chat recipe

### Invariants (from source)

- Identity is `(profile, session titled exactly "Bot Chat")` (`apps/desktop/src/AGENTS.md:63-97`; `tui_gateway/methods_profiles.py:150-160`).
- Uniqueness: `CREATE UNIQUE INDEX IF NOT EXISTS idx_sessions_title_unique ON sessions(title) WHERE title IS NOT NULL` (`persistence/sqlite/_schema.py:185-186`, repaired on open by `_ensure_unique_title_index`, `:1362`). Note the comment at `tui_gateway/methods_session.py:420-427` says the opposite ("title has no DB-level UNIQUE"); the schema file is authoritative.
- Title conflicts: `_resolve_title_conflict` (`persistence/sqlite/conversation/_store/titles.py:121`) raises `Title '<t>' is already in use by session <id>` unless the holder is a compression ancestor (title moves to the tip), a deliberately archived Bot Chat (its title is released), or an empty visible ghost.
- Rename lock: a hidden session titled `Bot Chat` cannot be retitled by a user write (`titles.py:95-105`: "This is the bot's canonical Bot Chat — ..."); a visible session merely named `Bot Chat` can.
- Canonical chats are always hidden (never in the normal Sessions list). There is no session-id pointer; recency never decides the target.

### Step 1 — resolve: `session.list {title, include_hidden}`

- Source: legacy `tui_gateway/methods_session.py:440` (handler), `:412` (`_session_list_by_title`); contract `tui_gateway/contracts/sessions.py:221-248`. Session authority `gateway/session_controls.py:612-651` (`list_sessions`), contract `tui_gateway/contracts/canonical_sessions.py:171`.
- Request: `{"profile": "<bot>", "title": "Bot Chat", "include_hidden": true, "limit": 200}`. With `title` the lookup is an exact, window-free `get_by_title` (`limit` is ignored on legacy). Under session authority `profile` is used for routing and stripped (`session_controls.py:344-357`); `title` cannot be combined with `scope`, `workspace` or `picker` (`:622`).
- Response: `{"sessions": [Row]}` with zero or one row.
  - Legacy row (`methods_session.py:98`, `_session_row_summary`): `id` (registry row), `resolved_id` (compression tip — open this), `title` (registry row's title), `preview`, `started_at`, `message_count`, `source`, `_lineage_root_id`, `live_message_count`.
  - Session-authority row: `session_id` (= tip), `id` (registry root), `resolved_id`, `title`, `root_title`, `source`, `started_at`, `message_count`, `running`; result also has `scope: "stored"`.
  - Empty when: no row, the row is deliberately archived (a reaper archive is resurrected first, `:417-428`), or the source is a denied worker source.
  - Error `5006` (legacy, store failure); `4001 invalid_params` / `permission_denied` (authority).
- Match rule (Desktop `canonical-chat.ts:201-206`): accept a row whose `root_title` is `Bot Chat`, or, when `root_title` is absent (legacy), whose `title` is `Bot Chat`.
- Fail closed: a thrown lookup must **not** be read as "no Bot Chat" — show "try again", never create (`canonical-chat.ts:324-362`). An empty answer while `profiles.list` still reports `canonical_session` is suspicious (backend mid-restart): Desktop probes that id with `session.info` and creates only if it is gone, archived, or no longer titled `Bot Chat` (`:371-411`). `session.info` exists as an RPC only under session authority (`tui_gateway/contracts/canonical.py:223`); on legacy use `GET /api/sessions/{id}` (file 03) for the probe (see UNVERIFIED 3).
- Android priority: P0.

### Step 2 — open it

`session.resume {profile, session_id: resolved_id || id}` and then normal chat (file 02). Nothing Bot-Mode-specific.

### Step 3 — if absent, create: `session.create` then `session.title`

- Source: legacy `tui_gateway/methods_session.py:381` (`session.create`), contract `tui_gateway/contracts/sessions.py:118-151`; `hidden` is applied as `pending_hidden` until the row exists (`methods_session.py:326`). `session.title`: `methods_session.py:1118`, contract `sessions.py:310-321`.
- Recipe (Desktop `canonical-chat.ts:479-660`):
  1. Re-run step 1 immediately before creating (adopt-before-mint). Only one create in flight per bot.
  2. `session.create {"profile": "<bot>", "title": "Bot Chat", "hidden": true, "follow_profile_config": true}` → `session_id` (runtime id), `stored_session_id`. The stored row is lazy (does not exist until a first prompt).
  3. `session.title {"session_id": <runtime id>, "title": "Bot Chat"}` — materializes the row now and records a user-authority title, closing the window in which the auto-titler could win or a second tap could mint a duplicate. Result `{"title", "pending": bool}`.
     - Error `4022` with message `Title 'Bot Chat' is already in use by session <id>`: another writer won. Re-run step 1 and open the winner; abandon the empty new session (pruned by the server).
     - Error `4021` title required; `5007` store failure.
  4. Optional first turn: Desktop sends a localized intro (`"Hey, tell me about yourself!"`) **only** on brand-new bot creation, or as a compatibility write when step 3 failed on an old gateway. Never on a click-path re-create.
- Session authority: `session.title` is not a canonical handler (`gateway/session_controls.py:250-270`); renaming goes through `session.mutate {operation: "rename"}` instead. `session.create` is expected to accept `title`, `hidden`, `follow_profile_config` (not read from the authority handler). See UNVERIFIED 2.
- Android priority: P0.

### Peer DMs land in the same chat

`hermes peer dm` and `/v1/runs` aimed at a bot are admitted into its Bot Chat through the authority FIFO (`gateway/platforms/api_server_bot_chat.py:1-10`, `gateway/session_bot.py:1-5`). So a Bot Chat may grow turns the user did not type; render them from history as usual. Bot-authored turns carry an `author` (`tui_gateway/methods_bot_relay.py:79-98`).

---

## 3. `groups.capabilities` gate

### `groups.capabilities`

- Source: legacy `tui_gateway/methods_groups.py:243`; session authority `gateway/session_group_controls.py:173` (`capabilities`); contract `tui_gateway/contracts/groups_bot_relay.py:152-181`.
- Auth: ticket. Authority capability `session:read` (`session_group_controls.py:16`).
- Request: `{}` or `{"profile": str}`. Under session authority any other key is `invalid_params`.
- Response:
  - `protocol_version`: int (2, `gateway/hosted_rooms.py:34`).
  - `driver`: bool — the room driver (worker) is running here. Without it, every execution method answers `4123`/`4115` (legacy) or `runtime_coordination_required` (authority).
  - `persistent_process`: bool — authority: always `true`; legacy: derived from its RoomLink catalog, usually `false`.
  - `authority_gateway_id`: string — this install's id.
  - `room_link`: `{enabled: bool, profile?, catalog?, endpoint?, reason?}` — cross-gateway lending; legacy `reason` values `gateway_roomlink_secret_unavailable`, `durable_run_storage_required`, `execution_policy_unsupported` (`methods_groups.py:253-269`).
  - `features`: string[] — legacy: `authority_epoch, coordinator_fencing, room_identity, monotonic_log, idempotent_send, replayable_disband, typed_events, actor_identity, log_replication, authority_takeover`; authority: `room_identity, monotonic_log, replayable_disband, peer_renewal_horizon`.
  - `methods`: string[] — the gate. Legacy lists all 22 of `_METHODS` (`methods_groups.py:22-27`, never `groups.discard`); a forwarding backend lists only what it forwards (`methods_groups_forward.py:139-142`); authority lists `GROUP_METHODS` (`session_group_controls.py:15-35`: includes `groups.discard`, excludes `replicate`, `replica_state`, `promote`, `demote`).
  - `max_log_limit`: int (500).
  - `seatable_profiles`: string[] — authority only: local profiles this caller may seat in `groups.create`.
- Errors: none of its own on legacy (always answers); `-32601` on servers without group chats.
- Classification (Desktop `apps/desktop/docs/canonical-groups.md:9-15`): `driver: true` → gateway group chats available. `-32601` → server too old. Otherwise unavailable with Retry. For each control check `methods` (Stop `groups.stop`, Allow/Deny `groups.approve`, Retry `groups.retry`, Discard `groups.discard`, files `groups.attachment.*`, Rename, Disband). Re-read on every socket (re)open; until it succeeds offer no controls.
- Android priority: P1.

---

## 4. Group chat methods

Shared shapes (`tui_gateway/contracts/groups_bot_relay.py:22-77`):

- **Room**: `room_id`, `name`, `members`: [Member], `authority_gateway_id`, `authority_epoch`: int, `revision`: int, `created_at`, `updated_at`: number, `idempotent`: bool, `disbanded_at`: number|null, `latest_seq`: int|null, plus branch-only `adopted`, `claim_event`, `authority_claim`, `event`.
- **Member**: `member_id`, `profile`, `handle`, `display_name`, `target`: `{kind: "local", profile}` or `{kind: "peer", peer_id, installation_id, profile, capability_digest}`.
- **RoomEvent**: `room_id`, `seq`: int, `event_id`, `kind`, `actor`: `{kind, id, profile?, display_name?, connection_id?}`, `authority_epoch`, `payload`: object, `created_at`, `idempotent`.
- Event kinds by actor (`gateway/hosted_rooms.py:61-69`): user `message.user`; member `message.member`; gateway `member.unavailable, room.activity, room.assignment, room.continued, room.routed, room.stop_requested, turn.deferred, turn.reassigned, turn.cancelled, turn.failed, turn.settled, turn.started`; system `authority.claimed, authority.lost, room.context_set, room.created, room.disbanded, room.members_changed, room.renamed`.
- `message.user` payload: `{text, thread_id, attachments?}`; `message.member` payload: `text`, `thread_id`, `member_id`, `member_index`, `round_index`, `task_id`, `turn_id`, `discussion_event_id` (`gateway/hosted_room_discussion.py:71-74`). Other payloads: UNVERIFIED 5.
- Identifiers (`room_id`, `event_id`, `member_id`, `handle`, `thread_id`, `cancel_id`): `^[A-Za-z0-9][A-Za-z0-9._:-]*$`, at most 128 chars (`persistence/gateway/hosted_rooms.py:103-104`). A UUID fits.
- Every method accepts an optional `profile` (`ProfileParams`). Desktop always sends the room's profile. Under authority a `profile` that does not match the socket's home is `profile_mismatch` (`session_group_controls.py:76-80`).
- Every legacy method first tries to forward to a ready gateway that owns the room (`tui_gateway/methods_groups_forward.py:151`); a forwarding failure answers `5124` ("The Hermes gateway did not answer" / "not ready yet"), a bad profile `4000`.

### `groups.list`

- Source: legacy `tui_gateway/methods_groups.py:440`, forward merge `methods_groups_forward.py:186`; authority `session_group_controls.py:186`; contract `groups_bot_relay.py:187-199`.
- Request: `include_disbanded`: bool, `limit`: int 1-500 (default 500), `offset`: int ≥ 0.
- Response: `{"rooms": [Room], "next_offset": int|null}`, most recently changed first. Authority pages only rooms this actor may see; `next_offset` is an underlying cursor, pass it back unchanged.
- Errors: `5110` (legacy); `4001 invalid_params|permission_denied` (authority).
- Android priority: P1.

### `groups.state`

- Source: legacy `methods_groups.py:464`; authority `session_group_controls.py:249`; shared builder `gateway/hosted_room_context.py:52` (`groups_state_result`); contract `groups_bot_relay.py:218-288`.
- Request: `room_id`: str, `include_disbanded`: bool (set true to observe a disband instead of getting "not found").
- Response: `{room: Room, context?: Context, driver_status?: DriverStatus, change_events?: true}`.
  - `context` (live rooms): `purpose`, `notes`, `routing`: `everyone|lead|auto`, `lead_member_id`.
  - `driver_status` (only with a running driver): `running`, `working`, `blocked`: bool; `counts`: `{status: int}`; `pending_actions`: list; `member_activity`: `[{member_id, status: queued|running|stopping, thread_id?, round_index?, started_at?, tool?, progress_at?}]`; `last_error`: str|null; `max_rounds`, `max_continues`: int; `routing_modes`: str[]; `peer_routes`: `[{room_id, member_id, status}]`.
  - `pending_actions` rows: retry/discard `{kind, member_id, task_id, execution_generation}` (`tui_gateway/hosted_room_service.py:81`); approval `{kind: "approval", member_id, task_id, execution_generation, run_id, session_id, request_id, approval: {request_id, choices: ["once","deny"], command?, description?, ...}}` (`tui_gateway/hosted_room_driver.py:597-606`); preparation stall Retry `{task_id: "prepare:<room_id>", ...}`.
  - `change_events: true` means this backend pushes `groups.changed`; a forwarding backend strips it (`methods_groups_forward.py:135-138`), so keep the fast poll.
- Errors: legacy `4114` room error (`data.reason` when present), `5115`; authority `4001` + reason (`not_found`, `permission_denied`, ...).
- Android priority: P1.

### `groups.log`

- Source: legacy `methods_groups.py:637` (passthrough to `gateway/hosted_rooms.py:996`, `read_events`); authority `session_group_controls.py:258`; contract `groups_bot_relay.py:341-358`.
- Request: `room_id`, `since_seq`: int ≥ 0 (default 0), `limit`: 1-500 (default 100), `include_disbanded`: bool.
- Response: `{events: [RoomEvent], cursor: int, latest_seq: int, has_more: bool, authority: {gateway_id, epoch}}`. Pages are also bounded at 2 MiB (`hosted_rooms.py:45`).
- Errors: legacy `4112` (+ `reason`), `5113`; authority `4001` + reason.
- Android priority: P1.

### `groups.send`

- Source: legacy `methods_groups.py:475`; service `tui_gateway/hosted_room_service.py:945`; payload check `gateway/hosted_room_discussion.py:225` (`validate_user_payload`); id mapping `gateway/hosted_rooms.py:235` (`user_event_id`); authority `session_group_controls.py:159-166`, `:313`; contract `groups_bot_relay.py:294-307`.
- Auth: authority capability `session:submit`.
- Request:
  - `room_id`: str.
  - `event_id`: str — client retry key (UUID). Stored as `user:<sha256(event_id)>`.
  - `payload`: exactly `{text: str, thread_id: str, attachments?: [Manifest]}`; any other key is refused. `text` ≤ 64 KiB UTF-8, trimmed; text or attachments required. `thread_id`: a new conversation uses its own `event_id` (Desktop `canonical-group-send.ts:96-108`); a reply uses the parent's `thread_id`. Manifest entries are exactly `{attachment_id, kind: image|pdf|file, name, size, mime}` from `groups.attachment.upload`; ≤ 8 per message, ≤ 15 MB each, ≤ 25 MB total (`session_rules/hosted_attachments.py:16-18`, `:90-134`).
- Response: `{event: RoomEvent, client_event_id: <your event_id>, accepted: true, driver_started: true}`. A resend with the same `event_id` and same payload returns the original event (`idempotent: true`).
- Errors:
  - legacy `4123` "Group Chat worker is unavailable..." with `data: {admitted: false}`; `4111` room error (`data.reason`, plus `admitted: false` if refused before commit); `5112` other (`admitted: false` if refused before commit); `5124` forwarding (`admitted: false` when refused before forwarding).
  - authority `4001`, `message` = reason (e.g. `runtime_coordination_required` with `admitted: false`, `invalid_params`, `permission_denied`, `not_found`).
  - A same `event_id` with different content fails (`EventConflictError`, not `admitted: false`).
  - Once the user event is committed, a later preparation failure is not an error: the event is returned and the driver reports it in `driver_status.last_error` / pending Retry (`hosted_room_service.py:961-974`).
- Android priority: P1.

### `groups.stop`

- Source: legacy `methods_groups.py:559`; service `hosted_room_service.py:985`; authority `session_group_controls.py:350`; contract `groups_bot_relay.py:384-393`.
- Request: `room_id`, `cancel_id`: str (optional; server mints one). Keep one `cancel_id` per user Stop and reuse it on retry: the fence event id is derived from it (`hosted_rooms.py:919-928`).
- Response: `{cancelled: int}` — can be 0; excludes deferred peer turns whose stop is unconfirmed. Treat as "Stop requested" until `driver_status` shows no live work, no pending actions and no unfinished counts.
- Errors: legacy `4115` "hosted room driver is unavailable", `5116`; authority `4001 runtime_coordination_required` etc.
- Android priority: P1.

### `groups.approve`

- Source: legacy `methods_groups.py:575`; authority `session_group_controls.py:335-346`; contract `groups_bot_relay.py:409-425`, authority `canonical_projections.py:64-66`.
- Auth: authority capability `session:approve`.
- Request: `room_id`, `member_id`, `task_id`, `execution_generation`: int ≥ 1, `choice`: `once|deny` (authority accepts only these two; offer only choices listed in `approval.choices`), `request_id`: non-empty str. All copied from the `pending_actions` row.
- Response: `{approved: true, result: object}` — the local `approval.respond` answer or a peer's run-action receipt. Seen on the dev container for a local member: `result: {status: "resolved", prompt_id}` (source suggested a `resolved` int; it is not there). A second answer to the same request: `4001 request_failed`, `data.reason: "room approval is no longer pending"`.
- Errors: legacy `4115`, `5119`; authority `4001 invalid_params`, `room approval is no longer pending`.
- Android priority: P1.

### `groups.create`

- Source: legacy `methods_groups.py:454` (`service.create_room`); authority `session_group_controls.py:221`; roster rules `gateway/hosted_room_discussion.py:298` (`validate_roster`); contract `groups_bot_relay.py:202-215`.
- Auth: authority capability `session:control`.
- Request: `room_id`: client-minted (UUID; also the idempotency key), `name`: str ≤ 200, `members`: 2-6 rows `{member_id, profile, handle, display_name?, target?}`. Local member: `member_id = profile`, `target: {kind: "local", profile}` (Desktop `canonical-groups.ts:216-236`). Profiles, handles and member ids unique (case-insensitive); handles `all`/`everyone` reserved; connection fields (`connectionId`, `targetProfile`, ...) refused. Authority seats only `seatable_profiles`. Legacy `authority_gateway_id` param is ignored.
- Response: `{room: Room}`; a retry with identical params returns the same room.
- Errors: legacy `4123` worker unavailable, `4110` room error (messages include `room_id belongs to a disbanded room`, `room_id already exists with different state`, `room_id already belongs to a different authority`), `5111`; authority `4001 invalid_params` with `data.field: "members"`, `data.detail` naming the refused member.
- Android priority: P1 (same-gateway only).

### `groups.retry`

- Source: legacy `methods_groups.py:586`; authority `session_group_controls.py:321-333`; contract `groups_bot_relay.py:428-451`.
- Request: `room_id`, `task_id`, `member_id`, `execution_generation` (authority: all required, generation ≥ 1).
- Response: `{retried: true, task: {room_id, task_id, thread_id, turn_id, status, execution_generation, cancel_generation}}`.
- Errors: legacy `4115`, `5118`; authority `4001`.
- Android priority: P2.

### `groups.discard`

- Source: legacy `methods_groups.py:604` (answers `4127` "Only the Hermes gateway that owns this Group Chat can discard its work." unless forwarded; `5125`); authority `session_group_controls.py:321-333`; contract `tui_gateway/contracts/canonical.py:640-654`.
- Request: `room_id`, `member_id`, `task_id`, `execution_generation`.
- Response: `{discarded: true, task: TaskReceipt}`.
- Refusal reasons Desktop handles: `session_busy`, `peer_unreachable` (`canonical-groups.md:47`).
- Android priority: P2.

### `groups.continue`

- Source: legacy `methods_groups.py:567`; authority `session_group_controls.py:352`; contract `groups_bot_relay.py:396-406`.
- Request: `room_id`, `discussion_event_id` (from a `room.activity` event with status `bounded`).
- Response: `{continued: true, event: RoomEvent}` (`room.continued`).
- Errors: legacy `4128`, `4115`, `5126`; authority `4001`.
- Android priority: P2.

### `groups.rename`

- Source: legacy `methods_groups.py:629` → `gateway/hosted_rooms.py:855`; authority `session_group_controls.py:259`; contract `groups_bot_relay.py:310-320`.
- Request: `room_id`, `event_id` (idempotency), `name` (trimmed, ≤ 200).
- Response: `{room: Room}` (with `event`).
- Errors: legacy `4117`, `5117`; authority `4001`.
- Android priority: P2.

### `groups.members.update`

- Hermes 1.0.0 only (0.23.6 does not list it in `groups.capabilities.methods`). Source (1.0.0): legacy `tui_gateway/methods_groups.py:465`; authority `gateway/session_group_controls.py:170`; store `persistence/sqlite/gateway/hosted_rooms.py:692` (`replace_members`); rules `session_rules/hosted_rooms.py:220` (`check_member_edit`) and `gateway/hosted_room_discussion.py:309` (`validate_roster`).
- Request: exactly `room_id`, `event_id` (idempotency; the server stores it as `members:<event_id>`), `expected_revision` (the room's `revision` as last read), `members`: the **whole** new roster, 2-6 rows. Seats that stay are sent back as the room holds them (`member_id`, `profile`, `handle`, `display_name?`, `target?`, nothing else); a new seat is shaped as in `groups.create`. A new local profile must be in `seatable_profiles`.
- Order of checks: the same `event_id` with the same roster and revision returns the room (a different payload under it is a conflict); a `revision` or log position that moved is a conflict; a roster equal to the current one returns the room **with no event**; a room with work in progress is busy; then the edit rules; then `room.members_changed` (actor `system/room-control`, payload `{previous_members, members, expected_revision}`) is appended and `revision` goes up by one.
- Edit rules: a kept seat must be identical (one stored without a target may only gain its own local target); a bot from another gateway can be neither added nor removed; a former member's handle or identity (checked against the roster and every earlier `previous_members`) cannot go to a different bot, so a bot that comes back reuses its old `member_id` and `handle`; the lead cannot be removed while routing is `lead`.
- Response: `{room: Room}`.
- Errors, on the authority path `4001` with `data.reason`, on the legacy path room code `4129` with `data.reason` (other `5127`, worker `4123`). The message is the rule's English sentence; two cases can share a reason:
  - `room_membership_busy`: work in progress.
  - `room_membership_conflict`: the room changed since it was read. Re-read `groups.state` and let the user edit again.
  - `room_membership_peer`: "Adding a Bot from another gateway is only available when creating a room." / "... cannot be removed from this room yet."
  - `room_membership_identity`: "Existing member identities must be kept unchanged." / "A former member's handle (identity) cannot be reused ..."
  - `room_membership_lead`: "Change the room's lead before removing it."
  - `authority_conflict`: another gateway manages the room.
  - `invalid_params` with `field: "members"` and a `detail` naming the seat (count, duplicates, reserved handle, unknown field, "A new Bot must be eligible on this gateway.", or a bot that cannot be seated).
  - `runtime_coordination_required`: no worker.
- Android priority: P2 — Members in a room's details (`GroupConnection.updateMembers`).

### `groups.context`

- Source: legacy `methods_groups.py:633` → `gateway/hosted_room_context.py:66`; authority `session_group_controls.py:260`; contract `groups_bot_relay.py:323-338`.
- Request: `room_id`, `event_id`, `purpose`: str, `notes`: str, `routing`?: `everyone|lead|auto`, `lead_member_id`?: str (omitted routing keeps the current one).
- Response: `{context: Context, event: RoomEvent}`.
- Errors: legacy `4125`, `5121`; authority `4001`.
- Android priority: P2.

### `groups.disband`

- Source: legacy `methods_groups.py:511`; authority `session_group_controls.py:266` (`_disband`); contract `groups_bot_relay.py:364-381`.
- Request: `room_id`, `cancel_id`?: str.
- Behaviour: stops all work and waits for acknowledged Stop, revokes peer routes (up to 3 passes), then tombstones. Idempotent.
- Response: `{tombstone: {room_id, disbanded_at, idempotent, history_expired?, event?}}`. Only a tombstone with this `room_id` and a numeric `disbanded_at` confirms the end (Desktop `canonical-groups.ts:114`).
- Refusal reasons (`error.data.reason`): `peer_unreachable`, `room_stop_pending`, `member_home_unknown`, `room_disbanding_retry`, `peer_revoke_unsupported`, `runtime_coordination_required`; a message containing `still stopping` (Desktop `canonical-groups.ts:97-107`). Codes: legacy `4123`, `4113`, `5114`; authority `4001`.
- Android priority: P2.

### `groups.attachment.upload`

- Source: legacy `methods_groups.py:490` → `gateway/session_hosted_attachments.py:51` (`store_upload`); authority `session_group_controls.py:153-158`; contract `tui_gateway/contracts/canonical.py:595-621`.
- Request: `room_id`, `upload_id` (idempotency), `kind`: `image|pdf|file`, `name` (basename ≤ 255), `mime`, `data_base64` (≤ 15 MB decoded). Uncommitted uploads expire after 1 h.
- Response: `{attachment_id: "att_<32 hex>", kind, name, size, mime, sha256, state, created_at, idempotent, event_id?}`. Put `{attachment_id, kind, name, size, mime}` into the `groups.send` manifest.
- Errors: legacy `4123`, `4125`, `5121`; authority `4001 invalid_params`, `runtime_coordination_required`.
- Android priority: P2.

### `groups.attachment.download`

- Source: legacy `methods_groups.py:502` → `session_hosted_attachments.py:66` (`read_download`); contract `canonical.py:624-637`.
- Request: `room_id`, `event_id` (the message that carries it), `attachment_id`.
- Response: the attachment fields plus `data_base64`.
- Errors: legacy `4115`, `4126`, `5123`; authority `4001`.
- Android priority: P2.

### RoomLink grants and replica takeover

Manage Hermes → Rooms offers grant issuance, registration, revocation, replica status, promotion and demotion when supported by the selected server. The replication service delivers log pages using `groups.replicate`. The [test setup](../test-environment.md) covers a remote member reply and a manual takeover on the two supported server dialects.

| Method | Source | Codes | Notes |
|---|---|---|---|
| `groups.peer.invite` | `methods_groups.py:281`; authority via `gateway/session_group_peers.py` (`TARGET_METHODS`, `session_group_controls.py:92`); contract `groups_bot_relay.py:533`, `canonical.py:662` | `4120` | Authority needs `session:operator`. `ttl_seconds` 60-86400. Returns `{grant, target_profile, catalog, endpoint}`. |
| `groups.peer.revoke` | `methods_groups.py:313`; contract `groups_bot_relay.py:555` | `4122` | `{grant}` → `{revoked: true}`. |
| `groups.peer.register` | `methods_groups.py:328`; authority `session_group_controls.py:167`; contract `groups_bot_relay.py:567` | `5120`, `4121` | Probes the target, registers the route. |
| `groups.replicate` | `methods_groups.py:644` → `gateway/hosted_room_replicas.py` (`ingest_page`) | `4116`, `5116` | Legacy only. |
| `groups.replica_state` | `methods_groups.py:650` | `4117`, `5117` | Legacy only. |
| `groups.promote` | `methods_groups.py:656` | `4118`, `5118` | Legacy only; requires `confirm: true`. |
| `groups.demote` | `methods_groups.py:668` | `4119`, `5119` | Legacy only. |

---

## 5. Events

### event `groups.changed`

- Source: `tui_gateway/change_watcher.py:480` (watch, 0.5 s check, 1 s broadcast floor `:485`), payload `:434` (`_groups_changed_payload`); contract `tui_gateway/contracts/events.py:893-903`.
- Frame: global broadcast (`session_id: ""`), `payload: {room_ids?: string[], broadcast_id: "<replay_epoch>:<n>"}`. No `room_ids` means process-wide state moved: every open room re-reads. The same `broadcast_id` can arrive once per open socket; read once.
- On receipt: re-read `groups.state`, then `groups.log` if `room.latest_seq` > your cursor.
- Session authority: `groups.state` also claims `change_events: true` (same builder); whether the gateway-hosted socket delivers `groups.changed` is UNVERIFIED 6.
- Android priority: P1.

### event `bot_relay.outbox.pending`

- Source: `tui_gateway/change_watcher.py:477`; contract `events.py:887`. Payload `{}`.
- Meaning: a cross-connection DM envelope is queued; Desktop drains with `bot_relay.outbox.drain` (`apps/desktop/src/plugins/hermes-bots/relay.ts:828`).
- Android priority: skip — ignore it. A single-connection phone client must **not** drain the outbox (claiming envelopes without delivering them loses them).

---

## 6. Send idempotency

- Make one intent per room: `{event_id: uuid, payload}`, persisted before the first request.
- Before each request leaves, count it as an attempt. On a reply with `client_event_id == event_id` (and `accepted: true`) the message is posted: drop the intent.
- On an error with `data.admitted === false` that request posted nothing; subtract it. When no attempt may have posted, give the words back for editing.
- Any other outcome (timeout, socket drop, unmarked error) keeps the intent; **Retry resends the same `event_id` and identical payload**, which never posts twice (`gateway/hosted_rooms.py:870-872`, `:235`). Do not edit the payload of an intent that may have posted.
- Codes that can carry the proof: `4001`, `4111`, `4123`, `5112` (and `5124` from a forwarding backend). A code without `admitted: false` proves nothing (`apps/desktop/docs/canonical-groups.md:45`; journal in `canonical-group-send.ts`).

## 7. Polling model

- Legacy `groups.state` with `change_events: true`: push-driven, poll every 15 s as a backstop. Without it (or through a forwarding backend): poll every 2 s while the room is visible (`canonical-group-workspace.tsx:46-49`).
- Each read: `groups.state` first. Reset the local log when `room.authority_epoch` differs from the one you hold, or `room.latest_seq` is below your last seq (`:269-275`). If `latest_seq == cursor`, skip the log. Otherwise loop `groups.log {since_seq: cursor, limit: 100}`: keep only `seq > cursor`; a page with a gap, or `has_more: true` with no new events, is an invalid cursor (show an error, re-read from 0 next time); advance `cursor` to the last seq; stop when `has_more` is false (`:246-262`, `roomLogPageAfter`).
- The log is append-only with one `seq` per event within an epoch; the view is always a prefix of it.
- Room list: re-read `groups.list` on socket (re)open, after a create/disband, and on a slow timer.

## 8. Error codes specific to groups and bots

Legacy (`tui_gateway/methods_groups.py`, `_room_method` `:202`): a room-store error maps to the method's room code with `data: {reason}` when the error has one; anything else to the method's general code; a refusal that admitted nothing adds `data.admitted: false`.

| Code | Meaning |
|---|---|
| 4110 / 5111 | `groups.create` room error / other |
| 4111 / 5112 | `groups.send` room error / other |
| 4112 / 5113 | `groups.log` |
| 4113 / 5114 | `groups.disband` |
| 4114 / 5115 | `groups.state` |
| 4115 | "hosted room driver is unavailable" (stop, continue, approve, retry, download) |
| 4116-4119 / 5116-5119 | replicate, replica_state/rename, promote, demote (codes are shared between methods: match by method, not code) |
| 4117 / 5117 | `groups.rename` |
| 4120 / 4122 | `groups.peer.invite` / `groups.peer.revoke` |
| 4121 / 5120 | `groups.peer.register` no driver / other |
| 4123 | "Group Chat worker is unavailable. Restart the Hermes gateway and try again." (create, send, upload, disband); send adds `admitted: false` |
| 4125 / 5121 | `groups.context` and `groups.attachment.upload` |
| 4126 / 5123 | `groups.attachment.download` |
| 4127 / 5125 | `groups.discard` on a backend that does not own the room |
| 4128 / 5126 | `groups.continue` |
| 4129 / 5127 | `groups.members.update` (1.0.0) |
| 5124 | Owning gateway not ready / did not answer (forwarding). Retry later. |
| 4000 | Forwarding: profile unavailable |
| 5110 | `groups.list` |
| 4090 / 4092 / 5094 | `bot_relay.deliver`: invalid params / unknown profile (`reason: unknown_profile`) / target unreachable (`reason: runtime_unavailable`) |
| 4093 / 4094 / 5095 | `bot_relay.reply` |
| 5090 / 5091 | `bot_relay.roster.sync` / `bot_relay.outbox.drain` |
| 5096 | `bot_delivery.list` |
| 4021 / 4022 / 5007 | `session.title`: empty / title conflict or canonical rename lock / store |
| 5006 | `session.list` store failure |

Session authority (`gateway/session_controls.py:414-424`, `_refusal_data` `:23`): `{"code": 4001, "message": <reason or store text>, "data": {"reason", "field"?, "detail"?, "admitted"?: false}}`; `5001 storage_unavailable`; `-32601 unknown_method` for methods it does not serve (`:399-405`).

Reasons a client should recognise: `invalid_params`, `permission_denied`, `profile_mismatch`, `not_found`, `runtime_coordination_required`, `session_busy`, `peer_unreachable`, `peer_revoke_unsupported`, `member_home_unknown`, `room_stop_pending`, `room_disbanding_retry`, `room approval is no longer pending`, `unknown_outcome` (bot delivery: never resend). Show the reason in words; never retry an execution method automatically except a Send with the same `event_id`.

---

## 9. Bot relay and teammate deliveries

All of these are Desktop plumbing for bots on **different connections** (`tui_gateway/methods_bot_relay.py:1-7`). A phone client talking to one gateway does not need them; bot-to-bot messaging on one gateway (`message_agent`) is done server-side.

| Method | Source | Request | Result |
|---|---|---|---|
| `bot_relay.roster.sync` | `methods_bot_relay.py:31`; authority `gateway/session_bot.py:675` | `agents`: `[{profile, handle, connection_id, connection_label, title, description, online}]` | `{count}` |
| `bot_relay.outbox.drain` | `methods_bot_relay.py:56`; authority `session_bot.py:675` | `{}` | `{envelopes: [{id, created_at, from_profile, from_handle, target_connection, target_profile, target_handle, message}]}` (claimed atomically) |
| `bot_relay.deliver` | `methods_bot_relay.py:67`; authority `session_bot.py:785`; contract `groups_bot_relay.py:643-682` | `id`, `profile` (target), `message`, `from_profile?`, `from_handle?`, `from_connection?` (authority: `id, profile, message, session_id?, author?, notification_category?`) | `{status, delivery_id, profile_home, session_id, admission_id?, refused?: true, message, reply?, retry_admission_id?, error?, reason?, target_state?: idle|working|waiting_approval|waiting_clarify|paused}` |
| `bot_relay.reply` | `methods_bot_relay.py:125`; authority `session_bot.py:675` | `id`, `reply?`, `error?`, `reason?` | `{ok: true}` |
| `bot_relay.settle` | authority only: `session_bot.py:880`; contract `canonical_projections.py:105` | as deliver | deliver receipt |
| `bot_relay.cancel` | authority only: `gateway/session_bot_cancel.py:20`; contract `canonical_projections.py:78-91` | `id`, `profile?`, `author_id?` | `{delivery_id, status: cancelled|stopping|finished, receipt_status}` |

Android priority: skip for all six.

### `bot_delivery.list`

- Source: legacy `tui_gateway/methods_bot_relay.py:143`; authority `gateway/session_teammate_waits.py:38`; contract `groups_bot_relay.py:699-733`.
- Request: `profile`: the **sender** bot (legacy default `default`). Authority accepts only `profile` and lists the socket's own profile.
- Response: `{sender: str, deliveries: [{delivery_id, target, target_handle, state: queued|claimed|working|waiting_on_you|failed, since: number, preview: str, waiting_on?: str, reason?: str, error?: str}]}`, newest first. `waiting_on_you` (a target's turn parked on an approval/clarify) is only reported by the authority; legacy rows carry durable state only. `reason: unknown_outcome` means the target may have acted: never resend.
- Errors: legacy `4092` (`reason: unknown_profile`), `5096`; authority `4001 permission_denied|invalid_params|storage_unavailable`.
- Desktop: polled on the 5 s roster cadence for the Bot Chat "waiting on teammates" strip (`teammate-waits.tsx:7-12`, `:118`).
- Android priority: P2 — read-only status strip.

---

## 10. REST peer routes (skip)

These exist for `hermes peer` (another agent) and gateway-to-gateway RoomLink, not for a dashboard client.

- `POST /api/sessions/{id}/chat`, `POST /api/sessions/{id}/chat/stream`, `POST /v1/runs` and `/v1/runs/{id}[/events|/stop|/approval|/steer|/resolve-unknown]` — the gateway's API server (`gateway/platforms/api_server.py:1569-1601`, capability table `:60-80`), bearer `API_SERVER_KEY`. Under session authority a peer turn aimed at a bot is admitted into its Bot Chat (`gateway/platforms/api_server_bot_chat.py:1-10`). Priority: skip.
- `/api/peer/...` and `/api/peer/p/<profile>/...` on the dashboard (`hermes_cli/web_routers/peer.py:277`, routes `:43-60`): forwards a short-lived peer pass to the API server; a messaging pass reaches only the canonical Bot Chat. Priority: skip.
- `/v1/room-members/invitations|capabilities|grants/refresh|grants/revoke|runs/close` (`gateway/platforms/api_server_room_grants.py:87-91`): RoomLink, grant-authenticated. Priority: skip.

---

## 11. Recommended Android flow

1. **Roster.** On socket open (after `gateway.ready`), call `profiles.list {}`; repeat every 5 s while the roster is visible (or on `sessions.changed`). For each row show `ui_meta["hermes-bots"].title` → `display_name` → `name`; skip rows with `ui_meta["hermes-bots"].hidden == true` unless "show hidden" is on; avatar via `profiles.get_asset` only when `has_avatar`. Preview and time come from `canonical_session` (`preview`, `last_active`), never from `last_session`. Show "working" when `worker_session.last_active` is recent.
2. **Open a bot's Bot Chat.**
   1. `session.list {profile, title: "Bot Chat", include_hidden: true}`. Error → toast "try again"; do not create.
   2. Match a row (`root_title` or, if absent, `title` == `Bot Chat`) → `session.resume {profile, session_id: resolved_id || id}` → chat as in file 02.
   3. No row and `canonical_session` is null → create: re-check step 1, `session.create {profile, title: "Bot Chat", hidden: true, follow_profile_config: true}`, then `session.title {session_id, title: "Bot Chat"}`; on `4022` "already in use" re-run step 1 and open the winner. Open the new session. No intro turn.
   4. No row but `canonical_session` is non-null → probe that id (`GET /api/sessions/{id}`); create only if it is gone, archived, or no longer titled `Bot Chat`; otherwise ask the user to retry.
   5. Keep one creation in flight per bot. Never store the session id as identity (a cache for speed is fine, but re-resolve on every open).
3. **List and open a group.** `groups.capabilities {}` → if `-32601`, hide groups; if `driver: false`, show "group driver unavailable". Keep `methods`. `groups.list {limit: 100, offset}` until `next_offset` is null; show `name`, members, `updated_at`; skip rooms with `disbanded_at`. Opening a room: `groups.state {room_id, include_disbanded: true}` then the log loop of [section 7](#7-polling-model). Render `message.user` as "You", `message.member` under `actor.display_name || actor.profile`, `turn.failed` / `turn.cancelled` / `turn.deferred` / `room.activity(bounded)` / `room.disbanded` as notices; treat all member text as untrusted (no auto-loading of images, links or `MEDIA:` paths). Listen for `groups.changed` when `change_events` is true; poll every 2 s otherwise.
4. **Send.** Only if `groups.send` is in `methods`. Persist an intent `{event_id: uuid, payload: {text, thread_id}}` (`thread_id` = `event_id` for a new thread, parent's for a reply), send `groups.send {room_id, event_id, payload}`, follow [section 6](#6-send-idempotency). After success the next state/log read shows the `message.user` event and member turns.
5. **Stop / approve.**
   - Stop (if `groups.stop` listed): show while `driver_status.working` or a Send is in flight; `groups.stop {room_id, cancel_id}` with one `cancel_id` per tap, reused on retry. Say "Stop requested" until `driver_status` has no live work and no `pending_actions`.
   - Approvals (if `groups.approve` listed): for each `driver_status.pending_actions` row with `kind: "approval"`, show the member, `approval.description` and `approval.command`, and buttons for each of `approval.choices` (`once`, `deny`). Send `groups.approve {room_id, member_id, task_id, execution_generation, choice, request_id}` with the row's exact values. A "no longer pending" refusal → it settled elsewhere; just refresh.
   - Retry (P2, if listed): `kind: "retry"` rows → `groups.retry {room_id, member_id, task_id, execution_generation}` after a confirmation.

---

## 12. Checked against a running server

Run on 2026-11-30 against the dev container (Hermes v0.23.5, `gateway run`, profiles `alice` and `bob`) with
`scripts/bots-probe.ts alice bob` and `scripts/rpc-probe.ts` (see [../dev-environment.md](../dev-environment.md)).

| Area | What was run | Result |
|---|---|---|
| Dialect | `gateway.ready` | Legacy: payload keys `skin, change_events, heartbeat, replay_epoch`, no `session_authority`. Group calls still answer in the authority shape (see the summary). |
| Roster | `profiles.list` | `bot_mode_protocol: true`, `install_id`; `canonical_session: null` before a Bot Chat exists, then the full object (`id`, `resolved_id`, `root_title`, `title`, `preview`, `started_at`, `last_active`, `message_count`, `live_message_count`). |
| Bot Chat | `session.list {title}` → `session.create {profile, title, hidden, follow_profile_config}` → `session.title` → `session.list`; a second create + title | As specified. `session.create` returns `info.lazy: true`; `session.title` returns `{pending: false}` and the row exists at once. The second title is `4022 Title 'Bot Chat' is already in use by session <id>`. Legacy list row has no `root_title`, so match on `title`. **Not in the spec:** the title lookup returns the hidden Bot Chat even without `include_hidden`. |
| Capabilities | `groups.capabilities` | `driver: true`, `persistent_process: true`, `room_link: {enabled: false, reason: "endpoint_required"}`, 19 methods (includes `groups.discard`; no `replicate`/`promote`/`demote`), `seatable_profiles` lists all four profiles. |
| Create | `groups.create` twice with one `room_id`; one with a single member | Same room both times; one member → `4001 invalid_params`, `data: {field: "members", detail: "members must contain between 2 and 6 entries"}`. |
| Send | `groups.send`; same `event_id` again; a payload with an extra key | `accepted: true`, event `seq: 1`, `actor: {kind: "user", id: "desktop"}`; the resend returns the same event with `idempotent: true`; the extra key → `4001 invalid_params`, `admitted: false`. |
| Turns | log polled every 2 s | Members answer in turn (alice, then bob, then alice), not in parallel. Kinds: `message.user`, `message.member` ×3, `turn.settled` ×3, `room.activity`. `driver_status.counts` keys seen: `running`, `settled`, `failed`, `cancelled`. `groups.changed` was pushed on the legacy socket (5 times in one round). |
| Failure | a member with no model key | Not a send error: the send is accepted, then `turn.failed` with `payload.error` (full provider message), `reason_code: "unknown"`, `member_id`, `task_id`, `turn_id`, and `room.activity {reason_code: "silent_round", status: "settled"}`. |
| Approval | a member asked to run `rm -rf /tmp/...` (`approvals.mode: manual`) | `pending_actions` row: `kind: "approval"`, `member_id`, `task_id`, `execution_generation: 1`, `run_id: null`, `session_id`, `request_id`, `approval: {kind, prompt_id, execution_generation, command, description, choices: ["once","deny"], timeout_s: 300, request_id}`. `groups.approve` deny → `{approved: true, result: {status: "resolved", prompt_id}}`; repeat → `4001 request_failed`, "room approval is no longer pending". No `approval` server request reaches the socket. |
| Stop | `groups.stop` idle, again with the same `cancel_id`, then during a running turn | Idle: `{cancelled: 0}` both times. Running: `{cancelled: 1}`; 2 s later `working: false`; log adds `room.stop_requested {cancel_id}` and `turn.cancelled {member_id, task_id, turn_id, reason: "member turn cancelled", ...}`. |
| Disband | `groups.disband` twice, then state/send | Tombstone with `disbanded_at` and `event` (`room.disbanded`, `actor: {kind: "system", id: "room-control"}`); repeat → same tombstone with `idempotent: true`. Afterwards `groups.state` without `include_disbanded` → `4001 invalid_params` (**not** `not_found`); with it → the room. `groups.send` → `4001 invalid_params`, `admitted: false`. |

Setup note: a profile made with `hermes profile create --clone-from default` does not get the container's
`GLM_API_KEY`. Each profile reads keys only from its own `.env`, so the key had to be added there.

Not exercised: `groups.retry`, `groups.discard`, `groups.continue`, `groups.rename`, `groups.context`,
`groups.attachment.*`, `bot_delivery.list` with deliveries, everything P2/skip, and the session-authority dialect itself.

---

## UNVERIFIED items

1. ~~Whether the dev container announces `session_authority: true`.~~ Settled: it does not (section 12). Two independent main Gateways subsequently verified the RoomLink capability catalog, room creation, grant issuance, registration, revocation and rejection of the revoked grant over real authority sockets. The remaining scenarios below were outside that test. [Live verification](mobile-parity.md#gateway-ownership-and-live-verification-on-2026-12-01)
2. Session authority Bot Chat creation: that `session.create` there honours `title`/`hidden`/`follow_profile_config` (not read from the authority handler) and the exact `session.mutate {operation: "rename"}` shape that replaces `session.title` (not read).
3. The legacy-dialect probe for a `canonical_session.id` when the title lookup is empty: Desktop uses `session.info`, which is only a canonical (authority) RPC; `GET /api/sessions/{id}` as a substitute is a recommendation, not something Desktop does.
4. `driver_status.counts`: keys `running`, `settled`, `failed`, `cancelled` seen (section 12); others such as `queued`/`deferred` are not confirmed. The approval pending action was seen in full (section 12).
5. Payload shapes of `room.routed`, `room.assignment`, `turn.deferred`, `turn.reassigned`, `member.unavailable`, `room.created` and the other system kinds. `turn.failed`, `turn.cancelled`, `room.activity`, `room.stop_requested` and `room.disbanded` were seen (section 12).
6. Whether a gateway-hosted (session authority) socket receives `groups.changed`. The legacy socket on the dev container does (section 12).
7. The `RoomTombstone` and `RoomAttachment.state` value set beyond their declared types. `Room.revision` counts roster edits and is what `groups.members.update` checks (read from 1.0.0's store, not seen on a server).
8. Exact text of HostedRoomError `reason` values on legacy room codes (4110-4128) other than those Desktop matches; the reason strings live in `persistence/gateway/hosted_rooms.py`, not read in full.
