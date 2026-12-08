<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**你的 Hermes Agent，原生在 Android 上**

一款開放原始碼的 Android 用戶端，對接 [Hermes Agent](https://github.com/NousResearch/hermes-agent) 內建的 dashboard。<br>
不必另外架伺服器：直接登入你已經在跑的 dashboard。

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;<b>繁體中文</b>&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[下載](#download) · [更新紀錄](../CHANGELOG.md) · [完整功能](feature-list.md) · [給 AI agent 的指南](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**重點摘要**

- 用手機和你的 Hermes Agent 對話：即時串流的回覆、工具呼叫、核准、圖片與檔案。
- Bot、群組聊天、排程工作、Kanban 看板，還有 Hermes 主機上的檔案，全都在同一個 App 裡。
- 只和你自己的 dashboard 連線。不用帳號、沒有分析追蹤，中間也沒有任何伺服器。

> [!NOTE]
> Talaria 是非官方用戶端，並非由 Nous Research 開發、背書或提供支援。

<p align="center">
  <img src="images/screenshots/chats.png" width="24%" alt="Chat list with a pinned chat and an unread one">
  <img src="images/screenshots/chat.png" width="24%" alt="A reply with a table">
  <img src="images/screenshots/whiteboard.png" width="24%" alt="An HTML page the agent made, previewed in the chat">
  <img src="images/screenshots/group.png" width="24%" alt="A group chat with three bots">
</p>
<p align="center">
  <img src="images/screenshots/bots.png" width="24%" alt="The Bots tab">
  <img src="images/screenshots/board.png" width="24%" alt="A Kanban board">
  <img src="images/screenshots/icons.png" width="24%" alt="Pictures from the agent as an album">
  <img src="images/screenshots/dark.png" width="24%" alt="A chat in the dark theme">
</p>

## 功能

### 對話

- 回覆即時串流呈現，支援 Markdown、思考過程與工具呼叫。可以停止回覆，也能在回覆進行中傳送訊息：排在後面、引導 agent，或讓它改向。
- 核准工具呼叫（允許一次、這個對話都允許、一律允許或拒絕），回答 agent 的提問，並在它需要時提供 sudo 密碼或機密值。
- 程式碼區塊有語法上色，還支援公式（KaTeX）、Mermaid 圖表、待辦清單，以及 agent 產生的 HTML 頁面，每一項都與網路隔絕。
- 雙向傳送圖片與檔案，支援斜線指令、表情回應、從任一則回覆分支，以及用量查看與脈絡壓縮。
- 對話可以搜尋，也能釘選、重新命名、封存，並依專案分組。最近的對話離線時仍可閱讀。

### Bot 與群組

- 每個 Hermes 設定檔都是一個 Bot，各自擁有對話、模型與能力。
- 群組聊天：由 Hermes 自己運作、容納二到六個 Bot 的聊天室。可以對全體說話，也能用 `@名稱` 指定其中一個。
- 語音畫面：免動手和 Bot 對話。裝置上的模型會判斷你何時說完一句話；聽和說則由 Hermes 負責。

### 你的 Hermes 主機

- 在執行 Hermes 的電腦上瀏覽、預覽、編輯、上傳和下載檔案。
- 排程工作與 Kanban 看板：建立、編輯、暫停和執行。
- 每個設定檔的技能、工具、MCP 伺服器、外掛、模型供應商與模型。

### Android

- 可加入多個 dashboard，各自保有獨立的登入狀態。回覆會在背景持續追蹤，並以可直接回覆的通知送達。
- 可從任何 App 分享到 Talaria，另有啟動器捷徑、主畫面小工具和快速設定方塊。
- 可用密碼登入、透過 dashboard 的 OIDC 提供者在瀏覽器登入，或掃描 QR code 登入。
- App 鎖支援指紋、臉部或螢幕鎖。每個 dashboard 都能設定額外標頭，供 Cloudflare Access 或其他 proxy 使用。
- 大螢幕與折疊機：雙窗格、兩個對話並排、鍵盤快速鍵。
- 提供 English、繁體中文、简体中文、日本語、한국어、Español、Português、Français、Deutsch 和 Italiano。

[完整功能清單](feature-list.md)涵蓋所有細節。

<a id="download"></a>
## 下載

你需要 Android 9 以上，以及一個手機連得到的 Hermes dashboard：在同一個網路、透過 [Tailscale](https://tailscale.com)，或放在 HTTPS 後面。

- **Google Play**：即將推出。
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**：挑一個 APK 下載。

| 檔案 | 適用於 |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | 近八年來幾乎所有手機與平板。不確定就選這個。 |
| `talaria-<version>-armeabi-v7a.apk` | 使用 32 位元處理器的舊手機。 |
| `talaria-<version>-x86_64.apk` | 模擬器，以及搭載 Intel 或 AMD 處理器的 Chromebook。 |
| `talaria-<version>-universal.apk` | 任何裝置。檔案較大，因為包含上述全部版本。 |

GitHub 上的 APK 和 Google Play 上的 App 使用同一把金鑰簽署，所以兩者之間切換也不會被登出。

## 開始使用

1. 在 Hermes 主機上啟動 dashboard：`hermes dashboard`（預設連接埠 9119）。請先在那裡設定好設定檔、模型與供應商帳號。
2. 在 Talaria 輸入 dashboard 的位址，例如 tailnet 上的 `http://100.64.0.1:9119`，然後登入。
3. 不確定位址？App 裡的「需要協助連線嗎？」會產生一段提示詞讓你交給 Hermes，它就能給你一個 `talaria://connect` 連結或 QR code。

### 新對話從哪個資料夾開始

新對話，以及檔案瀏覽一打開時，都從設定檔 `config.yaml` 裡 `terminal.cwd` 指定的資料夾開始。預設設定檔的是 `~/.hermes/config.yaml`，其他設定檔的是 `~/.hermes/profiles/<名稱>/config.yaml`。把它改成一個存在的完整路徑，例如 `cwd: /Users/you/hermes`，再重新啟動 dashboard。

在哪個資料夾執行 `hermes dashboard` 不影響這個設定，因為 dashboard 會直接讀設定檔。寫成 `cwd: .` 或沒設定時，預設設定檔從你的家目錄開始，其他設定檔從各自的設定檔資料夾開始。已經存在的對話會留在原本的資料夾。

## 從原始碼建置

需要 JDK 21 與 Android SDK Platform 37.2。

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

若要建置已簽署的正式版，請在儲存庫根目錄的 `keystore.properties`（已被 git 忽略）填入 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`，然後執行：

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[程式架構](architecture.md) · [功能與原始碼對照](features/README.md) · [Hermes API 筆記](api/README.md) · [自動化測試](test-environment.md) · [自訂 fork 的介面](fork-ui.md)

## 專案狀態

Talaria 已經完成當初設定的目標，因此進入維護模式：以修正錯誤和跟上 Hermes 的變動為優先，不太會再加入新功能。歡迎到 [Issues](https://github.com/0t2/hermes-talaria-android/issues) 回報錯誤。想要新功能的話，自己 fork 是最快的方式，[fork 介面指南](fork-ui.md)會告訴你從哪裡著手。

## 致謝

Talaria 參考 kaishi00 的 iOS 客戶端 [hermes-conduit](https://github.com/kaishi00/hermes-conduit) 設計，並對照 Hermes 原生 API 從零實作。名稱取自 Hermes 的飛翼涼鞋。[Hermes Agent](https://github.com/NousResearch/hermes-agent) 由 Nous Research 開發。

## 授權

採用 [MIT](../LICENSE) 授權，與 [hermes-conduit](https://github.com/kaishi00/hermes-conduit) 相同。App 內附的第三方元件沿用各自的授權，列在 [app/licenses/](../app/licenses/)，也可以在 App 的「設定 → 關於」中查看。
