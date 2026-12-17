# 02 — Chat streaming (WebSocket `/api/ws`)

Source pin: `refs/hermes-agent` at tag `v0.23.5` (commit `a428f534`). All paths below are relative to that tree. Everything was read from source; no server was contacted.

## Summary

A live chat turn runs over **one WebSocket, `/api/ws`**, speaking **JSON-RPC 2.0 in both directions** (one JSON object per text frame). There are three kinds of traffic:

1. **Client → server method calls** (`{"jsonrpc","id","method","params"}` → `{"jsonrpc","id","result"|"error"}`): `session.create`, `session.resume`, `prompt.submit`, `session.interrupt`, `config.set`, ...
2. **Server → client events** (JSON-RPC notifications, always `method: "event"`): `message.delta`, `tool.start`, `message.complete`, `session.info`, ...
3. **Server → client requests** (JSON-RPC requests *initiated by the server*, string id `srq-<12 hex>`, real `method` such as `approval` or `clarify`). The client answers with a JSON-RPC **response frame** carrying the same id. This is how approvals, clarify questions, sudo and secret prompts work in this version. There is no `approval.request` / `clarify.request` event on the stock dashboard.

Facts that shape the client:

- The socket is **not bound to a session**. One socket can create, resume and drive many sessions; every method names its `session_id`, every event carries one.
- Each chat has **two ids**: a durable **stored id** (`stored_session_id`, e.g. `20261129_101502_a1b2c3`, the database key used by REST and by `session.resume`) and an ephemeral **runtime id** (`session_id`, 8 hex chars, valid only inside the current server process). All turn methods and events use the runtime id.
- A turn is opened by `message.start` and closed by exactly one `message.complete` (`status`: `complete` | `error` | `interrupted`), followed by a `session.info` with `running: false`.
- A turn **survives a socket drop**. Events keep being numbered (`seq`) and stored in a per-session ring while nobody is attached; after reconnecting the client re-attaches with `session.resume` and can replay with `session.events.since`.
- `/api/ws` has two dialects: the legacy `tui_gateway` dispatcher and the canonical `hermes-gateway-v1` session authority. A standalone dashboard before Hermes 1.0 uses legacy; a 1.0 standalone dashboard relays to the gateway by default and uses authority. `gateway.ready.session_authority` announces the dialect on each socket. Section 1.7 lists the differences; the other wire examples in this file primarily describe legacy.

Priority legend: **P0** core (needed for sign in → chat → approve → switch model), **P1** soon, **P2** later, **skip** not for a phone client (must still be declined or ignored correctly where noted).

## Index of endpoints, methods, requests and events

### Endpoints

| Kind | Path | Priority |
|---|---|---|
| WS | `/api/ws` | P0 |
| GET | `/api/chat/workspaces` | P1 |
| WS | `/api/console`, `/api/pty` | Native Console and TUI |
| WS | `/api/pub` | skip |
| WS | `/api/events` | skip |

### Client → server methods (on `/api/ws`)

| Method | Purpose | Priority |
|---|---|---|
| `client.capabilities` | Declare that this client answers server → client requests | P0 |
| `ping` | Liveness probe through the dispatcher | P0 |
| `gateway.ping` | Liveness probe answered by the socket reader itself | P1 |
| `gateway.capabilities` | What this server build enforces | P2 |
| `client.activity` | User-presence report | P2 |
| `session.create` | Mint a new live session | P0 |
| `session.resume` | Attach to a stored session (also the reconnect call) | P0 |
| `session.activate` | Re-attach this socket to a still-live runtime id | P1 |
| `session.close` | Tear down a live session | P1 |
| `session.events.since` | Replay events after a `seq` watermark | P1 |
| `session.active_list` | Live sessions in this process | P1 |
| `session.history` | Durable display transcript of a live session | P1 |
| `session.title` | Read or set the title | P1 |
| `session.usage` | Token / context / cost counters | P1 |
| `session.context_breakdown` | Context window split by category | P2 |
| `prompt.submit` | Send a user turn (or queue / steer / redirect when busy) | P0 |
| `image.attach_bytes` | Stage an image for the next prompt | P1 |
| `file.attach` | Stage a non-image file, get an `@file:` reference | P1 |
| `image.detach` | Remove a staged image | P1 |
| `pdf.attach` | Render a PDF to page images and stage them | P2 |
| `session.interrupt` | Stop the running turn | P0 |
| `session.steer` | Inject text into the running turn without stopping it | P1 |
| `session.redirect` | Redirect the running turn | P1 |
| `approval.respond` | Answer an approval by its queue `request_id` | P0 |
| `approval.pending` | List approvals still waiting | P1 |
| `approval.received` | Acknowledge that an approval card is on screen | P2 |
| `clarify.lock` | Lock one answer of a clarify request | P0 |
| `request.answer` | Answer an open server request by RPC instead of a response frame | P2 |
| `slash.exec` | Run a slash command | P1 |
| `command.dispatch` | Resolve a quick / plugin / skill command into a directive | P1 |
| `commands.catalog` | Slash command catalogue for completion | P1 |
| `config.set` | Switch model / provider / reasoning effort / yolo / fast | P0 |
| `config.get` | Read one config value | P2 |
| `model.options` | Model picker inventory (shape in file 04) | P0 |
| `session.compress` | Manual context compression | P1 |
| `prompt.background` | Run a side task on a fresh agent | P2 |
| `prompt.btw` | Ask a side question over a snapshot of the chat | P2 |
| `subagent.list` | Delegated children of a session | P2 |
| `subagent.tail` | Live transcript tail of one child | P2 |
| `subagent.steer` | Steer one child | P2 |
| `subagent.interrupt` | Stop one child | P2 |
| `image.attach`, `clipboard.paste`, `input.detect_drop` | Attach by **host** path / host clipboard | skip |
| `voice.*`, `wake.*` | Voice | skip |

The registry holds 254 methods (`tui_gateway/contracts/*.py`, `method(...)` calls). Only the ones a chat turn touches are specified here; session list / delete / branch / undo, profiles, config, tools, skills, cron and the rest belong to files 03–05.

### Server → client requests (answered with a response frame)

| Method | Purpose | Priority |
|---|---|---|
| `approval` | A dangerous command (or sandbox folder / site access) needs a decision | P0 |
| `clarify` | The agent asks the user 1–5 questions | P0 |
| `sudo` | Masked sudo password for the terminal tool | P1 |
| `secret` | Masked value for a named env var | P1 |
| `vault.unlock_prompt` | Password-manager master password | P2 |
| `vault.save_login` | Save a login for a site | P2 |
| `vault.code` | One-time / 2FA code | P2 |
| `setup_beat` | First-run onboarding card | skip (decline) |
| `terminal.read`, `preview.read`, `preview.act` | Window-owned requests | Bounded reads, element listing and locating, scrolling and confirmed clicks on a focused Android chat surface |
| `window.read`, `tour` | Desktop window bridges | Decline with 4404 when advertised |
| `theme.apply`, `theme.pick` | Desktop theme | skip (decline) |
| `display.install.sudo` | Bot-screen install password | skip (decline) |

### Server → client events (`method: "event"`, `params.type`)

| Event | Purpose | Priority |
|---|---|---|
| `gateway.ready` | First frame of every connection | P0 |
| `message.start` | A turn began | P0 |
| `message.delta` | Streamed chunk of assistant text | P0 |
| `message.complete` | The turn ended (final text, usage, status) | P0 |
| `tool.start` | A tool call began | P0 |
| `tool.complete` | A tool call finished | P0 |
| `session.info` | Live session settings + `running` flag | P0 |
| `error` | Session-level failure outside a turn's terminal frame | P0 |
| `request.cancel` | The server withdrew an open server request | P0 |
| `message.interim` | Assistant commentary sealed as its own segment | P1 |
| `reasoning.delta` | Streamed reasoning chunk | P1 |
| `reasoning.available` | A completed reasoning block (non-streaming providers) | P1 |
| `thinking.delta` | Wait / spinner text (not model reasoning) | P1 |
| `tool.generating` | The model is writing a tool call's arguments | P1 |
| `tool.progress` | Progress of a running tool (MCP) | P1 |
| `todo.updated` | Full todo snapshot | P1 |
| `status.update` | Transient status line, compaction markers | P1 |
| `session.usage` | Mid-turn usage tick (tokens, context meter) | P1 |
| `session.title` | Auto-titling renamed the session | P1 |
| `notification.show` | Keyed out-of-band notice | P1 |
| `notification.clear` | Withdraw a keyed notice | P1 |
| `approval.cancelled` | Pending approvals were dropped (interrupt / reap) | P1 |
| `session.reclaimed` | The server tore down a live session | P1 |
| `subagent.spawn_requested` | A delegated child goal was accepted | P1 |
| `subagent.start` | A child started | P1 |
| `subagent.progress` | Batched tool-name progress from a child | P1 |
| `subagent.thinking` | A child's reasoning chunk | P1 |
| `subagent.tool` | A child called a tool | P1 |
| `subagent.complete` | A child finished | P1 |
| `sessions.changed` | The session store moved; refetch the list (file 03) | P1 |
| `session.resume_progress` | Deferred-history hydration progress | P2 |
| `notice` | Informational one-liner | P2 |
| `tool.output_risk` | Tool output flagged as risky | P2 |
| `background.complete` | A `/background` side agent finished | P2 |
| `btw.complete` | A `/btw` side question was answered | P2 |
| `review.summary` | Background review of the last turn | P2 |
| `reaction` | Affection reaction detected in the user's text | P2 |
| `message.reaction` | The agent reacted to a message | P2 |
| `plugin.card` | A plugin posted a card | P2 |
| `session.control.update` | Goal / loop / heartbeat state changed | P2 |
| `connection.request` | A connector operation opened a card | P2 |
| `connection.update` | Connector operation progress | P2 |
| `moa.reference` | One Mixture-of-Agents reference output | P2 |
| `moa.aggregating` | MoA aggregator started | P2 |
| `moa.progress` | MoA fan-out progress | P2 |
| `moa.phase` | MoA phase transition | P2 |
| `agent.terminal.output` | Output chunk of an agent-owned background process | P2 |
| `terminal.close` | An agent-owned background process closed | P2 |
| `cron.changed`, `platforms.changed`, `projects.changed`, `pairing.changed`, `skills.changed`, `groups.changed`, `bot_relay.outbox.pending` | Change-watcher signals (payload `{}`) | P2 |
| `agent.print` | Status line printed by the agent (session-authority dialect only) | skip |
| `preview.open`, `preview.close` | Offer a file or URL in the owning chat or withdraw the matching offer. Live local HTML can open beside a wide chat. | P2 |
| `skin.changed`, `setup.ready`, `onboarding.ended`, `free_tier.challenge`, `billing.step_up.verification`, `tip.show`, `pane.reveal`, `preview.restart.progress`, `preview.restart.complete`, `browser.progress` | Desktop / onboarding surfaces | skip |
| `voice.interrupted`, `voice.status`, `voice.partial`, `voice.transcript`, `wake.detected` | Voice | skip |
| `pet.changed`, `pet.generate.progress`, `pet.hatch.progress` | Pets | skip |
| `display.status`, `display.lease`, `display.install.log`, `display.install.done` | Bot screen | skip |

An unknown event type must be ignored, never treated as an error: the catalogue grows every release.

---

## 1. Transport

### WS /api/ws

- Source: `hermes_cli/web_routers/chat_ws.py:650` (`gateway_ws`) → `tui_gateway/ws.py:439` (`handle_ws`); pre-accept gate `chat_ws.py:102` (`_close_unless_sidecar_allowed`); credential check `hermes_cli/web_server_chat.py:204` (`_ws_auth_reason`).
- Auth (only what the socket needs; sign-in itself is file 01). The upgrade is a plain `GET` with one credential. Which credential is accepted depends on the listener mode:

  | Listener mode | Accepted on `/api/ws` |
  |---|---|
  | **Gated** (`auth_required`: sign-in is enabled; any non-loopback deployment) | `?ticket=<t>` — single-use, 30 s TTL, minted by `POST /api/auth/ws-ticket` (`hermes_cli/dashboard_auth/routes.py:660`, returns `{"ticket": str, "ttl_seconds": 30}`); **or** the same ticket as a subprotocol: `Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.<t>` (the server then selects `hermes-gateway-v1`; exactly one ticket protocol and `hermes-gateway-v1` must both be offered, else `ticket_invalid`); **or** `?token=<user session access token>` (verified by the same providers as the REST bearer). `?internal=` is for server-spawned children only. The process-wide dashboard session token is **rejected** in gated mode. |
  | **Loopback / `--insecure`** (no sign-in) | `?token=<dashboard session token>` (constant-time compare). On a loopback bind only loopback peers are admitted at all (`hermes_cli/web_server_boundary.py:176`, `ws_client_reason`). |

  A ticket is consumed by the upgrade, so **every reconnect needs a fresh ticket**. The identity stamped from the credential is the only identity the server uses; nothing in RPC params can change it.
- Host / Origin guard (`web_server_boundary.py:253`, `ws_host_origin_reason`): the `Host` header must match the bound host (or a configured trusted public host). An `Origin` header, **when present**, must target the same host; non-web origins (`file://`, `null`, `app://`) are trusted. A native client should send no `Origin` header (OkHttp sends none by default).
- Query params: `ticket` | `token` | `internal` only. Nothing else is read on `/api/ws` (no `session`, `profile` or `resume` param; those are all RPC params).
- Close codes:

  | Code | Sent when | Client action |
  |---|---|---|
  | `4401` | Bad / missing / expired / reused credential (`chat_ws.py:110`); also sent with reason `"Signed out"` when the browser credential is rotated (`hermes_cli/web_session_sockets.py:109`) | Re-authenticate, mint a new ticket, reconnect. Do not retry with the same ticket. |
  | `4403` | Embedded chat disabled, Host/Origin mismatch, peer not allowed on a loopback bind, or a profile-bound ticket whose profile this process does not serve (`chat_ws.py:107`, `:113`, `:690`) | Configuration problem; show it, do not loop. |
  | `1013` | Profile-bound ticket while the gateway listener is stopping (`chat_ws.py:682`); a draining gateway-hosted listener | Retry with backoff. |
  | `1011` | The server gave up on a stalled socket: a frame could not be written for 30 s (`ws.py:94`, `_WS_SEND_DEADLINE_S`) or fan-out overflow (`ws.py:315`, `abort`) | Reconnect and resync (section 6). |
  | `1000` / none | Normal close from `handle_ws`' `finally` (`ws.py:764`) | Reconnect if unexpected. |

  All gate closes happen **before** `accept`, so most WebSocket libraries surface them as a failed handshake (HTTP 403) rather than a close frame with the code. UNVERIFIED: how OkHttp reports a pre-accept `ws.close(code=4401)` from uvicorn (close code vs. plain handshake failure); design the client to treat "handshake failed" as "re-mint a ticket once, then re-authenticate".
- Android priority: P0 — the only chat transport.

### 1.2 Framing

- Source: `tui_gateway/ws.py:691-721` (read loop), `tui_gateway/rpc_dispatch.py:17` (`_handle_admitted_request`), `tui_gateway/transport.py` (`serialize_frame`).
- One JSON-RPC 2.0 object per WebSocket **text** frame, UTF-8, no batching (a JSON array is rejected with `-32600`). Binary frames are not read. Blank frames are ignored. Lone UTF-16 surrogates are replaced with U+FFFD before sending.
- Client request: `{"jsonrpc":"2.0","id":<int|string>,"method":"<name>","params":{...}}`. `params` must be an object or absent (`-32602` otherwise). **Use integer ids**: the server's own request ids are strings `srq-<12 hex>`, and the reference clients tell the two apart by type.
- Server reply: `{"jsonrpc":"2.0","id":<same>,"result":{...}}` or `{"jsonrpc":"2.0","id":<same>,"error":{"code":int,"message":str,"data"?:any}}`.
- Server event: `{"jsonrpc":"2.0","method":"event","params":{"type":str,"session_id":str,"payload"?:object,"seq"?:int}}` — no `id`. `session_id` is `""` for global broadcasts. `payload` is absent when the event has none. `seq` is present only when `session_id` is non-empty (section 6).
- Server request: `{"jsonrpc":"2.0","id":"srq-<12 hex>","method":"<name>","params":{"session_id":str,...}}`. The client must answer with `{"jsonrpc":"2.0","id":"srq-...","result":{...}}` or an `error` object.
- How to classify an inbound frame: has `method` ≠ `"event"` **and** `id` → server request; has `id` and no `method` → response to one of ours; `method == "event"` → event.
- **Param validation is strict**: every method's params are validated against a closed Pydantic model (`extra="forbid"`). An unknown key answers error `4000` with the key path and the method does not run (`rpc_dispatch.py:28-30`). Never send speculative keys.
- Ordering of replies: requests are dispatched one at a time in arrival order on the socket, **except** the "long handlers" (`tui_gateway/server.py:187`, `_LONG_HANDLERS`: `session.resume`, `session.compress`, `slash.exec`, `command.dispatch`, `session.list`, `session.active_list`, `model.options`, `session.usage`, ...), which run on a thread pool and reply whenever they finish. So **replies can arrive out of order**; match by `id` only.
- Streaming coalescing: `message.delta`, `reasoning.delta` and `thinking.delta` frames are buffered for up to 33 ms and sent as a burst of separate frames (`ws.py:131-132`). Any other frame flushes the buffer first, so wire order always equals emit order.

### 1.3 Handshake

Immediately after `accept`, before reading anything, the server writes one event:

#### event `gateway.ready`

- Source: `tui_gateway/ws.py:664-670`; payload model `tui_gateway/contracts/events.py:51` (`GatewayReadyPayload`).
- Shape: `params = {"type":"gateway.ready","payload":{...}}` — note: **no `session_id` and no `seq`** on this frame.
  - `skin`: object — resolved TUI colour skin (`name`, `colors`, `branding`, ...). Ignore.
  - `change_events`: bool — always `true` here; the server pushes `sessions.changed` etc.
  - `heartbeat`: bool — always `true` on WebSocket; the reader answers `gateway.ping`.
  - `replay_epoch`: str — opaque id of this server process's `seq` numbering (section 6).
  - `session_authority`: bool, **only present (true) where the gateway runs the sessions** (section 1.7): a gateway-hosted listener, and from Hermes 1.0 a `hermes dashboard` too, unless `dashboard.sessions` is `legacy`. Absent on a dashboard that runs them itself.
- Example:
  ```json
  {"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"skin":{"name":"default","colors":{}},"change_events":true,"heartbeat":true,"replay_epoch":"5f0c1d2e9a7b4c3d8e1f2a3b4c5d6e7f"}}}
  ```
- Android priority: P0 — wait for it before sending anything; branch on `session_authority`.

#### `client.capabilities`

- Source: `tui_gateway/methods_voice.py:526`; contract `tui_gateway/contracts/liveness.py:33-73`.
- Request params (all optional):
  - `server_requests`: bool (default false) — "I answer server → client requests".
  - `client`: `{"name": str, "version"?: str, "kind"?: str}` — attribution label only. `name` must match `[a-z0-9][a-z0-9._-]{0,63}`; `version` 1–64 printable ASCII without spaces; `kind` 1–32 chars (`desktop`, `webapp`, `tui`, `mobile` are known). A malformed value answers `4001`; an unknown key inside it answers `4000`. Send it as **its own call** so a refusal cannot take `server_requests` with it.
  - `desktop_local`: bool — Desktop only; never send.
- Response: `{"server_requests": [str], "declines_not_shown": bool, "canonical_clarify_batch": bool, "client_activity": bool}`. `server_requests` is the sorted list of request methods this server may send.
- **Why it is mandatory**: a WebSocket client that never sent `server_requests: true` is treated as a build that predates server requests. For a session whose attached clients are all such builds, every `approval` / `clarify` / `sudo` / `secret` request is **not sent at all**: `server_requests.send` returns at once (`tui_gateway/server_requests.py:208-221`, `session_transports.py:59`), an approval is withdrawn with the reason "the attached client cannot answer approval requests (update the Hermes app)" and the command is blocked (`tui_gateway/server.py:692-725`); a clarify returns `outcome: "undelivered"` to the model.
- Example: `{"jsonrpc":"2.0","id":1,"method":"client.capabilities","params":{"server_requests":true}}` → `{"jsonrpc":"2.0","id":1,"result":{"server_requests":["approval","clarify","display.install.sudo","preview.act","preview.read","secret","setup_beat","sudo","terminal.read","theme.apply","theme.pick","tour","vault.code","vault.save_login","vault.unlock_prompt","window.read"],"declines_not_shown":true,"canonical_clarify_batch":true,"client_activity":true}}`
- Android priority: P0 — first call on every new socket.

### 1.4 Heartbeat

There is no server-initiated ping at the JSON level. At the WebSocket protocol level uvicorn sends ping frames every 20 s with a 20 s pong timeout on **non-loopback** listeners (`hermes_cli/web_server_lifecycle.py:598-623`, `dashboard.ws_ping_interval` / `ws_ping_timeout`); loopback listeners send none. Any standard WebSocket library answers those automatically. Other socket settings from the same place: inbound frames up to 384 MiB are accepted (`web_server_boundary.py:26`), and `permessage-deflate` is enabled on gated or non-loopback listeners.

Two client-initiated JSON probes exist:

#### `gateway.ping`

- Source: `tui_gateway/ws.py:716-720` — intercepted by the socket read loop **before** the dispatcher, so it answers even while a handler blocks the serial lane.
- Request: `{"jsonrpc":"2.0","id":7,"method":"gateway.ping"}` (params ignored, not validated). Response: `{"jsonrpc":"2.0","id":7,"result":{"ok":true}}`.
- Android priority: P1 — the better heartbeat; the reference web/desktop client pings every 15 s with a 45 s deadline (`ws.py:28-30`, `:91` comments; the TypeScript client itself was not read — UNVERIFIED exact client constants).

#### `ping`

- Source: `tui_gateway/methods_voice.py:565`; contract `contracts/liveness.py:14-24`.
- Request: `{"jsonrpc":"2.0","id":8,"method":"ping","params":{}}`. Response: `{"result":{"pong":true}}`. Inline handler (not in `_LONG_HANDLERS`), so it queues behind a busy serial lane.
- Android priority: P0 — pick one of the two and implement idle detection. The server also sets TCP keepalive (30 s idle) and closes with `1011` after a 30 s stalled write, but a phone on a NAT cannot rely on either.

Any inbound frame also refreshes the server's "a client is attached" marker (`ws.py:694`), which matters only for scale-to-zero deployments.

### 1.5 Error catalogue

JSON-RPC `error.code` values a chat client can meet. Transport-level:

| Code | Meaning | Source |
|---|---|---|
| `-32700` | Frame is not JSON (reply has `id: null`) | `ws.py:713` |
| `-32600` | Not an object / `method` missing | `server.py:770` |
| `-32601` | Unknown method | `rpc_dispatch.py:23` |
| `-32602` | `params` not an object; `last_seen` not an integer | `server.py:779`, `methods_session.py:2192` |
| `-32603` | Dispatcher crashed (`"internal error"`) | `ws.py:505` |
| `-32000` | A pooled handler raised (`"handler error: ..."`) | `rpc_dispatch.py:87` |
| `4000` | Params failed the contract: unknown / missing / mistyped key (message names the key path) | `rpc_dispatch.py:30` |
| `5035` | Backend is retiring: reconnect | `rpc_dispatch.py:13` |
| `4064` | Named profile unavailable / config backend unavailable | `rpc_dispatch.py:37-43` |

Session and turn:

| Code | Meaning | Client action |
|---|---|---|
| `4001` | `"session not found"` — the runtime id is not live in this process (reaped, evicted, server restarted) (`session_registry.py:329`). Also: malformed `client` in `client.capabilities`; `config.set model` without a live session. | `session.resume` the **stored** id, then retry with the new runtime id. |
| `4002` | Missing / invalid argument (`text is required`, unknown config key, unknown reasoning value, ...) | Fix the call. |
| `4004` | `slash.exec` empty command; `confirm_truncate` without a target | Fix the call. |
| `4006` | `session_id required` (resume), `request_id required` (approval.received) | Fix the call. |
| `4007` | `session.resume`: stored session not found; re-attach refused: `"session no longer live; retry resume"` (`session_lifecycle.py:954`) | Retry `session.resume` with the stored id; give up if still 4007. |
| `4009` | Busy: `"session busy"` (rewind / compress while running), `"session disconnect interrupt settling"`, `"subagent still running"` | Wait for the turn to end, retry. |
| `4010` | Agent does not support steer / redirect | Fall back to `prompt.submit` with `queued: true`. |
| `4015`–`4018` | Attachment errors: `4015` missing payload, `4016` unsupported / not found, `4017` invalid base64 / not a PDF, `4018` too large; `4018` on `slash.exec` / `command.dispatch` means "wrong entry point, use `command.dispatch`" / "not a quick/plugin/skill command" | See each method. |
| `4021`, `4022` | `session.title`: empty title / invalid or duplicate title | Show it. |
| `4030` | `config.set`: key is administrator-pinned | Show it. |
| `4090` | `prompt.submit` refused: another owner holds the chat. `error.data.reason` is machine-readable (`SESSION_OWNER_BUSY`, `SESSION_OWNER_UNCONFIRMED`, `SESSION_NOT_OWNED`, ...) (`methods_prompt.py:737-790`) | `SESSION_OWNER_BUSY`: offer "send when the turn ends". `SESSION_OWNER_UNCONFIRMED`: do **not** auto-retry (it may already be queued). |
| `4130` | Resume refused: transcript too large | Show it. |
| `4132` | Resume refused: Kanban worker transcript | Show it. |
| `5000` | Resume failed / steer or redirect raised | Show it; retry later. |
| `5004` | Approval subsystem error | Retry. |
| `5005` | Compression failed | Show it. |
| `5007`, `5008` | Session store unavailable | Retry later. |
| `5027`, `5028` | Attachment write / render failed | Show it. |
| `5030` | Slash worker failed to start or crashed | Show it. |
| `5032` | Agent still starting or failed to initialise (`"agent initialization failed"`, or the build error text) (`session_registry.py:9-13`) | Retry after a `session.info` arrives, or surface the message. |

Codes worth special-casing: `-32601` (method missing → feature not supported by this server), `4000` naming a specific key (resend without the optional key: `voice_turn`, `title_preview`; refuse to resend for `queued`, `display_kind`), `4001`/`4007` (resume the stored id), `4404` (a client's own decline code for window-owned server requests; Talaria sends it too).

### 1.6 The two session ids

- **Runtime id** (`session_id` in every method and event): `uuid4().hex[:8]`, e.g. `"3f9a1c0e"` (`tui_gateway/methods_session.py:67`). Lives in the server process's memory only. Minted by `session.create` and by a cold `session.resume`. Dies on `session.close`, idle TTL (6 h default), LRU eviction, orphan reap after a disconnect, or server restart.
- **Stored id** (`stored_session_id`, also called `session_key`): `%Y%m%d_%H%M%S_` + 6 hex chars, e.g. `"20261129_101502_a1b2c3"` (`session_registry.py:401-409`). The database key. REST routes (file 03) and `session.resume` take this one.
- The stored id of a live chat **can change**: context compression rotates it (`tui_gateway/session_compression.py:324`, `_sync_session_key_after_compress`). The next `session.info` carries the new `stored_session_id`; `session.title` events name the stored id they apply to. Resuming an old (pre-compression) stored id is followed to its tip automatically (`methods_session.py:722`, `_resume_follow_tip`), and the reply's `info.stored_session_id` / `session_key` name the tip.
- A client must persist the stored id and treat the runtime id as a cache that any `4001` invalidates.

### 1.7 Two dialects on the same route

`handle_ws` routes requests through a session authority when the app state has one (`tui_gateway/ws.py:384-417`). Before Hermes 1.0, standalone `hermes dashboard` / `hermes serve` used the legacy handlers (`hermes_cli/web_server_sessions.py:79-85`); a gateway-hosted listener used the authority (`gateway/run_api.py:110`). Hermes 1.0 also relays standalone dashboard sockets to the gateway by default. Check `gateway.ready.payload.session_authority` for each connection instead of inferring the dialect from the dashboard URL.

| | Legacy dialect (pre-1.0 standalone dashboard, or 1.0 with `dashboard.sessions: legacy`) | Session-authority dialect (gateway-hosted, or 1.0 standalone dashboard by default) |
|---|---|---|
| Announced by | `session_authority` absent | `session_authority: true` |
| Method catalogue | `METHODS` (`tui_gateway/contracts/*.py`) | `CANONICAL_METHODS` (`tui_gateway/contracts/canonical*.py`), validated by `gateway/session_controls.py`; other methods fall back to legacy handlers |
| Param errors | `4000` | `4001 invalid_params` |
| Approvals / clarify | Server requests `approval` / `clarify` (+ `approval.respond` RPC by queue id) | Events `approval.request` / `clarify.request` / `*.settled`, answered by `approval.respond` / `clarify.respond` with `prompt_id` + `execution_generation` |
| Turn fencing | none | `execution_generation`, `admission_id`, `submission_id` on submit and events |
| Model switch | `config.set key=model` | `session.mutate` |
| Compress | `session.compress` | `session.mutate` |
| Attachments | staged server-side, consumed by the next `prompt.submit` | `prompt.submit` names them in `attachments` |

**Hermes 1.0.** `dashboard.sessions` (`hermes_cli/web_server_session_relay.py`, `sessions_mode()`; `gateway` unless set to `legacy`) makes a standalone dashboard pipe its `/api/ws` sockets to the profile's gateway (`hermes_cli/web_server_app.py:170`). The standalone dashboard uses the left column on Hermes 0.23.6 and with `dashboard.sessions: legacy` on Hermes 1.0.0. A gateway-hosted listener can use authority on 0.23.6 without advertising queue holding. The Android QA suite runs against 0.23.6 and 1.0.0 with separate data volumes. See the [QA commands](../test-environment.md).

Opening a chat socket on a standalone dashboard can start a sessions-only gateway on demand, where automatic startup is allowed (`web_server_session_relay.py`, `dial_gateway` and `_resolve_gateway`). The relay requests WebSocket close code `4403` before accepting a socket when `?profile=` disagrees with the ticket's profile. An accepted socket closes with `4513` when the gateway cannot be reached, or `4514` when the gateway socket is lost without a sendable close code (`SessionRelay.relay` and `_pipe`). Talaria reconnects on any WebSocket close code.

The following differences apply to the authority in 1.0.0.

- `session.usage` is an event only. As a method it answers `-32601` "not available on this Hermes backend", so Talaria reads the counters the events brought.
- `message.react` on a row that does not exist answers `4001 not_found`, where the legacy dialect answers `4040`.
- `session.interrupt` stops the turn and the queue runs on: the next queued message starts. `hold_queue: true` (`tui_gateway/contracts/canonical_sessions.py`, `CanonicalInterruptParams`) keeps what is queued until `prompt.resume_queue` or the next `prompt.submit` (`gateway/session_queue_hold.py`). The snapshot of `session.resume` and each `session.info` that carries `pending` say `queue_held`; a server from before the hold sends no such key and must not be sent `hold_queue`. Talaria never sends it: its Stop ends only the turn and the queue runs on, as in Talaria web. Another client can still hold the queue, so Talaria reads `queue_held`, keeps the waiting messages as queued while it is true, and offers to resume (`prompt.resume_queue`).
- A turn cut short by a killed process leaves its input `unknown` in `pending`, and the session's queue does not run until `prompt.resolve_unknown` (`admission_id`, `execution_generation`) settles it (the log says `paused: unknown_execution`). A message sent meanwhile is accepted and waits. Talaria lists such inputs as lost and offers to discard them in the chat. The turn that follows still waits for the killed process's turn lease to expire (`agent/turn_facade_lease.py`, `LEASE_TTL_SECONDS` = 300): the server prints "Another Hermes process is using this session" and a count every 15 s as `agent.print` notices, then answers.
- `POST /api/cron/jobs/{id}/trigger` answers at once with the job still `running` (legacy: when the run is over). The schedule screen reads the jobs again until the run has ended.
- An unknown or unserved slash command (`/queue` among them) is refused as `unsupported_command`. The app never sends `/queue`: it holds such a message itself.
- A branch (`session.mutate`, `branch`) must name the row it ends at (`through_message_id`). The session authorities tested on 0.23.6 and 1.0.0 return `4001 session_busy` while the parent is replying, even for an earlier stored row. Resume the parent again when idle to obtain fresh revision and generation values.
- An image-only `prompt.submit` is accepted; the authority persists its otherwise empty user text as `What do you see in this image?` (observed in the v1.0.0 QA chat test). A live optimistic bubble can still have empty text and the image attachment. Compare the stored and live turns by the attached image rather than treating that wording as an extra user send.
- On v1.0.0's authority socket, re-attaching during a turn can yield no replayed start, or only a late delta. Android can reuse a contiguous prefix held in memory for the same profile, session, epoch, turn and segment. With no in-flight text after a required snapshot, it can request a recent window of up to 128 events ending at the resume watermark. Disjoint tails wait for a matching live delta. The UI labels incomplete text separately until an authoritative reply replaces it. The stored transcript is still read on attach and at the turn's end. A live test must require complete replay only when `coversOpenTurn` is true; otherwise it verifies the final stored answer.

Talaria selects the dialect per socket. The authority implementation uses the v0.23.5 canonical session contracts for creation, replay, attachments, pending approvals, clarification and versioned mutations. The wire examples below primarily describe a legacy dashboard. See the [native coverage matrix](native-coverage.md) for the Android implementation and tests.

### 1.8 Other routes in the chat routers

### GET /api/chat/workspaces

- Source: `hermes_cli/web_routers/chat_workspaces.py:72` (`get_chat_workspaces`)
- Auth: same as every `/api/*` REST route (session cookie or bearer; file 01).
- Request: query `profile` (str, optional), `scan` (bool, default false; `scan=1` rescans the configured discovery roots first).
- Response: `{"projects": [Project], "repos": [Repo], "default_cwd": str, "home": str, "scan_enabled": bool}`. `Project` (`hermes_cli/projects_db.py:173`): `id`, `slug`, `name`: str; `description`, `icon`, `color`, `board_slug`, `primary_path`: str | null; `archived`: bool; `created_at`: int; `folders`: `[{"path": str, "label": str | null, "is_primary": bool, "added_at": int}]`. `Repo` (`tui_gateway/methods_projects.py:273`): at least `root`: str, `label`: str, `sessions`: int, `last_active`: float (UNVERIFIED: further keys added later in `_discover_repos_payload`, which was read only to line 300). Errors: `500 {"detail":"Failed to list workspaces"}`.
- Use: the directories a **new** chat may start in. The chosen path goes into `session.create`'s `cwd` (and `/api/pty?cwd=` for the web terminal).
- Android priority: P1 — a workspace picker for new chats; v1 can omit `cwd` and get the server default.

### WS /api/console, /api/pty, /api/pub, /api/events

- Source: `hermes_cli/web_routers/chat_ws.py:241` (`console_ws`), `:475` (`pty_ws`), `:728` (`pub_ws`), `:740` (`events_ws`); failure copy `hermes_cli/web_routers/chat_ws_errors.py`.
- Android opens Console and Hermes TUI from Manage Hermes → Gateway using fresh `/api/auth/ws-ticket` tickets and the selected profile. Console executes a line only from the native input and sends `confirm` only after the server requests it and the user agrees. The TUI exchanges raw terminal frames and sends `ESC[RESIZE:<cols>;<rows>]` after fitting the Android terminal view.
- `/api/console`: the dashboard's curated command console (JSON frames `ready` / `input` / `output` / `complete` / `confirm_required` / `cancel` / `ping`→`pong`). `/api/pty`: raw bytes of an embedded `hermes --tui` terminal (xterm.js), query `resume`, `profile`, `channel`, `fresh`, `cwd`, `attach`; close codes `4404` chat disabled, `4401` auth, `4403` host/origin, `4408` peer not allowed, `4400` bad profile, `4410` child exited, `1011` spawn failed. `chat_ws_errors.py` only produces the human sentence written into that terminal when the child cannot start (Node.js missing, too many terminals, unknown profile). `/api/pub` + `/api/events?channel=<id>`: the PTY child publishes its gateway events to a channel and the web sidebar subscribes (same event frames as `/api/ws`, read-only).
- Android priority: skip — terminal emulation and its sidecar; `/api/ws` carries everything a native chat needs.

---

## 2. Client → server methods

Conventions: `sid` = runtime session id. Every session-addressed method takes `session_id: str` (required) and `profile: str | null` (optional; names the profile whose store / config the call uses — omit for the launch profile). Shapes come from `tui_gateway/contracts/` (closed models: unknown keys → `4000`). Result fields documented as "optional" may be absent; `null` and absent must be treated alike.

### 2.1 Session lifecycle

#### `session.create`

- Source: `tui_gateway/methods_session.py:381` (`_create_session`, body from `:190`); contract `tui_gateway/contracts/sessions.py:118-151`.
- Request params (all optional):
  - `cols`: int — terminal width for server-side rendering (default 80).
  - `source`: str — the session's platform tag, stored on the row. Default (omitted) is `"tui"` on a dashboard process (`agent_factory.py:29`). **`"desktop"` switches on the Desktop-only toolsets** `project`, `desktop_ui`, `catalog` (`agent_factory.py:340`, `toolsets.py:67`), whose tools issue the window-bridge server requests listed above.
  - `cwd`: str — working directory on the **server host**; `cwd_explicit`: bool — true for a deliberate pick.
  - `model`: str, `provider`: str, `reasoning_effort`: str, `fast`: bool, `service_tier`: str — per-session overrides for a new chat (a bad combination answers `4002`).
  - `title`: str — applied when the row is first written.
  - `messages`: `[{"role": str, "content": str, "display_kind"?: "hidden"}]` and `parent_session_id`: str — seed a branch.
  - `idempotency_key`: str — a retried create with the same key (within 5 min, while the session lives) returns the **same** session.
  - `close_on_disconnect`: bool (default false) — reap the session the moment this socket drops instead of parking it.
  - `hidden`, `room_plumbing`, `follow_profile_config`: bool — Desktop / room internals; leave out.
  - `profile`: str.
- Response:
  - `session_id`: str — runtime id.
  - `stored_session_id`: str — the stored id it **will** have. **No database row exists yet**: the row is written by the first `prompt.submit` (drafts would otherwise litter the list). Seeded sessions are the exception.
  - `message_count`: int, `messages`: `[TranscriptMessage]` (empty unless seeded).
  - `info`: `SessionLiveInfo` (section 4.4) with `lazy: true` — the agent is **not built yet**; `tools` / `skills` are `{}`. The build starts right after the reply and a full `session.info` event follows when it finishes.
- Errors: `4002` bad model / reasoning override; `4008` branch errors; `5008` store unavailable; `4064` unknown profile.
- Example:
  ```json
  {"jsonrpc":"2.0","id":2,"method":"session.create","params":{"cols":80,"idempotency_key":"b1f7c9e2-4a53-4a0e-9d2e-6d6a3d0f1c55"}}
  ```
  ```json
  {"jsonrpc":"2.0","id":2,"result":{"session_id":"3f9a1c0e","stored_session_id":"20261129_101502_a1b2c3","message_count":0,"messages":[],"info":{"model":"claude-sonnet-4-5","provider":"anthropic","tools":{},"skills":{},"cwd":"/home/u/code/app","branch":"main","project":null,"lazy":true,"desktop_contract":8,"profile_name":"default"}}}
  ```
- Android priority: P0. Send `idempotency_key`; do **not** send `source: "desktop"` unless the client also handles the desktop bridges (a decline is enough, see 3.5).

#### `session.resume`

- Source: `tui_gateway/methods_session.py:945`; contract `contracts/sessions.py:182-203`, result `LiveSessionSnapshot` (`:73-98`).
- Request params:
  - `session_id`: str, required — the **stored** id (an exact title also resolves).
  - `cols`: int; `source`: str (same meaning as on create); `profile`: str.
  - `omit_messages`: bool (default false) — do not return the transcript (fetch it over REST instead).
  - `inline_images`: bool (default true) — `false` renders image parts as `"[image]"` instead of data URIs. Send `false` on mobile whenever `omit_messages` is false.
  - `lazy`: bool — watch-only attach without an agent (subagent windows). `defer_history`: bool — return at once and hydrate history in the background (`session.resume_progress` events, `hydrating: true`). `eager_build`: bool — build the agent before replying. `close_on_disconnect`: bool.
- Behaviour: if the stored id is **already live in this process**, the call re-attaches this socket to the existing runtime session (same `session_id` as before, replay ring intact) and cancels any pending orphan reap (`_resume_reuse_live`, `:765`). Otherwise it mints a **new runtime id**, loads history, and builds the agent off the response path (`_resume_cold`, `:793`).
- Response (`LiveSessionSnapshot`):
  - `session_id`: str — runtime id to use from now on. `resumed`: str — the stored id actually resumed (may be a compression tip, not the id asked for). `session_key`: str — stored id.
  - `message_count`: int; `messages`: `[TranscriptMessage]`; `messages_omitted`: bool.
  - `info`: `SessionLiveInfo`.
  - `running`: bool; `status`: `"idle" | "starting" | "waiting" | "working" | "streaming" | "resuming"` (`waiting` = an open server request is waiting on a human); `turn_started_at`: float | null; `started_at`: float.
  - `inflight`: object | null — the turn in progress (or a retained failed turn): `{"user": str, "assistant": str, "streaming": bool, "display_kind"?, "corrections"?: [str], "correction_offsets"?: [int], "error"?: str, "status"?: "error", "recoverable"?: bool, "error_surface"?: object}`. `assistant` is the **cumulative** reply text so far (all streamed deltas concatenated).
  - `queued`: `{"user": str}` — a prompt accepted for the next turn.
  - `pending_approval`: `PendingApproval` — oldest unresolved approval (same fields as the `approval` request params minus `session_id`).
  - `open_requests`: `[{"id": "srq-...", "method": str, "params": object}]` — every unanswered server request for the session, oldest first, exactly as originally sent (a batch clarify additionally carries `params.answers` = answers locked so far). **Re-render these as if they had just arrived.**
  - `pending_connection`, `todo_state` (`{"todos": [...], "revision": int}`), `auto_continue` (`{"attempt": int, "interrupted_at": float}` — a crash-interrupted turn is being continued automatically), `hydrating`.
- Errors: `4006` missing id; `4007` not found / no longer live; `4009` disconnect interrupt still settling (retry shortly); `4130` too large; `4132` Kanban transcript; `5000` restore failed / store unavailable.
- Example:
  ```json
  {"jsonrpc":"2.0","id":3,"method":"session.resume","params":{"session_id":"20261129_101502_a1b2c3","cols":80,"omit_messages":true}}
  ```
  ```json
  {"jsonrpc":"2.0","id":3,"result":{"session_id":"3f9a1c0e","resumed":"20261129_101502_a1b2c3","session_key":"20261129_101502_a1b2c3","message_count":14,"messages":[],"messages_omitted":true,"info":{"model":"claude-sonnet-4-5","provider":"anthropic","running":true,"stored_session_id":"20261129_101502_a1b2c3","title":"Fix login bug"},"running":true,"turn_started_at":1795946102.4,"started_at":1795945000.0,"status":"waiting","inflight":{"user":"run the tests","assistant":"Running the suite now.","streaming":true},"open_requests":[{"id":"srq-0a1b2c3d4e5f","method":"approval","params":{"session_id":"3f9a1c0e","request_id":"9c2f...","command":"rm -rf build","description":"recursive delete","choices":["once","session","always","deny"]}}]}}
  ```
- Android priority: P0 — opening an existing chat **and** the reconnect call.

#### `session.activate`

- Source: `tui_gateway/methods_session.py:1054`; contract `contracts/sessions.py:205-216`.
- Request: `session_id` (runtime id, required), `omit_messages`: bool, `cols`: int (accepted, ignored), `profile`.
- Response: the same `LiveSessionSnapshot` as a live `session.resume` (without `resumed`). Re-attaches this socket to a runtime session that is still live. Errors: `4001` runtime id gone; `4007` / `4009` as for resume.
- Android priority: P1 — the cheap reconnect path when the runtime id is still valid; `session.resume` covers the same ground and also handles a dead runtime id.

#### `session.close`

- Source: `tui_gateway/methods_session.py:2053`; contract `contracts/sessions.py:389-401`.
- Request: `session_id` (runtime). Response: `{"closed": bool, "messages": [str]}` — `closed: false` when the id was already gone (not an error); `messages` are plugin finalize texts to show out of band. The stored row stays resumable. A running turn is ended with the session.
- Android priority: P1 — call when the user leaves a chat for good; never call it just because the app went to background.

#### Runtime subscription overflow

The canonical Gateway can retire an individual subscription while its WebSocket stays open. Its `session.replay_gap` event names the affected session and carries `payload.replay_epoch` and `payload.latest_seq`. Talaria resumes that session on the same socket and fetches durable history. When the journal reports `snapshot_required`, one fresh resume supplies the epoch and sequence watermark, pending requests and queue. Frames beyond that watermark continue the transcript. A failed mandatory history read enters the existing reconnect flow. See the [Android entry points and coverage](mobile-parity.md#field-level-dashboard-and-gateway-coverage).

#### `session.events.since`

- Source: `tui_gateway/methods_session.py:2185`; ring `tui_gateway/event_replay.py:189` (`events_since`); contract `tui_gateway/contracts/sessions.py:754-773`.
- Request: `session_id` (runtime), `last_seen`: int? (default 0), `replay_epoch`: str? (accepted and ignored), `profile`?.
- Response: `{"events": [object], "latest_seq": int, "truncated": bool, "count": int, "epoch": str, "open_requests": [OpenRequestEntry]}`. Each element of `events` is an event's **`params` object** (`{"type","session_id","payload","seq"}`), not a full JSON-RPC frame, in `seq` order, all with `seq > last_seen`.
  - `truncated: true` — events between `last_seen` and the oldest retained one were evicted from the ring: do not trust the replay, rebuild from history + `inflight`.
  - `epoch` — this process's `replay_epoch`; if it differs from the one in `gateway.ready` the numbering was reset.
  - `open_requests` — unanswered server requests, same shape as in `session.resume`.
- It only **reads** the ring: it does not attach the socket to the session (use `session.resume` / `session.activate` for that) and does not check that the session exists — an unknown id answers `{"events":[],"latest_seq":0,"truncated":false,...}`, never `4001`.
- Errors: `-32602` non-integer `last_seen`.
- Example: `{"jsonrpc":"2.0","id":5,"method":"session.events.since","params":{"session_id":"3f9a1c0e","last_seen":57}}` → `{"jsonrpc":"2.0","id":5,"result":{"events":[{"type":"tool.complete","session_id":"3f9a1c0e","payload":{"tool_id":"toolu_01A9","name":"terminal","summary":"42 passed"},"seq":58},{"type":"message.delta","session_id":"3f9a1c0e","payload":{"text":"All 42 ","turn_id":"6b1f0c7ad2e94b0f9a3c5d7e8f901234","segment":1,"offset":0},"seq":59}],"latest_seq":59,"truncated":false,"count":2,"epoch":"5f0c1d2e9a7b4c3d8e1f2a3b4c5d6e7f","open_requests":[]}}`
- Android priority: P1 — the precise resync (section 6); without it, fall back to "resume + rebuild from `inflight`" every time.

#### `session.active_list`

- Source: `tui_gateway/methods_session.py:1040`; contract `contracts/sessions.py:267-293`.
- Request: `profile`?: str, `current_session_id`?: str (marks one row `current`). Response: `{"sessions": [SessionActiveItem]}` — one row per live runtime session in this process, insertion order: `id`: str (runtime id), `session_key`: str (stored id), `status`: `"idle"|"starting"|"waiting"|"working"|"streaming"|"resuming"`, `title`: str, `preview`: str, `model`: str, `message_count`: int, `started_at`: float, `last_active`: float, `current`: bool, `source`: str | null.
- Android priority: P1.

#### `session.history`

- Source: `tui_gateway/methods_session.py:1884`; contract `contracts/sessions.py:492-502`.
- Request: `session_id` (runtime). Response: `{"count": int, "messages": [TranscriptMessage]}`.
- `TranscriptMessage` (`contracts/common.py`): `role`: str (`user` | `assistant` | `tool` | `system`), `text`: str?, `content`: any?, `tool_call_id`: str?, `name`: str?, `context`: str?, `args`: object?, `labels`: [ToolLabel]?, `reasoning`: str?, `timestamp`: float?, `row_id`: int?, `display_kind`: str?, `display_metadata`: any?; extra keys allowed.
- Android priority: P1 — the WebSocket alternative to the REST transcript route in file 03.

#### `session.title`

- Source: `tui_gateway/methods_session.py:1118`; contract `contracts/sessions.py:310-321`.
- Request: `session_id` (runtime), `title`: str? — absent = read, present = set (must be non-empty).
- Response: `{"title": str, "session_key"?: str, "pending"?: bool}` — `pending: true` means no row exists yet and the title is applied on the first turn. Also emits `session.info`. Errors: `4021` empty, `4022` invalid / duplicate, `5007` store.
- Android priority: P1.

#### `session.usage`

- Source: `tui_gateway/methods_session.py:1351`; contract `contracts/sessions.py:505-517`.
- Request: `session_id` (runtime). Response: a `Usage` object (section 4.3) plus optional `credits_lines`: [str], `credits_usage_window`: bool, `nous_route`: bool. Runs on the pool and may wait on a provider usage API.
- Talaria uses the chat counters and context fields. Users manage provider credits and subscriptions with Hermes or the provider.
- Android priority: P1.

#### `session.context_breakdown`

- Source: `tui_gateway/methods_session.py:1360`; contract `contracts/sessions.py:520-581`.
- Request: `session_id`. Response: `{"categories": [{"id": str, "label": str, "color": str, "tokens": int}], "context_max": int, "context_used": int, "context_percent": int, "estimated_total": int, "context_estimated": bool, "context_source": str, "model": str, "context_files": [{"label","path","chars","est_tokens","loaded","status"}], "prompt_cache": object | null}`. Category ids: `system_prompt`, `tool_definitions`, `rules`, `skills`, `mcp`, `subagent_definitions`, `memory`, `conversation` (`agent/context_breakdown.py:143`). Runs on a concurrent read lane (does not block other calls).
- Android priority: P2.

### 2.2 Sending input

#### `prompt.submit`

- Source: `tui_gateway/methods_prompt.py:856`; busy path `tui_gateway/session_auto_continue.py:400` (`_handle_busy_submit`); contract `tui_gateway/contracts/prompt_voice.py:25-78`.
- Request params:
  - `session_id`: str (runtime), required.
  - `text`: str — the user's message. A leading `/command` is **not** interpreted here; slash commands go through `slash.exec`.
  - `queued`: bool — "run after the current turn": if a turn is running, hold this as the next turn and never steer / redirect / interrupt with it.
  - `display_kind`: `"hidden"` only — a model-visible turn with no user bubble.
  - `title_preview`: str (first ~1000 chars) — title input only, for long pastes.
  - `surface`: `"hud"` | `"voice-live"`; `voice_context`: str; `voice_turn`: bool; `interrupted`: bool — voice / HUD only.
  - `truncate_before_row_id`: int | `truncate_before_message_id`: str | `truncate_before_user_ordinal`: int, with `confirm_truncate`: true (and `confirm_empty_truncate`, `confirm_deep_truncate`, `rebind_survivor_row_ids`) — rewind / edit / regenerate. A truncation target without `confirm_truncate` is refused.
  - `profile`: str.
  - There is **no attachments param** in this dialect: images staged with `image.attach_bytes` are consumed by the next submit automatically; file attachments are referenced by putting the returned `@file:...` text into `text`.
- Response: `{"status": "streaming" | "queued" | "steered" | "redirected", "user_row_id"?: int, ...}`
  - `streaming` — the session was idle; a turn was started. Events follow. `user_row_id` is the durable row id of this user message when persistence is already proven.
  - When a turn is **already running** the call is never rejected; the server applies `display.busy_input_mode` (config; default `interrupt`):
    - `interrupt` → text-only input is handed to the running agent as a redirect → `redirected`. If the agent cannot redirect: the prompt is queued and the running turn is hard-interrupted → `queued`.
    - `steer` → injected after the current tool call → `steered`; falls back to `queued` (never interrupts).
    - `queue`, or `queued: true` in the request, or compression in flight, or the submit carries staged images → `queued` (images never interrupt).
  - `queued` prompts are stored (a user row is written at accept time) and run automatically when the current turn ends: the client then simply sees a new `message.start`.
  - Other optional result fields: `survivor_user_row_ids`, `survivor_row_id_map` (after a truncation), `turn_isolation`, `admission_id` + `forwarded: true` (the prompt was handed to another owner's queue), `voice_stopped`.
- Errors: `4001` runtime id gone; `4007` / `4009` re-attach refused; `4009` `"session busy"` (truncation while running) or `"subagent still running"`; `4090` ownership refusal with `error.data.reason`; `4004` bad truncation; `5035` retiring. A build failure does **not** fail this call: the reply is `streaming` and the failure arrives as `message.complete` with `status: "error"`.
- Side effect: the calling socket becomes (one of) the session's transports (`methods_prompt.py:918-924`), so submitting on a new socket re-attaches the session.
- Example:
  ```json
  {"jsonrpc":"2.0","id":10,"method":"prompt.submit","params":{"session_id":"3f9a1c0e","text":"Run the test suite and fix what fails"}}
  ```
  ```json
  {"jsonrpc":"2.0","id":10,"result":{"status":"streaming","user_row_id":412}}
  ```
- Android priority: P0.

#### `image.attach_bytes`

- Source: `tui_gateway/methods_prompt.py:1065`; contract `contracts/prompt_voice.py:122-135`; limit `tui_gateway/prompt_attachments.py:21` (25 MiB decoded).
- Request: `session_id` (runtime), `content_base64`: str (alias `data`; raw base64 or a `data:image/<subtype>;base64,` data URL, `prompt_attachments.py:60-72`), `filename`: str?, `ext`: str? (hints only; magic bytes decide the extension).
- Response: `{"attached": true, "path": str, "count": int, "name": str, "width"?: int, "height"?: int, "token_estimate"?: int, "bytes": int, "text": "[User attached image: <name>]", "remainder": ""}` — `path` is the server-side file; `count` is how many images are staged for the next prompt.
- Errors: `4015` no payload, `4016` unsupported extension, `4017` invalid base64 / empty, `4018` too large, `5027` write failed.
- The whole image travels in **one WebSocket text frame** (base64 inflates by 4/3; a 25 MiB image is a ~33 MiB frame). Set the client's max frame size accordingly and downscale on the phone first.
- Android priority: P1.

#### `file.attach`

- Source: `tui_gateway/methods_prompt.py:1154`; contract `contracts/prompt_voice.py:176-199`.
- Request: `session_id`, `data_url`: str (`data:<mime>;base64,<...>`), `name`: str — or `path`: str for a file already visible to the server. (`staged_upload` is for the browser upload route.)
- Response: `{"attached": true, "name": str, "path": str, "ref_path": str, "ref_text": "@file:<ref>", "uploaded": bool}`. **The client must put `ref_text` into the prompt text**; nothing else tells the agent the file exists.
- Errors: `4015` nothing given, `5028` staging failed.
- Android priority: P1.

#### `image.detach`

- Source: `tui_gateway/methods_prompt.py:1177`. Request: `session_id`, `path` (the `path` returned by attach). Response: `{"detached": bool, "count": int}`.
- Android priority: P1 — needed as soon as attach exists (a removed thumbnail must not ride the next prompt).

#### `pdf.attach`

- Source: `tui_gateway/methods_prompt.py:1096`; limit 50 MiB. Request: `session_id`, `content_base64` | `path`, `filename`?, `first_page`?, `last_page`?. Response: `{"attached": true, "filename": str, "pages_attached": int, "pages": [{"path","page","name","width","height","token_estimate"}], "count": int, "text": str}`. Needs `pdftoppm` on the server (`5028` otherwise).
- Android priority: P2.

### 2.3 Steering and stopping

#### `session.interrupt`

- Source: `tui_gateway/methods_session_interrupt.py:81`; shared body `tui_gateway/session_lifecycle.py:825` (`_interrupt_session_turn`); contract `contracts/sessions.py:632-651`.
- Request: `session_id` (runtime); optional `resume`: bool (the caller will continue the turn itself; the completion then says `paused: true`), `expected_hosted_task_id`: str (rooms).
- Response: `{"status": "interrupted"}` (also when nothing was running — it is idempotent), or `{"status": "not_interrupted", "interrupted": false}` for a hosted-task mismatch. `turn_isolation: true` may ride along.
- Effects, in order: the queued prompt(s) are **dropped**; the agent gets a hard interrupt; every open server request of the session is withdrawn (`request.cancel`, reason `interrupted`); every pending approval is deny-resolved and announced with one `approval.cancelled` (reason `interrupt`). The turn then ends through the normal path: `message.complete` with `status: "interrupted"` (text = whatever was produced), then `session.info` with `running: false`. If the turn thread was already gone the server just clears `running` and no `message.complete` is sent.
- The reply returns before the turn has actually stopped. Keep the UI in "stopping" until `message.complete` or `session.info.running == false`.
- Example: `{"jsonrpc":"2.0","id":20,"method":"session.interrupt","params":{"session_id":"3f9a1c0e"}}` → `{"jsonrpc":"2.0","id":20,"result":{"status":"interrupted"}}`
- Android priority: P0 — the Stop button.

#### `session.steer`

- Source: `tui_gateway/methods_session_interrupt.py:183` (`_correction_method`, `:145`); contract `contracts/sessions.py:654-670`.
- Request: `session_id`, `text`: str (non-empty, else `4002`).
- Response: `{"status": "queued" | "rejected", "text": str}`. `queued` = accepted, will be injected into the next tool result of the running turn (no new user turn). `rejected` = the session is idle or the agent refused: **the client should send the text as a normal `prompt.submit` instead**. During compression the text is queued as a next-turn prompt (also `queued`).
- Errors: `4010` agent cannot steer; `5000` steer raised.
- Android priority: P1.

#### `session.redirect`

- Source: `tui_gateway/methods_session_interrupt.py:186`. Same params.
- Response: `{"status": "redirected" | "queued" | "rejected", "text": str}`. `redirected` = the running model call is redirected with this text while keeping finished work. `queued` = held for the next turn (agent still building, or compression in flight).
- Errors: `4010` agent cannot redirect; `5000`.
- Android priority: P1. (A plain `prompt.submit` while busy already produces redirect-or-queue behaviour under the default busy mode; these two methods are for an explicit UI choice.)

### 2.4 Answering prompts

#### `approval.respond`

- Source: `tui_gateway/methods_prompt.py:1369`; queue `tools/approval.py:150` (`resolve_gateway_approval`); contract `contracts/prompt_voice.py:330-347`.
- Request: `session_id` (runtime), `choice`: `"once" | "session" | "always" | "deny"` (default `"deny"`), `request_id`: str? — the approval's **queue id** (`params.request_id` of the `approval` request, **not** the `srq-` id), `all`: bool? — resolve every pending approval, `reason`: str? — for a denied `access` / `network` card.
  - With neither `request_id` nor `all`, the **oldest** pending approval is resolved.
- Response: `{"resolved": int}` — how many approvals this unblocked. `0` means nothing matched (already answered elsewhere, timed out, or cancelled).
- If the runtime id is stale (`4001`), the server falls back to finding the session by `request_id` among live sessions, then by treating `session_id` as a stored id (`methods_prompt.py:1556`), so a card that outlived a reconnect can still be answered.
- Resolving the queue entry makes the server withdraw its own `approval` server request with `request.cancel` (reason `resolved`). So when answering this way **no response frame is needed**.
- Errors: `5004`.
- Example: `{"jsonrpc":"2.0","id":30,"method":"approval.respond","params":{"session_id":"3f9a1c0e","request_id":"9c2f4b7e1d3a4c5f8e6d7a9b0c1d2e3f","choice":"once"}}` → `{"jsonrpc":"2.0","id":30,"result":{"resolved":1}}`
- Android priority: P0. (Alternative: a response frame, section 3.1. Pick one.)

#### `approval.pending`

- Source: `tui_gateway/methods_prompt.py:1349`. Request: `session_id` (runtime). Response: `{"approvals": [PendingApproval]}` — `PendingApproval`: `request_id`, `command`, `description`, `pattern_key`, `pattern_keys`, `allow_permanent`, `allow_session`, `smart_denied`, `choices`, `tool_name` (all optional; extra keys allowed). Waits for the agent build (`5032` possible).
- Android priority: P1 — `session.resume` already returns `open_requests`; this is a cheap re-check.

#### `approval.received`

- Source: `tui_gateway/methods_prompt.py:1358`. Request: `session_id`, `request_id`. Response: `{"acknowledged": bool}` (true while the approval is still pending). Pure acknowledgement in this version (`tools/approval.py:289`).
- Android priority: P2.

#### `clarify.lock`

- Source: `tui_gateway/methods_prompt.py:1311`; `tui_gateway/server_requests.py:348` (`lock_answer`); contract `contracts/prompt_voice.py:288-307`.
- Request: `request_id`: str — the `clarify` server request's id (`srq-...`), `question_id`: str — a `qid` from its `questions`, `answer`: str | null (`null` = skipped; a non-string is JSON-encoded), `profile`?. No `session_id`.
- Response: `{"status": "ok", "remaining": [qid]}` or `{"status": "expired"}` (the wait already ended; not an error). Answers stay editable (call again with the same `question_id`) until the last one is locked; **the lock that empties `remaining` resolves the whole request** with `outcome: "submitted"` — no response frame needed.
- Errors: `4002` missing ids / unknown `question_id`.
- Example: `{"jsonrpc":"2.0","id":31,"method":"clarify.lock","params":{"request_id":"srq-7d1e2f3a4b5c","question_id":"q1","answer":"PostgreSQL"}}` → `{"jsonrpc":"2.0","id":31,"result":{"status":"ok","remaining":[]}}`
- Android priority: P0.

#### `request.answer`

- Source: `tui_gateway/methods_prompt.py:1333`. Request: `id`: str (the `srq-` id), `result`: object (what the response frame's `result` would be), `profile`?. Response: `{"status": "ok" | "expired"}`. A proxy for the response frame, for a client that knows the request only from a resume snapshot.
- Android priority: P2.

### 2.5 Slash commands

Slash commands are **client-routed**: `prompt.submit` never interprets them. The reference flow (`tui_gateway/AGENTS.md`, "Slash command flow"): handle client-local commands locally (`/help`, `/clear`, `/new`, `/resume`, `/quit`, ...); send everything else to `slash.exec`; if that answers error `4018`, call `command.dispatch`; act on the returned directive.

#### `slash.exec`

On the [main session authority](https://github.com/NousResearch/hermes-agent/blob/326bc6eabae2c0bdf289fccb41f7b0c443adaf18/gateway/plugin_command_choice.py), a viewer can send a fresh `ask_owner` for each execution. The plugin's `ctx.ask_choice` then broadcasts a `clarify` server request carrying the same token in `owner`. Talaria displays and answers the question only while that command is pending in its originating viewer. A different viewer leaves the request unanswered, including on reconnect. Sending an error would settle it for everyone.

- Source: `tui_gateway/methods_tools.py:1032`; contract `tui_gateway/contracts/tools_commands.py:305-325`.
- Request: `session_id` (runtime), `command`: str — the command line, with or without the leading `/` (e.g. `"model"` or `"/usage"`), `profile`?.
- Response, one of:
  - `{"output": str, "warning"?: str}` — text to show (never sent to the model). `"(no output)"` when empty.
  - A dispatch directive (see `command.dispatch`): `{"type": "send" | "skill" | "prefill" | "alias" | "exec" | "plugin", ...}` — the server rerouted the command itself.
- Errors: `4004` empty; `4018` `"skill command: use command.dispatch for /<name>"` or a snapshot-restore refusal; `5030` worker failure; `4001`. Runs on the pool, up to 45 s (`HERMES_TUI_SLASH_TIMEOUT_S`).
- Commands that change live state (`/model X`, `/compress`, `/reasoning`, `/yolo`, `/title`, ...) are mirrored onto the live session by the server and announced with `session.info`. `/compress` should go through `session.compress` instead (it outlives the slash timeout).
- Android priority: P1.

#### `command.dispatch`

- Source: `tui_gateway/methods_tools.py:988`; contract `contracts/tools_commands.py:268-300`.
- Request: `name`: str (without `/`), `arg`: str?, `session_id`: str?, `profile`?.
- Response `{"type": ..., ...}`:
  - `exec` / `plugin` → `output`: str — show it.
  - `alias` → `target`: str — run that command instead.
  - `send` → `message`: str — submit `message` as a normal `prompt.submit`.
  - `skill` → `message`: str (the expanded skill prompt, to submit), `name`: str, `display`?: str — **render `display`, never `message`**, as the user bubble.
  - `prefill` → `message`: str for the composer, `notice`?: str.
  - `status`?: str may accompany any of them.
- Errors: `4018` `"not a quick/plugin/bundle/skill command: <name>"`.
- Android priority: P1.

#### `commands.catalog`

- Source: `tui_gateway/methods_tools.py:433`; contract `contracts/tools_commands.py:205-249`.
- Request: `session_id`?: str, `profile`?. Response: `{"pairs": [[name, description]], "sub": {name: [subcommand]}, "canon": {alias: canonical}, "commands": {name: {"argument_mode"?: "options"|"text"|"mixed", "desktop"?, "desktop_subcommands"?}}, "categories": [{"name": str, "pairs": [[name, description]]}], "skills": {name: {"usage": int, "origin": str}}, "skill_count": int, "warning": str, "plugin_discovery_error": str, "plugin_commands": {name: description}}`.
- Android priority: P1 — the `/` completion menu.

### 2.6 Model, provider, reasoning effort

#### `config.set`

- Source: `tui_gateway/methods_config_set.py:589` (setters table `:573`); contract `tui_gateway/contracts/config_free_tier_control.py:67-102`.
- Request: `key`: str, `value`: any (string words), `session_id`?: str (runtime), `scope`?: str, `confirm_expensive_model`?: bool, `profile`?.
- Response: `{"key": str, "value": str | bool | null, ...extras}`.
- For the session-scoped keys `model`, `fast`, `yolo`, `reasoning`: a non-empty `session_id` that is not live answers `4001` (resume, then retry) unless `scope: "global"`.
- **`key: "model"`** (`_set_model`, `:176`) — `value` is a `/model` argument string: `"<model> [--provider <id>] [--session | --global | --once] [--reasoning <level>]"` (`hermes_cli/model_switch.py:620`). `--session` = this chat only; `--global` = also save as the profile default; `--once` = next turn only. Requires a live session (`4001` otherwise).
  - Idle session: switched at once. Response `{"key":"model","value":"<resolved model>","warning":str,"confirm_required":bool,"confirm_message":str,"scope":"session"|...}`; a `session.info` event follows.
  - **Turn running: the switch is deferred** to the start of the next turn; response carries `deferred: true`, and `session.info` already reports the pending model. If the deferred switch is later refused, a `notification.show` (key `model_switch.dropped`) says so.
  - **Guarded picks**: when `confirm_required` is true **nothing was applied**; show `confirm_message` and repeat the same call with `confirm_expensive_model: true`.
- **`key: "reasoning"`** (`_set_reasoning`, `:389`) — `value` one of `minimal | low | medium | high | xhigh | max | ultra` (`hermes_constants.py:1198`) or `none` / `false` / `disabled` to turn thinking off; applied to the live session only (default scope) or saved with `scope: "global"`. The display words `show | hide | full | clamp` (and aliases) change reasoning **display** instead; `hide` stops `reasoning.delta` events for the session. Unknown word → `4002`. Response `{"key":"reasoning","value":"<word>"}` + `session.info`.
- **`key: "yolo"`** — `value` `"1"` / `"0"` (or empty to toggle); session-scoped approval bypass (`scope: "global"` flips `approvals.mode`). Response `value` is `"1"` | `"0"`, `scope`.
- **`key: "fast"`** — `value` `fast | normal | ultrafast | auto | cold | status | toggle`.
- Other keys (`busy`, `approvals.mode`, `details_mode`, `personality`, `cwd`, ...) are profile settings (file 04).
- Errors: `4002` bad value / unknown key; `4030` pinned key; `5032` agent build.
- Example:
  ```json
  {"jsonrpc":"2.0","id":40,"method":"config.set","params":{"key":"model","session_id":"3f9a1c0e","value":"gpt-5 --provider openai --session"}}
  ```
  ```json
  {"jsonrpc":"2.0","id":40,"result":{"key":"model","value":"gpt-5","warning":"","confirm_required":false,"confirm_message":"","scope":"session"}}
  ```
- Android priority: P0 (model), P1 (reasoning, yolo, fast).

#### `model.options`

- Source: `tui_gateway/methods_complete.py:320`; contract `contracts/config_free_tier_control.py` (`ModelOptionsParams` / `ModelOptionsResult`, ends `:599`). The list of pickable providers and models. Shape belongs to file 04 (models/providers); it is called over this socket (pooled handler).
- Optional `providers[].capabilities[<model>].reasoning_efforts` follows the same rules as [GET /api/model/options](04-profiles-models-capabilities.md#get-apimodeloptions).
- Android priority: P0 — the model picker's data source.

#### `config.get`

- Source: `tui_gateway/methods_config.py:288`. Request `key` (+ `session_id` for `reasoning` / `fast`). Response union `{"value"?, "model"?, "provider"?, "providers"?, ...}`. Details in file 04.
- Android priority: P2 — `session.info` already carries model, provider and reasoning effort.

### 2.7 Context compression

#### `session.compress`

- Source: `tui_gateway/methods_session.py:1992` (`_compress_live`, `:1943`); contract `contracts/sessions.py:587-627`.
- Request: `session_id` (runtime), `focus_topic`: str? (omit when empty), `profile`?.
- Response: `{"status": "compressed" | "aborted" | "pending", "removed": int, "before_messages": int, "after_messages": int, "before_tokens": int, "after_tokens": int, "summary": {"noop": bool, "aborted": bool, "headline": str, "token_line": str, "note"?: str, ...}, "usage": Usage, "info": SessionLiveInfo, "messages": [TranscriptMessage]}` — `messages` is the **replacement transcript**. Or `{"compressed": false, "lock_held": true, "message": str}` when another compression holds the lock.
- Events around it: `status.update` `{kind:"compressing", text:"⠋ compressing N messages (~T tok)…"}` at the start, `session.info` when done (the stored id may have rotated), `status.update` `{kind:"status", text:"ready"}` at the end.
- Only for an **idle** session: `4009` while a turn runs. Other errors: `5005`, `5032`, `4090`-style ownership refusal.
- LLM-bound and slow: the reference clients wait up to 660 s.
- Android priority: P1.

Automatic compression happens inside a turn with no client call: `status.update` kinds `compacting` → `compacted` (section 4.5) and a rotated `stored_session_id` in the next `session.info`.

### 2.8 Presence and capabilities

#### `gateway.capabilities`

- Source: `tui_gateway/methods_voice.py:518`. Request: none. Response: `{"per_session_exclusive_submit": bool}`.
- Android priority: P2.

#### `client.activity`

- Source: `tui_gateway/methods_voice.py:555`; contract `contracts/liveness.py:76-95`. Request: `sessions`: [str] (≤16 runtime ids in view), `idle_seconds`: float ≥ 0, `basis`: `"system" | "page"`, `can_alert`: bool, `away`: bool. Response `{}`. Send only if `client.capabilities` answered `client_activity: true`.
- Android priority: P2.

### 2.9 Side agents and sub-agents

#### `prompt.background`, `prompt.btw`

- Source: `tui_gateway/methods_prompt.py:1218`, `:1242`. Request: `session_id`, `text`. Response: `{"task_id": str}`; the answer arrives later as `background.complete` / `btw.complete` (`{"task_id","text","question"?}`).
- Android priority: P2.

#### `subagent.list`, `subagent.tail`, `subagent.steer`, `subagent.interrupt`

- Source: `tui_gateway/methods_subagents.py:53`, `:188`, `tui_gateway/methods_session.py:2086`, `methods_subagents.py:164`; contracts `tui_gateway/contracts/profiles_vault_complete_foreign_subagents.py:672-750`. `subagent.list {session_id}` → `{"subagents": [{"subagent_id": str, "parent_id"?, "depth"?, "goal"?, "delegation_id"?, "model"?, "started_at"?, "status"?, "tool_count"?, "last_tool"?, "accepting_steer"?, "child_session_id"?}], "delegations": [{"delegation_id","task_index","status","goal","error"?,"dispatched_at"?,"completed_at"?}]}`; `subagent.tail {session_id, subagent_id}` → `{"subagent_id","available": bool,"text": str,"truncated": bool}` (last 16 KiB); `subagent.steer {session_id, subagent_id, text}` → status `queued` (accepted, not yet delivered); `subagent.interrupt {session_id, subagent_id}`.
- Android priority: P2 — the `subagent.*` events (section 4.6) are enough for a progress card.

---

## 3. Server → client requests

Mechanics (source: `tui_gateway/server_requests.py`):

- The server writes `{"jsonrpc":"2.0","id":"srq-<12 hex>","method":<name>,"params":{"session_id":<runtime id>,...}}` to the session's socket(s) and the agent thread **blocks** until it is settled.
- Settle it with a response frame: `{"jsonrpc":"2.0","id":"srq-...","result":{...}}`. No reply comes back for a response frame. A response for an id that is no longer open is dropped silently.
- An `error` response (`{"id":"srq-...","error":{"code":-32601,"message":"..."}}`) settles the request as "nobody answered" at once: the tool fails fast instead of waiting for its timeout. **Answer every request you cannot show with `-32601`** — except the window-owned ones (3.5).
- The server withdraws a request with one `request.cancel` event (4.7) when it times out, the turn is interrupted, the session closes, another surface answered, or the process shuts down. After that the card must go; a late answer is ignored.
- Unanswered requests survive a disconnect: they are listed in `open_requests` of `session.resume` / `session.activate` / `session.events.since` and must be re-rendered from there (they are **not** re-sent as frames and are not in the event replay ring).
- If several clients are attached to the session, each gets the frame; the first settlement wins and the others see `request.cancel` (reason `resolved`).

### 3.1 request `approval`

- Source: emitted by `tui_gateway/server.py:692` (`_emit_approval_request`), payload `server.py:639` (`_approval_request_payload`), queue entry built in `tools/approval.py:1098-1105`; contract `tui_gateway/contracts/server_requests.py:184-235`.
- Params:
  - `session_id`: str — runtime id.
  - `request_id`: str — the approval **queue id** (32 hex chars). This, not the `srq-` id, is what `approval.respond` takes and what `approval.cancelled.request_ids` lists.
  - `command`: str — the command to run, already redacted server-side. `description`: str — why it was flagged.
  - `choices`: [`"once"` | `"session"` | `"always"` | `"deny"`] — the buttons to offer, precomputed: always `once` and `deny`; `session` unless `smart_denied` or `allow_session == false`; `always` only when also `allow_permanent != false`.
  - `allow_permanent`: bool?, `allow_session`: bool?, `smart_denied`: bool?, `tool_name`: str?, `pattern_key`: str?, `pattern_keys`: [str]? (extra keys are allowed on this model).
  - `kind`: `"command"` (default when absent) | `"access"` | `"network"`. `access` carries `path`: str and `access`: `"read" | "read_write"`; `network` carries `host`: str and optional `label`; both may carry `risk`: str (one line).
- Result (response frame): `{"choice": "once" | "session" | "always" | "deny", "all"?: bool, "reason"?: str}`. `all: true` resolves every pending approval of the session with the same choice.
- Meaning of the choices: `once` = allow this one command; `session` = allow this pattern for the rest of the session; `always` = save to the permanent allowlist; `deny` = block (the model is told the user refused).
- Timeout: `approvals.timeout`, default 300 s (`tools/approval_context.py:328`); on timeout the command is blocked ("Silence is not consent") and the request is withdrawn.
- Two equivalent ways to answer: the response frame above, or the `approval.respond` RPC with `request_id` (2.4). Both end in `tools.approval.resolve_gateway_approval`.
- Example:
  ```json
  {"jsonrpc":"2.0","id":"srq-0a1b2c3d4e5f","method":"approval","params":{"session_id":"3f9a1c0e","request_id":"9c2f4b7e1d3a4c5f8e6d7a9b0c1d2e3f","command":"rm -rf build/","description":"recursive delete","pattern_key":"rm_recursive","pattern_keys":["rm_recursive"],"allow_permanent":true,"allow_session":true,"choices":["once","session","always","deny"]}}
  ```
  ```json
  {"jsonrpc":"2.0","id":"srq-0a1b2c3d4e5f","result":{"choice":"once"}}
  ```
- Android priority: P0.

### 3.2 request `clarify`

- Source: `tui_gateway/server.py:970` (`_clarify_block`), settlement rule `tools/clarify_batch.py:15` (`settle_batch`); contract `contracts/server_requests.py:36-60`.
- Params: `session_id`: str; `questions`: `[{"qid": str, "question": str, "choices": [str] | null, "multi_select": bool}]` (1–5 entries; `choices: null` = free text); `answers`: `{qid: str | null}` — present **only** in an `open_requests` replay (answers already locked; `null` = skipped).
- Answering, per question: `clarify.lock {request_id: "srq-...", question_id: qid, answer}` (2.4). The last lock settles the request.
- Or close it with one response frame. Result: `{"answers": {qid: str | null}, "outcome"?: "submitted" | "timed_out" | "cancelled"}`. Frame answers are laid over earlier locks. **A result without an `answers` object (e.g. `{}`) is "cancel all"**: locked answers are kept and the outcome is `cancelled`. An `error` response does the same.
- Multi-select (`multi_select: true`): send the answer as a **JSON array encoded in the string** (e.g. `"[\"PostgreSQL\",\"SQLite\"]"`), or pass a real JSON array as `answer` to `clarify.lock` (non-strings are JSON-encoded server-side). A plain string counts as one typed answer (`tools/clarify_tool.py:36-47`).
- Timeout: `clarify` timeout from config (`tools/clarify_gateway.get_clarify_timeout`, 300 s fallback; `<= 0` = wait forever) (`server.py:960`). On timeout the request is withdrawn and the tool receives the answers locked so far with `outcome: "timed_out"`.
- The `clarify` tool call is also visible as `tool.start` / `tool.complete` with `name: "clarify"` (always emitted, even with tool progress off).
- Example:
  ```json
  {"jsonrpc":"2.0","id":"srq-7d1e2f3a4b5c","method":"clarify","params":{"session_id":"3f9a1c0e","questions":[{"qid":"q1","question":"Which database should I target?","choices":["PostgreSQL","SQLite"],"multi_select":false},{"qid":"q2","question":"Anything to avoid?","choices":null,"multi_select":false}]}}
  ```
  ```json
  {"jsonrpc":"2.0","id":"srq-7d1e2f3a4b5c","result":{"answers":{"q1":"PostgreSQL","q2":null},"outcome":"submitted"}}
  ```
- Android priority: P0.

### 3.3 requests `sudo` and `secret`

- Source: `tui_gateway/agent_callbacks.py:233-267` (callbacks), `server.py:950` (`_ask`, 300 s timeout); contract `contracts/server_requests.py:245-262`.
- `sudo` params: `session_id`, `command`: str (redacted original command). `secret` params: `session_id`, `env_var`: str, `prompt`: str, `metadata`: object?.
- Result for both: `{"value": str}` — `""` means skipped / declined. The value is a password or secret: use a masked field, never log or persist it.
- Example: `{"jsonrpc":"2.0","id":"srq-aa11bb22cc33","method":"sudo","params":{"session_id":"3f9a1c0e","command":"sudo apt install jq"}}` → `{"jsonrpc":"2.0","id":"srq-aa11bb22cc33","result":{"value":"<typed password>"}}`
- Android priority: P1 — until implemented, answer `{"value": ""}` or error `-32601` so the tool fails fast.

### 3.4 requests `vault.unlock_prompt`, `vault.save_login`, `vault.code`

- Source: contract `contracts/server_requests.py:265-290`. Params: `{backend, display_name}`; `{origin, site}`; `{site?, hint?}`. Result `{"value": str}` (`vault.save_login` expects a JSON string `{"identifier","password"}`).
- Android priority: P2 — decline with `-32601` until implemented.

### 3.5 Requests a phone must decline

- `terminal.read`, `preview.read`, `window.read`, `preview.act`, `tour` are **window-owned** (only a window that owns the requested surface for that session can answer). Decline with error code **`4404`** (`server_requests.py:131`, `NOT_SHOWN_CODE`), which counts as "this client is not the owner" and settles only when every attached client declined. Send `4404` only if `client.capabilities` answered `declines_not_shown: true`; a `-32601` here would settle the request at once and steal it from a Desktop window attached to the same session.
- `setup_beat`, `theme.apply`, `theme.pick`, `display.install.sudo` and any unknown method: answer `{"error":{"code":-32601,"message":"no handler for server request: <method>"}}`.
- Example decline: `{"jsonrpc":"2.0","id":"srq-112233445566","error":{"code":4404,"message":"no window here shows this session"}}`
- Android priority: P0 for the decline path (one generic handler), skip for the features.

---

## 4. Server → client events

Envelope (source: `tui_gateway/server.py:575` `_event_frame`, `:581` `_emit`, `:555` `write_json`; `tui_gateway/event_replay.py:72` `_stamp_event`):

```json
{"jsonrpc":"2.0","method":"event","params":{"type":"<event>","session_id":"<runtime id>","payload":{...},"seq":123}}
```

- `type`: str. `session_id`: runtime id, or `""` for a broadcast to every connected socket. `payload`: object, omitted when the event has none.
- `seq`: int — per-session, strictly increasing by 1, starts at 1 for each runtime id in each server process. Stamped on **every** event that has a non-empty `session_id`, whether or not anyone is attached. Absent on broadcasts and on `gateway.ready`.
- Broadcast events (`session_id: ""`): `session.reclaimed`, `approval.cancelled`, `sessions.changed` and the other change signals, `skin.changed`. Their payload names the session when relevant.
- Events are delivered only for sessions this socket is attached to (it created, resumed, activated or submitted to them), plus broadcasts.
- Payload models are closed on the server side but new optional fields appear every release: **ignore unknown fields**.

### 4.1 Turn stream

#### event `message.start`

- Source: `tui_gateway/prompt_turn.py:1190` (`_run_prompt_submit`); also emitted for server-started turns: queued-prompt drain, crash auto-continue (`session_auto_continue.py:128`), background-process notifications (`session_notifications.py:415`), goal/loop follow-ups (`prompt_turn.py:431`). Contract `contracts/events.py:135`.
- Payload: `{"turn_id": str}` — 32 hex chars, the identity of this turn's reply stream (`stream_segments.py:25`). (`display_kind`, `display_text`, `notification_category`, `text` exist only in the session-authority dialect.) Server-started follow-up turns emit an extra `message.start` **without any payload** just before the stamped one (the follow-up dispatcher emits one, then `_run_prompt_submit` emits its own): treat consecutive `message.start` events with no `message.complete` between them as one turn.
- Meaning: a turn is now running for this session. It is the **only** announcement of a turn the client did not start itself (a drained queued prompt, an auto-continue).
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"3f9a1c0e","payload":{"turn_id":"6b1f0c7ad2e94b0f9a3c5d7e8f901234"},"seq":41}}`
- Android priority: P0.

#### event `message.delta`

- Source: `tui_gateway/prompt_turn.py:780-787` (`_emit_delta`); identity stamping `tui_gateway/stream_segments.py:54`; contract `contracts/events.py:164`.
- Payload:
  - `text`: str — the chunk to append. (`null` = segment boundary, session-authority dialect only; ignore.)
  - `rendered`: str? — server-side ANSI rendering for terminals. Ignore.
  - `turn_id`: str, `segment`: int, `offset`: int — which turn, which text segment of that turn (number of `message.interim` seals before it, starting at 0), and how many **UTF-16 code units** of that segment were sent before this chunk. Kotlin `String.length` counts UTF-16 code units, so `offset == currentSegmentText.length` when nothing was lost or duplicated.
- De-duplication rule: a chunk whose `(turn_id, segment, offset)` range the client already holds is a re-send (replay after reconnect, second socket): drop it. A chunk whose `offset` is beyond the local length means frames were lost: resync (section 6).
- Coalesced: up to 33 ms of deltas arrive back to back.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"3f9a1c0e","payload":{"text":"Running the ","turn_id":"6b1f0c7ad2e94b0f9a3c5d7e8f901234","segment":0,"offset":0},"seq":42}}`
- Android priority: P0.

#### event `message.interim`

- Source: `tui_gateway/prompt_turn.py:791-794`; contract `contracts/events.py:184`. Emitted only when `display.interim_assistant_messages` is on (default true).
- Payload: `text`: str — the complete text of the segment being sealed (assistant commentary next to tool calls); `already_streamed`: bool — true when the same text was already delivered as `message.delta` chunks of this segment; `turn_id`: str; `segment`: int — the segment this seals. After it, the next deltas belong to `segment + 1` with `offset` restarting at 0.
- Client rule: finish the current streaming bubble as its own assistant message whose content is `text`. If `already_streamed`, replace the streamed buffer with `text` (do not show it twice); otherwise add `text` as a new bubble. A re-sent seal of an already-sealed `(turn_id, segment)` is not a new bubble.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"message.interim","session_id":"3f9a1c0e","payload":{"text":"Running the suite now.","already_streamed":true,"turn_id":"6b1f0c7ad2e94b0f9a3c5d7e8f901234","segment":0},"seq":47}}`
- Android priority: P1 — without it, commentary before tool calls is glued to the final answer or lost when `message.complete` replaces the buffer.

#### event `message.complete`

- Source: `tui_gateway/prompt_turn.py:943` (`_complete_turn_payload`), emitted at `:1223`; failure path `tui_gateway/session_auto_continue.py:561` (`_emit_terminal_turn_error`); contract `contracts/events.py:281-305`.
- Payload:
  - `text`: str — the final assistant response (the last segment). Authoritative: replace the streamed text of the current segment with it. May be `""` (keep whatever was streamed). For `status: "error"` with no model text it is a human-readable account of the failure.
  - `status`: `"complete" | "error" | "interrupted"`.
  - `usage`: `Usage` (4.3) — authoritative final counters for the session.
  - `reasoning`: str? — the last reasoning block, for clients that did not stream it.
  - `warning`: str? — a status note to show with the turn.
  - `response_previewed`: bool? — `text` was already delivered as a `message.interim`; **do not render it again**. `response_reused`: bool? — `text` repeats a response already delivered this turn; adds no text. `response_transformed`: bool? — `text` was rewritten after streaming; treat as the replacement even if it is not an extension of what was streamed.
  - `error`: str? and `recoverable`: bool? (true) — on `status: "error"`. `partial`: bool? — `text` is partial model output kept from before the failure. `error_surface`: `{"layer": str, "code": str, "retryable": bool, "provider"?, "model"?, "resets_at"?: float, "usage_limit"?: {...}}`? — advisory classification. `billing`: `{"provider","provider_label","model","billing_url","is_nous","message","unverified"?}`? with `failure_reason`: str? — a billing wall.
  - `persisted_turn`: `{"row_ids": [int], "complete": bool, "user_row_id"?: int, "final_assistant_row_id"?: int, "user_row_ids"?: [int]}`? — database row ids of what this turn wrote (for binding optimistic bubbles to stored rows).
  - `paused`: bool? — an interrupted turn its interrupter will continue.
  - `rendered`: str? — ANSI rendering. Ignore.
- Exactly one per turn that reached the agent. Followed by `session.info` (`running: false`).
- `error_surface.layer` is one of `provider` (the model API failed), `endpoint` (a custom or local endpoint did not answer), `streaming` (the stream dropped mid-reply), `auth`, `billing`, `gateway` (Hermes itself failed), `disk` (host disk full) (`agent/error_surface.py`); the turn-start path also sends `{"layer": "runtime", "code": "agent_init_failed"}`. `code` is mostly an `agent/error_classifier.py` `FailoverReason` value (`rate_limit`, `context_overflow`, `model_not_found`, ...); `resets_at` is Unix seconds. The English `text` of a failed turn is already built from the same table (`tui_gateway/user_messages.py`).
- Talaria shows `warning` as a notice in the server's words, and for `status: "error"` one localized hint per layer, with words of its own for `context_overflow`/`payload_too_large` and for rate limits (with the local time from `resets_at` when given). Without `error_surface` it falls back on `failure_reason` for the reasons it knows (`auth*`, `billing*`, `context_overflow`, rate limits) and otherwise shows only the failed reply. `recoverable`, `partial` and the other fields are not shown, and `billing_url` is not linked.
- Example (success): `{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"3f9a1c0e","payload":{"text":"All 42 tests pass now.","usage":{"model":"claude-sonnet-4-5","input":18234,"output":912,"reasoning":0,"prompt":18234,"completion":912,"total":19146,"calls":4,"context_used":21500,"context_max":200000,"context_percent":11,"context_source":"provider_usage","context_estimated":false,"compressions":0},"status":"complete","persisted_turn":{"row_ids":[412,413,414,415],"complete":true,"user_row_id":412,"final_assistant_row_id":415}},"seq":88}}`
- Example (interrupted): `{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"3f9a1c0e","payload":{"text":"","usage":{"model":"claude-sonnet-4-5","input":900,"output":40,"reasoning":0,"prompt":900,"completion":40,"total":940,"calls":1},"status":"interrupted"},"seq":97}}`
- Android priority: P0.

#### events `reasoning.delta`, `reasoning.available`, `thinking.delta`

- Source: `tui_gateway/agent_callbacks.py:141-144` (`reasoning.delta`), `tui_gateway/tool_progress.py:409` (`reasoning.available`), `agent_callbacks.py:123-129` (`thinking.delta`); contract `contracts/events.py:154-181`.
- Payload (all three): `text`: str; `verbose`: bool? (present only when the session's tool-progress mode is `verbose`).
- `reasoning.delta`: one streamed chunk of model reasoning; append. Sent only while the session shows reasoning (`display.show_reasoning`, default true; `config.set reasoning hide` turns it off). No `turn_id` / offset stamping: replayed reasoning cannot be de-duplicated by identity.
- `reasoning.available`: a whole reasoning block from a non-streaming provider; show it as one block.
- `thinking.delta`: **not** model reasoning — wait notices and spinner text ("waiting for model response…"). Show as a transient status line, replace rather than append.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"reasoning.delta","session_id":"3f9a1c0e","payload":{"text":"The failing test imports "},"seq":43}}`
- Android priority: P1.

### 4.2 Tools

Tool events are gated by the session's tool-progress mode (`display.tool_progress`: `all` default | `verbose` | `off`; `tui_gateway/agent_factory.py:329`, `:500`). With `off`, `tool.start` / `tool.complete` / `tool.generating` are **suppressed except** for card tools (`clarify`, `manage_connections`, `setup_mcp`, `image_generate`, `manage_catalog`, `delegate_task`, `setup_beat`, `set_theme`, `edit_file`, `patch`, `write_file`; `agent_factory.py:504`), todo tools, any completion carrying an `inline_diff`, and failed results that need the user. A `tool.complete` for one of these never arrives without its `tool.start`.

#### event `tool.generating`

- Source: `tui_gateway/agent_callbacks.py:165`. Payload: `{"name": str}`. The model has started writing a tool call's arguments; `tool.start` follows when the call is dispatched. No id.
- Android priority: P1 — an early "preparing <tool>…" hint.

#### event `tool.start`

- Source: `tui_gateway/tool_progress.py:283` (`_on_tool_start`); contract `contracts/events.py:418`.
- Payload: `tool_id`: str — the model's tool-call id, the key that pairs it with `tool.complete`; `name`: str; `context`: str — a short one-line preview of the arguments (≤ ~80 chars), ready to show; `args`: object? — the full arguments (absent when empty; for todo tools possibly a partial merge); `args_text`: str? — only in `verbose` mode; `labels`: `[{"kind": "connector"|"mcp"|"tool", "app": str, "action": str, "emoji": str, "text": str, "name": str, "preview": str}]`? — what a bridged `tool_call` wrapper really runs: render `labels[].text` instead of parsing the wrapper's name; `preview`: str? (mirrored child rows).
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"tool.start","session_id":"3f9a1c0e","payload":{"tool_id":"toolu_01A9","name":"terminal","context":"pytest -q","args":{"command":"pytest -q"}},"seq":49}}`
- Android priority: P0.

#### event `tool.complete`

- Source: `tui_gateway/tool_progress.py:331` (`_on_tool_complete`); contract `contracts/events.py:435`.
- Payload: `tool_id`: str; `name`: str; `args`: object?; `duration_s`: float?; `result`: any — the tool result parsed as JSON when it parses, else the raw string (can be large; the replay code budgets for results of about 64 KiB each, `event_replay.py:32`); `summary`: str? — one-line outcome, ready to show; `inline_diff`: str? — rendered diff for file edits; `image_path`: str? — a server-side image the call produced; `result_text`: str? (verbose mode); `todos`: [object]? and `revision`: int? (todo tools); `labels`: [ToolLabel]?.
- A tool that waited on an approval or clarify completes only after the user answered; a denied command completes with a result that says it was blocked.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"tool.complete","session_id":"3f9a1c0e","payload":{"tool_id":"toolu_01A9","name":"terminal","args":{"command":"pytest -q"},"duration_s":12.4,"result":{"output":"42 passed","exit_code":0},"summary":"42 passed"},"seq":63}}`
- Android priority: P0.

#### event `tool.progress`

- Source: `tui_gateway/tool_progress.py:393`; contract `contracts/events.py:477`. Payload: `tool_id`, `name`, `progress`: float, `total`: float?, `percent`: int?, `message`: str?. MCP `notifications/progress`, at most one per 500 ms per call.
- Android priority: P1.

#### event `todo.updated`

- Source: `tui_gateway/tool_progress.py:378`; contract `contracts/events.py:492`. Payload: `{"todos": [object], "revision": int}` — the full task list after a todo tool ran (also returned as `todo_state` by `session.resume`); keep only the highest `revision`. Each todo has at least `id`: str, `content`: str, `status`: `"pending" | "in_progress" | "completed" | "cancelled"` (`tools/todo_tool.py:9`, `:63-77`); other keys may be present.
- Android priority: P1.

#### event `tool.output_risk`

- Source: `tui_gateway/tool_progress.py:400`; contract `contracts/events.py:464`. Payload: `tool_id`, `name`, `risk`: str, `findings`: [str], `redacted`: bool.
- Android priority: P2.

### 4.3 Usage and the context meter

`Usage` object (source: `tui_gateway/server.py:1270` `_get_usage`, `agent/context_breakdown.py:130`; contract `tui_gateway/contracts/common.py:28`). Session-cumulative counters:

| Field | Type | Meaning |
|---|---|---|
| `model` | str | current model |
| `input`, `output`, `reasoning` | int | tokens |
| `prompt`, `completion`, `total` | int | tokens (provider accounting; `prompt` includes cache reads/writes) |
| `calls` | int | API calls |
| `context_used`, `context_max` | int? | tokens in the context window now / window size |
| `context_percent` | int? | 0–100 |
| `context_source` | str? | where the number comes from; `context_estimated`: bool? is true unless it is `provider_usage` |
| `compressions` | int? | compressions so far |
| `cache_hit_pct` | int? | prompt-cache hit rate |
| `avg_latency_s`, `avg_tps` | float? | rolling averages |
| `active_subagents` | int? | live background sub-agents |
| `cost_usd`, `cost_status` | float?, str? | cost when known |
| `plan_gauge` | `{"id","label","used_bp","resets_at_ms"?}`? | usage-window plan allowance (`used_bp` = basis points) |

The five `context_*` fields are **all absent** until the first API call of the session has reported usage: an absent meter means "unknown", not "empty".

#### event `session.usage`

- Source: `tui_gateway/server.py:1855` (`_start_usage_ticker`); contract `contracts/events.py:320-356`.
- Payload: `{"usage": Usage}`. Sent about once per second while a turn runs, only when the counters changed. The ticker is stopped before `message.complete`, whose `usage` is authoritative. (The many top-level counters in the contract belong to the session-authority dialect.)
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"session.usage","session_id":"3f9a1c0e","payload":{"usage":{"model":"claude-sonnet-4-5","input":9120,"output":310,"reasoning":0,"prompt":9120,"completion":310,"total":9430,"calls":2,"context_used":10400,"context_max":200000,"context_percent":5,"context_source":"provider_usage","context_estimated":false,"compressions":0}},"seq":52}}`
- Android priority: P1.

Cost: there is no dedicated cost event. `usage.cost_usd` appears when the agent knows it; otherwise use the `session.usage` method or the REST usage routes (file 03/05).

### 4.4 Session state

#### event `session.info`

- Source: `tui_gateway/server.py:1435` (`_session_info`); emitted after the agent build (`session_registry.py:193`), at the end of every turn (`session_workdir.py:483`), after model / reasoning / yolo / title / cwd changes and compression. Contract `contracts/common.py:73` (`SessionLiveInfo`, extra keys allowed).
- Payload (also the `info` of create / resume / activate):
  - `model`: str, `provider`: str — current route; while a deferred switch is pending these already name the **pending** model.
  - `reasoning_effort`: str — `""` = provider default, `"none"` = thinking off, else the level; `reasoning_effort_wire`: str — the level actually sent after clamping.
  - `service_tier`: str, `fast`: bool.
  - `yolo`: bool — approvals are bypassed (session flag, process flag or `approvals.mode: off`); `approval_mode`: `"manual" | "smart" | "off"`.
  - `running`: bool — **the authoritative "turn in progress" flag**; `turn_started_at`: float | null.
  - `title`: str; `stored_session_id`: str — current stored id (changes after compression).
  - `cwd`: str, `branch`: str | null, `project`: `{"id","slug","name","primary_path"?}` | null, `terminal_backend`: str, `personality`: str, `profile_name`: str.
  - `tools`: `{toolset: [tool name]}`, `skills`: `{category: [skill]}`, `mcp_servers`: `[{"name","status"?,"tool_count"?,"error"?}]`.
  - `usage`: `Usage`?; `system_prompt`: str? (can be tens of kilobytes); `credential_warning`: str?; `version`, `release_date`, `update_behind`, `update_command`, `desktop_contract`; `lazy`: bool? (true only in the pre-build shape).
- Example (end of turn, trimmed): `{"jsonrpc":"2.0","method":"event","params":{"type":"session.info","session_id":"3f9a1c0e","payload":{"model":"claude-sonnet-4-5","provider":"anthropic","reasoning_effort":"medium","reasoning_effort_wire":"medium","service_tier":"","fast":false,"yolo":false,"approval_mode":"manual","tools":{"terminal":["terminal"]},"skills":{},"cwd":"/home/u/code/app","branch":"main","project":null,"terminal_backend":"local","personality":"","running":false,"turn_started_at":null,"title":"Fix login bug","stored_session_id":"20261129_101502_a1b2c3","desktop_contract":8,"version":"0.23.5","usage":{"model":"claude-sonnet-4-5","input":18234,"output":912,"total":19146,"calls":4},"profile_name":"default","mcp_servers":[]},"seq":89}}`
- Android priority: P0.

#### event `session.title`

- Source: `tui_gateway/prompt_turn.py:824` (auto-title hook); contract `contracts/events.py:359`.
- Payload: `{"session_id": str, "title": str}` — **`payload.session_id` is the stored id**, while the envelope `session_id` is the runtime id.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"session.title","session_id":"3f9a1c0e","payload":{"session_id":"20261129_101502_a1b2c3","title":"Fix login bug"},"seq":90}}`
- Android priority: P1.

#### event `error`

- Source: every `_emit("error", ...)`: turn cancelled before the agent was ready (`methods_prompt.py:715`), ownership refusal at turn start (`prompt_turn.py:136`), a queued prompt failed to start (`session_auto_continue.py:515`), agent build failure (`session_registry.py:298`), resume hydration failure (`session_registry.py:630`), configured model switch failed (`model_switch.py:520`), last-resort turn failure when the terminal frame could not be built (`prompt_turn.py:1066`). Contract `contracts/events.py:114`.
- Payload: `{"message": str}`. On 1.0.0 an agent build failure adds `code: "provider_not_configured"` when no provider is set up, and `error_surface` (same shape as on `message.complete`) when the failure is an auth or provider one (`tui_gateway/session_registry.py`). Talaria shows the same hint as for a failed turn, and for `provider_not_configured` points to Providers.
- Meaning: a session-level failure **outside** the normal terminal frame. No `message.complete` is guaranteed to follow. Treat it as "turn (if any) is over": show the message, stop the spinner, then trust the next `session.info.running`.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"error","session_id":"3f9a1c0e","payload":{"message":"Turn cancelled before the agent was ready"},"seq":12}}`
- Android priority: P0.

#### event `session.reclaimed`

- Source: `tui_gateway/session_lifecycle.py:603`; contract `contracts/events.py:567`. **Broadcast** (`session_id: ""` on the envelope, no `seq`).
- Payload: `{"session_id": str (runtime id that died), "stored_session_id": str, "reason": "idle_timeout" | "lru_evict" | "ws_orphan_reap"}`.
- Meaning: that runtime id is gone. If the chat is open, `session.resume` the stored id.
- Android priority: P1.

#### event `session.resume_progress`

- Source: `tui_gateway/session_registry.py:594-629`; contract `contracts/events.py:555`. Payload: `{"phase": "history", "status": "loading" | "complete" | "failed", "message_count"?: int, "message"?: str}`. Only after a `session.resume` with `defer_history: true`.
- Android priority: P2.

### 4.5 Status, notices

#### event `status.update`

- Source: `tui_gateway/server.py:728` (`_status_update`), `tui_gateway/agent_callbacks.py:115`, and direct emitters; contract `contracts/events.py:310`.
- Payload: `{"kind": str, "text": str}`. Kinds seen in source: `status` (generic line; text `"ready"` clears a pinned status), `lifecycle`, `compacting` (automatic context compression in progress), `compacted` (it finished; `agent/conversation_compression.py:106`), `compressing` (manual `session.compress` running), `goal`, `loop`, `heartbeat`, `process` (e.g. `"Resuming interrupted turn…"`). Unknown kinds: show `text` as a transient line.
- Example (the `text` wording is illustrative): `{"jsonrpc":"2.0","method":"event","params":{"type":"status.update","session_id":"3f9a1c0e","payload":{"kind":"compacting","text":"Compacting context…"},"seq":70}}`
- Android priority: P1.

#### events `notification.show`, `notification.clear`, `notice`

- Source: `tui_gateway/agent_callbacks.py:131-138`, `:173`, `tui_gateway/session_registry.py:66-71`, `tui_gateway/session_compression.py:228`, `tui_gateway/model_switch.py:470`; contracts `contracts/events.py:505-525`, `:123`.
- `notification.show` payload: `text`: str, `level`: `"info" | "warn" | "error" | "success"`, `kind`: `"sticky" | "ttl" | "agent"`, `ttl_ms`: int?, `key`: str?, `id`: str?, `detail`: str?. A new notice with the same `key` replaces the old one. Known keys: `agent-build-slow` (the agent is taking long to start), `model_switch.dropped`, `sessions.auto_prune`.
- The release sends `notification.clear` with `{"key": str}`. Main can also send `scope` in the event payload. A session clear releases the emitting session's claim. A sessionless clear with this scope has no effect. Account and legacy unscoped clears withdraw the key across that dashboard and profile. The chat notice panel updates every open viewer. See the [verification matrix](mobile-parity.md#gateway-ownership-and-live-verification-on-2026-12-01).
- `notice` carries `{"message": str}`.
- Android priority: P1 (`notification.*`: a snackbar is enough), P2 (`notice`).

### 4.6 Delegated sub-agents

#### events `subagent.spawn_requested`, `subagent.start`, `subagent.progress`, `subagent.thinking`, `subagent.tool`, `subagent.complete`

- Source: `tui_gateway/tool_progress.py:494` (`_progress_subagent`), payload builder `:469`; contract `contracts/events.py:654-692`. Emitted regardless of the tool-progress mode. They ride the **parent** session's stream (envelope `session_id` = parent runtime id) while the parent's `delegate_task` tool call is open (`tool.start` name `delegate_task` … `tool.complete`).
- Payload (one shape for all six):
  - Always: `goal`: str, `task_count`: int, `task_index`: int (0-based slot in the batch).
  - Identity (optional on old emitters): `subagent_id`: str — the stable key for one child; `parent_id`: str? (nesting); `child_session_id`: str? (stored id of the child's own transcript); `delegation_id`: str?; `depth`: int?.
  - `model`: str?, `toolsets`: [str]?, `tool_count`: int?.
  - Rollups: `input_tokens`, `output_tokens`, `reasoning_tokens`, `api_calls`: int?; `files_read`, `files_written`: [str]?; `output_tail`: `[{"tool": str, "preview": str, "is_error": bool}]`?.
  - Per event: `tool_name`: str? and `text`: str? (for `subagent.tool`, `text` and `tool_preview` both carry the tool's argument preview; for `subagent.thinking`, `text` is the child's reasoning and is **omitted** when reasoning display is off; for `subagent.progress`, batched tool names).
  - On `subagent.complete`: `status`: `"completed" | "failed" | "error" | "timeout" | "interrupted"` (also `queued` / `running` on earlier events), `summary`: str?, `duration_seconds`: float?.
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"subagent.tool","session_id":"3f9a1c0e","payload":{"goal":"Audit the auth module","task_count":2,"task_index":0,"subagent_id":"sa_7f3c","depth":1,"model":"claude-haiku-4-5","tool_count":3,"tool_name":"read_file","text":"src/auth/session.py","tool_preview":"src/auth/session.py"},"seq":58}}`
- Android priority: P1 — one progress card per `subagent_id`; ignore until then (the parent's `delegate_task` tool row still shows start and end).

### 4.7 Prompt withdrawal

#### event `request.cancel`

- Source: `tui_gateway/server_requests.py:176` (`_emit_cancel`); contract `contracts/server_requests.py:412-427`.
- Payload: `{"id": "srq-...", "method": str, "reason": str}` — `reason` one of `timeout`, `interrupted`, `shutdown`, `resolved` (answered through another path or surface), `session_closed`, or free text from the approval tool.
- Meaning: remove exactly the card for that `id`. `resolved` is not a failure (for an approval answered via `approval.respond` it is the normal echo of the client's own answer).
- Example: `{"jsonrpc":"2.0","method":"event","params":{"type":"request.cancel","session_id":"3f9a1c0e","payload":{"id":"srq-0a1b2c3d4e5f","method":"approval","reason":"resolved"},"seq":61}}`
- Android priority: P0.

#### event `approval.cancelled`

- Source: `tui_gateway/session_lifecycle.py:617`; contract `contracts/events.py:578`. **Broadcast** (envelope `session_id: ""`).
- Payload: `{"session_id": str (runtime), "stored_session_id": str, "reason": str, "cancelled_count": int, "request_ids": [str]}` — `request_ids` are approval **queue ids**; `reason` e.g. `interrupt`, `ws_orphan_reap`, `idle_timeout`, `lru_evict`, `tui_close`. The waits resolved as deny, but the user did not refuse.
- Android priority: P1 — redundant with `request.cancel` while connected; useful to clear cards after a reconnect.

### 4.8 Other events

- `sessions.changed` (broadcast, payload `{}`; source `tui_gateway/change_watcher.py` `_CHANGE_WATCHES`, contract `contracts/events.py:881`): the session store moved, whichever process wrote it; refetch the session list (file 03). Android priority: P1.
- An open Android chat also coalesces this broadcast and re-reads its latest stored messages with `GET /api/sessions/{id}/messages`. Another client may have written a user row without a user-message event on this socket. The broadcast has no session id, so a read may find no change; it must leave live reply events in place.
- `background.complete`, `btw.complete`: `{"task_id": str, "text": str, "question"?: str}` (`contracts/events.py:619`). P2.
- `review.summary`: `{"text": str}` — background review of the last turn. P2.
- `reaction`: `{"kind": str}`; `message.reaction`: `{"row_id": int, "reactions": [{"emoji","author","at"?,"seen"?}], "role": str}`. P2.
- `plugin.card`: `{"plugin_id","card_id","text","directive"?: {"name","attrs"}}`. P2.
- `session.control.update`: `{"control": {...}}` — goal / loop / heartbeat automation state (`contracts/config_free_tier_control.py:740`). P2.
- `connection.request` / `connection.update`: connector sign-in card (`contracts/connectors_operation.py:199-243`: `op_id`, `seq`, `deadline_at`, `timeout_seconds`, `targets`, ...), answered with the `connection.respond` method. P2.
- `moa.reference`, `moa.aggregating`, `moa.progress`, `moa.phase`: Mixture-of-Agents progress (`contracts/events.py:698-727`). P2.
- `agent.terminal.output` `{"process_id","chunk"}`, `terminal.close` `{"process_id"}`: background processes owned by the agent. P2.
- Event names that **do not exist** in the v0.23.5 legacy dialect (older servers or the session-authority dialect may send some): `user.message`, `session.busy`, `message.interrupted`, `session.interrupted`, `approval.request`, `clarify.request`, `clarify`, `clarify.expire`, `context.update`, `session.context`, `cwd.update`, `workspace.update`, `model.update`, `tool_call`, `tool_result`, `message.reasoning`, `message.reasoning.delta`. Do not implement them for stock `hermes dashboard`.

---

## 5. Turn state machine

```
            prompt.submit -> {"status":"streaming"}
 IDLE ───────────────────────────────────────────────► STARTING
  ▲                                                        │ message.start {turn_id}
  │                                                        ▼
  │   session.info {running:false}                      RUNNING ◄──────────────────────────┐
  │◄──────────────── ENDING ◄── message.complete ───────  │                                │
  │                              {status}                  │ approval / clarify / sudo /    │
  │                                                        │ secret request                 │
  │   error  (no terminal frame)                           ▼                                │
  └◄─────────────────────────────────────────────────── WAITING ── answer / request.cancel ─┘
```

**What opens a turn.** `message.start`. For a turn the client started there are two signals: the `prompt.submit` reply `{"status":"streaming"}` and the `message.start` event. They can arrive in **either order** (the reply is written by the dispatcher, the event by the turn thread). `message.start` is emitted only **after the agent is built** (`methods_prompt.py:689-722` waits for the build, then `prompt_turn.py:1190` emits): on a freshly created or cold-resumed session it can trail the reply by seconds, and by much longer on a slow host (a `notification.show` with key `agent-build-slow` appears after 30 s; the wait is capped at 600 s by `agent.build_wait_timeout`). For turns the server starts itself (queued prompt drained after the previous turn, crash auto-continue, background-process wake-ups, goal / loop follow-ups) `message.start` is the only signal. Set "running" on whichever comes first: a `streaming` reply, `message.start`, any delta or tool event, or `session.info.running == true`.

**Inside a turn**, events for one session keep the order in which the turn thread emitted them (one writer lock per socket, coalesced deltas flushed ahead of any other frame). A typical tool-using turn:

```
[notification.show key=agent-build-slow]            (only if the agent build takes > 30 s)
message.start {turn_id}
reasoning.delta*  /  thinking.delta*
message.delta*    {segment:0, offset:..}
message.interim   {segment:0, already_streamed:true}   (commentary sealed before tools)
tool.generating {name}
tool.start {tool_id}
   [request: approval ...  <- answer ->  request.cancel {reason:"resolved"}]   (when the tool needs consent)
   [subagent.* ...]                                                        (when the tool is delegate_task)
   [tool.progress*]
tool.complete {tool_id}
session.usage*                                         (about 1/s while counters move)
message.delta*    {segment:1, offset:..}
message.complete  {status, text, usage}
session.info      {running:false, usage, ...}
[session.title]                                        (first turn, when auto-titling renames the chat)
[session.control.update]  [review.summary]             (later, asynchronous)
```

Guarantees and non-guarantees:

- `tool.start` and `tool.complete` pair by `tool_id`. Do not assume any ordering between events of different tool ids (pair strictly by id, never by position).
- Exactly one `message.complete` per turn that reached the agent, with a `status`. It is the last turn-stream frame; `session.info` follows it.
- The mid-turn usage ticker is stopped before `message.complete`: no `session.usage` for that turn arrives after it.
- Turn ends **without** `message.complete` in these cases: the turn was cancelled before the agent was ready, or the session stopped running first (`error` event, `methods_prompt.py:715`); an interrupt found the turn thread already gone (the server only clears `running`); the session was reaped or closed mid-turn (`session.reclaimed`, or silence if the socket was gone). `session.info.running == false`, an `error` event, `session.reclaimed`, or a `4001` are all terminal for the client's "running" state.
- A build failure after a `streaming` reply ends as `message.complete {status:"error", error, recoverable:true, error_surface:{layer:"runtime", code:"agent_init_failed", retryable:true}}` followed by `session.info`.
- `message.complete.status == "error"` keeps the failed turn in the session's `inflight` snapshot, so a client that missed the frame learns of the failure from the next `session.resume`.
- After `message.complete`, a queued prompt (if any) starts the next turn immediately: a new `message.start` can follow within milliseconds, before or after the `session.info`.
- Events of **different** sessions on one socket interleave freely.

**WAITING.** While a server request is open the agent thread is blocked: no deltas flow, `session.resume` reports `status: "waiting"`. The turn resumes on the answer, or the request is withdrawn (`request.cancel`) and the tool reports a refusal / timeout to the model, which then continues the turn.

**Stopping.** `session.interrupt` → reply `{"status":"interrupted"}` (immediately) → `request.cancel` for each open request + `approval.cancelled` (if any were pending) → `message.complete {status:"interrupted"}` → `session.info {running:false}`. Queued prompts are discarded by an interrupt.

**Busy input.** A `prompt.submit` during a turn never errors; its `status` says what happened (2.2). `redirected` and `steered` keep the same turn (no new `message.start`; the text is recorded in `inflight.corrections`); `queued` becomes the next turn.

---

## 6. Reconnect and resync

What the server does when the socket drops (source: `tui_gateway/ws.py:724-771`, `tui_gateway/session_lifecycle.py:1133` `_close_sessions_for_transport`):

- The running turn is **not** stopped. Sessions created with `close_on_disconnect: true` are torn down at once; all others are parked on a drop sink.
- Events keep being produced, numbered (`seq`) and stored in the session's replay ring while nobody listens (`server.py:555-572`: stamping happens before the transport lookup).
- Replay ring limits (`tui_gateway/event_replay.py:30-36`): 512 events **and** 4 MiB per session, 64 MiB / 64 sessions per process, oldest evicted first. A long tool-heavy or delta-heavy disconnect overflows it.
- Orphan reaper (`server.py:146-170`, `dashboard.ws_orphan_reap_grace_s`, default **20 s**; `dashboard.ws_orphan_activity_stale_s`, default 600 s): after the grace, an **idle** parked session is reaped (runtime id gone; `session.reclaimed` reason `ws_orphan_reap`). A parked session with a **running** turn is left alone while the turn shows activity (model tokens, tool heartbeats); only a turn idle for 600 s is interrupted and then reaped. Any re-attach cancels the reap.
- Open server requests stay open (their own timeouts keep running: 300 s for approvals by default).
- A server restart loses everything in memory: new `replay_epoch`, all runtime ids invalid, `seq` restarts at 1. A turn that was running is marked in the database and `session.resume` schedules an automatic continuation (`auto_continue` in the resume reply; `status.update {kind:"process", text:"Resuming interrupted turn…"}` then `message.start`).

Client procedure after any reconnect:

1. Mint a new ticket, open the socket, wait for `gateway.ready`, send `client.capabilities {server_requests:true}`.
2. Compare `gateway.ready.payload.replay_epoch` with the one stored for the previous connection. **Different epoch → the server restarted**: discard every runtime id and every `seq` watermark.
3. For the chat on screen call **`session.resume`** with the **stored** id (`omit_messages: true` if the transcript is cached or fetched over REST). This is what re-attaches the socket: `session.events.since` alone does **not** attach, and without an attach no live events arrive. (`session.activate` with the old runtime id is an equivalent attach when the id is still live; `prompt.submit` also attaches.)
4. Look at the reply:
   - `session_id` equals the old runtime id **and** the epoch is unchanged → same live session, `seq` continuity holds → step 5.
   - `session_id` differs → the old runtime session is gone (reaped, or restarted server). Rebuild the screen from stored history (`messages` of the resume, or REST `GET /api/sessions/{stored id}/messages`, file 03) plus the `inflight` snapshot; reset the watermark to 0 for the new runtime id; skip step 5.
5. Call **`session.events.since`** `{session_id: <runtime id>, last_seen: <highest seq applied>}` (section 2.1). `truncated: true` or an `epoch` that differs from the connection's `replay_epoch` means the replay cannot be trusted: rebuild as in step 4, second case, and continue live from `latest_seq`.
6. Feed replayed events through the normal event handler. Live events that arrived between steps 3 and 5 overlap the replay: **drop any event whose `seq` is ≤ the highest applied `seq` for that runtime id**, and additionally apply the `(turn_id, segment, offset)` rule to `message.delta` (it also protects against a second socket attached to the same session).
7. Re-render prompts from `open_requests` (of the resume reply and of `session.events.since`; same ids): `approval` and `clarify` cards exactly as if the request frame had just arrived (a batch clarify carries `params.answers` with what is already locked). Remove any card whose id is not listed — it was answered or withdrawn while offline. `pending_approval` (oldest approval) and `approval.pending` give the same approvals by queue id.
8. If `running` is false and `inflight` is null but the client believed a turn was running, the turn finished while offline: refetch the transcript tail.

Rebuilding a live bubble from `inflight` (when replay is unavailable): `inflight.user` is the prompt, `inflight.assistant` is the cumulative reply text so far across segments, `inflight.streaming` says whether more is coming, `inflight.error` marks a retained failed turn. Seed the bubble with `assistant`, then continue with live deltas; the first live delta's `segment` / `offset` no longer line up with a bubble seeded this way, so after an `inflight` seed either append blindly (with text-overlap heuristics) or wait for `message.complete.text` to replace the tail.

Other consistency checks worth having: on app foreground, `session.active_list` tells in one call which runtime ids are still alive and their `status`, without attaching to anything; `4001` on any call is the signal to resume.

---

## 7. Server quirks

Server behaviour a client has to handle on the stock dashboard (legacy dialect):

- **Capability gate.** Without `client.capabilities {server_requests:true}` approvals are silently withdrawn and commands blocked.
- **Unknown-key refusals.** Optional `prompt.submit` keys newer than the server are refused with `4000`. A client can drop `voice_turn` / `title_preview` and resend, but should never resend without `queued` or `display_kind`, because that would change the meaning.
- **Lost `prompt.submit` reply.** A timeout does not mean the prompt was not accepted; query session state (`session.active_list` / resume) instead of blindly re-submitting. Talaria keeps the message on screen, reconnects, and takes it for accepted when the resume snapshot names it (`inflight.user` of a running turn, `inflight.corrections`, `queued.user`, a `pending` row) or the stored transcript has a new user row with its text; otherwise the text goes back to the composer. Sent again unchanged on a session-authority gateway, it carries the same `submission_id`. While this is undecided the message is also written down with the unsent draft of its chat (its text, `submission_id`, and the newest stored row id held when it was sent). If the app is ended before the answer is known, the next opening of that chat decides from the stored transcript alone: a user row with the same text and a higher row id means it was accepted; otherwise the text returns to the composer and keeps its `submission_id`. A first message whose chat was never stored (`GET /api/sessions/{id}/messages` answers `404`) returns in the next new chat.
- **`message.complete` after interim.** `response_previewed` / `response_reused` mean the final text is already on screen.
- **`inflight.assistant` is cumulative**, so replaying it next to already-rendered text duplicates it; match by prefix / overlap.
- **Stale runtime ids.** Approval answers for a card that outlived a reconnect rely on the server's `request_id` fallback; other calls resume on `4001`.
- **Full resume payload size.** `inline_images:false` and `omit_messages:true` keep image data URIs out of the resume reply.
- **Large frames vs. keepalive.** A ping queued behind a multi-megabyte upload frame looks lost; suspend keepalive while a large request is being written.
- **Tool Search wrappers.** A `tool_call` wrapper's real tool is taken from `labels` / the envelope.

---

## 8. Minimal Android chat loop

Smallest correct sequence against stock `hermes dashboard`. `→` client to server, `←` server to client.

**A. Connect**

1. REST: `POST /api/auth/ws-ticket` (authenticated; file 01) → `{"ticket":"<t>","ttl_seconds":30}`.
2. Open `wss://<host>/api/ws?ticket=<t>` (no `Origin` header).
3. `←` `{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{..., "replay_epoch":"E"}}}`. If `payload.session_authority == true`, use the authority shapes in section 1.7.
4. `→` `{"jsonrpc":"2.0","id":1,"method":"client.capabilities","params":{"server_requests":true}}` `←` `{"id":1,"result":{"server_requests":[...],"declines_not_shown":true,...}}`
5. Start the idle heartbeat (`ping` or `gateway.ping`).

**B. Open a session**

- New chat: `→` `{"id":2,"method":"session.create","params":{"cols":80,"idempotency_key":"<uuid>"}}` `←` `{"id":2,"result":{"session_id":"S","stored_session_id":"K","info":{...}}}`
- Existing chat: `→` `{"id":2,"method":"session.resume","params":{"session_id":"K","cols":80,"inline_images":false}}` `←` `{"id":2,"result":{"session_id":"S","messages":[...],"running":false,"info":{...},"open_requests":[]}}`
- Keep `S` (runtime) for calls and event routing, `K` (stored) for persistence. `←` a `session.info` event arrives when the agent finished building.

**C. Send a prompt and render the stream**

6. `→` `{"id":3,"method":"prompt.submit","params":{"session_id":"S","text":"Run the tests"}}`
7. `←` `{"id":3,"result":{"status":"streaming"}}` and `←` event `message.start {turn_id:T}` (either order) → show the user bubble, start an empty assistant bubble, state = RUNNING.
8. `←` `message.delta {text, turn_id:T, segment, offset}` → append `text` (drop it if `offset` < current segment length).
9. `←` `message.interim {text, already_streamed, segment}` → seal the current bubble with `text`, start a new one.
10. `←` `tool.start {tool_id, name, context}` → add a tool row keyed by `tool_id` showing `name` + `context`.
11. `←` `tool.complete {tool_id, summary, result, duration_s, inline_diff?}` → mark that row done with `summary`.
12. `←` `message.complete {status, text, usage, response_previewed?}` → unless `response_previewed` / `response_reused`, set the current bubble to `text` (keep the streamed text when `text` is empty); on `status:"error"` show `error`; update the context meter from `usage`.
13. `←` `session.info {running:false, model, provider, title, stored_session_id, ...}` → state = IDLE; update `K` if `stored_session_id` changed.

Ignore unknown event types; treat an `error` event as end of turn.

**D. Answer an approval**

14. `←` `{"jsonrpc":"2.0","id":"srq-0a1b2c3d4e5f","method":"approval","params":{"session_id":"S","request_id":"Q","command":"rm -rf build/","description":"recursive delete","choices":["once","session","always","deny"]}}` → show a card with one button per `choices` entry.
15. User taps Allow once: `→` `{"jsonrpc":"2.0","id":"srq-0a1b2c3d4e5f","result":{"choice":"once"}}` (no reply comes back). Alternative with a confirmation: `→` `{"id":4,"method":"approval.respond","params":{"session_id":"S","request_id":"Q","choice":"once"}}` `←` `{"id":4,"result":{"resolved":1}}` then `←` `request.cancel {id:"srq-0a1b2c3d4e5f", reason:"resolved"}`.
16. `←` any `request.cancel {id}` → remove the card with that id, whatever the reason.
17. The tool row then completes (`tool.complete`) and the stream continues.
18. Any other server request (`method` and string `id` present) the app cannot show: `→` `{"jsonrpc":"2.0","id":"<same id>","error":{"code":-32601,"message":"no handler"}}` (`4404` for `terminal.read`, `preview.read`, `preview.act`, `window.read`, `tour`). Clarify: one `clarify.lock` per question.

**E. Stop a turn**

19. `→` `{"id":5,"method":"session.interrupt","params":{"session_id":"S"}}` `←` `{"id":5,"result":{"status":"interrupted"}}` → show "stopping…".
20. `←` `request.cancel` for any open card, then `message.complete {status:"interrupted"}`, then `session.info {running:false}` → state = IDLE.

**F. Switch model (between turns)**

21. `→` `{"id":6,"method":"config.set","params":{"key":"model","session_id":"S","value":"gpt-5 --provider openai --session"}}` `←` `{"id":6,"result":{"key":"model","value":"gpt-5","confirm_required":false,...}}` and `←` `session.info {model, provider}`. If `confirm_required` is true, show `confirm_message` and repeat with `"confirm_expensive_model": true`.

**G. Connection lost**

22. New ticket → new socket → `gateway.ready` → `client.capabilities` → `session.resume {session_id:"K"}` → rebuild from `messages` + `inflight`, re-render `open_requests`, set RUNNING from `running`. On `4001` from any call: `session.resume` with `K`, retry once.

---

## 9. UNVERIFIED items

Everything else in this file was read from the cited source. These points could not be determined from the code that was read:

1. **Pre-accept close codes on Android.** The auth / origin gates close before `accept` (`chat_ws.py:107-113`); whether OkHttp surfaces `4401` / `4403` as a close code or only as a failed handshake was not verifiable from source (section 1.1).
2. **Reference heartbeat constants.** "Clients ping every 15 s" and the "45 s heartbeat deadline" come from server-side comments (`ws.py:28-30`, `:91`); the TypeScript client (`apps/shared`) was not read (1.4).
3. **Session-authority dialect.** Section 1.7 and the native coverage matrix identify the authority contracts. The full event reference below targets the legacy socket.
4. **`GET /api/chat/workspaces` `repos[]` rows.** `root`, `label`, `sessions`, `last_active` are confirmed; later keys were not traced (1.8).
5. **Exact frame sequence of server-started follow-up turns.** The double `message.start` (one bare, one with `turn_id`) is read from `prompt_turn.py:431` + `:1190`; the same pattern at `session_auto_continue.py:128` and `session_notifications.py:415` was inferred from the emit sites, not traced end to end (4.1).
