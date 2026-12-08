<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Seu Hermes Agent, nativo no Android**

Um cliente Android de código aberto para o painel que vem com o [Hermes Agent](https://github.com/NousResearch/hermes-agent).<br>
Sem servidor extra: ele entra no painel que você já usa.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;Español&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;<b>Português</b>&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[Download](#download) · [Registro de alterações](../CHANGELOG.md) · [Todos os recursos](feature-list.md) · [Guia para agentes de IA](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**Resumindo**

- Converse com seu Hermes Agent pelo celular: respostas em tempo real, chamadas de ferramentas, aprovações, imagens e arquivos.
- Bots, chats em grupo, tarefas agendadas, quadros Kanban e os arquivos do seu host do Hermes, tudo em um só app.
- Ele se comunica só com o seu próprio painel. Sem conta, sem análises e sem nenhum servidor no meio do caminho.

> [!NOTE]
> O Talaria é um cliente não oficial. Ele não é feito, endossado nem mantido pela Nous Research.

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

## Recursos

### Chat

- As respostas chegam em tempo real, com Markdown, raciocínio e chamadas de ferramentas. Interrompa uma resposta ou envie uma mensagem enquanto outra está em andamento: coloque-a na fila, oriente o agente ou redirecione-o.
- Aprove chamadas de ferramentas (uma vez, neste chat, sempre, ou negue), responda às perguntas do agente e informe uma senha de sudo ou um segredo quando ele pedir.
- Blocos de código com realce de sintaxe, fórmulas (KaTeX), diagramas Mermaid, listas de tarefas e páginas HTML criadas pelo agente, cada uma isolada da rede.
- Imagens e arquivos nos dois sentidos, comandos de barra, reações, ramificações a partir de qualquer resposta, uso e compactação do contexto.
- Os chats podem ser pesquisados, fixados, renomeados, arquivados e agrupados por projeto. Os últimos chats continuam disponíveis off-line.

### Bots e grupos

- Cada perfil do Hermes é um bot com seus próprios chats, modelo e recursos.
- Chats em grupo: salas de dois a seis bots que o próprio Hermes gerencia. Fale com todos ou com um só usando `@name`.
- A tela Voz: converse com um bot sem usar as mãos. Modelos no próprio aparelho percebem quando você terminou uma frase; o Hermes cuida de ouvir e falar.

### Seu host do Hermes

- Navegue, visualize, edite, envie e baixe arquivos do computador que executa o Hermes.
- Tarefas agendadas e quadros Kanban: crie, edite, pause e execute.
- Habilidades, ferramentas, servidores MCP, plugins, provedores e modelos de cada perfil.

### Android

- Vários painéis, cada um com sua própria sessão. As respostas são acompanhadas em segundo plano e chegam como notificações que você pode responder.
- Compartilhe com o Talaria a partir de qualquer app, atalhos no launcher, um widget na tela inicial e um bloco nas configurações rápidas.
- Entre com uma senha, no navegador pelo provedor OIDC do seu painel ou escaneando um QR code.
- Bloqueio do app com impressão digital, rosto ou bloqueio de tela. Cabeçalhos extras por painel para o Cloudflare Access ou outro proxy.
- Telas grandes e dobráveis: dois painéis, dois chats lado a lado e atalhos de teclado.
- Em English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch e Italiano.

[A lista completa](feature-list.md) traz todos os detalhes.

<a id="download"></a>
## Download

Você precisa do Android 9 ou mais recente e de um painel do Hermes que o celular consiga acessar: na mesma rede, pelo [Tailscale](https://tailscale.com) ou atrás de HTTPS.

- **Google Play**: em breve.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: escolha um APK.

| Arquivo | Para |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Quase todos os celulares e tablets dos últimos oito anos. Escolha este se estiver em dúvida. |
| `talaria-<version>-armeabi-v7a.apk` | Celulares mais antigos com processador de 32 bits. |
| `talaria-<version>-x86_64.apk` | Emuladores e Chromebooks com processador Intel ou AMD. |
| `talaria-<version>-universal.apk` | Qualquer aparelho. É maior porque inclui todos os anteriores. |

Os APKs do GitHub e o app do Google Play são assinados com a mesma chave, então você pode trocar de um para o outro sem perder o login.

## Primeiros passos

**TL;DR:** inicie o painel no seu host do Hermes, digite o endereço dele no Talaria e entre. Ou passe [o prompt abaixo](#deixe-o-seu-hermes-configurar) ao seu Hermes: ele descobre qual endereço o seu celular consegue alcançar e lhe entrega um link para tocar.

1. No seu host do Hermes, inicie o painel: `hermes dashboard` (porta 9119 por padrão). Configure lá primeiro seus perfis, modelos e contas de provedores.
2. No Talaria, digite o endereço do painel, como `http://100.64.0.1:9119` em uma tailnet, e entre.
3. Não sabe o endereço? A opção “Precisa de ajuda para conectar?” no app escreve um prompt para você passar ao Hermes, que então pode lhe entregar um link `talaria://connect` ou um QR code.

### Notificações em tempo real (opcional)

**TL;DR:** o Talaria notifica você sem nenhuma configuração, com alguns minutos de atraso. Para receber notificações em segundos, instale o plugin [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) no Hermes e o app [ntfy](https://ntfy.sh) no celular e depois ative Configurações, Notificações, Notificações em tempo real.

Nenhum serviço do Google é envolvido. O push passa pelo `ntfy.sh` público ou por um servidor ntfy seu, caso queira um dentro de uma tailnet. O README do plugin traz as duas opções, com um exemplo prático e um prompt para o seu Hermes.

### Deixe o seu Hermes configurar

**TL;DR:** cole isto em um chat com o seu Hermes, no painel ou em um terminal. Ele verifica a sua instalação, recomenda como o seu celular deve se conectar e lhe dá um link que abre o Talaria com o endereço já preenchido. O prompt está em inglês e funciona em qualquer idioma em que você converse.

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

## Compilar a partir do código-fonte

Você precisa do JDK 21 e do Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Para uma versão de lançamento assinada, coloque `storeFile`, `storePassword`, `keyAlias` e `keyPassword` em `keystore.properties` na raiz do repositório (o git ignora esse arquivo) e depois execute:

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[Como o código é organizado](architecture.md) · [Mapa de recursos e código](features/README.md) · [Notas sobre a API do Hermes](api/README.md) · [Testes automatizados](test-environment.md) · [Personalizar a interface de um fork](fork-ui.md)

## Status

O Talaria faz o que se propôs a fazer, por isso está em modo de manutenção: correções de bugs e mudanças no Hermes vêm primeiro, e novos recursos são pouco prováveis. Relatos de bugs são bem-vindos em [Issues](https://github.com/0t2/hermes-talaria-android/issues). Para um recurso novo, um fork é o caminho mais rápido, e o [guia de interface para forks](fork-ui.md) mostra por onde começar.

## Agradecimentos

O Talaria se inspira no [hermes-conduit](https://github.com/kaishi00/hermes-conduit), o cliente para iOS de kaishi00, e foi escrito do zero sobre a API nativa do Hermes. Seu nome vem das sandálias aladas de Hermes. O [Hermes Agent](https://github.com/NousResearch/hermes-agent) é da Nous Research.

## Licença

[MIT](../LICENSE), assim como o [hermes-conduit](https://github.com/kaishi00/hermes-conduit). Os componentes de terceiros incluídos no app mantêm suas próprias licenças, listadas em [app/licenses/](../app/licenses/) e em Configurações → Sobre no app.
