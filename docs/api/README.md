# Hermes dashboard API spec

What the Android client needs to know about the official Hermes dashboard HTTP/WebSocket API.

**Sources** (read-only clones under `refs/`, not committed):

- `refs/hermes-agent` — the server. Source of truth for every route.

**Scope:** Talaria calls only what a stock Hermes dashboard serves: its own routes and the dashboard plugins that ship with Hermes (Kanban, achievements).

Pin: `refs/hermes-agent` is checked out at tag `v0.23.5` (commit `a428f534`), the release the local test container runs. Every spec file states that commit.

The [December 2 mobile coverage review](mobile-parity.md#december-2-review) covers the latest reviewed Hermes Dashboard and Gateway changes and the corresponding Android controls. Use the [native coverage matrix](native-coverage.md) for stable Android mappings and the [route inventory](mobile-inventory.tsv) to look up a route, request or event. The [199-row field review](mobile-field-review.tsv) records declared fields, Android entry points and test evidence against the release baseline.

## Files

| File | Area |
|---|---|
| `01-auth-connection.md` | Sign-in, tokens/cookies, health, status, pairing |
| `02-chat-streaming.md` | Chat WebSocket protocol, events, approvals, clarify |
| `03-sessions-files.md` | Sessions, messaging, files, media |
| `04-profiles-models-capabilities.md` | Profiles, models/providers, config, tools, skills, MCP, memory |
| `05-tasks-ops.md` | Cron, Kanban, gateway, ops and everything else |
| `06-bots-groups.md` | Bot Mode: bot roster, each bot's Bot Chat, gateway group chats, bot relay |

## Format for every endpoint

```
### METHOD /path
- Source: hermes_cli/web_routers/x.py:123 (function name)
- Auth: none | session cookie | bearer | ...
- Request: query/path params and JSON body, field by field with types
- Response: JSON shape, field by field with types; error codes
- Android priority: P0 (core) | P1 (soon) | P2 (later) | skip — one-line reason
```

Rules:

- Take request/response shapes from the server code, not from guesses. If a shape cannot be determined, write `UNVERIFIED` and say why.
- P0 = needed to sign in, list sessions, chat with streaming, approve tools/answer questions, switch model.
- The audio table lists the release routes. The native matrix records Android speech and WebRTC coverage.
- Start each file with a short summary and a table of all its endpoints (method, path, priority).

## Checked against a running server

Each file was written from source, then spot-checked on 2026-11-29 against the local test container
(Hermes v0.23.5, see [../dev-environment.md](../dev-environment.md)).

| File | What was run | Result |
|---|---|---|
| 01 | The whole "Recommended Android sign-in flow": authorize, password login, token, `/api/auth/me`, ws-ticket, refresh; a request with no token | All as specified; no token gives 401 |
| 02 | `scripts/ws-probe.ts`: ticket, socket, `gateway.ready`, `client.capabilities`, `session.create`, two `prompt.submit` turns (plain text, one terminal tool call), an unknown parameter | All as specified; unknown parameter gives error 4000 |
| 03 | Session list, messages and pagination shape, `mutation-snapshot`, `PATCH` without a fence, `/api/profiles/sessions`, `/api/chat/file-upload` | All as specified (409 and 404 where stated) |
| 04 | `/api/profiles`, `/api/profiles/active`, `/api/model/options`, `/api/model/info`, toolsets, skills, `/api/ui-preferences` | All as specified |
| 05 | `/api/cron/jobs`, `/api/dashboard/plugins`, Kanban boards, `/api/gateway-connections`, `/api/logs` | All as specified |
| 06 | `scripts/bots-probe.ts` and `scripts/rpc-probe.ts` (2026-11-30): roster, Bot Chat create and title conflict, a group with `alice` and `bob`: create, send and resend, member turns, an approval, Stop during a turn, disband | As specified, with corrections recorded in 06 section 12 (group calls answer in the authority shape on a legacy socket; `groups.approve` result shape; disbanded room gives `invalid_params`) |

Not yet exercised on a running server:

- The session-authority dialect (a dashboard hosted by `hermes gateway`), and sign-in through the `nous`
  provider (the native flow was run with the `self_hosted` OIDC provider only).
- Everything the files themselves list under `UNVERIFIED`, except the items below.

Settled since by the app's own tests (`LiveDashboardTest`, run against the same container):

- 01 UNVERIFIED 1: the native token flow works without a browser, and a wrong password leaves the started
  sign-in usable for the next attempt.
- 01 UNVERIFIED 2: a WebSocket upgrade with a used ticket is refused as a plain HTTP 403 on the handshake;
  the client never sees close code 4401.
- 01 UNVERIFIED 3: the container sets `HERMES_DASHBOARD_BASIC_AUTH_SECRET`, and a session survives a
  container restart.
- `POST /auth/logout` with `Cookie: hermes_session_rt=<refresh token>` over plain HTTP revokes the whole
  login: the refresh token, every earlier refresh token of the same login, and the access token.
- 02 section 3 (was "not yet exercised"): with `approvals.mode: manual` the `approval` server request arrives
  as specified and `approval.respond` with the queue `request_id` settles it, for `deny` and for `once`;
  a `clarify` request is settled by one response frame `{"answers": {qid: answer}, "outcome": "submitted"}`.
- 02: `session.interrupt` ends a streaming turn with `message.complete {status: "interrupted"}`;
  `config.set` for `reasoning` and `model` is followed by a `session.info` that arrives **before** the reply.
- 02, not in the spec: a `config.set model` sent right after `session.create`, while the agent is still being
  built, is answered with the new model but followed by the build's own `session.info` naming the **old**
  one. The app waits for the first `session.info` event after create/resume before changing settings.
- 02/03: `image.attach_bytes` then `prompt.submit` works, also with an empty `text`. The stored user row is
  the text, an `@image:<path>` line **and a `[screenshot]` line** (the spec lists only the first two);
  `GET /api/fs/read-data-url` returns the same bytes.
- 03: PATCH (`title`, `pinned`, `archived`, `unread`) and DELETE fenced by `mutation-snapshot` work as
  specified; deleting an absent chat is not an error; `/api/sessions/search` finds a chat by its title.
- 04: `/api/profiles`, `/api/profiles/active`, `/api/model/options` and `POST /api/model/set` as specified;
  an unknown profile answers 404; saving a model for a profile without that provider's key answers 400
  with a message that says which key is missing and where to put it.
- 05: cron create/list/pause/resume/update/runs/delete as specified (`trigger`: see below); a bad schedule
  answers 400. Kanban: a new task lands in `ready`; `done` needs a `summary` (400 otherwise) and is refused
  from `todo` (409 "status transition ... not valid"); `archived` removes the task from the board.
  `blocked` is refused from `triage` and `todo` too. With the dispatcher running, a parentless `todo` task
  is promoted to `ready` within a tick, and a `triage` task is specified, promoted and started
  (see [the board notes](../features/kanban-board.md)).
  `/api/fs/list` answers a missing folder with `error: "ENOENT"` and a path above the allowed root with 403.
- 03: the app's models decode the real `GET /api/sessions` and `GET /api/sessions/{id}/messages` answers,
  and a missing chat id answers 404. Tool calls carry two keys the spec does not list, `call_id` and
  `response_item_id` (03 UNVERIFIED 1); the app ignores them.

One observation that differs from the source reading in 04: on the container, z.ai `glm-5.3-flash` with
`agent.reasoning_effort: medium` failed with HTTP 400 ("please use low, high, or max"); `low` works.
- 02 section 6, reconnecting during a turn (cut the socket, open a new one, `session.resume`): the runtime id
  stays the same, the turn goes on, and `session.events.since {last_seen: 0}` returns every kept event of
  the session, not only the running turn's. Three things the spec does not say:
  - **Rows are stored while the turn runs**: each finished step (the assistant row with its tool calls,
    then the tool rows) is in `GET .../messages` before the turn ends. A client that replays the turn's
    events next to a fresh REST read shows those steps twice unless it drops one side.
  - **512 events are seconds, not minutes, with a fast model**: one `message.delta` per token. A reply of
    a few hundred words has pushed its own `message.start` out of the ring. `inflight.assistant` of the
    resume reply then gives the text so far; pieces of text are joined in it by a blank line.
  - **Every `message.complete` is followed by a `session.info {running: false}`**, and that one can
    arrive after the next turn was opened, even after its `message.start`, when a prompt is sent right
    away. Taken at face value it ends the new turn in the UI. The app expects one such frame after each
    `message.complete` and lets it end nothing; without a preceding `message.complete` it still ends a
    turn (the documented case of a turn that ends without one).
- 02 `file.attach` with a `data_url`: answers `ref_text` as `` @file:`attachments/<name>` `` (backticks
  included), and a second file of the same name is stored as `<name>-2.<ext>`. The stored user row is the
  text and the reference **followed by the file's content**: `\n\n--- Attached Context ---\n\n📄 @file:...`
  and a fenced block. `display_content` is null, so a client must cut that part itself.
- 02: event numbers (`seq`) start at 1 per runtime session; broadcasts (`sessions.changed`,
  `platforms.changed`) carry none. `message.delta` offsets count UTF-16 code units
  (`tui_gateway/stream_segments.py`), the unit of a Kotlin `String`.
- 05 `POST /api/cron/jobs/{id}/trigger`: answered after the run ended (7 s for a one-line prompt); the job
  then has `last_run_at` and `last_status: "ok"`, and `/runs` lists one run with `source: "cron"`.

- 02 section 3.3, `sudo` and `secret`: both arrive as specified and are settled by `{"value": ...}`.
  `sudo` is asked for any command with `sudo` in it when no `SUDO_PASSWORD` is set, also on a host
  without `sudo`, where the command then fails by itself. **A typed sudo password is kept by the server
  process** and not asked for again until it restarts; an empty value declines and is not kept.
  `secret` comes from loading a skill that declares `required_environment_variables`; the value is
  written to the profile's `.env`. `DELETE /api/env` removes it from the file, but a server that read it
  at startup keeps using it until restarted.
- 02 section 6, restarting the server in the middle of a turn. An orderly stop (`docker restart`) ends the
  turn and stores what was written of the reply as a normal assistant row; nothing marks it as cut
  short, and nothing continues it. A kill (`docker kill`, then start) loses the unfinished text; the
  next `session.resume` then starts the reply over by itself (`display_kind: "auto_continue"`, shown as
  a notice row), which a client attached at that moment sees as an ordinary turn. In both cases the
  app's socket is back within about ten seconds of the server answering again.
- 01, native flow with an OAuth provider (`self_hosted` OIDC against a stand-in provider): the browser
  goes `/auth/native/authorize` → provider → `/auth/callback` → `http://127.0.0.1:<port>/callback?code=&state=`,
  and `POST /auth/native/token` with the verifier yields tokens that work like a password login's,
  including `/auth/native/refresh` (which the dashboard performs at the provider) and logout.
  `/api/auth/me` has `email` next to `display_name`. A sign-in refused or abandoned at the provider is
  **not** passed on to the native redirect: the browser stays on a dashboard page and the app is told
  nothing, so it must notice the user coming back without a result.
  On Android the loopback listener only answers while the app's process runs: with the browser in front
  the app is in the background, and after some seconds Android freezes it; the browser's last redirect
  then hangs until the user returns to the app. The app holds a foreground service for the duration of
  the sign-in (seen on the emulator with Chrome: frozen and hanging without it, fine after 45 s with it).
- 03: runs of scheduled tasks are chats with `source: "cron"`. The chat list query recommended in 03
  excludes them; `GET /api/sessions?source=cron&order=recent` lists them. `unread` is true only for a
  chat that was marked read at least once before (its watermark starts as "never tracked = read"), so
  it cannot be used to find new task runs.
- 06 sections 1 and 2, through the app's own code (`LiveBotsTest`): the roster, `session.list {title}`,
  create + `session.title`, and a conversation in a bot's chat. Not in 06:
  - A bot's chat belongs to the bot's profile on REST too: `GET /api/sessions/{id}` and `.../messages`
    answer 404 without `profile=<bot>`. `session.resume` by the stored id from a fresh socket works, so
    the ordinary chat screen can show it once every call names the profile.
  - A bot's chat is in no REST list (`GET /api/sessions?profile=<bot>` is empty for a bot that only has
    its own chat), so a client that looks for new activity over REST never sees it. The app's background
    check reads `profiles.list` on a short-lived socket and compares `canonical_session.last_active`.
  - Roster rows carry `ui_meta` only once something was written there; treat it as optional.
  - `sessions.changed` is broadcast when a bot's chat moves, which is enough to keep a visible roster
    current without polling every 5 s.
  - A bot's replies begin with its name in brackets (`[alice] ...`), in the stored text as well.
- 06 sections 3 to 8, through the app's own code (`LiveGroupsTest`): capabilities, create, list, state and
  log, send, approve, stop, disband, on the legacy socket of the test container. Corrections to 06 that the
  client design ([../features/group-chats.md](../features/group-chats.md)) found in the server source and
  the app now relies on:
  - The reason of a refusal is `data.reason`. `error.message` is the reason only on a direct answer; a
    dashboard that forwards to the gateway may send `request_failed` instead, and cuts `data` strings to
    200 characters.
  - `disbanded_at` is absent on a live room, not null.
  - `groups.log` with `since_seq` beyond the end of the log answers `invalid_params`.
  - A turn that holds the room up can be offered as `discard`, not only `retry`.
  - Each bot is given the messages of the current thread only, so the `thread_id` a client picks decides
    how much of the conversation the bots see. The app opens a new thread per message, as Hermes Desktop
    does, and continues one through Reply.
- 02 section 4.3 and `session.compress`, through the app (`LiveChatTest`); see also the findings at the top
  of [../features/chat-controls.md](../features/chat-controls.md):
  - `usage` in `message.complete` carries the context numbers (`context_used`, `context_max`,
    `context_percent`) after the first request. **The `session.usage` method's answer does not**: it has
    the counters only. A client that replaces what it shows with that answer loses the meter.
  - Cost: the stored row has `estimated_cost_usd` (0.0 for a provider without known prices) and
    `cost_status: "unknown"`; nothing about cost arrives on the socket.
  - A manual compression of a 52-message chat answered `status: "compressed"` with
    `summary.headline` "Compressed: 52 → 13 messages" and a `token_line`. The stored id did not change, and
    `GET .../messages` afterwards has every earlier row plus the summary rows.
  - `todo.updated` arrives with the whole list (`revision`, `todos: [{id, content, status}]`, ids are
    numbers as strings), and `session.resume` gives it back as `todo_state` on a later attach.
- 02, sending while a turn runs, through the app (`LiveSendModesTest`). This settles items 1 to 3 of the
  UNVERIFIED list in [../features/chat-controls.md](../features/chat-controls.md):
  - `prompt.submit {queued: true}` during a turn answers `status: "queued"`. The user row is written at
    once, after the rows the running turn has stored so far; when its turn comes that row is gone and the
    message is written again under a new id, after the first reply's rows. A client holding the old row
    must drop it.
  - After `session.interrupt` with a message waiting, no second turn starts. **The waiting message's row
    stays** in the stored transcript as an ordinary user row with no reply; nothing marks it as dropped.
  - `session.steer` during a tool call answers `queued`; the row is stored with `display_kind: "steer"`
    and the user's words in `display_content`, between the tool result and the final reply, and the
    reply follows it.
  - `session.redirect` while the model writes answers `redirected`; what was written so far is kept as an
    assistant row, the correction is an ordinary user row after it, and the new reply follows.
- 02, slash commands, through the app (`LiveChatTest`): `commands.catalog` on the test container lists 108
  commands after leaving out those marked for another kind of client, 40 of them skills. `slash.exec` with
  `/usage` prints a block that starts with "Session Token Usage"; `/queue hello there` comes back as a
  `send` directive with `message: "hello there"`; **an unknown command is not an error**: it answers with
  `output` "Unknown command /… — nothing was sent."
- 02, a finding that cost a flaky test: `prompt.submit` sent in the instant after `message.complete` can
  answer `status: "queued"` although no reply is under way, and the message's own reply then starts at
  once. A client that shows "waiting" for a queued message must end that at the next `message.start`
  whenever no reply had announced itself, not only when it had seen one end.
- 02: `session.info` frames arrive for many reasons besides the end of a turn: one per `config.set`, and
  after a `message.complete` either before or after the next turn's `message.start`, saying
  `running: false` or `true` depending on the instant it was built. Its `running` is only a hint.
- 02, reactions, branching and delegation, through the app (`LiveMessageActionsTest`, 2026-11-30). This
  settles items 9, 10 and 14 of the same UNVERIFIED list, and corrects section 5 of that file:
  - `message.react` with `newest_role: "assistant"` after a reply has ended names that reply and answers
    with its `row_id`; the reaction is then in the row's `display_metadata.reactions` over REST. The same
    emoji again leaves the list empty, another emoji replaces the first, `emoji: null` clears, and a row
    id that does not exist answers `4040` "message not found in this session".
  - Seeded `session.create` (`parent_session_id` plus `messages`) writes the child at once with exactly
    the rows given. The server titles it after the parent ("<parent's title> #2"); its `source` is `tui`.
    The parent's rows and its attached socket are untouched when the call goes out on another socket.
  - **A delegation runs in the background.** `delegate_task` answers within a tenth of a second with
    `{"status": "dispatched", "mode": "background", ...}`; `subagent.spawn_requested` and `subagent.start`
    arrive between its `tool.start` and `tool.complete`, and everything else (`subagent.tool`,
    `.thinking`, `.progress`, `.complete`) arrives **after the turn's `message.complete`**. A client must
    not close an agent's card because the reply ended.
  - When the agent is done the server sends `status.update {kind: "process", text: "Subagent Task
    Completed: …"}` and starts a turn by itself: `message.start` with no user message before it. Stored,
    that is a user row with `display_kind: "async_delegation_complete"` followed by the reply.
  - Every `subagent.*` payload carries `goal`, `task_index`, `task_count`, `subagent_id` (`sa-0-…`),
    `child_session_id`, `depth`, `model`, `tool_count`, `toolsets` and `text`; `delegation_id` from
    `subagent.start` on; `tool_name` and `tool_preview` on `subagent.tool`; and on `subagent.complete`
    also `status`, `summary`, `duration_seconds`, `output_tail`, `input_tokens`, `output_tokens`,
    `reasoning_tokens`, `api_calls`. Only `subagent.complete` carries a `status`.
  - `subagent.list {session_id}` answers `{subagents: [...], delegations: []}`; while an agent works its
    entry has `subagent_id`, `parent_id`, `depth`, `goal`, `delegation_id`, `model`, `started_at`,
    `status: "running"`, `tool_count`, `last_tool`, `accepting_steer`, `child_session_id`. Once it is done
    the list is empty: nothing of a finished agent can be read back but the stored rows.
  - `session.interrupt` while such an agent works and no reply runs answers `interrupted` and **does not
    stop the agent**: it completes as usual. In the one run that tried it, no reporting turn followed.
- 02 and 03, pages and the client kind, through the app on the emulator (2026-11-30):
  - `session.create {source: "desktop"}` changes what the model is told it may write. The same request
    for "a page with a bar chart, and show it to me" ends in a screenshot taken on the server without it,
    and in `::preview{file="…"}` with it. `session.info` lists the same toolsets either way.
  - `session.create {messages: [...]}` with no `parent_session_id` makes a chat holding exactly those rows:
    how the test chat for rendering was made (see [../dev-environment.md](../dev-environment.md)).
  - `GET /api/fs/read-data-url` resolves a relative `path` against the server's working folder
    (`/opt/data` in the container); a file that is not there answers 404 `{"detail": "File not found"}`.


On the v0.23.5 QA gateway, an invalid argument to a tool selected through `tool_call` produced a stored validation error saying that the tool was never invoked. That call had no live start event. Compare dispatched calls by ID and retain the rejection when reading the stored transcript.
