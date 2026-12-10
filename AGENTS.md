# Working on Talaria

Talaria is a native Kotlin, Jetpack Compose and Material 3 client for the stock Hermes Agent dashboard. The Android app is the single Gradle module, `:app`.

## Working agreements

- Write code, comments and commit messages in English. Follow the language of any document you edit.
- Report which checks you ran and what still needs a device or a Hermes server to verify.
- Keep credentials in the ignored local test environment. Never print or commit the contents of `.dev/hermes.env`, a keystore or `keystore.properties`. Keep `local.properties`, build outputs and macOS `._*` metadata out of changes.
- Add a line under `Unreleased` in [CHANGELOG.md](CHANGELOG.md) for every change a user would notice.
- Update the tests that cover what you change in the same change: JVM tests, `androidTest` instrumentation tests and the device tests in `scripts/test-device.py`. A test that looks for a label or screen you removed or renamed must follow it.
- Take README screenshots only on the newest supported Hermes version, currently 1.0.0.

## Finding the right code

Kotlin sources live under `app/src/main/java/me/zerot2/talaria/`. Start with the package for the behavior you are changing.

| Area | Entry points |
| --- | --- |
| Startup, navigation and screens | `TalariaApplication.kt` wires dependencies in `AppContainer`. `MainActivity.kt` hosts Compose. `ui/TalariaApp.kt` hosts navigation. Destinations in `ui/navigation/` create feature ViewModels. |
| UI style and reusable layouts | `ui/theme/AppStyle.kt` defines fork defaults. `ui/components/` contains shared bars, list rows and avatars. [Fork UI guide](docs/fork-ui.md) |
| Sign-in and network requests | `auth/Dashboards.kt` manages saved dashboards. `auth/Dashboard.kt` builds each dashboard's clients. `auth/Session.kt` handles tokens and `net/DashboardApi.kt` handles authenticated REST calls. |
| Chat history and streaming | `chat/ChatApi.kt` reads stored messages. `chat/Transcript.kt` and `chat/LiveTranscript.kt` interpret stored rows and live events. `chat/ChatConnection.kt` handles reconnect and replay over `gateway/GatewaySocket.kt`. |
| Dashboard features | `bots/` and `groups/` handle bots and rooms. `ops/` handles files, schedules and boards. `capabilities/` and `providers/` manage profile settings. |
| Android integration | `notify/` handles reply watching and background checks. `integration/` handles incoming links, shares, shortcuts and widgets. `security/AppLock.kt` governs locking. |

For user-visible changes, check the relevant feature's implementation notes and update the string resources when adding or changing UI text. English in `values/` is the source; the app also ships `de`, `es`, `fr`, `it`, `ja`, `ko`, `pt-BR`, `zh-CN` and `zh-TW`, and each needs the new string too. [Feature index](docs/features/README.md) · [English strings](app/src/main/res/values/strings.xml)

## Behavior to preserve

- **Dashboard isolation.** Obtain authenticated clients from the relevant `Dashboard`. Background work looks up its dashboard by ID even if the user has switched dashboards. Extra headers travel only to the configured HTTPS host and port. Preserve the saved session when a proxy refuses a request.
- **Chat recovery.** REST history is authoritative. WebSocket events supply the live part of a reply. On reconnect, reconcile the two through `ChatConnection` so a partially stored reply appears once. Keep chat and room ViewModels keyed by content so a notification opens the intended conversation.
- **Profile selection.** Bind management calls to the profile selected when the screen opens. Follow `ForProfile` in `ui/navigation/ProfileDestinations.kt` when adding a management screen.
- **External input and secrets.** Links and shares can open a screen and prefill a draft. Sending requires a user action. On the Voice screen that action is starting the conversation: what is heard until it ends is sent, and what the agent then asks to be allowed is still answered by hand. Only the in-app QR scanner may supply a connect-link password. For secret-entry forms, use `remember` and apply `SECURE_DIALOG` or `SECURE_SHEET` to the window containing the field.

For protocol changes, check the route or event in the API notes, including the index's observations from a running server. The ignored checkouts under `refs/`, when present, are read-only references. `hermes-agent` supplies the server implementation. [API notes](docs/api/README.md)

Talaria supports Hermes 0.23.6 and 1.0.0. Choose app behavior from the fields and capabilities the server announces. Never use a version string to select behavior.

## Building and testing

Run the Gradle wrapper from the repository root with JDK 21 and Android SDK Platform 37.2. Java source and target compatibility are set to 17. Check SDK settings in [app/build.gradle.kts](app/build.gradle.kts) and dependency versions in [the version catalog](gradle/libs.versions.toml).

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

To judge speed, build `./gradlew :app:assembleFast`: it is built as the release is (R8, not debuggable) but named and signed as the debug app, so it installs over the debug app and keeps its sign-in. A debug build scrolls far worse than the app really does.

For a focused check, run `./gradlew :app:testDebugUnitTest --tests '*ChatConnectionTest'`, substituting the affected test class. JVM tests under `app/src/test/java/` include `FakeDashboard` and `FakeGateway` for testing REST and streaming behavior locally.

Use two tiers of testing for code changes.

- **While developing.** Run the unit tests and `python3 -B scripts/test-env.py live --hermes both`. The two-version live suite takes about 12 minutes. For a narrow change, use `--live-class` to run only the relevant live classes.
- **Before opening a PR.** Check what you changed on both Hermes versions, on an emulator or with the live classes that cover it, and say in the PR what you ran and what you did not. The full suite, `python3 -B scripts/test-env.py test --hermes both`, runs both versions together and takes about half an hour: run it when the maintainer asks for it, and ask first if you think a change needs it. If code changes after a full run, repeat at least the fast tier.

The test-environment script provisions two dedicated emulators, a disposable Hermes dashboard for each version, and a local OIDC fixture. The full suite builds the APKs, runs Lint, and exercises both the Android client and Hermes. Several live tests modify data or restart the server.

Results are written under `.dev/test-results/`. The development dashboard uses port 9119. [Automated test setup](docs/test-environment.md) · [Development environment](docs/dev-environment.md)
