# Connections and security

Feature spec. Built on 2026-11-30: the last section says what was settled while building, and where the code differs from the plan below.

- Server pin: `refs/hermes-agent` at tag `v0.23.5`.
- App paths are relative to `app/src/main/java/me/zerot2/talaria/`.
- Protocol background: [../api/01-auth-connection.md](../api/01-auth-connection.md).

## Summary

| # | Item | Recommendation | Size |
|---|---|---|---|
| 1 | Several saved dashboards | One `Session` per dashboard, each bound to one address for its whole life. A new `Dashboards` registry owns the list and says which one the UI shows. | L |
| 2 | Sign-in by QR code or link | `talaria://connect?url=…&username=…`. A link only fills in a confirmation sheet. A password is taken from a QR code scanned inside the app, never from a link that arrives through an intent (open question 1). | M |
| 3 | Extra request headers | A list of headers per dashboard, added by an OkHttp interceptor on that dashboard's own client. HTTPS only. `Authorization` cannot be an extra header. | M |
| 4 | App lock | `androidx.biometric` `BiometricPrompt`, biometrics or the device credential. A screen gate, not encryption: background work keeps running while locked. | M |
| 5 | Launch choice, help guide | A "which dashboard at launch" setting; a guide that builds a prompt to send to Hermes. | S + S |

The most important security rule in this file: **a token or an extra header is only ever sent to the origin it was saved for**. Items 1, 2 and 3 are all shaped by it.

## Where the code stands today

Facts the design depends on.

- `auth/Session.kt` holds one `Saved` and one `server`. `authorized()` reads them as two separate volatile fields (lines 167-168).
- `auth/SavedStore.kt` writes one file, `noBackupFilesDir/session.bin`, AES-256-GCM, Keystore key alias `talaria.session.v1`.
- `TalariaApplication.kt`: `AppContainer` builds one `Session` and hangs `DashboardApi`, `ChatApi`, `SettingsApi`, `OpsApi`, `MediaLoader` off it. One `DiskCache` in `cacheDir/chats`, one `SeenStore` inside that cache.
- Cache entries are scoped by the string `address\nusername\nprofile` (`Session.dataScope`). File names are hashes of scope plus key, so one scope's files cannot be picked out. Sign-out calls `cache.clear()`, which deletes everything.
- Requests are built in three places: `auth/AuthApi.kt` (sign-in, refresh, `me`, ws-ticket, logout), `net/DashboardApi.kt` (all signed-in REST), `gateway/GatewaySocket.kt` (`open`, the WebSocket upgrade). All use clients derived from one `newHttpClient()`, which follows no redirects and has no cookie jar.
- `notify/ActivityCheckJob.kt` checks the one session's selected profile, and skips entirely while the app is on screen.
- `notify/ReplyWatchService.kt` follows chats by chat id through `container.session`. `ui/transcript/TranscriptScreen.kt` hands a running reply to it when the screen is left.
- `notify/ChatNotifications.kt` uses `chatId.hashCode()` as notification id and as `PendingIntent` request code. The tap carries chat id, title and profile, nothing about the dashboard.
- `ui/TalariaApp.kt`: signing in or out replaces the whole back stack, which clears every screen's view model.
- The app logs nothing: there is no `Log.`, `println` or logging interceptor in `app/src/main`. `TokenSet.toString()` leaves the tokens out.
- `MainActivity` is a `ComponentActivity` with one intent filter (launcher).

---

## 1. Several saved dashboards

### What the user sees

- **Dashboards screen**, opened from the account page (the card at the top of the Settings tab) and from the menu of the chat list's search field. One row per saved dashboard: name, address, signed-in user, and a state (`Connected`, `Needs sign-in`, `Unreachable`). The one in use is marked.
- **Tap a row**: switch to it. The app goes to that dashboard's chat list. A row that needs sign-in opens the sign-in form with the address and username filled in. Editing the endpoint starts a separate sign-in without the previous password or proxy headers. Back returns to saved dashboards, and Add dashboard opens a blank form.
- **Row menu**: Rename, Sign out, Remove.
  - *Sign out* drops the tokens and the cache but keeps the row (name, address, username, extra headers), so signing in again is one password away.
  - *Remove* signs out and deletes the row and everything kept for it. It asks first.
- **Add dashboard**: the existing sign-in screen, plus "Scan code" (item 2) and "Extra headers" (item 3).
- **Name**: defaults to the address's host. The user can rename it. A name never comes from a link.
- With more than one dashboard saved, every notification carries the dashboard's name.
- Only one dashboard is on screen at a time. Showing several at once is out of scope.

### Design: one `Session` per dashboard

Each saved dashboard gets its own object graph. A `Session` is created for one address and never changes it.

| Class | Change |
|---|---|
| `auth/Models.kt` | `Saved` becomes `SavedDashboard`: `id` (random UUID string), `name`, `address`, `username`, `displayName`, `tokens`, `profile`, `headers: List<ExtraHeader>` (item 3), `notify: Boolean = true`. New `SavedDashboards(version = 2, activeId, dashboards)`. Both hide secrets in `toString()`. |
| `auth/SavedStore.kt` | `SavedStore` becomes `DashboardStore` with `read(): SavedDashboards` and `write(SavedDashboards)`. `KeystoreDashboardStore` writes `noBackupFilesDir/dashboards.bin` in the same format with the same key. It also does the migration below. |
| `auth/Session.kt` | Takes its `SavedDashboard` and a `save` callback in the constructor. `server` becomes a non-null `val`. `restore()`, `signIn()` and `signInWithBrowser()` move out to `Dashboards`. `SessionState.Loading` moves out too. A session starts signed in or signed out and can only lose its tokens; signing in again makes a new `Session` for the same dashboard id. `dataScope` becomes just the profile name. `authorized`, `renew`, `expire`, `signOut`, `setProfile`, `wsTicket`, `withTicket` keep their logic. |
| new `auth/Dashboard.kt` | `Dashboard`: everything `AppContainer` builds per session today: `id`, `session`, `http`, `socketHttp`, `auth: AuthApi`, `api: DashboardApi`, `chats`, `settings`, `ops`, `media`, `probe`, `cache`, `seen`. |
| new `auth/Dashboards.kt` | The registry. `state: StateFlow` of `Loading` or `Ready(list, active)`. `restore()`, `add(address, username, password, headers)`, `addWithBrowser(…)`, `signInAgain(id, …)`, `activate(id)`, `rename(id, name)`, `setHeaders(id, headers)`, `signOut(id)`, `remove(id)`, `byId(id)`. It owns the store and one mutex; every write to the file goes through it. |
| `TalariaApplication.kt` | `AppContainer` keeps what is process-wide: `appScope`, the base `http`, `attachments`, `preferences`, plus `dashboards` and (item 4) `appLock`. Everything else moves into `Dashboard`. |
| `cache/DiskCache.kt` | One instance per dashboard, in `cacheDir/chats/<dashboard id>/`. `clear()` deletes that folder. The 200-entry limit is then per dashboard. |
| `notify/Activity.kt` | `SeenStore` is per dashboard (it sits on that dashboard's cache). Its scope argument is the profile name. |
| `ui/TalariaApp.kt` | Reads `dashboards.state`. Screens take their APIs from the active `Dashboard`. A switch does what sign-in and sign-out do today: navigate to the chat list and pop the whole graph. View model keys gain the dashboard id (`"chats:$id:$profile"`). |
| `ui/signin/`, `ui/account/` | `SignInViewModel` calls `dashboards.add` or `dashboards.signInAgain`. `AccountViewModel.signOut` calls `dashboards.signOut(id)`; the `onSignedOut = { cache.clear() }` hook goes away. New `ui/dashboards/` for the list. |

How saving works: a `Session` never writes the file. It calls `save { it.copy(tokens = …) }`. The registry applies that to the record with the session's id, inside its mutex, and writes the whole file by temp-file-and-rename as today. If the record is gone (removed meanwhile) nothing is written, so a late token renewal cannot bring a removed dashboard back.

Identity is the UUID, not the address. The address can change (a dashboard that redirects to its `public_url`), and one host can have two users. A sign-in that lands on an address and username already saved updates that row instead of adding a second.

### What I rejected

| Design | Why not |
|---|---|
| **One active `Session`, the others stored as records**; switching swaps the record inside the session. | (a) It makes the session's address mutable. `authorized()` reads address and token separately, so a swap between the two reads sends dashboard A's token to dashboard B. That can be locked away, but the next change can reopen it. With one address per session the mistake cannot be written. (b) The background check needs to renew tokens for dashboards that are not active, so a second, session-like code path appears anyway. (c) The reply watcher would have to be cancelled on every switch, and the user would lose the "reply finished" notification for the chat they just left. |
| **One file per dashboard.** | Token writes are rare (one renewal per 12 h per dashboard). One file and one mutex is simpler, and the list order and active id need a shared file anyway. |
| **The address as identity.** | Breaks when the address changes; cannot hold two users of one host. |
| **Keep every dashboard connected.** | Sockets and battery for dashboards nobody is looking at. The watcher and the periodic check already cover them. |

### Cache, seen-store and background check

- **Cache**: `cacheDir/chats/<id>/`, scope = profile name. Sign-out and Remove delete the folder.
- **Seen-store**: lives in that folder, so it is per dashboard and per profile, and goes away with the cache. Losing it is safe: watching starts again from that moment and nothing old is announced (`notify/Activity.kt`).
- **Background check** (`ActivityCheckJob`): still one job. It runs `check` for every dashboard that is signed in and has `notify` on.
  - The dashboards are checked side by side, each under its own time limit (30 s), so one that is unreachable (Tailscale off) does not hold up the rest.
  - While the app is on screen, only the *active* dashboard is skipped. The others are still checked: nothing on screen shows their news.
  - The five-notifications-per-check cap is per dashboard.
  - `Preferences.backgroundChecks` stays the master switch. `SavedDashboard.notify` mutes one dashboard.
- A dashboard whose refresh token is refused in the background becomes `Needs sign-in` in the list. No notification for that in the first version.

### The reply watcher, and switching in the middle of a reply

- `ReplyWatchService.watch` and `stopWatching` gain a `dashboardId`. The service looks the `Dashboard` up once with `dashboards.byId` and gives that dashboard's `session` and `socketHttp` to its `ChatConnection`. Its map key becomes `"$dashboardId/$chatId"`.
- **Switching while a reply runs**: the switch pops the transcript screen. Leaving that screen already hands a running reply to the watcher (`TranscriptScreen.kt:115`). The watcher holds dashboard A's own session and socket, so the switch to B changes nothing for it. When the reply ends or needs an answer, the user gets the notification, with A's name on it.
- **Tapping that notification**: the intent carries `EXTRA_DASHBOARD`. `MainActivity` passes it in `OpenChat`. `TalariaApp` calls `dashboards.activate(id)` first when it is not the active one, then opens the chat. An id that no longer exists is ignored. A missing id (a notification posted by the old version) means the active dashboard.
- **Sign out or Remove**: the registry tells the service to stop every watch of that dashboard, and cancels its notifications.
- **Notification ids**: tag = dashboard id, id = `chatId.hashCode()`. Request code = hash of both. Two dashboards can then hold the same chat id without one notification replacing the other. `setSubText(name)` when more than one dashboard is saved.

### Security

- A session's tokens can only go to that session's address. This is by construction, not by a check.
- All dashboards share one Keystore key. Whoever can use the key can read all of them. Separate keys would add nothing: the same app uses them all.
- Remove and Sign out revoke on the server (`POST /auth/logout`), best effort, as today. If the server cannot be reached, the refresh token stays valid on the server for up to 30 days. The app says so when revoking fails.
- The file stays out of backups and device transfer (`res/xml/backup_rules.xml`, `data_extraction_rules.xml` already exclude everything).
- A notification from dashboard A can appear while B is on screen. It names A, so a reply is never mistaken for another server's.

### Migration of an existing install

At the first start of the new version, inside `KeystoreDashboardStore.read()`:

1. `dashboards.bin` exists: read it. Delete a leftover `session.bin`.
2. Else `session.bin` exists: decrypt it with the existing key. If it holds an address, build one `SavedDashboard` (new UUID, name = host, the old address, username, display name, tokens and profile) and make it the active one. A signed-out `Saved` becomes a signed-out row, so the form is still pre-filled. Write `dashboards.bin`, then delete `session.bin`.
3. Neither: empty list.

A crash between the write and the delete leaves both files; step 1 handles that on the next start. An unreadable `session.bin` is treated as today: signed out.

- **Cache**: the old flat files in `cacheDir/chats/` cannot be matched to a dashboard (hashed names). Delete them. Cost: one start without offline content, and the seen-store starts over, which announces nothing old.
- **Notifications already showing**: they have no dashboard id; see "missing id" above.
- **The scheduled job** keeps its id and stays scheduled.
- **Downgrade** is not supported: the old version finds no `session.bin` and starts signed out.

### Tests

| Layer | What |
|---|---|
| JVM unit | `DashboardStore` migration: old `Saved` signed in, signed out, empty, damaged; both files present. Use an in-memory store plus one test of the file format with a fake cipher seam. |
| JVM unit | `Dashboards` with two `FakeDashboard` instances: add, switch, rename, sign out, remove; a renewal on A arriving after A was removed writes nothing; same address and user added twice gives one row. |
| JVM unit | Isolation: no request to fake B ever carries a token issued by fake A. `FakeDashboard` needs a `tokenPrefix` for this: today every instance issues `access-1`. |
| JVM unit | `SessionTest` adapted: sessions built from a record; the renewal and expiry cases unchanged. |
| JVM unit | `DiskCacheTest`: two dashboards, same chat id, no cross-read; clearing one leaves the other. `ActivityTest`: per-dashboard seen. |
| JVM unit | `ViewModelTest`: switching replaces the list; a notification for another dashboard activates it first. |
| Live | `LiveDashboardTest`: the one test container reached as `http://127.0.0.1:9119` and `http://localhost:9119` is two dashboards to the app. Sign in to both, check each keeps its own tokens and profile, sign out of one, the other still works. That is two more password logins; mind the ten-per-minute limit. |
| Emulator | Update over an installed single-dashboard build: still signed in, same profile. Add a second (`10.0.2.2:9119`, and `127.0.0.1:9119` through `adb reverse`). Start a long reply on A, switch to B, wait: notification names A; tap it: app switches to A and opens the chat. Remove A while a watch runs: the "following a reply" notification goes away. |

---

## 2. Sign-in by QR code or by link

### The link

```
talaria://connect?url=<dashboard address>&username=<name>&password=<password>
```

| Parameter | Required | Meaning |
|---|---|---|
| `url` | yes | The dashboard address. Goes through `ServerAddress.parse` unchanged: `https://` anywhere, `http://` only for local, private-LAN and Tailscale hosts, no userinfo, query or fragment. |
| `username` | no | Fills in the username. |
| `password` | no | See "The password" below. |

Rules, all enforced by one pure parser, `auth/ConnectLink.kt` (`ConnectLink.parse(text): ConnectLink?`):

- Scheme `talaria`, host `connect`, path empty or `/`. Anything else is not a connect link.
- Longer than 2048 characters: refused.
- A parameter given twice: refused, not "first wins".
- Unknown parameters: ignored. They never change behaviour.
- Values are percent-decoded only. `+` stays a plus sign. (Do not use `android.net.Uri.getQueryParameter`: it is not available in JVM tests, and its `+` handling would change passwords.)
- `username` is trimmed; `password` is used exactly as given.
- The link carries **no** name, no extra headers, no service token, no session token. They are not parsed.
- `ConnectLink.toString()` says only whether a username and password are present.

A QR code may hold a connect link or a plain dashboard address. Both lead to the same sheet.

### How the app treats one

A link is untrusted input. Any app or web page can open one, and any QR code can contain one.

1. `MainActivity` gets a `VIEW` intent (new intent filter: `talaria` scheme, host `connect`, categories `DEFAULT` and `BROWSABLE`). It parses the text and keeps the result in memory only: not in saved instance state, not in a `SavedStateHandle`.
2. **Nothing is sent anywhere yet.** No health probe, no DNS lookup. Otherwise a link could make the phone knock on any host, or reveal that the app is installed.
3. If the app is locked (item 4), the lock comes first.
4. A sheet shows what the link says:
   - the host, large, in the form `HttpUrl.host` gives (punycode for non-ASCII names, so a look-alike name is visible as one);
   - the full address, and "not encrypted" when it is `http://`;
   - a loopback address gets the note that it only works on the Hermes computer itself;
   - the username; whether a password came with it (never the password);
   - "This came from outside Talaria. Only continue if you asked for it."
5. An address `ServerAddress` refuses: the sheet says why and offers nothing but Close.
6. An address and username already saved: the sheet offers "Switch to it" and nothing else. A link never changes a saved dashboard. It cannot move a row to another address, so it cannot redirect saved tokens or headers.
7. **Sign in** on the sheet (or on the form behind it when a password is still needed) is the only thing that connects. Sign-in then runs as for a typed address, and adds a new row.
8. Nothing is stored until sign-in succeeds. The link and its password are dropped when the sheet closes.
9. A restored activity (`savedInstanceState != null`) and a start from Recents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`) ignore the intent's link, so it is not replayed.

### The password

Risks of a password inside a link, plainly:

- The link sits wherever it was sent: chat history, a browser history, a clipboard manager.
- `talaria://` is a custom scheme. Any other app on the phone can register it too and receive the link, password included. Android shows a chooser at best.
- A QR code on a screen can be photographed.
- A link is the easy way to get someone to sign in to a server that is not theirs. With a password in it, that takes one tap.

Recommendation (owner decides, question 1): take a password **only from a QR code scanned inside Talaria**, where the text goes from the camera straight to the app. For a link that arrives through an intent, drop the password, say "this link contained a password; type it yourself", and never show it.

### Scanning a QR code: the options

Versions were read from Google's Maven index and Maven Central on 2026-11-30. I could check that these versions exist, not their release notes or how they build with this project.

| Option | Needs | For | Against |
|---|---|---|---|
| **Google code scanner**: `com.google.android.gms:play-services-code-scanner` 16.1.0, `GmsBarcodeScanning.getClient(context).startScan()` | Google Play services | No `CAMERA` permission; Google draws the scanner; a few lines of code; the app only gets the text | No Play services, no scanner. The scanner module may download on first use. |
| CameraX + ML Kit: `androidx.camera:*` 1.7.0 with `com.google.mlkit:barcode-scanning` 17.3.0 (model in the APK) | `CAMERA` permission, own scanner screen | Works without Play services; best recognition | A few MB larger; a camera screen to build and test |
| CameraX + ZXing: `androidx.camera:*` 1.7.0 with `com.google.zxing:core` 3.5.4 | `CAMERA` permission, own scanner screen and analyzer | No Google code at all; small; fits F-Droid | ZXing is in maintenance mode; more code of our own |
| No scanner: the phone's camera app reads the code and opens the link | nothing | No code | It arrives as an intent, so the password rule above drops the password |

Recommendation: the **Google code scanner**, behind a one-method interface (`CodeScanner.scan(): String?`) so it can be replaced. Where Play services is missing, the button is hidden and pasting a link still works. If a build without Google libraries matters (question 3), choose CameraX + ZXing instead; the rest of this item does not change.

"Paste link" on the sign-in screen takes the same text from the clipboard and counts as a link, not as a scan.

### Class-level changes

- New `auth/ConnectLink.kt` (parser, pure Kotlin).
- `AndroidManifest.xml`: the intent filter on `MainActivity`. Debug and release builds would both claim `talaria://`; give the debug build its own scheme through a manifest placeholder.
- `MainActivity`: read `intent.dataString` beside the existing notification extras; a `pendingLink` state next to `requested`.
- `ui/signin/`: `ConnectLinkSheet`; `SignInViewModel` gains `fill(link, fromScan: Boolean)`; "Scan code" and "Paste link" buttons.
- New `ui/signin/CodeScanner.kt` (interface and the Google implementation).

### Tests

| Layer | What |
|---|---|
| JVM unit | `ConnectLinkTest`: good link; no scheme in `url`; duplicate parameter; wrong host or path; too long; `+` and `%2B` in a password; unknown parameters; `toString` shows no secret. Each case then through `ServerAddress.parse` (public `http://` refused, userinfo refused). |
| JVM unit | `SignInViewModel`: a link fills the form and sends nothing (`FakeDashboard.seen` stays empty) until submit; a password from an intent is dropped, from a scan kept; a link for a saved dashboard offers the switch only. |
| Live | Not needed: after the confirmation it is the normal sign-in. |
| Emulator | `adb shell am start -a android.intent.action.VIEW -d 'talaria://connect?url=http%3A%2F%2F10.0.2.2%3A9119&username=dev'` while signed out, while signed in, and while locked. Rotate with the sheet open. Kill and restore the app: no replay. Scan a code: the emulator's virtual scene can show an image as a wall poster. |

---

## 3. Extra request headers per dashboard

For a reverse proxy in front of Hermes that wants its own credential on every request.

### What the user sees

- On the sign-in form and on a dashboard's row: **Extra headers**.
- Two ways in: "Cloudflare Access service token" (two fields, Client ID and Client Secret) and "Add header" (name and value).
- Values are typed into password-style fields. Once saved, a value is shown as dots and cannot be read back, only replaced.
- A dashboard with an `http://` address cannot have extra headers; the editor says why.
- When something in front of Hermes refuses a request, the error says so and points here (see "Telling a proxy from Hermes").

### Design

- `ExtraHeader(name, value)` in `auth/Models.kt`, serializable, `toString()` without the value. Stored in `SavedDashboard.headers`, so in the same encrypted file as the tokens.
- The Cloudflare fields are stored as two ordinary headers, `CF-Access-Client-Id` and `CF-Access-Client-Secret`. No second storage path.
- `net/ExtraHeaders.kt`:
  - `ExtraHeaderRules.problem(header)`: name must be an HTTP token; value printable ASCII or tab, at most 4096 characters; at most 10 headers.
  - Refused names: `Authorization`, `Cookie`, `Host`, `Origin`, `Content-Length`, `Content-Type`, `Transfer-Encoding`, `Connection`, `Upgrade`, `Keep-Alive`, `Proxy-Connection`, `TE`, `Trailer`, `Expect`, anything starting `Sec-`, anything starting `X-Hermes-`.
  - `ExtraHeadersInterceptor(server, headers)`: an OkHttp application interceptor. For each request it adds the headers **only when** the URL is `https` and its host and port equal the dashboard's. It never replaces a header the request already has.
- Each `Dashboard` gets its own client: `baseHttp.newBuilder().addInterceptor(…).build()`. It shares the connection pool. `socketHttp` and `DashboardApi.patientHttp` derive from it, so they inherit the interceptor. `AuthApi` becomes per dashboard too, built on that client.
- A sign-in to a dashboard not saved yet uses a throwaway client with the headers typed on the form.

Where each request gets them:

| Request | Built in | Extra headers |
|---|---|---|
| Health, providers, authorize, password-login, token, refresh, `me`, ws-ticket, logout | `AuthApi` | Yes. The proxy guards these too, so they must carry them from the first probe. |
| All signed-in REST, pictures and files included | `DashboardApi` | Yes |
| WebSocket upgrade (`/api/ws`) | `GatewaySocket.open` | Yes: the upgrade is a GET through the same client. The ticket stays in the query. A test with `FakeDashboard` must prove the interceptor runs for it; if not, set the headers on the `Request` in `open`. |
| The page in the browser tab | Custom Tab | **No** |
| The browser's return to `127.0.0.1` | on the device | Not applicable |

### Browser sign-in

A browser tab cannot send our headers. Custom Tabs can pass a few on the first navigation only, restricted to harmless ones, and not on the redirects that follow. So:

- A proxy that lets nobody in without the service token blocks browser sign-in. The app cannot work around that.
- It works when the proxy lets a person through interactively on the sign-in routes (`/auth/native/authorize`, `/auth/login`, `/auth/callback`, `/login`): the user signs in to the proxy in the tab, then to the identity provider. The app's own calls afterwards (`/auth/native/token`, refresh, REST, sockets) carry the headers.
- No fallback to an embedded WebView with injected headers. It would put the proxy secret within reach of page scripts and show the user's identity-provider password to the app. Google sign-in refuses embedded views anyway.
- When browser sign-in is started for a dashboard with extra headers, the form says this in one line beforehand.

### Why not `Authorization`

Talaria holds its Hermes session as `Authorization: Bearer`. A proxy that wants `Authorization: Basic` on every request would need the same header twice. The first version refuses the name and says why. Supporting such proxies means another way to hold the Hermes session (a cookie session, or the `X-Hermes-Session-Token` sign-in), which is its own feature (question 4).

### Telling a proxy from Hermes

Today any 401 on a signed-in request ends in `SessionExpired` (`DashboardApi.kt:75`, `AuthApi.authorized()`, `AuthApi.refresh`). After one failed renewal the tokens are deleted. A proxy's own 401 (a rotated service token, a mistyped header) would therefore **sign the user out of Hermes**.

Change, needed before headers ship:

- A 401 counts as Hermes's only when the body is JSON with a `detail` field (both of Hermes's 401 shapes have one).
- Any other 401 or 403 without it, and a 3xx to another host on `/api/health`, becomes a new `HermesException.RefusedByProxy(status)`. Tokens are kept. The message: "Something in front of the dashboard refused the request. If it needs a service token or a header, check Extra headers."

### A redirect to the public address

`SignInFlow.publicAddress` follows the dashboard's hop to its `public_url` on its own. With extra headers set, it must not: the headers were typed for the first host. The sign-in stops with "The dashboard wants to be reached at `<address>`. Add it with that address." The user then types the headers for that host knowingly.

### Security

- Header values are secrets of the same rank as tokens: same encrypted file, never in `SharedPreferences`, never in saved instance state, never in a link (item 2).
- **HTTPS only.** A cleartext request never carries them.
- **Origin-bound.** The interceptor checks scheme, host and port on every request. The client also follows no redirects, so this is a second lock, not the only one.
- **Never logged.** The app logs nothing today; keep it so. If a logging interceptor is ever added it must redact `Authorization`, `Cookie` and every extra header name. `ExtraHeader.toString()` hides the value. Validate values with `ExtraHeaderRules` before they reach OkHttp, and never show or keep the message of an exception raised while building a header: OkHttp's message for a bad value can contain the value.
- Write-only in the UI, so someone holding the unlocked phone cannot read a service token off the screen.
- Mark the fields as passwords, so keyboards do not learn the values.
- Remove deletes them. Sign out keeps them (they belong to the proxy, not to the Hermes session); the row menu says so.

### Migration

None. `headers` defaults to an empty list, so files written by item 1 read as before.

### Tests

| Layer | What |
|---|---|
| JVM unit | `ExtraHeaderRulesTest`: token names, refused names, control characters, limits. |
| JVM unit | `FakeDashboard` gains: all request headers in `Seen`, `requiredHeaders` (answers 403 HTML without them), and an HTTPS mode (MockWebServer with a self-signed certificate the test client trusts), because headers are HTTPS-only. Then: every `AuthApi` call, a `DashboardApi` call and the `/api/ws` upgrade carry the headers; a plain-HTTP fake gets none; a second fake on another port gets none. |
| JVM unit | Proxy 401 and 403 without JSON give `RefusedByProxy` and keep the tokens; Hermes's 401 still renews and expires as `SessionTest` expects. |
| JVM unit | `SignInFlowTest`: with headers, a public-address hop stops instead of following. |
| JVM unit | A sweep test: `toString()` of `ExtraHeader`, `SavedDashboard`, `SavedDashboards` contains no value. |
| Live | The test container has no proxy. Optional, outside the automated set: put a small reverse proxy that checks one header in front of it. |
| Emulator | Add headers on the form; edit them on a saved dashboard; confirm the value cannot be read back; an `http://` dashboard refuses headers. |

---

## 4. App lock

### What the user sees

- Settings → Privacy and security: **App lock**, off by default. Turning it on asks for the fingerprint, face or screen lock once, to prove it works.
- **Lock after**: Immediately, 1 minute (default), 5 minutes, 15 minutes.
- **Notification content** (shown when the lock is on): Hidden (default) or Shown.
- A locked app shows only its icon and an Unlock button. The system prompt opens by itself; if it is dismissed, the button brings it back.
- One lock for the whole app and every dashboard.

Talaria keeps no password, so the thing to guard is the screen.

### When it locks

| Event | Locked? |
|---|---|
| The process starts (cold launch) | Yes |
| Back on screen after longer than "Lock after" | Yes |
| Back on screen sooner | No |
| Screen off and on again | Counts as time in the background |
| Rotation | No (`isChangingConfigurations`) |
| Returning from something the app itself opened: file or photo picker, QR scanner, the sign-in browser tab, the unlock prompt | With "Immediately": no. With a time: the time decides. |

Time is `SystemClock.elapsedRealtime()`: it keeps counting in sleep and does not follow changes of the wall clock. A reboot resets it, and a reboot is a cold launch.

### What stays reachable while locked

| Thing | While locked |
|---|---|
| Any screen of the app | No. The navigation graph is not drawn or composed, so screen readers cannot read it either. |
| The reply watcher and the periodic check | Keep running. They need the tokens. |
| New notifications | Posted. With "Hidden": title is the dashboard's name, text is "New reply" or "Needs an answer"; no chat title, no reply text. With "Shown": as today. |
| Tapping a notification | Opens the lock; after unlocking, the chat. |
| A `talaria://connect` link | The lock first, then the sheet. |
| A browser sign-in coming back | Finishes underneath; the result shows after unlocking. |
| The app's picture in Recents | Hidden. |
| A notification action that does something (none exist today) | Must require unlocking if one is ever added. |

Independent of the lock, set `VISIBILITY_PRIVATE` with a redacted public version on reply notifications, so the phone's own lock screen can hide them when the user asked Android for that.

### Design

- **API**: `androidx.biometric:biometric`, `BiometricPrompt` with `setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)`. That pair works from API 28, the app's minimum. `BiometricManager.canAuthenticate` with the same value says whether the lock can be turned on. Latest stable is 1.1.0; 1.4.0-rc01 exists with a `biometric-compose` artifact that I could not read up on from here.
- With 1.1.0, `BiometricPrompt` needs a `FragmentActivity`. `MainActivity` changes its base class from `ComponentActivity` to `FragmentActivity` (which extends it; `setContent` keeps working). This adds the Fragment library.
- No `CryptoObject`. The lock is a gate in front of the screen.
- New `security/AppLock.kt`, pure Kotlin: state `Unlocked`, `Locked`, `Authenticating`; `onBackground()`, `onForeground()`, `unlocked()`, `expectReturn()` for the app's own pickers; takes the clock as a parameter. `TalariaApplication`'s existing activity counter drives it.
- `Preferences` gains `appLock`, `lockAfterSeconds`, `hideNotificationText`. They are not secrets.
- `ui/TalariaApp.kt`: the `NavController` is created above a branch that shows either `LockScreen` or the `NavHost`, so the back stack survives a lock.
- `MainActivity`: when the lock is on, `setRecentsScreenshotEnabled(false)` on API 33 and later; `FLAG_SECURE` on API 28 to 32, where nothing else hides the Recents picture (question 7).
- `notify/ChatNotifications.post` takes the redacted form when `hideNotificationText` is on. Both callers (`ActivityCheckJob`, `ReplyWatchService`) go through it.
- The device has no screen lock any more (the user removed it after turning the app lock on): the app stays locked and offers two ways out: "Set a screen lock" (system settings) or "Remove all dashboards from this device" (question 8).

### Security, plainly

- It stops someone who holds the unlocked phone from opening the app. It does not encrypt anything more than today.
- The tokens stay readable to the app without the user present, because the background check and the reply watcher need them. Binding the Keystore key to user authentication would make the lock stronger and stop every notification while locked. Rejected for that reason.
- The device credential is always accepted, so the lock is exactly as strong as the phone's PIN.
- Notifications are the leak that remains. That is why "Hidden" is the default once the lock is on.
- On API 28 to 32 the lock also blocks screenshots of the app, as a side effect of hiding the Recents picture.

### Migration

None. Off by default.

### Tests

| Layer | What |
|---|---|
| JVM unit | `AppLockTest` with a fake clock: cold start locked; each timeout just under and just over; rotation; `expectReturn`; no re-lock while `Authenticating`; lock off means never locked. |
| JVM unit | `ChatNotifications`: the text chosen for hidden and shown (pull the choice into a pure function). |
| Live | Not applicable. |
| Emulator | Biometrics need set-up first: give the emulator a PIN (`adb shell locksettings set-pin 1111`), start fingerprint enrolment in Settings, and send touches with `adb -e emu finger touch 1` until it is enrolled. Later the same command unlocks, and `adb -e emu finger touch 2` is a wrong finger. Then: turn the lock on; cold start; background for under and over the time; "Immediately" with a photo picker and with the sign-in browser; cancel the prompt and use the button; unlock with the PIN instead; tap a notification while locked; open a connect link while locked; look at Recents; remove the PIN and see the two ways out. Run once on an API 28 or 29 image: the prompt differs most there. |

---

## 5. Smaller items

### Which dashboard opens at launch (S)

- A setting on the Dashboards screen, shown with two or more rows: **At launch**: Last used (default) or Ask every time.
- "Ask every time": a cold start shows the Dashboards screen and connects to nothing until a row is tapped. A notification tap or a connect link still goes straight to its own dashboard.
- Design: `Preferences.askAtLaunch`. `Dashboards.restore()` leaves `active` null when it is set; `TalariaApp` shows the list when `active` is null and the list is not empty.
- Tests: JVM for `restore()` with the setting on and off, and for a notification bypassing the question. Emulator: one cold start each way.

### "Need help connecting?" (S)

- A link on the sign-in screen. Three questions: is the dashboard running; does it have a username and password; how will the phone reach it (Tailscale, same Wi-Fi, an HTTPS address of your own).
- The answers produce one prompt, with Copy and Share buttons. The user sends it to Hermes wherever they already talk to it. The app sends nothing itself.
- The prompt asks Hermes to: ask before anything that needs the user's password or changes system settings; check or start the dashboard so it survives a restart; keep sign-in on and never turn it off; set a signing secret so sessions survive a restart; set up the chosen way to reach it without opening the port to the internet; check the address from the phone's network; then give the address, the username and the `talaria://connect` link, without the password.
- The prompt is in the app's language (`res/values*/connect_prompt.xml`, 10 languages). The link, `hermes dashboard` and `tailscale serve` stay as written.
- No plugin step, since Talaria uses stock Hermes only.
- Design: `ui/signin/ConnectGuide.kt`, with the prompt builder as a pure function over the string resources.
- Tests: JVM: every answer combination yields a prompt that says to keep sign-in on and never says to disable it or to open a port to the internet; the link shape in the prompt parses with `ConnectLink.parse` once filled in; every language has the six steps, the link and the commands, and nothing that opens the dashboard to everyone. Emulator: copy and share.
- Whether a real Hermes follows the prompt depends on its model. Try it once by hand against the test container.

---

## Build order

| Step | What | Size | Notes |
|---|---|---|---|
| 1 | Item 1, storage and wiring: `SavedDashboard`, `DashboardStore` with migration, `Dashboard`, `Dashboards`, per-dashboard cache and seen-store. Still one dashboard in the UI. | L | The risky part: every screen changes where it gets its APIs. Ship it alone and run the whole test set. |
| 2 | Item 1, the rest: Dashboards screen, add, switch, rename, sign out, remove; background check over all; watcher and notifications with a dashboard id. | M | |
| 3 | Proxy-versus-Hermes 401 (`RefusedByProxy`), then item 3, extra headers. | M | Builds on the per-dashboard client from step 1. |
| 4 | Item 2: `ConnectLink` and the sheet (S), then the scanner (S). | M | After 3 only so the form already has its final shape. |
| 5 | Item 4, app lock. | M | Independent of 3 and 4. Can run in parallel once step 2 has settled `ChatNotifications`. |
| 6 | Item 5: launch choice (S), help guide (S). | S + S | The guide needs the link from step 4. |

## Open questions for the owner

1. **Password in a link.** Never; only from a QR code scanned inside the app (recommended); or from any link?
2. **Other apps' codes.** Should a scanned or pasted code in another app's link format be read too? (The manifest would still claim only `talaria://`.)
3. **Google libraries.** Is Play services acceptable for the scanner, or should the app stay free of Google libraries (F-Droid, phones without Play)? That picks between the Google code scanner and CameraX + ZXing.
4. **Proxies that need `Authorization: Basic`.** Not supported by this design. Do you need them? It would add a second way to hold the Hermes session.
5. **Sign out and Remove.** Keep both, with Sign out keeping the row and its headers? Or one action only?
6. **Notifications per dashboard.** Is the mute switch per dashboard wanted in the first version, or is the one global switch enough?
7. **Screenshots.** With the lock on, phones on Android 9 to 12 cannot take screenshots of the app. Acceptable? Should newer phones be blocked as well, for the same behaviour everywhere?
8. **A removed screen lock.** Stay locked with "set a screen lock or remove all dashboards" (recommended), or turn the app lock off quietly?
9. **Lock defaults.** 1 minute and hidden notification text as defaults: right for you?
10. **Extra headers over `http://`.** Never (recommended)? A LAN proxy that checks a header over plain HTTP would then not be usable.
11. **Tapping a notification of another dashboard.** Switch at once (recommended), or ask first?
12. **Verified links later.** `https://0t2.me/…` App Links cannot be claimed by another app, unlike `talaria://`. They need a file hosted on the domain and a fixed signing key. Worth planning for a public release?
13. **The help prompt's language.** English only, or also in the app's other languages?

## UNVERIFIED

1. Nothing in this spec was compiled, run, or tried on an emulator or against a server.
2. OkHttp 5.5.1 runs application interceptors for the WebSocket upgrade request. True of earlier OkHttp as I remember its source; the 5.5.1 jar was not inspected. The spec asks for a test that settles it.
3. OkHttp's error message for an invalid header value includes the value for headers it does not treat as sensitive. From memory of OkHttp 4.
4. Cloudflare Access: that sending both service-token headers on every request is enough without returning its cookie; what it answers when it refuses (a redirect or a 403); that header-authenticated WebSocket upgrades pass. Not tested; no Cloudflare set-up here.
5. That a proxy's 401 or 403 never has a JSON body with a `detail` field. A proxy could be configured to send one; it would then be taken for Hermes's.
6. Custom Tabs and extra headers: first navigation only, restricted set. From memory of Chrome's behaviour.
7. `androidx.biometric`: that `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` works on API 28 and 29 while the `BIOMETRIC_STRONG` pair does not; that 1.1.0 needs a `FragmentActivity`; what 1.4.0-rc01 and `biometric-compose` offer.
8. Google code scanner: the API names, that it needs no camera permission, and when its module downloads.
9. Library versions (play-services-code-scanner 16.1.0, mlkit barcode-scanning 17.3.0, CameraX 1.7.0, ZXing core 3.5.4, biometric 1.1.0 and 1.4.0-rc01) were read from the public indexes on 2026-11-30. Their release notes, and whether they build with AGP 9.5.3 and compileSdk 37, were not checked.
10. The emulator fingerprint commands (`adb -e emu finger touch`, `locksettings set-pin`) on the current emulator image.
11. That a `NavHost` can leave composition while locked and come back with its back stack and view models intact, given a `NavController` created above it.
12. `setRecentsScreenshotEnabled` on API 33 and later, and that `FLAG_SECURE` must be set early to hide the Recents picture on older versions.
13. `android.net.Uri.getQueryParameter` turning `+` into a space.
14. Whether Android writes a `VIEW` intent's full address to the system log, which would put a link's password there.
15. That the test container answers on both `127.0.0.1:9119` and `localhost:9119` (the API doc says a `0.0.0.0` bind accepts any `Host`), and that the emulator's virtual scene can show a QR image.
16. How long Android lets the periodic job run when several dashboards are slow or unreachable.
17. That a real Hermes agent, given the help prompt, produces a usable `talaria://connect` link.

## Settled while building (2026-11-30)

All six steps are built. Unit tests (304, with the 50 new ones), three live tests against the test
container, and a pass on the emulator (API 36).

**How the open questions were settled** (the recommendation, where the file gave one; each is one line to change)

| # | Question | Built |
|---|---|---|
| 1 | Password in a link | Only from a code scanned inside the app. From an intent or the clipboard it is dropped, and the sheet says so. |
| 2 | Other apps' codes | Not read. A scanned or pasted code is read only as a `talaria://connect` link or a plain dashboard address. The manifest claims only `talaria://`. |
| 3 | Google libraries | The Google code scanner (`play-services-code-scanner` 16.1.0), behind `CodeScanner`. Without Play services the button is not shown. |
| 4 | `Authorization: Basic` proxies | Not supported; the editor says why. |
| 5 | Sign out and Remove | Both. Sign out keeps the row and its headers. |
| 6 | Mute per dashboard | Built ("Mute notifications" in the row's menu). |
| 7 | Screenshots | Android 13+: the Recents picture is hidden, screenshots still work. Android 9 to 12: `FLAG_SECURE`, so no screenshots while the lock is on. |
| 8 | A removed screen lock | Stays locked, with "Set a screen lock" and "Remove all dashboards". |
| 9 | Lock defaults | 1 minute; notification content hidden. |
| 10 | Headers over `http://` | Never. |
| 11 | A notification of another dashboard | Switches at once. |
| 12 | Verified links | Not built. |
| 13 | The help prompt's language | English only: it is read by Hermes. |

**Where the code differs from the plan**

- **`Session` kept its shape.** The plan made a session immutable and moved signing in out of it. Built
  instead: the session holds its saved record and its address as one value, read once per request
  (`Held`), so a token cannot be paired with another address; and the app only ever signs in on a
  throwaway session that saves nowhere (`Dashboards.signInWith`), whose result is then committed and
  given a fresh `Dashboard`. A dashboard's own session therefore never changes address, and the fifteen
  tests that build a `Session` directly did not have to change.
- **The record is still called `Saved`**, with `id`, `name`, `headers` and `notify` added. A session
  saves through a view of the file that names its record (`RecordStore`); it writes only what a session
  owns (tokens, profile, address, user), so a rename or new headers are never undone by a renewal.
- **Scopes were left alone.** Cache keys still carry address, user and profile inside each dashboard's
  own folder. Changing them to the profile alone would have bought nothing.
- **No "Unreachable" state on a row**: it shows Signed in or Needs sign-in. Probing every saved
  dashboard whenever the list opens was not worth the requests.
- **Extra headers are edited in a sheet**, from the row's menu and from the sign-in form, not on a
  screen of their own. A new connection needs a valid HTTPS address before the editor accepts a
  header. Changing the scheme, host or port clears the form's proxy headers and password. A
  confirmed connect link can then fill its own fields. Authenticated media requests use the same
  scheme, host and port check for the bearer token.
- Signing in to a saved dashboard as another user selects or creates that user's own row. When a
  login or a header change replaces a dashboard client, the preceding client loses access to the
  saved session.
- Sign-out sends the available access and refresh tokens to the stock logout route. If the server
  does not return its login redirect, the dashboard list reports that remote sign-out could not
  be confirmed.
- **The lock removes notification buttons** (answers, Mark as read, Stop) rather than making each ask
  for the lock: a notification then only opens the app, which is locked.
- **Behind the lock the share screen names no chat**: shared content goes to a new chat, which opens
  after unlocking.
- **`startActivityForResult` marks "the app opened this itself"** for the "At once" setting, so pickers
  and the sign-in page are covered in one place. The scanner is started by Play services and marks it
  by hand.
- **The app's own 401 rule has one exception**: a 401 with no body at all (the answer to a `HEAD`) is
  taken for Hermes's. It only leads to a renewal, and the renewal is where a proxy is told apart:
  when Hermes renews the session and the new token gets the same bodiless 401, `Session.authorized`
  throws `RefusedByProxy` and keeps the session.

  `POST /auth/native/refresh`, the one call that ends a session, never takes a 401 without a JSON
  `detail` for Hermes's.

**Answers to the unverified points**

- `[2]` OkHttp 5.5.1 runs application interceptors for the WebSocket upgrade: `ExtraHeadersTest` sees the
  header on `/api/ws`.
- `[7]` biometric 1.1.0 needs a `FragmentActivity`; `MainActivity` is one now. `BIOMETRIC_WEAK or
  DEVICE_CREDENTIAL` shows the PIN prompt on API 36.
- `[9]` play-services-code-scanner 16.1.0, biometric 1.1.0 and okhttp-tls 5.5.1 (tests) build with
  AGP 9.5.3.
- `[10]` `locksettings set-pin 1111` and `locksettings clear --old 1111` work. The fingerprint was not
  enrolled; the PIN was used.
- `[11]` A `NavHost` that leaves composition while locked comes back with its back stack: locked with a
  chat open, unlocking shows that chat, and Back leads to the list.
- `[15]` The test container answers as `127.0.0.1:9119` and as `localhost:9119`; `LiveDashboardsTest`
  uses that for two dashboards. On the emulator the second was `127.0.0.1:9119` through `adb reverse`.

**Seen working on the emulator**: an install of the single-dashboard build updated in place and still
signed in (`session.bin` became `dashboards.bin`, the cache moved into a folder per dashboard); a
second dashboard added; the list with both, "In use" and "Ask which one at start"; the chat list titled
after its dashboard; switching; a connect link for a saved dashboard (switch only) and for a new one
(password dropped, plain http noted, the form filled and nothing sent); the app lock turned on with the
PIN, a locked cold start, the prompt cancelled and brought back with the button, a short absence that
does not lock, "At once" that does.

**Not verified**

- Scanning a code: the Google scanner was not opened on the emulator.
- Extra headers against a real proxy or Cloudflare Access `[4]`; the editor on a device.
- A notification from one dashboard tapped while another is shown, and its name under the title.
- The background check across several dashboards on a device, and how long Android lets it run `[16]`.
- Fingerprint and face, the hidden notification text on screen, the Recents picture, Android 9 to 12,
  and the phone with its screen lock removed.
- Browser sign-in to a second dashboard, and with extra headers set.
- Whether a real Hermes follows the help prompt `[18]`.
- Whether Android logs a `VIEW` intent's full address `[14]`.


## Environment variables

**Settings → Hermes host → Environment variables** follows the signed-in
dashboard and the profile selected when the page opens. The editor starts
disabled. It displays the destination before asking the user to enable it.
The dashboard's encrypted account record stores an opt-in flag. Signing
out, expiry and a new login clear the flag. The authenticated transport
checks HTTPS, the login, profile and flag again before sending each request.

- The editor reads `GET /api/env?profile=<name>` when it opens or resumes,
  on refresh and after a write. The HTTP client uses no cache. The list
  initially shows configured and custom entries, and search can find
  catalog entries. A set value appears as a generic mask. The API omits
  the distinction between an empty catalog value and an absent one, so the
  matching catalog entry remains available by name through search.
- New names are uppercased as entered and must match `[A-Z_][A-Z0-9_]*`.
  The editor refreshes the list before adding and asks before replacing an
  existing value. Existing legacy names retain their case during edits.
  A case-only collision with a configured key directs the user to that key
  in the list. Values are single-line, and blank values require confirmation.
- `PUT /api/env` saves a value, `DELETE /api/env` removes it after
  confirmation, and `POST /api/env/reveal` reads one key after an explicit
  request. Revealed text appears in a secure dialog for up to 15 seconds.
  The page clears its list, drafts and revealed values in the background,
  on exit or when the selection changes. Provider setup has its own
  credential forms.
- The server updates the selected profile's file, normally
  `~/.hermes/.env` for the default profile, and may reconcile provider
  credential mirrors. Some running processes need a manual reload. If a
  write result is uncertain, the app refreshes the list and asks the user
  to check it before retrying. The stock API has no compare-and-set version.

For a Dashboard reached over HTTP on a tailnet, Tailscale Serve can add
HTTPS at the phone-facing address while forwarding to the local HTTP port.
Enable MagicDNS and HTTPS in the tailnet, run `tailscale serve --bg 9119` on
the Dashboard host with its actual port, and set Hermes `dashboard.public_url`
to the HTTPS address printed by Serve. Restart the Dashboard and add the new
address in Talaria. The proxy stays within the tailnet's access policy. See
[Tailscale Serve](https://tailscale.com/docs/reference/tailscale-cli/serve) and
[Dashboard host and proxy settings](../api/01-auth-connection.md#reaching-the-dashboard-what-the-user-sets-up).

[Hermes Dashboard environment routes](https://github.com/NousResearch/hermes-agent/blob/v0.23.5/hermes_cli/web_routers/config_env.py)
