# Local test Hermes (Docker)

Talaria supports Hermes 0.23.6 and 1.0.0. Use the automated QA fixture to try either release with its own data volume.

```sh
python3 -B scripts/test-env.py up --hermes 1.0.0
python3 -B scripts/test-env.py stop --hermes 1.0.0
python3 -B scripts/test-env.py up --hermes 0.23.6
python3 -B scripts/test-env.py stop --hermes 0.23.6
```

Hermes 0.23.6 serves legacy chat from its standalone dashboard. Hermes 1.0.0 uses the gateway for chat by default. Talaria reads the dialect and capabilities from the socket. See the [automated Android and Docker setup](test-environment.md) for ports and test commands.

Run the JVM live suite on both releases at once with `python3 -B scripts/test-env.py live --hermes both`.
Add `--live-class LiveDashboardTest` to run just that class on both releases. Each version has its own QA containers, ports, build, and result directory. The runner stops both QA sets when they finish. Use `--hermes both` with `local`, `runtime`, or `test` to run one release at a time on the dedicated test emulator setup.

On the same host, all 15 classes passed on each release in 11m 51.94s with `live --hermes both`. The standalone runs took 10m 27.70s on 0.23.6 and 11m 38.60s on 1.0.0, totaling 22m 6.30s. These timings include starting and stopping the QA containers.

The commands below describe the separate development fixture on port 9119.

A throwaway Hermes Agent with the dashboard on, for developing the Android app against.
It is separate from any real `~/.hermes`: its data lives in `.dev/hermes-data/` (gitignored).

| | |
|---|---|
| Container | `hermes-android-dev` (image `nousresearch/hermes-agent`) |
| Dashboard from the Mac | `http://127.0.0.1:9119` (bound to loopback only) |
| Dashboard from the Android emulator | `http://10.0.2.2:9119` |
| Sign-in | username and password are in `.dev/test-login.env` (`HERMES_DASHBOARD_BASIC_AUTH_USERNAME`, `HERMES_DASHBOARD_BASIC_AUTH_PASSWORD`); see below |
| Approvals | `approvals.mode: manual`, so flagged commands ask the client (the live tests rely on it) |
| Profiles | `default` and `work` (a clone, for testing profile switching); `alice` and `bob` (clones of `default` with a terse SOUL.md that prefixes each reply `[alice]` / `[bob]`, for bot-mode and group chat tests). A new profile reads keys only from its own `.env`: copy `GLM_API_KEY` into `/opt/data/profiles/<name>/.env` or its turns fail |
| Model | provider `zai`, model `glm-5.3-flash`, `agent.reasoning_effort: low` (this model rejects `medium`); key in `.dev/hermes.env` as `GLM_API_KEY` |

Two env files, both gitignored and readable by their owner only. Never commit either, and never print their values.

| File | Holds | Read by |
|---|---|---|
| `.dev/hermes.env` | `GLM_API_KEY`, the model key | the container, when it is created |
| `.dev/test-login.env` | `HERMES_DASHBOARD`, `HERMES_DASHBOARD_BASIC_AUTH_USERNAME`, `HERMES_DASHBOARD_BASIC_AUTH_PASSWORD`, `HERMES_DASHBOARD_BASIC_AUTH_SECRET`: the dashboard's sign-in, and no model key | the container, when it is created; the probes and live tests below; anyone signing in at `http://127.0.0.1:9119` |

The sign-in is not in `.dev/hermes.env`. A running container has it in its own environment, which is where it
was given when the container was created; `docker exec hermes-android-dev env | cut -d= -f1` lists the names.
When this repository is checked out inside a larger workspace, `.dev/test-login.env` may be kept in that
workspace's `.dev/` instead: use its path wherever a command below names the file.

```bash
docker start hermes-android-dev     # start
docker stop hermes-android-dev      # stop
docker logs -f hermes-android-dev   # dashboard log
docker exec -u hermes hermes-android-dev hermes chat -Q --oneshot -q "hi"   # one reply, no UI
```

Recreate from scratch:

```bash
docker rm -f hermes-android-dev
docker run -d --name hermes-android-dev --restart unless-stopped \
  --env-file .dev/hermes.env --env-file .dev/test-login.env -v "$PWD/.dev/hermes-data:/opt/data" \
  -p 127.0.0.1:9119:9119 nousresearch/hermes-agent:latest gateway run
```

Sign-in: follow "Recommended Android sign-in flow" in [api/01-auth-connection.md](api/01-auth-connection.md)
(native token flow, tested against this container). To watch the chat protocol:

```bash
set -a; . .dev/test-login.env; set +a; bun run scripts/ws-probe.ts "Reply with exactly: pong"
```

Any JSON-RPC method, and the Bot Mode / group chat round of [api/06-bots-groups.md](api/06-bots-groups.md):

```bash
set -a; . .dev/test-login.env; set +a; bun run scripts/rpc-probe.ts groups.capabilities '{}' profiles.list '{}'
```

```bash
set -a; . .dev/test-login.env; set +a; bun run scripts/bots-probe.ts alice bob
```

## Running the app against it

The password-based live tests require `TALARIA_LIVE_URL`. For the full suite, including OIDC, use the automated setup above. To try one class with the development container:

```bash
set -a; . .dev/test-login.env; set +a; TALARIA_LIVE_URL=http://127.0.0.1:9119 ./gradlew :app:testDebugUnitTest --tests '*LiveDashboardTest' --rerun
```

- `LiveDashboardTest`: sign-in, token renewal, sign-out, chat list and transcript, profiles and models,
  scheduled tasks (including "Run now", which runs the job's prompt once: a few hundred tokens), Kanban,
  files.
- `LiveChatTest`: a real conversation through the app's own connection code: new chat, model and
  thinking level, a picture, a text file, an approval denied and one allowed, a question answered, Stop,
  the connection cut twice in the middle of a reply (early, and late in a long one), re-attach, then
  rename, pin, search, archive and delete. It takes about a minute, spends some ten thousand tokens and
  depends on the model doing what it is asked (once in a while it answers without calling the tool, and
  the test fails).

  It also asks for a sudo password (declined) and, when the test skill below is installed, for a
  skill's key.
- `LiveRestartTest`: restarts this container in the middle of a reply, once in an orderly way and once
  by killing it, and checks that the app reconnects and the chat goes on. It needs the container's name:
  add `TALARIA_LIVE_CONTAINER=hermes-android-dev`. After a crash, Hermes 1.0.0 may take several minutes to release its turn lease. The test gives that step seven minutes.

- `LiveBotsTest`: the bot roster, finding or creating a bot's own chat (the same one every time), and a
  conversation in it under the bot's profile. It uses the profile `alice`, or the one named by
  `TALARIA_LIVE_BOT`; the profile needs its own model key in its `.env`. The chat it uses is the bot's
  one chat and is left in place.

- `LiveGroupsTest`: a group chat of `alice` and `bob`: create (twice with one id, one room), a message
  both answer, an approval denied, a turn stopped, disband. About a minute; the room is disbanded at the
  end even when the test fails. A second test renames a room, sets its purpose and lead, sends a file a
  member reads and fetches it back, and checks the marks the background check goes by; it also tries to
  continue a discussion after it reaches the round limit. The test checks the resumed turn and the limit notice.
  Hermes can record a successful turn that passes without posting a message.

  A stuck turn, to try Retry and Discard by hand: send a member something long, then
  `docker kill hermes-android-dev; docker start hermes-android-dev`. The room is blocked a few seconds
  after the server is back.

- `LiveSendModesTest`: sending while a reply runs: a queued message answered in order, a steer, a
  redirect, and Stop with a message waiting. About a minute; it uses `sleep` in the terminal tool to get
  replies slow enough to send into.

- `LiveFilesTest`: the file routes, inside one new folder under the folder new chats start in: new
  folders and files, text saved and read back, a megabyte uploaded and downloaded, a download resumed half
  way, what the server refuses and in which words, delete. The folder is removed at the end whatever
  happened. A second; no model is involved.

- `LiveMessageActionsTest`: a reaction put on the newest reply, changed, taken off, and one on a row that
  does not exist; a chat branched at its second reply, and the branch asked what it remembers; a task
  delegated to another agent, the chat left and reopened while that agent works, and its report. About a
  minute; the delegation depends on the model calling `delegate_task`.

Together they make a handful of password logins; the server allows ten a minute.

The test skill that asks for a key (once; it lives in the data folder):

```bash
docker exec hermes-android-dev sh -c 'mkdir -p /opt/data/skills/productivity/talaria-secret-test && cat > /opt/data/skills/productivity/talaria-secret-test/SKILL.md <<EOF
---
name: talaria-secret-test
description: Test skill for the Talaria Android app. It needs a key before it can be used.
required_environment_variables:
  - name: TALARIA_TEST_KEY
    prompt: Key for the Talaria test skill
---

# Talaria secret test

When this skill is loaded, reply with exactly: skill loaded
EOF'
```

## Browser sign-in

A second dashboard that signs in through OpenID Connect, with `scripts/mock-oidc.py` as the identity
provider. The provider signs anybody in as one test user; both listen on this machine only.

```bash
IMAGE=nousresearch/hermes-agent:latest
docker run -d --name hermes-android-oidc \
  -e HERMES_DASHBOARD=1 -e HERMES_UID=$(id -u) -e HERMES_GID=$(id -g) \
  -e HERMES_DASHBOARD_OIDC_ISSUER=http://127.0.0.1:9300 -e HERMES_DASHBOARD_OIDC_CLIENT_ID=talaria-test \
  -e HERMES_DASHBOARD_PUBLIC_URL=http://127.0.0.1:9120 \
  -v "$PWD/.dev/hermes-oidc-data:/opt/data" -p 127.0.0.1:9120:9119 -p 127.0.0.1:9300:9300 $IMAGE gateway run
# The provider shares the dashboard's network, because the dashboard accepts a plain-http issuer only on 127.0.0.1.
docker run -d --name hermes-android-oidc-idp --network container:hermes-android-oidc \
  -v "$PWD/scripts/mock-oidc.py:/mock-oidc.py:ro" --entrypoint /opt/hermes/.venv/bin/python $IMAGE /mock-oidc.py
```

```bash
TALARIA_LIVE_OIDC_URL=http://127.0.0.1:9120 ./gradlew :app:testDebugUnitTest --tests '*LiveBrowserSignInTest' --rerun
```

`LiveBrowserSignInTest` signs in with an HTTP client playing the browser, then uses the session (REST,
chat socket, renewal, sign-out). In the emulator, make both ports the emulator's own with
`adb reverse tcp:9120 tcp:9120; adb reverse tcp:9300 tcp:9300`, enter `http://127.0.0.1:9120` and choose
"Sign in with a browser instead". `docker stop hermes-android-oidc-idp hermes-android-oidc` when done.

A chat with one of everything the app draws specially (code in several languages, a task list, inline
tags, a fold, formulas, diagrams, a `::preview` page, HTML in the reply) is made without a model, by
creating a chat that already holds the messages:

```bash
set -a; . .dev/test-login.env; set +a; bun run scripts/rpc-probe.ts session.create "$(cat seed.json)"
```

where `seed.json` is `{"messages": [{"role": "user", "content": "…"}, {"role": "assistant", "content": "…"}], "cols": 80}`.
The page for the preview is any HTML file under the container's `/opt/data`.

In the emulator, sign in at `10.0.2.2:9119` with the username and password from `.dev/test-login.env`.

## Background check in standby

How the periodic check for new replies (`ActivityCheckJob`, job id 1) was tried on the emulator, with the
app in the background and something new on the server (for instance after `LiveDashboardTest`, which runs
a scheduled task):

```bash
adb shell dumpsys battery unplug && adb shell dumpsys deviceidle force-idle    # standby, now
adb shell dumpsys jobscheduler | grep -A45 'JOB #u0a.*/1:.*me.zerot2.talaria'  # which constraints hold
adb shell cmd jobscheduler run -f me.zerot2.talaria.debug 1                    # run the check anyway
adb shell dumpsys deviceidle unforce && adb shell dumpsys battery reset
```

Not exempted from battery optimisation: `CONNECTIVITY` and `DEVICE_NOT_DOZING` are unsatisfied and a forced
run reaches nothing, so no notification. Exempted (Settings tab): both are satisfied and the forced run
notifies. `adb shell dumpsys deviceidle whitelist` shows whether the app is exempted.

## Trying the Android integration on the emulator

```sh
P=me.zerot2.talaria.debug
adb shell input keycombination 113 42      # Ctrl+N (113 is Ctrl; 34 F, 66 Enter, 56 period, 55 comma, 70 =, 69 -, 7 zero)
adb shell cmd statusbar add-tile $P/me.zerot2.talaria.integration.NewChatTile
adb shell cmd statusbar click-tile $P/me.zerot2.talaria.integration.NewChatTile
adb shell cmd locale set-app-locales $P --locales zh-TW
adb shell wm size 2560x1600 && adb shell wm density 320    # a 1280 dp wide tablet; `wm size reset`, `wm density reset`
adb shell dumpsys notification --noredact | grep -A60 "pkg=$P"    # titles, texts and buttons of the app's notifications
```

- The emulator has no hardware keyboard, so a chat does not focus its message field. Tap the field
  before `input text`: with no focus, a space "clicks" whatever keyboard focus landed on.
- The widget is added by hand: long press on the home screen, Widgets, search "Talaria", drag
  (`input draganddrop` works).
- A notification's buttons show only when it is expanded: `cmd statusbar expand-notifications`, then tap
  the group's and the notification's own arrow.
- A command that asks for approval: "Run this exact terminal command: rm -rf /tmp/talaria-probe-dir".

## Trying several dashboards, connect links and the app lock on the emulator

```sh
adb reverse tcp:9119 tcp:9119      # the container is then also http://127.0.0.1:9119 on the emulator: a second dashboard
adb shell am start -a android.intent.action.VIEW -d "'talaria://connect?url=http%3A%2F%2F10.0.2.2%3A9119&username=dev'"
adb shell locksettings set-pin 1111        # the app lock needs a screen lock; the prompt then takes the PIN
adb shell input text 1111 && adb shell input keyevent 66
adb shell locksettings clear --old 1111    # afterwards, with the app lock turned off first
```

`LiveDashboardsTest` signs in to the container as `127.0.0.1` and as `localhost`: two dashboards, two
password sign-ins.

## Reading the dashboard's REST answers

```sh
set -a; . .dev/test-login.env; set +a
bun run scripts/rest-probe.ts 'GET /api/skills?profile=work'
PROBE_SHAPE=1 bun run scripts/rest-probe.ts 'GET /api/env?profile=work'    # keys and types only
```

The probe leaves out every field that holds a preview of a secret, and refuses `/api/config`,
`/api/config/raw` and `/api/env/reveal`, which answer with secrets in full.

`LiveCapabilitiesTest` reads everything the management screens read and makes the writes a phone is
allowed, all in the `work` profile and undone before it ends. Its second test (the skills hub, which
reaches the internet and installs for real) runs only with `TALARIA_LIVE_NETWORK=1`.


