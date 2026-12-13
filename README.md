<a id="english"></a>

<p align="center">
  <img src="apps/web/public/favicon.svg" width="72" height="72" alt="TaskFlow logo: three rounded Gantt bars stepping down to the right">
</p>

# TaskFlow

**English** | [한국어](#korean)

[![CI](https://github.com/xgeekover/TaskFlow/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/xgeekover/TaskFlow/actions/workflows/ci.yml)

*Tasks and schedules in one flow.*

TaskFlow is a self-hosted web app that keeps personal to-dos and team projects in one place. A task is a single
model that you can see as a tree list with WBS codes, a kanban board or a Gantt timeline. Your personal to-dos are
simply tasks in your personal workspace. Every workspace also has a wiki. The interface is available in English and
Korean, with a dark (default) or light theme.

- **Releases:** [v1.0.0](https://github.com/xgeekover/TaskFlow/releases) was published on 2026-11-22. Since then
  `main` has added the dark theme, the logo, the workspace wiki and multi-level tasks (WBS).
- **License:** [MIT](LICENSE).
- **Production status:** TaskFlow ships container images and a Docker Compose full stack that have been tested on a
  development machine. A Linux production host, an HTTPS front end, a real SMTP server and a production CA have not
  been verified yet (see [Installation](#installation)).

## Contents

- [Highlights](#highlights)
- [Screens and features](#screens-and-features)
- [Tech stack](#tech-stack)
- [System requirements](#system-requirements)
- [Installation](#installation)
- [User manual](#user-manual)
- [Keyboard shortcuts](#keyboard-shortcuts)
- [Development](#development)
- [Documentation](#documentation)
- [License](#license)

## Highlights

- **Personal and team workspaces.** Your personal workspace is just for you. Team workspaces have members with the
  roles Owner, Admin or Member, and you can group members into teams.
- **Projects with their own roles.** Each project has Managers, Members and Viewers, its own workflow statuses and
  up to 50 custom fields of 8 types.
- **One task, many views.** The same tasks appear in the task list (tree or flat), the kanban board, the Gantt
  timeline, milestones, *My tasks* and the dashboards.
- **Work breakdown up to 5 levels.** WBS codes (`1`, `1.2`, `1.2.3`) are numbered for you. A summary task takes its
  dates from its subtasks and shows the progress of its leaf tasks.
- **Gantt timeline.** Drag a bar to move it or drag its ends to change its length. The chart shows finish-to-start
  dependencies with conflict warnings, milestones and read-only summary bars.
- **Collaboration.** Comments with one level of replies, file attachments with image preview, a full activity
  history and in-app notifications.
- **Workspace wiki.** A page tree and a rich-text editor with Markdown shortcuts and a Markdown source view. You can
  paste tables from spreadsheets, upload files, and restore pages from the trash.
- **Built for keyboard and screen readers.** The task tree, the Gantt chart and the wiki tree can be used from the
  keyboard. The E2E suite runs axe accessibility checks in both languages and both themes.
- **Nothing is overwritten silently.** When someone else saved a change first, you see a conflict dialog and keep
  your input. Projects and tasks are archived rather than deleted.

## Screens and features

The GIFs below were recorded from the running app with fictional demo data, in the English UI at 1280×800. To learn
how to record them again, see [Regenerating the README GIFs](#regenerating-the-readme-gifs).

### Sign in

![Sign-in screen with the TaskFlow logo. The language is switched to Korean and back, the theme to Light and back to Dark, then a user signs in and lands on the dashboard.](docs/images/readme/01-sign-in.gif)

- The sign-in page (`/login`) shows the logo, the e-mail and password fields, *Forgot your password?* and
  *Create account*.
- The language select (English / 한국어) and the **Theme** menu sit in the top right corner, so you can use them
  before you sign in.
- After you sign in you return to the page you asked for, or you go to the dashboard.

### Dashboard and My tasks

![The dashboard with My assigned tasks, Overdue tasks, Due soon and Project progress, followed by the My tasks page with "Include done and cancelled" switched on.](docs/images/readme/02-dashboard.gif)

- The **Dashboard** (`/`) covers every project you can access, personal and team. It shows *My assigned tasks*
  (with counts of overdue tasks and tasks due soon), *Overdue tasks* (with a *Mine only* switch), *Due soon* and
  *Project progress*.
- "Due soon" means due within 3 days. Overdue and due soon are based on today's date in your account's time zone.
  Progress is done ÷ (all − cancelled).
- The dashboard refreshes every 2 minutes while its tab is visible.
- **My tasks** (`/my-tasks`) lists every task assigned to you. You can sort it by due date. *Include done and
  cancelled* also shows closed tasks.

### Personal to-dos

![The My to-dos box: a to-do is typed and added with Enter, then an existing to-do is opened and its status is set to Done and saved.](docs/images/readme/03-personal-todo.gif)

- The **My to-dos** box appears on the dashboard, on *My tasks* and on the projects page of your personal workspace.
  Type a title and press Enter.
- The to-do goes into your default project *My Tasks* and is assigned to you. It is an ordinary task, so you can
  open it to add dates, a priority or a description and to mark it Done.

### Team workspace, members and roles

![The Workspaces page, the Northwind Studio team workspace, its member list, adding a registered user by e-mail, and changing that member's role to Admin.](docs/images/readme/04-team-workspace.gif)

- **Workspaces** (`/workspaces`) lists your personal workspace and your team workspaces. *Create team workspace*
  makes you its Owner.
- To add a member, enter the e-mail address of someone who **already has an account** and choose a role. No
  invitation e-mail is sent.
- Owners and Admins can add and remove members and change roles. Only an Owner can make someone an Owner or change
  an Owner's role.
- **Teams** group members of a workspace. A team grants no access by itself, but it lets you add several people to a
  project at once (*Add from team*).

### Projects and project dashboard

![The workspace switcher changes to the team workspace, the project list shows two projects, and the Website Relaunch overview shows its summary, Tasks by status and Tasks by assignee.](docs/images/readme/05-projects.gif)

- The **Current workspace** switcher in the navigation decides which projects and which wiki you see.
- **Projects** lists the projects of that workspace (*Active projects* / *Archived projects*). *New project* makes you
  the project's owner and a manager.
- A project's **Overview** shows its status (Planned, Active, On hold, Completed or Cancelled), its dates, its
  progress and counts, *Tasks by status* and *Tasks by assignee*.
- The tabs *Members*, *Workflow* and *Settings* sit next to the overview. The views *Task list*, *Kanban board*,
  *Timeline*, *Milestones* and *Custom fields* open from the project.

### Task list and WBS

![The task list tree grid with a WBS code column: a summary task is collapsed, a task is indented with Alt+Shift+Right, outdented with the row menu, and dragged above another task while the WBS codes renumber.](docs/images/readme/06-list-wbs.gif)

- The **Task list** (`/projects/<id>/list`) has a *Tree* layout with a *WBS code* column, and a *Flat list* layout.
  Archived tasks are always shown as a flat list.
- Expand and collapse summary tasks. Indent, outdent and reorder tasks from the row menu (*Add subtask*, *Indent*,
  *Outdent*, *Move up*, *Move down*), with **Alt+Shift+arrow keys**, or by dragging a row before, into or after
  another row.
- Filters: status, assignee (or unassigned), priority, a due date range, a title search, *Top-level task* and
  *Leaf tasks only*. You can sort by up to 3 keys and add custom fields as extra columns. Filters, sort and page are
  kept in the address.

### Kanban board

![The kanban board filtered to one top-level task. Cards show WBS codes and Summary badges with progress, and a card is dragged from To Do to In Progress.](docs/images/readme/07-board.gif)

- The **Kanban board** has one column per workflow status, in the workflow's order, with the real task count of each
  column.
- Cards show the title, WBS code, assignee, priority and due date. Summary tasks carry a *Summary* badge and their
  progress.
- Drag a card to another column, or use the card's *Change status* menu. When transition rules are on, statuses that
  are not allowed are marked *Not allowed*.
- Use the *Top-level task* filter to show one branch of the WBS. Viewers cannot change statuses.

### Gantt timeline

![The timeline in Days and Weeks with the today line, milestones, dependency arrows and summary brackets. A branch is collapsed, a bar is moved and another resized, and a summary task's read-only details are opened.](docs/images/readme/08-gantt.gif)

- The **Timeline** (`/projects/<id>/timeline`) offers a *Days* or *Weeks* scale and *Go to today*. A task with only
  one date is drawn as one day.
- Drag a bar to move the task, or drag one of its ends to change its length. The new dates are saved immediately.
- Arrows show finish-to-start dependencies. A schedule that conflicts with a dependency is still saved and marked
  *Schedule conflict*. Milestones appear as markers on their target date.
- Summary bars span their subtasks and cannot be dragged. Opening one (Enter or double-click) shows its period and
  progress. Collapse a summary to hide its subtasks.
- Tasks without dates are listed under *No dates*, each with a *Set dates* button.

### Task details

![The task detail page: custom field values are changed and saved, an image attachment is previewed, comments and replies are read, a new comment is posted, and the Activity tab lists the changes.](docs/images/readme/09-task-detail.gif)

- Each task has a title, a description, a status, one **assignee** (a project Manager or Member), up to 50
  **participants**, a priority (None, Low, Medium, High or Urgent), start and due dates and a parent task.
- The task page also lists its **subtasks**, its **dependencies** (predecessors and successors), its **milestone**,
  its **custom fields** (*Save field values*) and its **attachments** (with preview for images and download for all
  files).
- *Comments* and *Activity* are tabs. Comments are plain text with one level of replies. The activity history
  records every change, such as "Changed custom field 'Story points': 5 → 8".

### Workflow and custom field settings

![The project Workflow tab: a status "In review" with Korean and English names is added and moved up twice, then a Date custom field is added on the Custom field settings page.](docs/images/readme/10-settings.gif)

- **Workflow** tab: statuses are listed in board column order. *Add status* asks for a Korean name and an English
  name, a type (Not started, In progress, Done or Cancelled) and an optional colour. Use *Up* / *Down* to reorder,
  and *Make default* and *Archive* to manage statuses.
- **Transition rules**: a matrix of allowed status changes. *Enforce transition rules* turns them on.
- **Custom fields** (`/projects/<id>/settings/fields`): *Add field* takes a name, a key and one of 8 types: Text,
  Number, Date, Date and time, Yes/No, Single choice, Multiple choice and Person.
- Only project managers can change the workflow and the custom fields.

### Notifications

![The notification bell shows a badge. The notification list opens, one notification is marked as read, and another is opened, which leads to its task and lowers the badge count.](docs/images/readme/11-notifications.gif)

- The bell in the header shows how many notifications are unread. **Notifications** (`/notifications`) lists them,
  newest first.
- You are notified when a task is assigned to you, when someone comments on your task, when someone replies to your
  comment, and when your task is due soon or overdue.
- Opening a notification takes you to its task and marks it as read. You can also use *Mark as read*, *Mark all as
  read* and *Show unread notifications only*.

### Wiki editor

![The wiki page tree, a new page "Sprint retro", Markdown-style typing for a heading, a list and bold text, a spreadsheet paste that becomes a table with a header row, the Markdown source view and saving.](docs/images/readme/12-wiki-editor.gif)

- Each workspace has one **Wiki**, and the navigation opens the wiki of the current workspace. The page tree has
  *New page* and small buttons for the title filter, *Expand all* and *Collapse all*. Click a page's arrow to fold or
  unfold it without opening the page, and use a row's **+** to add a subpage. Dotted lines join subpages to their
  parent.
- The tree panel, the title filter and a page's **Files** list fold away, and the browser remembers each choice. The
  folded tree panel becomes a thin rail. On wide screens the panel stays in view while the page scrolls, and a long
  tree scrolls inside it.
- *Edit* opens the rich-text editor with a formatting toolbar. Markdown-style typing works too: `## ` starts a
  heading, `- ` starts a list and `**bold**` makes bold text.
- Paste cells from a spreadsheet and they become a table. *Markdown source* switches to the page's Markdown and back.
- Saving is always explicit: use *Save* or Ctrl+S (⌘S on a Mac). There is no autosave, and unsaved changes are
  kept when you try to leave.

### Wiki files and trash

![An image and a PDF are uploaded into a wiki page and show up inline and in the Files list. A page with a subpage is moved to the trash and restored from the Wiki trash.](docs/images/readme/13-wiki-files-trash.gif)

- *Upload files* in the toolbar, drag and drop, or paste. Images appear inline and other files appear as download
  links. The page's **Files** list shows every file with its size, type, uploader and date.
- **Move to trash** moves a page together with all of its subpages. The **Wiki trash** lists trashed groups. Use
  *Restore* to bring a group back or *Delete permanently* to remove it.

### Theme and language

![On a signed-in screen the theme changes from Dark to Light, the language from English to Korean, the theme back to Dark and the language back to English.](docs/images/readme/14-theme-language.gif)

- The **Theme** menu offers Dark, Light or System. The choice is stored in this browser only.
- The **language** select switches between English and 한국어 right away and saves the choice to your account. On
  screens narrower than 576 px the header has no language select; use *Settings* instead.

## Tech stack

| Layer | Technology |
|---|---|
| Architecture | Modular monolith with clean architecture layers, with the rules enforced by ArchUnit tests. Contract-first REST API under `/api/v1` ([OpenAPI 3.1](contracts/openapi.yaml)) |
| Backend | Java 21, Spring Boot 4.1.2, Spring JDBC (`JdbcClient`), Spring Session JDBC, Flyway 12.4.0, Gradle wrapper 9.7.1 |
| Database | MariaDB 12.3 (utf8mb4, `utf8mb4_uca1400_ai_ci`, UTC) |
| Frontend | React 19.3.1, TypeScript 6.0.3, Vite 8.3.5, React Router 8.5.3, TanStack Query 5.104.5, Mantine 9.7.3, i18next 26.5.10 |
| Wiki editor | TipTap 3.35.1 with `@tiptap/markdown` 3.35.1 and `marked` 17.0.6 |
| Gantt and board | Built in house, with no chart or drag-and-drop library |
| Tests | JUnit 6, Testcontainers 2, ArchUnit, Vitest 5.0.5, Testing Library, Playwright 1.64.1 with axe |
| Delivery | Container images for the API (JRE 21) and the web app (nginx 1.30), and a Docker Compose `fullstack` profile |

The exact pinned versions and the reasons for them are in [decision-log D-002](docs/development/decision-log.md).

## System requirements

| Tool | Version | Needed for |
|---|---|---|
| Docker Engine with Compose v2 | Engine 25 or newer (health check `start_interval`) | Running the full stack and the development database and mail server. This is all you need to run TaskFlow |
| JDK | 17 or newer to run Gradle (Gradle's toolchain downloads Java 21 itself; do not change `JAVA_HOME`) | Backend development and tests |
| Node.js / npm | `^22.22.0 \|\| ^24.0.0 \|\| >=26.0.0` (22.22 and newer 22.x, 24.x, 26 and newer; 23 and 25 are not supported), with the npm that ships with Node | Frontend development and tests. CI uses Node 24 |
| Git | any recent version | Getting the source |

- Use the Gradle wrapper `./gradlew` only, never a globally installed Gradle. The project uses npm only (no Yarn or
  pnpm).
- Browsers: only Chromium-based browsers (Chrome, Edge) have been tested. Firefox and Safari have not been tested.
- Verified on macOS (Apple Silicon) with Docker Desktop. Linux hosts have not been verified yet.

## Installation

Two ways to run TaskFlow:

- **(a) The full stack in Docker Compose** builds the production images and runs them with their own database. Use
  it to try TaskFlow, and as the reference for a production setup.
- **(b) The development setup** runs the API and the web app from source against a MariaDB and a Mailpit in Docker.

### Full stack with Docker Compose

The `fullstack` profile of [`docker-compose.yml`](docker-compose.yml) builds two images and starts them with a
dedicated database. `web` is nginx with the built web app, and it forwards `/api/` to the API. `api` runs the Spring
Boot application with the `prod` profile and is not published to the host. `fullstack-db` is a MariaDB with its own
volumes, connected over TLS (`verify-full`).

```bash
git clone https://github.com/xgeekover/TaskFlow.git
cd TaskFlow
docker compose --profile fullstack up -d --wait --build   # build → TLS setup → database → api → web
docker compose --profile fullstack ps                     # api, fullstack-db and web are (healthy)
```

1. Open <http://localhost:8088>. The port is bound to `127.0.0.1` only.
2. Choose **Create account**. There is no built-in admin account: everyone signs up themselves, and you are signed
   in right away (there is no sign-up confirmation e-mail).
3. Create a team workspace (*Workspaces → Create team workspace*) and you become its Owner. Ask your colleagues to
   create accounts, then add them by e-mail under *Members*.
4. Mail: in this profile the API sends mail to the Mailpit container of the same compose file. You can read
   password-reset e-mails at <http://localhost:8025>. TaskFlow only sends mail for password resets.
5. On a fresh volume the database is created automatically and Flyway applies all migrations when the API starts.
   No separate install step is needed.

To stop the full stack and keep its data:

```bash
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls
```

> [!WARNING]
> Do not use `docker compose down` to stop the full stack. It also removes the development `mariadb` and `mailpit`
> containers. If you run compose from a **git worktree**, name the services
> (`docker compose --profile fullstack up -d --wait --build fullstack-db api web`). Otherwise the development MariaDB
> container is recreated (see [installation.md §3](docs/operations/installation.md)).

**Honest status.** This profile is a *local verification setup*. Its database credentials are fixed, public values in
`docker-compose.yml`. The repository has no production deployment definition yet. Production also needs the
following, and **none of it has been verified yet**:

- an HTTPS front end (in the `prod` profile cookies are always `Secure`; the local stack works only because browsers
  treat `localhost` as secure);
- a real SMTP server with SPF and DKIM;
- a production CA for the database TLS;
- a Linux host.

The full procedures, checks and known limits are in [installation.md](docs/operations/installation.md) and
[operations.md](docs/operations/operations.md).

**Variables required in production.** In the `prod` profile these 13 variables have no defaults. The API refuses to
start, and names the missing ones, if any of them is unset or empty:

| Variable | Production value |
|---|---|
| `TASKFLOW_DB_HOST`, `TASKFLOW_DB_PORT`, `TASKFLOW_DB_NAME` | Database host (must match the name in its certificate), port and database name |
| `TASKFLOW_DB_USERNAME`, `TASKFLOW_DB_PASSWORD` | An application account with a long random password, injected from a secret store |
| `TASKFLOW_DB_SSL_MODE`, `TASKFLOW_DB_SSL_CA` | `verify-full` (only `verify-full` and `verify-ca` are accepted) and the path of the CA certificate (PEM) mounted read-only into the API container |
| `TASKFLOW_MAIL_HOST`, `TASKFLOW_MAIL_PORT`, `TASKFLOW_MAIL_FROM` | Your SMTP server, its port (for example 587) and a sender address on a domain with SPF and DKIM |
| `TASKFLOW_APP_BASE_URL` | The `https://…` address users open (used for the link in password-reset e-mails) |
| `TASKFLOW_STORAGE_DIR` | A persistent, backed-up volume for attachments |
| `TASKFLOW_TRUSTED_PROXIES` | The address of the nginx in front of the API as a CIDR, ideally `/32` (see [operations.md §6](docs/operations/operations.md)) |

### Development setup

From the repository root:

```bash
docker compose up -d --wait            # MariaDB 12.3 (127.0.0.1:3306) and Mailpit (SMTP 1025, web UI 8025)

cd apps/api
./gradlew bootRun                      # API on http://localhost:8090, using the compose database `taskflow`
# or, without the compose database:
./gradlew bootTestRun                  # API on :8090 with a throwaway Testcontainers MariaDB (needs Docker only)

cd apps/web                            # in a second terminal
npm ci
npm run dev                            # http://localhost:5173, /api is proxied to :8090
```

- Open <http://localhost:5173> and create an account. You can read the e-mails the app sends (password resets) in
  Mailpit at <http://localhost:8025>.
- `bootTestRun` removes its database container when the JVM exits, so its data is gone after a restart.
- `npm run dev`, `build`, `lint`, `typecheck` and `test` first run `gen:api`, which generates the TypeScript API types
  from `contracts/openapi.yaml` into `apps/web/src/api/generated/` (not committed).
- Health check of a running API: <http://localhost:8090/actuator/health> (includes the database).
- `docker compose down` stops and removes the MariaDB and Mailpit containers. The database volume stays.

### Configuration

The template [`deploy/env/taskflow.env.example`](deploy/env/taskflow.env.example) documents every variable. The
values in it are public values for local development only. Without a `.env` file, compose and the API use the same
development defaults.

```bash
cp deploy/env/taskflow.env.example .env   # then change only what you need; never commit .env
```

- Docker Compose reads `.env` from the repository root to fill the `${VAR}` placeholders in `docker-compose.yml`.
- The API does **not** read `.env`. Pass variables to `./gradlew bootRun` as environment variables in your shell.
- The database name, user and passwords are applied only when the database volume is initialised for the first time.
  Changing them later does not change an existing database.

| Variable | Development default | Meaning |
|---|---|---|
| `SERVER_PORT` | `8090` | API port |
| `TASKFLOW_DB_HOST` / `TASKFLOW_DB_PORT` / `TASKFLOW_DB_NAME` | `localhost` / `3306` / `taskflow` | Database. `TASKFLOW_DB_PORT` is also the host port that compose opens |
| `TASKFLOW_DB_USERNAME` / `TASKFLOW_DB_PASSWORD` | `taskflow` / a local development value | Application database account |
| `TASKFLOW_APP_BASE_URL` | `http://localhost:5173` | Address used in password-reset links |
| `TASKFLOW_MAIL_HOST` / `TASKFLOW_MAIL_PORT` / `TASKFLOW_MAIL_FROM` | `localhost` / `1025` / `no-reply@taskflow.local` | SMTP server (Mailpit in development) |
| `TASKFLOW_SESSION_TIMEOUT` | `60m` | Idle time before you are signed out |
| `TASKFLOW_COOKIE_SECURE` | `false` | `Secure` cookies (the `prod` profile always uses `Secure`) |
| `TASKFLOW_STORAGE_DIR` | `./data/attachments` | Attachment storage, outside the web root |
| `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` | `20MB` | Largest file per upload |
| `TASKFLOW_ATTACHMENT_WORKSPACE_QUOTA` | `2GB` (2 GiB) | Storage for task attachments and wiki files per workspace |

Rate limits, the due-date reminder job, orphaned-file cleanup and the session table are described in
[operations.md](docs/operations/operations.md).

**Ports**

| Service | Port | Notes |
|---|---|---|
| API (Spring Boot) | 8090 | `SERVER_PORT` |
| Web dev server (Vite) | 5173 | Proxies `/api` to 8090 |
| MariaDB (compose) | 3306 | Bound to `127.0.0.1`; change it with `TASKFLOW_DB_PORT` |
| Mailpit SMTP / web UI | 1025 / 8025 | Bound to `127.0.0.1`; change the SMTP port with `TASKFLOW_MAIL_PORT` |
| Web (compose full stack, nginx) | 8088 | Bound to `127.0.0.1`. The API port is not published in this profile |
| E2E API / E2E Vite | 8091 / 5174 | Started and stopped by `npm run e2e`; database `taskflow_e2e` |
| E2E `vite preview` | 4175 | Used by `npm run e2e:preview`, `e2e:render` and `readme:gifs` |

### Upgrading and backups

Back up before every upgrade. [backup-recovery.md](docs/operations/backup-recovery.md) describes the database dump
(`mariadb-dump`), the attachment archive (`tar`), restoring, and how to check a restore. The upgrade steps are in
[operations.md §10](docs/operations/operations.md):

1. Back up the database and the attachments.
2. Build and start the new version: `docker compose --profile fullstack up -d --wait --build`.
3. When the API starts, Flyway applies only the new migrations.
4. Check the API log and sign in.

Flyway has no rollback. To go back, restore the backup into an **empty** database and start the previous image tag.
An upgrade that includes new migrations, and that rollback, have not been verified end to end yet.

> [!CAUTION]
> **Migration V11 (multi-level tasks / WBS) cannot be undone.** It removes the old one-level hierarchy columns and
> constraints and overwrites, once, the start and due dates of every existing parent task with its subtasks' range.
> Before you run a version with V11 against an existing database, **take a dump**. This applies to a server database
> and also to an older local development database `taskflow`, because `./gradlew bootRun` applies pending migrations
> when it starts. A new, empty database is not affected.

## User manual

### Getting started

- **Create an account** (`/register`) with your e-mail, a display name, a password and an account language. The
  password must have 8–64 characters and at most 72 bytes in UTF-8 (a Korean character takes 3 bytes), and it must
  differ from your e-mail. You are signed in right away; there is no confirmation e-mail.
- Every new account gets a **personal workspace** with a default project *My Tasks* and the statuses To Do,
  In Progress, Done and Cancelled.
- **Sign in** (`/login`) with your e-mail and password. After 60 minutes without activity (configurable) you are
  signed out and asked to sign in again.
- **Forgot your password?** (`/password-reset`) sends a reset link to your e-mail if the address is registered. The
  page always shows the same message, so it does not reveal whether an account exists. The link works for
  30 minutes and only once. Setting a new password signs you out on every device.
- Sign-in, sign-up and password-reset requests are rate-limited. Too many attempts are refused for a while.

### Workspaces, members, roles and teams

| Workspace role | What it allows |
|---|---|
| **Owner** | Everything an Admin can do. Owners also make others Owners, change an Owner's role and remove Owners. A team workspace always keeps at least one Owner |
| **Admin** | Rename the workspace, add and remove members, switch roles between Member and Admin, manage teams. Admins are implicit managers of every project in the workspace |
| **Member** | See the workspace and its members, create projects, use the wiki |

- A **personal workspace** belongs to you alone. It cannot have members or teams.
- Add a member by the e-mail of an existing account (*Add member*). Removing a member clears their assignments and
  takes them off participants, project members and teams in every project of the workspace. Members can *Leave* a
  workspace, but a project owner must first hand the project to another manager.
- **Teams** (on the workspace management page) are groups of workspace members. They grant no access by themselves.
  Use *Add from team* in a project's members to add a whole team at once.

### Projects and project roles

| Project role | What it allows |
|---|---|
| **Manager** | Edit the project, its settings, members, workflow, custom fields and milestones, transfer ownership, archive and restore the project, plus everything a Member can do |
| **Member** | Create and edit tasks (status, dates, assignee, participants, field values, parent), archive and restore tasks, manage dependencies, link tasks to milestones, comment, attach files |
| **Viewer** | Read everything and write comments (and attach files to their own comments) |

- Workspace Owners and Admins manage every project of the workspace without being members. Only project members can
  be assignees, and only Managers and Members can be assigned tasks.
- A workspace Member who is not a member of a project cannot see that project.
- The project owner is always a manager and cannot be removed. Hand ownership to another manager under
  *Settings → Transfer ownership*.
- **Archive project** makes a project and all its tasks read-only and leaves them out of the default lists and the
  dashboard. You can restore a project at any time. Projects, tasks and workspaces are never deleted.

### Tasks

- **Fields:** title (up to 200 characters), description (up to 20,000 characters), status, priority (None, Low,
  Medium, High, Urgent), one assignee, up to 50 participants (being a participant grants no access), start date, due
  date, parent task and the project's custom fields.
- **Status:** each status has a type: Not started, In progress, Done or Cancelled. Whether a task is done depends
  only on the type: Done counts as done, and Cancelled is closed but not done. Overdue and due soon leave out Done
  and Cancelled tasks.
- **Custom fields:** Text, Number, Date, Date and time, Yes/No, Single choice, Multiple choice, Person. A field can be
  required, its key and type cannot change after creation, and an unused field is archived instead of deleted. A
  project can have up to 50 active fields.
- **Comments:** plain text up to 10,000 characters, one level of replies. Only the author can edit a comment. The
  author or a project manager can delete it, and replies stay after a deletion.
- **Attachments:** up to 20 MB per file and up to 100 files per task (comment attachments included), plus 10 per
  comment. Allowed types: images (PNG, JPEG, GIF, WebP), PDF, TXT, CSV, DOCX, XLSX, PPTX and ZIP. The type is checked
  from the file content, and the extension must match. Images have a preview, and every file can be downloaded.
  Attachments of a workspace share its storage quota (2 GiB by default).
- **Activity:** the *Activity* tab shows each change with who made it and when, for example status, dates, fields,
  attachments and dependencies.
- **Archive / Restore:** an archived task is read-only and hidden from lists, boards and the dashboard. Archiving
  also archives its active subtasks, and restoring brings them back.
- **Conflicts:** if someone else saved the same item first, nothing is overwritten. The dialog *Changed somewhere
  else first* loads the latest version and offers *Apply my changes again* or *Discard my changes*.

### Views

| View | Where | What it shows |
|---|---|---|
| Task list | Project → *Task list* | Tree (with WBS codes) or flat list, with filters, sorting, custom field columns and pages |
| Kanban board | Project → *Kanban board* | One column per status. Drag cards or use *Change status*. Shows up to 2,000 tasks; column counts are the real totals |
| Timeline | Project → *Timeline* | A Gantt chart with Days / Weeks, dependencies, milestones and summary bars. Shows up to 2,000 tasks |
| Milestones | Project → *Milestones* | Milestones by due date with status (Open / Completed), progress and linked tasks |
| My tasks | Navigation → *My tasks* | Tasks assigned to you in every project |
| Dashboard | Navigation → *Dashboard* | Your counts, overdue tasks, tasks due soon and project progress across all projects |
| Project overview | Project → *Overview* | Project summary, *Tasks by status*, *Tasks by assignee* |

When a board or timeline has more than 2,000 tasks, it says so and links to the task list, which pages through all
tasks.

### Work breakdown structure (WBS)

- Tasks form a tree of up to **5 levels**. A task at level 5 cannot have subtasks. A task can have up to 200 subtasks
  (archived ones included), and a top-level task's tree can hold up to 2,000 active tasks (the top-level task and up
  to 1,999 below it).
- **WBS codes** (`1`, `1.1`, `1.1.1` …) follow the order of the tree and are renumbered when you move tasks. You
  cannot edit them.
- A **summary task** is a task that has subtasks that are not archived. Its start is the earliest date of its
  subtasks and its due date is the latest. These dates are read-only and change when the subtasks change.
- A summary task's **progress** is its done leaf tasks out of its leaf tasks that are not cancelled. A summary
  task's **status** is still set by hand.
- **Moving tasks** in the tree layout: use the row menu (Shift+F10 or the row's menu button), Alt+Shift+arrow keys,
  or drag a row before, into or after another row. Moves that would go deeper than 5 levels, or under the task's own
  subtasks, are refused with an explanation. If filters hide some siblings, clear the filters before you move the
  task.
- When a leaf task becomes a summary task (for example after you indent a task under it), its dates change to its
  subtasks' range. The list tells you when that happens.
- **Filters** in the list, board and timeline: *Top-level task* shows one task and its subtasks; *Leaf tasks only*
  hides summary tasks.
- The tree shows at most its first 2,000 tasks. In a larger project, narrow it with a filter such as
  *Top-level task*.

### Gantt timeline, dependencies and milestones

- **Move and resize** a bar with the mouse, or select a task and press Enter to type its dates in the schedule
  dialog. Clearing a date removes it.
- **Dependencies** are finish-to-start within one project, with no cycles and at most 100 per task (predecessors and
  successors together). Add a predecessor on the task page under *Dependencies*. Dates that conflict with a
  dependency are saved and marked *Schedule conflict*. TaskFlow never reschedules tasks automatically.
- **Summary bars** cannot be dragged. Change the subtasks' dates instead. Collapse or expand a summary to hide or
  show its subtasks.
- **Milestones** (managers create them under *Milestones*) have a name, a description, a due date and a status
  (Open or Completed). A task can belong to at most one milestone. Milestone progress counts the linked tasks that
  are not archived. A project can have up to 500 active milestones, and they appear on the timeline on their target
  date.

### Notifications

- Notification types: a task assigned to you, a comment on your task, a reply to your comment, your task due soon
  (within 3 days) and your task overdue. You are never notified about your own actions.
- The app checks for new notifications every 60 seconds while its tab is visible. Notifications are in-app only:
  TaskFlow sends no e-mail or push notifications.
- A background job creates the due-soon and overdue notifications every 15 minutes.

### Wiki

- **One wiki per workspace**, including your personal workspace. Every member can read pages, create, rename, move
  and edit them, and upload files.
- **Page tree:** *New page*, a title filter, and an actions menu per page (*Add child page*, *Rename*, *Move…*,
  *Move to trash*). Pages can also be dragged in the tree or moved with Alt+Shift+arrow keys. Pages go up to
  10 levels deep, and a workspace can have up to 2,000 pages (pages in the trash included).
  - Click the arrow next to a page to fold or unfold its subpages; the page itself opens only when you click its
    title. Each row's **+** adds a subpage right there, and *Expand all* / *Collapse all* in the tree's header open or
    close every branch (also while filtering). **+** and **…** show when you point at a row, on the open page and on
    touch screens.
  - **Folding:** the *Page tree panel* button folds the whole panel into a thin rail (a single bar on narrow screens),
    the *Title filter* button hides the search box (hiding it clears the filter), and the *File list* button next to a
    page's **Files** heading hides that list while the file count stays. This browser remembers all three.
  - The tree's keys (arrows, Home, End, Enter, Shift+F10, Alt+Shift+arrows) are announced to screen readers and listed
    under [Keyboard shortcuts](#keyboard-shortcuts); the tree no longer shows them as a line of text.
- **Editor:** paragraphs, headings 1–6 (the toolbar offers 1–3), bold, italic, underline, strikethrough, inline code,
  code blocks (no syntax highlighting), quotes, nested bulleted and numbered lists, horizontal lines, links, tables
  (header row, add and delete rows and columns, merge and split cells) and inline images. Markdown-style typing:
  `# `…`###### `, `- `, `* `, `1. `, `> `, ```` ``` ````, `---`, `**bold**`, `*italic*`, `` `code` ``, `~~strike~~`.
- **Saving** is explicit: *Save* or Ctrl+S (⌘S). If someone else saved first, your draft stays in the editor and you
  can *Load latest* or *Copy my draft*.
- **Pasting tables:** a table copied from Excel, Google Sheets, Word or a web page keeps its merged cells and any
  header cells but loses colours and fonts. Plain tab-separated text also becomes a table.
  - A pasted table without header cells (Excel and Google Sheets copy none) or tab-separated text that makes a
    **new table** gets its first row as the **header row**, so *Markdown source* shows that table without simplifying
    it (merged cells and other formatting Markdown cannot hold, such as underline, are still simplified). *Header row
    on or off* makes it a plain row. A table copied inside the wiki keeps its rows as copied. Pasting into an existing
    table adds no header row: the pasted cells replace the cells they cover, header cells included.
  - A paste that would make a table larger than 500 rows, 50 columns or 10,000 cells is refused.
  - Ctrl+Shift+V (⇧⌘V) pastes plain text.
- **Markdown source** switches between the rich-text editor and the page's Markdown (GFM). Formatting that Markdown
  cannot hold, such as merged cells or underline, is listed and simplified when you switch. One undo after switching
  back restores it.
- **Files:** upload with *Upload files*, by dropping or by pasting, up to 10 files at once and up to 100 files per
  page. Each file can be up to 20 MB, with the same types as task attachments, and wiki files share the workspace
  storage quota. The uploader or an Admin/Owner can delete a file. Links to a deleted file stop working.
- **Trash:** a page and all its subpages go to the trash together. The page's creator or an Admin/Owner can move it
  to the trash. Whoever moved a group, or an Admin/Owner, can *Restore* it. Only Admins/Owners can
  *Delete permanently*. A restored group goes back under its old parent when that parent still exists and the depth
  limit allows it, otherwise to the end of the top level.
- **Limits per page:** 1 MiB of content. Lists and quotes nest up to 32 levels, tables have up to 500 rows,
  50 columns and 10,000 cells, and a page has up to 100,000 elements. The editor warns at 90 % of the size limit.

### Settings

*Settings* (`/settings`, also in the user menu as *Account & language settings*) has four sections:

- **Profile:** display name (up to 50 characters) and time zone. The time zone is used to show dates and times and
  to decide what is overdue or due soon. The e-mail address cannot be changed.
- **Language:** *Screen language*. The change applies right away and is saved to your account.
- **Change password:** asks for the current password. Changing it signs you out on every other device.
- **Sign out.**

The **Theme** (Dark, Light, System) is in the header and on the sign-in page. The choice is stored in this browser
only, and Dark is the default.

## Keyboard shortcuts

On a Mac, Ctrl in the wiki editor is ⌘, and Alt is ⌥ Option everywhere. The first Tab on every page reaches *Skip to
main content*.

| Where | Keys | Action |
|---|---|---|
| Task list, tree layout | ↑ / ↓ | Move between rows |
| | → / ← | Expand / collapse |
| | Enter | Open the task |
| | Home / End | First / last row |
| | Shift+F10 | Row menu (add a subtask, move) |
| | Alt+Shift+→ / Alt+Shift+← | Indent / outdent the task |
| | Alt+Shift+↑ / Alt+Shift+↓ | Move the task among its siblings |
| Timeline | ↑ / ↓ | Move between tasks (the chart scrolls to the bar) |
| | Enter | Open the schedule dialog (on a summary task: its details) |
| | Page Up / Page Down | Move a screen at a time |
| | Home / End | First / last task |
| | → / ← on a summary task | Expand or go to its first subtask / collapse or go to its parent |
| Wiki tree | Arrow keys | Move around (→ / ← expand and collapse) |
| | Enter | Open the page |
| | Alt+Shift+arrow keys | Move the page |
| | Shift+F10 | The page's actions menu |
| Wiki title field (new page, rename) | Enter / Esc | Save / cancel |
| Wiki editor | Ctrl+S | Save |
| | Ctrl+B / Ctrl+I / Ctrl+U | Bold / italic / underline |
| | Ctrl+Shift+S | Strikethrough |
| | Ctrl+E | Inline code |
| | Ctrl+Alt+0 / 1 / 2 / 3 | Normal text / Heading 1 / 2 / 3 |
| | Ctrl+Shift+8 / Ctrl+Shift+7 | Bulleted / numbered list |
| | Ctrl+Shift+B | Quote |
| | Ctrl+Alt+C | Code block |
| | Ctrl+K | Link |
| | Ctrl+Z / Ctrl+Shift+Z | Undo / redo |
| | Ctrl+Shift+V | Paste as plain text |
| Wiki editor toolbar | ← / →, Home / End | Move between the toolbar buttons |
| My to-dos box | Enter | Add the to-do |

## Development

### Repository layout

```text
TaskFlow/
├── apps/
│   ├── api/                     # Backend (Spring Boot, Gradle wrapper)
│   └── web/                     # Frontend (React + Vite)
│       └── e2e/                 # Playwright E2E suite; e2e/render and e2e/readme are separate records
├── contracts/openapi.yaml       # API contract (the source of truth)
├── database/seed/               # Representative-scale seed data and its check SQL
├── deploy/
│   ├── docker/mariadb/conf.d/   # MariaDB server settings (charset, collation, time zone)
│   ├── docker/web/              # nginx configuration of the web image
│   ├── docker/fullstack/        # Full stack profile: DB TLS setup, E2E overlay
│   └── env/taskflow.env.example # Environment variable template
├── docs/                        # Requirements, architecture and ADRs, database, API, development, operations
│   └── images/readme/           # The GIFs in this README
├── .github/workflows/ci.yml     # CI
├── docker-compose.yml           # Development MariaDB + Mailpit, and the fullstack profile
├── CLAUDE.md                    # Development guidelines
└── CONTRIBUTING.md
```

### Build, test and lint

| Purpose | Command |
|---|---|
| Backend build with all tests (unit, Testcontainers integration, migrations, ArchUnit, contract drift) | `cd apps/api && ./gradlew build` (Docker must be running) |
| Backend tests only | `cd apps/api && ./gradlew test` |
| Backend performance record (not part of `build`, not a CI gate) | `cd apps/api && ./gradlew perfTest` |
| Frontend dependencies | `cd apps/web && npm ci` |
| Lint, type check, unit tests, build | `npm run lint` · `npm run typecheck` · `npm run test` · `npm run build` |
| OpenAPI lint | `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` |
| E2E on the real stack (Korean and English) | `docker compose up -d --wait`, then `cd apps/web && npm run e2e` |
| E2E against a production build | `cd apps/web && npm run e2e:preview` |
| Keep an E2E API running between runs | `cd apps/web && npm run e2e:api` (in another terminal) |
| Large-render record (not a gate) | `cd apps/web && npm run e2e:render` |

- Before the first E2E run, install the browser once with `npx playwright install chromium`.
- The E2E stack uses its own ports (API 8091, Vite 5174) and its own database `taskflow_e2e`, which is recreated on
  every start. It never touches the development database `taskflow`.
- The E2E suite runs every flow in Korean (dark theme) and English (light theme), with axe accessibility checks.
- Before you contribute, read [CONTRIBUTING.md](CONTRIBUTING.md) and [CLAUDE.md](CLAUDE.md) (coding and security
  rules).

### Continuous integration

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs on every push to `main`, on pull requests and on demand.
It has five jobs:

| Job | What it runs |
|---|---|
| `web` | `npm ci`, lint, type check, unit tests, build, `npm audit` (fails on high runtime findings) |
| `api` | `./gradlew build` with Testcontainers, plus an OSV-Scanner check of the Java dependencies |
| `contract` | Redocly CLI lint of `contracts/openapi.yaml` |
| `e2e` | compose MariaDB and Mailpit, the API jar on :8091 (database `taskflow_e2e`), Vite on :5174, Playwright in Korean and English |
| `image` | `docker build` of the API and web images (no registry login, no push) |

### Regenerating the README GIFs

The GIFs in `docs/images/readme/` come from capture scripts (`apps/web/e2e/readme/*.capture.ts`):

```bash
docker compose up -d --wait            # the E2E API uses the compose MariaDB
cd apps/web
npm run readme:gifs                    # record all 14 GIFs
npm run readme:gifs -- -g "08-"        # record one again (arguments after -- go to playwright test)
```

- The script builds the web app and starts the E2E API on 8091 (which recreates `taskflow_e2e`) and `vite preview`
  on 4175. It seeds fictional demo data and records each scene with Chromium at 1280×800. Afterwards it recreates
  `taskflow_e2e` empty.
- All scenes of a run share one seeded dataset, so a scene recorded again on its own can show different data (for
  example other WBS codes) than the same scene in a full run. Record all of them again to keep the GIFs consistent.
- It runs only on the E2E stack and never touches the development database. Like `e2e:render`, it is a record, not
  a test gate, and `npm run e2e` does not include it.
- The GIF encoder (`apps/web/e2e/readme/gif.ts`) uses only Node built-ins. You do not need ffmpeg or ImageMagick.

### API

- REST under `/api/v1`, contract-first. [`contracts/openapi.yaml`](contracts/openapi.yaml) (OpenAPI 3.1) is the
  source of truth, and the backend tests check the implementation against it.
- Errors follow RFC 9457 (`application/problem+json`) with a `code`, `fieldErrors` and a `traceId`. Editable
  resources use a `version` for optimistic locking (409 `VERSION_CONFLICT`).
- Conventions, error codes and limits are explained in [docs/api/README.md](docs/api/README.md).

## Documentation

| Document | Contents |
|---|---|
| [docs/operations/installation.md](docs/operations/installation.md) | Installation: full stack first start, fresh install checks, production variables |
| [docs/operations/operations.md](docs/operations/operations.md) | Operations: logs, DB TLS, rate limits, trusted proxies, attachments, sessions, upgrades, known limits |
| [docs/operations/backup-recovery.md](docs/operations/backup-recovery.md) | Backup and restore: dump, attachments, restore, verification |
| [docs/requirements/](docs/requirements/) | Requirements, user stories, acceptance criteria |
| [docs/architecture/](docs/architecture/) | Architecture overview and ADRs |
| [docs/database/](docs/database/) | ERD and schema specification |
| [docs/api/README.md](docs/api/README.md) | API conventions |
| [docs/development/decision-log.md](docs/development/decision-log.md) | All cross-cutting decisions (read this first) |
| [docs/development/current-status.md](docs/development/current-status.md) | Current status |
| [docs/development/testing-strategy.md](docs/development/testing-strategy.md) | Testing strategy |
| [docs/development/implementation-plan.md](docs/development/implementation-plan.md) | Phases, tasks and file ownership |
| [CLAUDE.md](CLAUDE.md) · [CONTRIBUTING.md](CONTRIBUTING.md) | Development guidelines and how to contribute |

Most project documents are written in Korean.

## License

TaskFlow is released under the [MIT License](LICENSE).

---

<a id="korean"></a>

# 한국어

[English](#english) | **한국어**

*할 일과 일정을 한 흐름으로.*

TaskFlow는 개인 할 일과 팀 프로젝트를 한곳에서 관리하는 자체 호스팅 웹 앱입니다. 업무(Task)는 하나의 모델이고,
같은 업무를 WBS 코드가 붙은 트리 리스트, 칸반 보드, 간트 타임라인으로 볼 수 있습니다. 개인 할 일도 개인
워크스페이스에 있는 업무일 뿐입니다. 워크스페이스마다 위키도 있습니다. 화면은 한국어와 영어를 지원하고, 다크(기본)
테마와 라이트 테마를 고를 수 있습니다.

- **릴리스:** [v1.0.0](https://github.com/xgeekover/TaskFlow/releases)을 2026-11-22에 발행했습니다. 그 뒤 `main`에
  다크 테마, 로고, 워크스페이스 위키, 다단계 업무(WBS)가 더해졌습니다.
- **라이선스:** [MIT](LICENSE).
- **운영 준비 상태:** TaskFlow는 컨테이너 이미지와 Docker Compose 풀스택을 제공하며, 둘 다 개발 머신에서
  시험했습니다. Linux 운영 서버, HTTPS 앞단, 실제 SMTP 서버, 운영용 CA는 아직 검증하지 않았습니다([설치](#설치)
  참고).

## 목차

- [주요 특징](#주요-특징)
- [화면과 기능](#화면과-기능)
- [기술 스택](#기술-스택)
- [시스템 요구 사항](#시스템-요구-사항)
- [설치](#설치)
- [사용 설명서](#사용-설명서)
- [키보드 단축키](#키보드-단축키)
- [개발](#개발)
- [문서](#문서)
- [라이선스](#라이선스)

## 주요 특징

- **개인 워크스페이스와 팀 워크스페이스.** 개인 워크스페이스는 나 혼자 씁니다. 팀 워크스페이스에는 소유자·관리자·
  구성원 역할의 구성원이 있고, 구성원을 팀으로 묶을 수 있습니다.
- **프로젝트마다 따로 있는 역할.** 프로젝트마다 관리자·구성원·열람자가 있고, 프로젝트만의 워크플로 상태와 8가지
  유형의 사용자 정의 필드를 50개까지 둘 수 있습니다.
- **하나의 업무, 여러 화면.** 같은 업무가 업무 리스트(트리 또는 평평한 목록), 칸반 보드, 간트 타임라인, 마일스톤,
  *내 업무*, 대시보드에 나타납니다.
- **5단계까지 작업 분해.** WBS 코드(`1`, `1.2`, `1.2.3`)는 자동으로 매겨집니다. 요약 업무는 하위 업무에서 날짜를
  가져오고, 잎 업무의 진척을 보여 줍니다.
- **간트 타임라인.** 막대를 끌어 옮기거나 양 끝을 끌어 기간을 바꿉니다. 차트에는 충돌 경고가 붙는 완료-시작(FS)
  의존 관계, 마일스톤, 읽기 전용 요약 막대가 보입니다.
- **협업.** 답글이 한 단계까지 달리는 댓글, 이미지를 미리 볼 수 있는 첨부 파일, 빠짐없는 활동 이력, 앱 안 알림.
- **워크스페이스 위키.** 페이지 트리와, Markdown 단축 입력과 Markdown 원문 보기를 갖춘 서식 편집기. 스프레드시트의
  표를 붙여넣고, 파일을 올리고, 휴지통에서 페이지를 되살릴 수 있습니다.
- **키보드와 화면 낭독기를 고려한 설계.** 업무 트리, 간트 차트, 위키 트리를 키보드로 쓸 수 있습니다. E2E 묶음은 두
  언어와 두 테마 모두에서 axe 접근성 검사를 돌립니다.
- **조용히 덮어쓰지 않습니다.** 다른 사람이 먼저 저장했으면 충돌 대화상자가 뜨고 내 입력은 그대로 남습니다.
  프로젝트와 업무는 지우지 않고 보관합니다.

## 화면과 기능

아래 GIF는 가상의 데모 데이터로 실제 앱을 돌리며 영어 화면, 1280×800으로 녹화했습니다. 설명에는 한국어 화면에
나오는 이름을 씁니다. 다시 녹화하는 방법은 [README GIF 다시 만들기](#readme-gif-다시-만들기)를 보세요.

### 로그인

![TaskFlow 로고가 있는 로그인 화면. 언어를 한국어로 바꿨다가 영어로 되돌리고, 테마를 라이트로 바꿨다가 다크로 되돌린 뒤, 로그인해 대시보드로 들어갑니다.](docs/images/readme/01-sign-in.gif)

- 로그인 페이지(`/login`)에는 로고, 이메일·비밀번호 입력란, *비밀번호를 잊으셨나요?*, *회원가입*이 있습니다.
- 오른쪽 위에 언어 선택(English / 한국어)과 **테마** 메뉴가 있어 로그인하기 전에도 바꿀 수 있습니다.
- 로그인하면 원래 열려던 페이지로 돌아가고, 그런 페이지가 없으면 대시보드로 갑니다.

### 대시보드와 내 업무

![내 담당 업무, 지연 업무, 마감 임박 업무, 프로젝트 진행률이 있는 대시보드. 이어서 "완료·취소 포함"을 켠 내 업무 페이지가 나옵니다.](docs/images/readme/02-dashboard.gif)

- **대시보드**(`/`)는 내가 접근할 수 있는 모든 프로젝트(개인·팀)를 다룹니다. *내 담당 업무*(지연 업무와 마감 임박
  업무의 개수 포함), *지연 업무*(*내 담당만* 스위치 포함), *마감 임박 업무*, *프로젝트 진행률*을 보여 줍니다.
- "마감 임박"은 3일 안에 마감인 업무입니다. 지연과 마감 임박은 계정 시간대의 오늘 날짜를 기준으로 정합니다.
  진행률은 완료 ÷ (전체 − 취소)입니다.
- 대시보드는 탭이 보이는 동안 2분마다 새로 고칩니다.
- **내 업무**(`/my-tasks`)는 나에게 배정된 모든 업무를 보여 줍니다. 마감일 순으로 정렬할 수 있고, *완료·취소 포함*을
  켜면 끝난 업무도 보입니다.

### 개인 할 일

![내 할 일 상자: 할 일을 입력하고 Enter로 추가한 뒤, 기존 할 일을 열어 상태를 완료로 바꾸고 저장합니다.](docs/images/readme/03-personal-todo.gif)

- **내 할 일** 상자는 대시보드, *내 업무*, 개인 워크스페이스의 프로젝트 페이지에 있습니다. 제목을 입력하고 Enter를
  누르세요.
- 할 일은 기본 프로젝트 *내 할 일*에 들어가고 나에게 배정됩니다. 보통 업무와 같으므로, 열어서 날짜·우선순위·설명을
  넣거나 완료로 표시할 수 있습니다.

### 팀 워크스페이스, 구성원과 역할

![워크스페이스 페이지, Northwind Studio 팀 워크스페이스와 그 구성원 목록. 가입한 사용자를 이메일로 추가하고, 그 구성원의 역할을 관리자로 바꿉니다.](docs/images/readme/04-team-workspace.gif)

- **워크스페이스**(`/workspaces`)에는 개인 워크스페이스와 내 팀 워크스페이스가 나옵니다. *팀 워크스페이스 만들기*로
  만들면 내가 그 워크스페이스의 소유자가 됩니다.
- 구성원을 추가하려면 **이미 계정이 있는** 사람의 이메일 주소를 입력하고 역할을 고릅니다. 초대 메일은 보내지
  않습니다.
- 소유자와 관리자는 구성원을 추가·제거하고 역할을 바꿀 수 있습니다. 다른 사람을 소유자로 만들거나 소유자의 역할을
  바꾸는 일은 소유자만 할 수 있습니다.
- **팀**은 워크스페이스 구성원을 묶습니다. 팀 자체로는 접근 권한이 생기지 않지만, 여러 사람을 한 번에 프로젝트에
  추가할 수 있습니다(*팀에서 추가*).

### 프로젝트와 프로젝트 대시보드

![워크스페이스 전환기로 팀 워크스페이스를 고르면 프로젝트 목록에 프로젝트 두 개가 나오고, Website Relaunch 개요에 요약, 상태별 업무, 담당자별 업무가 보입니다.](docs/images/readme/05-projects.gif)

- 내비게이션의 **현재 워크스페이스** 전환기가 어떤 프로젝트와 어떤 위키를 볼지 정합니다.
- **프로젝트**에는 그 워크스페이스의 프로젝트가 나옵니다(*활성 프로젝트* / *보관된 프로젝트*). *새 프로젝트*로
  만들면 내가 그 프로젝트의 소유자이자 관리자가 됩니다.
- 프로젝트 **개요**에는 상태(계획, 진행 중, 보류, 완료, 취소), 기간, 진행률과 개수(*업무 현황*), *상태별 업무*,
  *담당자별 업무*가 나옵니다.
- 개요 옆에 *구성원*, *워크플로*, *설정* 탭이 있습니다. 프로젝트에서 *업무 리스트*, *칸반 보드*, *타임라인*,
  *마일스톤*, *사용자 정의 필드* 화면을 엽니다.

### 업무 리스트와 WBS

![WBS 코드 열이 있는 업무 리스트 트리그리드: 요약 업무를 접고, Alt+Shift+→로 업무를 들여쓰고, 행 메뉴로 내어쓰고, 다른 업무 위로 끌어 옮기는 동안 WBS 코드가 다시 매겨집니다.](docs/images/readme/06-list-wbs.gif)

- **업무 리스트**(`/projects/<id>/list`)에는 *WBS 코드* 열이 있는 *트리* 배치와 *평평한 목록* 배치가 있습니다. 보관된
  업무는 늘 평평한 목록으로 보입니다.
- 요약 업무를 펼치고 접습니다. 업무의 들여쓰기, 내어쓰기, 순서 바꾸기는 행 메뉴(*하위 업무 추가*, *들여쓰기*,
  *내어쓰기*, *위로 옮기기*, *아래로 옮기기*)나 **Alt+Shift+화살표 키**로 하거나, 행을 다른 행의 앞·안·뒤로 끌어서
  합니다.
- 필터: 상태, 담당자(또는 미배정), 우선순위, 마감일 범위, 제목 검색, *최상위 업무*, *잎 업무만*. 정렬 키는 3개까지
  쓸 수 있고, 사용자 정의 필드를 열로 더할 수 있습니다. 필터, 정렬, 페이지는 주소에 남습니다.

### 칸반 보드

![최상위 업무 하나로 거른 칸반 보드. 카드에 WBS 코드가 있고 요약 업무 카드에는 요약 배지와 진척이 붙어 있습니다. 카드 하나를 할 일(To Do) 열에서 진행 중(In Progress) 열로 끌어 옮깁니다.](docs/images/readme/07-board.gif)

- **칸반 보드**에는 워크플로 상태마다 열이 하나씩 워크플로 순서대로 있고, 열마다 실제 업무 개수가 나옵니다.
- 카드에는 제목, WBS 코드, 담당자, 우선순위, 마감일이 보입니다. 요약 업무에는 *요약* 배지와 진척이 붙습니다.
- 카드를 다른 열로 끌거나 카드의 *상태 변경* 메뉴를 씁니다. 전환 규칙이 켜져 있으면 허용되지 않는 상태는
  *이동 불가*로 표시됩니다.
- *최상위 업무* 필터로 WBS의 한 가지만 볼 수 있습니다. 열람자는 상태를 바꿀 수 없습니다.

### 간트 타임라인

![일·주 척도의 타임라인에 오늘 선, 마일스톤, 의존 관계 화살표, 요약 괄호가 보입니다. 가지 하나를 접고, 막대 하나를 옮기고 다른 막대의 길이를 바꾼 뒤, 요약 업무의 읽기 전용 정보를 엽니다.](docs/images/readme/08-gantt.gif)

- **타임라인**(`/projects/<id>/timeline`)에는 *일*·*주* 척도와 *오늘로 이동*이 있습니다. 날짜가 하나뿐인 업무는
  하루짜리로 그립니다.
- 막대를 끌면 업무가 옮겨지고, 양 끝 중 하나를 끌면 기간이 바뀝니다. 새 날짜는 바로 저장됩니다.
- 화살표는 완료-시작(FS) 의존 관계입니다. 의존 관계와 어긋나는 일정도 저장되고 *일정 충돌*로 표시됩니다.
  마일스톤은 목표일에 표지로 나타납니다.
- 요약 막대는 하위 업무 전체에 걸치며 끌 수 없습니다. 요약 막대를 열면(Enter 또는 두 번 클릭) 기간과 진척이
  보입니다. 요약을 접으면 하위 업무가 숨습니다.
- 날짜가 없는 업무는 *일정 없음* 아래에 *일정 지정* 단추와 함께 나옵니다.

### 업무 상세

![업무 상세 페이지: 사용자 정의 필드 값을 바꿔 저장하고, 이미지 첨부를 미리 보고, 댓글과 답글을 읽고, 새 댓글을 올린 뒤, 활동 이력 탭에서 변경 내용을 봅니다.](docs/images/readme/09-task-detail.gif)

- 업무마다 제목, 설명, 상태, **담당자** 한 명(프로젝트 관리자 또는 구성원), 50명까지의 **참여자**, 우선순위(없음,
  낮음, 보통, 높음, 긴급), 시작일과 마감일, 상위 업무가 있습니다.
- 업무 페이지에는 **하위 업무**, **의존 관계**(선행 업무와 후행 업무), **마일스톤**, **사용자 정의 필드**
  (*필드 값 저장*), **첨부 파일**(이미지는 미리보기, 모든 파일은 내려받기)도 있습니다.
- *댓글*과 *활동 이력*은 탭입니다. 댓글은 일반 텍스트이고 답글은 한 단계까지입니다. 활동 이력은 모든 변경을
  기록합니다. 예: "사용자 정의 필드 'Story points' 변경: 5 → 8"(영어 화면에서는 "Changed custom field
  'Story points': 5 → 8").

### 워크플로와 사용자 정의 필드 설정

![프로젝트 워크플로 탭: 한국어 이름과 영어 이름이 있는 상태 "In review"를 추가하고 두 번 위로 옮긴 뒤, 사용자 정의 필드 설정 페이지에서 날짜 필드를 추가합니다.](docs/images/readme/10-settings.gif)

- **워크플로** 탭: 상태가 보드 열 순서대로 나옵니다. *상태 추가*는 한국어 이름과 영어 이름, 분류(시작 전, 진행 중,
  완료, 취소), 선택 사항인 색을 묻습니다. *위로* / *아래로*로 순서를 바꾸고, *기본으로 지정*과 *보관*으로 상태를
  관리합니다.
- **전환 규칙**: 허용하는 상태 변경을 나타낸 표입니다. *전환 규칙 강제*를 켜면 이 규칙이 적용됩니다.
- **사용자 정의 필드**(`/projects/<id>/settings/fields`): *필드 추가*는 이름, 키, 그리고 8가지 유형 중 하나를
  받습니다. 유형은 텍스트, 숫자, 날짜, 날짜와 시각, 예/아니요, 단일 선택, 다중 선택, 사용자입니다.
- 워크플로와 사용자 정의 필드는 프로젝트 관리자만 바꿀 수 있습니다.

### 알림

![알림 종 아이콘에 배지가 보입니다. 알림 목록을 열어 하나를 읽음으로 표시하고, 다른 하나를 열면 그 업무로 이동하며 배지 숫자가 줄어듭니다.](docs/images/readme/11-notifications.gif)

- 머리글의 종 아이콘이 읽지 않은 알림 수를 보여 줍니다. **알림**(`/notifications`)에는 알림이 최신순으로 나옵니다.
- 나에게 업무가 배정될 때, 내 업무에 댓글이 달릴 때, 내 댓글에 답글이 달릴 때, 내 업무가 마감 임박이거나 지연됐을
  때 알림을 받습니다.
- 알림을 열면 그 업무로 이동하고 읽음으로 표시됩니다. *읽음으로 표시*, *모두 읽음으로 표시*, *읽지 않은 알림만
  보기*도 쓸 수 있습니다.

### 위키 편집기

![위키 페이지 트리, 새 페이지 "Sprint retro", Markdown 방식으로 입력한 제목·목록·굵은 글씨, 머리 행이 있는 표로 바뀌는 스프레드시트 붙여넣기, Markdown 원문 보기와 저장.](docs/images/readme/12-wiki-editor.gif)

- 워크스페이스마다 **위키**가 하나 있고, 내비게이션은 현재 워크스페이스의 위키를 엽니다. 페이지 트리에는 *새
  페이지*와 작은 단추 셋(*제목 필터*, *모두 펼치기*, *모두 접기*)이 있습니다. 페이지 옆 화살표를 누르면 페이지를
  열지 않고 접거나 펴고, 행의 **+**로 하위 페이지를 만듭니다. 하위 페이지는 점선으로 부모와 이어집니다.
- 트리 패널, 제목 필터, 페이지의 **파일** 목록은 접을 수 있고, 브라우저가 각각 기억합니다. 접은 트리 패널은 얇은
  막대가 됩니다. 넓은 화면에서는 페이지를 스크롤해도 패널이 그 자리에 있고, 긴 트리는 패널 안에서 스크롤됩니다.
- *편집*을 누르면 서식 도구 모음이 있는 서식 편집기가 열립니다. Markdown 방식 입력도 됩니다. `## `는 제목, `- `는
  목록을 시작하고, `**bold**`는 굵은 글씨가 됩니다.
- 스프레드시트에서 셀을 붙여넣으면 표가 됩니다. *Markdown 원문*은 페이지의 Markdown으로 바꿔 보여 주고, 다시 서식
  편집기로 돌아옵니다.
- 저장은 늘 직접 합니다. *저장* 또는 Ctrl+S(Mac은 ⌘S)를 쓰세요. 자동 저장은 없고, 저장하지 않은 변경은 페이지를
  떠나려 할 때도 그대로 남습니다.

### 위키 파일과 휴지통

![위키 페이지에 이미지와 PDF를 올리면 본문 안과 파일 목록에 나타납니다. 하위 페이지가 있는 페이지를 휴지통으로 보냈다가 위키 휴지통에서 복원합니다.](docs/images/readme/13-wiki-files-trash.gif)

- 도구 모음의 *파일 올리기*, 끌어 놓기, 붙여넣기로 파일을 올립니다. 이미지는 본문 안에 보이고, 다른 파일은 내려받기
  링크가 됩니다. 페이지의 **파일** 목록에는 모든 파일이 크기, 형식, 올린 사람, 날짜와 함께 나옵니다.
- **휴지통으로**는 페이지를 모든 하위 페이지와 함께 휴지통으로 보냅니다. **위키 휴지통**에는 휴지통에 보낸 묶음이
  나옵니다. *복원*으로 묶음을 되살리거나 *영구 삭제*로 없앱니다.

### 테마와 언어

![로그인한 화면에서 테마를 다크에서 라이트로, 언어를 영어에서 한국어로, 테마를 다시 다크로, 언어를 다시 영어로 바꿉니다.](docs/images/readme/14-theme-language.gif)

- **테마** 메뉴에는 다크, 라이트, 시스템이 있습니다. 고른 값은 이 브라우저에만 저장됩니다.
- **언어** 선택은 English와 한국어 사이를 바로 바꾸고, 고른 언어를 계정에 저장합니다. 576 px보다 좁은 화면에서는
  머리글에 언어 선택이 없으니 *설정*에서 바꾸세요.

## 기술 스택

| 계층 | 기술 |
|---|---|
| 아키텍처 | 클린 아키텍처 계층을 둔 모듈형 모놀리스(규칙은 ArchUnit 테스트가 강제). `/api/v1` 아래의 계약 우선 REST API([OpenAPI 3.1](contracts/openapi.yaml)) |
| 백엔드 | Java 21, Spring Boot 4.1.2, Spring JDBC (`JdbcClient`), Spring Session JDBC, Flyway 12.4.0, Gradle wrapper 9.7.1 |
| 데이터베이스 | MariaDB 12.3 (utf8mb4, `utf8mb4_uca1400_ai_ci`, UTC) |
| 프런트엔드 | React 19.3.1, TypeScript 6.0.3, Vite 8.3.5, React Router 8.5.3, TanStack Query 5.104.5, Mantine 9.7.3, i18next 26.5.10 |
| 위키 편집기 | TipTap 3.35.1, `@tiptap/markdown` 3.35.1, `marked` 17.0.6 |
| 간트와 보드 | 직접 구현(차트·끌어 놓기 라이브러리 없음) |
| 테스트 | JUnit 6, Testcontainers 2, ArchUnit, Vitest 5.0.5, Testing Library, Playwright 1.64.1 + axe |
| 배포 | API(JRE 21)와 웹 앱(nginx 1.30)의 컨테이너 이미지, Docker Compose `fullstack` 프로필 |

고정한 정확한 버전과 그 이유는 [decision-log D-002](docs/development/decision-log.md)에 있습니다.

## 시스템 요구 사항

| 도구 | 버전 | 용도 |
|---|---|---|
| Docker Engine + Compose v2 | Engine 25 이상(헬스 체크 `start_interval`) | 풀스택과 개발용 데이터베이스·메일 서버 실행. TaskFlow를 돌리기만 한다면 이것만 있으면 됩니다 |
| JDK | Gradle 실행용 17 이상(Java 21은 Gradle toolchain이 직접 내려받습니다. `JAVA_HOME`을 바꾸지 마세요) | 백엔드 개발과 테스트 |
| Node.js / npm | `^22.22.0 \|\| ^24.0.0 \|\| >=26.0.0`(22.22 이상의 22.x, 24.x, 26 이상. 23과 25는 지원하지 않음), Node에 딸린 npm | 프런트엔드 개발과 테스트. CI는 Node 24를 씀 |
| Git | 최근 버전이면 무엇이든 | 소스 받기 |

- Gradle은 래퍼 `./gradlew`만 쓰고, 전역에 설치한 Gradle은 쓰지 않습니다. 패키지 관리자는 npm만 씁니다(Yarn·pnpm
  없음).
- 브라우저: Chromium 계열(Chrome, Edge)만 시험했습니다. Firefox와 Safari는 시험하지 않았습니다.
- macOS(Apple Silicon)와 Docker Desktop에서 검증했습니다. Linux 호스트는 아직 검증하지 않았습니다.

## 설치

TaskFlow를 돌리는 방법은 두 가지입니다.

- **(a) Docker Compose 풀스택**은 운영용 이미지를 빌드해 전용 데이터베이스와 함께 돌립니다. TaskFlow를 써 볼 때,
  그리고 운영 구성의 기준으로 씁니다.
- **(b) 개발 환경**은 Docker에서 도는 MariaDB와 Mailpit을 상대로 API와 웹 앱을 소스에서 바로 돌립니다.

### Docker Compose 풀스택

[`docker-compose.yml`](docker-compose.yml)의 `fullstack` 프로필은 이미지 두 개를 빌드해 전용 데이터베이스와 함께
띄웁니다. `web`은 빌드한 웹 앱을 담은 nginx이며 `/api/`를 API로 넘깁니다. `api`는 `prod` 프로필로 Spring Boot
애플리케이션을 돌리며 호스트에 포트를 열지 않습니다. `fullstack-db`는 자체 볼륨을 쓰는 MariaDB이고, TLS
(`verify-full`)로 연결합니다.

```bash
git clone https://github.com/xgeekover/TaskFlow.git
cd TaskFlow
docker compose --profile fullstack up -d --wait --build   # build → TLS setup → database → api → web
docker compose --profile fullstack ps                     # api, fullstack-db and web are (healthy)
```

1. <http://localhost:8088>을 엽니다. 이 포트는 `127.0.0.1`에만 묶입니다.
2. **회원가입**을 고릅니다. 기본 관리자 계정은 없습니다. 모두 직접 가입하며, 가입하면 바로 로그인됩니다(가입 확인
   메일은 없습니다).
3. 팀 워크스페이스를 만들면(*워크스페이스 → 팀 워크스페이스 만들기*) 내가 소유자가 됩니다. 동료들에게 계정을
   만들어 달라고 한 뒤 *구성원*에서 이메일로 추가합니다.
4. 메일: 이 프로필에서 API는 같은 compose 파일의 Mailpit 컨테이너로 메일을 보냅니다. 비밀번호 재설정 메일은
   <http://localhost:8025>에서 읽을 수 있습니다. TaskFlow가 보내는 메일은 비밀번호 재설정 메일뿐입니다.
5. 새 볼륨이면 데이터베이스가 자동으로 만들어지고, API가 기동할 때 Flyway가 모든 마이그레이션을 적용합니다. 따로
   설치하는 단계는 없습니다.

데이터를 남긴 채 풀스택을 멈추려면 다음을 실행합니다.

```bash
docker compose --profile fullstack rm --stop --force -v web api fullstack-db fullstack-db-tls
```

> [!WARNING]
> 풀스택을 멈출 때 `docker compose down`을 쓰지 마세요. 개발용 `mariadb`와 `mailpit` 컨테이너까지 지웁니다.
> **git worktree**에서 compose를 돌린다면 서비스 이름을 적으세요
> (`docker compose --profile fullstack up -d --wait --build fullstack-db api web`). 그러지 않으면 개발용 MariaDB
> 컨테이너가 다시 만들어집니다([installation.md §3](docs/operations/installation.md) 참고).

**있는 그대로의 상태.** 이 프로필은 *로컬 검증용 구성*입니다. 데이터베이스 자격 증명은 `docker-compose.yml`에 적힌
고정된 공개 값입니다. 저장소에는 아직 운영 배포 정의가 없습니다. 운영에는 다음도 필요하며, **어느 것도 아직
검증하지 않았습니다**.

- HTTPS 앞단(`prod` 프로필에서는 쿠키가 늘 `Secure`입니다. 로컬 스택이 되는 것은 브라우저가 `localhost`를 안전한
  출처로 보기 때문입니다)
- SPF와 DKIM을 갖춘 실제 SMTP 서버
- 데이터베이스 TLS용 운영 CA
- Linux 호스트

전체 절차, 점검, 알려진 한계는 [installation.md](docs/operations/installation.md)와
[operations.md](docs/operations/operations.md)에 있습니다.

**운영에 꼭 필요한 변수.** `prod` 프로필에서 다음 13개 변수에는 기본값이 없습니다. 하나라도 없거나 비어 있으면 API는
빠진 변수의 이름을 알리고 기동을 거부합니다.

| 변수 | 운영 값 |
|---|---|
| `TASKFLOW_DB_HOST`, `TASKFLOW_DB_PORT`, `TASKFLOW_DB_NAME` | 데이터베이스 호스트(인증서에 있는 이름과 같아야 함), 포트, 데이터베이스 이름 |
| `TASKFLOW_DB_USERNAME`, `TASKFLOW_DB_PASSWORD` | 길고 무작위인 비밀번호를 쓰는 애플리케이션 계정. 비밀 저장소에서 주입 |
| `TASKFLOW_DB_SSL_MODE`, `TASKFLOW_DB_SSL_CA` | `verify-full`(`verify-full`과 `verify-ca`만 허용)과, API 컨테이너에 읽기 전용으로 마운트한 CA 인증서(PEM)의 경로 |
| `TASKFLOW_MAIL_HOST`, `TASKFLOW_MAIL_PORT`, `TASKFLOW_MAIL_FROM` | SMTP 서버, 그 포트(예: 587), SPF와 DKIM을 갖춘 도메인의 보내는 사람 주소 |
| `TASKFLOW_APP_BASE_URL` | 사용자가 여는 `https://…` 주소(비밀번호 재설정 메일의 링크에 쓰임) |
| `TASKFLOW_STORAGE_DIR` | 첨부 파일을 둘, 백업되는 영구 볼륨 |
| `TASKFLOW_TRUSTED_PROXIES` | API 앞에 있는 nginx의 주소를 CIDR로, 되도록 `/32`([operations.md §6](docs/operations/operations.md) 참고) |

### 개발 환경 설정

저장소 루트에서 다음을 실행합니다.

```bash
docker compose up -d --wait            # MariaDB 12.3 (127.0.0.1:3306) and Mailpit (SMTP 1025, web UI 8025)

cd apps/api
./gradlew bootRun                      # API on http://localhost:8090, using the compose database `taskflow`
# or, without the compose database:
./gradlew bootTestRun                  # API on :8090 with a throwaway Testcontainers MariaDB (needs Docker only)

cd apps/web                            # in a second terminal
npm ci
npm run dev                            # http://localhost:5173, /api is proxied to :8090
```

- <http://localhost:5173>을 열고 계정을 만듭니다. 앱이 보내는 메일(비밀번호 재설정)은 Mailpit
  <http://localhost:8025>에서 읽을 수 있습니다.
- `bootTestRun`은 JVM이 끝날 때 데이터베이스 컨테이너를 지우므로, 다시 시작하면 데이터가 남아 있지 않습니다.
- `npm run dev`, `build`, `lint`, `typecheck`, `test`는 먼저 `gen:api`를 돌려 `contracts/openapi.yaml`에서
  TypeScript API 타입을 `apps/web/src/api/generated/`에 만듭니다(커밋하지 않음).
- 돌고 있는 API의 헬스 체크: <http://localhost:8090/actuator/health>(데이터베이스 포함).
- `docker compose down`은 MariaDB와 Mailpit 컨테이너를 멈추고 지웁니다. 데이터베이스 볼륨은 남습니다.

### 환경 설정

템플릿 [`deploy/env/taskflow.env.example`](deploy/env/taskflow.env.example)에 모든 변수가 설명돼 있습니다. 거기 적힌
값은 로컬 개발 전용 공개 값입니다. `.env` 파일이 없으면 compose와 API는 같은 개발 기본값을 씁니다.

```bash
cp deploy/env/taskflow.env.example .env   # then change only what you need; never commit .env
```

- Docker Compose는 저장소 루트의 `.env`를 읽어 `docker-compose.yml`의 `${VAR}` 자리를 채웁니다.
- API는 `.env`를 **읽지 않습니다**. `./gradlew bootRun`에 줄 변수는 셸의 환경 변수로 넘기세요.
- 데이터베이스 이름, 사용자, 비밀번호는 데이터베이스 볼륨을 처음 초기화할 때만 적용됩니다. 나중에 바꿔도 이미 있는
  데이터베이스는 바뀌지 않습니다.

| 변수 | 개발 기본값 | 뜻 |
|---|---|---|
| `SERVER_PORT` | `8090` | API 포트 |
| `TASKFLOW_DB_HOST` / `TASKFLOW_DB_PORT` / `TASKFLOW_DB_NAME` | `localhost` / `3306` / `taskflow` | 데이터베이스. `TASKFLOW_DB_PORT`는 compose가 여는 호스트 포트이기도 함 |
| `TASKFLOW_DB_USERNAME` / `TASKFLOW_DB_PASSWORD` | `taskflow` / 로컬 개발용 값 | 애플리케이션 데이터베이스 계정 |
| `TASKFLOW_APP_BASE_URL` | `http://localhost:5173` | 비밀번호 재설정 링크에 쓰는 주소 |
| `TASKFLOW_MAIL_HOST` / `TASKFLOW_MAIL_PORT` / `TASKFLOW_MAIL_FROM` | `localhost` / `1025` / `no-reply@taskflow.local` | SMTP 서버(개발에서는 Mailpit) |
| `TASKFLOW_SESSION_TIMEOUT` | `60m` | 활동이 없을 때 로그아웃되기까지의 시간 |
| `TASKFLOW_COOKIE_SECURE` | `false` | `Secure` 쿠키(`prod` 프로필은 늘 `Secure`) |
| `TASKFLOW_STORAGE_DIR` | `./data/attachments` | 첨부 파일 저장소(웹 루트 밖) |
| `TASKFLOW_ATTACHMENT_MAX_FILE_SIZE` | `20MB` | 업로드 한 번에 올릴 수 있는 파일 하나의 최대 크기 |
| `TASKFLOW_ATTACHMENT_WORKSPACE_QUOTA` | `2GB` (2 GiB) | 워크스페이스마다 업무 첨부 파일과 위키 파일이 함께 쓰는 저장 용량 |

레이트 리밋, 마감 알림 작업, 고아 파일 정리, 세션 테이블은 [operations.md](docs/operations/operations.md)에 설명돼
있습니다.

**포트**

| 서비스 | 포트 | 메모 |
|---|---|---|
| API (Spring Boot) | 8090 | `SERVER_PORT` |
| 웹 개발 서버 (Vite) | 5173 | `/api`를 8090으로 프록시 |
| MariaDB (compose) | 3306 | `127.0.0.1`에 묶임. `TASKFLOW_DB_PORT`로 바꿈 |
| Mailpit SMTP / 웹 UI | 1025 / 8025 | `127.0.0.1`에 묶임. SMTP 포트는 `TASKFLOW_MAIL_PORT`로 바꿈 |
| 웹 (compose 풀스택, nginx) | 8088 | `127.0.0.1`에 묶임. 이 프로필에서는 API 포트를 열지 않음 |
| E2E API / E2E Vite | 8091 / 5174 | `npm run e2e`가 띄우고 내림. 데이터베이스는 `taskflow_e2e` |
| E2E `vite preview` | 4175 | `npm run e2e:preview`, `e2e:render`, `readme:gifs`가 씀 |

### 업그레이드와 백업

업그레이드하기 전에는 늘 백업하세요. [backup-recovery.md](docs/operations/backup-recovery.md)에 데이터베이스
덤프(`mariadb-dump`), 첨부 파일 묶음(`tar`), 복원, 복원 확인 방법이 있습니다. 업그레이드 단계는
[operations.md §10](docs/operations/operations.md)에 있습니다.

1. 데이터베이스와 첨부 파일을 백업합니다.
2. 새 버전을 빌드해 띄웁니다: `docker compose --profile fullstack up -d --wait --build`.
3. API가 기동할 때 Flyway가 새 마이그레이션만 적용합니다.
4. API 로그를 확인하고 로그인해 봅니다.

Flyway에는 되돌리기가 없습니다. 이전 버전으로 돌아가려면 백업을 **빈** 데이터베이스에 복원하고 이전 이미지 태그를
띄웁니다. 새 마이그레이션이 들어간 업그레이드와 그 되돌리기는 아직 처음부터 끝까지 검증하지 않았습니다.

> [!CAUTION]
> **마이그레이션 V11(다단계 업무 / WBS)은 되돌릴 수 없습니다.** 예전 한 단계 계층의 컬럼과 제약을 없애고, 기존
> 상위 업무마다 시작일과 마감일을 하위 업무의 범위로 한 번 덮어씁니다. V11이 들어간 버전을 기존 데이터베이스에
> 돌리기 전에 **덤프를 받으세요**. 서버 데이터베이스뿐 아니라 예전 로컬 개발 데이터베이스 `taskflow`도 마찬가지입니다.
> `./gradlew bootRun`이 기동할 때 남은 마이그레이션을 적용하기 때문입니다. 새로 만든 빈 데이터베이스는 해당하지
> 않습니다.

## 사용 설명서

### 시작하기

- **회원가입**(`/register`): 이메일, 표시 이름, 비밀번호, 계정 언어를 입력합니다. 비밀번호는 8~64자, UTF-8 기준
  72바이트 이하(한글은 한 글자에 3바이트)여야 하고 이메일과 달라야 합니다. 가입하면 바로 로그인되며 확인 메일은
  없습니다.
- 새 계정마다 **개인 워크스페이스**와 기본 프로젝트 *내 할 일*, 그리고 상태 할 일·진행 중·완료·취소가 생깁니다.
- **로그인**(`/login`): 이메일과 비밀번호로 로그인합니다. 60분 동안 활동이 없으면(설정 가능) 로그아웃되고 다시
  로그인하라는 안내가 나옵니다.
- **비밀번호를 잊으셨나요?**(`/password-reset`)는 등록된 주소라면 그 이메일로 재설정 링크를 보냅니다. 페이지는 늘 같은
  문구를 보여 주므로 계정이 있는지 드러나지 않습니다. 링크는 30분 동안 한 번만 쓸 수 있습니다. 새 비밀번호를 정하면
  모든 기기에서 로그아웃됩니다.
- 로그인, 가입, 비밀번호 재설정 요청에는 횟수 제한이 있습니다. 너무 많이 시도하면 한동안 거부됩니다.

### 워크스페이스, 구성원, 역할과 팀

| 워크스페이스 역할 | 할 수 있는 일 |
|---|---|
| **소유자** | 관리자가 하는 모든 일. 그 밖에 다른 사람을 소유자로 만들고, 소유자의 역할을 바꾸고, 소유자를 제거합니다. 팀 워크스페이스에는 소유자가 늘 한 명 이상 있습니다 |
| **관리자** | 워크스페이스 이름 바꾸기, 구성원 추가·제거, 구성원과 관리자 사이의 역할 전환, 팀 관리. 관리자는 워크스페이스의 모든 프로젝트에서 저절로 프로젝트 관리자 권한을 가집니다 |
| **구성원** | 워크스페이스와 그 구성원 보기, 프로젝트 만들기, 위키 쓰기 |

- **개인 워크스페이스**는 나만의 것입니다. 구성원이나 팀을 둘 수 없습니다.
- 구성원은 이미 있는 계정의 이메일로 추가합니다(*구성원 추가*). 구성원을 제거하면 그 워크스페이스의 모든
  프로젝트에서 담당이 해제되고 참여자, 프로젝트 구성원, 팀에서 빠집니다. 구성원은 워크스페이스에서 *탈퇴*할 수
  있지만, 프로젝트 소유자라면 먼저 그 프로젝트를 다른 관리자에게 넘겨야 합니다.
- **팀**(워크스페이스 관리 페이지에 있음)은 워크스페이스 구성원의 묶음입니다. 팀 자체로는 접근 권한이 생기지
  않습니다. 프로젝트 구성원 화면의 *팀에서 추가*로 팀 전체를 한 번에 추가합니다.

### 프로젝트와 프로젝트 역할

| 프로젝트 역할 | 할 수 있는 일 |
|---|---|
| **관리자** | 프로젝트와 그 설정·구성원·워크플로·사용자 정의 필드·마일스톤 편집, 소유권 이전, 프로젝트 보관과 복원, 그리고 구성원이 하는 모든 일 |
| **구성원** | 업무 만들기와 편집(상태, 날짜, 담당자, 참여자, 필드 값, 상위 업무), 업무 보관과 복원, 의존 관계 관리, 업무를 마일스톤에 연결, 댓글, 파일 첨부 |
| **열람자** | 모든 것을 읽고 댓글 쓰기(자기 댓글에 파일 첨부 포함) |

- 워크스페이스 소유자와 관리자는 구성원이 아니어도 워크스페이스의 모든 프로젝트를 관리합니다. 담당자는 프로젝트
  구성원만 될 수 있고, 업무를 배정받을 수 있는 것은 관리자와 구성원뿐입니다.
- 프로젝트 구성원이 아닌 워크스페이스 구성원은 그 프로젝트를 볼 수 없습니다.
- 프로젝트 소유자는 늘 관리자이며 제거할 수 없습니다. 소유권은 *설정 → 소유권 이전*에서 다른 관리자에게 넘깁니다.
- **프로젝트 보관**은 프로젝트와 그 모든 업무를 읽기 전용으로 만들고 기본 목록과 대시보드에서 뺍니다. 언제든 복원할
  수 있습니다. 프로젝트, 업무, 워크스페이스는 지우지 않습니다.

### 업무

- **필드:** 제목(200자까지), 설명(20,000자까지), 상태, 우선순위(없음, 낮음, 보통, 높음, 긴급), 담당자 한 명,
  50명까지의 참여자(참여자가 돼도 접근 권한은 생기지 않음), 시작일, 마감일, 상위 업무, 프로젝트의 사용자 정의 필드.
- **상태:** 상태마다 분류가 있습니다: 시작 전, 진행 중, 완료, 취소. 업무가 끝났는지는 분류로만 정합니다. 완료는 끝난
  것이고, 취소는 닫혔지만 완료는 아닙니다. 지연과 마감 임박에서는 완료·취소 업무를 뺍니다.
- **사용자 정의 필드:** 텍스트, 숫자, 날짜, 날짜와 시각, 예/아니요, 단일 선택, 다중 선택, 사용자. 필드를 필수로 할 수
  있고, 만든 뒤에는 키와 유형을 바꿀 수 없으며, 쓰지 않는 필드는 지우지 않고 보관합니다. 프로젝트마다 활성 필드는
  50개까지입니다.
- **댓글:** 일반 텍스트 10,000자까지, 답글은 한 단계까지. 댓글은 작성자만 고칠 수 있습니다. 작성자나 프로젝트
  관리자가 지울 수 있고, 지워도 답글은 남습니다.
- **첨부 파일:** 파일 하나 20 MB까지, 업무마다 100개까지(댓글 첨부 포함), 댓글마다 10개까지. 허용 형식은 이미지(PNG,
  JPEG, GIF, WebP), PDF, TXT, CSV, DOCX, XLSX, PPTX, ZIP입니다. 형식은 파일 내용으로 판별하며 확장자가 맞아야 합니다.
  이미지는 미리 볼 수 있고 모든 파일은 내려받을 수 있습니다. 워크스페이스의 첨부 파일은 저장 용량 한도(기본
  2 GiB)를 함께 씁니다.
- **활동 이력:** *활동 이력* 탭에 변경마다 누가 언제 했는지 나옵니다. 상태, 날짜, 필드, 첨부 파일, 의존 관계의 변경
  같은 것입니다.
- **보관 / 복원:** 보관한 업무는 읽기 전용이 되고 리스트, 보드, 대시보드에서 숨습니다. 보관하면 활성 하위 업무도
  함께 보관되고, 복원하면 함께 돌아옵니다.
- **충돌:** 다른 사람이 같은 항목을 먼저 저장했으면 아무것도 덮어쓰지 않습니다. *다른 곳에서 먼저 변경되었습니다*
  대화상자가 최신 내용을 불러오고, *내 변경 다시 적용* 또는 *버리기*를 고르게 합니다.

### 뷰

| 뷰 | 위치 | 보여 주는 것 |
|---|---|---|
| 업무 리스트 | 프로젝트 → *업무 리스트* | 트리(WBS 코드 포함) 또는 평평한 목록. 필터, 정렬, 사용자 정의 필드 열, 페이지 |
| 칸반 보드 | 프로젝트 → *칸반 보드* | 상태마다 열 하나. 카드를 끌거나 *상태 변경*을 씀. 업무를 2,000개까지 보여 주고, 열의 개수는 실제 전체 개수 |
| 타임라인 | 프로젝트 → *타임라인* | 일 / 주 척도, 의존 관계, 마일스톤, 요약 막대가 있는 간트 차트. 업무를 2,000개까지 보여 줌 |
| 마일스톤 | 프로젝트 → *마일스톤* | 마감일 순으로 놓인 마일스톤과 상태(진행 중 / 완료), 진행률, 연결된 업무 |
| 내 업무 | 내비게이션 → *내 업무* | 모든 프로젝트에서 나에게 배정된 업무 |
| 대시보드 | 내비게이션 → *대시보드* | 모든 프로젝트에 걸친 내 업무 개수, 지연 업무, 마감 임박 업무, 프로젝트 진행률 |
| 프로젝트 개요 | 프로젝트 → *개요* | 프로젝트 요약, *상태별 업무*, *담당자별 업무* |

보드나 타임라인의 업무가 2,000개를 넘으면 그렇다고 알리고, 모든 업무를 페이지로 넘겨 볼 수 있는 업무 리스트로
안내합니다.

### 작업 분해 구조 (WBS)

- 업무는 **5단계**까지의 트리를 이룹니다. 5단계 업무에는 하위 업무를 둘 수 없습니다. 업무 하나의 하위 업무는
  200개까지(보관된 것 포함)이고, 최상위 업무 하나의 트리에는 보관되지 않은 업무가 2,000개까지(최상위 업무와 그 아래
  1,999개까지) 들어갑니다.
- **WBS 코드**(`1`, `1.1`, `1.1.1` …)는 트리 순서를 따르며 업무를 옮기면 다시 매겨집니다. 직접 고칠 수는 없습니다.
- **요약 업무**는 보관되지 않은 하위 업무가 있는 업무입니다. 시작일은 하위 업무 중 가장 이른 날짜, 마감일은 가장
  늦은 날짜입니다. 이 날짜는 읽기 전용이며 하위 업무가 바뀌면 함께 바뀝니다.
- 요약 업무의 **진척**은 취소되지 않은 잎 업무 가운데 완료된 잎 업무의 비율입니다. 요약 업무의 **상태**는 여전히
  직접 정합니다.
- 트리 배치에서 **업무 옮기기**: 행 메뉴(Shift+F10 또는 행의 메뉴 단추), Alt+Shift+화살표 키, 또는 행을 다른 행의
  앞·안·뒤로 끌기. 5단계보다 깊어지거나 자기 하위 업무 아래로 들어가는 이동은 이유와 함께 거부됩니다. 필터 때문에
  형제 일부가 숨어 있으면 필터를 지운 뒤 옮기세요.
- 잎 업무가 요약 업무가 되면(예: 다른 업무를 그 아래로 들여쓰면) 날짜가 하위 업무의 범위로 바뀝니다. 그럴 때
  리스트가 알려 줍니다.
- 리스트, 보드, 타임라인의 **필터**: *최상위 업무*는 업무 하나와 그 하위 업무를 보여 주고, *잎 업무만*은 요약
  업무를 숨깁니다.
- 트리는 앞부분 2,000개 업무까지만 보여 줍니다. 더 큰 프로젝트에서는 *최상위 업무* 같은 필터로 범위를 좁히세요.

### 간트 타임라인, 의존 관계와 마일스톤

- 막대를 마우스로 **옮기고 길이를 바꾸거나**, 업무를 골라 Enter를 눌러 일정 변경 대화상자에서 날짜를 입력합니다.
  날짜를 지우면 그 날짜가 없어집니다.
- **의존 관계**는 한 프로젝트 안의 완료-시작(FS) 관계이며, 순환이 없고 업무마다 100개까지(선행과 후행 합계)입니다.
  선행 업무는 업무 페이지의 *의존 관계*에서 추가합니다. 의존 관계와 어긋나는 날짜도 저장되고 *일정 충돌*로
  표시됩니다. TaskFlow는 일정을 자동으로 다시 잡지 않습니다.
- **요약 막대**는 끌 수 없습니다. 대신 하위 업무의 날짜를 바꾸세요. 요약을 접거나 펼쳐 하위 업무를 숨기거나
  보이게 합니다.
- **마일스톤**(관리자가 *마일스톤*에서 만듦)에는 이름, 설명, 마감일, 상태(진행 중 또는 완료)가 있습니다. 업무
  하나는 마일스톤 하나에만 속할 수 있습니다. 마일스톤 진행률은 연결된 업무 중 보관되지 않은 것으로 계산합니다.
  프로젝트마다 활성 마일스톤은 500개까지이며, 타임라인의 목표일에 나타납니다.

### 알림

- 알림 종류: 나에게 배정된 업무, 내 업무의 댓글, 내 댓글의 답글, 내 업무의 마감 임박(3일 안), 내 업무의 지연. 내가 한
  동작은 나에게 알리지 않습니다.
- 앱은 탭이 보이는 동안 60초마다 새 알림을 확인합니다. 알림은 앱 안에만 있습니다. TaskFlow는 메일이나 푸시 알림을
  보내지 않습니다.
- 마감 임박·지연 알림은 백그라운드 작업이 15분마다 만듭니다.

### 위키

- **워크스페이스마다 위키 하나**(개인 워크스페이스 포함). 구성원은 누구나 페이지를 읽고, 만들고, 이름을 바꾸고,
  옮기고, 편집하고, 파일을 올릴 수 있습니다.
- **페이지 트리:** *새 페이지*, 제목 필터, 페이지마다 동작 메뉴(*하위 페이지 추가*, *이름 바꾸기*, *이동…*,
  *휴지통으로*). 트리에서 페이지를 끌거나 Alt+Shift+화살표 키로 옮길 수도 있습니다. 페이지는 10단계 깊이까지,
  워크스페이스마다 2,000개까지(휴지통의 페이지 포함) 둘 수 있습니다.
  - 페이지 옆 화살표를 누르면 하위 페이지를 접거나 폅니다. 페이지는 제목을 누를 때만 열립니다. 행마다 있는 **+**는
    그 자리에 하위 페이지를 만들고, 트리 머리의 *모두 펼치기*·*모두 접기*는 모든 가지를 펴거나 접습니다(제목 필터
    중에도). **+**와 **…**은 행에 마우스를 올렸을 때, 열린 페이지, 터치 화면에서 보입니다.
  - **접기:** *페이지 트리 패널* 단추는 패널 전체를 얇은 막대로 접고(좁은 화면에서는 한 줄), *제목 필터* 단추는 검색
    상자를 숨기며(숨기면 필터가 지워집니다), 페이지의 **파일** 제목 옆 *파일 목록* 단추는 목록을 숨깁니다(파일 수는
    그대로 보입니다). 셋 다 이 브라우저가 기억합니다.
  - 트리의 키(화살표, Home, End, Enter, Shift+F10, Alt+Shift+화살표)는 화면 읽기 프로그램에 안내되고 [키보드
    단축키](#키보드-단축키)에 있습니다. 트리 화면에 키 안내 글은 더 이상 보이지 않습니다.
- **편집기:** 문단, 제목 1~6(도구 모음에는 1~3), 굵게, 기울임, 밑줄, 취소선, 인라인 코드, 코드 블록(구문 강조 없음),
  인용, 중첩되는 글머리 목록과 번호 목록, 가로줄, 링크, 표(머리 행, 행·열 추가와 삭제, 셀 병합과 나누기), 본문 안
  이미지. Markdown 방식 입력: `# `…`###### `, `- `, `* `, `1. `, `> `, ```` ``` ````, `---`, `**bold**`, `*italic*`,
  `` `code` ``, `~~strike~~`.
- **저장**은 직접 합니다: *저장* 또는 Ctrl+S(⌘S). 다른 사람이 먼저 저장했으면 내 초안은 편집기에 남고, *최신
  불러오기* 또는 *내 초안 복사*를 고를 수 있습니다.
- **표 붙여넣기:** Excel, Google Sheets, Word, 웹 페이지에서 복사한 표는 병합 셀과 (있으면) 머리글 셀을 지키지만
  색과 글꼴은 잃습니다. 탭으로 구분한 일반 텍스트도 표가 됩니다.
  - 머리글 셀이 없는 표(Excel과 Google Sheets는 머리글 셀 없이 복사합니다)나 탭으로 구분한 텍스트를 붙여넣어
    **새 표**가 생기면 첫 행이 **머리 행**이 됩니다. 그래서 *Markdown 원문*은 그 표를 단순하게 바꾸지 않고 보여
    줍니다(병합 셀이나 밑줄처럼 Markdown이 담지 못하는 서식은 여전히 단순해집니다). *머리 행 켜기·끄기*로 첫 행을
    보통 행으로 만들 수 있습니다. 위키 안에서 복사한 표는 복사한 그대로 붙습니다. 기존 표 안에 붙여넣으면
    머리 행이 새로 생기지 않고, 붙인 셀이 덮은 셀을 바꿉니다(머리글 셀 포함).
  - 표가 500행, 50열, 10,000셀보다 커지는 붙여넣기는 거부됩니다.
  - Ctrl+Shift+V(⇧⌘V)는 일반 텍스트로 붙여넣습니다.
- **Markdown 원문**은 서식 편집기와 페이지의 Markdown(GFM) 사이를 오갑니다. 병합 셀이나 밑줄처럼 Markdown이 담지
  못하는 서식은 전환할 때 목록으로 알리고 단순하게 바꿉니다. 서식 편집기로 돌아온 뒤 되돌리기 한 번이면 원래대로
  돌아옵니다.
- **파일:** *파일 올리기*, 끌어 놓기, 붙여넣기로 한 번에 10개까지, 페이지마다 100개까지 올립니다. 파일 하나는
  20 MB까지이고 형식은 업무 첨부 파일과 같으며, 위키 파일은 워크스페이스 저장 용량을 함께 씁니다. 파일은 올린
  사람이나 관리자·소유자가 지울 수 있습니다. 지운 파일로 가는 링크는 더는 열리지 않습니다.
- **휴지통:** 페이지와 그 모든 하위 페이지는 함께 휴지통으로 갑니다. 페이지를 만든 사람이나 관리자·소유자가 휴지통으로
  보낼 수 있습니다. 묶음을 보낸 사람이나 관리자·소유자가 *복원*할 수 있습니다. *영구 삭제*는 관리자·소유자만 할 수
  있습니다. 복원한 묶음은 예전 상위 페이지가 남아 있고 깊이 한도가 허락하면 그 아래로, 아니면 최상위의 맨 끝으로
  돌아갑니다.
- **페이지당 한도:** 내용 1 MiB. 목록과 인용은 32단계까지 겹칠 수 있고, 표는 500행, 50열, 10,000셀까지, 페이지
  하나는 요소 100,000개까지입니다. 편집기는 크기 한도의 90 %에서 경고합니다.

### 설정

*설정*(`/settings`, 사용자 메뉴에서는 *계정 및 언어 설정*)은 네 부분으로 되어 있습니다.

- **프로필:** 표시 이름(50자까지)과 시간대. 시간대는 날짜와 시각을 보여 줄 때, 그리고 무엇이 지연·마감 임박인지 정할
  때 씁니다. 이메일 주소는 바꿀 수 없습니다.
- **언어:** *화면 언어*. 바꾸면 바로 적용되고 계정에 저장됩니다.
- **비밀번호 변경:** 현재 비밀번호를 묻습니다. 바꾸면 이 브라우저를 뺀 다른 모든 기기에서 로그아웃됩니다.
- **로그아웃.**

**테마**(다크, 라이트, 시스템)는 머리글과 로그인 페이지에 있습니다. 고른 값은 이 브라우저에만 저장되고, 기본값은
다크입니다.

## 키보드 단축키

Mac에서는 위키 편집기의 Ctrl이 ⌘이고, Alt는 어디서나 ⌥ Option입니다. 모든 페이지에서 첫 Tab은 *본문으로
건너뛰기*로 갑니다.

| 위치 | 키 | 동작 |
|---|---|---|
| 업무 리스트, 트리 배치 | ↑ / ↓ | 행 사이 이동 |
| | → / ← | 펼치기 / 접기 |
| | Enter | 업무 열기 |
| | Home / End | 첫 행 / 마지막 행 |
| | Shift+F10 | 행 메뉴(하위 업무 추가, 옮기기) |
| | Alt+Shift+→ / Alt+Shift+← | 업무 들여쓰기 / 내어쓰기 |
| | Alt+Shift+↑ / Alt+Shift+↓ | 형제 안에서 업무 옮기기 |
| 타임라인 | ↑ / ↓ | 업무 사이 이동(차트가 그 막대로 스크롤) |
| | Enter | 일정 변경 대화상자 열기(요약 업무에서는 요약 정보) |
| | Page Up / Page Down | 한 화면씩 이동 |
| | Home / End | 첫 업무 / 마지막 업무 |
| | 요약 업무에서 → / ← | 펼치기 또는 첫 하위 업무로 / 접기 또는 상위 업무로 |
| 위키 트리 | 화살표 키 | 옮겨 다니기(→ / ← 는 펼치기·접기) |
| | Enter | 페이지 열기 |
| | Alt+Shift+화살표 키 | 페이지 옮기기 |
| | Shift+F10 | 페이지 동작 메뉴 |
| 위키 제목 입력란(새 페이지, 이름 바꾸기) | Enter / Esc | 저장 / 취소 |
| 위키 편집기 | Ctrl+S | 저장 |
| | Ctrl+B / Ctrl+I / Ctrl+U | 굵게 / 기울임 / 밑줄 |
| | Ctrl+Shift+S | 취소선 |
| | Ctrl+E | 인라인 코드 |
| | Ctrl+Alt+0 / 1 / 2 / 3 | 보통 글 / 제목 1 / 2 / 3 |
| | Ctrl+Shift+8 / Ctrl+Shift+7 | 글머리 목록 / 번호 목록 |
| | Ctrl+Shift+B | 인용 |
| | Ctrl+Alt+C | 코드 블록 |
| | Ctrl+K | 링크 |
| | Ctrl+Z / Ctrl+Shift+Z | 되돌리기 / 다시 실행 |
| | Ctrl+Shift+V | 일반 텍스트로 붙여넣기 |
| 위키 편집기 도구 모음 | ← / →, Home / End | 도구 모음 단추 사이 이동 |
| 내 할 일 상자 | Enter | 할 일 추가 |

## 개발

### 저장소 구성

```text
TaskFlow/
├── apps/
│   ├── api/                     # Backend (Spring Boot, Gradle wrapper)
│   └── web/                     # Frontend (React + Vite)
│       └── e2e/                 # Playwright E2E suite; e2e/render and e2e/readme are separate records
├── contracts/openapi.yaml       # API contract (the source of truth)
├── database/seed/               # Representative-scale seed data and its check SQL
├── deploy/
│   ├── docker/mariadb/conf.d/   # MariaDB server settings (charset, collation, time zone)
│   ├── docker/web/              # nginx configuration of the web image
│   ├── docker/fullstack/        # Full stack profile: DB TLS setup, E2E overlay
│   └── env/taskflow.env.example # Environment variable template
├── docs/                        # Requirements, architecture and ADRs, database, API, development, operations
│   └── images/readme/           # The GIFs in this README
├── .github/workflows/ci.yml     # CI
├── docker-compose.yml           # Development MariaDB + Mailpit, and the fullstack profile
├── CLAUDE.md                    # Development guidelines
└── CONTRIBUTING.md
```

### 빌드, 테스트, 린트

| 목적 | 명령 |
|---|---|
| 모든 테스트를 포함한 백엔드 빌드(단위, Testcontainers 통합, 마이그레이션, ArchUnit, 계약 드리프트) | `cd apps/api && ./gradlew build` (Docker가 돌고 있어야 함) |
| 백엔드 테스트만 | `cd apps/api && ./gradlew test` |
| 백엔드 성능 기록(`build`에 들어가지 않고 CI 게이트도 아님) | `cd apps/api && ./gradlew perfTest` |
| 프런트엔드 의존성 | `cd apps/web && npm ci` |
| 린트, 타입 검사, 단위 테스트, 빌드 | `npm run lint` · `npm run typecheck` · `npm run test` · `npm run build` |
| OpenAPI 린트 | `REDOCLY_TELEMETRY=off npx --yes @redocly/cli@2.71.0 lint contracts/openapi.yaml` |
| 실제 스택 E2E(한국어와 영어) | `docker compose up -d --wait` 다음에 `cd apps/web && npm run e2e` |
| 운영 빌드 대상 E2E | `cd apps/web && npm run e2e:preview` |
| 실행 사이에 E2E API를 띄워 두기 | `cd apps/web && npm run e2e:api` (다른 터미널에서) |
| 대량 렌더 기록(게이트 아님) | `cd apps/web && npm run e2e:render` |

- 첫 E2E 실행 전에 `npx playwright install chromium`으로 브라우저를 한 번 설치합니다.
- E2E 스택은 전용 포트(API 8091, Vite 5174)와, 기동할 때마다 다시 만드는 전용 데이터베이스 `taskflow_e2e`를 씁니다.
  개발 데이터베이스 `taskflow`는 건드리지 않습니다.
- E2E 묶음은 모든 흐름을 한국어(다크 테마)와 영어(라이트 테마)로 돌리며 axe 접근성 검사를 합니다.
- 기여하기 전에 [CONTRIBUTING.md](CONTRIBUTING.md)와 [CLAUDE.md](CLAUDE.md)(코딩·보안 규칙)를 읽어 주세요.

### 지속적 통합

[`.github/workflows/ci.yml`](.github/workflows/ci.yml)은 `main`에 push할 때마다, 풀 리퀘스트에서, 그리고 직접
실행을 요청할 때 돕니다. 잡은 다섯 개입니다.

| 잡 | 하는 일 |
|---|---|
| `web` | `npm ci`, 린트, 타입 검사, 단위 테스트, 빌드, `npm audit`(런타임 의존성에 high 발견이 있으면 실패) |
| `api` | Testcontainers로 `./gradlew build`, 그리고 Java 의존성의 OSV-Scanner 검사 |
| `contract` | `contracts/openapi.yaml`의 Redocly CLI 린트 |
| `e2e` | compose MariaDB와 Mailpit, :8091의 API jar(데이터베이스 `taskflow_e2e`), :5174의 Vite, 한국어·영어 Playwright |
| `image` | API와 웹 이미지의 `docker build`(레지스트리 로그인·push 없음) |

### README GIF 다시 만들기

`docs/images/readme/`의 GIF는 캡처 스크립트(`apps/web/e2e/readme/*.capture.ts`)로 만듭니다.

```bash
docker compose up -d --wait            # the E2E API uses the compose MariaDB
cd apps/web
npm run readme:gifs                    # record all 14 GIFs
npm run readme:gifs -- -g "08-"        # record one again (arguments after -- go to playwright test)
```

- 스크립트는 웹 앱을 빌드하고, 8091에 E2E API(`taskflow_e2e`를 다시 만듦)를, 4175에 `vite preview`를 띄웁니다. 가상의
  데모 데이터를 넣고 장면마다 Chromium 1280×800으로 녹화합니다. 끝나면 `taskflow_e2e`를 빈 상태로 다시 만듭니다.
- 한 번의 실행에서 모든 장면이 같은 데모 데이터를 함께 씁니다. 그래서 장면 하나만 다시 녹화하면 전체 실행 때와 다른
  데이터(예: 다른 WBS 코드)가 보일 수 있습니다. GIF를 서로 맞추려면 전부 다시 녹화하세요.
- E2E 스택에서만 돌고 개발 데이터베이스는 건드리지 않습니다. `e2e:render`처럼 테스트 게이트가 아니라 기록이며,
  `npm run e2e`에는 들어가지 않습니다.
- GIF 인코더(`apps/web/e2e/readme/gif.ts`)는 Node 내장 모듈만 씁니다. ffmpeg나 ImageMagick은 필요 없습니다.

### API

- `/api/v1` 아래의 REST, 계약 우선. [`contracts/openapi.yaml`](contracts/openapi.yaml)(OpenAPI 3.1)이 정본이고,
  백엔드 테스트가 구현을 계약과 대조합니다.
- 오류는 RFC 9457(`application/problem+json`)을 따르며 `code`, `fieldErrors`, `traceId`를 담습니다. 수정할 수 있는
  리소스는 낙관적 잠금에 `version`을 씁니다(409 `VERSION_CONFLICT`).
- 규약, 오류 코드, 한도는 [docs/api/README.md](docs/api/README.md)에 설명돼 있습니다.

## 문서

| 문서 | 내용 |
|---|---|
| [docs/operations/installation.md](docs/operations/installation.md) | 설치: 풀스택 첫 기동, 신규 설치 점검, 운영 변수 |
| [docs/operations/operations.md](docs/operations/operations.md) | 운영: 로그, DB TLS, 레이트 리밋, 신뢰하는 프록시, 첨부 파일, 세션, 업그레이드, 알려진 한계 |
| [docs/operations/backup-recovery.md](docs/operations/backup-recovery.md) | 백업과 복원: 덤프, 첨부 파일, 복원, 검증 |
| [docs/requirements/](docs/requirements/) | 요구사항, 사용자 스토리, 수용 기준 |
| [docs/architecture/](docs/architecture/) | 아키텍처 개요와 ADR |
| [docs/database/](docs/database/) | ERD와 스키마 명세 |
| [docs/api/README.md](docs/api/README.md) | API 규약 |
| [docs/development/decision-log.md](docs/development/decision-log.md) | 모든 교차 결정(먼저 읽을 문서) |
| [docs/development/current-status.md](docs/development/current-status.md) | 현재 상태 |
| [docs/development/testing-strategy.md](docs/development/testing-strategy.md) | 테스트 전략 |
| [docs/development/implementation-plan.md](docs/development/implementation-plan.md) | 단계, 작업, 파일 소유권 |
| [CLAUDE.md](CLAUDE.md) · [CONTRIBUTING.md](CONTRIBUTING.md) | 개발 지침과 기여 방법 |

프로젝트 문서는 대부분 한국어로 쓰여 있습니다.

## 라이선스

TaskFlow는 [MIT 라이선스](LICENSE)로 배포합니다.
