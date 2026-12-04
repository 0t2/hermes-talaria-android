<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Votre Hermes Agent, en natif sur Android**

Un client Android open source pour le tableau de bord fourni avec [Hermes Agent](https://github.com/NousResearch/hermes-agent).<br>
Aucun serveur supplémentaire : il se connecte au tableau de bord que vous utilisez déjà.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;<b>Français</b>&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[Télécharger](#download) · [Journal des modifications](../CHANGELOG.md) · [Toutes les fonctionnalités](feature-list.md) · [Guide pour les agents d’IA](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**En bref**

- Discutez avec votre Hermes Agent depuis votre téléphone : réponses en direct, appels d’outils, autorisations, images et fichiers.
- Bots, discussions de groupe, tâches planifiées, tableaux Kanban et fichiers de votre hôte Hermes, le tout dans une seule app.
- Elle ne communique qu’avec votre propre tableau de bord. Pas de compte, pas de statistiques d’usage, aucun serveur intermédiaire.

> [!NOTE]
> Talaria est un client non officiel. Il n’est ni conçu, ni approuvé, ni pris en charge par Nous Research.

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

## Fonctionnalités

### Discussions

- Les réponses s’affichent en direct, avec Markdown, réflexion et appels d’outils. Arrêtez une réponse, ou envoyez un message pendant qu’elle s’écrit : mettez-le en file d’attente, guidez l’agent ou réorientez-le.
- Autorisez les appels d’outils (une fois, pour la discussion, toujours, ou refusez-les), répondez aux questions de l’agent et fournissez-lui un mot de passe sudo ou un secret quand il le demande.
- Blocs de code avec coloration syntaxique, formules (KaTeX), diagrammes Mermaid, listes de tâches et pages HTML créées par l’agent, chacune coupée du réseau.
- Images et fichiers dans les deux sens, commandes slash, réactions, nouvelle discussion à partir de n’importe quelle réponse, utilisation et compression du contexte.
- Les discussions peuvent être recherchées, épinglées, renommées, archivées et regroupées par projet. Les dernières discussions restent lisibles hors connexion.

### Bots et groupes

- Chaque profil Hermes est un bot, avec ses propres discussions, son modèle et ses fonctionnalités.
- Discussions de groupe : des salons de deux à six bots, gérés par Hermes lui-même. Parlez à tous à la fois, ou à un seul avec `@name`.
- L’onglet Voix : parlez à un bot sans les mains. Des modèles embarqués sur l’appareil détectent la fin de vos phrases ; Hermes se charge d’écouter et de parler.

### Votre hôte Hermes

- Parcourez, prévisualisez, modifiez, importez et téléchargez des fichiers sur l’ordinateur qui exécute Hermes.
- Tâches planifiées et tableaux Kanban : créez, modifiez, mettez en pause et lancez.
- Compétences, outils, serveurs MCP, extensions, fournisseurs et modèles de chaque profil.

### Android

- Plusieurs tableaux de bord, chacun avec sa propre session. Les réponses sont suivies en arrière-plan et arrivent sous forme de notifications auxquelles vous pouvez répondre.
- Partage vers Talaria depuis n’importe quelle app, raccourcis du lanceur, widget d’écran d’accueil et vignette dans les réglages rapides.
- Connexion par mot de passe, dans le navigateur via le fournisseur OIDC de votre tableau de bord, ou en scannant un QR code.
- Verrouillage de l’application par empreinte digitale, visage ou verrouillage de l’écran. En-têtes supplémentaires par tableau de bord pour Cloudflare Access ou un autre proxy.
- Grands écrans et appareils pliables : deux volets, deux discussions côte à côte, raccourcis clavier.
- En English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch et Italiano.

[La liste complète](feature-list.md) entre dans tous les détails.

<a id="download"></a>
## Téléchargement

Il vous faut Android 9 ou version ultérieure, et un tableau de bord Hermes accessible depuis votre téléphone : sur le même réseau, via [Tailscale](https://tailscale.com) ou derrière HTTPS.

- **Google Play** : bientôt disponible.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)** : choisissez un APK.

| Fichier | Pour |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Presque tous les téléphones et tablettes des huit dernières années. Choisissez celui-ci en cas de doute. |
| `talaria-<version>-armeabi-v7a.apk` | Les téléphones plus anciens dotés d’un processeur 32 bits. |
| `talaria-<version>-x86_64.apk` | Les émulateurs et Chromebooks équipés d’un processeur Intel ou AMD. |
| `talaria-<version>-universal.apk` | Tous les appareils. Plus volumineux, car il contient tous les précédents. |

Les APK de GitHub et l’app de Google Play sont signés avec la même clé : vous pouvez passer de l’un à l’autre sans perdre votre connexion.

## Premiers pas

1. Sur votre hôte Hermes, lancez le tableau de bord : `hermes dashboard` (port 9119 par défaut). Configurez-y d’abord vos profils, vos modèles et vos comptes de fournisseurs.
2. Dans Talaria, saisissez l’adresse du tableau de bord, par exemple `http://100.64.0.1:9119` sur un tailnet, puis connectez-vous.
3. Vous ne connaissez pas l’adresse ? « Besoin d’aide pour vous connecter ? », dans l’app, rédige un prompt à transmettre à Hermes, qui pourra ensuite vous fournir un lien `talaria://connect` ou un QR code.

## Compiler depuis les sources

Il vous faut le JDK 21 et Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Pour une version de production signée, indiquez `storeFile`, `storePassword`, `keyAlias` et `keyPassword` dans `keystore.properties` à la racine du dépôt (git l’ignore), puis :

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[Organisation du code](architecture.md) · [Carte des fonctionnalités et du code](features/README.md) · [Notes sur l’API Hermes](api/README.md) · [Tests automatisés](test-environment.md) · [Personnaliser l’interface d’un fork](fork-ui.md)

## État du projet

Talaria fait ce pour quoi il a été conçu ; il est donc en mode maintenance : les corrections de bugs et les évolutions de Hermes passent en premier, et de nouvelles fonctionnalités sont peu probables. Les signalements de bugs sont les bienvenus dans les [Issues](https://github.com/0t2/hermes-talaria-android/issues). Pour une fonctionnalité, le plus rapide est de créer un fork ; le [guide de l’interface pour les forks](fork-ui.md) indique par où commencer.

## Remerciements

Talaria s’inspire de [hermes-conduit](https://github.com/kaishi00/hermes-conduit), le client iOS de kaishi00, et a été écrit de zéro sur l’API native de Hermes. Il doit son nom aux sandales ailées d’Hermes. [Hermes Agent](https://github.com/NousResearch/hermes-agent) est développé par Nous Research.

## Licence

[MIT](../LICENSE), comme [hermes-conduit](https://github.com/kaishi00/hermes-conduit). Les composants tiers inclus dans l’app conservent leurs propres licences, répertoriées dans [app/licenses/](../app/licenses/) et dans Paramètres → À propos, dans l’app.
