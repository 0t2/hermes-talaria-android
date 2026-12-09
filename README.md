<div align="center">

<img src="docs/images/icon.svg" width="72" height="72" alt="">

# Talaria

**Your Hermes Agent, native on Android**

An open-source Android client for the dashboard that ships with [Hermes Agent](https://github.com/NousResearch/hermes-agent).<br>
No extra server: it signs in to the dashboard you already run.

<a href="README.md"><kbd>&nbsp;<b>English</b>&nbsp;</kbd></a>
<a href="docs/README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="docs/README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="docs/README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="docs/README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="docs/README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="docs/README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="docs/README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="docs/README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="docs/README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[Download](#download) · [Changelog](CHANGELOG.md) · [All features](docs/feature-list.md) · [Privacy](docs/privacy-policy.md) · [Guide for AI agents](AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**TL;DR**

- Chat with your Hermes Agent from your phone: streaming replies, tool calls, approvals, pictures and files.
- Bots, group chats, scheduled tasks, Kanban boards and the files on your Hermes host, all in one app.
- It talks only to your own dashboard. No account, no analytics, no server in between.

> [!NOTE]
> Talaria is an unofficial client. It is not made, endorsed or supported by Nous Research.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/chats-dark.png"><img src="docs/images/screenshots/chats.png" width="24%" alt="Chat list with a pinned chat and an unread one"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/chat-dark.png"><img src="docs/images/screenshots/chat.png" width="24%" alt="A reply with a table"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/whiteboard-dark.png"><img src="docs/images/screenshots/whiteboard.png" width="24%" alt="An HTML page the agent made, previewed in the chat"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/group-dark.png"><img src="docs/images/screenshots/group.png" width="24%" alt="A group chat with three bots"></picture>
</p>
<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/bots-dark.png"><img src="docs/images/screenshots/bots.png" width="24%" alt="The Bots tab"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/board-dark.png"><img src="docs/images/screenshots/board.png" width="24%" alt="A Kanban board"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/icons-dark.png"><img src="docs/images/screenshots/icons.png" width="24%" alt="Pictures from the agent as an album"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screenshots/checkout-dark.png"><img src="docs/images/screenshots/checkout.png" width="24%" alt="A bug report the agent wrote from a screenshot"></picture>
</p>

## Features

### Chat

- Replies stream in with Markdown, thinking and tool calls. Stop a reply, or send a message while one runs: queue it, steer the agent, or redirect it.
- Approve tool calls (once, for the chat, always, or deny), answer the agent's questions, and give it a sudo password or a secret when it asks.
- Code blocks with syntax colours, formulas (KaTeX), Mermaid diagrams, task lists, and HTML pages the agent makes, each shut off from the network.
- Pictures and files in both directions, slash commands, reactions, branching from any reply, usage and context compression.
- Chats are searchable and can be pinned, renamed, archived and grouped by project. The last chats stay readable offline.

### Bots and groups

- Every Hermes profile is a bot with its own chats, model and capabilities.
- Group chats: rooms of two to six bots that Hermes runs itself. Talk to all of them or to one by `@name`.
- The Voice screen: talk with a bot hands-free. On-device models tell when you have finished a sentence; Hermes does the hearing and speaking.

### Your Hermes host

- Browse, preview, edit, upload and download files on the computer Hermes runs on.
- Scheduled tasks and Kanban boards: create, edit, pause and run.
- Skills, tools, MCP servers, plugins, providers and models for each profile.

### Android

- Several dashboards, each with its own session. Replies are followed in the background and arrive as notifications you can answer.
- Share to Talaria from any app, launcher shortcuts, a home-screen widget and a Quick Settings tile.
- Sign in with a password, in the browser through your dashboard's OIDC provider, or by scanning a QR code.
- App lock with fingerprint, face or screen lock. Extra headers per dashboard for Cloudflare Access or another proxy.
- Large screens and foldables: two panes, two chats side by side, keyboard shortcuts.
- In English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch and Italiano.

[The full list](docs/feature-list.md) goes into every detail.

## Download

You need Android 9 or later and a Hermes dashboard your phone can reach: on the same network, over [Tailscale](https://tailscale.com), or behind HTTPS.

Talaria supports Hermes 0.23.6 and 1.0.0. The app follows the capabilities your dashboard announces, regardless of the version string it reports.

- **Google Play**: coming soon.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: pick one APK.

| File | For |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Almost every phone and tablet from the last eight years. Pick this if unsure. |
| `talaria-<version>-armeabi-v7a.apk` | Older phones with a 32-bit processor. |
| `talaria-<version>-x86_64.apk` | Emulators and Chromebooks with an Intel or AMD processor. |
| `talaria-<version>-universal.apk` | Any device. Larger, because it carries all of the above. |

The APKs on GitHub and the app on Google Play are signed with the same key, so you can switch between them without losing your sign-in.

## Getting started

**TL;DR:** start the dashboard on your Hermes host, type its address into Talaria, sign in. Or give [the prompt below](#let-your-hermes-set-it-up) to your Hermes: it works out which address your phone can reach and hands you a link to tap.

1. On your Hermes host, start the dashboard: `hermes dashboard` (port 9119 by default). Set up your profiles, models and provider accounts there first.
2. In Talaria, enter the dashboard's address, such as `http://100.64.0.1:9119` on a tailnet, and sign in.
3. Not sure of the address? "Need help connecting?" in the app writes a prompt to give Hermes, which can then hand you a `talaria://connect` link or QR code.

### Real-time notifications (optional)

**TL;DR:** Talaria notifies you without any setup, a few minutes late. For notifications within seconds, install the [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) plugin on Hermes and the [ntfy](https://ntfy.sh) app on the phone, then turn on Settings, Notifications, Real-time notifications.

No Google service is involved. The push goes through the public `ntfy.sh`, or through an ntfy server of your own, such as one inside your tailnet. The plugin's README has both, with a worked example and a prompt for your Hermes.

### Let your Hermes set it up

**TL;DR:** paste this into a chat with your Hermes, in the dashboard or a terminal. It checks your setup, recommends how your phone should reach it, and gives you a link that opens Talaria with the address filled in.

```text
Help me connect the Talaria Android app to this Hermes. Read the README at
https://github.com/0t2/hermes-talaria-android first ("Getting started"), then work
through the steps below. Ask me before anything that changes this machine outside Hermes.

1. Check, and tell me what you found:
   - your Hermes version, and whether you run on the host or inside a Docker container;
   - whether the dashboard is running, on which address and port (9119 by default),
     and whether a sign-in is set up for it;
   - whether the gateway's Webapp is on (`webapp.enabled`) and on which port. The
     inbox of scheduled reports is served there, not by the dashboard;
   - this machine's addresses: on the local network, on a tailnet (`tailscale status`),
     and behind a reverse proxy with HTTPS if one runs here.

2. Recommend how my phone should reach Hermes, in two or three sentences that name
   what you found in step 1, and wait for my answer:
   - Tailscale: the machine's tailnet address. Recommend it when this machine is on a
     tailnet; ask whether my phone is on the same one. It works away from home.
   - The same Wi-Fi: the machine's local address. Recommend it when there is no
     Tailscale and I only use the app at home. It is plain http.
   - HTTPS on a domain of my own: recommend it when a reverse proxy with a certificate
     already runs here.
   Never suggest opening the port to the internet without sign-in and HTTPS.

3. Once I have chosen, make sure the address answers from this machine, then give me:
   - the address to type into Talaria;
   - the same as a link I can tap on the phone:
     talaria://connect?url=<the address, URL-encoded>&username=<my user name>
     Never put a password in the link.

4. Tell me that Talaria notifies me a few minutes late without any further setup, and
   ask whether I want notifications within seconds. If I do, follow the prompt in the
   README at https://github.com/0t2/hermes-talaria-notify.
```

### Where new chats start

New chats, and the file browser when it opens, start in the folder set by `terminal.cwd` in the profile's `config.yaml`. That file is `~/.hermes/config.yaml` for the default profile and `~/.hermes/profiles/<name>/config.yaml` for the others. Set it to a full path that exists, such as `cwd: /Users/you/hermes`, then restart the dashboard.

The folder you start `hermes dashboard` from does not decide this, because the dashboard reads the setting directly. With `cwd: .` or no setting, the default profile starts in your home folder and the other profiles start in their own profile folder. Chats you already have keep their folder.

## Build from source

You need JDK 21 and Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Before opening a pull request with code changes, test on both Hermes versions with `python3 -B scripts/test-env.py test --hermes both`. To run just the live suite on both versions, use `python3 -B scripts/test-env.py live --hermes both`.

Use only the newest supported Hermes release, currently 1.0.0, when taking screenshots for this README.

For a signed release, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in `keystore.properties` at the repository root (it is ignored by git), then:

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[How the code is put together](docs/architecture.md) · [Feature and source map](docs/features/README.md) · [Hermes API notes](docs/api/README.md) · [Automated tests](docs/test-environment.md) · [Customize a fork's UI](docs/fork-ui.md)

## Status

Talaria does what it set out to do, so it is in maintenance mode: bug fixes and changes in Hermes come first, and new features are unlikely. Bug reports are welcome in [Issues](https://github.com/0t2/hermes-talaria-android/issues). For a feature, a fork is the quickest way, and the [fork UI guide](docs/fork-ui.md) shows where to start.

## Acknowledgements

Talaria is inspired by [hermes-conduit](https://github.com/kaishi00/hermes-conduit), the iOS client by kaishi00, and built from scratch against the native Hermes API. It is named after the winged sandals of Hermes. [Hermes Agent](https://github.com/NousResearch/hermes-agent) is by Nous Research.

## License

[MIT](LICENSE), as [hermes-conduit](https://github.com/kaishi00/hermes-conduit) is. The third-party components bundled in the app keep their own licences, listed in [app/licenses/](app/licenses/) and under Settings → About in the app.
