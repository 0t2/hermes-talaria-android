# Kanban board

The Boards tab opens on the Recent page, and shows a board of the Kanban plugin as columns side by side. Each task has its own page, and new tasks are made on a full page, not in a dialog.

## Where the code is

| Part | Files |
| --- | --- |
| Recent page | `ui/more/RecentScreen.kt`, `ui/more/RecentViewModel.kt`, over `ops/Recent.kt` (what makes a row, its state and its steps, and which cards are read) |
| Board, columns, cards, dragging | `ui/more/BoardScreen.kt`, `ui/more/LaneBoard.kt` |
| A task's page and the new-task page | `ui/more/TaskScreen.kt`, `ui/more/NewTaskScreen.kt` |
| Shared pieces (status labels, assignee picker, move notes) | `ui/more/KanbanParts.kt` |
| State and actions | `ui/more/BoardViewModels.kt` |
| Routes and response models | `ops/OpsApi.kt` (the Kanban section), `ops/KanbanModels.kt`, `ops/BoardEvents.kt` |
| Navigation | `BoardRoute`, `BoardTaskRoute` and `NewBoardTaskRoute` in `ui/Routes.kt`, wired in `ui/navigation/OperationsDestinations.kt` |

## Recent

The page shows what is stuck, under way or done lately: one row per matter, by day, newest first. `ops/Recent.kt` is a port of the web client's `recent.ts`, and `RecentTest` of its tests. Change both clients together.

- **Switching.** The tab's title opens the list of what it can show: Recent, then the boards. The pick is kept per dashboard (`Preferences.shownBoard`). Until a board is picked the tab opens on Recent.
- **Rows.** Every card is a row; links between cards are ignored. Blocked cards are stuck, as are cards in triage after a block loop or a worker that gave up. Running, ready, review and scheduled cards are under way. Finished ones stay for seven days, folded into one line per day under All. Cards in To do make no row.
- **Reading.** Every 30 seconds while the page is on screen: the boards, each board, and `GET /tasks/{id}` for open cards that changed since the last look, four at a time. A finished card's course is read when its row is opened. What could not be read keeps what the last look showed, and a line says that something is missing.
- **Multica issues.** The optional Focus plugin writes them as data cards on a board of its own, `talaria-focus`. The app reads that board like any other and leaves it out of every list of boards. A link to one of its cards still opens. An issue joins the row of the card that ordered it.
- **Issue numbers.** A badge shows them. Besides Focus's issues they come from a card's title and from notes with `MULTICA_ISSUE=`; a number in a title counts only when its letters are known from one of the other two, so SHA-256 is not taken for an issue. The badge opens the issue in the browser when its address is known, or can be told from another issue of the same workspace. In a row it is touched from under the title down to the row's edge, 48 dp wide.
- **One matter.** On a phone it takes the list's place, and Back returns. From 720 dp of width it lies beside the list, and on a book-style device each has its half. The button to the original chat uses the chat Focus names, or looks for the session stored with the card in the profile that made it, the one in use and the default one.

## Boards

- **Columns.** On a phone a column fills the width less a sliver of the next one. A fling moves exactly one column. Wide windows show several columns. On a book-style device with a vertical fold, each half shows one column. The chips above jump to a column. Pull down in a column to refresh. The board also refreshes from the plugin's event stream while it is on screen.
- **Dragging.** A long press lifts a card. Columns the card may be dropped on are tinted, the one under the finger is outlined, and the others fade. Holding the card at an edge brings in the next column, one column at a time. The allowed moves come from `GET /workflow`: a column is a drop target when `manual[from]` lists it and its `drag_target` is true. The card moves at once and the board is read again. A refused move puts it back and shows the server's reason. Moving to Done asks what was done; moving to Blocked asks what it is waiting on. Each card also offers the moves as accessibility actions.
- **Assignees.** The picker lists `GET /assignees` and, for each name, the model or description from `GET /profiles`. Reassigning a running task uses `/reassign` with `reclaim_first`, so its worker is stopped first.
- **Board menu.** Select tasks to move, assign or archive several at once (`/tasks/bulk`; refusals are listed), filter by assignee, show archived tasks, start ready tasks now (`/dispatch`), and create, rename or archive a board.
- **Archiving a board.** Hermes moves the board's files to `boards/_archived/` on the host, where they stay, but neither version has a route that brings the board back, so the dialog says both before it is confirmed. It names the board and how many tasks go with it, counted from the board's own columns (which its event stream keeps current), the archived column left out.
- **Task page.** Status, assignee and priority are chips that change them. It also shows the server's diagnostics; a running worker, with Stop (`/reclaim`); the description, result or latest update; the tasks it waits for and its subtasks, with links added and removed through `/links`; files, which can be attached, opened and removed; per-task notification channels (`/home-channels`); the model and thinking level its worker uses; attempts; the worker log; activity; and comments. The menu has the AI helpers (`/specify`, `/decompose`), Archive and Delete. The pencil edits the title and description.
- **New task.** Title and description, who works on it, where it starts, priority, the tasks it waits for, and under More options the model, thinking level, skills, workspace, time limit, goal mode, project and tenant. A dispatcher warning in the reply is shown before the page closes.

Board, task detail and worker-log responses are decoded off the UI thread.

## What the server does with a new task

Observed on Hermes 0.23.5 with its dispatcher running:

- A task with no unfinished parents is created `ready`. With an assignee, a worker starts on the next dispatcher tick.
- `todo` is not a parking column. The dispatcher promotes a todo task whose parents are all done, so one with no parents becomes ready within a tick. The app therefore leaves To do and Ready to the server and says, in the accent colour, when saving will start a worker.
- `triage` is not parking either while `kanban.auto_decompose` is on. The specifier rewrites the task, promotes it and, with an assignee, it starts.
- The server blocks or completes only a `ready` (or running) task; from triage or todo it answers 409. A task for Blocked or Done is created ready without an assignee, moved, then assigned, so that no worker picks it up in between.
- A manual block stays put. Leaving a task unassigned also keeps it waiting, unless `kanban.default_assignee` is set.
