<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**你的 Hermes Agent，原生运行在 Android 上**

一款开源的 Android 客户端，对接 [Hermes Agent](https://github.com/NousResearch/hermes-agent) 自带的控制台。<br>
无需额外部署服务器：直接登录你已经在运行的控制台。

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;<b>简体中文</b>&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[下载](#download) · [更新日志](../CHANGELOG.md) · [全部功能](feature-list.md) · [AI agent 指南](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**一句话概括**

- 在手机上和你的 Hermes Agent 对话：流式回复、工具调用、审批、图片和文件。
- 机器人、群聊、定时任务、Kanban 看板，以及 Hermes 主机上的文件，全都在一个应用里。
- 只和你自己的控制台通信。无需账号，没有数据统计，中间也没有任何服务器。

> [!NOTE]
> Talaria 是非官方客户端，并非由 Nous Research 开发、认可或提供支持。

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/chats-dark.png"><img src="images/screenshots/chats.png" width="24%" alt="Chat list with a pinned chat and an unread one"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/chat-dark.png"><img src="images/screenshots/chat.png" width="24%" alt="A reply with a table"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/whiteboard-dark.png"><img src="images/screenshots/whiteboard.png" width="24%" alt="An HTML page the agent made, previewed in the chat"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/group-dark.png"><img src="images/screenshots/group.png" width="24%" alt="A group chat with three bots"></picture>
</p>
<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/bots-dark.png"><img src="images/screenshots/bots.png" width="24%" alt="The Bots tab"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/board-dark.png"><img src="images/screenshots/board.png" width="24%" alt="A Kanban board"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/icons-dark.png"><img src="images/screenshots/icons.png" width="24%" alt="Pictures from the agent as an album"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screenshots/checkout-dark.png"><img src="images/screenshots/checkout.png" width="24%" alt="A bug report the agent wrote from a screenshot"></picture>
</p>

## 功能

### 对话

- 回复以流式呈现，支持 Markdown、思考过程和工具调用。可以停止回复，也能在回复进行中发送消息：排队等待、引导 agent，或让它改向。
- 审批工具调用（允许一次、这个对话都允许、一律允许或拒绝），回答 agent 的提问，并在它需要时提供 sudo 密码或密钥。
- 代码块带语法高亮，还支持公式（KaTeX）、Mermaid 图表、任务列表，以及 agent 生成的 HTML 页面，每一项都与网络隔离。
- 双向收发图片和文件，支持斜杠命令、表情回应、从任意一条回复分支，以及用量查看和上下文压缩。
- 对话可以搜索，也能置顶、重命名、归档，并按项目分组。最近的对话离线时依然可读。

### 机器人与群聊

- 每个 Hermes 配置文件都是一个机器人，各自拥有对话、模型和能力。
- 群聊：由 Hermes 自己运行、容纳二到六个机器人的聊天室。可以对所有机器人说话，也能用 `@名称` 单独找其中一个。
- 语音界面：免手动和机器人对话。设备端模型判断你何时说完一句话；听和说则交给 Hermes。

### 你的 Hermes 主机

- 在运行 Hermes 的电脑上浏览、预览、编辑、上传和下载文件。
- 定时任务和 Kanban 看板：创建、编辑、暂停和运行。
- 每个配置文件的技能、工具、MCP 服务器、插件、模型提供商和模型。

### Android

- 可添加多个控制台，各自保持独立的登录状态。回复会在后台持续跟进，并以可直接回复的通知送达。
- 可从任意应用分享到 Talaria，另有启动器快捷方式、桌面小组件和快捷设置磁贴。
- 可用密码登录、通过控制台的 OIDC 提供方在浏览器中登录，或扫描二维码登录。
- 应用锁支持指纹、人脸或屏幕锁。每个控制台都能设置额外请求头，用于 Cloudflare Access 或其他代理。
- 大屏与折叠屏：双窗格、两个对话并排、键盘快捷键。
- 支持 English、繁體中文、简体中文、日本語、한국어、Español、Português、Français、Deutsch 和 Italiano。

[完整功能列表](feature-list.md)涵盖所有细节。

<a id="download"></a>
## 下载

你需要 Android 9 或更高版本，以及一个手机能访问到的 Hermes 控制台：在同一网络内、通过 [Tailscale](https://tailscale.com)，或部署在 HTTPS 之后。

- **Google Play**：即将上线。
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**：选一个 APK 下载。

| 文件 | 适用于 |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | 近八年来几乎所有手机和平板。不确定就选这个。 |
| `talaria-<version>-armeabi-v7a.apk` | 使用 32 位处理器的老手机。 |
| `talaria-<version>-x86_64.apk` | 模拟器，以及搭载 Intel 或 AMD 处理器的 Chromebook。 |
| `talaria-<version>-universal.apk` | 任何设备。体积较大，因为包含了以上全部版本。 |

GitHub 上的 APK 与 Google Play 上的应用使用同一把密钥签名，因此在两者之间切换不会丢失登录状态。

## 快速开始

**TL;DR**：在 Hermes 主机上启动控制台，把它的地址输入 Talaria，登录。或者把[下面的提示词](#让你的-hermes-帮你设置)交给你的 Hermes：它会找出手机能访问的地址，再给你一个点一下就能用的链接。

1. 在 Hermes 主机上启动控制台：`hermes dashboard`（默认端口 9119）。先在那里配置好配置文件、模型和提供商账号。
2. 在 Talaria 中输入控制台地址，例如 tailnet 上的 `http://100.64.0.1:9119`，然后登录。
3. 不确定地址？应用里的“需要协助连接吗？”会生成一段提示词交给 Hermes，它随后就能给你一个 `talaria://connect` 链接或二维码。

### 实时通知（可选）

**TL;DR**：无需任何设置，Talaria 就会通知你，只是会晚几分钟。想在几秒内收到通知，就在 Hermes 上安装 [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) 插件，在手机上安装 [ntfy](https://ntfy.sh) 应用，然后在“设置”→“通知”→“实时通知”中打开。

不涉及任何 Google 服务。推送经由公共的 `ntfy.sh`，或者经由你自己搭建的 ntfy 服务器，后者可以放在 tailnet 内。插件的 README 两种都有说明，附一个完整示例和一段给你的 Hermes 的提示词。

### 让你的 Hermes 帮你设置

**TL;DR**：把下面这段粘贴到与你的 Hermes 的对话里，控制台或终端都可以。它会检查你的环境，建议手机该如何连接，再给你一个链接，点开就是已填好地址的 Talaria。提示词是英文的，无论你用哪种语言对话都能用。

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

## 从源码构建

需要 JDK 21 和 Android SDK Platform 37.2。

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

如需构建签名的正式版，在仓库根目录的 `keystore.properties`（已被 git 忽略）中填写 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`，然后运行：

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[代码结构](architecture.md) · [功能与源码对照](features/README.md) · [Hermes API 笔记](api/README.md) · [自动化测试](test-environment.md) · [自定义 fork 的界面](fork-ui.md)

## 项目状态

Talaria 已经实现了最初设定的目标，因此进入维护模式：优先修复 bug 和跟进 Hermes 的变化，不太会再添加新功能。欢迎在 [Issues](https://github.com/0t2/hermes-talaria-android/issues) 中报告 bug。如果想要新功能，自己 fork 是最快的途径，[fork 界面指南](fork-ui.md)会告诉你从哪里入手。

## 致谢

Talaria 参考 kaishi00 开发的 iOS 客户端 [hermes-conduit](https://github.com/kaishi00/hermes-conduit) 设计，并对照 Hermes 原生 API 从零实现。名字取自 Hermes 脚上那双带翅膀的凉鞋。[Hermes Agent](https://github.com/NousResearch/hermes-agent) 由 Nous Research 开发。

## 许可证

采用 [MIT](../LICENSE) 许可证，与 [hermes-conduit](https://github.com/kaishi00/hermes-conduit) 相同。应用内附带的第三方组件沿用各自的许可证，列于 [app/licenses/](../app/licenses/)，也可以在应用的“设置 → 关于”中查看。
