# Kanban board

The Boards tab shows the Kanban plugin's board as columns side by side. Each task has its own page, and new tasks are made on a full page, not in a dialog.

## Where the code is

| Part | Files |
| --- | --- |
| Board, columns, cards, dragging | `ui/more/BoardScreen.kt`, `ui/more/LaneBoard.kt` |
| A task's page and the new-task page | `ui/more/TaskScreen.kt`, `ui/more/NewTaskScreen.kt` |
| Shared pieces (status labels, assignee picker, move notes) | `ui/more/KanbanParts.kt` |
| State and actions | `ui/more/BoardViewModels.kt` |
| Routes and response models | `ops/OpsApi.kt` (the Kanban section), `ops/KanbanModels.kt`, `ops/BoardEvents.kt` |
| Navigation | `BoardRoute`, `BoardTaskRoute` and `NewBoardTaskRoute` in `ui/Routes.kt`, wired in `ui/navigation/OperationsDestinations.kt` |

## Behaviour

- **Columns.** On a phone a column fills the width less a sliver of the next one. A fling moves exactly one column. Wide windows show several columns. On a book-style device with a vertical fold, each half shows one column. The chips above jump to a column. Pull down in a column to refresh. The board also refreshes from the plugin's event stream while it is on screen.
- **Dragging.** A long press lifts a card. Columns the card may be dropped on are tinted, the one under the finger is outlined, and the others fade. Holding the card at an edge brings in the next column, one column at a time. The allowed moves come from `GET /workflow`: a column is a drop target when `manual[from]` lists it and its `drag_target` is true. The card moves at once and the board is read again. A refused move puts it back and shows the server's reason. Moving to Done asks what was done; moving to Blocked asks what it is waiting on. Each card also offers the moves as accessibility actions.
- **Assignees.** The picker lists `GET /assignees` and, for each name, the model or description from `GET /profiles`. Reassigning a running task uses `/reassign` with `reclaim_first`, so its worker is stopped first.
- **Board menu.** Switch boards, select tasks to move, assign or archive several at once (`/tasks/bulk`; refusals are listed), filter by assignee, show archived tasks, start ready tasks now (`/dispatch`), and create, rename or archive a board.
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
