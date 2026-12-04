# Hermes mobile coverage beyond the first 153 contracts

The original matrix listed 153 stable contracts used by named Android controls. The expanded matrix links **457** to both Android and the stable server declaration. The December 2, 2026 source review uses [Hermes v0.23.5 (a428f534)](https://github.com/NousResearch/hermes-agent/releases/tag/v0.23.5) and [Hermes main at 638fd4a5](https://github.com/NousResearch/hermes-agent/tree/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e).

## December 2 review

Hermes main advanced by 856 commits since the December 1 pin. The [inventory](mobile-inventory.tsv) lists the Dashboard, Gateway and standalone API Server surfaces with their Android evidence. The stable Android mappings and 199 reviewed field entries passed their source checks against the v0.23.5 route capture and OpenAPI schema. [Hermes changes](https://github.com/NousResearch/hermes-agent/compare/f6bb70a4f16c30b1bee0fa4599ea749c9832bb3f...638fd4a5d5b8f051b88266cd92ba0cf0e856a68e)

### Official workflows in Talaria

| Workflow | Talaria |
| --- | --- |
| Model provider accounts | Account → Providers offers browser PKCE and a protected callback or code field when the server supplies `auth_url`. A provider that advertises separate sign-out can remove local credentials or revoke authorization, optionally for a named account subject. |
| Dashboard terminals | Manage Hermes → Gateway opens the curated Console with native confirmation and cancel, or Hermes TUI with ANSI rendering, keyboard input and resize. Both use the signed-in dashboard and selected profile. Open host terminal remains the profile-bound shell on the authenticated Hermes Webapp. |
| HTML preview actions | A full-screen `::preview` file accepts `window.hermes.send` and `data-hermes-send`. Talaria shows the text and waits for an explicit Send before forwarding it to the owning chat. Gateway `preview.open` offers a file or web target in that chat. The owning Android window can answer bounded `preview.read` and `terminal.read` requests from its open, focused surface. `preview.act` lists visible controls, locates elements and scrolls the focused HTML preview. Clicks, text entry and supported key presses require native confirmation. The preview can annotate elements and navigate its local fragment history. `pane.reveal` offers artifacts, TUI or chats from the originating conversation. Desktop retains OS-window inspection, keyboard automation and control of other panes. |
| Nous account and billing | Connect to a configured Hermes Dashboard and use the models its profiles make available. Users manage hosted Nous accounts, credits, subscriptions and offers on their Hermes host or with the provider. |

The Debug APK, unit tests and Lint passed during the terminal and preview review. The API 36 emulator verified that a page can send after native confirmation and that confirmed text is forwarded once. The API 28 test WebView lacked the message-listener feature required for page-originated prompt offers. The disposable Hermes Webapp allowed the native client to mint a dedicated ticket, open a profile-bound terminal, confirm shell output and close it. The provider OAuth fixture checked callback submission and account-scoped sign-out.

The Dashboard follow-up passed Debug and instrumentation builds, 476 offline JVM cases, and Lint with six warnings and zero errors. A disposable v0.23.5 Dashboard verified authenticated Console help, confirmation and cancellation, and TUI keyboard input and ANSI output after a resize. The API 36 emulator verified scoped preview reading and scrolling, native send confirmation, system-camera capture into the chat draft, and MP4 compression below the Android attachment limit with audio preserved.

### Official Dashboard and Gateway changes

| Area | Main compared with the December 1 pin | Android |
| --- | --- | --- |
| Dashboard routes | The source comparison found the same indexed HTTP and WebSocket registrations. `DELETE /api/providers/oauth/{provider_id}` gains optional `mode` and `sub` for providers with a disconnect hook. The hook distinguishes local sign-out from grant revocation and can target an account. Existing `/start`, `/submit`, `/poll` and cancellation routes also support a provider-declared PKCE flow. `/start` returns `flow: "pkce"` and `auth_url` for that flow. [OAuth router](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/oauth.py) · [PKCE handler](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/oauth_pkce.py) | The Android Providers screen handles `auth_url` and the advertised disconnect options. [Android provider client](../../app/src/main/java/me/zerot2/talaria/providers/ProvidersApi.kt) |
| Transcript and WhatsApp | Stored message reads supply `display_content` for a request restated after compaction. WhatsApp pairing validates the profile's `whatsapp.web_version` setting before starting a new pairing and returns HTTP 400 for a malformed pin. [Session router](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/sessions.py) · [Messaging router](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/messaging.py) | Talaria's transcript already prefers `display_content`. Its WhatsApp pairing action uses the same request and the backend reads the setting. [Transcript](../../app/src/main/java/me/zerot2/talaria/chat/Transcript.kt) · [Pairing action](../../app/src/main/java/me/zerot2/talaria/management/MessagingOperations.kt) |
| Host-managed dispatch | Chronos scheduled fire hands execution to the Gateway control socket and can forward the scheduled slot for deduplication. The CLI plugin activation route now reports a failed backend load as `ok: false`. [Cron router](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/cron.py) · [Plugin activation route](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/hermes_cli/web_routers/dashboard_ui.py) | Chronos dispatch and CLI activation are host operations. The Android screens use the job and plugin management routes. |
| Gateway declarations | The method, notification, request and namespace declarations match the previous main pin. `inbox.list` and `inbox.read` still require a newer authority Gateway than v0.23.5. Of 11 changed schemas, three change fields. `CanonicalPendingAdmission` adds `automation`, `client` and `display_kind`. `ModelOptionProvider` replaces `usage_levels` with optional `usage_basis`, `usage_basis_name`, `usage_free_models` and `usage_multipliers`. `PlanUsage` drops `top_tier_model_ids`. Eight schema descriptions update source paths. [Gateway OpenRPC](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/apps/shared/src/gateway-contract.openrpc.json) | Talaria's scheduled inbox already handles the authority-only methods. The changed schemas add no new Android mapping in this review. [Scheduled inbox client](../../app/src/main/java/me/zerot2/talaria/management/ScheduledInbox.kt) |
| Standalone API Server | The independently authenticated listener has the same 45 indexed method/path pairs at the release and main pins. [Route table](https://github.com/NousResearch/hermes-agent/blob/638fd4a5d5b8f051b88266cd92ba0cf0e856a68e/gateway/platforms/api_server.py) | Talaria uses the Dashboard and its Gateway transport. |

### Android workflows

| Workflow | Talaria |
| --- | --- |
| Latest chat and Bot Chat preview | Chats and Bots render the preview supplied by Hermes. [Chats](../../app/src/main/java/me/zerot2/talaria/ui/chats/ChatListScreen.kt) · [Bots](../../app/src/main/java/me/zerot2/talaria/ui/bots/BotsScreen.kt) |
| Chat categories | Chats offers a local category list with create, rename, reorder and move, scoped to the Dashboard and account. Categories can contain chats from several profiles. The app resolves the latest Hermes continuation in the original profile and preserves the assignment across compression. [Chat categories](../features/chat-controls.md#chat-categories) |
| Bots, rooms and delegation | Bots, rooms and delegation use Hermes' roster and Gateway methods. [Bots](../../app/src/main/java/me/zerot2/talaria/bots/Bots.kt) · [Delegation controls](../../app/src/main/java/me/zerot2/talaria/management/DelegationCatalog.kt) |
| Camera and attachments | The Android chat composer accepts files dragged from another app and records video with the system camera. Webapp staging supports 16 MiB per file. The standalone Dashboard uses the 10 MiB inline budget. Send waits for attachment preparation. Explicit Send uploads it through `file.attach`. Android also takes still photos and attaches existing files. [Android composer wiring](../../app/src/main/java/me/zerot2/talaria/ui/transcript/TranscriptScreen.kt) |
| Approval notifications | A notification from a watched reply can offer Deny or a device-authenticated Allow once. It answers the outstanding request on its originating Gateway. [Android notification actions](../../app/src/main/java/me/zerot2/talaria/notify/ChatNotifications.kt) · [Reply watcher](../../app/src/main/java/me/zerot2/talaria/notify/ReplyWatchService.kt) |
| Voice | The Voice screen, opened from a bot's chat, starts a spoken conversation with that bot through Dashboard speech and the ordinary chat connection. Agent approval and question cards still need a manual answer. Chat also offers dictation, read-aloud and provider-backed WebRTC live voice. [Voice implementation notes](../features/chat-controls.md#the-voice-screen) · [Dashboard audio coverage](native-coverage.md#route-inventory) |

The `/login` inventory row records Talaria's logout redirect check in `AuthApi.kt`.

This pass used source comparison and the existing release fixture capture. The changed main routes and device-specific behavior still need runtime validation with their respective hosts, providers and devices. The December 1 test results below apply to their stated snapshots.

## December 1 follow-up

| Entry point | Behavior covered |
| --- | --- |
| Android chat notifications | The dashboard, profile, conversation kind and ID identify a notification and its actions. Reading a chat or answering a request clears only that profile's notification. Opening a notification remembers an explicit dashboard-default profile even after a profile switch. |
| Manage Hermes → Pets → Generate | Stop appears when the generating socket receives its initial token. It sends `pet.cancel` on that socket and works before the first preview. A failed stop can be retried. |
| Chats → profile strip | Tap to select, or hold a chip to see its name, model and overview. A bot in the connected roster also offers Edit. Drag a chip onto another to change its order, or use Move earlier/later in the menu or accessibility actions. Android saves the order for the current dashboard and account. |
| Private chat and room → tabletop posture | The transcript ends at a horizontal hinge. Pending questions, approval cards and the composer share a scrollable lower pane. Folding or unfolding preserves the input composition. When the keyboard takes up the lower pane, the composer uses the available window space. |
| Account → Gateway disconnect history | Durations start at WebSocket upgrade. A dropped socket that has yet to finish Gateway negotiation or mount a chat now appears in the same account's history. |
| Open chat → live updates | A reclaimed runtime reattaches to its durable chat, refreshes REST history, and accepts requests on the replacement runtime. A background review gets its own summary label. |

Hermes main advanced by 16 commits since the preceding review. The December 1 inventory had 1,004 rows. It included the two main-only inbox methods against the stable baseline. [Hermes changes](https://github.com/NousResearch/hermes-agent/compare/c700d85c43541e6193a042262a98867c6c7c2d16...f6bb70a4f16c30b1bee0fa4599ea749c9832bb3f)

All 26 test stages passed on integrated Android source snapshot `ad6c0755a4e8`. The run passed 430 offline JVM cases, 22 instrumentation cases on API 36, 22 on API 28, 19 device scenarios and 20 live cases across 16 classes. Gradle used a 4 GiB heap and up to three workers. The live suite exercised the scheduled inbox, room grants, remote plugin answer ownership and room takeover. All 58 methods cited by the field review had passing receipts in that run. Debug Lint reported 4 warnings and zero errors. The test dashboard reported no reference-capable image provider. The cancellation fixture verified the token and socket before the first image.

## Gaps found and Android entry points

| Previously missing or partial | Where to use it now |
| --- | --- |
| Chat control and recovery | Chat menu → Background processes → Chat actions, or Usage → Context breakdown → Chat actions. Inspect goals, loops, the queue and checkpoints, ask a side question, run a background prompt, reload skills or MCP, hand off the chat and inspect the server command catalog. Usage displays the prompt-cache expiry when the gateway reports it and switches to cold on expiry. Rewind selects a turn from a server snapshot and checks its revisions before applying. Queue and authority operations depend on the negotiated protocol. |
| Incoming chat requests and progress | Open the active chat for onboarding, connector, vault and clarification prompts. Approvals acknowledge receipt, capable gateways receive viewer activity, and transient events update chat status. Keyed notices appear above the chat composer across chats on the same dashboard and profile. A session withdrawal releases its own claim. An account withdrawal clears the key across its chats. For a plugin command that asks a question, the initiating window shows the answer card. Other windows leave the question open for its owner. |
| Chat library, projects and learning | More → Manage Hermes → Chat library, Projects or Learning. Search and inspect chat lineage, read or update stored sessions, inspect or save discovered repositories and manage curator runs, learning entries and frames. The chat library imports and exports conversations through Android's document picker. One import accepts up to 25 MiB of JSON. |
| Schedules | More → Schedules → Job details can cancel a running job. Manage Hermes → Chat library → Scheduled-run inbox opens a result conversation and marks it read or unread. The inbox requires the two main-only methods below. |
| Boards | Manage Hermes → Boards. Inspect and stop runs, manage dependencies, estimate tasks, dispatch work, review statistics and delivery subscriptions, import or export boards on the host and transfer task attachments using Android's document picker. Requires the Kanban dashboard plugin. |
| Git workspaces | Files → Git, or Manage Hermes → Git. Inspect branches, worktrees, changes and commit context, unstage or revert files, switch or push a branch and create a pull request. Host-side Git credentials govern remote operations. |
| Profiles, models and tools | Manage Hermes → Profiles, Local models, Memory, or Plugins and tools. Manage profile setup and images, provider login, model jobs, one-shot text or image generation, plugin discovery, MCP credentials and plugin provider selection. |
| Gateway, connections and pairing | Manage Hermes → Gateway, Connections, Pairing or Delegation. Inspect host and migration status, manage gateway connections and hooks, reload settings, inspect delegated work and bot deliveries, and manage app or relay pairing. |
| Hosted rooms | Manage Hermes → Rooms. Inspect RoomLink capabilities and the lender catalog, create a room with linked members, issue or revoke peer grants, register a member and promote or demote a replica. These operations require a gateway with the corresponding authority. |
| Dashboard presentation and companions | Manage Hermes → Bot screen, Chat library or Companions. Dashboard preferences, fonts and themes, display installation, achievements, companion selection, generation, previews, animation and export are available in the relevant area. The Dashboard theme setting applies to Hermes. Android appearance belongs to the app theme. |

Each management area provides named actions. Schedules also opens from the normal jobs screen. Advanced operations share a searchable action menu and a field-based form. Nested object and array parameters accept JSON, and responses appear in an expandable result tree. Binary transfers, approval receipts and screen-specific interactions have their own implementations. The [contract matrix](native-coverage.md#route-inventory) lists the stable wire names and Kotlin and Python source for each mapping.

## Mobile workflows at the December 1 review

| Workflow | Android control and behavior |
| --- | --- |
| Independent chat windows | Long-press a chat on a large screen and choose **Open in new window**. Each Android task retains its dashboard, account, profile and chat. REST history, streaming, files and provider settings use that owner. Hardware chat shortcuts go to the focused window. Removing or signing out of the owner closes its window. |
| Scheduled deliverables | Expand a report in Bot Chat or the scheduled-run inbox. Standalone `@image:`, `@file:` and older `MEDIA:` lines open in the file or picture viewer. Folded reports show filenames. Code, math and inline references keep their text. Opening a file leaves the read flag alone. |
| Companion candidates | Manage Hermes → Companions → Generate. The generating socket delivers a token and up to four indexed PNG previews while the request is running. Each live preview accepts up to 4 MiB of encoded data. The final result supplies the completed drafts. |
| Connection diagnostics | Manage Hermes → Gateway shows the number of established chat connections lost during this account session and the ten most recent drops, with local time, connection duration and protocol or network category. |
| Slash text in rooms | The room composer displays a hint for a sendable draft starting with a slash. Sending follows the ordinary room message path. |
| Foldable Kanban | More → Boards keeps the selected lane through a change of posture. A vertical separating hinge fits one column on each side. Swipe by page or select either lane's chip. New task displays its destination before saving. Locked or unknown lanes use To Do. Triage is created directly. Other supported destinations may need a second request. A failed move identifies the created task so it can be moved without creating another copy. |

The Android notification action answers an outstanding approval on its original Gateway. The stock Hermes comparison has the same Dashboard and Gateway declarations as the preceding mainline pin. [Hermes changes](https://github.com/NousResearch/hermes-agent/compare/68a579f098e57b22e4b7d768735af81cd8246059...c700d85c43541e6193a042262a98867c6c7c2d16)

### Android and Gateway verification

On December 1, 2026, integrated source snapshot `a0d525311247` passed all 26 stages. All 417 offline JVM tests, 19 instrumentation tests on API 28, 19 on API 36, 19 device scenarios and 20 live cases across 16 classes passed. The authority fixture delivered and marked a scheduled report across two viewers, enforced a scoped room grant and refused it after revocation. The suite also exercised plugin answer ownership, room takeover, chat reconnect and the Kanban task lifecycle. Gradle check, debug and release builds, and both lint tasks passed. Each lint report contains three warnings and zero errors. Local reports are in `.dev/test-results/20261201-143548-777958/`.

The large-screen device scenario reopened the original secondary task after Android killed its process. Instrumentation delivered a hardware send shortcut to secondary-window content. The book-posture test injected a separating hinge, selected the right-hand column and crossed two posture changes. Physical foldable hardware remains untested. A scripted Gateway streamed candidate PNG data before its generation receipt. A live image-provider run remains unverified.

## What the inventory counts

| Surface | Count | How it was measured |
| --- | ---: | --- |
| Stock Dashboard HTTP | 417 | Registered method/path pairs on the release server with bundled Kanban and Achievements. OpenAPI documents 413 pairs on 358 paths. Normalizing FastAPI path converters leaves four additional registered verbs on the peer proxy. |
| Dashboard WebSockets | 11 | Live FastAPI registrations, including chat, voice, display, relay and plugin transports. |
| Gateway RPC methods | 294 | The release OpenRPC contract declares 265 regular and 54 canonical methods with 25 shared names. Method rows record the dialect. |
| Gateway inbound messages | 80 declared notifications, 1 runtime notification and 16 requests | The authority publishes the additional subscription-overflow signal directly in its fanout. |
| Gateway plugin namespace | 1 | Installed plugins supply the concrete methods at runtime. |
| Standalone API Server | 45 | Independently authenticated operations, including OpenAI-compatible endpoints and native run APIs. The `/p/{profile}` mirrors share their handler with the base route. |
| Main-only additions | 2 | `inbox.list` and `inbox.read` occur on the authority. Talaria shows a version-specific message if the method is unavailable. |

The [inventory](mobile-inventory.tsv) includes Android source evidence and a review column. A route used by several views counts once per service and method. A string or path prefix in Kotlin establishes a reference only. For example, the same `/api/sessions` spelling can reach a different listener, and some REST and RPC operations lead to the same visible result. The table therefore cannot serve as a feature-completion percentage.

The December 1 comparison found identical indexed Dashboard registrations and handler signatures between the release and the main pin then in use. Its OpenRPC diff changed the `skills.reload` declaration, added five inbox schemas and revised nineteen existing schemas. The changed fields include prompt-cache expiry, command retirement and busy-plugin metadata, clarify ownership, notification-clear scope and plugin default platforms. Talaria reads cache deadlines from complete snapshots and live updates, shows retired-command notices before resolving aliases and exposes command metadata in the chat action menu. The chat notice panel applies clear scope, replaces matching notices and observes expiry. The command client attaches a fresh owner token per execution on authority Gateways. A window accepts only its own tagged questions, including when restoring open requests. Older Gateways that omit the owner token expose plugin questions through the ordinary shared chat workflow. The prior source evidence is at the [Hermes Gateway contract](https://github.com/NousResearch/hermes-agent/blob/f6bb70a4f16c30b1bee0fa4599ea749c9832bb3f/apps/shared/src/gateway-contract.openrpc.json).

## Review of the 199 source-evidence rows

The [field review](mobile-field-review.tsv) preserves each original service, method, wire name and evidence group. It records declared inputs, named result fields, an Android implementation, a consumer and the workflow or limitation. The [full inventory](mobile-inventory.tsv) carries the same individual verdicts. A response typed as an open dictionary in FastAPI has no enumerated fields. Gateway rows shared between dialects show standalone fields first and authority fields second, separated by a vertical bar.

| Original evidence | Rows | Changes identified during review |
| --- | ---: | --- |
| Client transport | 82 | Added advanced model, provider credential, MCP, profile, local skill, chat library, Kanban and schedule forms. Cron run, pause, resume and delete target the job’s owning profile. Chat metadata updates use the server’s mutation generation. Chat library can read supported media headers with HEAD. |
| Inbound symbol | 69 | Tool progress, response previews, diffs, subagent telemetry, usage, queue state, notices, question and approval details now reach their owning chat items. Management event updates carry status or refresh the affected screen. |
| Other source reference | 48 | The session information action queries the attached Gateway. A missing method on an older Gateway can use the last session information event. Browser redirects, the Dashboard SPA fallback and host-owned behavior have individual dispositions. |

The menu definitions in the seven management field-operation files can be styled independently of their routes. JSON objects, arrays, booleans and numbers keep their wire types. Secret objects use protected entry. Mutating advanced operations require an explicit submission.

### Verification of these changes

All 199 rows name an executable check. Of the 98 previously backed only by source, 29 now cite a live Dashboard or Gateway workflow and 69 cite a deterministic protocol fixture. Across all 199 rows the totals are 61 live, 117 wire and 21 request-construction tests counted by row. Some tests exercise several related routes. The browser catch-all row checks an authenticated HTML response. The provider sign-in fixture starts and polls a synthetic flow. The display installer fixture supplies a synthetic answer on its original socket. Physical fold geometry, third-party OAuth consent and image quality with a real generation backend require their respective hardware or service. [Individual test references](mobile-field-review.tsv)

On the stock release Dashboard, the profile test created a temporary bot, changed its question timeout, read the new value and confirmed that the default profile retained its original value. The scheduling test changed a disposable job’s name and grace period through the advanced form’s operation, read both back and fetched the bounded run list. On a supported authority Gateway, the inbox test ran a scheduled job, expanded the delivered report and checked the full text before changing its read state from another login.

The Android instrumentation checks the notification’s remote input, authentication requirement and app-lock behavior. A socket test sends the text on the selected chat after attaching. A separate device test reopens the stored report preference, collapses an individual report and verifies that the default remains expanded.

The integrated Android source snapshot `ae0f6e742b81` passed all 26 stages on 2026-12-01. The run passed 406 JVM cases, 15 instrumentation cases on API 28, 15 on API 36 and 15 device scenarios in total. All 19 live cases across 16 classes ran, including inbox delivery, peer grants, plugin-question ownership and standalone room takeover. Debug, release and test APK builds, Gradle check and release lint passed. Debug and release lint each reported three warnings and zero errors. The full report and supplemental checks are recorded in `.dev/test-results/20261201-123620-468835/`.

Two earlier runs reached the sign-in confirmation on small emulator displays and timed out before finding Continue. The confirmation now opens fully expanded, and test swipes use the actual display dimensions. A separate 720 × 1280 device run verified the sign-in and transcript before the complete rerun.

The isolated commit source `1282687a8dba` ran the same suite without the working tree’s other UI edits. It passed 399 JVM cases, 12 instrumentation cases on each emulator, 15 device scenarios and 19 live cases in 16 classes. The first run passed 25 of 26 stages. On API 28, the old WebView showed the diagram fallback before its source text appeared in the accessibility tree. The test now waits for the original diagram statement. All three cases in the stage passed with the same APK on rerun. The original result, retry log and combined stage results are in `.dev/test-results/20261201-125538-295671/`.

## Field-level Dashboard and Gateway coverage

| Workflow | Android behavior and verification |
| --- | --- |
| Subscription overflow and journal truncation | An open chat reattaches when its own subscription receives `session.replay_gap`. If `session.events.since` returns `snapshot_required`, the client restores the durable transcript, pending prompts, queue, replay epoch and sequence from a fresh snapshot. A scripted socket test delivers an overflow without disconnecting and resumes with a lower sequence number in a new epoch. |
| Partially answered clarification | A batch in the chat shows saved choices, free text and skipped questions from `open_requests[].params.answers`. The user can revise a saved answer or skip or save one question. A final submission sends only edits so the Gateway can combine them with locks from any viewer. Skipping the whole batch keeps saved answers and reports cancellation. The final lock or an expired receipt closes the card. |
| Plugin cards | A chat renders the plugin and card IDs, directive name, attributes and visible text. REST hydration reads `display_metadata.plugin_card` and `display_text`. Live and stored copies share an identity. Directive attributes render as plain text. |
| Tool output risk | The matching tool call shows its ID, risk level, findings and redaction status. A risk arriving before the start event stays with the same call through completion. The stock event supplies the risk details for the live view. |
| Background tasks, side questions and reference models | Result cards identify the task and show the original side question when present. Reference cards show the model label, one-based position, total and text when supplied. Older payloads with fewer fields still display their result. |
| Scheduled-run inbox | Manage Hermes → Chat library → Scheduled-run inbox shows the server's unread total for its scanned window, each run's delivery time in the device locale, activity state and preview. Open a conversation, change its read state or request more items up to the server limit of 200. The live test reads the delivered row and changes its read state from two viewers. |

The authority emits the overflow marker outside the declared notification list. Its emitter and the durable plugin-card projection are recorded in the [session event stream](https://github.com/NousResearch/hermes-agent/blob/68a579f098e57b22e4b7d768735af81cd8246059/gateway/session_events.py) and [completion-note writer](https://github.com/NousResearch/hermes-agent/blob/68a579f098e57b22e4b7d768735af81cd8246059/gateway/session_completion_notes.py).

## Room management recheck

### Official API scope

On 2026-12-01 the release fixture registered 417 HTTP method/path pairs and 11 WebSockets. Across 45 mainline commits since the previous review, the Gateway OpenRPC document is byte-identical, the indexed Dashboard registrations are unchanged, and the separate API Server route table still has 45 entries. The backend migration response gained `commands.webapp`. Talaria's migration result tree displays returned keys, including this command. Hermes also changed server behavior for background process lookup, cron outcomes and Kanban watchers. These use existing transports. The comparison pins the release separately from the [official mainline changes](https://github.com/NousResearch/hermes-agent/compare/231f45b0325be2a7aed91a69711ba6873cef64cd...68a579f098e57b22e4b7d768735af81cd8246059).

| Room operation | Android behavior and observed evidence |
| --- | --- |
| Discover controls | Manage Hermes → Rooms calls `groups.capabilities` using the dashboard and profile bound to the screen. The room list opens when advertised. Until discovery succeeds only discovery is selectable. Reading capabilities again replaces the menu. Grant issuance also respects a disabled local RoomLink, while registration needs a running home driver. An Android menu test checks that an authority offering registration does not show promotion. |
| Execute a remote member | The two main Gateways on `326bc6ea` advertised 19 methods each. The home registered the lender grant, then the normal Android room connection addressed `@reviewer`. A separate model endpoint on the lender supplied its distinctive reply. A newly authenticated viewer rebuilt the Android room transcript and found exactly one member reply with the same event ID, author and text. The lender revoked the grant and registration was refused. |
| Manual replica takeover | Two independently stored v0.23.5 standalone Dashboards each advertised replication, replica state, promotion and demotion. A real log page was delivered twice to the replica. The test stopped the original container before promotion. At the next epoch, the new authority preserved the original events verbatim, appended one claim and accepted the next write at the next sequence. After restart and explicit demotion, the old host rejected a valid message with `authority_conflict` and `admitted=false`. Both logs stayed unchanged after that attempted write. |
| Deployment boundary | Both scenarios used separate installations on one physical machine. Automated leader election, an uncontrolled network partition and mobile roaming between physical hosts need their own environments. In the normal Rooms UI promotion and demotion depend on the server method list. Log-page replication itself is infrastructure exercised by the test harness. |

### Android workflows from the field review

The field review covers 82 client transport references, 69 inbound symbols and 48 other source references. All 199 have an individual workflow, the declared fields and named Android consumers. The expanded mapping verified 450 stable route contracts at the time. [Individual field review](mobile-field-review.tsv) · [Row-level inventory](mobile-inventory.tsv)

| User workflow | Android behavior |
| --- | --- |
| Reply from an ordinary completion notification | Reply accepts text in the Android notification and resumes the originating chat on its dashboard and profile. A one-use Android action submits the reply and follows its completion. App lock suppresses the action and is checked again after attaching. Mark read remains available. |
| Question timeout | Manage Hermes → Profiles shows a numeric question timeout when the schema advertises `agent.clarify_timeout`. Saving changes the selected profile’s timeout in seconds, including zero, with a partial config update. |
| Scheduled report presentation | Manage Hermes → Chat library → Scheduled-run inbox includes a persistent default expansion switch. An inbox report loads its full body on expansion without changing its read state. Recognized scheduled reports in Bot Chat use the same preference and can be collapsed individually. They are recognized in two stock shapes (`chat/ScheduledReport.kt`): a `deliver: bot-chat` turn (`[Cronjob "<name>" output — …]`, which the bot then answers) and a stock mirrored delivery (`[Cron delivery: <name>]`). Each card keeps the stored time, so the day heading comes before it. |

### Test results

The commit source snapshot `54ad9e9d7324` passed all 26 stages on the first run. It passed 392 offline JVM tests, 11 instrumentation cases on each of API 28 and 36, 15 device scenarios across the two emulators, and 19 live cases in 16 classes. All selected cases ran. The run built debug, release and instrumentation APKs. Gradle check and release lint also passed. The full run recorded three debug lint warnings and the separate release check recorded two warnings, with zero errors. The local report is `.dev/test-results/20261201-111816-522883/summary.json`.

The integrated working tree passed 23 of 26 stages on its first run. Two attachment assertions failed while the transcript changes were being edited. With the updated assertions, all 397 offline cases passed. The API 36 emulator stopped responding during instrumentation. A cold boot and reinstall of the same test APK produced 14 passing cases, matching the 14 that passed on API 28. Both emulators also passed their 15 device scenarios in total. A group attachment test timed out while its model awaited a tool approval. A separate rerun passed both group cases, including the next discussion round. For the original results and reruns, see `.dev/test-results/20261201-104810-925978/{summary.json,unit-recheck.json,instrumentation-api36-reinstalled.log}` and `.dev/test-results/20261201-113540-932312/summary.json`.

## Android workflow details

| Workflow | Android behavior |
| --- | --- |
| Category continuity | Assignments follow the latest Hermes continuation in the same profile. Independent branches remain separate. |
| Attachment drag and drop | Drop a file onto the composer. The app waits for preparation and uses the Webapp or standalone Dashboard attachment budget. |
| Preview tools | The focused sandbox supports typing, key events, annotations and local fragment history. Clicks and inputs require user confirmation. Web addresses open in the browser. |
| Combined Dashboard inbox | Open the Chats menu with multiple saved dashboards. Filter the signed-in dashboards and see recent personal chats, newest first, across their profiles. Each row opens with its original dashboard, account and profile. |
| Pinned replies | Long-press an assistant reply to pin it or select an excerpt. The chat menu opens its local pins with copy and removal actions. |
| Room attachment drops | Drop Android files on the room composer. Picker and drop share capability checks, file limits and staging. Sending waits for staging to finish. |
| Message actions | Edit and resend restores eligible stored input to the composer after confirmation. Retry checks that the selected reply still belongs to the last eligible user turn before resubmitting. Before rewind, Talaria reads the exact stored prompt for inline JPEG or PNG bytes. When there is no stored copy, it reads the available attachment paths through the same profile. |
| Pins across conversations | Open Pinned replies from Chats or switch to All chats in a transcript. Entries are grouped by the source conversation and profile within the signed-in Dashboard account. Jump to reply loads older pages until it finds the exact stored row. The completion receipt links live pins to committed rows. Interim segments are matched only within that turn's committed rows when the match is unique. When no row identity is available, Find original reply lets the user review stored candidates and explicitly link one. |
| Combined inbox history and management | Search titles and messages across selected Dashboards and profiles. Show 30 matches at a time. When the combined query reaches its cap, Talaria searches that profile's personal chat sources individually and merges the matches. Load older chat pages using independent offsets, or open the source Files or Providers from a row menu. These screens keep the source account and profile without switching the active Dashboard. |
| Chat timeline | From the chat menu, page through human prompts with the stock timeline cursor. A selected prompt loads its history page and scrolls to its exact row. Dashboards without the route show the prompts already loaded. |
| Quoted replies | In a sent private-chat message, Find quoted reply looks for matching earlier stored assistant messages in that chat. The reader chooses among matches using the full reply, preceding prompt and timestamp. The text sent to Hermes stays in Markdown. |

## Chat, speech, settings and tablet follow-up

| Android entry point | Behavior |
| --- | --- |
| Room chat → Search or a message's Quote menu | Searches loaded room history and can fetch earlier pages. A quote review only offers rows before the quote. Selecting a candidate jumps to its exact event. |
| Chats → Running, Needs approval or Waiting for input | Polls `session.active_list` while the list is resumed. The scoped Gateway's stored ID or the legacy runtime's matching stored ID and start time identifies the conversation. A read-only `approval.pending` probe marks a row as Needs approval when a pending approval is confirmed. Other waits and unavailable probes keep Waiting for input. |
| Chats and Bots → List previews | Visible rows read a short tail through the stock `/api/sessions/{id}/messages` route in the owning profile. The Dashboard preview stays available if the read fails or the tail has no visible text. |
| Chats or Combined chats → Search result | Opens in-chat Find with the matching words the server marked, when present. Hermes returns hits by session and may lack a durable message ID. Combined search can narrow by Dashboard, profile or chat source when a source reaches the search cap. Search older history scans the capped sources through the paginated chat and message APIs. Ordinary Chats offers the same scan scoped to its current Dashboard account and profile. |
| Chat → Edit and resend or Retry reply | Attached photos and files can be inspected before rewind. The same bytes shown in review go into the draft or retry. Files with no stored original still depend on the current bytes at their path. |
| Chat and room replies → Read aloud | The active playback offers pause, resume, stop and speed. Settings → General offers automatic reading of new replies in the open chat, off by default. Group playback queues new member messages on the room's Dashboard. Recording and calls take priority. |
| Voice → Active conversation | Mute controls the app's microphone input. Android 12 and later offer communication outputs Android reports, including available Bluetooth devices. Older Android offers its speaker toggle. The app clears the route when the conversation closes. [Android routing APIs](https://developer.android.com/develop/connectivity/telecom/voip-app/api-updates) |
| Settings and model pickers | Find a settings row by its localized name and jump to it. The model picker searches names and providers and keeps favorites, successfully used model/provider pairs and hidden models per Dashboard, account and profile on this device. |
| Schedules → Job details | Run history handles loading, empty and error states. Non-chat runs expand the script output preview supplied by the server. Chat-backed runs open under the job's profile. |
| Wide chat workspace | Drag the divider when two panes share a display or either divider when three fit. A separating hinge keeps pane boundaries at the hinge. |

Debug and instrumentation APK builds passed with 510 JVM tests passing, 23 skipped and zero Lint issues. The API 28 and 36 emulators each passed six focused checks, including the selected reply's speaker action, provider-aware model search and a local WebRTC offer. A network-isolated Hermes v0.23.5 container served the bounded message tail and script-only run preview. Bluetooth routing, real provider audio and physical foldable behavior still need their respective devices or services.

An isolated Hermes v0.23.5 fixture indexed 100 of 125 matching conversations. The paginated reads exposed the other 25 and included a separate title-only conversation. Mock Gateway checks verify that the waiting indicator relies on a confirmed approval receipt and leaves unrelated sessions alone. On both API 28 and 36, the emulators exercised mute and speaker routing, synthetic PCM pause and resume, a WebRTC offer and simulated tabletop and book postures. Bluetooth hardware and provider-backed speech still require those devices and services.

## Remaining mobile workflows

| Workflow | Current Android behavior |
| --- | --- |
| Message actions on media | Inline JPEG and PNG are recovered when the original prompt provides them. Other attachments need readable paths and space in the composer. A changed file at a path, unsupported media, and a deleted original with no readable copy cannot be recovered losslessly. |
| Standalone Dashboard rewind | The older Dashboard accepts a count through `/undo`. Talaria rereads the snapshot immediately before issuing it. The protocol provides no revision fence for a concurrent write in that interval. The authority Gateway uses revision and generation checks. |
| Pin navigation | A pin with a durable message key can jump to its original reply. Pins without identity evidence stay readable until the user links a matching reply in the same chat. Deleted or changed replies may have no matching candidate. |
| Cross-Dashboard search | The stock index returns up to 100 results per source and profile. After a capped query, an explicit older-history scan checks titles, IDs and visible messages in batches. The scan matches the entered text and preserves the indexed results. Each batch is cancellable and failed reads can be retried. Index ranking, prefix matching and visibility still follow the server's indexed search. |

## Remaining differences and verification boundaries

| Surface | Android behavior or deployment requirement |
| --- | --- |
| Desktop and host | Bot screen provides the remote framebuffer and supported control operations. The host terminal requires Webapp access. Desktop window inspection, renderer automation, desktop skins and host operating-system permission prompts stay with the desktop application. |
| Other services | The standalone API Server requires its own listener and key. Users manage Nous accounts, credits and subscriptions through their Hermes host or the provider. Hermes Rich UI cards require an optional plugin. |
| Equivalent workflows | Android uses the document picker for files, Android resources for language, and authenticated media transfers and speech calls for playback and dictation. Browser leases, chunk-relay transports, channel publishing, CLI automation, worker lifecycle and peer replication remain separate protocols. Chat controls expose individual supported actions. |
| Events and installations | Some events update transient status or tell a management screen that its data can be refreshed. The list of plugin-defined calls and service permissions varies by installation. A literal match in the inventory does not verify a callback's side effects. |
| Release and real hardware | The release Docker fixture supports the legacy chat dialect. A separate pair of main Gateways verified scheduled inbox delivery and the room grant lifecycle. The room recheck covers a remote member turn on the authority Gateways and a manual takeover on standalone Dashboards. Physical multi-host partitions and automatic failover remain outside those fixtures. Hardware-backed voice/display quality, third-party OAuth, peer-to-peer delivery, Git hosting and privileged host changes require the corresponding devices, accounts or services. The test suite exercises representative live paths and deterministic wire fixtures. |

## Earlier release-fixture verification on 2026-12-01

The [repository QA runner](../test-environment.md) passed all 23 stages on the source snapshot. It passed 378 offline JVM tests, 16 instrumentation tests and 15 device-flow cases across API 28 and 36, and 15 live tests across 13 classes on the disposable Dashboard and OIDC fixtures. Live checks included chat request handling, Kanban task creation through deletion, group discussion, profile-scoped management and gateway restart. Debug, release and instrumentation APKs built successfully. Gradle check and release lint also passed. Android Lint reported zero errors, with 3 debug warnings and 2 release warnings. See the deployment boundaries above for provider and authority scenarios.

## Gateway ownership and live verification on 2026-12-01

| Workflow | Evidence |
| --- | --- |
| Cross-chat notices | Two chats can claim one key. The notice survives a withdrawal by one chat and disappears after the last claim or an account clear. Tests cover sessionless broadcasts, profile isolation, duplicate events, dismissal, expiry and a withdrawal replayed on reconnect. |
| Plugin choices | Two WebSocket viewers attach to the same session. Both receive the server request. Only the issuing viewer shows and answers the tagged question. A regular question remains visible in both. The real Gateway plugin returned the value chosen by the initiating Android viewer. Wire tests additionally cover restored requests, command completion and release fallback. |
| Scheduled inbox | The home Gateway created and ran a uniquely named job with inbox delivery. Its saved preview contained the expected reply from a local deterministic model. Two independent native logins toggled and observed the same item's read state. The second installation did not list the item. |
| RoomLink grants | The lender advertised its endpoint and catalog. The home created a room pinned to the lender's installation and capability digest. The lender issued a grant bound to the home, room and member. Registration succeeded before revocation and was refused afterward. |

The two disposable authorities ran the pinned [Hermes main source](https://github.com/NousResearch/hermes-agent/tree/326bc6eabae2c0bdf289fccb41f7b0c443adaf18) with the v0.23.5 container dependencies. Each had its own home, installation identity, account, durable store and API listener. Peer requests used loopback. The Android clients authenticated through the stock Gateway Webapp, which scopes its PKCE cookie name to the Gateway. The scheduler, inbox, native authentication and grant exchange all ran on Hermes. Reproduction instructions are in the [test environment guide](../test-environment.md).

The full suite passed all 25 stages on source snapshot `c650fee32050`. It passed 386 offline JVM tests, 18 instrumentation tests and 15 device scenarios on API 28 and 36, plus 18 live cases across 15 classes. All selected cases ran. Debug, release and instrumentation APK builds, Gradle check and release lint passed. Lint reported zero errors, 3 debug warnings and 2 release warnings.

## Verification of the six field-level changes on 2026-12-01

The isolated commit source passed 391 offline JVM tests, Gradle check, release lint and Android test APK compilation. The integrated working tree included existing UI changes and passed 395 offline JVM tests, 15 device flows, 11 instrumentation cases on each of API 28 and 36, and 18 live cases across 15 classes after the two retries below. Debug and release builds passed. Integrated lint reported zero errors, three debug warnings and two release warnings. The contract checks reproduced 1,002 inventory entries and verified 415 named contracts.

The integrated run recorded 23 of 25 stages passing on the first attempt. On API 36 the existing transcript-details test measured a 37-pixel difference in the collapse button position. Both that case and the full 11-case instrumentation stage passed on the same APK when repeated. A subsequent before/after-idle measurement did not reproduce the shift. The live chat test timed out waiting for a model-generated approval prompt. Its isolated rerun passed, including the required secret-request-and-response check. The scoped inbox and room-grant tests passed on the first attempt.

The local QA reports are under `.dev/test-results/`. Run `20261201-100849-384366` contains the original results and `instrumentation-api36-retry.log`. Run `20261201-102454-365668` contains the live chat retry. The earlier isolated run `20261201-095104-830047` passed all 25 stages on its source snapshot. The [test setup](../test-environment.md) describes the disposable Dashboard, two Gateway installations and emulators.

## Maintaining a fork

Edit the feature’s `*Catalog.kt` and advanced `*FieldOperations.kt` in [management](../../app/src/main/java/me/zerot2/talaria/management) to change which controls it exposes. Each operation defines its translated label, method, route and fields. [ManagementScreen](../../app/src/main/java/me/zerot2/talaria/ui/management/ManagementScreen.kt) renders these definitions. [ChatActionsDialog](../../app/src/main/java/me/zerot2/talaria/ui/transcript/ChatActionsDialog.kt) hosts session-bound actions on the existing chat connection. Forks can change these Compose components and the app theme independently of route serialization. Control labels live in `feature_catalog.xml`, `reviewed_operations.xml` and the other files under `res/values*/`. The [notice panel](../../app/src/main/java/me/zerot2/talaria/ui/transcript/GatewayNoticePanel.kt) and [question card](../../app/src/main/java/me/zerot2/talaria/ui/transcript/RequestCards.kt) can be restyled independently. Notice scope and command ownership are handled in the chat layer.

Capture the registered routes against the pinned QA instance and point the checkers at the corresponding source trees. Use `--write` to refresh the coverage matrix after reviewing an upstream change.

```sh
docker exec --user hermes talaria-qa /opt/hermes/.venv/bin/python -c '
import json
from fastapi.routing import APIRoute, APIWebSocketRoute
from hermes_cli.web_server import app
print(json.dumps({
    "registered": [[m, r.path] for r in app.routes if isinstance(r, APIRoute) for m in sorted(r.methods)],
    "websockets": [r.path for r in app.routes if isinstance(r, APIWebSocketRoute)],
}))' > /tmp/talaria-dashboard-routes.json

docker exec --user hermes talaria-qa /opt/hermes/.venv/bin/python -c '
import json
from hermes_cli.web_server import app
print(json.dumps(app.openapi()))' > /tmp/talaria-dashboard-openapi.json

python3 -B scripts/check-native-api.py --hermes refs/hermes-agent --compare /path/to/hermes-main
```

The route inventory in `mobile-inventory.tsv` is no longer regenerated: it records the December review as it stood.
