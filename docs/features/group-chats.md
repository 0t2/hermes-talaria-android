# Group chats

How Talaria implements Hermes group chats ("rooms") on top of the API in
[../api/06-bots-groups.md](../api/06-bots-groups.md). That file is called **06** below; `06 §7` means its
section 7. The API is not repeated here. Server source is `refs/hermes-agent` at `v0.23.5`.

The original design below dates to 2026-11-30. The final sections record the implementation and server checks.
The [room management review](../api/mobile-parity.md#room-management-recheck) records the subsequent RoomLink and replica takeover tests.

A room that can send and upload attachments accepts files dropped onto its composer. Dropping files and using the document picker share the same preparation, per-file and per-message limits, and upload path. Send becomes available after preparation finishes. A dropped file is sent only when the user presses Send.

## 1. Summary

A room is a conversation between the user and two to six bots. The gateway owns the room's log and runs the
bots' turns, with or without a client attached. The app is a viewer with a few controls: it reads the room's
state and log, appends user messages, and answers what the gateway asks.

Five facts shape the design. All come from checking 06 against the app and a real server.

| # | Fact | Consequence |
|---|---|---|
| 1 | Every refusal of a `groups.*` call is error `4001` with the reason in `data.reason` (06 §8, §12). `ChatConnection` reads `4001` as "the server forgot this chat, resume and retry". | Rooms get their own class, `GroupConnection`. It never resumes and never repeats a refused call. It reads `data.reason` and `data.admitted`, not the code. |
| 2 | `groups.changed` is pushed, but a dashboard that forwards to the gateway cannot see approvals or tool activity. | The push is a hint to read now. The truth comes from polling `groups.state`. |
| 3 | An unknown room answers `permission_denied`. A disbanded room can only be read with `include_disbanded`. | Every read sends `include_disbanded: true`. `permission_denied` on a read means "this room is gone for you". |
| 4 | Rooms are not sessions. Nothing about them is in the REST chat list. | Today's background check cannot notify about rooms. See [section 13](#13-notifications). |
| 5 | A pending `retry` or `discard` action blocks a room. | The first version shows such a row and says where to handle it, even though it cannot act on it. |

There is no streaming in a room. A member's reply arrives whole, as one `message.member` event, when its turn
ends. Until then the app only knows that the member is working, and sometimes in which tool.

### First version and later

| First version | Later, in this order |
|---|---|
| Room list on the Bots screen, cached | Retry and Discard on a blocked turn |
| Room conversation: bubbles per member, notices, status pills | Continue at the discussion limit |
| Send text, with the send journal | Watching a running round after leaving the screen, with a notification |
| `@handle` chips in the composer, Reply (same thread) | Rename |
| Stop | File download, then upload |
| Approval cards (allow once, deny) | Editing purpose, notes, routing |
| Blocked-turn rows, read only | Thread view |
| Details sheet, read only, with Disband | Rooms in the periodic background check |
| New room with local bots | |

For a member on another Gateway, use Manage Hermes → Rooms to create the room with a peer target, issue a grant on the lender and register it on the home. Open the room from Bots and address the member by handle. The same management menu offers replica status, promotion and demotion on Gateways that advertise those operations. The server handles replication and bot relay delivery.

## 2. Screens

### 2.1 Room list, on the Bots screen

The Bots screen gets a second section, "Group chats", above the bots. It uses the socket `BotsViewModel`
already keeps open while the screen is visible. Nothing new stays connected.

- On every socket open: `profiles.list` as today, then `groups.capabilities`, then `groups.list` in pages of
  100 until `next_offset` is null. Disbanded rooms are not asked for.
- Read the list again on `groups.changed` (any room ids), settled for one second the way `sessions.changed`
  is today, on the 30 s timer, and after a create or disband made here.
- A failure of a `groups.*` call must not fail the roster. `BotsViewModel.follow` ends the socket on any
  `RpcException` today. The group calls are caught on their own and only change the section's state.

| `groups.capabilities` says | The section shows |
|---|---|
| `-32601` | Nothing. The server has no group chats. |
| `driver: true` | The rooms, and "New group chat" when `groups.create` is in `methods` and at least two profiles are seatable |
| `driver: false` | The rooms, with one line: "The group chat worker is not running on this Hermes." No "New group chat". |
| any other error | The cached rooms and the existing "could not refresh" line |

A row shows the room's name, its members' names on the second line, the time of `updated_at`, and up to three
member discs as the leading picture. There is no preview text: `groups.list` does not carry one. When this
device has the room's log cached, the last message's first line replaces the member names.

Tapping a row opens the conversation. Nothing is resolved first, unlike a bot's chat: the `room_id` is the
identity.

### 2.2 The conversation

Top to bottom:

1. **Top bar**: room name, back, a details icon.
2. **Status strip**: one pill per member, and Stop at the end while there is work.
3. **Messages**: the log window, oldest first, newest at the bottom.
4. **Attention area** above the composer: approval cards, blocked-turn rows, the unconfirmed message.
5. **Composer**.

**Bubbles.** The user's messages sit on the right in the chat screen's own style, labelled "You". A member's
messages sit on the left. Each member has one colour for the whole room: the colour another client gave the
bot when it is a readable `#rrggbb`, else a hue from its profile name (`botColor` in `BotsScreen.kt`, moved to
a shared file). The bubble is a light tint of that colour. The first bubble of a run by the same member
carries the member's disc and name; colour is never the only cue.

Who spoke is decided by `actor.id` matched to `members[].member_id`, never by a display name. The label is
the member's `display_name`, else the roster title of its profile, else its handle, else what the event says.

**Status pills.** From `driver_status.member_activity` and `pending_actions` (06 §4, `groups.state`).

| Pill | When |
|---|---|
| plain name | no row for the member |
| "waiting" | `status: queued` |
| "writing…" or the tool's name | `status: running`; the tool when `tool` is present |
| "stopping" | `status: stopping` |
| "needs approval" | an approval action names the member |
| "stuck" | a retry or discard action names the member |

A row "alice is writing…" also shows at the end of the messages while a member runs, like the chat screen's
working row. It is the only sign of progress, so it matters.

**Composer.** Text only. A row of chips above the field, one per member handle plus `@all`; a tap inserts
the handle. The hint says "Everyone answers unless you name someone", which is the server's rule
(`resolve_mentions`, `gateway/hosted_room_discussion.py:347`). Long-press on a message offers Copy and Reply.
Reply puts a "Replying to alice" chip on the composer; see [section 9](#9-threads).

Send is enabled only when all of these hold: this socket's `groups.capabilities` has answered, `driver` is
true, `groups.send` is in `methods`, the room is not disbanded, and the room has no unresolved send intent.

**Approval cards.** One per `pending_actions` row of kind `approval`, in the attention area. The existing
`ApprovalCard` is reused with a title that names the member ("alice wants to run a command"), the command in
monospace and the description below. Only the choices in `approval.choices` are offered, which today are
Allow once and Deny. If the row has neither a command nor a description, only Deny is offered: the user must
see what is allowed (Desktop's rule, `apps/desktop/docs/canonical-groups.md`). No countdown: the row has a
`timeout_s` but no start time.

**Stop.** Shown when `groups.stop` is in `methods` and the room works, a send is unconfirmed, or a Stop is
settling. It is separate from Send, because the user may send while members work.

**A disbanded room** shows its history, a last notice, and no composer.

### 2.3 Details

A bottom sheet, like `ModelSheet`.

- Name, created date, the room id in small type (copyable, for support).
- Members: disc, name, `@handle`, current status. A member whose `target.kind` is `peer` says "on another
  Hermes".
- Purpose, notes, routing and lead from `context`, read only. "Up to N rounds per message" from `max_rounds`.
- **Members**, when `groups.members.update` is in `methods` and the driver runs (Hermes 1.0.0). A dialog lists
  the members with a check box each and the seatable bots that are not in the room; Save sends the whole
  roster with the room's `revision` (06 §4). It keeps two to six. A member from another Hermes cannot be
  removed, and neither can the lead while routing is `lead`; both say why. A bot whose name the room cannot
  tell apart from a member's, or that reads as everyone, is not offered. A bot that comes back gets its old
  id and handle, as the server requires. Saving again after a failure reuses the edit's `event_id`; a new
  edit gets a new one. When the room changed meanwhile, the dialog says so and shows the members as read
  again.
- **Disband**, when `groups.disband` is in `methods`. It asks first: the room ends for every client and
  cannot be undone. The dialog stays open with the reason when the gateway refuses. Only a tombstone with this
  `room_id` and a numeric `disbanded_at` counts as done (06 §4).

### 2.4 New room

A full screen reached from the Bots screen.

- Name field, at most 200 characters. Prefilled with the picked bots' names.
- Member picker: the roster's bots that are in `seatable_profiles`, with checkboxes. Two to six. Bots hidden
  on the roster are listed too; a hidden bot can still sit in a room. A seatable profile the roster does not
  list appears under its plain name.
- A bot cannot be picked when its profile name is `all` or `everyone`, or equals another picked name without
  regard to case. The row says why.

The request is 06 §4 `groups.create` with local members only: `member_id`, `profile` and `handle` are all the
profile name, `display_name` is the bot's title when it differs, `target` is `{kind: "local", profile}`. No
`profile` parameter.

The `room_id` is minted when the screen opens and kept in the saved state. Retrying after a timeout sends the
same id and the same members, which returns the same room. Changing the selection after an unanswered Create
mints a new id; the earlier room, if it was made, shows up in the list. On success the screen is replaced by
the new room's conversation.

## 3. State model

New package `groups/`. Wire shapes are parsed defensively: an unknown event kind, actor kind or action kind is
kept as its raw string and never breaks a read.

```kotlin
data class GroupCapabilities(val driver: Boolean, val methods: Set<String>, val seatable: List<String>, val maxLogLimit: Int)
data class Room(val id: String, val name: String, val members: List<Member>, val epoch: Int, val latestSeq: Long,
                val updatedAt: Double, val disbandedAt: Double?)       // disbanded_at is absent on a live room
data class Member(val id: String, val profile: String, val handle: String, val displayName: String, val peer: Boolean)
data class RoomEvent(val seq: Long, val eventId: String, val kind: String, val actor: Actor, val payload: JsonObject, val createdAt: Double)
data class DriverStatus(val working: Boolean, val blocked: Boolean, val counts: Map<String, Int>,
                        val activity: List<MemberActivity>, val actions: List<PendingAction>, val lastError: String?, val maxRounds: Int)
sealed interface PendingAction { Approval(memberId, taskId, generation, requestId, command, description, choices); Blocked(kind, memberId, taskId, generation) }

/** A refused groups.* call. Never built from the code alone. */
class GroupRefusal(val reason: String, val admittedNothing: Boolean, val field: String?, val detail: String?, cause: RpcException)

data class GroupState(
    val link: GroupLink,              // Connecting, Ready, Offline(error, final), TooOld, Gone(reason)
    val capabilities: GroupCapabilities?,   // null until THIS socket opening has answered
    val room: Room?, val context: RoomContext?,
    val driver: DriverStatus?,        // null: no running driver, or the room is disbanded
    val items: List<RoomItem>,        // the log window, already turned into rows (section 8)
    val hasEarlier: Boolean,
    val pendingSend: PendingSend?,    // from the journal (section 5)
    val stop: StopState,              // None, Requesting, Requested
    val stale: Throwable?,            // the last read failed; what is shown is the last good read
)
```

`GroupRefusal` is built by one function, used by every group call:

- `reason` = `data.reason` when it is a string; else `message` when it looks like a bare code; else empty.
- `admittedNothing` = `data.admitted` is the JSON value `false`. Nothing else proves it (06 §6).
- The code is looked at for two things only: `-32601` (no such method) and `5124` (the gateway behind the
  dashboard did not answer; try later).

`message` is not reliable. A forwarding dashboard keeps it only when it is a bare code and otherwise sends
`request_failed` (`hermes_cli/gateway_client.py:110`); 06 §12 shows one case. `data` strings are cut to 200
characters on that path.

## 4. `GroupConnection`

One per open room, owned by `GroupViewModel`. Same habits as `ChatConnection`: one thread, a `StateFlow`,
`run()` until cancelled, reconnect with a growing delay. It shares no code with it.

```kotlin
class GroupConnection(session, http, roomId, journal: SendJournal, cache: DiskCache?, scope: String, clock, ...) {
    val state: StateFlow<GroupState>
    suspend fun run()
    suspend fun send(text: String, replyThread: String?)   // section 5
    suspend fun retrySend(); suspend fun discardSend()
    suspend fun stop()
    suspend fun answer(approval: PendingAction.Approval, choice: String)
    suspend fun loadEarlier()
    suspend fun disband(): Boolean
}
```

### The loop

```
run():
  show the cached room and the journal's intent                  (link = Connecting)
  forever:
    open a socket with a fresh ticket
    capabilities = groups.capabilities {}        // the gate, first call on every socket
    read()                                        // state, then log
    link = Ready
    until the socket ends:
      wait for the first of: a push for this room, a wake from a user action, the poll timer
      read()
  socket gone: link = Offline, wait, open again
```

Rules:

- **Capabilities gate.** `groups.capabilities` is the first call on every socket opening, also after a
  reconnect: a gateway restart may be an update. Until it answers, `capabilities` is null and no control is
  enabled; what was read before stays on screen. `-32601` is final (`TooOld`). Any other failure is retried
  every 2 s on the same socket.
- **No `profile` parameter** on any group call. That is what was run against the server (06 §12). See open question 5.
- **No `client.capabilities`.** This socket has no session and answers no server requests. A request that
  arrives anyway is declined with `-32601`, as `BotsViewModel` does. Room approvals never arrive as server
  requests (06 §12).
- **`sessionAuthority` is not checked.** Group calls answer in the same shape on both dialects (06 summary).
- **One read at a time.** A wake during a read queues exactly one more read.
- **Only while visible.** `GroupViewModel.setActive` follows the screen's started state, like the Bots
  screen. Leaving cancels `run()` and closes the socket. A send that is on the wire is allowed to finish
  first, for at most its timeout.

### One read

`groups.state {room_id, include_disbanded: true}`, then the log by the cursor rules of 06 §7:

1. If `room.authority_epoch` differs from the one held, or `room.latest_seq` is below the cursor, drop the
   log and start again.
2. If `latest_seq` equals the cursor, read no log page.
3. Otherwise page `groups.log {room_id, since_seq: cursor, limit: 200, include_disbanded: true}` until
   `has_more` is false. Keep only events with `seq` above the cursor. They must be `cursor+1, cursor+2, …`.
4. A gap, or `has_more` with nothing new, is an invalid cursor. So is an `invalid_params` refusal of
   `groups.log` while the cursor is above 0: the server answers that when `since_seq` is ahead of its log
   (`persistence/sqlite/gateway/hosted_rooms.py:329`). Drop the log, read from the start once. If that fails
   too, show the error with Retry.

After a read: match the send intent against the new events ([section 5](#5-sending)), rebuild the rows,
publish, write the cache when the cursor moved.

**Log window.** A room's log can hold 50,000 events (`gateway/hosted_rooms.py:50`). A room never opened on
this device starts at `cursor = max(0, latest_seq - 300)`, not at 0. "Load earlier" reads 200 events before
the first one held. An epoch reset starts at the tail again. The server query is `seq > since_seq`, so any
starting point works, but this was read from source and not run (UNVERIFIED 1). If the tail read is refused,
fall back to reading from 0.

### Poll rate

| Rate | When |
|---|---|
| 2 s | `driver_status.working`; an approval is pending; a send intent may have posted; a Stop is settling; `counts` has `queued`, `running` or `stopping` |
| 2 s for 15 more seconds | after any of the above was last true, or the cursor last moved. Members answer one after another (06 §12), and between two turns nobody is "working". |
| 15 s | otherwise: idle, blocked on a retry or discard row, driver down, disbanded |
| none | the screen is not visible |

`groups.changed` with this room's id, or with no `room_ids`, wakes a read at once. Other rooms' ids are
ignored. `change_events` in the state answer is not used to slow the poll: the rate table already polls
slowly when idle, and what the push cannot see (approvals, tools) only happens while the fast rate is on.

Call timeouts: 30 s (the socket's default) for everything; 60 s for `groups.disband`, which waits for every
member to confirm Stop. A forwarding dashboard can hold a call for 20 s waiting for its gateway
(`tui_gateway/methods_groups_forward.py`, `READY_WAIT_S`).

### What ends or pauses the connection

| Answer | Meaning | The connection |
|---|---|---|
| `permission_denied` or `not_found` on a read | No such room here, or not this user's | `Gone`, final. The screen offers to go back; the row leaves the cached list. |
| `room_history_expired` | Disbanded long ago, history dropped | `Gone`, final |
| `room.disbanded_at` set | Disbanded | keeps the history, stops polling fast, no composer |
| `5124`, `storage_unavailable`, a timeout | Not now | keeps what is shown, sets `stale`, tries again at the poll rate |
| socket lost | | `Offline`, reconnects, runs the gate again |
| `SessionExpired` | Signed out | `Offline`, final |

A refused call is never repeated on its own. The only thing sent twice is a Send with the same `event_id`,
and only when the user taps Retry.

## 5. Sending

The rules are 06 §6. This section says where the intent lives and what the screen shows.

### The journal

`SendJournal`, with one file per room in `noBackupFilesDir/group-sends/`. **Not** `DiskCache`: that lives in
the cache folder, the system may empty it, it drops old entries at 200, and it swallows write errors. A
journal that can vanish is how a message gets posted twice.

```kotlin
@Serializable data class SendIntent(val roomId: String, val eventId: String, val text: String, val threadId: String,
                                    val attempts: Int = 0, val handedBack: Boolean = false, val createdAt: Long)
```

- Written to a temporary file, synced, renamed over the old one. A failed write throws.
- Keyed by account (dashboard address and user) and room id. Not by profile.
- Not backed up, so an intent never travels to another device. Cleared at sign-out, with the cache.
- At most one intent per room. `attempts` counts requests that may have posted it.

### One send

1. Trim the text. Mint `event_id` (a UUID). `thread_id` is the reply's thread, else the `event_id`.
2. Write the intent with `attempts: 0`. If the write fails, nothing is sent and the words stay in the field.
3. Write `attempts + 1`. Only then send `groups.send {room_id, event_id, payload: {text, thread_id}}`.
4. Read the outcome:

| Outcome | Journal | Screen |
|---|---|---|
| Result with `client_event_id` equal to ours, and `accepted` not false | deleted | the message is in the log |
| Refusal with `data.admitted == false` | `attempts - 1`; at 0 also `handedBack: true` | the words go back into the field, with the reason in words |
| Anything else: timeout, socket lost, a refusal without the mark | kept | the message stays in the attention area as "Not confirmed" with Retry and Discard |

**Retry** repeats step 3 with the same `event_id` and the same payload. The payload of an intent with
`attempts > 0` is never edited.

**Finding it in the log.** The server stores our message under `user:<sha256(event_id)>` (06 §4,
`gateway/hosted_rooms.py:235`). After every read the connection looks for that id among the new events. If
it is there, the message was posted: the intent is deleted, whatever the lost reply was. This settles most
timeouts without a tap. Not finding it proves nothing, because a late request may still land.

**Discard** on a "Not confirmed" message first runs a read. If the message is still not in the log, the
intent is deleted and the screen says "If it was sent after all, it will appear here." The words are put back
in the field.

**No automatic resend** in the first version. Posting a message on its own, minutes after the user typed it,
would also start the bots working. See open question 7.

### After a process death

| Journal on the next open | What happened | Screen |
|---|---|---|
| no file | nothing pending | empty field |
| `attempts: 0`, not handed back | died between steps 2 and 3: nothing left the device | words back in the field, intent deleted |
| `attempts: 0`, `handedBack` | the gateway proved it posted nothing | words back in the field |
| `attempts ≥ 1` | a request may have posted it | "Not confirmed" row; the next read may find it in the log; else Retry with the same id |
| unreadable file | | Send is locked: "A saved message could not be read", with Discard |

No row in this table sends anything without a tap, and Retry cannot post twice.

Known gap: Desktop makes Stop also fence a Send that is still on the wire. The first version does not. A
message that lands after a Stop starts a new round, and the user can stop again.

## 6. Stop and approvals

**Stop.** `groups.stop {room_id, cancel_id}`. One `cancel_id` per tap, kept in memory until the call returns
a result, reused when the call is retried (06 §4). `cancelled: 0` is a normal answer. After the result the
strip says "Stop requested" until a read shows no `member_activity`, no pending approval, and no `queued`,
`running` or `stopping` in `counts`. Only then does it say nothing.

**Approve.** `groups.approve` with the row's exact `member_id`, `task_id`, `execution_generation` and
`request_id`, and the tapped choice. One answer per card; the buttons disable while it is on the wire. On
success the card is removed and a read is woken. A refusal whose `data.reason` is
`room approval is no longer pending` means somebody else answered or it timed out: remove the card, say
nothing, read again. (Its `message` is `request_failed` through a forwarding dashboard; match the reason.)

**Blocked turns.** Every `pending_actions` row that is not an approval is shown as a card in the attention
area, never hidden, whatever its `kind`.

| Row | Card text |
|---|---|
| `kind: discard`, or `retry`, for a member | "alice's last turn did not finish cleanly. The group chat waits until it is retried or discarded. Do that in Hermes Desktop." |
| `task_id` starts with `prepare:` | "The members could not be started: <`last_error`>. Sending a new message tries again, or use Retry in Hermes Desktop." |
| `blocked: true` and no row | "The group chat is waiting for a stopped turn to settle." |

Notes from the source, beyond 06:

- On the gateway, a local member's unknown-outcome turn offers `discard`, not `retry`; a deferred one offers
  `retry`; a peer's deferred one offers both (`gateway/session_hosted_controls.py:164`). So the first version
  must treat `discard` rows like `retry` rows.
- The stall row's `member_id` is a comma-joined list of handles, not a member id
  (`tui_gateway/hosted_room_prepare_stall.py:101`). Do not look a member up with it.
- A new Send clears a preparation stall (`tui_gateway/hosted_room_service.py:965`). That is why the second
  card can offer it.
- Hermes Desktop is the only client in this release that can Retry or Discard. The dashboard's web app
  cannot.

## 7. Untrusted text

Text in a room may come from a bot on another machine, and a bot can be talked into writing anything. All
text from the log is treated as untrusted: member messages, scheduled posts, notices, names, approval
commands.

| Rule | How |
|---|---|
| No image loads by itself | Room text never goes through `splitMedia`, `RemoteImage` or `MediaLoader`. A `MEDIA:` line or an `@file:` reference stays as text. Markdown images render as their alt text or source. |
| No link opens by itself | Markdown is rendered for reading (bold, lists, code, tables). Room messages use the same link guard as one-to-one replies. A dialog shows the full HTTP or HTTPS address before opening it. Other link targets are displayed as text. |
| Names and notices | One line, cut at 40 characters for names. Error text is plain, cut at 300 characters, with "Show all". Never Markdown. |
| Approval text | Monospace, plain, as `ApprovalCard` already does. |
| Nothing in a message is an instruction to the app | No directive cards, no auto-fill of the composer from message text. |

The Markdown renderer must be confirmed to fetch nothing on its own (UNVERIFIED 8). If it cannot be, room
text is shown as plain text.

## 8. How each event is shown

One pure function turns the log window into rows, as `buildTranscript` does for chats. Rule from Desktop:
only messages and a few notices become rows; everything else feeds the pills or nothing.

| Kind | Row |
|---|---|
| `message.user`, actor id `desktop`, no display name | "You" bubble, right. Every client's sends carry this actor, so the user's Desktop messages are "You" too. |
| `message.user`, actor id starts with `cron:` | bubble labelled "Scheduled: <display name>" |
| `message.user`, actor id starts with `cron-notice:` | notice with the text |
| `message.user`, any other actor | bubble labelled with the actor's display name |
| `message.member` | the member's bubble |
| a message with `attachments` | a chip per file with name and size; not openable in the first version |
| `turn.failed` | notice "alice could not answer", plus the reason in words; `payload.error` behind "Details" |
| `turn.cancelled` | notice "alice's turn was stopped" |
| `turn.deferred` | notice "alice's turn is waiting", plus the reason in words |
| `member.unavailable` | notice with `payload.error` |
| `room.activity`, `status: bounded` | notice "The discussion reached its limit. Send a message to go on." |
| `room.activity`, `status: settled` | no row |
| `room.routed` | notice "Assigned to alice, bob", or "Everyone" |
| `room.continued` | notice "The discussion was continued" |
| `room.stop_requested` | notice "Stop requested" |
| `room.created` | notice "Group chat created", first row |
| `room.renamed` | notice without details; the title comes from `groups.state` |
| `room.members_changed` | notice "Carol joined and Bob left", from `previous_members` and `members` by member id. A member who left keeps the name the room gave it, also on its earlier messages. Without the rosters: "The members changed". |
| `room.disbanded` | notice "This group chat was disbanded" |
| `authority.lost` | notice "This Hermes no longer runs this group chat" |
| `turn.started`, `turn.settled`, `turn.reassigned`, `room.assignment`, `room.context_set`, `authority.claimed` | no row |
| anything unknown | no row |

A `turn.settled` with `passed: true` means the member chose to say nothing. It gets no row.

Reasons in words: `reason_code`, `reason` and `error` use a shared vocabulary (`provider_rate_limit`,
`missing_config`, `model_unavailable`, `superseded_by_newer_user_event`, …). The list and its English texts
are in Desktop's `group-reason-text.ts` and `group-reason-locales.ts`. The rule is Desktop's: a known code
becomes a sentence, an unknown code adds nothing, free text is shown as it is. A raw code never reaches the
screen.

## 9. Threads

Every message carries a `thread_id`. A new message normally opens a thread named after its own `event_id`;
a reply uses its parent's (06 §4).

A thread is more than a label. The server plans one discussion at a time, the oldest unanswered thread first,
and builds each member's prompt **from that thread's messages only**
(`gateway/hosted_room_discussion.py:692-727`). A newer user message in the same thread replaces the older one
as the thing to answer.

First version:

- **Shown flat**, in log order, like a normal chat. No thread view, no indentation. Members answer one
  thread at a time, so threads rarely interleave.
- **A plain Send opens a new thread.** That is what Desktop does and what was run on the server.
- **Reply continues a thread.** Long-press → Reply sets the composer's thread to that message's `thread_id`
  and, for a member's message, inserts its `@handle`. The chip can be dismissed.
- A bubble whose thread differs from the one before it gets a small "replying to: <first words of the
  thread's first message>" line when that message is in the window. This is the only thread marking.

Whether a plain Send should instead continue the latest thread, so that bots keep the context of the
conversation, is open question 1. It changes one line of code and a lot of behaviour.

The search button looks through loaded text, authors and attachment names. Load earlier adds another room log page. The Quote action adds Markdown to the draft under the same thread. Find quoted reply reviews earlier messages that match the quotation and jumps to the selected event. The member-message menu can also read a reply aloud.

## 10. Errors in words

Used for refusals of any group call. English shown here; every string also goes into `values-zh-rTW`.

| `data.reason` | Words | Notes |
|---|---|---|
| `invalid_params` | "Hermes did not accept this." plus `data.detail` when present | On Send it comes with `admitted: false`: the words go back. On Create, `data.field` is `members` and `detail` names the member. A Send to a disbanded room answers this too; the screen already knows and says "disbanded". |
| `permission_denied`, `not_found` | "This group chat is not on this Hermes any more, or it is not yours." | What an unknown room answers. |
| `profile_mismatch` | "This dashboard cannot reach the Hermes profile that owns this group chat." | Not expected: no `profile` is sent. |
| `runtime_coordination_required` | "The group chat worker is not running on this Hermes. Restart the Hermes gateway and try again." | On Send it carries `admitted: false`. |
| `room approval is no longer pending` | nothing | Remove the card, read again. |
| `room_stop_pending`, or a message containing `still stopping` | "The bots have not all confirmed that they stopped. Try again in a moment." | Disband |
| `room_disbanding_retry` | "Disbanding is still in progress. Try again." | Disband |
| `member_home_unknown` | "Hermes cannot find the profile of one member, so it cannot confirm that it stopped." | Disband |
| `peer_unreachable` | "A member runs on another Hermes that cannot be reached right now." | Disband |
| `peer_revoke_unsupported` | "A member's Hermes is too old to leave the group chat cleanly. Update it, then try again." | Disband |
| `session_busy` | "That bot is busy. Try again in a moment." | Discard, later |
| `room_history_expired` | "This group chat was disbanded and its history is no longer kept." | |
| `authority_conflict` | "Another Hermes runs this group chat now." | |
| `room_membership_busy` | "Finish the current group chat work before editing members." | Members |
| `room_membership_conflict` | "This group chat changed while you were editing. It has been read again: check the members and try again." | Members; the room is read again |
| `room_membership_lead` | "That member answers first in this group chat. Choose someone else under “Purpose and who answers” before removing it." | Members |
| `room_membership_peer` | Adding: "A bot from another Hermes can only join when a group chat is created." Removing: "A bot from another Hermes cannot be removed from this group chat." | Members; told apart by the message |
| `room_membership_identity` | A former member's handle or identity: "A bot that was in this group chat before used that name, so a different bot cannot take it." Otherwise: "Members who stay cannot be changed. Open Members again and try again." | Members; told apart by the message |
| `invalid_params` with `field: members` | "Hermes cannot seat one of these bots." plus `data.detail` | Members, and Create |
| `storage_unavailable` (code 5001) | "Hermes could not read its storage just now." | Retried at the poll rate. |
| `unknown_method` (code -32601) | "This Hermes is too old for that." | For `groups.capabilities` itself: the section is hidden. |
| none, code 5124 | "The Hermes gateway did not answer. Trying again." | On Send it may carry `admitted: false`. |
| none, any other code | the server's own message, through the existing `error_gateway` string | A dashboard with no gateway answers with the legacy codes of 06 §8. |
| any other reason | "Hermes refused: <reason>" | |

## 11. Offline and caching

| What | Where | Scope |
|---|---|---|
| Room list and what the capability read said | `DiskCache`, key `groups` | account |
| One room: epoch, cursor, the last 300 events, room, context | `DiskCache`, key `group:<room_id>` | account |
| Send intents | `SendJournal` in `noBackupFilesDir` | account |

- "Account" is a new `Session.accountScope`: dashboard address and user, without the profile. Rooms belong
  to the gateway, not to the profile Talaria is switched to.
- The cached events are always the newest ones and end at the cached cursor. On open they are shown at once,
  and the first read asks only for what came after. An epoch change throws them away.
- Driver status is never cached. A cached room shows no pills, no approvals and no Stop until a read.
- Offline, the list and each cached room are readable, with the usual "could not refresh" line. Send is
  disabled, because the capability gate has not passed on this socket. Typed text stays in the field. An
  unresolved intent from the journal is still shown.
- Sign-out clears the cache and the journal.

## 12. Where it lands

| File | What |
|---|---|
| `groups/Groups.kt` (new) | models, parsers, `GroupRefusal`, the page rule of 06 §7 as a pure function |
| `groups/RoomTranscript.kt` (new) | events → rows ([section 8](#8-how-each-event-is-shown)), reasons in words as keys |
| `groups/GroupConnection.kt` (new) | [section 4](#4-groupconnection) |
| `groups/SendJournal.kt` (new) | the interface, the file store, an in-memory one for tests |
| `groups/GroupRooms.kt` (new) | one-shot calls on a socket: capabilities, list, create, disband |
| `ui/groups/GroupScreen.kt`, `GroupViewModel.kt` (new) | the conversation |
| `ui/groups/GroupDetailsSheet.kt`, `NewGroupScreen.kt`, `NewGroupViewModel.kt` (new) | details, create |
| `ui/groups/RoomText.kt` (new) | inert Markdown and the link guard ([section 7](#7-untrusted-text)) |
| `ui/bots/BotsViewModel.kt`, `BotsScreen.kt` | the "Group chats" section; `Portrait` and `botColor` move to `ui/bots/Portrait.kt` |
| `ui/transcript/RequestCards.kt` | `ApprovalCard` takes an optional title |
| `ui/TalariaApp.kt` | `GroupRoute(roomId, name)`, `NewGroupRoute` |
| `ui/ErrorText.kt` | `GroupRefusal` → [section 10](#10-errors-in-words) |
| `auth/Session.kt` | `accountScope` |
| `TalariaApplication.kt` | `AppContainer.groupSends`; cleared at sign-out next to the cache |
| `res/values/strings.xml`, `res/values-zh-rTW/strings.xml` | every new string, both languages |
| `README.md`, `docs/dev-environment.md` | the feature, the live test |

`chat/` and `gateway/` are not changed. `GatewaySocket` already carries `data` on `RpcException` and delivers
broadcasts.

## 13. Notifications

Rooms are outside everything the app notifies about today. `ActivityCheckJob` reads the REST chat list;
`ReplyWatchService` follows one chat's session events. Neither sees a room.

What a room notification would take:

| Piece | Work |
|---|---|
| A seen marker per room | `(authority_epoch, latest_seq)` in `RoomSeenStore`. A check compares and records those marks in one locked update. Within an epoch, the higher sequence wins. When the epoch differs, a check records the mark from `groups.list`, and an open room or reply watcher records the mark it observed. The check keeps marks written during the fetch for rooms missing from the list. |
| The periodic check | Open a socket inside the job (ticket over REST, then `/api/ws`), `groups.capabilities`, `groups.list`, and for each moved room one `groups.log` page for the last member message. Close. |
| Watching a running round | When the user leaves a room that works, hand it to the foreground service. It polls `groups.state` until the room stops working, and notifies on the end of the round and on a pending approval. |
| Opening from a notification | `OpenChat` and the intent extras name a session today. They need a room form, and a route. |
| A channel and texts | "Group chats", both languages. |

Limits no client can remove: a pending approval does not move the log, so the 15-minute check cannot see it,
and it times out after about five minutes anyway (`timeout_s: 300`, 06 §12). Only the watching service can
notify about approvals.

**Recommendation: no room notifications in the first version.** The first version's risk is in the read
loop and the send journal; notifications add a second consumer of both before they are proven. The README
should say so under "Not built". After the first version, do "watching a running round" first: it is the
case where the user is waiting for something, and the only way to catch approvals. The periodic check is
second.

## 14. Test plan

### Layer 1: JVM unit tests with the scripted fake gateway

One change to the fake first: `FakeRpcError` carries only a code and a message. It gets an optional `data`
JSON string, written into the error frame. Without it no group refusal can be scripted.

`groups/GroupsTest.kt` (pure):

- Parses the capability answer, a room with and without `disbanded_at`, the driver status and the approval
  row exactly as 06 §12 recorded them.
- An unknown event kind, actor kind and action kind survive parsing.
- The page rule: skips what is held, refuses a gap, refuses `has_more` with nothing new.
- `GroupRefusal`: reason from `data.reason` when `message` is `request_failed`; `admittedNothing` only for
  the JSON value `false`.
- Events → rows: one case per row of [section 8](#8-how-each-event-is-shown), including a scheduled post, a
  passed turn and an unknown kind.
- The link guard shows the full address for HTTP and HTTPS and leaves other schemes as text.

`groups/GroupConnectionTest.kt`:

- `groups.capabilities` is the first call on a socket, and again the first after the fake drops the
  connection. No Send is possible in between.
- `-32601` ends the connection as `TooOld`; nothing else is called.
- `driver: false`: the room is read, Send is off.
- State first, then log; no log call when `latest_seq` equals the cursor; paging until `has_more` is false.
- Both reads send `include_disbanded: true`.
- A new epoch, and a `latest_seq` below the cursor, each drop the log and read it again.
- A gap page: one re-read from the start, then an error with Retry.
- **A `4001` with `data.reason` on `groups.state` causes no `session.resume` and no second
  `groups.state`.** This is the regression test for fact 1.
- `permission_denied` → `Gone`. A room with `disbanded_at` → history, no composer.
- Poll rate with virtual time: 2 s while working, 2 s for the 15 s after, 15 s idle, none after cancel.
- A `groups.changed` naming this room reads at once; one naming another room does not; one without
  `room_ids` does.
- A server request on the socket is declined; `client.capabilities` is never called.
- Send: the journal is written before the request frame exists; success deletes it; `admitted: false` hands
  the words back; an unmarked refusal keeps it; Retry sends byte-identical params.
- Send: a timeout, then a read whose log holds `user:<sha256(event_id)>`, deletes the intent with no resend.
- Send after a "process death" (a new connection on the same journal folder): `attempts: 0` gives the words
  back; `attempts: 1` shows "Not confirmed" and sends nothing.
- A journal write that fails sends nothing.
- Stop: a retried call carries the same `cancel_id`; "Stop requested" lasts until the status is clear;
  `cancelled: 0` is fine.
- Approve: the call carries the row's exact values; only offered choices exist; "no longer pending" removes
  the card silently.
- A `discard` row, a `retry` row and a `prepare:` row each give a blocked card.

- Members: the whole roster goes with `expected_revision` and only the four keys; a kept seat is sent back
  exactly, target included; a new seat has the `groups.create` shape; a retry of the same edit reuses the
  `event_id`, a new edit gets a new one; no entry without `groups.members.update` or without the driver.

`groups/GroupsTest.kt` also covers `room.members_changed` rows (who joined, who left, a former member's name,
an event without rosters), `revision` and `target` parsing, a returning bot's old seat, and the refusal
reasons of Members mapped to their sentences.

`groups/SendJournalTest.kt`: write, read back from a new instance, replace, delete, an unreadable file.

`bots/BotsTest.kt` and `ui/ViewModelTest.kt`: rooms follow the roster on one socket; a failing group call
leaves the roster intact; `-32601` hides the section; a `groups.changed` reads the list again; the new-room
request has the member shape of 06 §4 and the same `room_id` on a retry; the picker is limited to seatable
profiles and to two to six.

### Layer 2: live test against a real server

`LiveGroupsTest`, skipped unless `TALARIA_LIVE_URL` is set. Profiles `alice` and `bob` of
`docs/dev-environment.md`; each needs the model key in its own `.env`. Skips itself when the driver is down
or either profile is not seatable.

It first disbands any room whose name starts with `talaria-live-` (left by a failed run). Then it creates one
room with a fresh id and does everything else inside `try`/`finally`; the `finally` disbands the room and
asserts the tombstone.

1. Create twice with the same id: one room.
2. Run a `GroupConnection` on it: gate passes, `Ready`, empty log.
3. Send "Everyone: reply with exactly: room-pong". Both members' messages arrive, `[alice]` and `[bob]`.
   The intent is gone. The user event's id is `user:<sha256(event_id)>` (settles UNVERIFIED 2).
4. Send the same `event_id` again by hand: the log does not grow.
5. A second connection starting from the first one's cursor reads nothing old. A raw `groups.log` with
   `since_seq = latest_seq - 2` returns the last two events (settles UNVERIFIED 1).
6. Send "@alice reply with exactly: only-alice": alice answers, bob does not.
7. Ask alice to run a flagged command: an approval row appears in the state; deny it through the connection;
   the card goes; a second answer is handled as "no longer pending".
8. Start a long turn and Stop: `turn.cancelled` in the log, `working` false, the strip clears.
9. A connection on a random room id ends as `Gone`.
10. Disband: the still-running connection sees `disbanded_at`. A Send now comes back with `admitted: false`
    and the words are handed back.

`aRoomIsRenamedDirectedAndSentFiles` also edits the members where `groups.members.update` is offered: an
unchanged roster leaves `revision` alone, and when a third bot is seatable it joins and leaves again, each
shown as a `room.members_changed` notice.

It prints, without asserting, whether `groups.changed` arrived and how long each read took. About eight
model turns; it depends on the model doing what it is asked, like `LiveChatTest`.

### Layer 3: manual checks in the emulator

- Bots screen: section appears, rooms listed, survives rotation, shows cached rooms in airplane mode.
- New room with alice and bob; back; it is in the list. Create with one bot is impossible.
- Send; watch pills go waiting → writing → plain; replies arrive one after another; bubbles differ per member.
- Send, then kill the app from recents at once; reopen the room: the message is there once, or "Not
  confirmed" with Retry, never twice.
- Airplane mode mid-send; turn it off: the message resolves or offers Retry.
- Approval card for a flagged command; Deny; the member's turn goes on.
- Stop during a turn.
- A member message with a Markdown image, a `MEDIA:` line and a link: nothing loads; the link asks first.
- Leave the screen during a round: the dashboard log shows the polling stop.
- Disband from the details sheet; the room leaves the list. Open the same room from Hermes Desktop's side
  first to see a disband made elsewhere arrive.
- Both languages, dark theme, large font.

## 15. Build order

| # | Step | Size | Done when |
|---|---|---|---|
| 1 | Models, parsers, `GroupRefusal`, the page rule; `FakeRpcError` with `data` | S | `GroupsTest` passes |
| 2 | Capability gate and room list on the Bots screen, cached | M | rooms show in the emulator, offline too |
| 3 | `GroupConnection`, read side: gate, state and log, epoch reset, window, poll and push, cache | L | the read tests pass |
| 4 | Conversation screen, read only: bubbles, notices, pills, inert text | M | a room made by the probe script reads correctly |
| 5 | `SendJournal`, Send, the "Not confirmed" row, chips and Reply | L | the send tests pass, kill-the-app check done |
| 6 | Stop, approval cards, blocked-turn cards | M | |
| 7 | Details sheet and Disband | S | |
| 8 | New room | M | |
| 9 | `LiveGroupsTest`, the manual pass, README and dev-environment | M | first version ships |
| 10 | Retry and Discard | S | after `LiveRestartTest` can produce a stuck turn |
| 11 | Continue | S | |
| 12 | Watching a running round, with notifications | M | |
| 13 | Rename | S | |
| 14 | File download; then upload | M, L | |
| 15 | Editing purpose, notes, routing | M | |
| 16 | Thread view; rooms in the periodic check | M, M | |

Steps 1 to 9 are the first version: two large, five medium, two small. Steps 3 and 5 hold the risk; they
come before the screens that depend on them so they can be tested without UI.

## Open questions for the owner

1. **Default thread.** A plain Send opens a new thread (Desktop's behaviour). The server builds each bot's
   prompt from the thread's messages only. Should a plain Send instead continue the room's latest thread, so
   a room reads like one conversation to the bots, with "New topic" as the exception? Recommended: keep
   Desktop's behaviour for the first version and decide after trying it with real bots.
2. **Disband in the first version.** Recommended yes: a phone that can create rooms must be able to end
   them. It is permanent and ends the room for Desktop too. Agree?
3. **No room notifications in the first version**, then "watching a running round" first. Agree with the
   order?
4. **Blocked turns are read only** until Retry and Discard have been run against a real server. A user with
   only a phone cannot unblock a room meanwhile, except a preparation stall by sending again. Acceptable?
5. **Rooms and the profile switch.** The app sends no `profile` on group calls, so the list is the gateway's
   own, whatever profile Talaria is switched to. Should a named profile with its own gateway get its own
   room list later?
6. **Gateway-hosted dashboards.** Bot chat now negotiates the gateway-hosted dialect. Group calls
   use the same contracts on both dialects. Live room behavior on a gateway-hosted dashboard still
   needs verification. See the [mobile API coverage](../api/native-coverage.md).
7. **Automatic resend.** An unconfirmed message waits for a tap on Retry, apart from being found in the log.
   Should the app resend by itself when the connection returns within, say, a minute and the screen is still
   open?
8. **Links to private hosts.** You reach Hermes over Tailscale. Should links in room text to tailnet
   addresses (100.64.0.0/10, `*.ts.net`) be refused like other private hosts, or allowed with the confirm
   dialog?
9. **Log window.** 300 events on open, 200 per "Load earlier", 300 cached per room. Right sizes?
10. **Section order on the Bots screen.** Group chats above the bots (proposed) or below?

## UNVERIFIED

1. Reading the log from an arbitrary `since_seq` (the tail start and "Load earlier"). The SQL is
   `seq > since_seq` (`persistence/sqlite/gateway/hosted_rooms.py:319-347`); it was not run. Step 5 of the
   live test settles it.
2. That our message is stored under `user:<sha256(event_id)>` and can be found in the log by that id. From
   `gateway/hosted_rooms.py:235`; 06 §12 did not record the id. Step 3 of the live test settles it.
3. `GroupConnection` on a session-authority socket, and whether such a socket delivers `groups.changed`
   (06 UNVERIFIED 6).
4. What a Send does in a blocked room: whether it is accepted, and whether anything runs before the stuck
   turn is handled. Only the preparation-stall case was read (`hosted_room_service.py:965`).
5. Whether a bot remembers earlier threads. Its prompt is built from the current thread, but each member has
   a session of its own in the room that may keep history.
6. Payloads of `room.routed`, `room.assignment`, `turn.deferred`, `turn.reassigned`, `room.renamed`,
   `room.members_changed` (06 UNVERIFIED 5). The rows for them follow Desktop's code, not a seen event.
7. `driver_status.counts` keys beyond `running`, `settled`, `failed`, `cancelled`. The "Stop has settled"
   test also uses `queued` and `stopping`, taken from `tui_gateway/hosted_room_service.py:48`.
8. That the Markdown library renders an image link without fetching it, and that its link handling can be
   replaced by the guard. Not checked in the library.
9. `groups.retry`, `groups.discard`, `groups.continue`, `groups.rename`, `groups.context` and the attachment
   calls have never been run (06 §12). Everything "later" rests on source reading.
10. A dashboard with no gateway behind it answers with the legacy codes of 06 §8 and sometimes no
    `data.reason`. The design degrades to showing the server's message; this was not run.
11. `tool` and `progress_at` in `member_activity` through a forwarding dashboard. 06 §12 did not record them.
12. The call timeouts (30 s, 60 s for Disband) are estimates from the 20 s the forwarding hop may wait.
13. Whether the periodic job can open a WebSocket reliably in the background under Doze. Only needed for
    step 16.
14. Reasons in `turn.cancelled` and `turn.deferred` beyond those in Desktop's list; unknown ones add no
    detail by rule, so nothing breaks.

## Settled while building the later steps (2026-11-30)

Steps 10 to 16 of the build order, run on the test container by `LiveGroupsTest`, by hand with
`scripts/rpc-probe.ts`, and on the emulator. This settles item 9 of the list above for everything but
`groups.continue`.

- **The server offers all of it**: `groups.capabilities` lists `groups.rename`, `groups.context`,
  `groups.attachment.upload`, `groups.attachment.download`, `groups.continue`, `groups.retry` and
  `groups.discard`. `driver_status` also carries `max_continues: 5` and
  `routing_modes: ["everyone", "lead", "auto"]`.
- **`groups.rename`** answers `{room: Room}` with the new name, `revision`, `latest_seq` and the
  `room.renamed` event; **`groups.context`** answers `{context, event}` (`room.context_set`). With
  `routing: "lead"` and a lead, the lead chooses who answers an unaddressed message. The gateway records the choice in `room.assignment`; the lead can choose itself or another member.
- **Attachments.** `groups.attachment.upload` answers `{attachment_id: "att_…", kind, name, size, mime,
  sha256, state: "uploaded", idempotent}`. The message's log entry then carries
  `attachments: [{attachment_id, kind, mime, name, size}]`, the member read the file's contents, and
  `groups.attachment.download {room_id, event_id, attachment_id}` returned the same bytes.
- **A stuck turn can be made**: `docker kill` the container while a member writes, then start it. A few
  seconds after it is up again the room reads `blocked: true`, `counts: {indeterminate: 1}` and
  `pending_actions: [{kind: "discard", member_id, task_id: "dtask:…", execution_generation: 1}]`.
  - `groups.discard` with those four fields answers `{discarded: true, task: {…, status: "cancelled",
    cancel_generation: 1}}`; the room unblocks and the log gains `turn.cancelled` and a settled
    `room.activity`.
  - `groups.retry` on a row that offers `discard` is refused: `unknown_execution`. So the app offers only
    what the row's `kind` says.
  - A turn that was waiting behind the killed one comes back as `kind: "retry"` with
    `counts: {deferred: 1}` and `blocked: false`. `groups.retry` on it was refused with
    `unknown_execution` too, for minutes: Hermes does not know how that bot's last run ended and starts
    no other for it meanwhile. A wrong generation answers `stale_generation`, generation 0
    `invalid_params`. The app shows the refusal in words and leaves the card.
- **`groups.continue` was not reached.** The test bots answer one round and then both pass
  (`room.activity {status: "settled", reason_code: "silent_round"}`), so no discussion hit its limit of
  3 rounds. The call is built as 06 describes it and tested against a stand-in only.
- **Notifications.** A room left while a member writes is followed by `ReplyWatchService` (one
  `groups.state` every three seconds) and announced with what the member said; tapping it opens the
  room. The periodic check reads `groups.list` and announces rooms whose `(authority_epoch, latest_seq)`
  moved, with the last member message of the new entries. A pending approval moves no log, so only the
  service can announce it.

Not built: rooms with a member on another Hermes (the app shows them, and cannot create one); pictures
in a room message shown in place (every file opens through another app); automatic resend.

