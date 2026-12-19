# Chat controls

Six chat features Talaria lacked when this was written. Target: a **stock** `hermes dashboard`, legacy `tui_gateway` dialect, server source pinned at `v0.23.5`. Protocol background: [../api/02-chat-streaming.md](../api/02-chat-streaming.md) ("02" below).

Source paths are relative to `refs/hermes-agent`. Everything was read from source; no server was contacted. What could not be settled from source is in [UNVERIFIED](#unverified).

Out of scope: voice; the session-authority dialect; anything not served by a stock dashboard.

## Stored history and connection recovery

Opening a reply holds its first line in place while Markdown loads. If the reply fits and the reader
is still at the bottom, a new prompt arriving from another client resumes automatic scrolling.
Scrolling up into history keeps the reader's position.

The gateway's `sessions.changed` broadcast carries no author or chat ID. An open chat picks up stored changes after a brief settle. During a reply, it holds the notice until the reply has ended and the link is ready. A successful reconnect read covers any notice already held when that read began. Messages from another client that only reach this view through REST are included in these reads. A reconnect reconciles stored history before replaying the live turn. Android's default-network callback interrupts the retry back-off, and the retry notice can be tapped.

Find, Share chat and Branch load the remaining pages in one operation and publish the assembled transcript together. The Chats list refreshes its loaded range and follows up when a change arrives while the range is being read. Hermes 1.0.0 tags each page of `GET /api/sessions` with an `ETag` and answers an unchanged one with a bare `304`: `ChatApi.sessions` sends the tag of the page it last read for the same query (`DashboardApi.getRevalidating`, in memory for the sign-in) and reuses that page, so a refresh with nothing new moves no JSON. 0.23.6 sends no tag and is read in full as before.

## A failed reply

A failed turn (`message.complete` with `status: "error"`, or a session `error` event) shows the failed reply as before and, under it, one line in the app's language saying what to do, chosen from how Hermes classified the failure (`error_surface`, `chat/TurnFailure.kt`): the provider's key (auth), credits or billing, the custom endpoint being unreachable, the connection dropping mid-reply, Hermes itself failing, the host's disk being full, or the model API failing. A chat too long for the model suggests compressing it or a model with a larger context; a rate limit says to wait, or to try again after the local time in `resets_at`. An `error` event with `code: "provider_not_configured"` points to Providers. Without a classification, a `failure_reason` the app knows gives the same line; otherwise nothing is added. The server's `warning` stays a notice in its own words. The raw `failure_reason`, `error_surface`, `recoverable` and `partial` fields are no longer shown, and `billing_url` is not linked. The line comes from the live event only; a chat read again from stored history does not have it.

## Findings that change the plan

| # | Finding | Source |
|---|---|---|
| 1 | **A queued prompt cannot be cancelled on its own.** `prompt.cancel` exists only in the session-authority catalogue. On a stock dashboard the only thing that empties the queue is `session.interrupt`, which also stops the running reply. | `tui_gateway/contracts/canonical.py:68`; `tui_gateway/session_lifecycle.py:849-851` |
| 2 | **Cost never arrives over the socket.** `Usage.cost_usd` / `cost_status` are declared in the contract but `_get_usage` never sets them. 02 §4.3 says they appear "when the agent knows it"; in this dialect they do not. Cost comes from REST only. | `tui_gateway/contracts/common.py:28`; `tui_gateway/server.py:1270-1319` |
| 3 | **Compression keeps the stored id by default.** `compression.in_place` defaults to true: old rows are archived under the same id. 02 §1.6 says compression rotates the id; that is only the `in_place: false` path. | `hermes_cli/config_defaults.py:668-672` |
| 4 | **Reactions are stock.** `message.react` is a legacy-dialect method (02 lists none). The `reaction` event is something else: a cosmetic "the user said thanks" signal. A client cannot send it. | `tui_gateway/methods_session.py:1216`; `tui_gateway/agent_callbacks.py:168` |
| 5 | **Queued text is merged.** Text-only prompts queued one after another share one slot, joined with a blank line, and become one user row. | `tui_gateway/session_auto_continue.py:166-172` |
| 6 | **Steer and queue write user rows while the reply is still running.** `TranscriptViewModel.merged()` cuts the stored transcript "after the last stored user message" when a reply was joined part-way. That rule breaks as soon as these features ship (section 1, edge cases). | `tui_gateway/session_auto_continue.py:292`, `:443`; `agent/prompt_builder.py:586` |

---

## 1. Sending while a reply is running

### What the user sees

While a reply runs, the send button opens three choices instead of sending blindly:

| Choice | Meaning | Offered when |
|---|---|---|
| **Queue** (default tap) | Send after this reply ends. | Always. The only choice with pictures or files attached. |
| **Steer** | Nudge the agent without stopping it. It reads the text after its current tool call. | Text only. |
| **Redirect** | Stop what the model is writing now and follow this instead. Finished work is kept. | Text only. |

**Steer now** moves one waiting text message into the running reply. Local messages use `session.steer` with no fallback submission. If delivery cannot be confirmed, automatic sending pauses. For a server admission, the action requires `steer` in its controls and sends `prompt.steer_queued` with that admission ID. The app leaves the draft and the other messages alone. On reconnect, the opening prompt precedes any stored `display_kind: "steer"` rows. The client restores each steer once between the replayed tools.

A queued message shows as a user bubble at the end with a "Queued" label, until its reply starts. A steered or redirected message shows as a user bubble in place, labelled "Steered" / "Redirected", inside the running reply. Stop (`session.interrupt`) also discards queued messages, whose label then turns to "Dropped". That is the legacy dialect. Where the gateway runs the sessions, a Stop leaves the queue alone: the next queued message starts as after any reply. The app never sends `hold_queue` with its Stop, the same as Talaria web. Another client can still hold the queue at its stop (Hermes 1.0, an older Talaria web among them): while `session.info` or the resume snapshot says `queue_held`, the queued bubbles stay "Queued" and a line above the message box offers **Send now** (`prompt.resume_queue`). An input the snapshot lists as `unknown` (its turn was cut by a killed process) shows a line with **Discard** there instead (`prompt.resolve_unknown` for each). While one is listed the server claims nothing from the queue (`_claim_next` refuses with `unknown_execution` and the drain pauses), so a message sent then is not a reply about to start: the `session.info` that admits it ends the turn, and the reply's `message.start` begins it again after the Discard.

Today the app calls plain `prompt.submit` and the server's `display.busy_input_mode` decides (default `interrupt`, `hermes_cli/config_defaults.py:815`). Making Queue the default tap is a behaviour change: decide it once, before building.

### Protocol

**`prompt.submit` while busy.** Handler `tui_gateway/methods_prompt.py:856` (busy loop `:930`), `_handle_busy_submit` `tui_gateway/session_auto_continue.py:400`, contract `tui_gateway/contracts/prompt_voice.py:26-78`. It never errors for being busy; `status` says what happened:

| Request | Server mode | `status` | What happened |
|---|---|---|---|
| `queued: true` | any | `queued` | Held for the next turn. Never steers, redirects or interrupts. |
| plain text | `interrupt` (default) | `redirected` | Same as `session.redirect`. |
| plain text | `interrupt`, agent cannot redirect now | `queued` | Held for the next turn **and the running reply is hard-interrupted** (`:452-453`). |
| plain text | `steer` | `steered`, else `queued` | Steer never interrupts. |
| plain text | `queue` | `queued` | |
| pictures staged | any | `queued` | Pictures never interrupt (`:418-420`, `:452`). |
| any | compression in flight | `queued` | Steer and interrupt are demoted (`:411-412`). |
| any | the turn ended meanwhile | `streaming` | A normal new turn. |

`user_row_id` is absent on `queued` / `steered` / `redirected` (`prompt_voice.py:71-73`).

**`session.steer` / `session.redirect`.** `tui_gateway/methods_session_interrupt.py:145-188`. Params `{session_id, text}`; `text` only, no attachments.

| Method | Reply `status` | Meaning | Client action |
|---|---|---|---|
| steer | `queued` | Accepted. Delivered as its own user row after the current tool batch (`agent/interrupt_control.py:310`). | Show the "Steered" bubble. |
| steer | `rejected` | Session idle (`:177`) or the agent refused. | Send the text with `prompt.submit` (`queued: true` if still running). |
| redirect | `redirected` | The running model call is cancelled and retried with the text appended as a user message (`agent/interrupt_control.py:323`). During tool execution it degrades to a steer. | Show the "Redirected" bubble. |
| redirect | `queued` | Held for the next turn: the agent is still being built (`:159-162`). | Show as Queued. |
| redirect | `rejected` | No live turn. | `prompt.submit`. |
| either | `queued` | Also returned when compression is in flight (`:168-171`): then it is a next-turn prompt. For steer the reply does not say which case it was. | Treat steer `queued` as steered; the stored transcript settles it. |

Errors: `4002` empty text, `4001` session gone, `4010` agent cannot steer / redirect (fall back to `prompt.submit` with `queued: true`), `5000` it raised.

No new `message.start` follows a steer or redirect: it is the same turn. The server records accepted corrections in `inflight.corrections` / `correction_offsets` (`tui_gateway/session_history.py:424`).

**The queue.** Server-side, in memory, per runtime session (`_enqueue_prompt`, `session_auto_continue.py:148`).

- Text-only prompts merge into one slot (`"{a}\n\n{b}"`); picture-bearing ones stay separate.
- A text equal to the running turn's own prompt is dropped as a duplicate (`:162`).
- The user row is written **when the prompt is accepted** (`_persist_queued_user_row`, `:292`, called `:443`). When its turn starts, that row is deactivated and written again at the end of the transcript (`_replace_queued_user_row_for_turn`, `:350`): **its row id changes**.
- `session.resume` returns `queued: {"user": str}` for the head slot only (`:601`; `tui_gateway/session_registry.py:808-829`).
- The queued turn starts by itself when the current one ends (`_drain_queued_prompt`, `:457`): the client sees a new `message.start`.
- Cancel: none (finding 1). `session.interrupt` clears every queued prompt and bumps the queue generation (`session_lifecycle.py:849-851`).

A queue the user can edit or cancel needs to live in the app: hold the text locally, send it with `prompt.submit {queued: true}` when the turn ends (this is what the `queued` flag was made for: "client queue drain", `prompt_voice.py:35`). It dies with the app process. Recommendation: ship the server-side queue first; add the local queue only if cancel is wanted.

### Edge cases

- **Joined part-way / reconnect.** `merged()` (`TranscriptViewModel.kt`) finds the open turn's prompt as the last stored `UserItem`. A steer row (`display_kind: "steer"`, REST gives the user's words in `display_content`, `hermes_cli/web_routers/sessions.py:776`), a redirect row, or a queued row written at accept time can all sit after the real prompt. The cut then lands too late and the start of the reply shows twice. Fix: take `inflight.user`, `inflight.corrections` and `queued.user` from the resume snapshot; cut at the last stored user item whose text equals `inflight.user`; fall back to today's rule when nothing matches.
- **Stale rows after a queued turn starts.** `reloadNewest` only adds rows to its map. The deactivated accept-time row must go: drop held rows whose id is within the id range of the page just read but which the page does not contain.
- **Overlay vs stored.** Live shows two queued bubbles; after a reload there is one merged row. That is correct; do not try to keep them apart.
- **Lost reply to `prompt.submit`.** Do not resend: with `queued: true` a resend queues it twice (the duplicate guard only covers the running turn's own text).
- **`4000` naming `queued`.** An older server. Do not resend without the flag (the meaning changes); show the error.
- **Race at turn end.** Steer answers `rejected`, or `prompt.submit {queued:true}` answers `streaming`. Both are fine: the text became a normal turn.

### Where it lands

- `ChatConnection`: `send(..., mode: SendMode = Auto)` with `SendMode { Auto, Queue, Steer, Redirect }`; `submit` takes `queued`; new private `correct(method, text)` for steer / redirect returning the status. Reuse `withSession` for the `4001` retry.
- `LiveTranscript`: `addUser(..., tag)`; `UserItem` gets `tag: UserTag` (`None, Queued, Steered, Redirected`). `Queued` items do not set `running`. On `message.start` after a `message.complete`, clear the oldest `Queued` tag. `reset()` takes `queuedText` and `corrections` from the snapshot.
- `Transcript.kt`: `buildTranscript` tags `display_kind == "steer"` rows as `Steered`.
- `TranscriptViewModel`: `send(mode)`; the `merged()` and `reloadNewest` fixes above. `TranscriptScreen.Composer`: the three-way send control while `state.running`.

### Tests

- **JVM (`ChatConnectionTest`, `LiveTranscriptTest`, `ViewModelTest`)**: each row of the two tables above scripted in `FakeGateway.handler`; steer `rejected` falls back to `prompt.submit`; `4010` falls back with `queued: true`; a queued bubble loses its label on the next `message.start`; a resume snapshot with `queued` + `inflight.corrections` produces no duplicate reply with a stored transcript that contains a steer row and an accept-time row; `reloadNewest` drops a row that disappeared.
- **Live (`LiveChatTest`)**: start a slow turn (a `sleep 20` terminal command), then: queue a prompt and see two replies in order; steer and see the stored row with `display_kind: steer`; redirect and read `status`; queue then Stop and assert no second turn starts.
- **Manual**: the three choices with a real model; kill the app with a prompt queued and reopen; airplane mode mid-steer.

---

## 2. Slash commands

### What the user sees

Typing `/` as the first character opens a list above the composer, filtered as the user types: command, one-line description, grouped by category, skills last. Picking one fills the composer; Send runs it. Output appears as a "command output" card in the chat (monospace, marked as not part of the conversation). Commands that turn into a prompt simply start a reply.

**Add an environment variable.** Choose **+ → Add environment variable** in a one-to-one chat or enter `/env WEBCLAW_API_KEY`. Talaria handles `/env` locally, including during a reply. Only type the name here. Enter the value in the masked form or choose one line of text from the private inbox. Opening a one-time message consumes it even if you later cancel the form. Android requires HTTPS and asks before enabling environment editing. Saving reads the configured names with `GET /api/env` for the chat profile and asks before replacing a name. `PUT /api/env` writes the value.

**Hermes key requests.** When the gateway asks for a `secret`, Open shows the requested name and a masked field. Cancel closes the form and leaves the request pending. Skip answers with an empty string. Send replies with `{value}` on the original JSON-RPC request ID. Hermes handles storage. Neither action adds a chat message or calls the Dashboard editor.

### Protocol

**`commands.catalog`** — `tui_gateway/methods_tools.py:433`, builder `tui_gateway/command_discovery.py:206`, contract `tui_gateway/contracts/tools_commands.py:205-249`. Params `{session_id?, profile?}`; works without a session. Result fields that matter:

| Field | Shape | Use |
|---|---|---|
| `categories` | `[{name, pairs: [["/name", description]]}]` | The menu. Names carry the leading `/`. Skills are **not** in here. |
| `pairs` | `[["/name", description]]` | Flat list, skills included. |
| `skills` | `{"/name": {usage, origin}}` | Which `pairs` are skills; sort by `usage`. |
| `commands` | `{"/name": {argument_mode?, desktop?, desktop_subcommands?}}` | `desktop` null = offer it. Any other value (`terminal`, `advanced`, `settings`, `composer-voice`, `hidden`) = leave it out of the menu (`hermes_cli/commands.py:66-73`, `:371`). |
| `canon` | `{"/alias": "/name"}` (lower-case keys) | Resolve what the user typed. |
| `sub` | `{name: [subcommand]}` | Second-level completion. |
| `plugin_commands` | `{name: description}` (no `/`) | Routing. |
| `warning`, `plugin_discovery_error` | str | Show once, small. |

Errors: `5020`, `4064` unknown profile. Refetch on the broadcast `skills.changed` event and after a profile switch.

**Which entry point.** `slash.exec` (`methods_tools.py:1032`) runs registry commands in a per-session worker process. `command.dispatch` (`:988`) resolves quick, plugin, bundle, skill and a few built-in commands (`_SLASH_BUILTINS`, `:981`) into a directive. Rule:

1. Handle locally: `/new`, `/stop` (interrupt), `/model` with no argument (open the picker), `/compress` (section 3), `/queue <text>` and `/steer <text>` (section 1).
2. Name is a key of `skills` → `command.dispatch {name, arg, session_id}`.
3. Otherwise `slash.exec {session_id, command}`.
4. `slash.exec` answers error **`4018`** → call `command.dispatch` once with the same name and argument.
5. `command.dispatch` answers `4018` → show the message. Never loop back.

The "wrong entry point" errors, all code `4018`:

| From | Message | Means |
|---|---|---|
| `slash.exec` | `skill command: use command.dispatch for /<name>` (`:1062`, `:548`) | Use `command.dispatch`. |
| `slash.exec` | `snapshot restore mutates live config/state; use command.dispatch for /snapshot restore` (`:1050`) | Same; dispatch then answers with a refusal text. |
| `command.dispatch` | `not a quick/plugin/bundle/skill command: <name>` (`:1005`) | Not a dispatch command. |
| `command.dispatch` | anything else (a failed quick command's output `:492`, a `/retry` refusal `:743`) | A real failure: show it. |

**Results.** `slash.exec` returns `{output, warning?}`, or a directive when the server rerouted it itself (it does for `retry, queue, q, steer, plan, goal, loop, proactive, moa, undo, learn, init, compress, compact`, `tui_gateway/server.py:1937`, and for bundles). A result with a `type` key is a directive (`tools_commands.py:285-322`):

| `type` | Fields | Render |
|---|---|---|
| `exec`, `plugin` | `output` | Output card. `status: "pending"` may ride along (isolated workers only). |
| *(none)* | `output`, `warning?` | Output card; `warning` under it. `"(no output)"` is literal. |
| `send` | `message`, `notice?`, `display?` | `prompt.submit(message)`. The bubble shows `display` when present, else `message`. |
| `skill` | `message`, `name`, `display?`, `notice?` | `prompt.submit(message)`. The bubble shows `display`, **never** `message` (it is the expanded skill prompt). |
| `prefill` | `message`, `notice?` | Put `message` in the composer (`/undo` does this, `:817`). |
| `alias` | `target` | Run `target` instead. Stop after 3 hops. |

`notice` is a one-line snackbar. Some commands change live state (`/model X`, `/reasoning`, `/title`, `/yolo`); the server follows them with `session.info`, which the app already applies. `/undo` and `/retry` cut the transcript: reload the stored transcript after them.

Other errors: `4004` empty command or usage text, `4001`, `4009` busy (state-changing commands while a turn runs, `methods_tools.py:141`), `5030` worker failed, `4090` another owner holds the chat. `slash.exec` can take 45 s; use a 60 s timeout. Both methods are pooled: replies may arrive out of order.

### Edge cases

- **No session yet.** `slash.exec` needs a runtime id (`4001` otherwise). For a new chat create the session first, as `configSet` does.
- **Output is not stored.** It is never a transcript row. Keep output cards in the ViewModel, not in `LiveTranscript`, so a reload does not wipe them; drop them when the chat is left.
- **`send` / `skill` while a reply runs.** Route through section 1 (Queue).
- **Stored view of a skill turn.** After a reload the user row is whatever the REST projection gives for the expanded prompt (UNVERIFIED 6).
- **First use is slow.** The worker is spawned on the first `slash.exec` of a session (`:1009-1029`).

### Where it lands

- New `chat/Commands.kt`: `CommandCatalog` (parsed, filtered), `CommandResult` sealed type (`Output`, `Send`, `Prefill`, `Alias`), `parseCommandResult(JsonObject)`.
- `ChatConnection`: `catalog()`, `runCommand(line): CommandResult` implementing the five routing steps.
- `TranscriptViewModel`: `commands` state, `commandOutputs`, intercept in `send()` when the draft starts with `/`. New `ui/transcript/SlashMenu.kt`; an output card in `TranscriptScreen`.

### Tests

- **JVM**: catalog parsing (skills grouped, `desktop` filter, alias via `canon`); routing: skill goes straight to dispatch, `4018` from exec retries dispatch once, `4018` from dispatch is shown, alias hop limit; each directive type; `/` on a chat with no session creates it first.
- **Live**: `commands.catalog` contains `/usage`; `slash.exec "usage"` returns `output` containing `Session Token Usage` (`tui_gateway/methods_slash.py:190-216`); `/queue hello` returns a `send` directive; an unknown command's reply shape.
- **Manual**: menu filtering and scrolling with the keyboard open; a skill command end to end; `/undo` prefill.

---

## 3. Usage, context meter, Compress now

### What the user sees

The top bar keeps the Usage icon visible at every width. You can open Usage before the first reply. It shows the available local readings without creating a session. Wider panes also show the percentage of the context window in use when available. A `~` marks an estimate. In a narrow pane or at larger font sizes the model picker moves to More. Voice calls are in More wherever the bot offers them. Under a single-line title on phones the model is followed by any reported thinking level and speed. Usage starts with a shortcut to the model picker showing the model and provider, thinking level and reply speed. Missing settings show as the default. A fallback model is labelled. Context used / max follows, then three groups of figures. Tokens: input (the tokens not read from the cache), with the cache reads, cache writes, cache hit rate and prompt-cache state indented under it; output, with thinking under it; requests to the model; compressions. Speed: average tokens per second and average time per request. Limits: each rate-limit window the provider reported, and a window plan's allowance. Cost follows. Every row has its label on the left and its value on the right, wrapping there when long; numbers are grouped and seconds carry a unit, in the app's language. A figure Hermes did not report is left out, and the sheet never lists the server's own field names. **Compress now** accepts an optional "focus on" field.

The model picker opens at the current model with its provider expanded. Tap another provider to expand it, or search by provider or model. Tap a model's star to include it in **Favorite models** for this profile. Choose **Thinking** above the list to set the effort for this conversation when the model supports reasoning. The default model pickers in Settings and Bot details set the effort inherited by new chats.

**Thinking** lists the levels declared for the current model. The full ladder is available when Hermes sends no levels, as on 0.23.6. **Off** can be chosen only when it is listed and the model allows turning thinking off. Your current level stays selected and visible even if it falls outside the model's choices.

### Protocol

The picker reads `providers[].capabilities[<model>].reasoning_efforts` and `can_disable_reasoning` from `GET /api/model/options`. An absent or empty effort list uses the full ladder. See the [per-model constraints](../api/04-profiles-models-capabilities.md#per-model-constraints).

The `Usage` object: `_get_usage`, `tui_gateway/server.py:1270`; contract `tui_gateway/contracts/common.py:28`. Fields as in 02 §4.3, with two corrections: **no `cost_usd` / `cost_status`** (finding 2), and `cache_read` / `cache_write` are declared but never set.

A gateway that runs the sessions (Hermes 1.0.0, `session_authority`) sends its `session.usage` event as `{usage, ...counters}`: the nested `Usage` object plus deprecated top-level counters (`gateway/session_usage.py`, `usage_frame`). The app reads only these of the top level: `cache_read_tokens`, `cache_write_tokens`, `provider`, `fallback_model` (null: no fallback), `rate_limit` (four windows `{limit, remaining, reset_seconds, captured_at}`; null clears; a window with limit 0 was not reported) and `plan_gauge` / `avg_latency_s` when the nested object lacks them. `message.complete` and `session.info` carry the nested object alone, so these figures are kept from the last `session.usage` until a frame names them again; they are dropped when the counters start again (fewer `calls`) or the model changes. Hermes 1.0.0 answers a model switch with a `session.info` that names the new `model` and `provider` and has no `usage`, then `session.usage {prompt_cache_warm_until: 0}` (`gateway/session_mutations.py`); a `session.info` naming another model than the figures speak of drops the model, provider, rate limits and fallback, and the sheet takes the model and provider from the chat's settings until the next reply reports its own. On 0.23.6 a switch made during a reply is announced with the new top-level `model` and `provider` but a `usage` still about the old model; the old model keeps its own provider until the next reply. A rate limit's or plan's reset is said as a relative time written for the middle of a sentence ("resets in 30 minutes"). `last_turn_tokens`, `context_source` and `active_subagents` are not shown: the first means "this turn so far" during a turn and the last turn when idle, the "about" of the context line already says when the size is an estimate, and `active_subagents` counts sub-agents across the whole gateway, not this chat. Nothing else is shown, including keys a later Hermes adds.

| Source | When | Notes |
|---|---|---|
| event `session.usage` `{usage}` | About once a second during a turn, only when counters changed (`server.py:1855`; started `tui_gateway/prompt_turn.py:826`) | Stops before `message.complete`. |
| `message.complete.usage` | End of every turn (`prompt_turn.py:972`) | Authoritative. |
| `session.info.usage` | Every `session.info`, and `info` of resume / compress replies (`server.py:1491`) | Use it to seed the meter on attach. |
| method `session.usage` | On opening the sheet (`tui_gateway/methods_session.py:1351`) | The Android usage sheet reads token, request and context counters. This call may wait on the server. |
| `GET /api/sessions/{id}` | On opening the sheet and after a turn ends | The stored row: `input_tokens`, `output_tokens`, `cache_read_tokens`, `cache_write_tokens`, `reasoning_tokens`, `api_call_count`, `estimated_cost_usd`, `actual_cost_usd`, `cost_status`, `cost_source` (`persistence/conversation/sessions.py:157`; route `hermes_cli/web_routers/sessions.py:614`). **The only source of cost.** |

Context meter: `context_used`, `context_max`, `context_percent`, `context_source`, `context_estimated` are all absent until an API call has reported usage (`agent/context_breakdown.py:130-140`). Absent means unknown, not zero.

Tokens per second: `usage.avg_tps` is computed by the server: output tokens over latency for the last 10 API calls at most (`server.py:1296-1304`; `agent/turn_usage.py:258`). It is absent when the provider reports no timing. Show it as "average". Do not derive a live rate from `session.usage` ticks: the counters move once per API call, not per token.

**`session.compress`** — `methods_session.py:1992`, body `:1945`, contract `tui_gateway/contracts/sessions.py:599-627`. Params `{session_id, focus_topic?}`. LLM-bound: use a 660 s timeout.

| Reply | Meaning |
|---|---|
| `status: "compressed"` | Done. Check `summary.noop`: true means there was nothing to compress. Show `summary.headline`, `summary.token_line`, `summary.note`. |
| `status: "aborted"` | The summary was refused (`summary.aborted`); nothing changed. |
| `status: "pending"` | Isolated-worker deployments only: started, result comes as events. |
| `{compressed: false, lock_held: true, message}` | Another compression is running. Show `message`. |
| error `4009` | A turn is running, or a compression already is. |
| errors `5005`, `5032`, `4090`, `4001` | Failed; agent not ready; another owner; session gone. |

Events around it, in order: `status.update {kind: "compressing", text}` (only with 4 or more messages, `:1964`), `session.info` with **`running: true`** (the server holds the session busy for the whole compaction, `tui_gateway/session_compression.py:247`), `status.update {kind: "status", text: "ready"}`, `session.info {running: false}`, then any queued prompt starts. A `prompt.submit` sent meanwhile is queued.

**The stored id afterwards.** By default it does not change (finding 3): pre-compaction rows stay under the same id with `compacted = 1`, and the app already reads them (`include_compacted=true`, `ChatApi.kt:88`). With `compression.in_place: false` the id rotates; the reply's `info.stored_session_id` and the `session.info` event carry the new one (`session_compression.py:324`), and the existing tracking (`LiveTranscript.applyInfo` → `ChatConnection.storedId`) picks it up. In both cases **re-read the stored transcript when the reply arrives** and drop the live overlay. Ignore the reply's `messages` (it is the model's view, not the display transcript).

Automatic compression inside a turn needs no call: `status.update` kinds `compacting` then `compacted`. Show them as the status line.

### Edge cases

- **Attach while idle.** The app keeps the last complete context reading in its local cache for the dashboard, profile, and chat. If the resumed session reports no context numbers, the meter uses the cached reading and the sheet marks it as last reported. The next complete reading replaces it.
- **Socket totals vs REST totals.** Socket counters belong to the live agent object; the REST row is the durable record. Show REST numbers as "this chat" and never add the two.
- **`running: true` during compression** arrives with no `message.start`. `LiveTranscript` already shows that as running; add a `compressing` flag so the screen says "Compressing…" and hides Stop.
- **Reconnect during compression.** The reply is lost with the socket. `session.resume` reports `running: true`; wait for `session.info {running: false}`, then reload.
- **`status.update` is ignored today.** `LiveTranscript.apply` has no case for it.

### Where it lands

- `LiveTranscript`: parse `usage` from `session.usage`, `message.complete`, `session.info`; `LiveSnapshot.usage: UsageSnapshot?`; `status.update` → `status` text and `compressing`.
- New `chat/Usage.kt`: `UsageSnapshot`, parser. `Rows.kt`: token and cost fields on `SessionRow` (today it has none).
- `ChatConnection`: `usage()`, `compress(focus): CompressResult`, which reloads through the existing `reload` callback and then calls `live.remove(live.keys())`.
- `TranscriptViewModel` supplies the `usage` state, `openUsage()` (live counters followed by `api.row`) and `compress()`. `TranscriptScreen` opens `ui/transcript/UsageSheet.kt` from the chart in the top bar. Dismissing the sheet cancels the wait for the legacy RPC or the HTTP cost request in progress. The live usage events keep updating the chat.

### Tests

- **JVM**: the meter follows `session.usage`, then `message.complete`; absent `context_*` leaves it hidden; each compress reply and `4009`; `info.stored_session_id` different from the current one makes `reload` run with the new id; `running: true` / `false` with no `message.start` ends in an idle state.
- **Live**: after one turn `message.complete.usage.context_max > 0`; `session.usage` RPC shape; `GET /api/sessions/{id}` cost columns present; compress a chat of 6+ messages and record `status`, whether the stored id changed, and that a REST re-read succeeds; compress during a turn answers `4009`.
- **Manual**: meter moving during a long reply; sheet numbers against `/usage` output; Compress now on a long chat, then scroll back to the archived part.

---

## 4. Branch a chat from a message

### What the user sees

Long-press a reply and choose **Branch from here**. The new chat includes that reply and everything before it. The original chat stays intact.

While Hermes is working, **Branch after reply** is available on earlier saved replies. Talaria remembers the selected row and opens the branch when the chat becomes idle. The current reply finishes in the original chat. Tap **Cancel** above the composer or leave the chat to stop waiting. Android clears the pending request when the chat screen stops.

### Protocol

On a gateway that announces `session_authority`, Talaria resumes the parent on a separate socket and sends `session.mutate` with `operation: "branch"`, the current revision and generation, and `payload.through_message_id` set to the selected row. Both tested gateways refuse this mutation during a running turn with `4001 session_busy`. Talaria waits locally and sends no extra prompt.

Legacy dashboards offer two ways. Neither copies tool rows.

| | A. Seeded create | B. `session.branch` |
|---|---|---|
| Call | `session.create {parent_session_id: <stored id>, messages: [{role, content}], idempotency_key, cols, profile?}` | `session.branch {session_id: <runtime id>, count: N, name?, idempotency_key?}` |
| Source | `methods_session.py:226`, `:274`, `:358`; seed filter `tui_gateway/session_history.py:376`; contract `sessions.py:104-140` | `methods_session.py:2060`; `tui_gateway/methods_session_branch.py:88`; contract `sessions.py:403-423` |
| Who picks the rows | The client sends them. Only `user` / `assistant` / `system` rows with non-blank text are kept. | The server copies its own list of `user` / `assistant` rows with visible text (`methods_session_branch.py:20`), then keeps the first `count`. |
| Keeps | Text only. | Text, reasoning, timestamps (`:60-66`). |
| Risk | The client must hold every message up to the cut. | `count` is an index into a list the client cannot see. |
| Reply | `{session_id, stored_session_id, message_count, messages, info}` | Same plus `title`, `parent`. |

Recommendation: **A**. It is exact. Details:

- The child's row is written at once (unlike a normal create), so REST can read it immediately.
- The `title` param is ignored for a seeded branch: the server names it from the parent's lineage (`tui_gateway/methods_session_seed.py:76-88`). Call `session.title` afterwards for another name.
- Send `content` = `display_content ?: content` of each stored row; skip rows with `display_kind` `hidden` or a notice kind.
- Errors: `4008`, `5008` store unavailable, `4064` unknown profile, `4002` bad override.

`session.branch_stored {parent_session_id}` (`methods_session.py:386`) copies a whole stored chat server-side, with no cut point. Use it for a "Duplicate chat" action if one is wanted; it does not branch from a message.

### Edge cases

- **Older pages not loaded.** The app holds the newest pages only. Load until `hasOlder` is false before building `messages`; show progress; refuse above a sane size.
- **Live items.** The newest reply may exist only in the overlay. Reload the stored transcript first and build from stored rows only.
- **The call attaches this socket to the child.** Do not adopt its runtime id in the parent's `ChatConnection`. Open the child as a normal chat by `stored_session_id`; its own connection resumes it.
- **Retry.** Only an explicit `4001 session_busy` triggers another attempt, up to three retries. A missing response could mean the child already exists.

### Where it lands

- `ChatConnection.branch(messages, throughRow): String` (returns the child's stored id; does not touch `runtimeId`).
- `TranscriptViewModel.branchFrom(itemKey)`: load all pages, map rows up to the item's row id, call, emit a navigation event. `TalariaApp.kt`: navigate to the new chat. `ChatListViewModel` refreshes on `sessions.changed` (already broadcast).

### Tests

- **JVM**: rows up to the chosen one are sent in order, hidden and notice rows skipped, steer rows by their display text; older pages are loaded first; the parent connection's runtime id is unchanged afterwards.
- **Live**: branch a 3-turn chat at turn 2; `GET /api/sessions/{child}/messages` returns 4 rows; the parent is unchanged; the child's row has `parent_session_id`.
- **LiveDeferredBranchTest** requests a branch during the next turn, cancels it and requests it again. It checks the completed parent, the exact child history and attachment to the child.
- **Manual**: branch, send in the child, check the parent; branch from a message far up a long chat.

---

## 5. Delegated agents and the task list

### What the user sees

- **Agents and thinking.** A button below the reply identifies the available details. The thought bubble means reasoning, the group means delegated tasks, and the terminal means shell commands and their results. Tap the symbols to open the reply details. Tap the conversation title to open the bot profile. Replies with several kinds of detail have a tab for each. The panel scrolls independently and a tap on its text or the fixed **Show less** button returns to the same place in the chat. Delegated agents retain their goal, status, model, current tool, tool count, final summary, duration and available controls.
- **Tasks.** A collapsible strip above the composer: "Tasks 2/5" and the list with a state mark per item. It belongs to the chat, not to one reply.

### Protocol

**`subagent.*` events** — `tui_gateway/tool_progress.py:494` (payload `:465-491`), contract `tui_gateway/contracts/events.py:654-692`. Six types: `subagent.spawn_requested`, `.start`, `.progress`, `.thinking`, `.tool`, `.complete`. They ride the **parent's** stream between the parent's `tool.start` and `tool.complete` for `delegate_task`, and are sent whatever the tool-progress mode is (`:527-530`). One payload shape:

| Field | Notes |
|---|---|
| `goal`, `task_count`, `task_index` | Always present. |
| `subagent_id` | Card key. Optional on old emitters: fall back to `delegation_id` + `task_index`, then `goal` + `task_index`. |
| `parent_id`, `depth` | Nesting. Version 1: indent by `depth`. |
| `child_session_id`, `delegation_id`, `model`, `toolsets`, `tool_count` | |
| `tool_name`, `text` | `.tool`: tool and argument preview (also in `tool_preview`). `.thinking`: the child's reasoning, omitted when reasoning display is off. `.progress`: batched tool names. |
| `status` | `queued`, `running`, `completed`, `failed`, `error`, `timeout`, `interrupted` (`contracts/common.py:189`). When absent, infer: `spawn_requested` → queued, `complete` → completed, others → running. |
| `summary`, `duration_seconds` | On `.complete`. |
| `input_tokens`, `output_tokens`, `reasoning_tokens`, `api_calls`, `files_read`, `files_written`, `output_tail: [{tool, preview, is_error}]` | Rollups. |

**`subagent.list {session_id}`** (`tui_gateway/methods_subagents.py:53`) returns the children alive now: `subagents: [{subagent_id, parent_id, depth, goal, delegation_id, model, started_at, status, tool_count, last_tool, accepting_steer, child_session_id}]` and `delegations` (recently failed ones). `4001` unless this socket is attached to the session. Later, optional: `subagent.interrupt`, `subagent.steer`, `subagent.tail` (`:164`, `methods_session.py:2086`, `:188`).

**`todo.updated`** — `tool_progress.py:378`, contract `events.py:492`. Payload `{todos, revision}`: the whole list after a todo tool ran. Each item: `id`, `content`, `status` (`pending`, `in_progress`, `completed`, `cancelled`), optional `parent`. The same snapshot rides the todo tool's `tool.complete` (`:365-369`) and comes back as `todo_state` from `session.resume` (`:157`). Keep the highest `revision`. An empty list at revision 1 or more is a real clear; at revision 0 the server sends nothing (`:126-130`).

### Edge cases

- **Stored truth.** Agent cards are overlay: after a reload only the `delegate_task` tool row and its result remain. Accept that.
- **Joined part-way.** The cards rebuild from the replayed events when the ring still holds them. Children are chatty and the ring keeps 512 events, so often it does not: after attaching to a running turn call `subagent.list` and make cards from it.
- **Do not mark the turn running from `subagent.*`.** Background delegations may report outside a turn (UNVERIFIED 9).
- **A child that never completes.** ~~When the turn ends, mark non-terminal cards "stopped".~~ Wrong on a running server: a delegation runs in the background and its agent reports after the turn has ended (and Stop does not stop it). A card is closed by `subagent.complete` only; on attach, `subagent.list` says which agents are still at work.
- **Todos across attaches.** On attach, replace the list with the snapshot's `todo_state`, or clear it when absent; `revision` is only comparable within one runtime id. Do not clear it in `reset(clearItems)`.

### Where it lands

- `Transcript.kt`: `AgentItem(key = "a<id>", goal, status, model, lastTool, toolCount, summary, durationSeconds, depth, tail)`. `LiveTranscript`: `subagent.*` → insert the item after the open `delegate_task` tool row, or update it; `todo.updated` and todo `tool.complete` → `LiveSnapshot.todos: TodoList?`.
- `ChatConnection.attach`: read `todo_state`; call `subagent.list` when `running`.
- `TranscriptScreen` shows delegated agent details in the transcript panel and a `TaskStrip` above `Composer`. `TranscriptState.todos`.

### Tests

- **JVM**: six events for two children give two cards with the right final status; the fallback keys; a re-sent event (same `seq`) changes nothing; todos keep the highest revision; an empty revision-2 list clears; attach with `todo_state` seeds the strip; an unfinished card stays open when the turn ends and closes with `subagent.complete`.
- **Live**: a prompt that makes the agent call `delegate_task` with two goals: record the event order and which optional fields are present; a prompt that makes it use the todo tool: `todo.updated` arrives and `session.resume` returns `todo_state`.
- **Manual**: three parallel children on a small screen; the strip with ten tasks; leave and reopen the chat mid-delegation.

---

## 6. Message actions: copy, quote, react and pin

### What the user sees

Long-press a message → a sheet: **Copy**, **Quote**, **React** (assistant messages), **Branch from here** (section 4). Bubbles use `SelectionContainer` today, which also claims the long-press: move text selection to a "Select text" entry in the sheet, or attach the menu to a small button under the message. Decide before building.

- **Copy**: the message's text (assistant: its Markdown source; tool row: the result) to the clipboard. Client only.
- **Quote**: the text, each line prefixed with `> `, then a blank line, appended to the draft. Client only.
- **React**: a row of emoji. One reaction per message; picking the same one again removes it. Reactions show as chips under the message.

Long-press an assistant reply to pin the full reply or select an excerpt from its source text. Open **Pinned replies** from Chats for the dashboard overview, or from a transcript to switch between **This chat** and **All chats**. Read, copy, remove or open a pin's conversation. **Jump to reply** loads older pages and targets the durable row, including older commentary. A live pin adopts a durable key when the turn reports its committed rows. The final reply uses its row ID. An interim segment needs a unique full-text match in that turn, even when only an excerpt was pinned. **Find original reply** shows matching stored replies in the same chat when the pin has no row ID. The prompt and time help distinguish identical text. A pin is linked only after the reader chooses a row. Pins keep local snapshots scoped to the dashboard, account, Hermes profile and stored chat.

**Edit and resend** takes an eligible stored user message and later turns out of the active transcript after confirmation. The original text returns ahead of any draft already in the composer. **Retry reply** checks that the selected stored reply still belongs to the last eligible user turn before rewinding and sending the original text. Confirmation explains that tools may run again. Before rewinding, the app reads one prompt through the Dashboard’s messages-around route to retrieve its original inline JPEG or PNG bytes. This also covers photos with no file path. The app uses available server paths for files and photos with no stored inline copy. A missing file leaves the stored turns and the draft as they were. If Retry cannot send after the rewind, the restored input returns to the draft. The authority route checks revision and execution generation. A standalone Dashboard needs a fresh snapshot and uses its existing `/undo` command.

The Chats menu opens **Combined inbox** when several dashboards are saved. Choose dashboards, search titles and messages, or load older pages. The combined search shows its results in batches. If a profile reaches the 100-result cap, the app runs one request per supported personal chat source and merges the results, keeping the first matches if a source fails. An individual source can still reach its own cap. Each profile has its own page offset. A row opens with its source account and profile while the selected dashboard stays in place. The row menu also opens Files and Providers on that source.

The chat menu opens **Chat timeline** to browse human prompts. It follows Hermes’s cursor and uses durable message IDs to jump through older transcript pages. Dashboards without the timeline route show the prompts already loaded.

**Find quoted reply** appears in a private-chat user message that contains a Markdown quote. It looks at earlier stored replies in that chat and shows their preceding prompt and timestamp. Identical matches are shown separately for the reader to choose.

Search results from Chats and Combined chats open the transcript's Find bar with the query or the text Hermes marked in the matching snippet. With multiple visible matches the arrows cycle through them. When the Dashboard reaches its search limit, **Search older history** checks chat titles and visible messages in batches. The scan keeps the indexed results and uses the Dashboard account and profile that own each conversation. Chats also separates confirmed pending approvals from other waits using the Gateway's read-only approval list. Edit and resend and Retry reply show the recovered photos and allow opening the recovered files before confirming a rewind. The operation reuses the reviewed bytes, even when the file at the original path changes during review.

A speaker action on a completed reply opens the playback controls above the composer. **Read new replies aloud** in Settings → General is off by default. When enabled, the currently focused chat can read completed replies, with controls for pause, resume, stop and speed. Only new replies are queued in rooms. When dictation or a live conversation starts it stops playback.

### Protocol

**`message.react`** — `methods_session.py:1216`, contract `tui_gateway/contracts/billing_delegation_pets.py:483-505`.

- Params: `session_id` (runtime id); `row_id: int` (the stored row id) **or** `newest_role: "user" | "assistant"` for a message with no row id yet; `emoji: str | null` (null clears; the same emoji again retracts); `author?: "user"` (default).
- Result: `{row_id, reactions: [{emoji, author, at, seen?}]}`: the row's full list after the write.
- Errors: `4023` neither target given, `4024` empty emoji, `4025` bad author, `4040` no such message in this session, `5007` store, `4001` session gone.
- Storage: `display_metadata.reactions` of the message row (`persistence/sqlite/conversation/_store/messages.py:450-474`; key `persistence/sqlite/conversation/_store/core.py:170`). So the REST message rows carry them and a reload shows them.

**What the agent learns.** By default, nothing. The next turn gets a note ("The user reacted 👍 to your message: …") only when `display.message_reactions` is true in the server config (`tui_gateway/methods_prompt.py:201-232`, used at `prompt_turn.py:750`); the key has no entry in `config_defaults.py`, so it is off unless someone set it. The stock gate above is all there is.

**Agent reactions.** Event `message.reaction` `{row_id, reactions, role}` (`tools/react_to_message_tool.py:60`; contract `events.py:759-767`). The tool lives in the `desktop_ui` toolset, which only sessions with `source: "desktop"` get, and it also needs `display.message_reactions`. Talaria creates sessions without `source`, so its own chats will not get live agent reactions. Rows written by the desktop app can still hold `author: "agent"` reactions: show them, read-only.

**The `reaction` event.** Payload `{kind}`; the only kind is `"vibe"` (`events.py:369-375`). Emitted at the start of a turn when the user's typed text matches a thanks-or-affection pattern (`thanks`, `ty`, `good bot`, `<3`, a heart emoji…): `agent/reactions.py:17-41`, `agent/turn_context.py:830-846`, wired at `tui_gateway/agent_callbacks.py:168`. It names no message, stores nothing, and has no client-to-server counterpart. Ignore it, or play a small animation.

### Edge cases

- **Which row.** Stored items have a row id in their key (`m<rowId>`). A live item has none: use `newest_role: "assistant"` only when it is the last assistant message and no reply is running, then keep the returned `row_id`. Otherwise do not offer React on live items.
- **Optimistic paint.** Show the pick at once; replace with the server's list on reply; put the old list back on error.
- **Reload.** Live reaction state is dropped with the overlay; the stored rows then carry the same list.
- **Compression.** Reactions on archived rows still resolve (the lookup covers the whole lineage, `_store/messages.py:477-483`); rows removed by `/undo` answer `4040`.

### Where it lands

- `Rows.kt`: `display_metadata: JsonObject?` on `MessageRow`. `Transcript.kt`: `Reaction(emoji, author)`; `reactions` on `UserItem` and `AssistantItem`; `buildTranscript` fills them.
- `ChatConnection.react(rowId: Long?, newestRole: String?, emoji: String?): List<Reaction>`. `LiveTranscript`: `message.reaction` → set reactions on a live item by role when no stored row matches; expose the event to the ViewModel for stored rows.
- `TranscriptViewModel`: `react(itemKey, emoji)` with an overlay map `rowId → reactions` cleared on reload; `quote(itemKey)`; copy stays in the UI layer. New `ui/transcript/MessageActions.kt`.

### Tests

- **JVM**: `buildTranscript` reads `display_metadata.reactions`; react sends `row_id` for a stored item and `newest_role` for the newest live reply; same emoji twice ends with no reaction; an error restores the old list; quote output for multi-line text; a `reaction` event changes nothing.
- **Live**: react to a stored assistant row, read the row back over REST with the reaction in `display_metadata`; retract; a wrong `row_id` answers `4040`; send "thanks" and observe the `reaction` event with `kind: "vibe"`.
- **Manual**: long-press on short and very long messages; copy then paste elsewhere; quote into a draft that already has text; react, leave the chat, reopen.

---

## Build order

| # | Item | Size | Depends on |
|---|---|---|---|
| 1 | Shared plumbing: one `withLiveSession` helper in `ChatConnection` (create or resume, `4001` retry); `status.update` handling; `display_metadata` and usage columns in `Rows.kt` | S | |
| 2 | Message menu: copy, quote | S | |
| 3 | Context meter and Usage sheet (events, RPC, REST cost) | M | 1 |
| 4 | Compress now | S | 1, 3 |
| 5 | Queue / steer / redirect, with the `merged()` and `reloadNewest` fixes | L | 1 |
| 6 | Slash menu and command routing | L | 1, 5 (for `send` while busy) |
| 7 | Task strip (`todo.updated`, `todo_state`) | S | 1 |
| 8 | Agent cards (`subagent.*`, `subagent.list`) | M | 1 |
| 9 | Reactions | M | 1, 2 |
| 10 | Branch from a message | M | 2 |
| 11 | Local, cancellable queue (only if wanted) | M | 5 |

Items 2, 3 and 7 are independent and safe to start with. Item 5 is the one that touches the stored-truth / live-overlay rule; give it the most review.

## UNVERIFIED

Item 11 of the build order, the queue in the app, is built as the default for "send after this reply":
kept in the view model, sent one at a time when nothing runs (a Stop included), handed to the
server's queue when the chat is left while a reply runs, lost with the app's process.

Items 1 to 3, 9, 10 and 14 have since been settled on the test container: see "Not yet exercised on a
running server" in [../api/README.md](../api/README.md). Item 9's answer changes section 5: delegated
agents report **after** their turn's `message.complete`, so a card is closed by `subagent.complete` only,
never by the end of the reply.

Each line: the claim, then what would confirm it on a running server.

1. **Where the accept-time row of a queued prompt sits in a REST read made mid-turn, and that its row id changes when the turn starts.** Queue a prompt during a slow turn; `GET /api/sessions/{id}/messages` before and after the queued turn starts; compare ids and order.
2. **What happens to that row after `session.interrupt` drops the queue** (it may stay as a user message with no reply). Queue, Stop, then read the messages.
3. **How a redirect's correction is stored** (its `display_kind`, and whether REST shows the plain text or the "[Context from the interrupted assistant response]" scaffold). Redirect mid-reply, read the rows.
4. **Whether `message.delta` after a redirect keeps the same `turn_id` and which `segment` it uses.** Capture the frames around a redirect.
5. **That `session.steer` `queued` cannot be told apart from the compression-time fallback in practice, and how often a steer lands as a next-turn prompt.** Steer during a manual compress; compare the reply and the stored rows.
6. **How REST shows the user row of a `skill` or bundle turn** (the `display` text or the expanded prompt). Run a skill command; read the row's `content` and `display_content`.
7. **Whether a cold-resumed, idle session reports `context_*` and non-zero token counters before its next API call.** Restart the server, resume an old chat, read `info.usage` and call `session.usage`.
8. **Which commands `commands.catalog` marks with a non-null `desktop` on a stock install, and whether hiding all of them suits a phone.** Dump the catalogue; review the hidden list.
9. **Whether `subagent.*` events arrive outside a running turn (background delegations), and whether they still arrive after the parent's `message.complete`.** Run an async delegation; log event order against `message.complete`.
10. **Which optional `subagent.*` fields a v0.23.5 server really sends** (`subagent_id` is assumed present). Capture one delegation.
11. **Option B's `count`**: that the server's list of visible rows matches what REST shows. Call `session.branch` with a small `count` on a chat with tool calls and compare. Only matters if option A is dropped.
12. **Seeded create with a few hundred messages**: frame size and time. Branch near the end of a long chat.
13. **Whether a stock install ever has `display.message_reactions` on** (it decides if the agent hears about a reaction). `config.get` the key; react; send a turn; look for the note in the model's behaviour or the exported transcript.
14. **`message.react` during a running turn with `newest_role`**: which row it picks. React while a reply streams; compare `row_id` with the rows written.
15. **`status: "pending"` from `session.compress` on a stock dashboard** (assumed never, since it needs isolated workers). Check `dashboard` isolation settings in the default config and the reply of a real compress.
16. **With `compression.in_place: false`, whether REST for the new id still returns the pre-compression rows, and whether the cost columns cover the whole lineage or only the newest segment.** Set the key, compress, read both ids.
17. **The exact order of `session.info {running: true}` and the `compressing` status during a manual compress, as seen on the wire.** Capture frames.
18. **Whether the dev container matches these findings at all**: `docs/dev-environment.md` starts it with `gateway run`, and a gateway-hosted listener can announce `session_authority: true`, in which case none of this applies. Read `gateway.ready` from it.

## The Voice screen

**What the user does.** Presses the face and speaks. When they have finished, what was heard is sent to the chosen bot's own chat as an ordinary message; the reply is read out; the app listens again. It goes on until nobody speaks for eight seconds. A press of the face means, by what is going on: start; "that was all, send it" (with nothing said, this ends the conversation); stop the bot's work; stop reading and listen.

Choose **Talk out loud** in a Bot Chat’s More menu to open this screen and talk to that bot in either interface. It shows the face, a close button at the top left, and a speaker switch and a gear at the top right, and nothing else. What was said and answered is not shown here: it is in the bot's chat, which closing the screen goes back to, and where one types instead of speaking. The gear opens the options: which bot to talk to, how, when what was said is sent, and whose face it is.

Before anything is said, the screen asks the dashboard what is already known to be wrong with the bot's speech (`speechReport` in `voice/SpeechSetup.kt`): `stt` switched off in `GET /api/tools/toolsets`, or the provider in use of `stt` or `tts` (`GET /api/tools/toolsets/{name}/config`) reporting `needs_keys`, `needs_auth` or `needs_setup`, and, for a user who reads Chinese, Japanese or Korean, an Edge voice (`tts.edge.voice` from `GET /api/config`) made for another language, which Edge answers with no audio. The dashboard lists OpenAI speech as `needs_keys` when only `OPENAI_API_KEY` is set although it runs on that key, so for a provider that asks for `VOICE_TOOLS_OPENAI_KEY` alone the live-call status, which resolves either name, has the last word. The options say while it is checking, and name the services in use when nothing is wrong. While taking turns is chosen, a card then says which half is not ready and why, how to fix it, and opens the profile's Tools tab; it asks again whenever the screen comes back into view, after a failed turn, or on request. It only reads, so a key that is set but refused shows up only when used, and the face stays pressable. With a live call chosen the card is about the call instead, offers the other way, and the face waits until a call is possible.

Three things appear only when they happen: a request from the agent that must be answered by hand (the face shrinks to make room for its card), the text of a reply that could not be read out, and one line under the face for what stands in the way (no microphone permission, no connection, an error).

**How it is built.**

- The button is a face (`VoiceFace`): it nods while idle, looks at the user and is ringed by bars that follow the microphone's level while listening, looks up with thoughts rising while the words are made out and the bot works, and moves its mouth while the reply is read. No words on the screen say which of these is going on; the face's content description does, as a live region.
- "Character" in the options chooses whose face it is (`VoiceCharacter`, kept as `Preferences.voiceCharacter`): the drawn one, a round head in the app icon's colours, or one of six pictured ones. A pictured character is six pictures in `res/drawable-nodpi/` named `voice_<key>_calm`, `_blink`, `_listening`, `_thinking`, `_speaking` and `_talking`, 512 px square, all with the head at one size and place; `VoiceFace` swaps them by what is going on and tilts the picture to nod. The pictures were made with an image generator as one sheet of six per character, lifted off their background and cut to size. To add a character, add its six pictures and one entry to `VoiceCharacter`, and its name to both string files.
- The **Talk out loud** menu item uses `ChatChrome.onCall` (`ui/components/ChatChrome.kt`), set in `ui/navigation/TranscriptDestination.kt`, `ui/navigation/BotDestinations.kt` and the minimal home. It sets `Preferences.voiceBot` to the chat's bot and opens `VoiceRoute`. The old Voice tab and the "Voice only" and "Voice as home screen" switches are gone; someone who had either switch on gets the minimal interface (see the [fork UI guide](../fork-ui.md#minimal-mode)).
- `VoiceLoop` is the conversation as a state machine with no Android in it: it is given `hear`, `ask`, `say` and `stopWork`, and is tested with fakes.
- `SpeechGate` decides when speech starts and ends, on the phone, from 32 ms frames. Silero VAD says whether each frame is speech (0.5 to start, 0.35 to go on, 200 ms of it to count as begun). Once a turn has at least 1.5 s of speech, Smart Turn v3.2 hears its last eight seconds at 0.8 s and again at 1.6 s into each pause and says whether the sentence sounds finished; only when it is at least 0.8 sure is the turn sent at once, so a hesitation mid-thought waits. Otherwise it is sent once the quiet has lasted as long as the user chose. A recording ends after two minutes whatever is said. `whileSpoken` passes only the spoken part of a recording on, so a silent recording is never sent to be transcribed.
- "When to send" in the options holds the two settings, kept for every bot (`Preferences.voiceSmartTurn`, on by default, and `Preferences.voicePause`: 1, 1.5, 2, 3 (the default), 5 or 8 s, or only on a press of the face, which also turns Smart Turn off). They are shown only while taking turns is chosen.
- The models run with LiteRT (`org.tensorflow.lite.Interpreter`, the `litert` artifact without Google Play's `ai-delivery`), in `voice/VoiceModels.kt`, loaded once when the Voice screen first shows and kept. `assets/voice/` holds `silero_vad.tflite` (MIT) and `smart_turn.tflite` (BSD 2-clause) with their licences, which `app/licenses/bundled-components.json` names so that they appear on the [open-source licences page](open-source-licences.md). `scripts/voice-models.py` makes both from the published ONNX files: Silero's 16 kHz branch in float32, which matches the original to 1e-5; Smart Turn from its fp32 release with int8 weights (8.9 MB), within 0.1 of the original's chance. It checks each against its source before writing it. Smart Turn's input is Whisper's log-mel features, made in Kotlin by `TurnFeatures` (within 1e-5 of transformers' `WhisperFeatureExtractor`, which `TurnFeaturesTest` checks when `TALARIA_VOICE_SAMPLES` names a folder the script was given). Where a model cannot be loaded, the gate falls back to loudness against the room's level (`LoudnessDetector`) and to the chosen pause. ONNX Runtime was tried first and left: its library alone is 36 MB for arm64.
- Listening and reading out are the dashboard's `/api/audio/transcribe` and `/api/audio/speak` (and their `-stream` forms), through `Speech`. Which provider does either is the host's configuration; the app holds no key.
- The message goes through the chat's own `TranscriptViewModel` (`spokenTurn`), so REST history, reconnecting and the reply watcher behave as in the chat. `prompt.submit` carries `surface: "voice-live"`, `voice_context` (the last three exchanges) and `interrupted` when the user cut the bot short: the agent then answers in short spoken sentences.
- Approvals, questions and secrets the agent asks for are shown as the chat's own cards and answered by hand.
- "Way of talking" in the options chooses, bot by bot (`Preferences.voiceLive`), between taking turns (the default, all of the above) and a live call. Where the dashboard reports that a live call is possible (`/api/audio/voice-live/status`), it can be chosen, and a press of the face then starts the call; otherwise the choice is greyed out and says what it lacks. There the call's delegations are sent without a tap (`VoicePeer(autoSend = true)`); in a chat they still wait to be looked at.

**Where the sound comes out.** Both ways of talking use call audio. A switch beside the gear turns the speaker on or off; off, a connected headset is used, else the earpiece. Until it is touched it is on without a headset and off with one. What it was left at is kept, separately for with and without a headset (`CallOutputMemory`, `pickCallOutput`), for every bot. A live call also shows a button to mute the microphone. A chat's own live call is not changed: its output is left to the system and chosen from a menu.

**Limits.** The app listens only while the tab is on screen. Reading out is stopped with the button, not by speaking over it: the microphone is closed while the reply plays. The live call was not exercised against a real provider.

## Dashboard console, chat panes and video

Manage Hermes → Gateway opens the native Hermes Console and the embedded Hermes
TUI with the selected profile. A chat's More menu opens a fresh TUI for that
profile. The chat can share the terminal buffer with its agent while that
terminal is open and focused. The separate authenticated Webapp host shell is
available from the Gateway screen.

An open, focused HTML preview can return a bounded text range, list controls,
locate them by reference or CSS selector, scroll, and show annotations. The
agent can navigate the file preview's own fragment history or reload its
original content. Clicks, text entry and supported keys display a native
confirmation with the target and any input. The app checks the target again
before acting. Credential fields, system shortcuts and external navigation
remain outside the tool. A form action can trigger the page's submit event
within the sandbox. Sending text to the conversation still has its own
native confirmation.

A pane-reveal event in the active chat offers the matching Android surface for
artifacts, terminal or the chats list.

Drag a file from another app onto the chat composer to add it to the draft.
The app holds the URI permission during preparation, and Send waits for
preparation to finish. Choose Camera in the attachment menu to take a photo or
record a video in the app. Review or retake the capture before adding it to the draft. When Hermes Webapp supports multipart staging, recording
compression and file preparation use the 16 MiB Webapp limit. Files larger
than the 10 MiB inline budget are staged through `POST /api/chat/file-upload`
and attached using the returned path and receipt. A standalone Dashboard
uses the 10 MiB inline budget. Camera files are cleaned up after preparation.
