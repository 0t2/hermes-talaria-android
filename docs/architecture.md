# How the code is put together

Code, under `app/src/main/java/me/zerot2/talaria/`:

- `net/` — dashboard address rules, the HTTP client, authenticated requests (`DashboardApi`)
- `auth/` — sign-in flows (password, and browser with a loopback redirect: `BrowserSignIn`), tokens, the
  saved session (`Session` is what every authenticated request goes through), the saved dashboards
  (`Dashboards` is the list and its one file; a `Dashboard` is everything the app has for one of them),
  connect links (`ConnectLink`)
- `security/` — when the app locks (`AppLock`)
- `capabilities/`, `providers/` — what a profile can do and where its models come from (`CapabilitiesApi`,
  `ProvidersApi`): each made for one profile, named in every request
- `gateway/` — the chat WebSocket: JSON-RPC calls, events, server requests (`GatewaySocket`)
- `chat/` — chat list and stored messages (`ChatApi`), how stored rows become a transcript (`Transcript.kt`),
  how live events do (`LiveTranscript`), and the connection that keeps a chat attached (`ChatConnection`)
- `bots/` — the bot roster and finding or creating a bot's own chat (`Bots.kt`)
- `groups/` — group chats: models and refusals (`Groups.kt`), the log as a conversation
  (`RoomTranscript.kt`), the connection to one room (`GroupConnection`), the record of unconfirmed
  messages (`SendJournal`)
- `ops/` — scheduled tasks, boards, files (`OpsApi`)
- `cache/` — the on-device copy of the chat list and recent chats
- `notify/` — the foreground service that follows a running reply, the periodic check for
  activity the user has not seen (`ActivityCheckJob`, `Activity.kt`), the look at the inboxes of
  scheduled reports and the listener that asks for it while the app is open (`ScheduledReports.kt`,
  `ReportWatch.kt`), the alarm that asks for it shortly after a scheduled task was due
  (`ReportPlan.kt`, `ReportAlarms.kt`), and the service that keeps the app
  running while the user signs in in a browser (`SignInWaitService`)
- `ui/` — Compose screens and the navigation graph (`TalariaApp.kt`)

How a chat screen is put together: stored messages come over REST and are the source of truth; what
arrives live over the WebSocket is laid over them and dropped again whenever the stored transcript
is re-read (on every reconnect, and at the end of a reply that was joined part-way).

A chat is read over REST first and connected to after, so that it shows before the socket is open.
A reply that ends between the two would be left without its end: the rows read stop inside the turn,
and the session is idle by the time it is resumed. Hermes stores a turn's rows while it runs, so
`stopsInsideATurn` (`chat/Rows.kt`) tells from the last row read (a user or tool row, or an assistant
row with tool calls), and only then, with an idle session, is the transcript read once more on the
first attach. A chat that ends with a finished reply is read once. A turn that was stopped half-way
keeps looking unfinished, and costs that chat one more read each time it is opened.

A reply that is joined part-way is caught up with in one of two ways (`ChatConnection.replay`). The
server keeps the last 512 events of a chat; while they still hold the reply's start, the reply is rebuilt
from them and replaces the part of it the server has already stored. A fast model streams past 512
events within seconds; then the steps already stored are shown as stored, and the text being written is
completed from the snapshot the server gives when attaching.

The [feature map](features/README.md) links each area to its screens and data.
