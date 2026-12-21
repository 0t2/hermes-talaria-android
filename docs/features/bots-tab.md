# The Bots tab

The Bots tab lists every Hermes profile as a bot, with the group chats above them when the server has
them. It is laid out like the chat list, so that the two tabs read the same way.

Code: [BotsScreen.kt](../../app/src/main/java/me/zerot2/talaria/ui/bots/BotsScreen.kt) draws the tab,
[BotsViewModel.kt](../../app/src/main/java/me/zerot2/talaria/ui/bots/BotsViewModel.kt) keeps the
roster, and [BotList.kt](../../app/src/main/java/me/zerot2/talaria/ui/bots/BotList.kt) holds the rules
below, tested in `BotListTest`. The protocol is in [../api/06-bots-groups.md](../api/06-bots-groups.md).

## Layout

- **No title bar.** The tab bar already names the screen. The list starts at the top, as the chat list does.
- **Sections.** "Pinned" holds the bots pinned on any client. "Recent" holds bots talked to in the last
  30 days. "Others" holds the rest. Within each section the roster's own order applies: most recently
  active first, then by name. An empty section is not shown.
- **Search.** A search button sits on the first heading, whichever section that is. It opens a search
  bar in place of the list's top. The search keeps the bots whose name, profile or description contains
  the text, and the rooms whose name does. Back closes it.
- **Back to the top.** Tapping the Bots tab while it is open scrolls back to the top.
- **Its place is kept.** The list's scroll position lives in the roster's view model, which outlives the
  tab, so a visit to another tab comes back to the same place. The chat list keeps its place the same way.
  In Agents, the same model keeps the topic rows and expanded counts while a chat is open. On return
  the rows can be laid out at their previous height while fresh history loads.
- **Retrying topics.** After a partial read, tapping Retry shows progress while `GET /api/sessions`
  reloads history and the gateway reconnects for `session.active_list`. A successful retry briefly
  confirms the update. A partial result keeps the available rows and offers another attempt.
- **New group chat.** The button in the bottom corner starts a group chat, like the chat list's
  new-chat button. It is hidden when the server cannot make group chats. The Group chats heading
  appears only once a group chat exists.
- **A group chat's row.** Under the name is the last message and who said it ("You:" for the user),
  as on a bot's row. It is read from the end of the room's log (`groups.log`, the last 40 events) only
  for rooms whose `latest_seq` moved, for the 30 most recent rooms, and kept in the disk cache
  (`group-previews`). A room with no message in that window shows its members instead.
- **Disbanding a group chat.** A long press on a room's row offers "Disband" when
  `groups.capabilities.methods` lists `groups.disband`. It asks first, as the room's own menu does,
  then calls `groups.disband` and takes the row away once the tombstone comes back. A refusal is
  shown in the dialog. Hermes has no way to delete a room: a disbanded room keeps its log on the server.
- **Two panes on a wide window.** Where the window has room for two panes (`calculatePaneScaffoldDirective`,
  as the chat list uses), `BotsWorkspace` in `BotDestinations.kt` puts the list on the left and what is
  opened beside it, 8 dp apart over the app's background. A tapped bot's chat (`BotChat`, with the call
  and new topic buttons, its state kept in `PaneStores` while it stays open) or a tapped room opens
  there, and its row is marked in the grey the chat list uses for its open chat. With nothing open, the
  pane is the new group chat form, without a back arrow, and the room it creates opens in its place.
  Until the group capabilities are known the pane stays empty rather than guess; where no room can be
  made, it opens the most recent room, else the most recent bot's chat. Back shows the starting point
  again. The list's edge drags like the chat list's (`PaneBoundary`), from 280 dp. What is open is saved
  with the screen. On a narrow window a bot's chat and a room are screens of their own, as before.
- **Two chats side by side.** On a wide window a long press on a bot's row or a room's row offers
  "Open beside the open chat", which opens it in a second pane beside the first, so a bot's chat and a
  group chat, or two of either, can be read at once. Both rows are marked. The list stays on the left
  where the window is at least 1100 dp wide; on a narrower one the two chats share the window. Back
  closes the second chat first. The same chat is never opened in both panes.
- **New bot.** Bots are made from Settings, on the Profile page ("New bot"), so a long list of bots
  never pushes the way to start a group chat out of reach. The page reads the profiles again when the
  user comes back to it.

## A bot's row

- **Unread.** A bot whose chat moved on since the user last saw it here shows a dot on its picture,
  with a bold name and a coloured time. "Seen" is local to the app: when a bot's chat is opened from
  this tab, its `lastActive` is remembered, per dashboard account (`bots-seen` in the disk cache). A bot
  seen for the first time starts as read, and a chat whose last message is the user's is never unread.
  Bot chats are hidden from the chat list, so they are almost always opened from here. A chat opened from
  a notification is marked seen the next time it is opened from this tab.
- **Other chats.** In Agents, the unread dot belongs only to the agent's own chat. Show more
  counts unseen replies outside the preview, including older pages. Folding moves the count to
  the expand control. Pinned topics have their own rows. Orange marks requests separately.
- **What it is doing.** `session.active_list` gives the live sessions of the gateway. When the bot's own
  chat is starting, working, streaming or resuming, the row says "Running" and shows a small spinner.
  When the chat waits and `approval.pending` has a request for it, the row says it needs approval, in
  the error colour. A background worker (a Kanban task, a tool) that reported in the last 150 seconds
  through the roster's `worker_session.last_active` also counts as running, because workers report at
  least once a minute.
- **Long press.** The menu pins or unpins the bot, hides it or shows it again, opens its management
  page, or adds it to the home screen. Pinning writes `pinned` in the profile's `ui_meta["hermes-bots"]`,
  the same field Hermes Desktop uses, through `profiles.configure` with the expected revision. It
  retries when another client wrote in between. The list changes at once. If the write fails, the
  change is undone and a dialog says why. Hiding works the same way with `hidden`.
- **Colour.** Without a picture, a bot's initial sits on `ui_meta["hermes-bots"].color` when that is a
  hex colour (`#rgb`, `#rrggbb`, with or without alpha, drawn opaque), the forms Talaria web reads;
  otherwise on a colour made from the profile's name. Hermes Desktop stores `hsl(...)` for the colour
  it gives a new bot and for its classic picker, which neither Talaria client reads, so such a bot shows
  its name's colour here and on the web. The same colour is used wherever the app draws a bot's
  initial: the Bots tab, chat portraits in every look, the new-chat panel, the bot switcher, rooms and
  board assignees. Chat screens take it from the `profiles.list` read they already make for the bots'
  names; board screens from the roster this tab last cached, so a board opened before the Bots tab
  ever loaded shows the names' colours.

## Hidden bots

`ui_meta["hermes-bots"].hidden` takes a bot off the list, here, on Talaria web and on Hermes Desktop.
Talaria web only reads it; this app and Desktop set and clear it.
Only the list changes, as on Desktop (`hidden-bots.ts`): the bot keeps working, stays in its rooms
and under its name in them, and can still be opened from a shortcut, a link or a room.

- **Where they go.** The bots hidden are kept in `BotsState.hiddenBots`. A heading "Hidden · n" at the
  end of the list shows them when tapped, dimmed, as Desktop's "show hidden bots" does; it is closed
  again on the next visit. A search shows the hidden bots it matches whether the section is open or not.
  When every bot is hidden, the list still shows, with only that heading, and the search button sits on it.
- **Showing one again.** A long press on a hidden bot's row offers "Show in the list", or the switch on
  its details page. That writes `hidden: false`, as Desktop does, rather than removing the key: Desktop
  lays the server's settings over those it keeps locally, so a removed key would leave the bot hidden
  on a Desktop that had hidden it. A missing key, `false` and `null` are all read as shown.
- **What else leaves them out.** The bot picker of the Minimal layout and the Voice tab, the attention
  list and the scheduled-report check skip hidden bots, as Desktop never toasts one.
- **Talaria web** leaves them out of its list too, and has no way to hide, show or unhide a bot: it
  relies on this app or Desktop for that.
- **The cache.** The roster is cached whole, hidden bots with their `hidden`, title and colour, and split
  when it is read back, so rooms and boards still know a hidden bot's name and colour. Whether to write
  it is decided against what the cache holds, not against the list on screen, which may already show a
  pin or hide the server has not confirmed. Once `profiles.configure` has answered, the change stays even
  if the roster read after it fails; only a failed write puts that one bot back.

## A bot's details page

Under Profile, after Personality, are the bot's description, which Talaria web also edits, and the
colour and hiding Hermes Desktop offers. Talaria web reads the colour and `hidden` but cannot set
either. They are read with the roster (`profiles.list {include_sessions: false}`) when the page opens
and are not offered for change until that read answers, so that an unread description is never saved
over the stored one; a failed read says so, and a tap on any of the three, the switch too, reads again.

- **Description.** The profile's own (`profile.yaml`), saved with `PUT /api/profiles/{name}/description`
  and `{"description": "…"}`, which marks it as written by the user so Hermes's describer leaves it. Only
  this one is shown, as Talaria web and Hermes read it: a `description` an older Desktop kept in `ui_meta`
  is ignored, so a cleared description stays cleared.
- **Colour.** "Automatic" or one of [`BOT_COLORS`](../../app/src/main/java/me/zerot2/talaria/bots/Bots.kt):
  Hermes Desktop's twelve swatches (`PROFILE_SWATCHES`, every 30° of hue at 68% and 58%) written as
  `#rrggbb`, so that Talaria web draws them too. A pick writes `color` and, as Desktop does, `custom: true`.
  Any stored colour counts as chosen, Desktop's `hsl(...)` too. Automatic writes `color: null` (with
  `custom: true`), as Desktop's own reset does, so that a Desktop holding the old colour drops it; a
  missing key and `null` are both read as Automatic. The page's own
  picture shows the colour. Desktop's classic look fills the bot's face with the colour as stored; its
  newer default look (1.0.0) rounds it to the nearest of its own eight colours.
- **Hide from the Bots tab.** The switch writes `hidden: true` or `false`, as the long press does.

## Still to check on a device

- The two panes on the tablet: a bot's chat and a room beside the list, the form after back, and the list's edge.

- The spinner and approval line while a bot answers, and while a Kanban worker runs.
- Pinning from the phone shows on Hermes Desktop, and the other way round.
- A colour picked on the phone shows on Talaria web and on Hermes Desktop (classic look as picked, newer look rounded); hiding on the phone or on Desktop hides on every client.
