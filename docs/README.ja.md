<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**あなたの Hermes Agent を、Android でネイティブに**

[Hermes Agent](https://github.com/NousResearch/hermes-agent) に付属するダッシュボード向けの、オープンソースの Android クライアントです。<br>
追加のサーバーは不要。すでに動かしているダッシュボードにそのままログインします。

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;<b>日本語</b>&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[ダウンロード](#download) · [変更履歴](../CHANGELOG.md) · [機能一覧](feature-list.md) · [AI エージェント向けガイド](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**概要**

- スマートフォンから Hermes Agent とチャット。ストリーミング表示される返信、ツール呼び出し、承認、画像やファイルに対応します。
- ボット、グループチャット、定期タスク、カンバンボード、そして Hermes ホスト上のファイルを、ひとつのアプリで。
- 通信先はあなた自身のダッシュボードだけ。アカウント不要、アナリティクスなし、間に入るサーバーもありません。

> [!NOTE]
> Talaria は非公式のクライアントです。Nous Research が開発、推奨、サポートしているものではありません。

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

## 機能

### チャット

- 返信は Markdown、思考過程、ツール呼び出しとともにストリーミング表示されます。返信を止めることも、返信中にメッセージを送ることもできます。送り方は、返信の後に送信、追加の指示、指示の切り替えから選べます。
- ツール呼び出しを承認（今回のみ、このチャットで、常に許可、または拒否）し、エージェントからの質問に答え、求められたときは sudo パスワードやシークレットを渡せます。
- シンタックスハイライト付きのコードブロック、数式（KaTeX）、Mermaid 図、タスクリスト、そしてエージェントが作った HTML ページを表示。いずれもネットワークから切り離されています。
- 画像とファイルの送受信、スラッシュコマンド、リアクション、任意の返信からの分岐、使用量の確認とコンテキストの圧縮。
- チャットは検索でき、固定、名前の変更、アーカイブ、プロジェクトごとのグループ分けができます。最近のチャットはオフラインでも読めます。

### ボットとグループ

- Hermes のプロファイルはそれぞれがひとつのボット。チャット、モデル、機能をボットごとに持ちます。
- グループチャット：Hermes 自身が運営する、2〜6 体のボットが参加するルーム。全員に話しかけることも、`@名前` でひとりを指名することもできます。
- 音声画面：ハンズフリーでボットと会話できます。文の終わりは端末上のモデルが判断し、聞き取りと読み上げは Hermes が担当します。

### Hermes ホスト

- Hermes が動いているコンピューター上のファイルを閲覧、プレビュー、編集、アップロード、ダウンロード。
- 定期タスクとカンバンボード：作成、編集、一時停止、実行。
- プロファイルごとのスキル、ツール、MCP サーバー、プラグイン、プロバイダ、モデル。

### Android

- 複数のダッシュボードを登録でき、それぞれ別のセッションを保持します。返信はバックグラウンドで追跡され、そのまま返信できる通知として届きます。
- どのアプリからでも Talaria に共有でき、ランチャーのショートカット、ホーム画面のウィジェット、クイック設定タイルも使えます。
- パスワード、ダッシュボードの OIDC プロバイダを使ったブラウザでのログイン、または QR コードの読み取りでログインできます。
- 指紋認証、顔認証、画面ロックによるアプリロック。Cloudflare Access などのプロキシ向けに、ダッシュボードごとの追加ヘッダーも設定できます。
- 大画面と折りたたみ端末：2 ペイン表示、2 つのチャットの並列表示、キーボードショートカット。
- English、繁體中文、简体中文、日本語、한국어、Español、Português、Français、Deutsch、Italiano に対応。

詳細は[機能一覧](feature-list.md)にすべてまとめています。

<a id="download"></a>
## ダウンロード

Android 9 以降と、スマートフォンからアクセスできる Hermes ダッシュボードが必要です。同じネットワーク内、[Tailscale](https://tailscale.com) 経由、または HTTPS の背後のいずれかで公開してください。

- **Google Play**：近日公開。
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**：APK をひとつ選んでください。

| ファイル | 対象 |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | ここ 8 年ほどのほぼすべてのスマートフォンとタブレット。迷ったらこれを選んでください。 |
| `talaria-<version>-armeabi-v7a.apk` | 32 ビットプロセッサを搭載した古いスマートフォン。 |
| `talaria-<version>-x86_64.apk` | エミュレーター、および Intel または AMD プロセッサ搭載の Chromebook。 |
| `talaria-<version>-universal.apk` | すべての端末。上記をすべて含むため、サイズが大きくなります。 |

GitHub の APK と Google Play のアプリは同じ鍵で署名されているので、ログインしたまま相互に乗り換えられます。

## はじめに

**TL;DR**：Hermes ホストでダッシュボードを起動し、そのアドレスを Talaria に入力してログインします。または、[下のプロンプト](#hermes-にセットアップを任せる)を Hermes に渡してください。スマートフォンから届くアドレスを調べ、タップするだけのリンクを用意してくれます。

1. Hermes ホストでダッシュボードを起動します：`hermes dashboard`（デフォルトのポートは 9119）。先にそこでプロファイル、モデル、プロバイダのアカウントを設定しておいてください。
2. Talaria にダッシュボードのアドレス（tailnet 上なら `http://100.64.0.1:9119` など）を入力し、ログインします。
3. アドレスがわからない場合は、アプリ内の「接続方法を確認」から Hermes に渡すプロンプトを作成できます。Hermes が `talaria://connect` リンクか QR コードを用意してくれます。

### リアルタイム通知（任意）

**TL;DR**：Talaria は何も設定しなくても通知しますが、数分遅れます。数秒以内に通知を受け取るには、Hermes に [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) プラグインを、スマートフォンに [ntfy](https://ntfy.sh) アプリをインストールし、「設定」→「通知」→「リアルタイム通知」をオンにします。

Google のサービスは使いません。プッシュは公開の `ntfy.sh` を経由するか、tailnet 内に置きたい場合は自分で用意した ntfy サーバーを経由します。プラグインの README に両方の手順があり、具体例と Hermes に渡すプロンプトも載っています。

### Hermes にセットアップを任せる

**TL;DR**：これを Hermes とのチャットに貼り付けます。ダッシュボードでもターミナルでもかまいません。Hermes が環境を確認し、スマートフォンからの接続方法を提案して、アドレス入力済みの Talaria を開くリンクを渡してくれます。プロンプトは英語ですが、どの言語でチャットしていても使えます。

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

## ソースからビルド

JDK 21 と Android SDK Platform 37.2 が必要です。

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

署名付きのリリースビルドを作るには、リポジトリのルートにある `keystore.properties`（git の管理対象外）に `storeFile`、`storePassword`、`keyAlias`、`keyPassword` を書き込んでから、次を実行します。

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[コードの構成](architecture.md) · [機能とソースの対応表](features/README.md) · [Hermes API メモ](api/README.md) · [自動テスト](test-environment.md) · [フォークの UI をカスタマイズ](fork-ui.md)

## 開発状況

Talaria は当初の目標を達成したため、メンテナンスモードに入っています。バグ修正と Hermes 側の変更への追従を優先し、新機能が加わる見込みは低めです。バグ報告は [Issues](https://github.com/0t2/hermes-talaria-android/issues) で歓迎しています。新機能が欲しい場合はフォークするのが一番の近道で、[フォーク UI ガイド](fork-ui.md)にどこから手を付ければよいかを書いています。

## 謝辞

Talaria は kaishi00 による iOS クライアント [hermes-conduit](https://github.com/kaishi00/hermes-conduit) に着想を得て、Hermes のネイティブ API をもとにゼロから作りました。名前は Hermes の翼のついたサンダルに由来します。[Hermes Agent](https://github.com/NousResearch/hermes-agent) は Nous Research によるものです。

## ライセンス

[hermes-conduit](https://github.com/kaishi00/hermes-conduit) と同じく [MIT](../LICENSE) ライセンスです。アプリに同梱しているサードパーティのコンポーネントはそれぞれのライセンスに従います。一覧は [app/licenses/](../app/licenses/) と、アプリの「設定 → このアプリについて」で確認できます。
