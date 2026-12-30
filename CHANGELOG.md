# Changelog

Every change a user would notice is listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- Find out why a notification did or did not come: Settings → Notifications → Notification record lists the last 7 days of pushes, checks and pairings on this phone, without message text, and can be copied for a bug report.
- See your work on the home screen. The Recent work widget shows how much is stuck, under way and finished today, and lists what is not finished; tap a line to open it in Talaria. It follows “Show chat titles outside the app”, and is read again with the background check or by its button.
- Open a result straight from the Recent page. A row shows the newest page and the newest pull request that its steps name, and the open matter lists up to five.
- See what changed on the Recent page since your last look: a dot marks those matters, and a button above the list shows only them. This phone remembers what you saw.
- Sum up the Recent page with Hermes. The button starts a new chat with a short request and the list of what is stuck, under way and finished in the last day already in the message field.
- Ask Hermes about a matter on the Recent page. The button starts a new chat with a short request and the matter’s title, numbers and addresses already in the message field. Send it as it is or add your question.
- See what is stuck, under way and finished lately on one page: Recent, which the Boards tab now opens on until you pick a board. It has one row per matter by day, folds each day's finished ones into a line, and shows the course of the one you open as a timeline, with a way back to the chat it was ordered in when that is known. With the optional Focus plugin, Multica issues are in the same list. A small badge shows the number of a matter's Multica issue and opens the issue when its address is known.
- Switch a plugin's own on/off settings under its row in Capabilities → Plugins, without restarting the gateway. Plugins installed from a repository now come first in that list, then the other installed ones, and those that come with Hermes last. A plugin whose switch takes effect only after a gateway restart now says so.
- Expand a schedule card in chat to read its latest completed report without changing the inbox. Single wrapped schedule calls now show the same card as direct calls.

- Customize the main menu in Display settings. Reorder tabs or move them into More, which carries the Inbox badge when Inbox is hidden. The previous board tab preference is kept.

- Tap a website preview above the composer to open a browser tab and return to the chat. Reopening the chat restores the latest website from preview tool calls.
- Reopen a chat and tap Preview above the composer to view its latest HTML page. Earlier preview tool calls also appear in Files in this chat.

### Changed

- Real-time notifications and the periodic check now work together. Once every profile is paired, the 15-minute check turns itself off and looks once a day instead, and it comes back by itself when the pairing stops working. Switch it on or off in Settings → Notifications and it stays that way. Turning it off without real-time notifications asks first.
- Settings → Notifications shows whether real-time notifications are paired, for how many profiles, and whether Hermes refused some of them.
- Require Hermes 1.0.0 or later.
- Switch boards by tapping the title of the Boards tab. The list of boards moved there from the menu.
- Chat message times now include “Yesterday” or the date for older messages, even when the day divider is off screen.

- Dismiss a preview shortcut above the composer without removing the file or message. Reopening a chat also restores previews from grouped tool calls.
- Device-local website previews now show the full address and let you copy it or confirm before opening a browser tab.
- Tap a notification summary with one item to open its chat, group or report directly. Summaries with multiple items still open Inbox.
- The unread dot on an agent belongs to its own chat. Other unread topics are counted beside Show more or the folded group's arrow.
- Use the Inbox menu to mark all unread conversations and reports as read, including items beyond the first page. Filter by bot or use the Reports tab to narrow the action. Pending requests stay open.
- Open requests, unread conversations, scheduled reports and recent activity from Inbox. Confirm before opening a private message. Return to your previous screen after opening a notification.

### Fixed

- Keep the password field and buttons on screen when a long command asks for the sudo password. The command shows three lines, and “Show all” opens the rest in a box that scrolls. The buttons under approvals and requests for a key also stay in view.
- Show messages sent to the phone with `hermes send -t push`, by a webhook or by an agent. They reached Talaria and were dropped. Each is also listed under Recent in the inbox, and opens in full.
- Close a long chat notice from its top corner without scrolling to the end.
- Fix a startup crash when an optimized build loads the Inbox navigation route.

## [0.5.0] - 2026-12-19

### Added

- Draw Mermaid diagrams offline in HTML previews and files. Fit a diagram to the screen or its width, and view or copy its source.
- See when Agents is reloading topics or reconnecting and whether the retry succeeded.
- See scheduled reports from all visible bots in delivery order. Filter the inbox by bot without switching chats or routines.
- Open the report inbox next to Chats on phones and tablets. Switch bots without changing the active chat.
- Show the inbox profile on scheduled reports and in unread and recent notifications.
- Open the original Hermes task from a Kanban notification in chat.
- Review schedule changes, new board tasks and memory updates in chat. Open a job or task from its card.
- Review each clarification question alongside your answer, with the original tool details a tap away.
- Agent rows show the latest chat activity beside the conversation count, even when collapsed.
- Tap a slash command in a reply to put it in an empty draft. Use `/restart` in a chat to restart the gateway after a confirmation warning.
- Follow reply phases, elapsed time and tool calls in the silent notification. Optional Hermes Mobile progress can also arrive over UnifiedPush.

### Fixed

- Keep your scroll position and expanded topics when returning to Agents from a chat.
- Keep following new messages from another client after opening a short reply at the bottom of a chat.
- Show a badge for recognized slash commands. Send unknown names and paths like `/v1/limits` as ordinary text.
- Keep the opening message and accepted follow-ups visible when returning to a running reply.
- Put the cursor at the end of the draft when withdrawing a queued message.

### Changed

- Open a new reply at its first line. Returning to the same reply restores your reading position in this app session.

## [0.4.0] - 2026-12-17

### Added

- Open Camera directly from the composer, switch between photos and videos, and review or retake each capture before attaching it. Camera access is optional. Videos can include sound with microphone access.
- Tap a draft photo to zoom or swipe through the selection before sending.
- Tap the ongoing reply notification to return to a chat or choose among running replies. It shows the bot and chat title when notification details are allowed, and reports unconfirmed stop requests.
- Steer a running reply directly from a waiting text message or a queued message that Hermes allows to be steered.
- Choose Branch after reply on a saved message while Hermes is working. The new chat opens at that message once the original chat is idle. Cancel the request or leave the chat to stop waiting.
- Preview quotes in collapsible cards above the draft and in sent messages. Removing a quote keeps the reply.
- Edit or withdraw individual queued messages in chat. Withdrawing returns the text to the composer alongside any existing draft. Hermes moves an edited server message to the back of the queue and only offers editing for supported messages.
- Open an interactive HTML file from chat or Files and switch between the page and its source. A wide chat can show the page alongside the conversation. A phone opens it full screen on tap.

### Changed

- Tap outside a photo to close its viewer. Preview available pictures directly from queued messages.
- Show sent photos in a sharper grid that adapts to the number of pictures, with each visible tile opening its own photo.
- Show pins beside chats and agents without a separate Pinned heading in the Agents view.
- Sort Agents by the latest activity across their chats, keeping pinned agents first.
- Keep pinned chats in creation order, newest first, even when older chats receive replies. Other chats still follow recent activity.
- Clarify the Traditional Chinese labels and hints for actions during a reply.
- Keep notifications in the bell and show requests in place. Running chats no longer count tool progress as unread replies.
- See the agent and its profile with a greeting chosen for the local time of day when starting a chat.
- Start a conversation from the chat icon beside each agent. Find new chats, groups and projects in search.
- Show every chat active in the last hour under each agent, or the latest three if none were active. Keep project tags and remember collapsed agents.
- Find projects, chats and actions from search. Create bots from Settings or search.
- After changing the model, thinking level or reply speed in chat, show that the change applies only to that chat.

### Fixed

- Keep scrolling back through earlier messages when a running reply adds a full page of tool activity.
- Keep agents visible below pinned chats when scrolling as the conversation history loads.
- Keep the opening prompt and mid-reply instructions distinct when reconnecting during a tool call.
- Hide Fast and Ultrafast when switching to a model that does not offer them.

## [0.3.0] - 2026-12-15

### Added

- Open Private inbox from the lock icon at the top right of Notifications. The notification list now starts directly below the toolbar.
- Ask a bot to help set up the private inbox or pair manually. Review the setup draft and its versioned CLI skill link in a new chat before sending. After pairing, open the guide to teach another bot.
- Tap the info icon in Private inbox for Mac CLI installation, offline pairing and fingerprint confirmation. Sign in on the Mac at first send.
- Add a profile environment variable from the chat’s + menu or the local `/env NAME` shortcut. Fill the masked field from the private inbox and confirm before overwriting.
- Open a masked form from a Hermes secret request card, or decline the request without leaving chat.
- Tap an optional Android push reminder to unlock the private inbox. No message text or title is pushed.
- Receive encrypted terminal output and files from a paired Mac in the private inbox under Notifications.
- Open reply files from a preview chip. Switch between formatted Markdown or CSV/TSV tables and source in the file viewer.
- Trust an HTTPS domain when opening a chat link to skip future prompts for that host and port. Remove it in Settings → Privacy to ask again.
- Choose a project or folder above the composer when starting a new topic from Agents or Recent chats, just as in chat history.
- Search older history from the agent feed. Test builds show a source fingerprint in the app version.
- The notification list groups counts by kind. Failed read updates can be retried, and Stop explains what happens to queued messages.
- Long-press a recent or nested chat to manage it without opening it. Chat menus also offer read or unread and Copy ID.
- Usage shows the model, thinking level and reply speed together at the top. Tap the summary to change them. The phone title bar also shows reported settings when there is room.
- Agents and Recent chats show the notification bell with the same unread count as the notification list.
- A scheduled notification opens its exact run under the original agent. Its report has a link to the full inbox.
- Projects and history and agent management use the app’s standard back button and themed title bar.
- Scrolling up pauses automatic scrolling. Scroll to the bottom or tap the translucent arrow above the composer to follow new replies again.
- Questions show separate choices with two-line previews. Expand a choice to read it or select it to see the full text.
- While a question or approval is pending, the message box keeps your draft and the stop button is disabled. Use More and confirm to stop deliberately.
- Recent chats and pinned topics show the owning agent’s portrait beside its name.
- Browse chats by agent or recent activity. Open an agent’s Bot Chat from its name, expand other topics, or start one with +. Find agent management in More.
- An expanded inbox report with a job ID links to its bot's schedules and opens the matching job when available.
- Filter loaded chats by activity, unread state or local drafts. Chat search now also opens screens, bot details and settings.
- Scheduled tasks show the previous outcome, its time and the owning profile alongside the next run.
- Bot details group identity, models and capabilities. Settings name the affected bot. Search files and links within a chat.
- Share mixed batches from other apps. Review originals before uploading to the Hermes host, then send the draft when ready.
- Select photos and videos together, or mix media and documents in Files. Selections beyond the chat attachment slots can be uploaded as originals to a host folder with one confirmation.
- Manage website logins for one bot in Providers. Fill a login, code or API key from the private inbox and verify submissions with the device lock when configured.
- The notification bell distinguishes pending credential requests without including the requested secret or site.
- Separate requests from unread notifications on the Chats tab and in the bell. Swipe a reply or report left or hold it to mark it read.
- Add and remove the bots of a group chat from Members in its details, when the server offers it (Hermes 1.0.0). A room keeps two to six bots, and the change shows in the conversation as a line naming who joined and who left.
- Rename files, folders and links in place with Hermes 1.0.0: instantly, keeping their date and permissions, and also over SSH. Older servers rename files through the phone as before. A taken name is never overwritten.
- Turn single tools of an MCP server on and off after testing it, with Hermes 1.0.0. Each switch is saved at once; a server whose tools the administrator manages says so.
- See the config warnings Hermes reports for a bot on its details page, with Hermes 1.0.0: errors first, each with Hermes's hint. Nothing shows when there are none.
- A failed reply now says in your language what to do about it: check the provider's key, credits, a custom endpoint, the host's disk, compress a long chat, or try again after the time a rate limit lifts.
- Host status in Settings shows the Hermes version, the gateway and its messaging platforms, disk and memory, and refreshes every 10 seconds while open. Restart the gateway from there after a confirmation; the screen follows the restart until a new gateway runs, even after you leave it. Replies the gateway is writing are cut off, including on messaging platforms; chats and bots that lost the gateway reconnect at once when it is back.
- Usage statistics in Settings shows the profile's tokens, chats, requests and cost over 7, 30 or 90 days, by day and by model.
- Make a custom endpoint the profile's default model: tap it under Providers, then Use as default model.
- Give a bot a colour on its details page, from Hermes Desktop's twelve. It shows behind the bot's initial wherever the app has no picture for it, and on Talaria web; Automatic goes back to the one made from its name, also for a colour Hermes Desktop chose.
- Hide a bot from the Bots tab, on its details page or with a long press on its row, as Hermes Desktop does; Talaria web leaves hidden bots out too. Hidden bots wait under Hidden at the end of the list, where a long press shows one again. A hidden bot keeps working and stays in its group chats.
- Edit a bot's description on its details page. It shows under the bot's name in the Bots tab until the bot has a chat, and Hermes uses it to choose which bot takes a board task.

### Changed

- Stop ends only the running reply. Messages waiting in the app or a persistent server queue run next, one at a time. The legacy dashboard discards messages queued there, and the app warns you before stopping. A queue Hermes holds anyway, because another client stopped with a hold, still shows "Send now" above the message box.
- Follow replies smoothly at the bottom of chats and bot conversations. Scroll up to pause and return to the bottom to resume.
- Tap the chart in the top bar of a chat or Bot Chat to open Usage, even before the first reply. In a Bot Chat, choose **Talk out loud** from the More menu to open Voice.
- Closing Usage stops the pending refresh. The chat still receives live updates to its counters.
- Chat previews load pictures at a size suited to the screen. Open a picture to zoom in, or save the original as before.
- While a reply streams, Talaria groups arriving text and reuses earlier turns and their date labels. It keeps the same chat history before and after a live reply matches a saved message, even when a reaction changes.
- Closing **Files in this chat** stops reading older pages. Each page is checked for files and links as it arrives.
- The chat list refreshes without downloading it again when nothing changed, with Hermes 1.0.0.
- The Bots tab shows a bot's own profile description, the one every client edits, instead of an older copy Hermes Desktop may have kept with the bot's name.
- The Usage sheet lays every figure out the same way, label on the left and value on the right, with grouped numbers and seconds marked as such, all in your language. Under Tokens in it shows what was read from and written to the cache and the cache hit rate; it also shows the average time per request, the model with its provider, and the rate limits and plan allowance when Hermes reports them. Server field names such as `cache_read_tokens` no longer appear, and the sheet keeps its shape while a reply runs.

### Fixed

- Open the sign-in page for MCP authorization requests in chat. Return to Talaria to check the original request, or skip it. The card displays the sign-in site without the private link parameters.
- After signing out, edit the prefilled address, go back to saved dashboards or add a new one directly. Changing the endpoint keeps the previous dashboard separate.
- Choosing a one-time message for a key leaves it in the private inbox until you use its value. Files and invalid text stay available.
- Bot Chat notifications show their message and links by default. Tap the heading to collapse or reopen the notification.
- Returning to a streaming reply reuses text seen on this phone and recovers recent chunks. A partial reply is labeled until the full text arrives.
- Keep equal conversation and report IDs separate across agents. Wait for content before marking it read and use the same unread flag in both agent views.
- Keep the previous agent list during temporary failures and avoid polling unchanged history at the live status rate.
- Reading earlier lines of a streaming reply keeps them in place. Reconnecting can restore the beginning of a reply from the gateway snapshot or a matching local segment.
- Opening an unread chat reply from the bell, the chat shelf, the agent feed or an Android notification marks it read on its own profile. Pending requests still need an answer.
- Keep a reply off the Chats shelf after its history loads, even when you return immediately or an older unread list arrives late.
- Opening a chat or bot notification marks the matching reply read after history loads. Report notifications wait for the report to load. Requests still need an answer.
- Reopening a chat refreshes visible pictures that the bot replaced under the same file name. Unchanged pictures reuse their previews when Hermes provides a file tag.
- A message you send no longer shows twice, once with its time and once without, after its reply or until you leave the chat. The same words sent twice still show twice.
- A failed reply no longer shows twice after the turn ends, once in the app's words and once as the notice Hermes stores for it.
- A reply that thinks before it uses a tool no longer lists the same thinking twice in its details after the turn ends.
- A message sent while a lost reply waits to be discarded no longer leaves the chat looking busy: the server runs nothing until you discard it.
- After you switch the model with Hermes 1.0.0, Usage shows the new model and provider right away, without the old one's rate limits or fallback label.
- Reset times in Usage read "resets in 30 minutes" instead of "resets In 30 minutes".
- Right after you send a message on Hermes 1.0.0, the chat stays busy until the reply starts, instead of looking finished for a moment.
- Archiving a board no longer promises that the Hermes dashboard can bring it back: Hermes keeps the board's files on the host, but neither Hermes nor Talaria has a way to restore it. The dialog names the board and how many tasks go with it, and says workers stop taking them.
- The Rename, Move and Copy dialogs for files no longer end their title with an ellipsis; the menu items still do.
- A failed reply no longer shows raw fields such as `failure_reason` and `error_surface`; the server's warning text still shows.
- Finish an MCP sign-in for a profile other than the one Hermes runs as, and give it up when you close the sheet. With Hermes 1.0.0 the app lost track of such a sign-in.
- Keep the interface responsive while decoding large chat histories, attached images and other large dashboard responses.
- Show the full web address before opening a link from a one-to-one reply. Tappable Hermes file paths still open in Talaria, and other link schemes appear as text. Reuse the link guard while replies stream.
- Scale very tall PDF pages to fit the viewer's bitmap budget and close the renderer safely when you leave during rendering.
- Preserve room read marks when a background check overlaps with reading a room. Restart tracking when a room’s authority epoch changes.
- Ask before downloading a PDF for preview under the same conditions as “Open with” and show download progress with a Cancel button.
- Read an open chat's stored history once after a streamed reply and pick up messages sent from another client, including after reconnecting to a finished reply.
- Load the remaining pages together for Find in chat, sharing a chat, and branching from history.
- Keep the pages already loaded when Chats refreshes, and follow up on changes that arrive during a page load.
- Reuse a gateway connection for Chats activity and the notification shelf.
- Ask the push distributor for its current endpoint at every start and reuse recent dashboard pairings when the endpoint and keys still match. Skip republishing unchanged launcher shortcuts and the chat widget on background starts.
- Reconnect when Android reports a newly available network, and tap the retry notice in a chat or on the Voice screen to retry now.
- Update running schedules from the dashboard's change events. Where polling is needed, it runs while Schedules is visible.

## [0.2.0] - 2026-12-10

### Changed

- The Thinking menu shows the levels Hermes declares for the selected model. Your current level stays visible if the list leaves it out.
- When Hermes can hold its queue, Stop keeps the messages already waiting on the server. "Send now" above the message box lets them run.
- "Run now" on a scheduled task follows that run until it finishes, even when Hermes answers before the task is done.

- Airy is the appearance Talaria starts with, and the first in the list under Settings → General and on the sign-in screen. If you never chose an appearance, the app changes from Classic to Airy with this update; choose Classic there to go back. An appearance you chose is kept.
- Hermes projects are now chips at the top of the chat list, the default project first and the rest by their latest chat. Tap one to see only its chats. The chips from last time show at once and update when Hermes answers; on first use, shimmering placeholders hold their place so the list does not jump.
- Tapping + starts a new chat at once: in the chosen project's folder, else in the default project's, else in Hermes' default folder. Until you send the first message, tap "Start in" on the empty chat to pick another project or folder. This works the same in the new chat beside the list on a tablet or wide window.
- The chat list shows only the chats of the bot in use, without portraits. With several bots, the bot's portrait at the top right shows which one is in use; tap it to switch. A new chat no longer offers another bot.
- Editing, archiving and setting the default project are in the chat list's menu while a project is chosen, or on a long press of its chip.

### Added

- The Android QA runner can run the live suite on Hermes 0.23.6 and 1.0.0 concurrently with `live --hermes both`.
- If Hermes loses a reply during a restart, the chat offers "Discard" so the waiting messages can go ahead.

- A list of notifications, opened from the bell at the top of the Chats tab. It shows what waits for you now on the dashboard in use: chats where the agent waits for an answer (of every bot shown, where the gateway serves them together), unread scheduled reports of every bot shown, and unread replies in the chats of every bot shown. Under that it lists what this phone was told in the last 30 days. Tap the tick to mark one read, or "Mark all as read". The recent list is kept on the phone only.
- A "Waiting for you" shelf at the top of the chat list, with up to three unread reports and replies of other bots.
- With real-time notifications on, a command to allow or a question to answer is announced on the "Needs your answer" channel; tapping it opens the chat.
- Real-time notifications without Google services, under Settings → Notifications → Real-time notifications. With a UnifiedPush distributor app such as ntfy on the phone, Hermes 0.23.6 or newer, and the Talaria Notify plugin installed on that Hermes (`hermes plugins install 0t2/hermes-talaria-notify --enable`), scheduled reports and replies are announced within seconds, also while the phone is idle. It is off until you turn it on for a dashboard, and Talaria works without it: its own checks then find the same news a few minutes later. Turning it on registers this phone with every profile of the dashboard; several devices can receive from the same profile. The page says what is missing when the plugin is not installed, not running, or of a version the app cannot talk to.
- On a tablet or wide window, a second chat opened beside the first no longer pushes the chat list away where the window is at least 1000 dp wide. A button at the top of the side rail hides and shows the list, and dragging the list's edge far enough folds it away.
- With no chat chosen on a wide window, the pane beside the list is a new chat, ready to be written in.
- On a tablet or wide window, the Bots tab opens a bot's chat or a group chat beside the list; with nothing open, the pane beside it starts a new group chat. Long-press a bot or a group chat and choose "Open beside the open chat" to have two side by side.
- Scheduled reports are announced when a task finishes, also while Talaria is open: within seconds on the dashboard in use; while Talaria is closed, a few minutes after the task was due, as soon as Android lets the app wake; and by the periodic check otherwise. Tapping the notification opens that report in the inbox of its bot and marks it read. Reports have a notification channel of their own, "Scheduled reports", to silence or let through apart from replies. A report you already read on another device is not announced.
- A report inbox on the Scheduled tasks screen (the bell at the top), with the number of unread reports there and on the Scheduled tasks row in Settings. It counts every bot shown, and leads to the inbox of each bot that has unread reports.
- A notification channel of its own, "Needs your answer", for when the agent waits for you to allow a command or answer a question. In Android's Do Not Disturb settings you can let only these through, and they pop up on screen.
- New project, from the chat list's menu or the + after the chips: a name, a folder on the Hermes host, and whether it is the default project. The same sheet edits a project or deletes it.
- Default project, Hermes' own active project for the profile. Set it from the project menu, the project sheet, or Settings › Profile; every device sees the same one.

### Fixed

- A chat started in a browser, on another phone or in another Hermes app shows in the chat list as soon as its first message is sent. It used to appear only once Hermes had finished the first reply.
- Large text attachments no longer cause the chat list to close on low-memory devices. The list uses Hermes' summary when a preview is too large.
- Test on an MCP server always makes a fresh connection to check what the server offers.
- The model picker recognizes the current custom model when Hermes lists its provider without the stored prefix.

- The Usage sheet shows the counters where the gateway runs the chats.
- The MCP catalog sheet says when Hermes has no catalog available.

- Messages sent to an open chat from another client now appear without leaving and reopening the chat. Chats with long text attachments load their stored messages instead of losing the page to the normal response size limit.
- A chat notification could disappear when switching between a reply and an approval request. Each now reliably replaces the other on its own notification channel.
- Tapping a bundle of Talaria notifications no longer takes all of them away. Notifications are now grouped under a summary of the app's own: tapping it opens the list of notifications and leaves the others, and each one still opens its own chat or report.
- A scheduled task that answers `[SILENT]` because it has nothing to report is no longer announced by the background check, which used to show a notification saying `[SILENT]`.
- On a wide window, the gap between the list and the chat no longer shows as a black bar when Talaria is light and the phone is dark.
- Chat list previews no longer show Markdown marks such as `#`, `**` or table pipes.
- In tables of up to three columns, a column is kept wide enough for its longest word, so a time like 9:30–11:00 no longer breaks in the middle.
- A reply that finished just as the connection came back, or just as the chat was opened, no longer stays cut short until the chat is opened again.
- A message sent as the connection dropped is no longer put back into the field when Hermes had in fact taken it, where sending it again made two of it. It stays in the chat until Talaria is connected again and has checked, and where the chat cannot be read back just then it tries again rather than decide; only a message Hermes never received comes back to be sent again. If Talaria is closed before it has checked, it checks the next time the chat is opened, so the message is not lost either way.
- Discarding an unconfirmed message in a group chat you were removed from no longer closes the app.
- If Android's Keystore does not answer when Talaria starts, signing in again no longer replaces the dashboards that were saved, and real-time notifications are no longer turned off for them.
- The "Waiting for Hermes to finish replying" notification no longer stays behind after you reply from a notification to a dashboard that has been signed out.
- On Android 12 and later, answering a question of the agent's from a notification asks for the phone to be unlocked first, as replying and allowing a command already did. Refusing a command still works on a locked phone. On Android 9 to 11, where a notification's button cannot ask for that, the answers to a question are no longer buttons on its notification: tap it to answer in the chat.
- Tapping an answer on a question that had just been settled no longer closes the app, and neither does an event from Hermes that Talaria does not expect: the chat reconnects instead.
- When you leave a new chat before it has a title, the notification that its reply is done now carries the title Hermes gave it meanwhile, not the app's name.
- A reply you read in the app while a background check was running is no longer announced afterwards.
- Talaria no longer closes when Android refuses to let it keep waiting for a reply in the background, as Android 15 does once the app has done so for six hours in a day.
- A proxy in front of Hermes that turns a request away with an empty "401" just as the session was renewed no longer signs you out.
- Talaria no longer stops responding while Android's Keystore is slow to save the dashboards.


### Removed

- Chat categories, which were kept only on this phone. Use Hermes projects instead; they follow you to every device.
- "Always use this folder for new chats", which was kept only on this phone. Use the default project instead.

## [0.1.0] - 2026-12-04

The first public release.

### Added

- Sign-in with a password, through the dashboard's OIDC provider in the browser, or by a `talaria://connect` link or QR code.
- Several saved dashboards, each with its own session, and extra headers per dashboard for a proxy in front of Hermes.
- Chats with streaming replies, thinking, tool calls, approvals, questions from the agent, and requests for a sudo password or a secret.
- Messages sent while a reply runs: queued, steered or redirected.
- Pictures and files in both directions, slash commands, reactions, branching, usage and context compression.
- A file too large for a chat message can go to the Hermes host instead, after you agree, with its path in the message.
- Markdown with syntax colours, KaTeX formulas, Mermaid diagrams and HTML pages the agent makes, each shut off from the network.
- Bots, group chats of two to six bots, and the Voice screen for talking with a bot hands-free.
- Files on the Hermes host, scheduled tasks, Kanban boards, and skills, tools, MCP servers, plugins and providers for each profile.
- Reply notifications you can answer, background checks for new activity, share to Talaria, launcher shortcuts, a widget and a Quick Settings tile.
- App lock, layouts for large screens and foldables, keyboard shortcuts, and an offline copy of recent chats.
- English, Traditional Chinese, Simplified Chinese, Japanese, Korean, Spanish, Portuguese, French, German and Italian.

[Unreleased]: https://github.com/0t2/hermes-talaria-android/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/0t2/hermes-talaria-android/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/0t2/hermes-talaria-android/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/0t2/hermes-talaria-android/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/0t2/hermes-talaria-android/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/0t2/hermes-talaria-android/releases/tag/v0.1.0
