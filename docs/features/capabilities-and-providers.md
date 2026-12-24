# Capabilities, providers and helper models

Feature spec. The management screens for what a profile can do (skills,
toolsets, MCP servers, connectors, plugins), which model providers it can use, which helper models
it uses, two additions to the scheduled-task editor, and a read-only profile page.

Server source: `refs/hermes-agent` at `v0.23.5` (commit `a428f534`). Every `file:line` below is
relative to that folder. Route shapes are in `docs/api/04-profiles-models-capabilities.md` and
`docs/api/05-tasks-ops.md`; this file repeats only the fields the app reads or writes, and says
where it found the source to differ (section 10).

**Written as a source reading; built and run on 2026-11-30.** The last section says what running it showed, and where the code differs from the plan.

## 1. What to know first

1. **Everything is REST except connectors and the settings of plugins (3.6).** Stock Hermes serves connectors (apps signed in through
   Nous Portal) only as JSON-RPC on the chat WebSocket. They come last and read-only.
2. **Stock has no "add this key for all profiles" call.** What exists is a fallback: a profile with
   no credential of its own for a provider reads the root profile's credential pool
   (`hermes_cli/auth.py:936`).
   Talaria v1 saves a key for one profile only.
3. **An MCP server cannot be edited without pulling secrets to the phone.** There is no per-server
   edit route. The only edit is "replace the whole server map" (`PUT /api/mcp/servers`), and the
   only way to read the map first is `GET /api/config`, which is not redacted. Talaria does not
   edit; it offers enable/disable, test, sign-in, remove, and add. Hermes 1.0.0 adds one edit that
   needs no secrets, the tool filter (`PUT /api/mcp/servers/{name}/tools`, see 3.4).
4. **Plugin switches ignore `profile`.** Enable, disable, install, update and remove always act on
   the profile the dashboard was started with (`hermes_cli/web_routers/dashboard_ui.py:185-198`),
   while the list is per profile. The app shows the switch only for that profile.
5. **The server enforces the skill security scan.** The install route runs
   `hermes skills install <id> --yes` with no `--force` (`hermes_cli/web_routers/skills.py:101`);
   a blocked skill is refused again at install (`hermes_cli/skills_hub.py:967-972`). A client
   cannot force one through.

## 2. Rules for every screen

### 2.1 Profile

Every screen in this spec is opened **for one named profile** and shows that name in its top bar.

- The API classes take a fixed `profile: String`, not the `() -> String?` the older classes take.
  A request can then never go to another profile because the user switched while it was in flight.
- The name is always sent: `?profile=<name>`, and also `"profile": "<name>"` in a write body when
  the body model has that field (the body wins, `skills.py:440`). `default` is sent too.
- When the user has not chosen a profile, resolve the name once from `GET /api/profiles/active`
  → `current` (`SettingsApi.ownProfile()`). If it is `custom`, send no profile and hide the rows
  that need a name in the path (SOUL.md).
- View models are keyed by profile (`viewModel(key = "caps:$profile")`), as the chat list is.
- An unknown profile answers `404 "Profile '<name>' does not exist."`; show it and go back.
- Scoped requests queue behind one server lock (`hermes_cli/web_server_profiles.py:204`). Loading
  five lists at once is not faster than loading them in turn.

Routes that do **not** follow the profile:

| Route | What it does instead |
|---|---|
| `POST/DELETE /api/dashboard/agent-plugins/...` | Always the dashboard's own profile |
| `GET /api/dashboard/plugins/catalog` | No profile; installed state is the dashboard's own |
| `POST /api/providers/validate`, `.../custom-endpoints/validate` | A probe; nothing is saved |
| `GET /api/profiles/{name}/soul` | Name in the path |
| `DELETE /api/credentials/pool/{provider}/{index}` | `400` without a profile on a multi-profile host (`web_routers/_common.py:65`) |

### 2.2 Secrets

The app never shows a stored key, never logs one, never keeps one.

- **Never call** `POST /api/env/reveal`, `GET /api/config` or `GET /api/config/raw` from these
  screens. `GET /api/config` returns the config with `${VAR}` references filled in
  (`web_routers/config_env.py:82`, `:454`) and no redaction.
- **Do not decode preview fields.** `redacted_value` (`/api/env`), `token_preview` (OAuth status,
  credential pool), `api_key_preview` (custom endpoints) and MCP `env` values are left out of the
  Kotlin models. `HermesJson` ignores unknown keys, so they never enter app memory as fields. The
  UI says "Set" or "Not set".
- **A typed key lives in one text field.** `remember`, not `rememberSaveable` (saved state is
  written to disk). Password keyboard, hidden by default, `FLAG_SECURE` on the window while the
  form is open. It is never a navigation argument, never in `DiskCache`, never in a view-model
  field that outlives the form. Clear it when the save succeeds or the form closes.
- **No disk cache for these screens** in v1.
- **A `422` on a request that carried a key shows a fixed message**, not the body. FastAPI's
  validation errors can echo the submitted input, and `Reply.detail()` prints a non-string
  `detail` whole.
- The app has no HTTP logging today; keep it that way.
- The server refuses a redacted preview sent back as a value (`400`, `_common.py:172`). The app
  never has one to send.

### 2.3 Slow calls

`DashboardApi` reads for 20 s by default. These need the patient client (add `getSlow`; `postSlow` exists):

| Call | How long | Source |
|---|---|---|
| `GET /api/skills/hub/search` | up to 30 s | `skills.py:217` |
| `GET /api/skills/hub/scan` | allow 90 s | `skills.py:283` |
| `GET /api/skills/hub/updates` | allow 120 s | `skills.py:124` |
| `POST /api/mcp/servers/{name}/test?refresh=true` | allow 120 s | `mcp.py`, `test_mcp_server` |
| `POST /api/mcp/servers/{name}/auth` | waits up to 30 s for the sign-in URL | `mcp.py:306` |
| `GET /api/providers/oauth/.../poll?wait=` | long-poll, cap 25 s; use `wait=15` | `oauth.py:921` |

**Background actions.** Skill install/uninstall/update, some MCP catalog installs and a toolset's
first-time setup return at once with `{"ok": true, "pid": int, "name": "<action>"}`
(`_common.py:135`). Poll `GET /api/actions/{name}/status?lines=40` (`web_routers/actions.py:419`)
every 2 s until `running` is false. Answer: `{name, running, exit_code, pid, lines}`.

- Show the last lines while it runs. The job runs on the host and goes on if the user leaves.
- When it ends, **re-read the list** to learn the outcome. Do not rely on `exit_code` alone.
- Action names for one skill or one MCP entry are registered in server memory only
  (`web_server_profiles.py:388`, `mcp.py:90`). After a dashboard restart the status route answers
  `404 "Unknown action"`. Treat that as "finished, outcome unknown" and re-read the list.

### 2.4 Errors

- Errors are `{"detail": "..."}`. `Reply.failure()` already carries the text; show it as written.
  Server messages name the variable, never the key.
- Config writes can answer `403` (locked by an administrator), `409` (lost a write race: re-read
  and let the user retry), `413`.
- `200` with `ok: false` is used by several routes (model confirm, MCP test, validation probes).
  Read the body, not only the status.

## 3. Capabilities

One screen with tabs: **Skills · Tools · Servers · Plugins** (and later **Apps**).

### 3.1 Skills

*Sees:* skills grouped by `category`, each with a switch, a provenance label and a lock mark.
Tap for the SKILL.md, rendered as Markdown.

| Do | Call | Source |
|---|---|---|
| List | `GET /api/skills` → a bare array of `{name, description, category, enabled, locked, usage, provenance}`; `provenance` is `hub`, `bundled`, `external` or `agent` | `skills.py:360` |
| Read | `GET /api/skills/content?name=` → `{name, content, path}`; `404` | `skills.py:453` |
| Switch | `PUT /api/skills/toggle` `{name, enabled, profile}` → `{ok, name, enabled}` | `skills.py:435` |

The switch does not check the name: a wrong name is stored as disabled and answers `200`. Send
only names from the list. It applies to chats started afterwards.

### 3.2 Skills hub

*Sees:* a "Browse" page: featured skills, a search box, the official catalog by category. A skill
page shows its SKILL.md, file list, source, trust level, and the scan result before any Install button.

| Do | Call | Source |
|---|---|---|
| Sources, featured, installed | `GET /api/skills/hub/sources` → `{sources: [{id, label, searchable, rate_limited?, available?}], index_available, featured: [HubSkill], installed: {identifier: {name, trust_level, scan_verdict}}}` | `skills.py:165` |
| Official catalog | `GET /api/skills/hub/official` → `{skills: [HubSkill + {category, installed}]}` | `skills.py:141` |
| Search | `GET /api/skills/hub/search?q=&source=all&limit=20` → `{results, source_counts, timed_out, installed}` | `skills.py:203` |
| Preview | `GET /api/skills/hub/preview?identifier=` → `HubSkill + {skill_md, files}` | `skills.py:245` |
| Scan | `GET /api/skills/hub/scan?identifier=` → `{verdict, summary, policy, policy_reason, findings: [{severity, category, file, line, description}], severity_counts, tier1}` | `skills.py:283` |
| Install | `POST /api/skills/hub/install` `{identifier, profile}` → background action | `skills.py:96` |
| Uninstall | `POST /api/skills/hub/uninstall` `{name, profile}` → background action | `skills.py:106` |
| Updates | `GET /api/skills/hub/updates`; `POST /api/skills/hub/update` | `skills.py:124`, `:116` |

`HubSkill` = `{name, description, source, identifier, trust_level, repo, tags}` (`skills.py:76`).

The scan and the install:

- `policy` is `allow`, `ask` or `block`. It comes from trust level × verdict
  (`tools/skills_guard.py:35-42`): a `community` skill with a `caution` verdict is blocked.
- The app always runs the scan first and shows verdict, counts and findings. **Install is offered
  only for `allow`.** For anything else it shows `policy_reason` and says the skill can only be
  installed on the host with the CLI.
- The server scans again during install and refuses what is not allowed. `--yes` only skips the
  y/N prompt (`skills_hub.py:981`). So the app's check is a courtesy, not the guard.
- Debounce search by 400 ms. `timed_out` names sources that did not answer; say so.
- `502` means the hub could not be reached from the host.

### 3.3 Tools

*Sees:* toolsets with a switch, a "needs setup" mark when `configured` is false, and the tool
names inside each (read-only).

| Do | Call | Source |
|---|---|---|
| List | `GET /api/tools/toolsets` → a bare array of `{name, label, description, platform, platform_label, enabled, configured, tools: [string]}` | `tools.py:224` |
| Switch | `PUT /api/tools/toolsets/{name}` `{enabled, profile}` → `{ok, name, platform, enabled, post_setup_started}` | `tools.py:274` |
| Setup detail (later) | `GET /api/tools/toolsets/{name}/config` → providers with `env_vars: [{key, prompt, url, is_set}]`, `status` | `tools.py:339` |

- There is **no per-tool switch** in the REST API. Tools are on or off as a toolset.
- Switching on can start an install on the host: `post_setup_started` is then non-null
  (`tools.py:310-336`). Follow the action `tools-post-setup` as in 2.3.
- `400 "Unknown toolset: <name>"`.

### 3.4 MCP servers

*Sees:* servers with transport (`http`/`stdio`), URL or command, auth kind, a switch, and a
"plugin" mark for servers a plugin provides (read-only: every write answers `409`). A server page
has **Test**, **Sign in** (HTTP servers that use OAuth), **Remove**. **Add** opens a form or the catalog. Hermes 1.0 took the built-in MCP catalog out (`GET /api/mcp/catalog` answers with no entries, the install route with 410); the sheet then says so.

**Test** opens a fresh connection to check the server. Talaria passes `refresh=true` so a connected server's cached tools do not stand in for the probe on Hermes 1.0.0.

**Single tools (Hermes 1.0.0).** After a test has listed the tools, each has a switch: on for the
tools the agent gets. The test lists every tool the server offers, the filtered ones too (the
filter applies only when tools are registered for the agent), so the list needs nothing added from
the stored filter. The state of each switch is read from the server's `tools` in the list, with
the server's rules: include wins over exclude, entries are exact names or `fnmatch` patterns. A
change is saved at once and the list is read again. It saves an `exclude` list, which leaves the
other tools and any tool the server adds later as they are, unless the server already has an
`include` list, which is then edited instead. The last tool off an include list leaves an empty
include list, which lets no tool through, as the server reads it. A tool that a pattern in the
list in force decides has a disabled switch and a line saying the pattern is set in the server's
config. A plugin's server works the same: Hermes keeps that choice under `plugins.mcp_tools`.
A refusal with `403` (managed install, administrator-managed key) says the administrator manages
the server's tools; other refusals use the usual error text.

Whether to offer the switches is asked once per test with `{"include": [""]}`: 1.0.0 turns an
empty name down with `400` before it looks at the server or the config, so nothing is written;
0.23.6 answers `405`, which is remembered for the sign-in (`DashboardApi.absentRoutes`), and the
tools are listed as before, without switches or an error.

| Do | Call | Source |
|---|---|---|
| List | `GET /api/mcp/servers` → `{servers: [{name, transport, url, command, args, auth, enabled, tools, source, plugin}]}` (`env` is not decoded) | `mcp.py:94`, `web_server_mcp.py:84` |
| Test | `POST /api/mcp/servers/{name}/test?refresh=true` → `{ok: true, tools: [{name, description}], prompts?, resources?}` or `{ok: false, error, tools: []}`; `404` | `mcp.py`, `test_mcp_server` |
| Switch | `PUT /api/mcp/servers/{name}/enabled` `{enabled, profile}` | `mcp.py:371` |
| Single tools (1.0.0) | `PUT /api/mcp/servers/{name}/tools` `{include \| exclude, profile}` → `{ok, name, tools}`; `400`, `403`, `404`; 0.23.6 `405` | `mcp.py`, `set_mcp_server_tools`; `mcp_config.py`, `save_mcp_server_tools_filter` |
| Add | `POST /api/mcp/servers` `{name, url \| command, args, env, auth, bearer_token, profile}` → the server row; `400` with the reason, `409` name taken | `mcp.py:110`, `web_server_mcp.py:17` |
| Remove | `DELETE /api/mcp/servers/{name}` → `{ok}`; `404`, `409` | `mcp.py:183` |
| Catalog | `GET /api/mcp/catalog` → `{entries: [{name, description, transport, auth_type, required_env: [{name, prompt, required}], command, args, url, needs_install, installed, enabled, ...}], diagnostics}` | `mcp.py:439` |
| Catalog install | `POST /api/mcp/catalog/install` `{name, env, enable, profile}` → `{ok, name, background: false}` or `{..., background: true, action}` | `mcp.py:471` |
| Sign in | `POST /api/mcp/servers/{name}/auth` → `{flow_id, server_name, status, authorization_url, error}` | `mcp.py:254` |
| Sign-in status | `GET /api/mcp/oauth/flows/{flow_id}?profile=` → the same plus `tools`; `404` expired | `mcp.py:312` |
| Cancel sign-in | `DELETE /api/mcp/oauth/flows/{flow_id}?profile=` | `mcp.py:324` |

Add rules (checked by the server): exactly one of `url` or `command`; `args` and `env` only with
`command`; `auth` is `none`, `oauth` or `header`; `bearer_token` is required with `header` and
refused otherwise; it is stored in the profile's `.env`, not in `config.yaml`.

Sign-in flow:

1. `POST .../auth` (patient client). `409` = a flow for this server is already running; `429` =
   eight flows pending; `400` = a stdio or header-auth server.
2. Open `authorization_url` in a Custom Tab. Hold `SignInWaitService` as the dashboard sign-in does.
3. The provider sends the browser to the **dashboard's** callback,
   `/api/mcp/oauth/callback/{server}` (`mcp.py:67-80`, `:338`). The phone's browser must reach the
   dashboard at its public URL, or else at the address the app uses.
4. Poll the flow every 2 s until `status` is `approved` or `error`. Flows expire after 15 minutes.
5. On leaving the page before the end, cancel the flow, or the next attempt answers `409`.

Poll and cancel send the profile the flow was started for. Hermes 1.0.0 finds a flow only under
that profile and otherwise looks under its own: the poll answers `404` and the cancel answers
`{ok: true, status: "expired"}` without stopping the flow. 0.23.6 finds flows by id alone and
ignores the parameter.

If a provider refuses the dashboard's callback address, there is a second stock path over
JSON-RPC, `mcp.servers.oauth.start` with `client_redirect_uri` (`tui_gateway/methods_tools.py:1616`):
the client hosts a loopback listener and relays the code. `BrowserSignIn` already has that
listener. Build it only if step 3 fails in practice.

The list carries no connection state. `Test` is the only REST way to see it, and it connects for
real. A cached state exists over JSON-RPC (`mcp.servers.status`, `methods_tools.py:1482`); optional.

### 3.5 Connectors (apps through Nous Portal)

Stock has them, as JSON-RPC only: `connectors.list`, `connectors.catalog`, `connectors.accounts`,
`connectors.connect`, `connectors.operation.status`, `connectors.accounts.rename/remove`,
`connectors.policy.get/set`, `connectors.tools` (`tui_gateway/methods_connectors.py:280-343`,
`methods_connectors_account.py:51-232`). They work only when the host's connector gate is open
(`tools/connectors/gateway/config.py:84`); otherwise every call answers error `4031`
`CONNECTORS_UNAVAILABLE`.

v1: an **Apps** tab that is read-only and appears only when the gate is open.

- `connectors.catalog` → `{connectors: [{slug, name, description, category, logo_url}]}`.
- `connectors.accounts` → `{accounts: [{connection_id, connector, status, label, alias, active, disabled}]}`.
- Error `4032` `NEEDS_NOUS_AUTH`: show "Sign in to Nous Portal" and link to Providers.
- **Do not call** `connectors.tools`, `rename`, `remove` or `policy.set` in v1: they may create a
  Nous guest identity on the host as a side effect (`methods_connectors_account.py:19`, `:55`).
- Connecting an app (a browser hand-off driven by `connection.update` events) is a later item.

Transport: one short-lived `GatewaySocket`, as the Bots screen opens for `profiles.list`.

### 3.6 Plugins

*Sees:* installed plugins with version, source and status (`enabled`, `disabled`, `inactive`); a
"Catalog" list that is read-only.

| Do | Call | Source |
|---|---|---|
| List | `GET /api/dashboard/plugins/hub` → `{plugins: [{name, version, description, source, runtime_status, can_remove, auth_required, auth_command, ...}], providers: {...}}` | `dashboard_ui.py:132`, `web_server_dashboard.py:885` |
| Catalog | `GET /api/dashboard/plugins/catalog` → `{entries: [{...entry, sha_short, capability_summary, installed, update_available, runtime_status}], removed: [{name, repo, reason, date}], generated_at}` | `dashboard_ui.py:161`, `plugins_cmd_catalog.py:929` |
| Enable / disable | `POST /api/dashboard/agent-plugins/{name}/enable` or `/disable`, no body → `{ok, name, unchanged, ...}`; `400` with the reason | `dashboard_ui.py:271`, `:278` |

- Installed plugins are listed before the bundled ones (`source: "bundled"`), each group in the
  order the server gives.
- The switch is shown **only when the screen's profile is the dashboard's own** (`current`). For
  any other profile the list is read-only with one line saying why.
- Enabling loads the plugin's code into the running server at once (`plugins_cmd.py:1061-1065`).
  Confirm before enabling.
- Disabling only changes the config: the answer has `restart_required: true`, and the row says that
  the gateway has to be restarted.
- The on/off settings an enabled plugin declares (`config_schema`) are switches under its row, read
  and written with the gateway call `plugins.manage` (`list`, `settings`). The call follows
  `profile`, so they can be switched for every profile. The REST rows have no `key`: the two lists
  are matched by the plugin's folder (`path`, `install_dir`). A Hermes without the call (`-32601`)
  shows none.
- A name may contain `/`. Encode each segment; do not use `pathSegment()` on the whole name.

### 3.7 Phone or desktop

| Operation | Phone | Why |
|---|---|---|
| Read every list, read SKILL.md, hub preview and scan | yes | Read-only |
| Skill on/off, toolset on/off, MCP server on/off | yes | One switch, undone by the same switch |
| Install a hub skill with `policy: allow`; uninstall (confirm) | yes | The server re-scans; uninstall names one skill |
| Install a skill the scan does not allow | no | Needs `--force` on the host; the API has no such flag |
| Write or edit a SKILL.md, lock a skill | no (v1) | Long text; a typo changes what the agent does |
| MCP: test, sign in, remove (confirm), add by URL, catalog install | yes | Short forms; secrets go one way |
| MCP: add by command | yes, behind a confirm that shows the full command line; no `env` editor | It makes the host run that command. `env` values are passed into the server entry as typed (`web_server_mcp.py:65`); use the catalog, which sends secrets to `.env` (`mcp.py:505-510`) |
| MCP: pick single tools | yes, on Hermes 1.0.0, after a test | One switch per tool, undone by the same switch; no secrets involved |
| MCP: edit a server | no | Needs the unredacted server map (1.3) |
| Toolset keys, provider choice, terminal backend | no (v1) | Changes where commands run and how tools are paid for |
| Plugin enable/disable on the dashboard's own profile | yes, with a confirm | Loads code, but code already installed |
| Plugin install, update, remove | no | Fetches third-party code into the server; has a consent and scan dialogue (`consent_required`, `scan_blocked`, `force`) that needs careful reading |
| Connect or remove a connector account, connector policy | no (v1) | Side effects on the Nous account |

## 4. Model providers

*Sees:* a "Providers" page for the profile. Connected providers first, each with what connects it
(API key, account, custom endpoint) and a quota line when the server has one. Then "Add": API key,
sign in with an account, custom endpoint.

### 4.1 What is connected

| Read | Fields used | Source |
|---|---|---|
| `GET /api/model/options?explicit_only=true` | `providers[].slug`, `name`, `is_user_defined`, `total_models`, `limit`, `usage`, `plan_usage` | `models.py:161`, `inventory.py:211` |
| `GET /api/env` | per variable: `is_set`, `category`, `provider`, `provider_label`, `provider_primary`, `description`, `url` | `config_env.py:283` |
| `GET /api/providers/oauth` | `providers[]`: `id`, `name`, `flow`, `cli_command`, `disconnectable`, `status.logged_in`, `status.source_label`, `status.expires_at` | `oauth.py:718` |
| `GET /api/providers/custom-endpoints` | `endpoints[]`: `id`, `name`, `base_url`, `model`, `models`, `has_api_key`, `is_current` | `config_env.py:847`, `:475` |
| `GET /api/credentials/pool` | per provider: number of entries, `label`, `auth_type`, `last_status` | `ops.py:365` |

Group the `/api/env` rows whose `category` is `provider` by `provider`; the row with
`provider_primary` is the "API key" field of that provider.

### 4.2 API key

1. The user picks a provider and types the key.
2. Optional check: `POST /api/providers/validate` `{key: "<ENV_VAR>", value}` → `{ok, reachable, message}`
   (`config_env.py:1125`). Only four variables have a live probe (`config_env.py:383-388`);
   `{ok: true, reachable: false, message: ""}` means "cannot be checked", not "bad". Never block on it.
3. Save: `PUT /api/env` `{key, value, profile, provider_setup: true}` → `{ok, key, config_updates}`
   (`config_env.py:352`). `400` for a refused variable name or a locked key.
4. Remove: `DELETE /api/env` **with a JSON body** `{key, profile}` (`config_env.py:1194`). `404`
   when not set. Confirm first. `DashboardApi.delete` cannot send a body today.

**For all profiles.** Not in v1. The stock mechanism is `POST /api/credentials/pool?profile=default`
`{provider, api_key, label}` (`ops.py:394`): a profile with no entry of its own for that provider
then falls back to the root pool (`auth.py:936-959`). It does not reach a profile that already has
a key, and making it do so means deleting pool rows by index in several profiles
(`ops.py:456`; indexes shift after each delete). Build it only after UNVERIFIED 1 is settled, as
"add to the default profile", with the limits stated in the UI.

A removed key keeps working in a server that read it at start-up until that server restarts
(`docs/api/README.md`). Say so after a removal.

### 4.3 Provider account sign-in

As 04 describes: `POST /api/providers/oauth/{id}/start` (`oauth.py:841`) → show `user_code`, open
`verification_url` in the browser → `GET .../poll/{session_id}?wait=15` (`oauth.py:921`) until
`status` is `approved`, `denied`, `expired` or `error` → on leaving, `DELETE
/api/providers/oauth/sessions/{session_id}` (`oauth.py:975`). Disconnect: `DELETE
/api/providers/oauth/{id}` (`oauth.py:774`), with a confirm.

- A row with `flow: "external"` cannot be started from a client (`oauth.py:852`). Show its
  `cli_command` as text to run on the host.
- A session belongs to the profile it was started with; a poll with another profile answers `400`.
  Sessions live in server memory for 15 minutes: after a dashboard restart the poll answers `404`.
- `504` on start: the provider did not answer; offer retry.
- For a provider that advertises `flow: "pkce"`, `/start` returns `auth_url`. Tap to open it in a browser. A remote Hermes host can receive the callback value through `/submit` from the protected Android dialog. The app keeps polling the profile-bound session and refreshes the provider list after approval.
- A provider advertising `split_sign_out` offers two confirmed actions, local sign-out (`mode=sign_out`) and grant revocation (`mode=disconnect`). Either can name an optional `sub`. When the provider fails to revoke a grant after removing the local credentials, the receipt may offer a provider connections page.
Configure the Nous provider on the Hermes host. Models the host makes available appear in Talaria's model picker. Use Hermes or the provider's own account tools for credits, subscriptions, billing and trial enrollment.

### 4.4 Custom OpenAI-compatible endpoint

Form: name, base URL, key (optional), default model.

1. `POST /api/providers/custom-endpoints/validate` `{name, base_url, model, api_key}` → always `200`:
   `{ok, reachable, message, models, resolved_base_url?}` (`config_env.py:980`). The **server**
   makes the probe: `localhost` in the URL means the Hermes host, not the phone. Say so under the field.
2. Offer `models` as the model choices. Save `resolved_base_url` when present.
3. `POST /api/providers/custom-endpoints` `{id: "", name, base_url, model, api_key, discover_models: true, make_default: false}`
   → `{ok, id, endpoints, current}` (`config_env.py:860`). The key goes to `.env`.
4. `DELETE /api/providers/custom-endpoints/{id}` (`config_env.py:948`), with a confirm.
5. `POST .../{id}/activate?profile=` (`config_env.py:894`) makes it the profile's default: the same
   in Hermes 0.23.6 and 1.0.0, it rewrites the profile's `model` setting (provider, model, base URL,
   key) and answers `{ok, provider, model}`; `404` for an unknown endpoint, `400` for one without a
   base URL or model. Tapping an endpoint under Providers opens its details with **Use as default
   model** (not offered for the endpoint in use, marked by the list's `is_current`, or one without a
   model). No confirmation, as on the web client: it is undone by choosing another model. The
   Models page reads the profile's model again when it comes back into view.

`ok: false` with `reachable: true` is a warning (bad key, no models): allow saving anyway.

### 4.5 Provider usage limits

There is no quota route. The model list carries it, per provider row (`GET /api/model/options`):

| Field | Meaning | Source |
|---|---|---|
| `limit` | `{scope: "account", resets_at}` or `{scope: "models", models: {id: resets_at}}`: the credentials are rate-limited now | `inventory.py:243-273` |
| `usage` | `{windows: [{label, used_percent, resets_at, scope}]}`, or `{accounts: [{id, label, windows, state, resets_at}]}` for a pool of several accounts | `inventory.py:293-340` |

The quota line uses cached, optional provider usage windows and rate limits. A later read can
report windows that were missing on the first read. Nous plan and balance information belongs to
the provider account on the host.

### 4.6 The 400 that explains a missing key

Saving a default model for a profile that lacks the provider's key answers `400` with a message
naming the missing variable (seen live, `docs/api/README.md`). Today the model sheet shows the
text. Add one action under it: **Add key**, which opens 4.2 for *that sheet's* profile. This is
the main reason the provider page must take a profile argument: a bot's chat sheet belongs to the
bot's profile, not to the profile in use.

### 4.7 Phone or desktop

| Operation | Phone | Why |
|---|---|---|
| See providers, quota, key set / not set | yes | Read-only; no key material shown |
| Add or replace a key for this profile; remove (confirm) | yes | One field, one profile |
| Account sign-in, disconnect (confirm) | yes | The server holds the tokens |
| Custom endpoint add, remove (confirm) | yes | Checked by the server before saving |
| Custom endpoint as the default model | yes | One profile setting, undone by picking another model |
| Key for all profiles; pool rows add or delete | no (v1) | No atomic call; index-based deletes across profiles (4.2) |
| Local models (`/api/local-models/*`) | no | Downloads and runs models on the host |

## 5. Helper models

Hermes uses side models for chat titles, compaction, vision, approvals and more. Each is a "slot".

*Sees:* "Helper models" page: one row per slot with a plain name ("Chat titles", "Compaction",
"Pictures"), and "Automatic" or the pinned provider and model. Tap for the model sheet plus an
"Automatic" choice. A "Reset all" action.

| Do | Call | Source |
|---|---|---|
| Read | `GET /api/model/auxiliary` → `{tasks: [{task, provider, model, base_url, reasoning_effort, local_endpoint, label?, hint?, plugin?, inherit_from?, effective?}], main: {provider, model}}` | `models.py:242` |
| Pin one slot | `POST /api/model/set` `{scope: "auxiliary", task: "<slot>", provider, model, profile}` → `{ok, scope, tasks, provider, model}` | `models.py:400`, `web_server_config.py:771` |
| Back to automatic | the same with `provider: "auto"`, `model: ""`, `reasoning_effort: null` | `web_server_config.py:802-846` |
| Reset all | `{scope: "auxiliary", task: "__reset__", provider: "", model: "", profile}` → `{ok, scope, reset: true}` | `web_server_config.py:786` |

Built-in slots, in order (`web_server_config.py:444`): `vision`, `compression`, `approval`, `mcp`,
`title_generation`, `review`, `voice_chat`, `triage_specifier`, `kanban_decomposer`,
`profile_describer`, `curator`. Plugin slots follow and carry their own `label` and `hint`.
`provider: "auto"` means the slot is not pinned.

Traps:

- **An empty `task` writes every slot** (`web_server_config.py:802`). The API method takes a
  non-empty slot name and refuses a blank one before sending.
- `provider` and `model` must be present in every body, also for a reset; they have no defaults
  in the request model (`web_models.py:122-124`). Leaving one out is a `422`.
- The expensive-model confirmation applies here too (`models.py:424`): handle `ok: false` +
  `confirm_required` exactly as the main model sheet does.
- **A helper pin is not checked against the profile's keys.** Offer only providers from
  `GET /api/model/options?explicit_only=true`.
- After a main-model change the answer lists `stale_aux`: slots still pinned to another provider.
  `ModelSetResult` drops it today. Decode it and show "N helper models still use <provider>" with
  a link to this page.
- `400 "unknown auxiliary task: <slot>"`; `503 "Restart required: ..."` after a Hermes update.

All of it is fine on a phone. A slot's own `base_url` and `api_key` are left to the desktop.

## 6. Scheduled tasks

The editor gains three fields: **Model**, **Thinking level**, **Deliver to**.

| Do | Call | Source |
|---|---|---|
| Targets | `GET /api/cron/delivery-targets` → `{targets: [{id, name, home_target_set, home_env_var}]}` | `cron.py:798`, `cron/scheduler_delivery.py:587` |
| Pin a model | `PUT /api/cron/jobs/{id}` `{"updates": {"model": "<id>", "provider": "<slug>", "base_url": ""}}` | `cron.py:824`, `:58` |
| Follow the profile again | `{"updates": {"model": "", "provider": "", "base_url": ""}}` (empty becomes null) | `cron/jobs.py:1988` |
| Thinking level | `{"updates": {"reasoning_effort": "<level>"}}`; `""` clears it; a bad level is `400` | `cron/jobs.py:1695` |
| Deliver | `{"updates": {"deliver": "<id>[,<id>...]"}}`; empty becomes `local` | `cron.py:58` |

- **Create accepts `model`, `provider`, `base_url` and `deliver`, but not `reasoning_effort`**
  (`web_models.py:331-358`). With a thinking level chosen, create first, then send one `PUT`.
- The first target is always `local` ("save only"). Then one per connected messaging platform,
  then `bot-chat:<profile>` for each profile on the host (`scheduler_delivery.py:610-618`). A
  platform with `home_target_set: false` has no home channel: show it disabled, with `home_env_var`
  as the hint. If the read fails server-side, only `local` comes back.
- A stored `deliver` can hold values the picker does not list (`origin`, an explicit channel).
  Keep an unlisted value as its own checked row; never rewrite it on save unless the user changed it.
- A job can pin any level from the full ladder (`cron/jobs.py:1813`). The editor hides the field
  when `capabilities[model].reasoning` is false, unless the job already has a level to show.
- `{"updates": {"pinned": true}}` copies the current main model onto the job, but only when the
  job has none (`cron/jobs.py:1997-1999`). The app does not need it; it sends the pair.
- **Profile.** With no profile chosen, the list is every profile's jobs (`profile` defaults to
  `all`). The editor must read model options and delivery targets for **the job's own profile**.
  `CronJob` needs `profile`, `model`, `provider`, `reasoning_effort` and `deliver`.
- Everything here is fine on a phone. Scripts, `no_agent`, `workdir`, `context_from` and
  per-job toolsets stay on the desktop: they name host paths.

## 7. About this profile (read-only)

One page, three cards.

| Card | Call | Shows | Source |
|---|---|---|---|
| Personality | `GET /api/profiles/{name}/soul` → `{content, exists}` | SOUL.md as Markdown; "No SOUL.md" when `exists` is false | `profiles.py:927` |
| Memory | `GET /api/memory` → `{active, providers: [{name, description, available, configured, status}], builtin_files: {memory, user}}` | Active backend (`""` = built-in), each backend's status, sizes of MEMORY.md and USER.md | `ops.py:516`, `web_server_memory.py:335` |
| Model | `GET /api/model/info` → `{model, provider, effective_context_length, auto_context_length, config_context_length, capabilities: {supports_tools, supports_vision, supports_reasoning, context_window, max_output_tokens}}` | Model, provider, context window, what it supports | `models.py:113` |

- `/api/model/info` can take 5 s (a bounded probe) and answers zeros and `{}` when it does not
  know; show "unknown", not 0. It is a public route but send the token anyway.
- No REST route returns the memory text. The Files screen can open the files.
- Editing SOUL.md, switching the memory backend and `POST /api/memory/reset` are not offered.
  Reset deletes the profile's memory files and cannot be undone.

## 8. Where it lands in the code

| Piece | Where |
|---|---|
| `DashboardApi` | Add `getSlow`, and a `delete` that takes a JSON body (for `DELETE /api/env`) |
| `capabilities/CapabilitiesApi.kt` (new) | Skills, hub, toolsets, MCP, plugins, `actionStatus(name)`. Constructor `(api, profile: String)` |
| `providers/ProvidersApi.kt` (new) | `/api/env`, `/api/providers/*`, `/api/credentials/pool` (read). Same constructor |
| `chat/SettingsApi.kt` | `auxiliaryModels()`, `setAuxiliaryModel(task, ...)`, `resetAuxiliaryModels()`, `modelInfo()`, `soul(name)`, `memoryStatus()`; `ModelProvider` gains `limit`, `usage`, `planUsage`; `ModelSetResult` gains `staleAux` |
| `ops/OpsApi.kt` | `deliveryTargets(profile)`, `CronJob` gains five fields, `createCronJob`/`updateCronJob` take model, level and deliver |
| Connectors | A small `capabilities/Connectors.kt` that opens a `GatewaySocket`, like `bots/Bots.kt` |
| `ui/capabilities/`, `ui/providers/` (new) | Screens and view models. Move `LoadingViewModel`, `LoadingList`, `BackBar` out of `ui/more` into a shared file first |
| `ui/TalariaApp.kt` | Routes, each carrying `profile`: `CapabilitiesRoute`, `SkillRoute(name)`, `SkillHubRoute`, `HubSkillRoute(identifier)`, `McpServerRoute(name)`, `ProvidersRoute`, `ProviderRoute(id)`, `HelperModelsRoute`, `ProfileInfoRoute`. Never a key in a route |
| Entry points | **More**: a "Capabilities" row. **Account**, under the profile and default-model rows: "Providers", "Helper models", "About this profile". **Model sheet**: "Add key" on the missing-key error, and a link to Providers when no provider has models. **Bots** (later): the same pages opened with the bot's profile |
| Strings | `values/` and `values-zh-rTW/` |

The app decodes skill content, hub and catalog responses, model options, profile configuration, SOUL.md and the scheduled job list off the UI thread.

## 9. Tests

**JVM, with `FakeDashboard`.** Its `api` handlers see only the URL, and `Seen` keeps no body. Add
the request body to `Seen` and let a handler be registered per method; the write tests need both.

- Decoding: each list from a body copied from source shapes, including bare arrays and rows with unknown keys.
- Secrets: a `/api/env` answer with `redacted_value` decodes to a model that has no such
  property; an error text built from a `422` on `PUT /api/env` does not contain the typed value.
- Profile: every call of both API classes carries `profile=<name>` in the query, and in the body
  where the model has it; plugin enable does not; `DELETE /api/env` sends a body.
- Helper models: a blank slot name never reaches the server; reset sends `provider` and `model`.
- Model set: `stale_aux` decodes; `confirm_required` works for `scope: "auxiliary"`.
- Background action: running → finished; `404 "Unknown action"` ends the wait and re-reads the list.
- MCP sign-in: `authorization_required` → `approved`; `409` on start; leaving cancels the flow.
- Hub: Install is enabled only for `policy: "allow"`.
- Cron: create with a thinking level sends POST then PUT; an unlisted `deliver` value survives an
  edit of another field; the editor asks for targets with the job's profile.

**Live, against the container** (`LiveCapabilitiesTest`, skipped unless `TALARIA_LIVE_URL` is set,
all writes on the `work` profile and undone at the end):

- Every read decodes: skills, toolsets, MCP servers and catalog, plugins hub and catalog, env,
  provider accounts, custom endpoints, pool, auxiliary, memory, soul, model info, delivery targets.
- Toggle one skill off and on in `work`; `default` is unchanged.
- `PUT` then `DELETE /api/env` for `TALARIA_TEST_KEY` in `work`; `GET` shows `is_set` both ways.
- Add an MCP server by URL pointing at a closed port; `test` answers `ok: false`; remove it.
- Pin `title_generation` in `work`, read it back, set it to automatic.
- A paused job: pin a model, set a level, set `deliver`, read each back, delete the job.
- Settles UNVERIFIED 1: add a pool row for a dummy provider in `default`, list the pool of `work`.
- Behind a second switch (`TALARIA_LIVE_NETWORK=1`), because they reach the internet: hub search,
  scan and install of one official skill, then uninstall.

**Manual, on the emulator:** key form (hidden input, no screenshot, field empty after rotation and
after leaving); account sign-in round trip through Chrome with the app in the background; MCP
sign-in the same way; a long skill install while leaving and re-entering the page; the "Add key"
action from a bot's chat sheet lands on the bot's profile; Traditional Chinese layout of every new page.

## 10. Where the source differs from docs/api

| Doc | It says | Source says |
|---|---|---|
| 05, background actions | Action names include `skills-install`, `skills-uninstall` | Per-skill names `skills-<verb>-<slug>-<hash>` (`web_server_profiles.py:380`), as 04 says; MCP installs use `mcp-install-<slug>-<hash>` (`mcp.py:82`), in neither list. Both are unknown after a restart |
| 04, `POST /api/model/set` | `model` "required for `main`" | `provider` and `model` are required keys in every body (`web_models.py:122-124`) |
| 04, `POST /api/model/set` | `task: ""` "for every slot", as a feature | True, and a hazard for a client (5) |
| 04, MCP | "no connection state" on the list; RPC table omits MCP | REST: correct. JSON-RPC has `mcp.servers.status`, `.set_api_key`, `.oauth.*` (`methods_tools.py:1482-1656`) |
| 04, RPC table | No connector methods | `connectors.*` exist in stock (3.5) |
| 05, agent-plugin routes | Lists them without scope | None takes `profile`; all act on the dashboard's own (`dashboard_ui.py:196`) |
| 05, plugin catalog | Shape `UNVERIFIED` | `{entries, removed, generated_at}` (`plugins_cmd_catalog.py:929-955`); entry fields still open |
| 04, skills hub install | Does not say how the scan applies | Enforced by the server; no force over REST (1.5) |

## 11. Build order

| # | Item | Size |
|---|---|---|
| 1 | `DashboardApi` additions; shared list pieces moved out of `ui/more`; `FakeDashboard` records bodies | S |
| 2 | About this profile (7) | S |
| 3 | Capabilities, read-only: skills + SKILL.md, toolsets, MCP list + Test, plugins list | M |
| 4 | Providers, read-only, with quota lines (4.1, 4.5) | M |
| 5 | Helper models, read then write (5); `stale_aux` hint | M |
| 6 | Scheduled tasks: model, thinking level, deliver (6) | M |
| 7 | Switches: skill, toolset (with setup action), MCP server, plugin on own profile | S |
| 8 | API key add/remove for one profile; "Add key" from the model sheet (4.2, 4.6) | M |
| 9 | Provider account sign-in and disconnect (4.3) | M |
| 10 | Custom endpoints (4.4) | M |
| 11 | MCP add by URL, remove, catalog install, OAuth sign-in (3.4) | L |
| 12 | Skills hub: browse, search, preview, scan, install, uninstall, updates (3.2) | L |
| 13 | Connectors, read-only (3.5) | M |
| 14 | Key for all profiles, only if UNVERIFIED 1 holds | M |

Items 2–6 change nothing risky on the host and can ship one by one. Items 8–12 each need their manual check.

## UNVERIFIED

1. Whether an agent running in another profile really uses a manual credential-pool row of the
   root profile on v0.23.5. `auth.py:936` reads that way; `docs/dev-environment.md` notes that a
   new profile reads keys only from its own `.env` (a different store). Not run.
2. Whether chats opened through the dashboard honour the list a toolset switch writes
   (`platform_toolsets.<platform>`, `cli` for most toolsets: `tools.py:276`, `tools_config.py:136`).
3. The exit code of `hermes skills install --yes` when the scan refuses the skill. The spec does
   not rely on it.
4. Whether `_save_mcp_server` moves stdio `env` values out of `config.yaml`. The route passes them
   in the server entry (`web_server_mcp.py:65`); the writer was not read.
5. Whether OAuth providers behind MCP servers accept the dashboard's callback when the dashboard
   is plain HTTP on a private address (a Tailscale IP). Cannot be known from source.
6. Connectors: the `owner` parameter of `connectors.list` (`tui_gateway/contracts/common.py`, not
   read), the `connectors.connect` / `connection.update` sequence, and whether the gate is open on
   a host with no Nous sign-in.
7. Plugin catalog entry fields (`entry.to_dict()`), and the full result of enable/disable beyond
   `ok`, `name`, `unchanged` (the keys `activate_plugin_now` adds were not read).
8. `GET /api/skills` row keys other than those listed (`find_all_skills` was not read).
9. The values of a toolset provider's `status` (`provider_readiness_status`, not read).
10. When `usage` and `plan_usage` first appear after a server start, and the values of a window's `scope`.
11. Which profile's main model `{"pinned": true}` copies onto a job (`_main_model_pin`, not
    traced). The spec avoids `pinned`.
12. Whether a key saved with `PUT /api/env` is used by an already running chat or gateway without
    a restart. The README records the opposite case only (a deleted key stays in use).
13. Whether this server's `422` bodies echo the submitted input. The rule in 2.2 assumes they can.
14. Whether `mcp.servers.status` reports run-time state for a profile other than the dashboard's
    own (its docstring says only then, or under a multiplexer).
15. Every response shape in sections 3 to 7 is read from source and not exercised, except the ones
    04 spot-checked on 2026-11-29: `/api/model/options`, `/api/model/info`, toolsets, skills.

## Settled while building (2026-11-30)

Steps 1 to 13 are built. 20 unit tests (`capabilities/CapabilitiesTest`), a live test against the test
container (`LiveCapabilitiesTest`), and a look at every new screen on the emulator.

**What the server showed**

- Every read in sections 3 to 7 decodes as written `[15]`. Seen in addition: a toolset row has
  `available`; `/api/env` is a map keyed by the variable's name, not a list; a model-info answer
  has `model_family`; the memory files come as byte counts (`{"memory": 0, "user": 0}`).
- A task comes back with `profile`, `model`, `provider`, `reasoning_effort`, and `deliver` as one
  comma-separated text. A thinking level the server does not know is a `400`.
- Connectors: the gate is open on the test container without any Nous sign-in `[6]`:
  `connectors.catalog` lists 54 apps and `connectors.accounts` none.
- The plugin catalog has 2,694 entries.
- `POST /api/providers/validate` for a variable without a live probe answers
  `{ok: true, reachable: false}`, as the file says.
- Testing an MCP server at an address nothing listens on answers `ok: false` with
  "All connection attempts failed".
- A key set with `PUT /api/env` and removed with `DELETE /api/env` shows in `is_set` both ways. A
  skill switched off in `work` stays on in `default`.

**Where the code differs from the plan**

- **Details are sheets, not routes.** Five routes (`CapabilitiesRoute`, `SkillHubRoute`,
  `ProvidersRoute`, `HelperModelsRoute`, `ProfileInfoRoute`), each carrying the profile. A skill's
  SKILL.md, an MCP server, a hub skill and a provider's key open as sheets and dialogs on them.
- **The profile is settled before anything is asked** (`ForProfile` in `ui/TalariaApp.kt`): the name
  in the route, else the dashboard's own from `/api/profiles/active`; `custom` sends none.
- **`LoadingViewModel`, `LoadingList` and `BackBar` stayed in `ui/more`**, made visible to the
  module instead of moved.
- **The plugin catalog, added later**, is a sheet with a search (`searchPlugins`), read-only. It is
  about 10 MB: read only when opened, with the large-answer client, and decoded off the main thread.
- **Hub updates, added later**: "Updates" on the hub asks every source (up to two minutes), lists what
  has an update and updates all of it as one job on the host. The test container had none to update.
- **A toolset's set-up, added later**: a tap on a toolset opens its services
  (`GET /api/tools/toolsets/{name}/config`), with "Use this" (`.../provider`, after a confirmation that
  says who is billed), its keys (`.../env`) and "Install on the host" (`.../post-setup`). The file left
  this to the desktop; the owner asked for it.
- **Bots, added later** (`bots/BotAdmin.kt`, `ui/bots/BotManage.kt`): made with `POST /api/profiles`
  as a copy of `default`, named through `profiles.configure` with the read-change-write recipe of
  `docs/api/06` (the profile keeps its id; `PATCH /api/profiles/{name}` would stop what runs in it),
  SOUL.md read and replaced over REST, deleted with `DELETE /api/profiles/{name}`. The profile header shows the editable display name and portrait above the stable profile ID.
  The settings card shows the current default model and the first line of the personality. Each pencil
  opens that field’s editor, and the rows with chevrons open the bot’s other profile pages. Run against the container in `LiveBotAdminTest`.
- **Config warnings on a bot's page** (`SettingsApi.configIssues`, Hermes 1.0.0): under the
  profile header, a "Config warnings" group lists what `GET /api/config/issues?profile=` reports
  for the bot's `config.yaml` (the warnings the gateway prints at start), errors first in the error
  colour, warnings in the tertiary colour, each with Hermes's hint. Read again whenever the page
  comes back into view. Nothing shows when the list is empty, on a `503`, on any other failure,
  or on 0.23.6, whose `404 No such API endpoint` is remembered for the sign-in.
- **The task editor sends only what changed** (`ops/CronPins.kt`), which is how a stored `deliver`
  the picker does not list survives a save.
- **A refused request that carried a key or a token** becomes `SecretRefused`, and the screen shows
  a sentence of its own: the server's message is not shown `[13]`.
- **MCP sign-in runs without the waiting service.** The app only polls; if Android freezes it in
  the background, the poll goes on when the app is back, and the flow lives on the server meanwhile.
- **Apps tab**: shown only when the host answers `connectors.catalog`. Catalog and accounts, nothing else.

**Not built**

- (Step 14 was built after all; see below.)
- Writing or locking a skill, editing an MCP server, picking single tools, installing a plugin,
  connecting an app: left to the desktop, as section 3.7 and 4.7 say.

**Step 14, a key for all profiles, added later.** `[1]` holds: `LiveCapabilitiesTest` adds a key by
hand to the pool of `default`, and `work`, which has none of its own for that provider, lists it and
counts the provider among its models. Built as the file said: "For every profile without its own key"
in the key form adds it to the default profile's pool; "Shared keys" on the Providers page lists and
removes them. It does not reach a profile that has its own key, and the page says so. Whether a
running agent picks the shared key up without a restart was not tried.

**Not verified**

- Anything that needs a second party: an account sign-in with a device code, an MCP sign-in through
  a browser `[5]`, a custom endpoint that answers, a toolset whose switch starts a set-up, a real
  quota line `[10]`.
- The hub's search, scan and install: `LiveCapabilitiesTest.browseTheHubAndInstallOneOfficialSkill`
  exists behind `TALARIA_LIVE_NETWORK=1` and was not run.
- Whether a chat honours a toolset switch `[2]`, and whether a saved key is used without a restart `[12]`.
- "Add a key" from a bot's chat sheet landing on the bot's profile, on a device.
- The Traditional Chinese layout of the new screens.
- Plugin enable and disable against the server.


The separate **Settings → Manage Hermes** entry now supports plugin lifecycle, hosted account linking, connector policy, credential vault operations, toolset model selection and terminal backend selection. The [native coverage matrix](../api/native-coverage.md) links their routes and tests.
