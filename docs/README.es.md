<div align="center">

<img src="images/icon.svg" width="72" height="72" alt="">

# Talaria

**Tu Hermes Agent, nativo en Android**

Un cliente Android de código abierto para el panel que incluye [Hermes Agent](https://github.com/NousResearch/hermes-agent).<br>
Sin servidor adicional: inicia sesión en el panel que ya tienes en marcha.

<a href="../README.md"><kbd>&nbsp;English&nbsp;</kbd></a>
<a href="README.zh-TW.md"><kbd>&nbsp;繁體中文&nbsp;</kbd></a>
<a href="README.zh-CN.md"><kbd>&nbsp;简体中文&nbsp;</kbd></a>
<a href="README.ja.md"><kbd>&nbsp;日本語&nbsp;</kbd></a>
<a href="README.ko.md"><kbd>&nbsp;한국어&nbsp;</kbd></a>
<a href="README.es.md"><kbd>&nbsp;<b>Español</b>&nbsp;</kbd></a>
<a href="README.pt-BR.md"><kbd>&nbsp;Português&nbsp;</kbd></a>
<a href="README.fr.md"><kbd>&nbsp;Français&nbsp;</kbd></a>
<a href="README.de.md"><kbd>&nbsp;Deutsch&nbsp;</kbd></a>
<a href="README.it.md"><kbd>&nbsp;Italiano&nbsp;</kbd></a>

[Descarga](#download) · [Registro de cambios](../CHANGELOG.md) · [Todas las funciones](feature-list.md) · [Guía para agentes de IA](../AGENTS.md)

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](../LICENSE)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)](#download)

</div>

<br>

**En resumen**

- Chatea con tu Hermes Agent desde el teléfono: respuestas en tiempo real, llamadas a herramientas, aprobaciones, imágenes y archivos.
- Bots, chats grupales, tareas programadas, tableros Kanban y los archivos de tu host de Hermes, todo en una sola app.
- Solo se comunica con tu propio panel. Sin cuentas, sin analíticas y sin ningún servidor intermedio.

> [!NOTE]
> Talaria es un cliente no oficial. Nous Research no lo ha creado, ni lo respalda ni ofrece soporte para él.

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

## Funciones

### Chat

- Las respuestas llegan en tiempo real, con Markdown, razonamiento y llamadas a herramientas. Detén una respuesta o envía un mensaje mientras otra está en curso: déjalo en cola, da indicaciones al agente o redirígelo.
- Aprueba llamadas a herramientas (una vez, en este chat, siempre, o deniégalas), responde a las preguntas del agente y dale una contraseña de sudo o un secreto cuando te lo pida.
- Bloques de código con resaltado de sintaxis, fórmulas (KaTeX), diagramas Mermaid, listas de tareas y las páginas HTML que crea el agente, cada una aislada de la red.
- Imágenes y archivos en ambos sentidos, comandos con barra, reacciones, ramas desde cualquier respuesta, uso y compresión del contexto.
- Puedes buscar, fijar, renombrar, archivar y agrupar los chats por proyecto. Los últimos chats se pueden leer sin conexión.

### Bots y grupos

- Cada perfil de Hermes es un bot con sus propios chats, modelo y capacidades.
- Chats grupales: salas de dos a seis bots que gestiona el propio Hermes. Habla con todos a la vez o con uno solo mediante `@name`.
- La pantalla Voz: habla con un bot sin usar las manos. Los modelos del dispositivo detectan cuándo has terminado una frase; Hermes se encarga de escuchar y de hablar.

### Tu host de Hermes

- Explora, previsualiza, edita, sube y descarga archivos del equipo donde se ejecuta Hermes.
- Tareas programadas y tableros Kanban: créalos, edítalos, páusalos y ejecútalos.
- Habilidades, herramientas, servidores MCP, complementos, proveedores y modelos de cada perfil.

### Android

- Varios paneles, cada uno con su propia sesión. Las respuestas se siguen en segundo plano y llegan como notificaciones que puedes responder.
- Comparte con Talaria desde cualquier app, accesos directos del launcher, un widget en la pantalla de inicio y un botón en los ajustes rápidos.
- Inicia sesión con una contraseña, en el navegador a través del proveedor OIDC de tu panel o escaneando un código QR.
- Bloqueo de la aplicación con huella, rostro o bloqueo de pantalla. Cabeceras adicionales por panel para Cloudflare Access u otro proxy.
- Pantallas grandes y plegables: dos paneles, dos chats en paralelo y atajos de teclado.
- En English, 繁體中文, 简体中文, 日本語, 한국어, Español, Português, Français, Deutsch e Italiano.

[La lista completa](feature-list.md) entra en todos los detalles.

<a id="download"></a>
## Descarga

Necesitas Android 9 o posterior y un panel de Hermes al que tu teléfono pueda llegar: en la misma red, a través de [Tailscale](https://tailscale.com) o detrás de HTTPS.

- **Google Play**: próximamente.
- **[GitHub Releases](https://github.com/0t2/hermes-talaria-android/releases/latest)**: elige un APK.

| Archivo | Para |
| --- | --- |
| `talaria-<version>-arm64-v8a.apk` | Casi cualquier teléfono o tablet de los últimos ocho años. Elige este si tienes dudas. |
| `talaria-<version>-armeabi-v7a.apk` | Teléfonos más antiguos con procesador de 32 bits. |
| `talaria-<version>-x86_64.apk` | Emuladores y Chromebooks con procesador Intel o AMD. |
| `talaria-<version>-universal.apk` | Cualquier dispositivo. Ocupa más porque incluye todos los anteriores. |

Los APK de GitHub y la app de Google Play están firmados con la misma clave, así que puedes cambiar de uno a otro sin perder la sesión.

## Primeros pasos

**TL;DR:** inicia el panel en tu host de Hermes, escribe su dirección en Talaria e inicia sesión. O dale [el prompt de más abajo](#deja-que-tu-hermes-lo-configure) a tu Hermes: averigua a qué dirección puede llegar tu teléfono y te entrega un enlace que solo tienes que tocar.

1. En tu host de Hermes, inicia el panel: `hermes dashboard` (puerto 9119 de forma predeterminada). Configura allí primero tus perfiles, modelos y cuentas de proveedores.
2. En Talaria, introduce la dirección del panel, por ejemplo `http://100.64.0.1:9119` en una tailnet, e inicia sesión.
3. ¿No sabes cuál es la dirección? «¿Necesitas ayuda para conectarte?» en la app redacta un prompt para Hermes, que luego puede darte un enlace `talaria://connect` o un código QR.

### Notificaciones en tiempo real (opcional)

**TL;DR:** Talaria te avisa sin configurar nada, con unos minutos de retraso. Para recibir las notificaciones en cuestión de segundos, instala el complemento [Talaria Notify](https://github.com/0t2/hermes-talaria-notify) en Hermes y la app [ntfy](https://ntfy.sh) en el teléfono, y luego activa Ajustes, Notificaciones, Notificaciones en tiempo real.

No interviene ningún servicio de Google. El push pasa por el `ntfy.sh` público o por un servidor ntfy propio, si lo quieres dentro de una tailnet. El README del complemento explica ambas opciones, con un ejemplo práctico y un prompt para tu Hermes.

### Deja que tu Hermes lo configure

**TL;DR:** pega esto en un chat con tu Hermes, en el panel o en una terminal. Revisa tu instalación, te recomienda cómo debería conectarse tu teléfono y te da un enlace que abre Talaria con la dirección ya rellenada. El prompt está en inglés y funciona sea cual sea el idioma en el que chatees.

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

## Compilar desde el código fuente

Necesitas JDK 21 y Android SDK Platform 37.2.

```sh
git clone https://github.com/0t2/hermes-talaria-android.git
cd hermes-talaria-android
./gradlew :app:assembleDebug         # debug APK
./gradlew :app:testDebugUnitTest     # unit tests
```

Para una versión de lanzamiento firmada, pon `storeFile`, `storePassword`, `keyAlias` y `keyPassword` en `keystore.properties` en la raíz del repositorio (git lo ignora) y luego ejecuta:

```sh
./gradlew :app:assembleRelease -PabiSplits   # one APK per processor, plus a universal one
./gradlew :app:bundleRelease                 # the app bundle for Google Play
```

[Cómo está organizado el código](architecture.md) · [Mapa de funciones y código](features/README.md) · [Notas sobre la API de Hermes](api/README.md) · [Pruebas automatizadas](test-environment.md) · [Personalizar la interfaz de un fork](fork-ui.md)

## Estado

Talaria hace lo que se propuso hacer, así que está en modo de mantenimiento: la prioridad son las correcciones de errores y los cambios de Hermes, y es poco probable que lleguen funciones nuevas. Los informes de errores son bienvenidos en [Issues](https://github.com/0t2/hermes-talaria-android/issues). Si quieres una función, lo más rápido es hacer un fork; la [guía de la interfaz para forks](fork-ui.md) te indica por dónde empezar.

## Agradecimientos

Talaria se inspira en [hermes-conduit](https://github.com/kaishi00/hermes-conduit), el cliente para iOS de kaishi00, y está escrito desde cero sobre la API nativa de Hermes. Debe su nombre a las sandalias aladas de Hermes. [Hermes Agent](https://github.com/NousResearch/hermes-agent) es obra de Nous Research.

## Licencia

[MIT](../LICENSE), igual que [hermes-conduit](https://github.com/kaishi00/hermes-conduit). Los componentes de terceros incluidos en la app conservan sus propias licencias, que se enumeran en [app/licenses/](../app/licenses/) y en Ajustes → Acerca de dentro de la app.
