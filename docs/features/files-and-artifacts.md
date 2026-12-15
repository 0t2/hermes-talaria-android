# Files and artifacts

Feature spec. Four parts: managing files on the Hermes host, opening a file path that a reply
names, an Artifacts list, and previews beyond text and pictures.

Rule for all of it: **only routes a stock `hermes dashboard` serves.**

Sources read: `refs/hermes-agent` at `v0.23.5` (`a428f534`).
Server references are `file:line` under `refs/hermes-agent/`; `files.py` means
`hermes_cli/web_routers/files.py`, `wsf.py` means `hermes_cli/web_server_files.py`.
Nothing here was run against a server. What that leaves open is in the UNVERIFIED list at the end.

## 1. Findings in short

1. **Stock can create, save, upload, make folders, delete and download. It cannot move or copy,
   and only Hermes 1.0.0 can rename.** 0.23.6 has no route for any of the three. 1.0.0 adds
   `POST /api/fs/rename` (a new name in the same folder, in place, never over a taken name; see
   03). The app imitates the rest for single files by download, upload and delete. That is slow,
   not atomic, and loses the file's mode and date.
2. **Stock cannot search** file names or file contents, cannot list recent files, and cannot find a
   file from its bare name.
3. **Stock has no artifacts index.** No route lists what a profile's chats produced. Stock is enough for a smaller thing: the artifacts of **one chat**, worked out on the
   phone from that chat's stored messages. An "all chats" page is not possible without reading
   every chat.
4. **Two file families do different jobs and do not agree on scope.** `/api/fs/*` follows the
   profile (also to an SSH machine) and can read and save text. `/api/files/*` manages the
   dashboard host's disk, takes no `profile`, and is the only place with upload, mkdir and delete.
   On a profile whose terminal backend is `ssh` they point at **different machines**. The app must
   switch management off there.
5. **Both write routes overwrite by default.** `overwrite` defaults to `true` on both upload routes
   and `write-text` has no such flag at all. Asking before overwriting is the app's job.
6. **Delete follows links.** `DELETE /api/files` resolves the path first, so deleting a link
   deletes the file or folder it points at. There is no trash.

## 2. What stock serves

`local` means the profile's terminal backend runs on the dashboard host (`local`, and `docker`
with its folders mounted from the host). `ssh` is a profile with `terminal.backend: ssh`.

| Action | Route | local | ssh | Notes |
|---|---|---|---|---|
| List a folder | `GET /api/fs/list` | yes | yes | Names only. Already used |
| List with size and date | `GET /api/files` | yes | no | Host disk only, no `profile` |
| Read text | `GET /api/fs/read-text` | yes | yes | First 512 KiB. Already used |
| Save text | `POST /api/fs/write-text` | yes | yes | 8 MiB. Creates the file if missing |
| New file, no overwrite | `POST /api/files/upload` with `overwrite: false` | yes | no | 409 when it exists |
| New folder | `POST /api/files/mkdir` | yes | no | Makes parents too |
| Upload | `POST /api/files/upload-stream` | yes | no | Multipart, 100 MiB |
| Delete | `DELETE /api/files` | yes | no | JSON body. Follows links |
| Download | `GET, HEAD /api/fs/download` | yes | yes | No cap. `Range` on local only |
| Play audio, video | `GET, HEAD /api/files/stream` | yes | yes | `Range` on both |
| Rename in place | `POST /api/fs/rename` | 1.0.0 | 1.0.0 | Announced as `fs_rename`. Not `docker`. See 6.4 |
| Move, copy | none | no | no | See section 6.4 |
| Search names, contents | none | no | no | Plugin only |

Not served by a stock dashboard at all (`404`): `POST /api/chat/file-upload` and
`POST /api/files/ticket`. Both need the `browser_files` surface, which is off for `dashboard`,
`serve` and `gateway` (`hermes_cli/web_server_surface.py:60-78`, `files.py:920`). So no download
tickets: every request carries the `Authorization` header.

### 2.1 Write routes, field by field

All need the dashboard session. Error bodies are `{"detail": string}`.

**`POST /api/fs/write-text`** — `files.py:1250-1333`, model `hermes_cli/web_models.py:187-191`

- Query `profile`. JSON `{"path": string, "content": string, "session_id"?: string}`.
- Answers `{"ok": true, "path": string, "byteSize": int}`.
- Creates the file when it does not exist. The parent folder must exist
  (`400 "Parent directory does not exist"`, `:1329`).
- **Overwrites without asking.** No `overwrite` flag, no date check. The server's own comment says
  so: "Stale-on-disk detection is the client's job (re-read before save)" (`:1258`).
- Written to a temp file beside the target and renamed over it, so a crash never leaves half a
  file. An existing file keeps its mode and owner (`:1332`, `utils/files.py:410-423`).
- `413 "Content too large"` above 8 MiB of UTF-8 (`:237`, `:1313`). `400` when the path is a folder
  or not a regular file. `403 "Access to sensitive files is not allowed"` for a secret file or a
  path the agent's own write rules protect (`:1303-1309`).
- With `session_id`: relative paths and `/workspace` resolve in that chat's folder and sandbox,
  the same way `read-text` resolved them. `404 "Session not found"` when the profile does not own
  the chat (`:1362-1373`).

**`POST /api/files/upload`** — `files.py:1035-1046`, model `web_models.py:93-96`

- JSON `{"path": string, "data_url": "data:<mime>;base64,<data>", "overwrite": bool = true}`.
- Answers `{"ok": true, "entry": Entry, "path": string, "root", "locked_root", "can_change_path"}`.
- 100 MiB after decoding (`413 "File is too large"`, `:679`, `hermes_cli/web_server.py:672`). The
  whole body is held in memory on both ends. Use it only for small things: an empty new file is
  `"data:text/plain;base64,"`.
- `409 "File already exists"` when `overwrite` is false; `409 "A directory already exists at that
  path"` always (`:1019-1022`). Missing parent folders are created (`:1040`).

**`POST /api/files/upload-stream`** — `files.py:1094-1112`, helper `:1049-1091`

- Multipart form: `file` (the bytes), `path` (the full destination path, file name included),
  `overwrite` (`true`/`false`, **default `true`**, `:1099`).
- Same answer and same `409`s as `upload`. Missing parent folders are created (`:1105`).
- 100 MiB, counted while writing (`413`, `:1076-1078`). Written to `.<name>.<random>.upload` beside
  the target and renamed into place; a failed upload never damages an existing file.
- The server only starts counting after it has received the form, so the app must check the size
  itself before sending.

**`POST /api/files/mkdir`** — `files.py:1115-1123`, model `web_models.py:102-103`

- JSON `{"path": string}`. Same answer shape. Makes parents (`mkdir -p`).
- **Not an error when the folder already exists.** `409 "A file already exists at that path"` only
  when a file has the name.

**`DELETE /api/files`** — `files.py:1126-1148`, model `web_models.py:105-107`

- JSON **body** `{"path": string, "recursive": bool = false}`. Answers `{"ok": true, "path", ...}`.
- A folder with `recursive: false` must be empty: `409 "Could not delete path: ..."`. With
  `recursive: true` the whole tree goes (`shutil.rmtree`, `:1140`). Nothing is kept.
- `404 "Path not found"`. `400` for the filesystem root or the managed root.
- The path is resolved through links before the delete (`wsf.py:470`). A link is never removed;
  its target is.

### 2.2 Which folders can be written

| Install | `/api/files/*` writes | `/api/fs/write-text` |
|---|---|---|
| Normal (Hermes home is not `/opt/data`, no `HERMES_DASHBOARD_FILES_ROOT`) | Any absolute path the server's user may write | Any path, same limit |
| Locked (hosted image, or the variable set; the Docker test container is one) | Only under the locked root (`wsf.py:416-430`) | Only under the locked root (`files.py:1310-1311`) |

Refused in both: `.env*`, `auth.json`, `config.yaml`, token stores, `~/.ssh`, `~/.aws` and similar
(`files.py:96-147`, `:210-230`). The server hides the same names from listings.

What a refusal looks like:

| Case | Answer |
|---|---|
| `..` in a `/api/files/*` path | `400 "Path cannot contain '..'"` (`wsf.py:458`, `:464`) |
| Relative path on `/api/files/*`, normal install | `400 "Path must be absolute"` (`wsf.py:461`) |
| `/api/files/*` path outside the locked root | `403 "Path outside managed files root"` (`wsf.py:473`) |
| `/api/fs/*` path outside the locked root | `403 "Path is outside the managed read boundary"` (`wsf.py:499`) |
| Secret file, write or delete on `/api/files/*` | `403 "Writing sensitive files is not allowed"` (`files.py:230`) |
| Secret file, read, or save on `/api/fs/*` | `403 "Access to sensitive files is not allowed"` |
| No write permission on disk | `403 "File is not writable"` / `"Directory is not writable"` |

`/api/fs/*` does not refuse `..`: it folds it (`wsf.py:29-36`). On a normal install that simply
names another folder; on a locked one the boundary check above catches it.

### 2.3 Where this differs from `docs/api/03-sessions-files.md`

- 03 marks the write routes `skip`. This spec uses them. Shapes in 03 are right.
- 03 and the README say a folder above the allowed root answers 403. That is true **only on a
  locked install**. On a normal install there is no root: `/api/fs/list` lists any folder up to `/`.
  The browser's "only back through folders you opened" rule can be relaxed (section 6.1).
- Not in 03: `/api/fs/list` reports a link to a folder as a file (`isDirectory` does not follow
  links, `files.py:1168`). Opening it answers `400 "Path points to a directory"`. The browser
  should then open it as a folder.
- Not in 03: `/api/files` entries carry the **resolved** path (`wsf.py:557`). An entry whose `path`
  is not `<folder>/<name>` is a link. This is how the app can tell before deleting.
- Not in 03: `write-text` creates missing files, keeps an existing file's mode, and has no stale
  check.
- 03 lists `Range` on `/api/fs/download` as unverified. The server's own subclass of Starlette's
  `FileResponse` overrides its range methods (`hermes_cli/web_server_file_response.py:12-58`),
  which shows the pinned Starlette handles ranges. Still not seen on a running server.

### 2.4 What stock cannot do

| Ability | On stock |
|---|---|
| Search file names and contents | No. Only a filter over the folder on screen |
| Recent files | No |
| Rename and move, with replace | No. Rename without replace on 1.0.0; move only by imitation (6.4) |
| Copy, paste into another folder | No route. Imitation for files (6.4) |
| Save refused when the file changed (`expected_mtime`) | No. The app re-reads before saving |
| Find a file from a bare name in a reply | No. Relative paths resolve against the chat's folder only (7) |
| Artifacts list across chats, filter, search | No. One chat, worked out on the phone (8) |
| Saved artifacts with a kept copy and a note | No |
| Every path kept inside the chat's or project's folder | No. Stock allows the whole disk on a normal install |

## 3. Profile scope

- `/api/fs/*` take `profile`. The app already sends the profile in use (`OpsApi`), and a chat owned
  by another profile gets its own reader (`ui/TalariaApp.kt:151`). Keep that for every new call.
- `/api/files/*` take **no** `profile`, except `/api/files/stream` (`profile`, `session_id`). They
  act on the dashboard host as the server's user. Paths are absolute, so the profile does not
  matter there, with one exception:
- **SSH profiles.** `/api/fs/*` then reads the SSH machine (`files.py:430-462`,
  `hermes_cli/ssh_workspace_fs.py:293-296`). `/api/files/*` would touch a path of the same name on
  the dashboard host. The app reads `GET /api/tools/terminal/backends?profile=` once per profile;
  `"active": "ssh"` (`hermes_cli/web_routers/tools.py:658`, same rule as the SSH adapter) turns off
  upload, new folder, delete and the size/date overlay. Browse, preview, save text and download stay.
- Backends `modal` and `daytona` keep the agent's files in a remote sandbox no route reads. A path
  from such a chat answers `404`, sometimes with `"File not found on the gateway host: the path may
  live inside the agent sandbox"` (`wsf.py:271`). Show that text as it is.
- From a chat, always send the chat's `session_id` with `read-text`, `read-data-url`, `download`,
  `stream` and `write-text`. It makes relative paths and Docker's `/workspace/...` resolve in that
  chat's own folder.
- Everything kept on the phone (download cache, artifact lists) is keyed by server, profile and
  path, and wiped at sign-out.

## 4. Safety rules for the whole feature

1. **Never overwrite silently.** Uploads and new files are sent with `overwrite=false` first. On
   `409 "File already exists"` the app asks "Replace <name>?" and only then repeats with `true`.
2. **Confirm every delete.** The dialog names the item. A folder is first tried with
   `recursive: false`; only when that answers `409` does the app ask again: "The folder is not
   empty. Delete it and everything in it? This cannot be undone." A link is not deleted at all: the
   dialog says where it points and offers nothing.
3. **Stale check before saving text.** Re-read the file; when `text` or `byteSize` differ from what
   the editor opened, ask: overwrite, reload, or cancel. A small gap between the re-read and the
   save remains; say so nowhere, accept it.
4. **Only edit what was read whole.** The editor opens when `truncated` and `binary` are false and
   the text holds no U+FFFD. Otherwise the file is view-only: saving 512 KiB over a larger file, or
   a re-encoded copy over a non-UTF-8 one, would destroy it.
5. **The app builds no path outside what the server showed.** Destinations are a listed folder's
   `path` plus one name. A name is refused when empty, `.`, `..`, or containing `/`, `\` or NUL.
   The app never sends `..`. The server's own boundary is the real guard; a `403` is shown with the
   server's text and nothing is retried elsewhere.
6. **Size before transfer.** Uploads over 100 MiB are refused on the phone. On a metered network
   (`ConnectivityManager.isActiveNetworkMetered`, permission already held) any transfer over
   10 MiB asks first, with the size. Off metered, downloads over 100 MiB ask too. Sizes come from
   the listing, else from `HEAD /api/fs/download` (`Content-Length`).
7. **The token stays in the header.** `/api/files/download?token=` exists for loopback servers
   (`web_server.py:321`); do not use it. No `DownloadManager`: it would hold the token in another
   process.
8. **File content is data.** HTML opens as source text, never in a WebView with the session.
   File names from the server are cleaned before they name a file in the phone's cache.

## 5. Where it lands in the code

| Piece | Where | Change |
|---|---|---|
| HTTP | `net/DashboardApi.kt` | Three new calls: `DELETE` with a JSON body; a multipart `POST` that streams from an `InputStream`; a download that streams the body to a file, with `Range`/`If-Range` and a progress callback (today every reply is read into a string, `net/Http.kt`). All through `Session.authorized` so the token renews |
| API | new `ops/FilesApi.kt`, moved out of `ops/OpsApi.kt` | `list`, `details` (`/api/files`), `readText`, `saveText`, `createFile`, `makeFolder`, `upload`, `delete`, `download`, `head`, `backend` |
| Browser | `ui/more/MoreViewModels.kt`, `MoreScreens.kt` (`FilesViewModel`, `FilesScreen`) | Up, row menu, add menu, editor, start-at-path argument. Worth moving to `ui/files/` |
| Picking | `ui/Images.kt` (`AttachmentPreparer`) | Reuse the name and size lookup; do not reuse the 10 MB read into memory |
| Viewers | new `ui/files/Viewers.kt` | PDF, audio/video, Markdown, "open with" |
| Paths in replies | `chat/Transcript.kt` (new `PathLinks`), `ui/transcript/MessageMarkdown.kt`, `TranscriptScreen.kt` | Detection and taps |
| Artifacts | new `chat/Artifacts.kt`, sheet in `ui/transcript/` | Pure function over `MessageRow`s |
| Sharing | `AndroidManifest.xml`, `res/xml/file_paths.xml` | `FileProvider` grants read access to a fresh snapshot for each share |
| Navigation | `ui/TalariaApp.kt` (`FilesRoute`) | Route takes an optional folder and file to reveal |
| Session | `chat/Rows.kt` (`SessionRow`) | Add `cwd` (03, "Session row") |

## 6. File management

### 6.1 Browsing, as the base

What the user sees: the Files screen as today, plus an Up button, sizes and dates on rows where
known, a filter field over the current folder, and a row for the parent path.

- Listing stays `GET /api/fs/list?path=&profile=` (`files.py:1174-1194`). It works on every
  backend and hides build folders (`files.py:84-87`).
- On a local profile the app also reads `GET /api/files?path=<same>` (`files.py:769-793`) and lays
  it over by name: `size`, `mtime` (Unix seconds, float), `mime_type`, and whether the entry is a
  link (2.3). If that call fails the list is shown without it.
- Up: the parent is the path minus its last part. `GET /api/files` with no `path`, read once,
  gives `locked_root` (null on a normal install). At the locked root, and at `/`, Up is disabled. A
  `403` from a listing leaves the user where they were with the server's message.
- A file that answers `400 "Path points to a directory"` is opened as a folder.

### 6.2 New file, new folder, edit and save

- **Add menu** (a `+` in the top bar): New file, New folder, Upload.
- New folder: name dialog, then `POST /api/files/mkdir {path}`. Because mkdir does not complain
  about an existing folder, the app checks the listing first and says "already exists" itself.
- New file: name dialog, then `POST /api/files/upload` with an empty data URL and
  `overwrite: false`; `409` means the name is taken. Then the editor opens. On an SSH profile: check
  the listing, then `write-text` with empty content.
- **Editor**: opened from a text preview's Edit button under rule 4. A plain monospace text field,
  no syntax colours. Save runs the stale check (rule 3), then `POST /api/fs/write-text
  {path, content, session_id?}`. The answer's `byteSize` must equal what was sent; if not, say the
  save may be incomplete and reload. Leaving with changes asks first. 8 MiB cannot be reached:
  only files under 512 KiB open for editing.
- After any change the folder is listed again; the screen shows what the server has, not what the
  app expects.

### 6.3 Upload, delete, download, share

- **Upload**: `OpenMultipleDocuments` picker. For each file: name and size from the provider (as
  `AttachmentPreparer` does), size rules (rule 6), then `POST /api/files/upload-stream` with
  `path=<folder>/<name>`, `overwrite=false`, the body streamed straight from
  `ContentResolver.openInputStream`. A progress row per file, cancellable. `409` asks to replace or
  keep both (`name (1).ext`). One listing refresh after the last file. `413` and `403` show the
  server's text. Uploads run only while the screen is open; no background transfer in v1.
- **Delete**: row menu, rule 2, `DELETE /api/files {path, recursive}`.
- **Download / share / open with**: section 9.
- **From a chat, a file too large for a message** (`ops/HostUploads.kt`, `TranscriptViewModel.offerHostUpload`):
  the chat connection's client (OkHttp) holds at most 16 MiB of a WebSocket message, and an inline
  file grows by a third in base64, so a message carries 10 MiB, or 16 MiB through the Webapp route.
  A larger file picked in a chat is streamed to the host (up to 100 MiB) and shown above the field
  as a chip with the server icon; the message, when sent, ends with each such file's path in
  backticks, for the agent to read there. Taking the chip off deletes the copy on the host. A taken
  name gets `name (1).ext`.
  - **Mixed batches**: Photos and videos accepts both media types. Files accepts any combination
    of documents and media. If a selection exceeds the remaining four picture or four file slots,
    the whole selection goes through the host route. The phone reads metadata first and asks once,
    even when single-file prompts are disabled. Originals retain metadata, including any location
    data provided by the picker. The 100 MiB limit applies to each file. The app streams one at a
    time, keeps successful paths in the draft, reports failures and lets the user cancel the rest.
    It never sends the draft automatically.
  - **Asking for a single large file**: a dialog names the file, its size, the folder and a metered connection. "Don't ask
    again" (also a switch under Settings → Profile) skips it, except on a metered connection.
  - **Where**: `talaria-uploads` in the host's start folder, or a folder chosen under Settings →
    Profile, kept per dashboard and user (`Session.accountScope`). The same page opens the folder in
    Files, to clean it up from the phone.
  - **Which agents**: terminal backend `local` uses the host path as it is. `docker` needs a host
    folder in `terminal.docker_volumes` (`host:container[:mode]`, parsed as Hermes parses it, named
    and read-only mounts left out, `/workspace` preferred): the file is written under the host side
    and named to the agent by the container side; a chosen folder must lie inside such a mount.
    Without one the app says to mount one. Over SSH and other remote backends the app explains
    that the agent cannot read the host folder. For shares from other apps see [Share target](android-integration.md#1-share-target).

### 6.4 Rename, move, copy

**Rename on Hermes 1.0.0.** `POST /api/fs/rename?profile=` renames in place: instantly, keeping date
and mode, a folder or a link as well as a file, and never over a taken name (`409`). It acts on the
machine `/api/fs/list?profile=` lists, so it is safe on an SSH profile too, where the imitation
below would touch the dashboard host instead. The app reads `fs_rename` from
`GET /api/status?profile=` when the browser opens:

- `true`: Rename is offered for every entry, files, folders and links, local or SSH.
- `false` or missing: Rename is offered only where the imitation works (a file on a local profile).
- A rename tried where the server has no route (0.23.6 answers `405`, or a `404` that is not the
  route's own) falls back to the imitation, and the app remembers for that dashboard until the
  next sign-in not to ask again. A `501` with `rename_backend_unsupported` or
  `atomic_rename_unsupported` falls back for that rename; a folder or link that cannot be carried
  stays as it is and the app says the server cannot rename it.
- An SSH profile never falls back to the imitation.

**Imitation.** No stock route moves or copies, and 0.23.6 has none that renames. For a **single
file up to 100 MiB** on a local profile the app can do:

- Copy: `GET /api/fs/download` to the phone's cache, then `upload-stream` to the new path with
  `overwrite=false`.
- Rename or move: copy, check that the new entry's `size` equals the old one, then delete the old
  file. If any step fails the original is still there.

What is lost: the file's mode, owner and date; atomicity (two files exist for a moment); twice the
file's size in traffic through the phone. Folders are not offered: a tree would need one round
trip per file. The menu names it honestly ("Copy through this phone"). Build this last, and only
if wanted; asking the agent in a chat to `mv` a file is the better tool.

## 7. Opening a path from a reply

What the user sees: a file path in a message is underlined; tapping it opens the file in the
right viewer. A folder path opens the Files browser there. A path that is not on the server says
"Not on the server" in a snackbar; the chat does not move.

What becomes tappable, in two steps:

1. **Things that are already separate in the transcript** (no Markdown work): non-picture `MEDIA:`
   rows (`TranscriptScreen.kt:530-540`, today plain text), attachment names on user messages, a
   tool call's `path` argument, and Markdown links whose target is a host path or a `file:` URL.
   Links: wrap `MessageMarkdown` in a `LocalUriHandler` that takes anything that is not
   `http(s)`/`mailto` and treats it as a path.
2. **Inline code and bare text** that looks like a path. Rules: inline code is a path when it has a known file type,
   or is rooted (`/`, `~/`, `./`, `../`), or has three parts or a trailing slash; plain text needs
   both a folder and a known file type; `owner/repo` and `example.com/page` are not paths. The
   rules are a pure function.

How a tapped path is resolved, stock only:

1. `HEAD /api/fs/download?path=<as written>&profile=&session_id=<this chat>` (`files.py:1559-1583`).
   The server resolves `~`, `file:` URLs, Docker's `/workspace/...`, and relative paths against the
   chat's stored folder (`files.py:1336-1359`, `wsf.py:29-36`). `200` gives `Content-Length` and
   `Content-Type`: open the viewer for that type, passing the same `path` and `session_id` on.
2. `400`: it is probably a folder. Make it absolute on the phone (chat `cwd` + path) and open the
   browser with `/api/fs/list`, which takes no `session_id`.
3. `404`: look for the name among the chat's own artifacts (section 8): a path ending in
   `/<name>`. One match opens it. Otherwise "Not on the server".

What stock cannot do here: find a bare name the chat never wrote down with its folder
The app says so instead of guessing.

Safety: a tap only reads. Paths are sent as query values, never built into the route. The same
secret-file and boundary refusals apply (2.2) and are shown as they come.

## 8. Artifacts

### 8.1 What an artifact is

Something a chat produced that the user may want to open again. One list of five kinds of source:

| Source | What it is |
|---|---|
| `delivered` | A file sent with a `MEDIA:` line |
| `preview` | An HTML page drawn in place with `::preview{file=...}` |
| `written` | A file one of Hermes' tools wrote (also `image_generate` results) |
| `attached` | A file the user sent |
| `link` | A web link in a reply |

It is **not** a folder and not only `MEDIA:` output.

### 8.2 Is stock enough?

- For **one chat**: yes. Everything needed is in the chat's stored rows, which the app
  already loads and parses.
- For **all chats**: no. It would mean reading every message of every chat.
  `/api/sessions/search` returns one snippet per chat, not files.
- **Saved copies kept on the host**: no.

### 8.3 Android version: "Files in this chat"

What the user sees: a chat's menu gets "Files in this chat". A sheet lists what the chat produced,
newest first, with chips All / Images / Files / Links. Each row: icon or thumbnail, name, source
("sent", "written", "attached"), size when known, dimmed with "No longer on the server" when gone.
Tap opens it (section 9). Row menu: Show in chat, Show in folder, Share, Copy path.

Built from, per stored row (`GET /api/sessions/{id}/messages`, 03):

| Source | Taken from | Already parsed? |
|---|---|---|
| delivered | `MEDIA:` lines of assistant rows | Yes, `splitMedia` (`chat/Transcript.kt`) |
| attached | `@image:` and `@file:` lines of user rows | Yes, `splitAttachments` |
| written | Assistant `tool_calls` named `write_file` or `patch`: argument `path` (`tools/file_tools.py:1279-1296`) | Arguments are parsed; the path is not kept |
| preview | A line `::preview{file="..."}` in assistant text (`agent/prompt_builder.py:694`) | No |
| link | `http(s)` links in assistant text | No |

- One path is one artifact, shown at its newest mention. The row keeps the message's row id, which
  is the transcript key (`m<id>`), so "Show in chat" scrolls there.
- Rows are read in pages of 120 with `order=latest&include_compacted=true&inline_images=false`
  until a short page, at most 40 pages. Past that the sheet says older messages were not read.
  Closing or reopening the sheet cancels the previous read.
- `exists` and `size`: `HEAD /api/fs/download` per row as it scrolls into view, with the chat's
  `session_id`. `404` dims the row.
- `ArtifactPages` runs `artifactsOf` on each page and keeps only row ids and the newest mention
  of each target. The next page may overlap the last when new messages arrive.
- The app's `MEDIA:` rule is stricter than the server's: it wants the tag alone on a line with an
  absolute `/` path. The server also accepts `~/`, Windows drives, quotes and `**MEDIA:...**`
  (`gateway/platforms/base.py:1189-1197`). Widen `splitMedia` to match while here.

Later, if wanted (not v1): an all-chats page built only from chats already kept on the phone
(`cache/DiskCache`), labelled as such. It will always be partial.

## 9. Previews, download, open with

What the user sees: tapping a file opens the viewer for its type. Every viewer has the same menu:
Open with, Share, Save to device, Copy path, and Edit for text.

| Type | Viewer | Bytes from |
|---|---|---|
| Text, code | Existing text view | `read-text` |
| Markdown | Rendered with `MessageMarkdown`, "Show source" toggle | `read-text` |
| Pictures | Existing `RemoteImage`, full screen with zoom | `read-data-url` (16 MiB), else download |
| PDF | Pages drawn with the platform `PdfRenderer` in a lazy list | Download to cache first, using the same confirmation and progress as Open with |
| Audio, video | Media3 ExoPlayer | Streamed, see below |
| Anything else | A card: name, type, size, and the menu | Download on demand |

Directory listings and text-file responses are decoded off the UI thread.

The PDF preview asks before fetching a file over 100 MiB on an unmetered connection, or over 10 MiB
or of unknown size on a metered connection. It shows bytes downloaded and Cancel while fetching.
The renderer closes on a background dispatcher after any drawing in progress. The viewer scales pages
proportionally within a 1,600-pixel width, 4,096-pixel height and 4 Mi-pixel budget per bitmap. A failed
page shows the same failure text as a PDF the viewer cannot open.

**Download.** `GET /api/fs/download?path=&profile=&session_id=` (`files.py:1559-1583`). No size
cap. A file on the dashboard host is a Starlette `FileResponse`: `Content-Length`, `ETag`,
`Last-Modified`, and `Range` answered with `206`. A file on an SSH machine is a plain stream:
no `Range`, and no `Content-Length` on `GET` (`files.py:1497-1505`); `HEAD` still gives the size.
`409` means the file is a database in use. The app streams to
the dashboard's private download cache, keyed by account, profile, chat and path, with progress and Cancel. A broken
download resumes with `Range: bytes=<have>-` and `If-Range: <ETag>`; anything but `206` starts
again from zero. Cache: 256 MiB, oldest out first, emptied at sign-out.

**Audio and video.** `GET /api/files/stream?path=&profile=&session_id=` (`files.py:987-1013`):
inline, no cap, `Range` with `200`/`206`/`416`, on SSH too
(`hermes_cli/web_server_remote_media.py:62-74`). Only `.avi .flac .m4a .mkv .mov .mp3 .mp4 .ogg
.opus .wav .webm` (`files.py:80-82`); others `415`. ExoPlayer gets an OkHttp data source built on
the app's client with an interceptor that adds the current token, so playback goes through the
same renewal as every request. Anything else that Android can play (`.aac`, `.3gp`) is downloaded
and played from the cache. On a metered network playing asks first (rule 6).

**Open with, Share.** Copy the downloaded file into a new directory under
`cacheDir/shared-snapshots/<dashboard id>/`, then use `FileProvider.getUriForFile` and
`ACTION_VIEW` / `ACTION_SEND` with `FLAG_GRANT_READ_URI_PERMISSION` and the type from the
download's `Content-Type`. No app for the type: say so and offer Save to device. Opening or
sharing another file with the same display name gives the recipient a different URI.

**Save to device.** `CreateDocument(<type>)` and the download is written straight to the picked
location. No storage permission is needed.

New dependencies: `androidx.media3` (`exoplayer`, `ui`, `datasource-okhttp`). PDF and
`FileProvider` need none (`core-ktx` is there).

## 10. Test plan

**JVM unit tests** (`app/src/test`, with `FakeDashboard`). The fake's `api` map gives a handler
only the URL. It must first learn to pass the method, the body and the request headers, and to
answer `HEAD`.

- `FilesApi`: each call sends the documented method, query and body; `DELETE` has a JSON body;
  the multipart has `file`, `path`, `overwrite=false`; a download with a `Range` writes the right
  bytes; a 401 in the middle renews and retries.
- Rules: an upload is sent with `overwrite=false` first and with `true` only after a yes; delete
  asks twice for a non-empty folder; a link is never deleted; a truncated, binary or U+FFFD file
  does not open for editing; save re-reads and stops when the text changed; names with `/`, `..`
  or empty are refused before any request; an SSH profile shows no upload, mkdir or delete.
- Server refusals: each row of the table in 2.2 becomes a readable message; `list` with
  `error: "ENOENT"` and a file that answers `400 "Path points to a directory"`.
- `PathLinks`: the cases (`docs/guide.md`, `/srv/app/main.py`, `~/notes.txt`, `src/app/`,
  `owner/repo`, `example.com/a.html`, `and/or`, `file:///srv/a.md`, a trailing full stop).
- `artifactsOf`: each of the five sources; one path mentioned twice is listed once at the newest;
  hidden rows are ignored; the wider `MEDIA:` forms.
- Metered rule: the size thresholds, as a pure function.

**Live tests** (`LiveFilesTest`, skipped unless `TALARIA_LIVE_URL` is set, like
`LiveDashboardTest`). Everything happens inside one new folder
`<default-cwd>/talaria-live-<random>/`, and a `finally` deletes it with `recursive: true` and
checks it is gone.

- mkdir twice (second is still `200`); new file with `overwrite=false` twice (second is `409`).
- `write-text`, then `read-text` returns the same text; `byteSize` matches.
- `upload-stream` of 1 MiB of random bytes, `download` returns the same bytes; `Range: bytes=100-199`
  answers `206` with 100 bytes; `HEAD` gives `Content-Length`; `/api/files` lists the size.
- Delete a non-empty folder without `recursive`: `409`. A symlink cannot be made over the API, so
  the link case stays manual.
- Refusals on the test container (a locked install): a path with `..`, a path above `/opt/data`,
  a file named `.env`: record the exact status and `detail`.
- `/api/tools/terminal/backends` answers `active: "local"`.
- A chat that wrote a file (reuse the one `LiveChatTest` makes): `HEAD /api/fs/download` with a
  relative path and the chat's `session_id` answers `200`.

**Manual checks on the emulator.**

- Upload a photo and a 50 MiB file from the document picker; cancel one half way; nothing half
  written is left on the server.
- Replace prompt on a name that exists; delete prompts; back with unsaved edits.
- Open a PDF, an MP3, an MP4 (seek to the end, rotate); "Open with" hands a PDF to another app;
  Share to another app; Save to device lands in Downloads.
- Set the emulator's Wi-Fi to metered: a 20 MiB download asks first.
- Tap a path, a Markdown link and a `MEDIA:` file row in a real reply; tap a path that does not exist.
- "Files in this chat" on a chat with a written file, a sent file, an attached photo and a link;
  Show in chat scrolls to the message.
- Sign out: the cache folder is empty.
- Switch profile: the browser starts in that profile's folder and shows none of the other's cache.

## 11. Build order

| # | Item | Size | Depends on |
|---|---|---|---|
| 1 | `DashboardApi`: DELETE with body, multipart upload, streamed download with Range. `FakeDashboard` sees method, body, headers | M | |
| 2 | `FilesApi` with every route of section 2, backend check, live test | M | 1 |
| 3 | Browser: Up, size/date overlay, filter, link-to-folder fix, start-at-path | S | 2 |
| 4 | Download cache, `FileProvider`, Open with / Share / Save to device, metered rule | M | 1 |
| 5 | New folder, new file, delete with the confirm rules | S | 2, 3 |
| 6 | Upload from the document picker with progress and replace prompt | M | 2, 3 |
| 7 | Text editor with stale check | M | 2 |
| 8 | Viewers: Markdown (S), PDF (S), audio/video with Media3 (M) | M | 4 |
| 9 | Tappable paths, step 1: `MEDIA:` rows, attachments, tool paths, Markdown links; resolution with `session_id` | S | 3, 8 |
| 10 | "Files in this chat" | M | 9 |
| 11 | Tappable paths, step 2: inline code and bare text | M | 9 |
| 12 | Rename, move, copy through the phone (optional) | M | 4, 6 |

Items 1 to 4 make the browser useful on their own. 9 and 10 are what a chat user notices most.
The whole list is L.

## 12. UNVERIFIED

1. None of the write routes was called on a running server for this spec. Status codes and
   `detail` texts are from source. The live test of item 2 settles them.
2. `Range` and `If-Range` on `/api/fs/download` for a host file: inferred from the server's
   subclass of Starlette's `FileResponse`; Starlette's own source is not in `refs/`.
3. That `HEAD /api/fs/download` answers `Content-Length` for a host file, and that an error on
   `HEAD` carries a usable status (it has no body to read `detail` from).
4. Whether a reverse proxy in front of a real dashboard (Tailscale Serve, Caddy, nginx) limits
   request bodies below 100 MiB or buffers uploads.
5. `OkHttp`'s 20 s write and read timeouts in `net/Http.kt` against a slow 100 MiB upload: the
   server answers only after the whole form is in.
6. `write-text` on a Windows host: the file is opened in text mode (`utils/files.py:388`), which
   may turn `\n` into `\r\n` and double the line ends of a CRLF file. Read from source only.
7. Which session id the `/api/fs/*` routes want as `session_id` when the id the app holds differs
   from the stored one (a resumed or compressed chat). `_fs_owned_session` resolves it the way the
   session detail route does (`files.py:1362-1373`); not tried.
8. What a relative `@file:` reference of a user attachment (`attachments/<name>`, see the README
   of `docs/api/`) resolves to with `session_id`, and so whether attached files open from the
   Artifacts list.
9. Which tools besides `write_file` and `patch` should count as "written", and the
   exact result shape of `image_generate` for a saved file.
10. Whether `::preview{file=...}` ever appears in chats started from this app: the prompt that
    teaches it is the desktop surface's (`agent/prompt_builder.py:687-694`).
11. Whether the Markdown library at 0.46.0 lets the app make inline code tappable and sends link
    taps through `LocalUriHandler`. Decides how item 11 is built.
12. That `terminal.backend` from `/api/tools/terminal/backends` always matches what `/api/fs/*`
    uses when the backend is set through the profile's `.env` instead of `config.yaml`.
13. `/api/fs/list` on an SSH profile: entry shape is read from `ssh_workspace_fs.py:105-142` (same
    three keys); a link to a folder is a folder there, unlike on a host. Not tried (also 03, item 14).
14. Media3's handling of `.avi` and `.mkv` with uncommon codecs, and `PdfRenderer` on large or
    protected PDFs, on API 28.
15. Docker backend: that paths returned by `/api/fs/list` for a `/workspace` folder are host paths
    that `/api/files/*` then accepts for upload and delete.

## 13. Settled while building (2026-11-30)

Run against the test container (a locked install, root `/opt/data`, backend `local`) by `LiveFilesTest`
and on the emulator.

- **Shapes.** `GET /api/files` answers `{path, parent, entries: [{name, path, is_directory, size, mtime,
  mime_type}], root, locked_root, can_change_path}`; `GET /api/fs/list` answers `{entries: [{name, path,
  isDirectory}]}`. `GET /api/tools/terminal/backends` answers `{active: "local", backends: [...]}`.
- **`Range` on `/api/fs/download` works**: `Range: bytes=10-19` answers `206` with `Content-Range`, and
  the response carries `ETag`, `Last-Modified` and `Accept-Ranges: bytes`. A fetch that broke off is
  resumed with `Range` and `If-Range: <ETag>`. `HEAD` answers the same headers and `400` for a folder.
- **Refusals, word for word:** `..` in a path: `400 Path cannot contain '..'`. Above the root on
  `/api/files/*`: `403 Path outside managed files root`; on `/api/fs/list`: `403 Path is outside the
  managed read boundary` (an error, not a listing with `error`). A file named `.env`: `403 Writing
  sensitive files is not allowed`. A second new file of a name: `409 File already exists`. A folder where
  a file is: `409 A file already exists at that path`. Saving into a folder that is not there: `400
  Parent directory does not exist`. Deleting a folder that is not empty: `409 Could not delete path:
  [Errno 39] Directory not empty: …`. Deleting what is not there: `404 Path not found`.
- `GET /api/files?path=/` on this locked install is not refused: it answers the root's listing.
- **Relative paths** given to `/api/fs/download`, `read-text` and `list` resolve against the server's
  working folder, so a folder path from a reply can be handed to the browser as it is written.
- **Audio and video** play through Media3 with the app's own HTTP client, which signs each request to the
  dashboard and no request to anywhere else.

How it differs from the plan above:

- The download cache key is the scope and the path; the server's `ETag` decides whether the copy is
  still good, so one `HEAD` is made each time a cached file is opened.
- "Files in this chat" reads the chat with the same paged call the transcript uses (up to 40 pages), not
  with `order=latest&include_compacted=true`.
- User attachments in a message are not tappable there (the message keeps only their names); they are
  in "Files in this chat" with their paths. Pictures open in the viewer either way.
- Item 12, added later: rename, move and copy of one file through the phone (`ops/FileMover.kt`), as 6.4
  describes: fetched to the phone, sent to the new path with `overwrite=false`, and for a rename or a
  move the original deleted once the copy has the same size. Not for folders, links or files over
  100 MiB. The dialog says what it costs. Copy and rename were tried on the emulator against the
  container.
- Later still: with Hermes 1.0.0 a rename is the server's own (`POST /api/fs/rename`, 6.4), for
  folders and links too and on SSH profiles, chosen from `fs_rename` in `/api/status`; the dialog
  then says the rename is in place and only move and copy go through the phone. Unit-tested against
  a stand-in; not yet tried on a server.
- Not built: search; an all-chats list.
- Not tried: a profile with the `ssh` backend (the rule is unit-tested against a stand-in); files of
  tens of megabytes; cancelling an upload half way; a metered connection on a device.

