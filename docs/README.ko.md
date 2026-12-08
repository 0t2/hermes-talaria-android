<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Android에서 네이티브로 만나는 나의 Hermes Agent**

[Hermes Agent](https://github.com/NousResearch/hermes-agent)에 기본 포함된 대시보드를 위한 오픈소스 Android 클라이언트입니다.<br>
별도 서버가 필요 없습니다. 이미 실행 중인 대시보드에 바로 로그인합니다.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;<b>한국어</b>&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[다운로드](#download) · [변경 내역](../CHANGELOG.md) · [전체 기능](feature-list.md) · [AI 에이전트용 가이드](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**한눈에 보기**

- 휴대폰에서 Hermes Agent와 채팅하세요. 실시간으로 스트리밍되는 답변, 도구 호출, 승인, 사진과 파일까지 지원합니다.
- 봇, 그룹 채팅, 예약 작업, 칸반 보드, Hermes 호스트의 파일을 앱 하나에서 모두 다룹니다.
- 내 대시보드하고만 통신합니다. 계정도, 분석 도구도, 중간 서버도 없습니다.

> [!NOTE]
> Talaria는 비공식 클라이언트입니다. Nous Research가 만들거나 보증하거나 지원하는 앱이 아닙니다.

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

## 기능

### 채팅

- 답변이 Markdown, 생각 과정, 도구 호출과 함께 실시간으로 스트리밍됩니다. 답변을 중지할 수도 있고, 답변이 진행 중일 때 메시지를 보낼 수도 있습니다. 답변 후에 보내기, 추가 지시, 지시 전환 중에서 고르세요.
- 도구 호출을 승인하고(이번만, 이 채팅에서, 항상 허용 또는 거부), 에이전트의 질문에 답하고, 요청이 오면 sudo 비밀번호나 비밀 값을 전달할 수 있습니다.
- 구문 강조가 적용된 코드 블록, 수식(KaTeX), Mermaid 다이어그램, 할 일 목록, 에이전트가 만든 HTML 페이지를 표시하며, 모두 네트워크와 차단된 상태로 열립니다.
- 사진과 파일 주고받기, 슬래시 명령, 반응, 원하는 답변에서 분기, 사용량 확인과 컨텍스트 압축.
- 채팅은 검색할 수 있고, 고정, 이름 변경, 보관, 프로젝트별 그룹화가 가능합니다. 최근 채팅은 오프라인에서도 읽을 수 있습니다.

### 봇과 그룹

- Hermes 프로필 하나하나가 각자의 채팅, 모델, 기능을 가진 봇입니다.
- 그룹 채팅: Hermes가 직접 운영하는, 봇 2~6개가 함께하는 방입니다. 모두에게 말하거나 `@이름`으로 한 봇만 부를 수 있습니다.
- 음성 화면: 손을 쓰지 않고 봇과 대화하세요. 문장이 끝났는지는 기기 내 모델이 판단하고, 듣고 말하는 일은 Hermes가 맡습니다.

### 나의 Hermes 호스트

- Hermes가 실행 중인 컴퓨터의 파일을 탐색, 미리 보기, 편집, 업로드, 다운로드할 수 있습니다.
- 예약 작업과 칸반 보드: 만들기, 편집, 일시 중지, 실행.
- 프로필별 스킬, 도구, MCP 서버, 플러그인, 제공업체, 모델.

### Android

- 여러 대시보드를 추가할 수 있고, 각각 별도의 세션을 유지합니다. 답변은 백그라운드에서 계속 확인되며, 바로 답장할 수 있는 알림으로 도착합니다.
- 어떤 앱에서든 Talaria로 공유할 수 있고, 런처 바로가기, 홈 화면 위젯, 빠른 설정 타일도 제공합니다.
- 비밀번호, 대시보드의 OIDC 제공업체를 통한 브라우저 로그인, 또는 QR 코드 스캔으로 로그인할 수 있습니다.
- 지문, 얼굴 또는 화면 잠금을 쓰는 앱 잠금. Cloudflare Access나 다른 프록시를 위해 대시보드별 추가 헤더도 설정할 수 있습니다.
- 대화면과 폴더블: 2분할 화면, 두 채팅 나란히 보기, 키보드 단축키.
- English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch, Italiano를 지원합니다.

자세한 내용은 [전체 기능 목록](feature-list.md)에서 확인하세요.

<a id="download"></a>
## 다운로드

Android 9 이상과, 휴대폰에서 접속할 수 있는 Hermes 대시보드가 필요합니다. 같은 네트워크에 있거나, [Tailscale](https://tailscale.com)을 거치거나, HTTPS 뒤에 두면 됩니다.

- **Google Play**: 곧 출시됩니다.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: APK 하나를 골라 받으세요.

| 파일 | 대상 |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | 최근 8년 사이에 나온 거의 모든 휴대폰과 태블릿. 잘 모르겠다면 이것을 고르세요. |
| `talaria-<version>-armeabi-v7a.apk` | 32비트 프로세서를 쓰는 오래된 휴대폰. |
| `talaria-<version>-x86_64.apk` | 에뮬레이터, 그리고 Intel 또는 AMD 프로세서를 쓰는 Chromebook. |
| `talaria-<version>-universal.apk` | 모든 기기. 위의 버전을 모두 담고 있어 용량이 더 큽니다. |

GitHub의 APK와 Google Play의 앱은 같은 키로 서명되어 있어, 서로 바꿔 설치해도 로그인이 유지됩니다.

## 시작하기

**TL;DR:** Hermes 호스트에서 대시보드를 실행하고, 그 주소를 Talaria에 입력한 뒤 로그인합니다. 또는 [아래 프롬프트](#hermes에게-설정-맡기기)를 Hermes에게 주세요. 휴대폰에서 접속할 수 있는 주소를 찾아내고, 탭하면 되는 링크를 건네줍니다.

1. Hermes 호스트에서 대시보드를 실행합니다: `hermes dashboard`(기본 포트 9119). 프로필, 모델, 제공업체 계정은 먼저 그곳에서 설정해 두세요.
2. Talaria에 대시보드 주소(tailnet이라면 `http://100.64.0.1:9119` 같은 주소)를 입력하고 로그인합니다.
3. 주소를 모르겠다면 앱의 "연결에 도움이 필요하신가요?"에서 Hermes에게 줄 프롬프트를 만들 수 있습니다. 그러면 Hermes가 `talaria://connect` 링크나 QR 코드를 건네줍니다.

### 실시간 알림(선택 사항)

**TL;DR:** Talaria는 아무 설정 없이도 알림을 보내지만 몇 분 늦습니다. 몇 초 안에 알림을 받으려면 Hermes에 [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) 플러그인을, 휴대폰에 [ntfy](https://ntfy.sh) 앱을 설치한 다음 설정 → 알림 → 실시간 알림을 켜세요.

Google 서비스는 전혀 거치지 않습니다. 푸시는 공개 `ntfy.sh`를 거치거나, tailnet 안에 두고 싶다면 직접 운영하는 ntfy 서버를 거칩니다. 플러그인의 README에 두 방법이 모두 실제 예시, 그리고 Hermes에게 줄 프롬프트와 함께 나와 있습니다.

### Hermes에게 설정 맡기기

**TL;DR:** 대시보드나 터미널에서 Hermes와의 채팅에 아래 내용을 붙여 넣으세요. Hermes가 환경을 확인하고, 휴대폰이 어떻게 접속하면 좋을지 추천한 뒤, 주소가 채워진 채로 Talaria를 여는 링크를 줍니다. 프롬프트는 영어로 되어 있지만 어떤 언어로 채팅하든 그대로 작동합니다.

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

## 소스에서 빌드하기

JDK 21과 Android SDK Platform 37.2가 필요합니다.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

서명된 릴리스를 빌드하려면 저장소 루트의 `keystore.properties`(git에서 무시됨)에 `storeFile`, `storePassword`, `keyAlias`, `keyPassword`를 적은 다음 실행하세요.

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[코드 구조](architecture.md) · [기능과 소스 맵](features/README.md) · [Hermes API 노트](api/README.md) · [자동화 테스트](test-environment.md) · [포크 UI 커스터마이즈](fork-ui.md)

## 현재 상태

Talaria는 처음 목표한 일을 해냈기 때문에 유지보수 모드에 들어갔습니다. 버그 수정과 Hermes 변경 사항 반영이 우선이며, 새 기능이 추가될 가능성은 낮습니다. 버그 제보는 [Issues](https://github.com/0t2/hermes-talaria-android/issues)에서 언제든 환영합니다. 원하는 기능이 있다면 포크하는 것이 가장 빠르며, [포크 UI 가이드](fork-ui.md)에서 어디서부터 시작하면 되는지 안내합니다.

## 감사의 말

Talaria는 kaishi00이 만든 iOS 클라이언트 [hermes-conduit](https://github.com/kaishi00/hermes-conduit)에서 영감을 받아 Hermes 네이티브 API를 바탕으로 처음부터 새로 만들었습니다. 이름은 Hermes의 날개 달린 샌들에서 따왔습니다. [Hermes Agent](https://github.com/NousResearch/hermes-agent)는 Nous Research가 만들었습니다.

## 라이선스

[hermes-conduit](https://github.com/kaishi00/hermes-conduit)과 마찬가지로 [MIT](../LICENSE) 라이선스입니다. 앱에 포함된 서드파티 구성 요소는 각자의 라이선스를 따르며, [app/licenses/](../app/licenses/)와 앱의 설정 → 정보에서 확인할 수 있습니다.
