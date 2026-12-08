<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Il tuo Hermes Agent, nativo su Android**

Un client Android open source per la dashboard inclusa in [Hermes Agent](https://github.com/NousResearch/hermes-agent).<br>
Nessun server aggiuntivo: accede alla dashboard che usi già.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;<b>Italiano</b>&nbsp;</kbd></a>

[Download](#download) · [Registro delle modifiche](../CHANGELOG.md) · [Tutte le funzionalità](feature-list.md) · [Guida per agenti IA](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**In breve**

- Chatta con il tuo Hermes Agent dal telefono: risposte in tempo reale, chiamate agli strumenti, approvazioni, immagini e file.
- Bot, chat di gruppo, attività pianificate, bacheche Kanban e i file del tuo host Hermes, tutto in un’unica app.
- Comunica solo con la tua dashboard. Nessun account, nessuna analisi dei dati, nessun server di mezzo.

> [!NOTE]
> Talaria è un client non ufficiale. Non è realizzato, approvato né supportato da Nous Research.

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

## Funzionalità

### Chat

- Le risposte arrivano in tempo reale, con Markdown, ragionamento e chiamate agli strumenti. Ferma una risposta o invia un messaggio mentre un’altra è in corso: mettilo in coda, guida l’agente o reindirizzalo.
- Approva le chiamate agli strumenti (una volta, per la chat, sempre, oppure nega), rispondi alle domande dell’agente e forniscigli una password sudo o un segreto quando li chiede.
- Blocchi di codice con evidenziazione della sintassi, formule (KaTeX), diagrammi Mermaid, elenchi di attività e pagine HTML create dall’agente, ognuna isolata dalla rete.
- Immagini e file in entrambe le direzioni, comandi slash, reazioni, nuove chat a partire da qualsiasi risposta, utilizzo e compressione del contesto.
- Le chat si possono cercare, fissare, rinominare, archiviare e raggruppare per progetto. Le ultime chat restano leggibili offline.

### Bot e gruppi

- Ogni profilo Hermes è un bot con le sue chat, il suo modello e le sue funzionalità.
- Chat di gruppo: stanze da due a sei bot gestite direttamente da Hermes. Parla con tutti o con uno solo tramite `@name`.
- La schermata Voce: parla con un bot a mani libere. I modelli sul dispositivo capiscono quando hai finito una frase; Hermes si occupa di ascoltare e parlare.

### Il tuo host Hermes

- Sfoglia, visualizza in anteprima, modifica, carica e scarica i file sul computer che esegue Hermes.
- Attività pianificate e bacheche Kanban: crea, modifica, metti in pausa ed esegui.
- Competenze, strumenti, server MCP, plugin, fornitori e modelli per ogni profilo.

### Android

- Più dashboard, ognuna con la propria sessione. Le risposte vengono seguite in background e arrivano come notifiche a cui puoi rispondere.
- Condivisione verso Talaria da qualsiasi app, scorciatoie nel launcher, un widget per la schermata Home e un riquadro nelle Impostazioni rapide.
- Accesso con password, nel browser tramite il provider OIDC della tua dashboard, oppure scansionando un codice QR.
- Blocco dell’app con impronta, volto o blocco schermo. Intestazioni aggiuntive per ogni dashboard, per Cloudflare Access o un altro proxy.
- Schermi grandi e pieghevoli: due riquadri, due chat affiancate, scorciatoie da tastiera.
- In English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch e Italiano.

[L’elenco completo](feature-list.md) entra in ogni dettaglio.

<a id="download"></a>
## Download

Ti servono Android 9 o versioni successive e una dashboard Hermes raggiungibile dal telefono: sulla stessa rete, tramite [Tailscale](https://tailscale.com) o dietro HTTPS.

- **Google Play**: in arrivo.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: scegli un APK.

| File | Per |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Quasi tutti i telefoni e tablet degli ultimi otto anni. Scegli questo se non sei sicuro. |
| `talaria-<version>-armeabi-v7a.apk` | Telefoni meno recenti con processore a 32 bit. |
| `talaria-<version>-x86_64.apk` | Emulatori e Chromebook con processore Intel o AMD. |
| `talaria-<version>-universal.apk` | Qualsiasi dispositivo. Più pesante, perché li contiene tutti. |

Gli APK su GitHub e l’app su Google Play sono firmati con la stessa chiave, quindi puoi passare dall’uno all’altra senza perdere l’accesso.

## Per iniziare

**TL;DR:** avvia la dashboard sul tuo host Hermes, digita il suo indirizzo in Talaria, accedi. Oppure dai [il prompt qui sotto](#lascia-che-sia-il-tuo-hermes-a-configurare-tutto) al tuo Hermes: capisce quale indirizzo è raggiungibile dal tuo telefono e ti consegna un link da toccare.

1. Sul tuo host Hermes, avvia la dashboard: `hermes dashboard` (porta 9119 per impostazione predefinita). Configura lì prima i tuoi profili, modelli e account dei fornitori.
2. In Talaria, inserisci l’indirizzo della dashboard, ad esempio `http://100.64.0.1:9119` su una tailnet, e accedi.
3. Non conosci l’indirizzo? «Ti serve aiuto per connetterti?» nell’app scrive un prompt da dare a Hermes, che potrà poi fornirti un link `talaria://connect` o un codice QR.

### Notifiche in tempo reale (facoltative)

**TL;DR:** Talaria ti avvisa senza alcuna configurazione, con qualche minuto di ritardo. Per ricevere le notifiche nel giro di pochi secondi, installa il plugin [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) su Hermes e l’app [ntfy](https://ntfy.sh) sul telefono, poi attiva Impostazioni, Notifiche, Notifiche in tempo reale.

Non è coinvolto alcun servizio Google. Il push passa per il `ntfy.sh` pubblico oppure per un tuo server ntfy, se ne vuoi uno all’interno di una tailnet. Il README del plugin descrive entrambi, con un esempio completo e un prompt per il tuo Hermes.

### Lascia che sia il tuo Hermes a configurare tutto

**TL;DR:** incolla questo in una chat con il tuo Hermes, nella dashboard o in un terminale. Controlla la tua configurazione, ti consiglia come il telefono dovrebbe raggiungerlo e ti dà un link che apre Talaria con l’indirizzo già compilato. Il prompt è in inglese e funziona in qualunque lingua tu stia chattando.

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

## Compilare dal codice sorgente

Ti servono JDK 21 e Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Per una release firmata, inserisci `storeFile`, `storePassword`, `keyAlias` e `keyPassword` in `keystore.properties` nella radice del repository (git lo ignora), poi esegui:

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[Come è strutturato il codice](architecture.md) · [Mappa delle funzionalità e del codice](features/README.md) · [Note sull’API di Hermes](api/README.md) · [Test automatici](test-environment.md) · [Personalizzare l’interfaccia di un fork](fork-ui.md)

## Stato

Talaria fa ciò per cui è nato, quindi è in modalità manutenzione: hanno la precedenza le correzioni di bug e gli adeguamenti ai cambiamenti di Hermes, mentre nuove funzionalità sono poco probabili. Le segnalazioni di bug sono benvenute nelle [Issues](https://github.com/0t2/hermes-talaria-android/issues). Per una nuova funzionalità, la via più rapida è un fork, e la [guida all’interfaccia per i fork](fork-ui.md) mostra da dove partire.

## Ringraziamenti

Talaria si ispira a [hermes-conduit](https://github.com/kaishi00/hermes-conduit), il client iOS di kaishi00, ed è scritto da zero sull’API nativa di Hermes. Prende il nome dai calzari alati di Hermes. [Hermes Agent](https://github.com/NousResearch/hermes-agent) è opera di Nous Research.

## Licenza

[MIT](../LICENSE), come [hermes-conduit](https://github.com/kaishi00/hermes-conduit). I componenti di terze parti inclusi nell’app mantengono le proprie licenze, elencate in [app/licenses/](../app/licenses/) e nell’app in Impostazioni → Informazioni.
