# 建立 Talaria 測試環境

在專案根目錄執行下列指令，即可建立獨立的 Android 16 與 Android 9 模擬器、Hermes dashboard、OIDC dashboard 和測試身分提供者，從原始碼建置 APK，並執行完整測試。首次執行會下載 SDK、Gradle 相依套件和 Docker 映像。

```sh
python3 -B scripts/test-env.py test --hermes both
```

## 第一次執行

1. 安裝 Python 3.9 以上、Docker CLI 及可用的 Docker 引擎、JDK 與 Android SDK Command-line Tools。專案原本使用 JDK 21，本次也以 Android Studio 內附的 JBR 25 驗證。Colima 使用者可先選好 `colima` Docker context，引擎關閉時腳本會嘗試啟動。
2. 設定 `JAVA_HOME` 與 `ANDROID_HOME`，讓 SDK 的 `platform-tools` 位於 `PATH`。下方為 macOS 預設路徑範例，SDK 裝在外接磁碟時請使用實際位置。首次安裝 SDK 時由開發者閱讀並接受 Android 授權。
3. 提供 z.ai 的 `GLM_API_KEY`。首次建立各版 QA dashboard 時，腳本讀取同名環境變數或在互動式終端隱藏輸入。測試 dashboard 的登入資料由腳本產生，後續執行沿用容器的設定。請將整個 `.dev/` 留在本機。
4. 每個版本使用兩個 dashboard 埠和一個 OIDC 埠。Docker 映像依 `--hermes` 固定為 `nousresearch/hermes-agent:v1.0.0` 或 `nousresearch/hermes-agent:v0.23.6`。測試會實際使用 z.ai token，也會在拋棄式容器安裝再移除技能，以及重啟該容器。

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
python3 -B scripts/test-env.py up
```

腳本會補上 SDK Platform 37.2、Build Tools 37、Platform Tools、Emulator 與所選 API 的 Google APIs 映像，依主機架構選擇 arm64 或 x86_64。請在支援硬體虛擬化的主機執行。Docker 使用具名資料卷，Colima 可直接從外接磁碟上的專案建立環境。Gradle 在暫存的原始碼副本執行，包含工作區內尚未提交的程式碼，避開舊的 `local.properties`、建置快取與 macOS `._*` 檔案。

| 元件 | 位置與用途 |
| --- | --- |
| Hermes 1.0.0（預設） | `talaria-qa`、`talaria-qa-oidc`、`talaria-qa-idp`，分別使用 9139、9140、9330。沿用既有資料卷。 |
| Hermes 0.23.6 | `talaria-qa-0236`、`talaria-qa-oidc-0236`、`talaria-qa-idp-0236`，分別使用 9239、9240、9430。使用獨立資料卷。 |
| `Talaria_Test_API_36`、`Talaria_Test_API_28` | 專用 AVD。完整測試在 API 36 跑主要介面，在 API 28 額外驗證舊 WebView、拍照及系統選擇器。介面測試會清除對應模擬器內 Talaria debug 的資料、進行登入、切換語系與視窗尺寸。API 36 的 App 鎖案例會設定一次性系統 PIN，結束時移除並還原原先的鎖定畫面設定。 |
| 開發用 `hermes-android-dev` | 日常開發的 dashboard 仍使用 9119。測試套件的資料卷、埠與容器名稱各自獨立。 |

兩組映射皆綁定本機 loopback，模擬器透過 ADB reverse 使用相同連接埠。兩版皆使用 `zai / glm-5.3-flash`、手動核准、`work`、`alice`、`bob` 與秘密輸入測試技能。若測試 bot 沒有自己的模型憑據，則透過容器內的 loopback 端點呼叫同一個模型。若既有容器的映像或資料卷與所選版本不符，腳本會拒絕啟動該組。

## 重跑與定位失敗

每個 PR 和推送到 `main` 的變更都會由 [GitHub Actions](../.github/workflows/test.yml) 先檢查翻譯及測試腳本，再用 JDK 21、單一 Gradle worker 執行 `./gradlew -Pcoverage :app:createDebugUnitTestCoverageReport`。這個任務會跑 JVM 單元測試並產生 JaCoCo 報告（`app/build/reports/coverage/test/debug/index.html`），CI 摘要列出行與分支覆蓋率。一般開發未指定 `-Pcoverage` 時不收集覆蓋率。這一輪包含[串流歷史的讀取次數檢查](streaming-layout.md)，不設定耗時門檻，也不啟動模擬器或 Hermes。兩版的實際連線驗證仍在本機執行。

`python3 -B scripts/check-strings.py` 檢查各語系的字串與複數資源。缺漏會失敗，疑似未用只提示。若 `LiveChatTest` 失敗，先看測試摘要的 `last_step` 與 `location`（有 Kotlin 堆疊時才有）。單看要求密鑰的情境未完成，無法判斷是哪一步失敗。

程式碼變更分兩個層級驗證。

- **開發中**：跑 JVM 單元測試（`./gradlew :app:testDebugUnitTest`），再用 `python3 -B scripts/test-env.py live --hermes both` 跑兩版整合測試，約需 12 分鐘。修改範圍較小時，可以用 `--live-class` 只跑相關類別。
- **開 PR 前**：把改到的功能在兩個 Hermes 版本上各實際驗一遍（模擬器，或涵蓋它的 live 類別），並在 PR 說明寫明跑了什麼、沒跑什麼。完整驗證 `python3 -B scripts/test-env.py test --hermes both` 約半小時，維護者指定時才跑；覺得某個改動需要時先問。完整驗證之後又改了程式碼，至少重跑開發中的快速驗證。

| 目的 | 從專案根目錄執行 |
| --- | --- |
| 啟動或恢復整套環境，建置、安裝並在 API 36 開啟 Talaria | `python3 -B scripts/test-env.py up` |
| 只啟動 Docker 或 Android | `python3 -B scripts/test-env.py servers` 或 `python3 -B scripts/test-env.py android` |
| 建置 debug 與未簽署的 release APK、Lint、JVM、裝置 runtime 與介面測試 | `python3 -B scripts/test-env.py local` |
| 只測 Android 16 模擬器的裝置 runtime（不啟動 Hermes，也不跑 UI 腳本） | `python3 -B scripts/test-env.py runtime --api 36` |
| 單獨測 Android runtime（最低支援版本） | `python3 -B scripts/test-env.py runtime --api 28`，也涵蓋舊 WebView 的圖表原始碼備援、拍照與選擇器 |
| 全部需要 Hermes 的 JVM 整合測試 | `python3 -B scripts/test-env.py live` |
| 同時跑兩版的全部 JVM 整合測試 | `python3 -B scripts/test-env.py live --hermes both` |
| 重跑一個實際連線的類別 | `python3 -B scripts/test-env.py live --live-class LiveGroupsTest` |
| 用 Hermes 0.23.6 跑同一套整合與裝置測試 | `python3 -B scripts/test-env.py test --hermes 0.23.6` |
| 驗證 Docker Dashboard 登入及 Console／TUI | `python3 -B scripts/test-env.py live --live-class LiveDashboardTerminalTest` |
| 驗證 Docker QA 環境變數 | `python3 -B scripts/test-env.py live --live-class LiveEnvironmentVariablesTest` |
| 兩個 Hermes 版本一起執行完整驗證，模擬器由兩版輪流使用 | `python3 -B scripts/test-env.py test --hermes both` |

預設使用 1.0.0，可用 `--hermes 0.23.6` 指定舊版。`live --hermes both` 同時啟動兩組 QA 容器，且無需模擬器。兩版各自使用原始碼暫存副本、建置目錄、Gradle daemon 與結果目錄。每個 live daemon 的 heap 上限為 2 GiB，最多使用兩個 worker，Kotlin 在 daemon 內編譯。單版 `live` 使用相同的 Gradle 設定。

```sh
python3 -B scripts/test-env.py live --hermes both
python3 -B scripts/test-env.py live --hermes both --live-class LiveDashboardTest
python3 -B scripts/test-env.py local --hermes both
```

`test --hermes both` 也同時跑兩版，專用模擬器只有一套，由兩版輪流使用。0.23.6 先建置並跑裝置測試，最後跑 live 類別。1.0.0 先跑 live 類別，接著建置，等 0.23.6 用完模擬器再跑裝置測試。同一版的裝置測試和 live 類別連的是同一台 QA 伺服器，live 類別會改資料和重啟容器，所以這兩部分一前一後；同時在跑的是不同版本的兩部分，各用自己的伺服器和資料卷。每台模擬器一次只給一個版本，API 36 用完就交給另一版，不必等 API 28 跑完。兩版各有原始碼暫存副本、建置目錄和結果目錄，Gradle daemon 的 heap 依 `gradle.properties` 各為 1536 MiB。單版的 `test` 維持原本的順序。

`android`、`local` 和 `runtime` 搭配 `--hermes both` 時順序執行 0.23.6 和 1.0.0，各版依序使用同一套專用模擬器。`up` 和 `servers` 每次選一個版本。`stop --hermes both` 會停止兩組 QA 容器。

在同一台主機實測，兩版各 15 個 live 類別都通過。並行執行耗時 11 分 51.94 秒，單獨執行 0.23.6 和 1.0.0 分別耗時 10 分 27.70 秒與 11 分 38.60 秒，合計 22 分 6.30 秒。計時包含 QA 容器的啟動與停止。

完整驗證在同一台主機（18 核心、36 GiB 記憶體，Docker VM 8 GiB）實測，兩版一起跑整輪 26 分 0 秒，全部通過：0.23.6 為 22 分 58 秒，1.0.0 為 26 分 0 秒。前一天依序跑兩版是 26 分 3 秒加 21 分 38 秒，合計 47 分 41 秒。兩版一起跑時，各階段的時間和單獨跑相近：API 36 的 instrumentation 約 110 秒、介面測試約 545 秒，API 28 兩項合計約 130 秒，15 個 live 類別為 8 分（0.23.6）和 11 分 17 秒（1.0.0，其中強制重啟案例等 turn lease 到期佔 5 分 25 秒）。這次建置有快取，Lint 和 release 各約 3 秒；沒有快取時兩項合計約 3 分鐘，整輪約半小時。

整輪的長度等於較慢那一版自己從頭到尾的長度。那次實測 1.0.0 輪到裝置測試時模擬器已經空出來，沒有等待，所以再加一組模擬器也不會更快。只有 1.0.0 的 live 類別很快跑完時才會等：強制重啟案例若只花 45 秒（前一天的數字），1.0.0 約等 4 分鐘，第二組模擬器可讓整輪少約 3 分鐘。代價是多兩台模擬器，約 6 GiB 記憶體（API 36 約 5 GiB、API 28 約 1 至 2 GiB）和 8 個虛擬核心。那次實測的記憶體高峰是模擬器 5.9 GiB、Docker VM 5.5 GiB、Gradle 等 JVM 3.3 GiB，系統可用記憶體最低 42%，沒有用到 swap。腳本因此沒有第二組模擬器的選項。

每版結果位於 `.dev/test-results/<時間>-hermes-<版本>/`。`summary.json` 記錄所選版本、dashboard socket 自行宣告的協定、該版耗時，以及每個階段的秒數（`seconds`）。兩版一起跑時，該版耗時包含等模擬器的時間。`source.sha256` 是此次建置的來源快照指紋。同一資料夾含各階段的 log、JUnit 個案名稱與狀態、Lint XML，以及失敗案例的堆疊摘要。每個 live 類別都重新執行，分開保存結果。兩版模式結束時各印一行結果，再印一行整輪的耗時，任一版失敗會使指令回傳非零狀態。若一組 QA 容器啟動失敗，另一版的測試仍會執行。

容器與模擬器由整輪測試獨佔，以免重啟案例中斷另一個案例。`TurnFeaturesTest` 的語音特徵比對需要 `TALARIA_VOICE_SAMPLES`。測試端的認證限流、模型未依要求呼叫工具、服務額度與網路故障都可能使 live 測試失敗。

## 0.23.6 與 1.0.0 相容驗證

Hermes 0.23.6 的獨立 dashboard 使用舊式協定，Hermes 1.0.0 的預設 `dashboard.sessions` 由 gateway 執行聊天。Android 依每條 WebSocket 的 `gateway.ready.session_authority` 選擇協定。Android 停止時只結束正在跑的回覆，不送 `hold_queue`；走 gateway 時排隊的訊息接著送出。伺服器回報 `queue_held` 時（別的 client 停止時保留了佇列），Android 照樣顯示並可用 `prompt.resume_queue` 放行。Hermes 1.0.0 的強制重啟案例會等待伺服器的 turn lease 到期，該步驟最多等七分鐘。

跨客戶端案例在 Android 保持聊天開啟時，用第二條 WebSocket 的 `session.resume` 和 `prompt.submit` 送出訊息。大型附件案例預先建立含約 4.1 MiB 文字的歷史訊息，驗證 Android 能從 REST 讀回並顯示正文與附件名稱。

`test`、`live`、`local` 與 `runtime` 結束時會停止該輪啟動的 QA 容器並保留資料卷。`stop` 可關閉用 `up` 或 `servers` 啟動的容器。可用 `adb -s emulator-5554 emu avd name` 核對 `Talaria_Test_API_36`，再用 `adb -s emulator-5554 emu kill` 停止。API 28 的 `Talaria_Test_API_28` 使用 `emulator-5556`。

## Docker Dashboard 終端實測

`live --live-class LiveDashboardTerminalTest` 會用 QA 帳號登入
所選版本的 QA dashboard。測試在 Console 執行
`help`，核對一項設定指令出現確認要求後取消。接著開啟 TUI、調整終端
尺寸並輸入 `/help`，核對 ANSI 輸出和快捷鍵說明。這個案例在 JVM 上
直接連到 Docker 的 WebSocket，無需啟動模擬器，指令也無須呼叫模型。
案例結果存於該輪的 `LiveDashboardTerminalTest.json` 和
`LiveDashboardTerminalTest.log`。日常手動操作的 9119 容器另有
[開發環境說明](dev-environment.md)。

Gateway Webapp 的主機 Shell 使用自己的連線票證。設定下方的
`TALARIA_AUTHORITY_TEST_CONFIG` 並指定 `home` 為專用 Webapp 後，
可用 `python3 -B scripts/test-env.py live --live-class LiveHostTerminalTest`
實測開啟 Shell、核對指令輸出並關閉。一般 Dashboard 套件會依照
這項設定決定是否加入該案例。

## Docker 環境變數驗收

`LiveEnvironmentVariablesTest` 先核對所選 QA 容器的標籤、專用資料卷及 dashboard 的 loopback 埠。Android 客戶端以測試憑證
信任暫時的 HTTPS 轉送器，由轉送器連到專用容器。案例使用隨機建立的
測試變數，驗證預設關閉、即時讀取、原值顯示、更新、刪除和 Profile
隔離。案例結束會清理該測試變數，測試憑證隨程序結束移除。

## 排程收件匣與房間授權實測

完整套件可以加入兩個獨立的 Gateway。使用支援 `inbox.list`、`inbox.read` 與 RoomLink 的 Hermes 主線版本。各自啟用 Gateway Webapp、密碼登入及具持久化儲存的 API Server，並分別設定可從對方連到的 `HERMES_ROOM_LINK_URL`。兩邊需要不同的安裝識別碼、帳號及資料目錄。主機端需要可執行排程的模型。兩個實例都使用 `default` profile。此次測試的模型端點位於本機，會依測試提示回傳指定句子。

在忽略版控的 `.dev/authority-test.json` 放入兩個測試帳號，讓檔案只可由自己讀寫。以下為欄位範例。

```json
{
  "home": {"url": "http://127.0.0.1:9159", "HERMES_DASHBOARD_BASIC_AUTH_USERNAME": "home-test", "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD": "<home password>"},
  "peer": {"url": "http://127.0.0.1:9160", "HERMES_DASHBOARD_BASIC_AUTH_USERNAME": "peer-test", "HERMES_DASHBOARD_BASIC_AUTH_PASSWORD": "<peer password>"}
}
```

```sh
export TALARIA_AUTHORITY_TEST_CONFIG="$PWD/.dev/authority-test.json"
python3 -B scripts/test-env.py live --live-class LiveAuthorityManagementTest
python3 -B scripts/test-env.py test
```

若要一併實測跨視窗外掛提問，將專案的 [talaria-question](../scripts/fixtures/talaria-question) 複製到主機端專用 Gateway 的 `$HERMES_HOME/plugins/talaria-question`，將 `talaria-question` 加入該 Gateway 的 `plugins.enabled` 列表並重新啟動。設定 `TALARIA_PLUGIN_CHOICE_TEST=1` 後，完整套件也會執行 `LivePluginChoiceTest`，或可用 `live --live-class LivePluginChoiceTest` 單獨重跑。兩條 Android 連線同時開啟測試聊天，外掛的回傳值必須對應到發起視窗所選的答案。

測試在主機建立排程並實際觸發，以兩次登入交叉核對已讀狀態，再檢查另一台 Gateway 的收件匣。房間案例由借出端簽發授權，主機註冊並點名遠端成員 `reviewer`。借出端的模型應依提示回覆 `Talaria remote member verified.`；本次使用與主機排程模型分開的本機端點。測試用全新登入重開房間，核對成員、回覆內容、唯一事件 ID，再撤銷授權並確認註冊被拒。測試結束時會刪除排程並解散房間，已投遞的會話留在專用測試資料庫。

## 房間副本接手實測

設定 `TALARIA_ROOM_FAILOVER_TEST=1`，完整套件會一併執行 `LiveRoomFailoverTest`。也可單獨執行以下指令。需要可用的 Docker 與 `nousresearch/hermes-agent:v1.0.0` 映像。

```sh
TALARIA_ROOM_FAILOVER_TEST=1 python3 -B scripts/test-env.py live --live-class LiveRoomFailoverTest
```

測試自行建立兩個僅綁定本機動態連接埠的 stock Dashboard，使用獨立的資料目錄、安裝識別碼與臨時登入資料。原房主提供真實事件頁，副本重複接收後，測試停止原容器並提升副本。新房主必須保有原紀錄、只追加一次接手事件，並能在新世代寫入。重啟原房主後，測試明確執行降級，核對舊房主拒絕新的有效訊息，錯誤為 `authority_conflict` 且 `admitted=false`。結束後移除該次建立的容器及其臨時卷。此案例使用 Dashboard 的獨立 Gateway；RoomLink 案例使用主線的 Gateway Webapp。

## 哪些行為在哪一層驗證

報告以測試案例和情境計數。Gradle 目前未產生原始碼的行或分支覆蓋率。
完整套件與單項重跑使用不同的來源快照，可用各輪的 `source.sha256`
核對。

| 功能 | 自動驗證 |
| --- | --- |
| 連線、登入、多 dashboard、proxy、App 鎖 | `auth/`、`net/`、`AppLockTest`，搭配 `LiveBrowserSignInTest`、`LiveDashboardsTest`、裝置上的實際登入，以及 Android Keystore 加解密與損壞偵測。API 36 會開啟 App 鎖、重啟程序、取消一次系統提示，再輸入裝置 PIN 解鎖。 |
| 聊天、離線與串流 | `chat/`、`cache/`、`ViewModelTest` 測儲存與重播、草稿、搜尋、匯出及等待訊息。`LiveChatTest`、`LiveSendModesTest`、`LiveMessageActionsTest`、`LiveRestartTest` 經 API 驗證模型回覆、核准、分支、表情、委派與重新連線。 |
| 通知頻道 | `AndroidRuntimeTest` 確認三個通知頻道（回覆、需要你處理、等待回覆中）的重要性，以及一般回覆走回覆頻道、等待許可或回答的對話與群組通知走「需要你處理」頻道。 |
| 聊天列表的專案 | `ChatProjectsViewModelTest` 驗證 chips 排序（預設專案在前，其餘依最近對話；Hermes 找到的專案與未指派只在有對話時出現）、新對話的資料夾（所選專案、預設專案、Hermes 預設）、選取後只列該專案未封存的對話、專案消失時回到全部、新專案以所選資料夾為主要資料夾、專案表單依資料夾帶入名稱與編輯時改名換資料夾，以及設定、取消預設專案與把 Hermes 找到的專案存成預設。`ProjectChipsTest` 在裝置上確認載入中的佔位 chip、預設專案的標示、＋點一下開始、右上 bot 頭像切換 bot、點選 chips 與右上選單的專案項目，自動找到的專案只能設為預設。裝置測試從選單開啟專案表單與資料夾選擇畫面，確認新對話點一下直接開始、空白對話的「開始於」選單與其他資料夾，分享直接開新對話，以及設定頁的預設專案。 |
| 圖文、數學與 Mermaid | 分段、Markdown、數學、路徑與頁面規則在 JVM 驗證。固定對話寫入 Hermes 的測試資料卷，裝置測試開啟實際對話；API 36 的 Android WebView 以 App 隨附的 KaTeX、Mermaid 產生 MathML 和 SVG。API 28 原廠映像內的 WebView 66 無法解析這版 Mermaid，舊版裝置案例會檢查使用者能看到原圖表程式碼。 |
| 檔案、附件與匯出 | `FilesTest`、`PathLinksTest`、`WholeChatTest`、`LiveFilesTest` 測上下載、續傳、衝突、搬移、附件與 Markdown 匯出。目的端檔案不完整時檢查來源仍在且暫存已清除。`AttachmentDropTest` 驗證 Android 原生拖放能把 Content URI 交給附件準備流程。`ChatConnectionTest` 驗證較大的 Webapp 附件走 multipart 並帶暫存憑據。裝置測試會用系統相機拍照，檢查照片回到聊天草稿後可以移除，並驗證取消系統照片與檔案選擇器後回到聊天。另透過 FileProvider 讀回 App 分享的檔案。 |
| 終端及預覽 | `LiveDashboardTerminalTest` 對 Docker Dashboard 測 Console 確認、取消和 TUI 按鍵與 ANSI 輸出。`ChatConnectionTest` 核對請求只能由同一段對話處理，`PreviewPromptTest` 在 WebView 驗證開啟中的頁面可以列出和定位元素、捲動、標註、歷史翻頁，以及確認點擊、表單輸入、按鍵和送出提示。 |
| Bot、群組與多輪討論 | `LiveBotsTest`、`LiveBotAdminTest`、`LiveGroupsTest` 測建立、對話、附件、核准及解散。JVM 測試可重現未確認訊息、Retry、Discard、Continue 和同一討論再次達到上限。 |
| 排程、看板、能力與供應商 | `LiveDashboardTest`、`LiveCapabilitiesTest` 測排程、看板、工具、設定、供應商金鑰欄位與技能市集。裝置測試走過對應的管理入口。 |
| 環境變數 | `LiveEnvironmentVariablesTest` 對專用 Docker QA 驗證 HTTPS 編輯流程和 Profile 隔離。`EnvironmentVariablesTest` 用 TLS Dashboard 驗證 opt-in、指定 profile、即時讀取、寫入、顯示與移除，並確保後端拒絕的內容不會回顯值。`EnvironmentSettingsTest` 驗證啟用確認和畫面暫停時清除原值，裝置腳本驗證透過 HTTP 登入時編輯保持停用。 |
| Android 整合 | 實際 APK 的分享草稿、外部連線、捷徑、小工具與快速設定磚註冊、通知頻道、App 鎖啟用後的通知內容與按鈕、繁中及寬螢幕，搭配 `RequestOfferTest`、`WidgetRowsTest` 等測內容與顯示規則。 |

拍照與選擇器測試也涵蓋一個曾發生的閃退。Talaria 的 `MainActivity` 繼承 `FragmentActivity`，必須搭配支援 Activity Result API 的 Fragment 版本。專案直接指定 Fragment 1.9.1，避免使用 Biometric 間接引入的 1.2.5。[AndroidX Fragment 版本說明](https://developer.android.com/jetpack/androidx/releases/fragment#1.3.0)

真實指紋／臉部解鎖、實體相機掃碼、真實待機推送時序、OEM 限電、摺疊機與外接鍵盤、真實反向代理，以及第三方帳號授權與計費用量需要對應裝置或帳號。QA 的群組上限設為一輪，成員正常回答後即可實際驗證「繼續討論」和第二次達到上限。腳本也會套用到既有 QA 資料卷，首次調整時會重啟主測試容器。各功能的實機步驟見 [環境操作範例](dev-environment.md)與 [功能規格](features/README.md)。

### 待驗的實機及外部服務情境

本次可用裝置為模擬器。下表供取得實機或外部測試帳號後逐項驗收。API 28 原廠相機若在 JPEG 壓縮後凍結，測試會在確認系統相機失去回應時重啟該相機一次，並重新拍照。只有照片確實出現在聊天草稿且能移除，測試才會通過。

| 條件 | 操作與通過條件 |
| --- | --- |
| 有相機與指紋或臉部辨識的測試手機 | 從 App 內掃測試 QR，核對 dashboard 位址後登入。開啟 App 鎖、離開再返回，驗證成功解鎖才能讀取聊天。從附件選單拍照，取消時不應附加檔案，確定時預覽與傳送應可用。 |
| 可長時間待機的測試手機 | 讓螢幕熄滅，在另一個客戶端觸發測試回覆。記下收到通知的時間、鎖定時可見的內容與解鎖後按鈕的行為。分別測一般與解除電池最佳化兩種設定。 |
| 實際 proxy 或 Tailscale 測試節點 | 驗證 HTTPS 額外標頭能通過代理，代理拒絕時既有登入仍保留。切換 dashboard 後點回第一台的通知，確認開啟原本的聊天。 |
| 摺疊機或附鍵盤的平板 | 展開與收合時保持目前聊天，並排開啟兩個聊天後分別輸入草稿。驗證實體鍵盤焦點、Ctrl+Enter 傳送與一般 Enter 換行。 |
| 第三方測試帳號 | 實際完成供應商 device-code 或 MCP 瀏覽器授權，回到 App 核對狀態、可用模型或工具。供應商有提供 quota／cost 時，和該帳號的使用紀錄對照。 |
