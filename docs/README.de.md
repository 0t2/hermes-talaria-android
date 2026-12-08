<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Ihr Hermes Agent, nativ auf Android**

Ein Open-Source-Android-Client für das Dashboard, das mit [Hermes Agent](https://github.com/NousResearch/hermes-agent) ausgeliefert wird.<br>
Kein zusätzlicher Server: Die App meldet sich bei dem Dashboard an, das Sie bereits betreiben.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;<b>Deutsch</b>&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[Download](#download) · [Änderungsprotokoll](../CHANGELOG.md) · [Alle Funktionen](feature-list.md) · [Leitfaden für KI-Agenten](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**Kurz gesagt**

- Chatten Sie vom Smartphone aus mit Ihrem Hermes Agent: Antworten in Echtzeit, Tool-Aufrufe, Freigaben, Bilder und Dateien.
- Bots, Gruppenchats, geplante Aufgaben, Kanban-Boards und die Dateien auf Ihrem Hermes-Host, alles in einer App.
- Die App spricht nur mit Ihrem eigenen Dashboard. Kein Konto, keine Analytics, kein Server dazwischen.

> [!NOTE]
> Talaria ist ein inoffizieller Client. Die App wird von Nous Research weder entwickelt noch unterstützt oder empfohlen.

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

## Funktionen

### Chat

- Antworten erscheinen live, mit Markdown, Denkprozess und Tool-Aufrufen. Stoppen Sie eine Antwort oder senden Sie eine Nachricht, während sie noch läuft: Stellen Sie sie in die Warteschlange, lenken Sie den Agenten oder lenken Sie ihn um.
- Geben Sie Tool-Aufrufe frei (einmal, für den Chat, immer – oder lehnen Sie sie ab), beantworten Sie Rückfragen des Agenten und geben Sie ihm ein sudo-Passwort oder ein Secret, wenn er danach fragt.
- Codeblöcke mit Syntaxhervorhebung, Formeln (KaTeX), Mermaid-Diagramme, Aufgabenlisten und vom Agenten erstellte HTML-Seiten, jeweils vom Netzwerk abgeschottet.
- Bilder und Dateien in beide Richtungen, Slash-Befehle, Reaktionen, Verzweigen ab jeder Antwort, Nutzung und Kontextkomprimierung.
- Chats lassen sich durchsuchen, anheften, umbenennen, archivieren und nach Projekt gruppieren. Die letzten Chats bleiben offline lesbar.

### Bots und Gruppen

- Jedes Hermes-Profil ist ein Bot mit eigenen Chats, eigenem Modell und eigenen Funktionen.
- Gruppenchats: Räume mit zwei bis sechs Bots, die Hermes selbst betreibt. Sprechen Sie alle an oder einen einzelnen per `@name`.
- Der Bildschirm „Spracheingabe“: Unterhalten Sie sich freihändig mit einem Bot. Modelle auf dem Gerät erkennen, wann Sie einen Satz beendet haben; Hermes übernimmt das Hören und Sprechen.

### Ihr Hermes-Host

- Dateien auf dem Rechner, auf dem Hermes läuft, durchsuchen, in der Vorschau ansehen, bearbeiten, hochladen und herunterladen.
- Geplante Aufgaben und Kanban-Boards: erstellen, bearbeiten, pausieren und ausführen.
- Skills, Werkzeuge, MCP-Server, Plugins, Anbieter und Modelle für jedes Profil.

### Android

- Mehrere Dashboards, jedes mit eigener Sitzung. Antworten werden im Hintergrund verfolgt und kommen als Benachrichtigungen an, auf die Sie direkt antworten können.
- Aus jeder App an Talaria teilen, Launcher-Verknüpfungen, ein Widget für den Startbildschirm und eine Kachel in den Schnelleinstellungen.
- Anmeldung per Passwort, im Browser über den OIDC-Anbieter Ihres Dashboards oder per QR-Code.
- App-Sperre mit Fingerabdruck, Gesicht oder Displaysperre. Zusätzliche Header pro Dashboard für Cloudflare Access oder einen anderen Proxy.
- Große Bildschirme und Foldables: zwei Bereiche, zwei Chats nebeneinander, Tastenkürzel.
- Auf English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch und Italiano.

[Die vollständige Liste](feature-list.md) geht auf jedes Detail ein.

<a id="download"></a>
## Download

Sie benötigen Android 9 oder neuer und ein Hermes-Dashboard, das Ihr Smartphone erreichen kann: im selben Netzwerk, über [Tailscale](https://tailscale.com) oder hinter HTTPS.

- **Google Play**: demnächst.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: Wählen Sie ein APK.

| Datei | Für |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Fast alle Smartphones und Tablets der letzten acht Jahre. Im Zweifel diese Datei wählen. |
| `talaria-<version>-armeabi-v7a.apk` | Ältere Smartphones mit 32-Bit-Prozessor. |
| `talaria-<version>-x86_64.apk` | Emulatoren und Chromebooks mit Intel- oder AMD-Prozessor. |
| `talaria-<version>-universal.apk` | Jedes Gerät. Größer, weil alle oben genannten enthalten sind. |

Die APKs auf GitHub und die App bei Google Play sind mit demselben Schlüssel signiert. Sie können also zwischen ihnen wechseln, ohne sich neu anmelden zu müssen.

## Erste Schritte

**TL;DR:** Starten Sie das Dashboard auf Ihrem Hermes-Host, geben Sie dessen Adresse in Talaria ein und melden Sie sich an. Oder geben Sie Ihrem Hermes [den Prompt weiter unten](#hermes-die-einrichtung-überlassen): Hermes ermittelt, welche Adresse Ihr Telefon erreichen kann, und gibt Ihnen einen Link zum Antippen.

1. Starten Sie auf Ihrem Hermes-Host das Dashboard: `hermes dashboard` (standardmäßig Port 9119). Richten Sie dort zuerst Ihre Profile, Modelle und Anbieterkonten ein.
2. Geben Sie in Talaria die Adresse des Dashboards ein, etwa `http://100.64.0.1:9119` in einem Tailnet, und melden Sie sich an.
3. Sie kennen die Adresse nicht? „Hilfe beim Verbinden?“ in der App erstellt einen Prompt für Hermes, der Ihnen daraufhin einen `talaria://connect`-Link oder QR-Code geben kann.

### Echtzeit-Benachrichtigungen (optional)

**TL;DR:** Talaria benachrichtigt Sie ganz ohne Einrichtung, mit einigen Minuten Verzögerung. Für Benachrichtigungen innerhalb von Sekunden installieren Sie das Plugin [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) auf Hermes und die App [ntfy](https://ntfy.sh) auf dem Telefon und aktivieren dann Einstellungen, Benachrichtigungen, Echtzeit-Benachrichtigungen.

Es ist kein Google-Dienst beteiligt. Der Push läuft über das öffentliche `ntfy.sh` oder über einen eigenen ntfy-Server, falls er innerhalb eines Tailnets liegen soll. Die README des Plugins beschreibt beides, mit einem durchgespielten Beispiel und einem Prompt für Ihren Hermes.

### Hermes die Einrichtung überlassen

**TL;DR:** Fügen Sie dies in einen Chat mit Ihrem Hermes ein, im Dashboard oder in einem Terminal. Hermes prüft Ihre Einrichtung, empfiehlt, wie Ihr Telefon die Verbindung herstellen sollte, und gibt Ihnen einen Link, der Talaria mit bereits eingetragener Adresse öffnet. Der Prompt ist auf Englisch und funktioniert unabhängig davon, in welcher Sprache Sie chatten.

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

## Aus dem Quellcode bauen

Sie benötigen JDK 21 und Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Für ein signiertes Release tragen Sie `storeFile`, `storePassword`, `keyAlias` und `keyPassword` in `keystore.properties` im Stammverzeichnis des Repositorys ein (git ignoriert die Datei) und führen dann Folgendes aus:

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[Wie der Code aufgebaut ist](architecture.md) · [Funktions- und Quellcode-Übersicht](features/README.md) · [Notizen zur Hermes-API](api/README.md) · [Automatisierte Tests](test-environment.md) · [Die Oberfläche eines Forks anpassen](fork-ui.md)

## Status

Talaria kann, was es können sollte, und befindet sich daher im Wartungsmodus: Fehlerbehebungen und Änderungen in Hermes haben Vorrang, neue Funktionen sind unwahrscheinlich. Fehlerberichte sind in den [Issues](https://github.com/0t2/hermes-talaria-android/issues) willkommen. Für eine neue Funktion ist ein Fork der schnellste Weg; der [Leitfaden zur Fork-Oberfläche](fork-ui.md) zeigt, wo Sie anfangen.

## Danksagung

Talaria ist von [hermes-conduit](https://github.com/kaishi00/hermes-conduit) inspiriert, dem iOS-Client von kaishi00, und wurde von Grund auf mit der nativen Hermes-API neu geschrieben. Benannt ist es nach den geflügelten Sandalen des Hermes. [Hermes Agent](https://github.com/NousResearch/hermes-agent) stammt von Nous Research.

## Lizenz

[MIT](../LICENSE), wie [hermes-conduit](https://github.com/kaishi00/hermes-conduit). Die in der App gebündelten Drittanbieterkomponenten behalten ihre eigenen Lizenzen. Sie sind in [app/licenses/](../app/licenses/) aufgeführt und in der App unter Einstellungen → Info.
