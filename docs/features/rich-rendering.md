# Rich rendering in a chat

In one-to-one replies and room Markdown, tapping an HTTP or HTTPS link shows its full address before
opening it. Other schemes render as plain labels. In replies where files can be opened, links to Hermes
host paths go straight to Talaria's file viewer. Chat history JSON and attached image JSON and base64
are decoded off the UI thread.

Rich content in a chat that Talaria did not draw when this was written, and how to build it on
Android against a **stock** Hermes dashboard. Server source read at v0.23.5 (`refs/hermes-agent`,
commit `a428f53`). Nothing here was run: no build, no emulator, no server.
Claims that rest on reading alone are in the numbered UNVERIFIED list at the end, marked `[U<n>]`.

## 1. Findings that shape the work

1. **`::preview` is stock Hermes, not a plugin convention.** It is the one transcript directive
   Hermes Desktop ships in core (`website/docs/developer-guide/desktop-plugin-sdk.md:1153-1177`,
   `apps/desktop/src/components/assistant-ui/inline-preview-directive.tsx`), and the core system
   prompt teaches it to the model (`agent/prompt_builder.py:685-704`).
2. **The model is only told about it in a `desktop` session.** The prompt hint is picked by the
   session's `source` (`tui_gateway/agent_factory.py:29-43`). A dashboard session with no `source`
   is `tui`, whose hint says nothing about Markdown, math or `::preview` and says `MEDIA:` is not
   picked up (`prompt_builder.py:679-684`). Talaria sends no `source` (`ChatConnection.kt:418-438`),
   so chats it creates are `tui`.
   Chats made in Desktop and opened in Talaria already carry the desktop hint. See 2.
3. **The Markdown library already covers more than the app uses.** Read from the 0.46.0 AAR in the
   Gradle cache (no sources jar there) `[U2]`:
   - Task lists: parsed and drawn. The base checkbox draws a text "x"; the m3 artifact has a Material
     `Checkbox` version (`com.mikepenz.markdown.m3.elements.MarkdownCheckBox`).
   - Code blocks: a top bar with the language and a copy button exists (`MarkdownCodeTopBar`,
     `MarkdownCodeBackground(showHeader, language, code)`), off by default. No syntax colours in
     the two artifacts the app depends on.
   - `==highlight==`, strikethrough, tables, GitHub alerts: drawn.
   - Math: the parser (JetBrains `markdown` 0.7.17, GFM flavour) makes `INLINE_MATH` / `BLOCK_MATH`
     nodes for `$…$` / `$$…$$`; the renderer prints their source unchanged.
   - HTML: no handling. A block that starts with a tag (`<details>`, `<div>`) reaches no component
     and probably draws **nothing**, so that part of a reply is missing today `[U2]`.
   - Streaming: `rememberMarkdownState(content, retainState = …)` and a `StreamingMarkdownState`
     with `append()` exist; the app uses neither.
   - Hooks the rest of this spec uses: `markdownComponents(codeFence, codeBlock, checkbox, custom)`,
     `markdownAnnotator { }` (per inline node), `markdownInlineContent`. Licence: Apache-2.0 (its POM).

**Plugin cards are out.** Desktop plugins' directives (`::richui{…}`) and cards that an optional
server plugin supplies have nothing to draw them from on a stock server. Voice is out too.

## 2. Decision first: the session's `source`

| | Send nothing (today, `tui`) | Send `source: "desktop"` on `session.create` |
|---|---|---|
| Model is told | files only, and that `MEDIA:` does not work | full Markdown, `$…$` math, task lists, `MEDIA:`, `::preview`, and that widgets can "talk back" |
| Tools | as configured | plus toolsets `project`, `desktop_ui`, `catalog` (`agent_factory.py:340-345`, `toolsets.py:67`); their window requests are already declined with 4404 (`ChatConnection.kt:568`) |
| Cost | models still write fences, `$$` and task lists unprompted, but `::preview` almost never appears | the agent may try Desktop-only tools and get declines. A full-screen preview can offer text for the user to send (4.4). |

Recommendation: build items 1, 2, 3, 5, 6, 7 first; they pay off under either choice. Switch to
`source: "desktop"` in the same change that ships `::preview` (item 4), after trying it against a
test server `[U6]`. Without it, item 4 only helps chats that were started elsewhere.

## 3. Shared pieces

**`ReplySegments` (new, `chat/ReplySegments.kt`, pure Kotlin).** One line-based pass over a reply
that tracks code fences and returns blocks: `Markdown(text)`, `Preview(file)`, `Page(html)`,
`Fold(summary, body)`, `Math(source)`. Everything else stays inside the Markdown text and is handled
by the library's hooks. `AssistantMessage` (`TranscriptScreen.kt:512-549`) draws the blocks in a
`Column`. This is the only parser the app owns, so it is where the JVM tests go.

**A "last block may be unfinished" flag.** `MessageMarkdown` gets `streaming: Boolean`
(`state.running` and this is the newest `AssistantItem`). Rule: a formula, diagram or preview that is the last thing in a
streaming reply shows as source until more text follows it or the reply ends. Drawing half a chart
only produces errors.

**`SandboxedWeb` (new, `ui/transcript/WebBlocks.kt`).** One `AndroidView` wrapper around `WebView`
with the settings of section 5. Used by Mermaid, block math and HTML pages. In the list it takes no
touches (the chat scrolls over it); a tap opens the same content full screen, where it scrolls and
zooms.

**Long lists.** Three rules for every block that is expensive:
- Reserve a height from the first frame: the height measured last time (in-memory map keyed by
  content hash, width and theme), else a fixed placeholder. The list is reversed
  (`TranscriptScreen.kt:429-446`), so an item that grows moves what the reader is looking at.
- Create a `WebView` only while its row is composed, and cap how many are alive (say 4); beyond that
  show the placeholder with "Tap to draw". A cheaper variant, drawing the finished page to a bitmap
  and dropping the `WebView`, is worth trying later `[U11]`.
- Parse off the main thread and keep the previous result on screen while streaming
  (`retainState = true`). Highlight a code block only once its fence is closed.

**Dark theme.** Every web block gets the theme as CSS variables and `color-scheme` before any other
style, and a transparent background. The cache key includes light/dark, so a theme switch redraws.
Turn the WebView's own automatic darkening off, or it re-colours pages a second time `[U12]`.

**Selection and copy.** Replies sit in a `SelectionContainer` (`TranscriptScreen.kt:527`). Native
text, code included, stays selectable. A web block is not part of the selection, so each card needs
"Copy source". Inline content placed with `appendInlineContent` must pass the source as its
alternate text, or a copied sentence loses its formula.

## 4. The items

### 4.1 Code blocks: colours, language label, copy

- **Sees:** a rounded block with a header (language on the left, copy on the right), coloured code,
  sideways scroll for long lines.
- **Source:** fenced blocks, ` ```kotlin `. The language is the fence's info string. An unclosed
  fence is still a code block to the end of the text, so a block being written already looks like
  code.
- **Options:**
  1. The same author's `com.mikepenz:multiplatform-markdown-renderer-code` artifact, which wraps
     `dev.snipme:highlights` and plugs into `codeFence` / `codeBlock`. I could not check that it
     exists at 0.46.0, its API, its language list or licence from here `[U1]`.
  2. `dev.snipme:highlights` directly, with our own composable. Same caveat.
  3. A small regex highlighter of our own (strings, comments, numbers, a keyword set per language).
  4. No colours: turn on the header only (`showHeader = true`), zero new dependencies.
- **Recommendation:** 4 now (S), then 1 if it checks out (S more). Write the header ourselves if the
  built-in one cannot show "Copied" feedback. Languages the highlighter does not know stay plain
  monospace; `mermaid` goes to 4.3.
- **Streaming:** plain monospace while the fence is open; colour once it closes. Re-colouring a
  growing block on every delta is quadratic.
- **Dark:** two palettes chosen from `MaterialTheme.colorScheme` brightness.
- **Lands in:** `MessageMarkdown.kt` (`components`), new `ui/transcript/CodeBlock.kt`.

### 4.2 Math

- **Sees:** `$$ … $$` drawn as a formula on its own line; tap for full screen.
- **Source:** model text. The desktop hint says "math via `$...$`" (`prompt_builder.py:690`). Stock
  Desktop renders it with KaTeX (`apps/desktop/package.json:138`, `markdown-text.tsx:79-81`) and
  guards against `$5 and $10` reading as math (`markdown-preprocess.ts:675,736,809`). Block math is
  `$$` / `\[` on a line of its own, or a one-line `$$…$$`.
- **Options:**
  1. `SandboxedWeb` + KaTeX shipped in `assets/` (script, stylesheet, fonts). Same engine as
     Desktop. One WebView per block formula; not usable inside a line of text.
  2. A native LaTeX library drawing to a `Canvas` (JLaTeXMath ports such as noties'
     `jlatexmath-android`, or AndroidMath). Would work inline through `markdownInlineContent`. I could
     not check maintenance, versions or licences `[U1]`, and their LaTeX coverage differs from KaTeX.
  3. Leave as source.
- **Recommendation:** 1 for block formulas (M, or S once Mermaid exists). Inline `$x$` stays source in
  the first version, set in monospace through `markdownAnnotator`, and only when the content looks
  like math (Desktop's test: a `\command` or one of `+*/=<>^_{}`). Option 2 is the later route to
  drawn inline math (L); do it only if formulas turn out to be common.
- **Streaming:** an unclosed `$$` is text. A closed one at the tail waits (section 3).
- **Lands in:** `ReplySegments` (block detection, outside fences), `WebBlocks.kt`, `assets/web/`.

### 4.3 Mermaid

- **Sees:** a fenced `mermaid` block drawn as a diagram, with "Copy source" and "Couldn't draw this
  diagram" plus the source when it fails.
- **Source:** ` ```mermaid ` fences. Stock Desktop draws them
  (`apps/desktop/src/components/assistant-ui/embeds/`) `[U16]`.
- **Options:** Mermaid is a JavaScript library; there is no native renderer. So: `SandboxedWeb` with
  `mermaid.min.js` from `assets/`, or from a CDN (with integrity hashes), or leave as code.
- **Recommendation:** assets (M). It works on a tailnet with no internet, makes no third-party
  request, and cannot change under us. The cost is APK size, a few MB `[U1]`. Initialise with
  `securityLevel: 'strict'` and pass the source as a JSON string, never pasted into the HTML.
  Cap the source size; over the cap show code.
- **Streaming / lists / dark:** section 3. Theme through Mermaid's `base` theme and variables taken
  from the Material colours.
- **Lands in:** `codeFence` component in `MessageMarkdown.kt` → `WebBlocks.kt`.

### 4.4 HTML the agent writes

**Diagrams inside HTML.** After the document finishes loading, Talaria looks for undrawn Mermaid
blocks in the page, including Mermaid code fences converted to HTML and plain preformatted flowcharts.
It keeps the legend and other HTML in place. The same sandbox draws the diagram using the bundled
library when the page has no renderer. The WebView keeps its null origin and network policy. Existing
SVGs are left alone. The first 12 eligible blocks of up to 20,000 characters each are handled. Failed
diagrams keep their source and an explanation. Interactive viewers offer fit, source and copy controls.


**`::preview` (stock).**
- **Text convention:** `::preview{file="path.html"}`, by the prompt "alone on its own line"
  (`prompt_builder.py:693-694`). Desktop's grammar (`apps/desktop/src/lib/transcript-directives.ts:64-71,175`):
  `::name{…}` where a word can start (so `std::preview` is not one), name `[a-z][a-z0-9-]{0,63}`,
  body up to 2048 characters without braces, attributes `key="value"` or `key='value'`. Not a directive: one inside a
  code fence, a code span, a quote or a table. A preview
  with no `file` stays text. A file that is not `.html` / `.htm` / `.xhtml` is shown like a `MEDIA:`
  file.
- **The file:** written by the agent on its host. Desktop resolves a relative path against the
  session's working folder (`inline-preview-directive.tsx:375-377`) `[U7]`. Read it with
  `GET /api/fs/read-data-url` (`MediaApi.read`, 16 MiB limit); refuse to draw over 4 MiB and require valid UTF-8.
- **Sees:** a card in the reply, as tall as its content up to a cap (Desktop 1200 px),
  foot faded when cut. Tap opens it full screen, interactive. If the file cannot be read or the page
  never measures itself within 20 s, the ordinary file chip.
- **Theme contract** (`prompt_builder.py:695-698`): before the file's own styles inject
  `--foreground`, `--muted-foreground`, `--accent`, `--border`, `--card`, the app font, zero margins
  and a transparent background.
- **`window.hermes.send`:** when a file preview is open full screen, a compatible WebView accepts a prompt of up to 500 characters from its main frame. `data-hermes-send` controls use the same path. The native confirmation shows the exact text and sends it as a visible message to the owning chat only after the user taps Send. It then returns the send receipt to the page. Inline cards and HTML written into the reply return `undelivered`.
- **HTML attachments.** Tap a file in a reply to open it beside the chat when the chat has at least
  760 dp of width, or full screen on a smaller device. The file viewer and Files share a source
  switch and an isolated WebView without a chat bridge. When `GET /api/fs/read-text` only returns
  an excerpt, fetch the complete page through `GET /api/fs/read-data-url` with the same profile and
  session. If the read fails or exceeds 4 MiB, keep the excerpt as text.
- **Gateway previews.** A live `preview.open` can open a local HTML file beside the foreground chat.
  On a phone, tap the offer to open the preview. Replayed events and website links always require a
  tap. A matching `preview.close` withdraws the offer and closes its preview. Files opened separately
  from a reply stay open.
  A website opens in a browser Custom Tab outside the chat WebView. For loopback addresses the shortcut shows a device-only label. A dialog shows the full address and waits for an explicit open, copy or cancel. Closing the tab returns to the chat.
  Reopening a chat shows a Preview button for the latest website or local HTML file in its loaded
  history. The client reads stored preview calls (including grouped calls), HTML writes and preview directives.
  Dismissing the shortcut leaves the original message and files intact. A later preview can reuse the same address.
  Files in this chat also lists earlier preview calls. For a live offer without a stored
  call, the account and profile's disk cache remembers the path or URL for that chat, omitting URLs with a query or fragment. A restored
  page always waits for a tap and reads the file again when opened.
- **Streaming:** never draw while the reply runs; the file is often half written
  (`inline-preview-directive.tsx:379-383`). Re-read the file when the row comes back on screen and
  the copy is older than 30 s, because the agent rewrites the same file in later replies.
- **Size:** L. It carries `ReplySegments`, `SandboxedWeb` and the full-screen page.

**HTML pages written into the reply.** A line that starts with a page tag (`<div`, `<table`, `<svg`,
`<style`, `<!doctype html` …) outside a fence can be drawn as a page card. Stock Hermes does not
teach the model this. Stock Desktop passes raw HTML through its
Markdown renderer instead (`apps/desktop/src/lib/markdown-html-depth.ts:2-4`). On a stock server such
blocks are rare, but today they probably vanish `[U2]`. Recommendation: after `::preview` exists,
detect them in `ReplySegments` and show a collapsed "HTML" card that opens the same sandboxed page on
a tap (S). Do not draw them inline unasked: nobody told the model the page would run.

### 4.5 Task lists and small inline HTML

- **Task lists** (`- [ ]`, `- [x]`): already drawn. Pass
  `checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) }` from the m3 package so it
  is a Material checkbox `[U3]`. Read-only. Size S.
- **`<details><summary>`:** a block. `ReplySegments` cuts it out; draw it with the existing
  `Disclosure` (`TranscriptScreen.kt:621-636`), body rendered as Markdown. An unclosed `<details>`
  stays text. Size S.
- **`<mark>`, `<kbd>`, `<sub>`, `<sup>`, `<br>`**: inline. Options: (a) handle the
  parser's `HTML_TAG` nodes in `markdownAnnotator`, pushing a `SpanStyle` at an allowed opening tag
  and popping at its closing tag, with a depth counter so an unclosed tag never pops too far `[U4]`;
  (b) rewrite before parsing: `<mark>x</mark>` → `==x==`, `<kbd>x</kbd>` → a code span, `<br>` → a
  hard break, and leave `sub` / `sup`. Recommendation: (a), falling back to (b). Any other tag, and
  every tag in code, stays text. Size S to M.

### 4.6 Full-screen image viewer

- **Sees:** tap a picture in a chat; it opens full screen over black. Pinch and double-tap zoom, drag
  while zoomed, swipe sideways through the chat's pictures, tap outside the picture or use Back to close, Share and
  Save in a top bar.
- **Source:** the pictures already in the transcript, in order: `UserItem.images` and the image
  paths in `AssistantItem.media` (`Transcript.kt:16-34,213`). Only pages of the chat loaded so far.
- **Options:** (a) foundation `HorizontalPager` plus our own gesture code; the hard part is handing a
  drag at the picture's edge over to the pager. (b) A zoom modifier library such as
  `me.saket.telephoto:zoomable` or `net.engawapg.lib:zoomable`; not checked `[U1]`.
- **Recommendation:** (b) if one fits the Compose BOM in use, else (a). M either way.
- **Details:** `MediaLoader` samples a preview to fit the long side of its card, up to 1568 px.
  Chat windows share a preview budget of one eighth of the heap, up to 48 MiB. Reads and
  cached pictures are scoped to one sign-in, profile, chat and path. A new screen checks
  each visible preview once through `GET /api/fs/read-data-url`. It sends the cached `ETag`
  with `If-None-Match` and reuses the bitmap on a 304. Without a tag, or when a larger
  preview is needed, it requests the bytes. Concurrent checks share a read separately
  from downloads of originals. The viewer decodes up to 4096 px and keeps that copy
  out of the preview cache. Share and Save
  use the file's original bytes. Each share creates a fresh snapshot under
  `cacheDir/shared-snapshots/<dashboard id>/` and grants the recipient a `FileProvider` URI. Save through
  `MediaStore` on API 29+ and the system "save as" picker on API 28. No new permission. Delete the
  cache copies when the viewer closes.
- **Lands in:** new `ui/ImageViewer.kt`; `RemoteImage` gets an `onClick` (`Images.kt:179-210`); a
  `pictures(items)` helper in `Transcript.kt`.

### 4.7 Composer: camera, and a long paste as an attachment

**Camera and gallery.** Camera opens a CameraX viewfinder in the composer. The app requests
camera access on entry and microphone access for sound in video mode. Videos are limited to 30
seconds. Confirming a capture adds it to the draft. Dismissal or retaking discards the capture.
The gallery reads prepared photos from memory before sending. Sent albums use the regular
host image loader with a larger preview budget, one tile per photo up to four, and a count
over the last tile when the album has more photos.

**Long paste.** Desktop turns a paste over **3,000** UTF-16 units into a `.txt`
attachment (`apps/desktop/src/app/chat/composer/large-paste.ts:11`), named
`pasted_content_<yyyy-MM-dd_HH-mm-ss-SSS>_<6 hex>.txt` in UTC so every client recognises it as
pasted text (`large-paste.ts:34`). It travels as any file: `file.attach`, then the returned `@file:` reference in
the message (`ChatConnection.kt:233-243`). No server change.
- **Sees:** a "Pasted text · 12 KB" chip beside the other attachments. Tap opens a sheet with the
  text in an editable field and three actions: Save, Put back as text (the text goes into the field
  and the chip goes), Remove.
- **Detecting a paste:** a Compose text field has no paste callback. Compare old and new text in
  `onDraftChange`: one change that inserts more than 3,000 units is a paste; take the inserted run
  (common prefix and suffix) and keep the old draft `[U14]`.
- **Optional:** send the first 1,000 characters as `title_preview` (`large-paste.ts:17`,
  `docs/api/02-chat-streaming.md:495`) so the chat is not titled from a file name; a server that does
  not know the key answers 4000 and the app resends without it (`02-chat-streaming.md:303`).
- **In the transcript:** show a stored attachment whose name matches the pattern as "Pasted text"
  (`Transcript.kt:164-195`). Opening a sent paste again is not in this spec `[U15]`.
- **Lands in:** `TranscriptViewModel.kt` (a `pastes` list, turned into `OutgoingFile`s in `send`,
  line 245), the chips row (`TranscriptScreen.kt:227-275`), a new sheet. Size M.

## 5. Security

Agent-written HTML is untrusted: the agent may have been steered by a web page or a file it read.

**Every `WebView` in a chat:**
- The app learns the page's height through its own `evaluateJavascript` expression and clamps the result. A full-screen file preview has one message listener for proposed text from its main frame. The Android confirmation owns sending. Inline cards and other chat WebViews have no prompt listener.
- `allowFileAccess = false`, `allowContentAccess = false`, no DOM storage, no database, no saved
  form data, no geolocation, no multiple windows, no windows opened by script, media only on a tap,
  no cache.
- Content goes in as a string with `loadDataWithBaseURL(null, …)`: no base URL, so the page has no
  origin of its own, no cookies and no storage `[U8]`. Talaria's sign-in lives in OkHttp, not in
  WebView cookies, so a page cannot ride the dashboard session. Keep it that way: never load the
  dashboard itself in a WebView.
- All navigation is cancelled (`shouldOverrideUrlLoading` returns true). A link the user tapped
  (`hasGesture`) with an `http` or `https` address opens in the browser; every other scheme
  (`intent:`, `file:`, `content:`, `javascript:`) is dropped.
- `onRenderProcessGone` returns true and the card falls back to the file chip or the source;
  otherwise a crashed page takes the app down.

**Network.**
- Math and Mermaid pages: none. Their scripts and fonts come from `assets/`, served by
  `shouldInterceptRequest` under a made-up host; every other request gets an empty answer, and the
  page's own policy is `default-src 'none'` plus what the renderer needs `[U9]`.
- Agent pages: off by default (`blockNetworkLoads = true`), and a policy placed before the file's
  content that forbids `fetch`, XHR, sockets, forms, frames, workers and plug-ins `[U10]`. A phone on a tailnet can reach the dashboard and other
  private hosts, so this matters more than on a desktop. A page that names outside scripts (a chart
  library from a CDN) shows one line, "This page loads from cdn.jsdelivr.net", with Allow for this
  page. Allowed means `https` GET to public hosts only, checked in `shouldInterceptRequest`; never a
  private or loopback address, never the dashboard's host. Even then an image address can carry data
  out one way; that is why it is asked per page.

**Paths.** The `file` attribute is model output. The app adds no check of its own beyond "ends in
.html": the server decides what may be read (403 for sensitive files and outside a locked root,
`docs/api/03-sessions-files.md:573-580`). Show the file name on the card so the user sees what was
opened.

**Remote pictures in Markdown** (`![alt](https://…)`): the desktop hint tells the model these render
(`prompt_builder.py:691`). Talaria loads none today `[U17]`. Loading them unasked tells a third party
the phone's address and can leak text through the URL. If added, make it tap-to-load.

**Saved files.** Share through `FileProvider` with a read grant for that one URI; never a `file://`
address. Camera shots stay in `cacheDir` and are deleted after they are prepared.

## 6. Tests

**JVM unit tests** (`app/src/test/java/me/zerot2/talaria/chat/`, beside `TranscriptTest.kt`):
- `ReplySegmentsTest`: directive at line start, after prose, `std::preview`, missing `file`, single
  quotes, body over 2048, inside a fence / code span / quote / table, non-HTML file. Port the cases
  from `apps/desktop/src/lib/transcript-directives.test.ts`.
- Block math: `$$` pair on own lines, one-line `$$…$$`, `\[ … \]`, unclosed, inside a fence. The
  "looks like math" guard: `$5 and $10` is not math, `$x^2$` is.
- `<details>`: closed, unclosed, nested, in a fence. Page detection: starts with a page tag, a table
  row that starts with a tag, an unclosed element.
- "Tail is unfinished" for each block kind, given `streaming`.
- Paste: threshold at 3,000 and 3,001; the inserted run for a paste in the middle of a draft; file
  name pattern and its recogniser.
- Picture order for the viewer from a list of `TranscriptItem`s.
- Pure policy functions: the page wrapper (policy and theme come before the file's content,
  `window.hermes.send` is present), the navigation decision, the request allow-list (private and
  loopback addresses refused).

**Manual, on an emulator, light and dark:**
- One stored chat holding: Kotlin, Python, JSON and unknown-language fences; a 200-line fence; a task
  list; `==mark==`; the inline tags; `<details>`; `$$` formulas; a Mermaid flowchart and a broken one;
  a `::preview` of a small chart file; an HTML block. Easiest way to make it: ask the agent to "reply
  with exactly this text".
- Stream each of those and watch the last block: no flicker, no error card mid-stream, no jump when a
  card takes its height.
- Scroll a chat with 20 formulas and 5 diagrams up and down; watch memory and frame times.
- Preview page: `fetch` to the dashboard address fails; a link opens the browser; a button with
  `data-hermes-send` does nothing; `window.origin` is `null`; rotate; full screen and back.
- Select text across a paragraph, a code block and a formula; copy; check what lands in the clipboard.
- Viewer: pinch, double-tap, swipe at the edge while zoomed, share to another app, save and find the
  file. Camera: take, attach, send, remove before sending. Paste 2,999 and 3,001 characters; edit;
  put back; send; reopen the chat.

## 7. Build order

| # | Piece | Size | Needs |
|---|---|---|---|
| 1 | Code header with language and copy; Material task checkbox | S | nothing |
| 2 | Syntax colours | S (library) / M (own) | 1, `[U1]` |
| 3 | Camera | S | `FileProvider` |
| 4 | Image viewer with share and save | M | `FileProvider` |
| 5 | Long paste as an attachment | M | nothing |
| 6 | `ReplySegments`, `<details>`, inline tags | M | nothing |
| 7 | `SandboxedWeb` + Mermaid | M | 6, assets |
| 8 | Block math | S | 7 |
| 9 | `::preview`, full-screen page, `source: "desktop"` | L | 6, 7, the decision in 2 |
| 10 | HTML block as a tap-to-open card | S | 9 |
| 11 | Drawn inline math | L, or leave out | a native library, `[U1]` |

1 to 5 need no WebView and no new parser, and are what a user notices first.

## 8. UNVERIFIED

1. **Libraries.** I looked nothing up online, and none of these are in the local Gradle cache, so
   existence, current version, licence, size and API are unchecked for: the mikepenz `-code`
   artifact, `dev.snipme:highlights` (and which languages it colours), `me.saket.telephoto:zoomable`,
   `net.engawapg.lib:zoomable`, `androidx.webkit`, the native LaTeX libraries, and the KaTeX and
   Mermaid bundles. Desktop pins `katex` 0.19.0.
2. Everything said about the Markdown renderer comes from class names, signatures and bytecode of
   the 0.46.0 AARs, not from sources or a run: the code header being off by default, HTML blocks
   drawing nothing, inline HTML tags (shown as text or dropped, I could not tell), math printed as
   source, the base checkbox drawing "x".
3. Whether passing our own `markdownComponents(table = …)` is what loses the Material checkbox, and
   how task lists look in the app today.
4. Whether `markdownAnnotator` is handed `HTML_TAG` nodes one by one within the same text builder,
   which option (a) in 4.5 needs.
5. Whether the parser reads `\(…\)` and `\[…\]` as math (it seems keyed on `$` only), and how it
   pairs stray dollar signs.
6. `source: "desktop"`: what the three Desktop toolsets do in practice with a phone client, whether
   `session.resume` with a `source` changes the hint of an existing chat, and whether a session's
   hint follows its stored `source` after a restart. Read, not run.
7. How a relative `file` in `::preview` should be resolved from a phone: Desktop uses the session's
   working folder; `/api/fs/read-data-url` takes a `session_id` whose effect I did not trace.
8. That `loadDataWithBaseURL(null, …)` gives the page an opaque origin with no cookies or storage on
   the WebView versions minSdk 28 devices carry.
9. That `shouldInterceptRequest` can still serve asset files when `blockNetworkLoads` is true. If
   not, leave network loads on for math and Mermaid pages and refuse everything else in the
   interceptor.
10. That a policy `<meta>` put before a file that has its own `<head>` is honoured, and that
    WebSocket and WebRTC, which do not pass through `shouldInterceptRequest`, are closed by it.
11. WebViews inside a reversed `LazyColumn`: scroll cost, touch pass-through, measuring with
    `evaluateJavascript`, and the draw-to-bitmap variant.
12. The API for switching off automatic darkening across API 28 to 36.
13. Camera permission, photo and video capture, review and cancellation on the emulator.
14. That a paste, including one from the keyboard's clipboard strip, arrives as a single change in
    `onValueChange`; and that 0.23.5 accepts or cleanly refuses `title_preview`.
15. What the stored `@file:` reference of a paste looks like, and whether its text can be read back
    with `read-data-url` to reopen it.
16. That stock Desktop draws Mermaid: seen from file names under `embeds/`, files not read.
17. That Talaria loads no remote Markdown images today (the default image transformer in the
    library is a no-op class); not run.
18. Line numbers are those of the copies under `refs/` on 2026-11-30 and will drift.

## 9. Settled while building (2026-11-30)

Checked on the emulator (API 36) against the test container, with the libraries now in the build.

- **`[U1]` Libraries.** `dev.snipme:highlights` 1.2.0 (Apache-2.0, about 250 KB) is used directly, with
  the app's own code block: it knows 17 languages (C, C++, Dart, Java, Kotlin, Rust, C#, CoffeeScript,
  JavaScript, Perl, Python, Ruby, shell, Swift, TypeScript, Go, PHP) and has general rules that serve for
  JSON, YAML and the like. The mikepenz `-code` artifact exists at 0.46.0 but adds only a wrapper around
  the same library. Zoom is `net.engawapg.lib:zoomable` 2.16.0 (Apache-2.0). `androidx.webkit` 1.18.0.
  Mermaid 12.4.0 and KaTeX 0.19.1 (both MIT) are in `assets/web/`, taken from the npm registry and checked
  against its integrity hashes: `VERSIONS.txt` there says how to update them. They add 6 MB to the APK,
  5.7 MB of it Mermaid.
- **`[U2]`, `[U3]`** The Material checkbox comes from passing `checkbox = { MarkdownCheckBox(…) }`. Inline
  HTML tags are rewritten to Markdown before parsing (option (b) of 4.5), which needs no answer to `[U4]`.
- **`[U6]` `source: "desktop"` is sent** on `session.create`, also for a branch. Tried both ways with the
  same request ("make a page with a bar chart and show it to me"): without it the model wrote the file,
  opened it in the server's own browser and took a screenshot; with it the reply held
  `::preview{file="/opt/data/…/bars.html"}`. The session's list of toolsets was the same either way. A
  server that refuses the parameter (error 4000) gets the chat without it.
- **`[U7]` Relative `file` paths** are resolved by the server: `talaria-test/chart.html` and
  `./talaria-test/chart.html` both read `/opt/data/talaria-test/chart.html`. The app passes the path as
  written.
- **`[U8]`** `loadDataWithBaseURL(null, …)`: `window.origin` is `null`, and a `fetch` to the dashboard's
  address fails.
- **`[U9]`** Not relied on: the app's own pages (formula, diagram) leave network loads on and refuse in
  `shouldInterceptRequest` everything that is not one of the app's asset files; an agent's page has
  network loads blocked outright unless the user allowed hosts for it.
- **`[U10]`** The policy goes in right after the page's own doctype (a page without one gets one), so the
  page stays in standards mode and the policy precedes everything of the page's. What a page was allowed
  to load is fetched by the app, through a client that refuses any name leading to a private address.
- **`[U11]`** A diagram or formula is drawn once in a WebView, then kept as a picture and the WebView is
  released: a chat full of diagrams holds no WebViews while it is only being read. Agent pages stay live
  (they may move) and are limited to six at a time.
- **`[U13]`** CameraX returned photos and videos in the dedicated API 36 emulator tests.
- **`[U14]`** One change that inserts more than 3,000 units is taken as a paste. `Ctrl+V` and the paste key
  both arrive that way.

Item 11, added later: a formula inside a line (`$x^2$`, `\(x^2\)`) is not drawn but **said in plain
characters** where they exist (x², α ≤ β, √2, a/b): `chat/InlineMath.kt`. No library and no web view per
formula; one that cannot be said that way (a matrix, a letter with no raised form, an unknown command)
keeps its source. A dollar sign that is money is told apart: a formula starts right after its dollar,
ends right before one that no digit follows, and has a letter or a command in it. Code is not touched.

Not built: swipe-down to close the picture viewer (tapping the backdrop, Back and the
close button do); `title_preview` for a chat that starts with nothing but a paste; loading remote pictures
in Markdown; reopening a paste that was already sent.

Seen once and not reproduced: after a paste the chat screen went blank until the app was reopened; no
crash was logged, and the same steps worked on every later try.

