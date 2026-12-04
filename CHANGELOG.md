# Changelog

Every change a user would notice is listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.1.0] - 2026-12-04

The first public release.

### Added

- Sign-in with a password, through the dashboard's OIDC provider in the browser, or by a `talaria://connect` link or QR code.
- Several saved dashboards, each with its own session, and extra headers per dashboard for a proxy in front of Hermes.
- Chats with streaming replies, thinking, tool calls, approvals, questions from the agent, and requests for a sudo password or a secret.
- Messages sent while a reply runs: queued, steered or redirected.
- Pictures and files in both directions, slash commands, reactions, branching, usage and context compression.
- A file too large for a chat message can go to the Hermes host instead, after you agree, with its path in the message.
- Markdown with syntax colours, KaTeX formulas, Mermaid diagrams and HTML pages the agent makes, each shut off from the network.
- Bots, group chats of two to six bots, and the Voice tab for talking with a bot hands-free.
- Files on the Hermes host, scheduled tasks, Kanban boards, and skills, tools, MCP servers, plugins and providers for each profile.
- Reply notifications you can answer, background checks for new activity, share to Talaria, launcher shortcuts, a widget and a Quick Settings tile.
- App lock, layouts for large screens and foldables, keyboard shortcuts, and an offline copy of recent chats.
- English, Traditional Chinese, Simplified Chinese, Japanese, Korean, Spanish, Portuguese, French, German and Italian.

[Unreleased]: https://github.com/0t2/hermes-talaria-android/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/0t2/hermes-talaria-android/releases/tag/v0.1.0
