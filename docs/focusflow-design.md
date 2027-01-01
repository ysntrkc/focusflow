# FocusFlow 2 — Review of v1 and design of the rewrite

Status: draft 3 (2026-12-15). Draft 1 reviewed by Codex `gpt-6.2-astra` (v1 findings corrected,
MVP cut, re-entry features added, phases reordered); draft 2 by `gpt-6.3-astra` (timer rules
3, 5, 8, 9, 10 rewritten for cross-device pause, attendance, breaks, offline replay and overlap;
phase 1 split). Owner: Yasin. Target: `https://focusflow.ysntrkc.dev`.

FocusFlow 2 is a rewrite of `ysntrkc/focus-flow` (v1). Only the idea carries over: a task-centred
focus timer. Code, stack and data model are new.

---

## 1. Review of v1

v1 is React 19 + Express 5 + SQLite, ~6.7k lines, 25 commits, no tests. Findings, worst first.

### 1.1 Time is lost or double-counted

| # | Finding | Where |
|---|---|---|
| 1 | The countdown decrements a counter on each `setInterval` tick. Browsers throttle hidden tabs (Chrome: about once a minute after 5 min hidden), so while the tab is hidden the timer runs slow and completion and its notification fire late; it corrects only when the tab is shown again. | `src/stores/timer-store.ts` `tick` |
| 2 | A session that ends while the tab is closed or the laptop sleeps is never recorded: on return the timer is stopped at 0 "without auto-completing retroactively". | `computeSecondsRemaining` |
| 3 | Interrupted work is discarded. Pause → reset or skip records nothing, so 20 of 25 minutes count as 0. | `reset`, `skip` |
| 4 | Two open tabs or devices each run their own tick and each insert a session with a fresh UUID at zero. When both reach zero the same pomodoro is logged twice and added to the task twice (a race, not every time). | `tick` |
| 5 | Every write is fire-and-forget (`.catch(console.error)`). Offline or after the 7-day token expires, the UI shows the change and the server never gets it; the next reload drops it. | all stores |
| 6 | `tasks.total_focus_time` is a client-incremented counter (`POST /tasks/:id/focus {seconds}`), separate from the sessions. Deleting sessions does not reduce it; the two drift. | `server/routes/tasks.ts` |

### 1.2 Security

| # | Finding |
|---|---|
| 7 | Registration is open to anyone who finds the URL. |
| 8 | `JWT_SECRET` falls back to a random value per process. The deploy workflow writes one; any run without it (the Docker setup sets none) logs every user out on restart. |
| 9 | Only registration validates input. The data routes accept whatever the client sends: ids, timestamps, focus seconds. No rate limit on login. |
| 10 | One 7-day JWT, no refresh or revocation; logout only clears the cookie. |
| 11 | Only the `user_id` columns are foreign keys. `tasks.project_id`, `pomodoro_sessions.task_id` and `subtasks.task_id` are plain text: a subtask can be created under any task id, and a failed cleanup call leaves orphans. |

### 1.3 Product and UX

| # | Finding |
|---|---|
| 12 | Tasks have no start button: focus starts on the Timer page after picking a task from a dropdown (the pick persists), and focus cannot start without a task. |
| 13 | Not built for a phone: three responsive classes in the whole UI; the sidebar only collapses to 64 px. |
| 14 | No planning layer: no "today", estimates, goals or review. Tasks are a flat list. |
| 15 | Stats are period totals by project and category, completion rates and session history: no trend, no estimate vs actual, nothing about *when* focus goes well. |
| 16 | Notifications only fire while a tab is open; no service worker, no native client. |
| 17 | Three overlapping grouping axes (project, category, tags) with no guidance on which to use. |

### 1.4 Engineering

| # | Finding |
|---|---|
| 18 | No tests and no CI gate; pushing to `main` builds on the production server with `npm install`. No backups. |
| 19 | All tasks and sessions load at startup; stats run client-side with a `tasks.find` inside every session filter. |
| 20 | Docs drift: README lists `routes/tags.ts` (missing) and a global Space shortcut (it only works on the Timer page); `public/sql-wasm.wasm` (660 KB) is left over from removed sql.js. |

### 1.5 Worth keeping

Per-task timer presets, subtasks with progress, the calendar of due tasks, the completion prompt,
dark mode, keyboard start/pause, and the goal of one timer shared across devices.

---

## 2. Product

### 2.1 Vision

A general focus companion for any work that needs sustained attention: a work day, personal
projects, exam preparation, a thesis. The first test case is long research work that mixes ML
experiments, reading and writing, but nothing in the product is specific to it. It answers three
questions every day: *what do I do now*, *where did I leave off*, and *am I on track for the
deadline*.

### 2.2 Users

| User | Need |
|---|---|
| Owner (administrator) | Plan long-running work, focus, see progress, report to others |
| Invited users (students, people at work, friends) | Their own private workspace for work hours, personal study or exam preparation |
| Scripts and assistants (API token / MCP) | Report experiment runs and word counts; read and plan |

### 2.3 Principles

The product favours low friction and visible progress. Every feature
is checked against these:

1. **One action to start.** Focus starts from anywhere without a form; a task is optional and can
   be attached afterwards.
2. **Never lose time.** Every focused minute is recorded: interrupted sessions, sessions that end
   while every device sleeps, sessions run offline.
3. **Always know where you left off.** A session can end with a one-line "stopped at / next step"
   note, shown the next time that task (or the app) opens.
4. **Progress is visible, not punishing.** Weekly goals and milestone progress instead of daily
   streaks that reset to zero.
5. **One timer, every device.** The server holds the live timer; all clients show the same state
   within a second.
6. **Offline where it matters.** The timer, quick capture and task status work without a network
   on every client; other edits need a connection in the MVP.

### 2.4 Features

**MVP (phases 1–2): enough to run a working week (the owner's own week first) from the browser, phone browser included.**
Phase 1 ships the online timer, basic tasks, Today, quick capture, History, the resume note and
the return link. Everything else in this list is phase 2.

- **Focus.** One countdown with presets (25/5, 50/10, 90/20) and a per-task override. Start,
  pause, resume, +5 min, finish early, skip break, discard. A task is optional and can be attached
  afterwards; switching task mid-session splits the session into segments, so time lands on the
  right task.
  **Fullscreen focus** (added 2026-12-20): during a session, "Tam ekran" (or F) covers the
  screen with the clock in the middle, the task top-left and pause / distraction / finish (or
  skip break) bottom-right; the controls fade after 3 s without input. The desktop app uses real
  window fullscreen (`setFullscreen`), the browser the Fullscreen API, falling back to an in-page
  overlay. Esc, the exit button, leaving OS fullscreen by any other means, or the session ending
  closes it.
- **Re-entry.** An optional intent before a session; after it, a resume note and a **return link**:
  the exact place to continue (Overleaf section URL, file path, PDF page, experiment output
  folder). Both show on the task and on Today.
- **Start for 5 minutes.** A tiny-start action on any task: a 5-minute session that offers to keep
  going when it ends.
- **Quick capture.** One shortcut, one line, into the Inbox; focus continues. Works offline.
  On web and desktop, `#tag` and `@project` in the line set the task's tags and project and leave
  the title. A marker counts at the start of a word and must name an existing tag or non-archived
  project in full (spaces allowed, longest name wins; letter case and Turkish accents are
  ignored). Anything else, including a second `@project`, stays in the title. Typing a marker
  opens suggestions: arrows to move, Enter or Tab to choose, Escape to close. Nothing is created
  from a marker. An offline capture keeps its tags and project; if one is deleted before the
  upload, the task is added with the line as typed. The Inbox shows each task's project and tags.
- **Today.** A short ordered list; the first item is one action from focus. Every task shows its
  next step.
- **Close the day** (added 2026-12-24): "Günü kapat" on Today (`/?review=day`, also in the command
  palette) opens a sheet with today's focus time and finished tasks, the planned tasks still open,
  and a resume note for each. Open tasks go to tomorrow's plan unless switched off; the rest just
  stay in Tasks. Reopening it shows the earlier choices (kept per device in localStorage,
  `focusflow.dayReview`; another device infers them from tomorrow's plan), and a review that runs past midnight closes
  the day it was opened for. It adds no server state: it writes tomorrow's `day-plans` entry and the
  tasks' `resumeNote`, and leaves today's plan as it was. Nothing moves without the review, waiting
  tasks are left out, and it needs a connection. Web and desktop only for now.
- **Waiting on.** A task status with what is awaited and a follow-up date ("reviewer owes feedback on
  chapter 2 — follow up Monday"). It stays off Today until the follow-up date.
- **Tasks.** Projects, tags for the kind of work (writing, experiment, reading, coding, admin;
  v1's categories are dropped), checklist, markdown notes, link, due date, status (inbox, todo,
  doing, waiting, done, dropped).
- **History.** Sessions per day with their segments, interrupted ones included; edit, delete, add
  manually.
- **Week.** One weekly focus goal in hours with a progress bar, and a **weekly summary** as
  Markdown (hours per project and tag, tasks done, open waiting-ons, latest resume notes) to copy
  into meeting notes.
- Sound and notification at phase end on every client; responsive layout; PWA install. The
  completion sound is chosen per device in Settings (a few synthesized tones or off, volume,
  preview, flow-nudge chime on/off), kept in localStorage and not synced.
  On wide screens (≥ 1024 px) the left navigation rail and the right timer panel stay fixed at
  full height while the page scrolls; the rail collapses to icons only, and that choice is kept
  per device in localStorage.
- **Theme** (added 2026-12-20): Settings > Görünüm offers Sistem / Açık / Koyu, per device in
  localStorage (`focusflow.theme`, default Sistem = follow the OS), not synced. `public/theme-init.js`
  sets `data-theme` on `<html>` before the first paint (external file: the desktop CSP allows no
  inline script); `src/theme/theme.ts` keeps it current when the OS or the choice changes. The
  desktop main window also sets its native title-bar theme (`setTheme`, null for Sistem); the mini
  timer picks the choice up from localStorage.

**Later**

- Flow mode (count-up with a break nudge), focus rating, distraction count. (P5)
- Milestones with a deadline forecast ("behind by 6 hours"), estimates vs actuals, best-hours
  heatmap, trends. (P5)
- **Experiment runs**: a training script reports `started / finished / failed` with a name and
  metrics through an API token (`curl` or a tiny CLI); runs show on the timeline and notify on
  finish. **Writing tracker**: word-count snapshots pushed by a script running `texcount`. (P5)
- Desktop: tray / menu-bar countdown and global shortcuts (P4); idle detection ("you were away
  12 min — keep or discard?"), always-on-top mini timer, start at login, auto-update (P4b).
- Mobile (Android): ongoing notification with live countdown and actions, widget. (P6)
- **Assistants (MCP, P3):** remote MCP server as in Reprise, with OAuth sign-in so Claude and
  ChatGPT connect as connectors. Read tools first: today, tasks, sessions, the week's summary,
  resume notes. Write tools add and edit tasks, previewed before they write (P7, §3.14). API tokens
  arrive here too, for scripts.

### 2.5 Out of scope

Team task management, shared projects, billing, public sign-up, time tracking for clients.

### 2.6 Interface design (redesign, 2026-12-20)

The owner approved a UI/UX redesign on 2026-12-20; it ships in seven small PRs and changes no
behaviour on the server. Target layout:

- **Left rail:** search / command palette (`Cmd/Ctrl+K`), then two groups, *Work* (Today, Focus,
  Tasks, Inbox with a pending-count badge) and *Look back* (History, Week, Insights). Pinned to the
  bottom: Quick capture, and under it Settings, which also carries the account.
- **Command palette** (`Cmd+K` on macOS, `Ctrl+K` elsewhere, or the rail's "Ara" button; not while
  another dialog is open): one field over a list of commands (Quick capture, start focusing or
  pause/resume, close the day), pages (every rail page and Settings) and, once you type, active tasks; picking a
  task opens Focus on it (`/focus?task=…`). Matching ignores case and Turkish accents; arrows move,
  Enter runs, Esc closes.
- **"Now" panel** on the right of Today only (timer with a progress ring, task and intent, pause or
  resume, distracted, +5 min, finish or skip break, then today's focus and the weekly goal; on
  desktop Today itself no longer repeats the goal bar). Elsewhere the running timer is a small live
  pill in the rail above Quick capture (ring, time, phase, task, pause/resume; it links to Focus);
  the Focus page shows neither. Settings > Görünüm "Şimdi panelini her sayfada göster" (per
  device, `focusflow.nowPanelEverywhere`) keeps the panel on every page.
- **Clock digits** use the sans face with tabular numerals, not the mono face.
- **Settings** get their own category navigation (App: focus and breaks, appearance, language and
  region, sound; Workspace: tags; Connections: desktop, assistants; Account: account,
  administration) with one route per category (`/settings/focus`, `/appearance`, `/language`,
  `/sound`, `/tags`, `/desktop`, `/assistants`, `/account`, `/invites`), and every setting saves on
  change (number fields on blur or Enter, out-of-range values are refused inline). On desktop
  `/settings` opens the last category used on this device (default focus); on mobile it is the
  category list and each category is its own page with a back link. Focus has presets
  (25/5/15, 50/10/20, 90/20/30) and a preview of one cycle.
- **Phase colours:** focus `hema`, flow `eosin`, breaks `sage` (timer numerals, rings, washes, the mini timer and the goal bar in `sage`).

Colour tokens (`web/src/index.css`, light / dark):

| Token | Light | Dark | Use |
|---|---|---|---|
| `ground` | #F4F5F8 | #0F1117 | App background |
| `surface` | #FFFFFF | #1A1D28 | Cards, panels |
| `surface-sunken` | #ECEEF4 | #13151D | Rail, inputs, segmented tracks |
| `line` | #E1E4EC | #262A38 | Borders |
| `ink` / `ink-soft` / `ink-faint` | #1B1C2A / #5B5E72 / #6B6E82 | #E7E8EF / #A3A6B8 / #8A8EA3 | Text |
| `hema` / `hema-soft` | #3D3A8C / #E4E3F7 | #A39FF5 / #25244A | Brand, primary action, focus phase / selected item |
| `eosin` | #C2486F | #F08DAA | Flow phase, deadlines |
| `sage` | #2F7D5B | #7CC9A3 | Breaks, done, goal reached |
| `dab` | #8C5A2E | #D29A63 | Waiting tasks, checkboxes |
| `danger` | #B3261E | #F2B8B5 | Errors and deletes only |

Shared building blocks live in `web/src/ui`: `Card` (12 px corners, hairline border, a faint shadow
in the light theme only), `Switch`, `Kbd`, `PageHeader` and `ProgressRing`, beside the existing
`Button`, `Sheet` and `Dialog`.

---

## 3. Architecture

### 3.1 Overview

```
 Web (PWA) ─┐
 Desktop    ├── HTTPS /api/v1 (REST) + /api/v1/events (SSE) ──► Spring Boot API ──► PostgreSQL
 (Tauri)    │
 Mobile ────┤
 (KMP)      │
 Scripts ───┤   (API token)            nginx: TLS, static web bundle, reverse proxy
 Claude, ───┘   /mcp (OAuth)
 ChatGPT
```

One repository, one deployable (the api jar plus the static web bundle served by nginx).

```
focusflow/
├── api/        Spring Boot (Maven)
├── web/        React PWA — also the desktop UI
├── desktop/    Tauri 2 shell (Rust) around web/
├── mobile/     Kotlin Multiplatform + Compose Multiplatform (Gradle)
├── contract/   shared JSON cases for timer and sync rules, read by web, mobile and api tests
├── deploy/     systemd unit, nginx site, server bootstrap and backup scripts
└── docs/
```

### 3.2 Stack decisions

| Layer | Choice | Why | Rejected |
|---|---|---|---|
| Backend | Java 25, Spring Boot 4.1, Spring Security, Spring Data JPA, PostgreSQL 18, Flyway, Testcontainers | Owner's request; identical to Reprise, so auth, invites, problem details, UUIDv7, sync and CI port over instead of being rewritten | — |
| Live updates | Server-Sent Events from Spring MVC on virtual threads, in-process broadcaster; snapshot first on every (re)connect; bearer auth, so the web reads the stream with `fetch` streaming rather than `EventSource`, which cannot send headers | One-way server → client is all the timer needs; works through Caddy and in every client; single instance, so no broker | WebSocket (two-way not needed), polling (slow, wasteful) |
| Web | React 19, TypeScript, Vite, Tailwind 4, TanStack Query, Dexie outbox, Workbox PWA | Same as Reprise's web; the planning surface is large-screen and keyboard-first | Compose for Web (Wasm): young, heavy bundle, weak accessibility |
| Desktop | **Tauri 2** (Rust) wrapping the web build | Reuses the web UI (desktop and web are both large-screen); no bundled JVM, so smaller installers (to be measured); first-party plugins for tray (with menu-bar text on macOS), global shortcuts, notifications, autostart, single instance, updater; idle time from two small OS calls (§3.11). The Rust part stays thin | Compose Desktop (shares UI with phone instead, JVM size, weaker tray), Electron (size) |
| Mobile | **Kotlin Multiplatform + Compose Multiplatform**, Android target now (iOS possible later) | Owner's request; the shared core (Ktor, Room KMP mirror + outbox, kotlinx.serialization, timer rules) keeps iOS one target away; Reprise's Android experience carries over. Native bits stay native: Android foreground service and Glance widget | Flutter / React Native (not Kotlin), plain Android-only Kotlin (closes the iOS door for no saving) |
| Assistants | Remote MCP over streamable HTTP with OAuth 2.1 sign-in (Reprise pattern), read tools first | Claude and ChatGPT connect as connectors and read live data | Whether it runs inside the api or as Reprise's separate TypeScript server is settled at phase 3; the 1 GB host favours inside |
| API contract | OpenAPI 3.1 from springdoc → generated TS types from day one, Kotlin models from phase 6 (§3.13); CI fails on drift | Reprise pattern | Hand-written clients |
| Infra | systemd + PostgreSQL 18 + the existing nginx/certbot on `ubuntu-server` (1 GB RAM); GitHub Actions deploys over SSH with a verified backup first | Docker and Caddy would cost memory the box does not have, and nginx already owns 80/443 | Docker Compose + Caddy (Reprise's setup, too heavy here), Kubernetes, managed DB |

Two UI codebases remain (React for large screens, Compose for phones). That is deliberate: phone
and desktop layouts differ anyway, and each half shares with its natural neighbour. The price of Tauri over Compose Desktop is that
the timer rules and the offline queue exist twice (TypeScript and Kotlin); the shared
`contract/` cases keep the two identical.

### 3.3 Timer model (the core)

The live timer is server state. Finished sessions are facts: corrected only by an explicit user
edit, never credited twice.

```
TimerState (one row per user)
  status        idle | running | paused
  phase         focus | short_break | long_break
  sessionId     UUIDv7 made by the client that starts it — the session's idempotency key
  segment       current taskId (nullable) and segment start
  startedAt, endsAt, pausedRemaining, cycleIndex, presetId, version

FocusSession   id = sessionId, phase, startedAt, endedAt, outcome
               (completed | interrupted | auto_completed), confirmed, overlaps, review, intent,
               resumeNote, returnLink, version, deletedAt
SessionSegment sessionId, taskId (nullable), from, to         — focused time = Σ segments
```

1. **Display is computed, never counted.** Remaining = `endsAt − now`. Client timestamps are
   monotonic elapsed time plus the server clock offset each client learns from responses, so a
   wrong or jumping device clock cannot bend a session. Fixes v1 #1.
2. **Online, the client sends commands**: `POST /timer/commands` with `{commandId, sessionId,
   type, args, expectedVersion}` — start, pause, resume, extend, finish, skip, discard,
   switch-task, and exclude (online only, §3.11). `commandId` makes retries idempotent; a stale `expectedVersion` gets 409 with the
   current snapshot. Accepted commands are never rewound.
3. **Paused timers never expire.** A paused timer shows `pausedRemaining` on every device.
   Resume sets `endsAt = resumedAt + pausedRemaining` and opens a new segment during focus.
   The resume time is server time or the last closed segment's end, whichever is later.
4. **Expiry happens at `endsAt`, whoever notices.** The first command, read or sweep (every 15 s)
   after `endsAt` writes the completion *as of `endsAt`* in one transaction: session row, cycle
   advance, version bump. An `extend` after `endsAt` gets 409 with the completed snapshot. Fixes
   v1 #2 and #4.
5. **Attendance is a recorded fact, not who looked first.** Clients ping while active; if no client
   was seen in the two minutes before `endsAt`, the session is `auto_completed, confirmed = false`,
   whichever operation finalises it. It counts in full until the user trims or deletes it.
   A flow focus that reaches its three-hour cap is the exception: it is always auto-completed,
   with the cutoff at its last user command (§3.12).
   History and the end-of-session sheet show the attendance cutoff and offer a versioned trim.
   An event tells other devices when History changes (§3.8).
6. **Segments carry attribution and time.** Pause closes the running segment. Switching tasks
   closes it and opens one on the new task. A resumed or switched segment starts at or after
   the previous segment's end, including when an offline timestamp is ahead of server time.
   Focused time and task totals are calculated from the segments. A focus session holds up to
   100 segments, including the open segment. A resume or
   running task switch that would open a 101st segment returns 422 and leaves the timer unchanged.
   Fixes v1 #3 and #6.
7. **Finish early** records the segments with outcome `interrupted`; **discard** records nothing;
   a session whose summed focus segments are under one minute is discarded automatically.
8. **Breaks start only when asked.** After a focus completes the timer goes idle with a suggested
   next phase (long break every N focus sessions); a break runs only after an explicit start and
   ends idle too. Breaks never count as focus. The cycle advances when a focus session completes
   or is finished early and saturates at the maximum stored counter.
   The cycle belongs to one stretch of work: a focus that starts two hours or more after the last
   focused moment (`lastFocusedAt`, the end of the last segment that advanced the cycle) restarts
   it at zero. The gap decides, never the date, so work across midnight keeps its count. Breaks
   and discarded sessions do not move `lastFocusedAt`. The limit is `CYCLE_IDLE_LIMIT` in the Java
   machine and `CYCLE_IDLE_LIMIT_MS` in the web and mobile ones, pinned by
   `contract/timer/idle-gap.json`.
9. **Offline, the device that ran the session is its witness.** The client keeps running locally,
   records its own segments with rule 1's timestamps, and on reconnect uploads the resulting
   session (segments, outcome, live state) with the version it last saw:
   - nobody else changed the timer since that version (the server's own sweep does not count) →
     the upload replaces the server's copy of that session, an auto-completion included, and its
     live state becomes the server's. Offline pause, resume and extend across `endsAt` therefore
     rebuild exactly;
   - anything else changed it, or the user has explicitly edited that session → nothing is
     rewound: the offline session is stored separately, marked `overlaps`, and the server's live
     state stays.
   Segments must be ordered, non-negative and bounded by the device time, which can be up to 5 s
   ahead of server time. An invalid upload is rejected and the client keeps its local times for
   manual recovery (§3.8).
10. **Overlaps are not double credit.** A session stored with `overlaps` (or `needsReview`) stays
    out of every total until the user keeps or discards it in History, so shared time counts once
    (§3.8). Merging two sessions is left out.
11. **Sync messages are versioned snapshots.** On connect and on every reconnect the event stream
    sends the full timer snapshot first; later events carry `version`, and a client that sees a gap
    refetches. Clients ignore snapshots older than the current version, so the server can deliver
    snapshots in commit notification order without waiting for missing versions.

These rules and their edge cases (expiry races, attendance, clock skew, offline upload, overlap)
are pinned as JSON cases in `contract/timer/`, run by the api, web and mobile test suites.

### 3.4 Data model (first cut)

```
users ─┬─< refresh_tokens, api_tokens, invites (created_by / accepted_by)
       ├── timer_state (1:1), user_settings (1:1: timer lengths, weekly goal, time zone)
       ├─< projects ─< milestones                                     — milestones: P4
       ├─< tasks (project_id?, status, next_step, link, due_on, focus_minutes, resume_note,
       │          return_link; phase 2: waiting_on, follow_up_on, checklist jsonb)
       │     └─< task_tags >── tags
       ├─< focus_sessions (phase, started_at, ended_at, outcome, confirmed, overlaps,
       │     │             intent, resume_note, return_link)
       │     └─< session_segments (task_id?, started_at, ended_at)   — the only time source
       ├─< timer_commands (command_id, applied_at)                    — idempotency window
       ├─< day_plan_items (date, task_id, position)                   — Today; the Inbox is tasks in INBOX
       ├─< experiment_runs (name, status, started_at, finished_at, metrics jsonb, task_id?)  — P4
       └─< word_counts (project_id, counted_at, words)                — P4
```

Conventions follow Reprise: UUIDv7 client-generated ids, `created_at`/`updated_at`, synced tables
add `version`, `deleted_at` (tombstone) and `client_updated_at`; no `ON DELETE CASCADE` on user
data, deletion through an auditable purge.

### 3.5 Auth, invites, users

Copied from Reprise:

- Registration needs an invite. The first administrator registers with `BOOTSTRAP_INVITE_CODE`,
  accepted only while `users` is empty.
- An administrator creates an invite (optional email, expiry 1/7/30 days). The raw code and the
  `/register#code=…` link are shown once; only a SHA-256 digest is stored. Invites can be revoked.
- Email + password login (bcrypt 12), 15-minute access JWT, rotating refresh token: an httpOnly
  cookie on the web, the OS keychain on desktop (Tauri) and mobile (Keystore / Keychain).
- Rate limits per 15 minutes: sign-in and registration 5 per address and 20 per account; token
  refresh 60 per address, on its own budget, because every page load refreshes.
- Later: password reset by email, scoped personal API tokens (for scripts and MCP).
- Every row is owner-scoped; a user never reads another user's data.

### 3.6 Deployment

Host: `ubuntu-server` (Ubuntu 24.04, x86_64, 2 vCPU, **1 GB RAM** + 4 GB swap). nginx and certbot
already own ports 80/443 for other sites, and Docker is not installed. So no Docker and no Caddy
here — every megabyte goes to the app:

- `focusflow.ysntrkc.dev` (Cloudflare DNS, A record → the server) → a new nginx site with a
  certbot certificate: `/api/*` and `/mcp` proxied to the api on `127.0.0.1`, everything else
  served from the web bundle directory. SSE needs `proxy_buffering off` on the events route.
- The api runs as a systemd service: the Spring Boot jar on a Temurin 25 JRE with a small heap
  (`-Xmx256m`, Serial GC, AOT cache for start-up). PostgreSQL 18 from the PGDG apt repository,
  tuned small (`shared_buffers` 64 MB, 20 connections, Hikari pool 5).
- CI on every PR: api `./mvnw verify`, web lint + typecheck + tests + build; later mobile
  `./gradlew check` and desktop `cargo clippy` + tests.
- Deploy on green `main` (GitHub Actions over SSH): upload the jar and the web bundle, `pg_dump`
  and verify the dump, run Flyway through the new jar's start-up, restart the service, smoke test;
  keep the previous jar for rollback. Restore steps: `deploy/README.md`.
- Desktop: GitHub Actions builds a universal `.dmg` (macOS) and an NSIS `.exe` (Windows) on
  `v*` tags; the Tauri updater reads a static feed on this server (§3.11). The Mac build is not notarised (no Apple Developer account): the first
  open needs Privacy & Security → "Open Anyway" (§3.10). Android: a signed APK. All platforms
  share one version and one GitHub Release, "FocusFlow X.Y.Z" (decision 8 in §6).
- If 1 GB proves too small, the fallback is a larger free VM, not a slimmer app.

---

### 3.7 API for phase 1

Base `/api/v1`, bearer access token, RFC 9457 errors, client-generated UUIDv7 ids on create,
`If-Match: <version>` on `PATCH`/`DELETE` (409 with `serverVersion` on mismatch), soft deletes.
Times are ISO-8601 UTC instants; dates are `YYYY-MM-DD`.

**Projects** — `{id, name, color, archived, version, createdAt, updatedAt}`
- `GET /projects` (not deleted, archived included) · `POST /projects {id, name, color}` →
  201 · `PATCH /projects/{id} {name?, color?, archived?}` · `DELETE /projects/{id}` (422 while
  non-deleted tasks reference it; archive instead).

**Tasks** — `{id, title, notes, projectId, status, nextStep, link, dueOn, focusMinutes,
resumeNote, returnLink, focusedSeconds, completedAt, version, createdAt, updatedAt}`
- `status`: `INBOX | TODO | DOING | DONE | DROPPED`. Quick capture is `POST /tasks` with
  status `INBOX` — the Inbox is tasks in that status, not a separate table.
- `focusedSeconds` is read-only, summed from session segments. `resumeNote` and `returnLink` are
  the latest ones written by a session on this task (§3.3); the user may also edit them.
- `focusMinutes`: optional per-task focus length.
- `GET /tasks?status=TODO&status=DOING` (repeatable; default: every status except `DONE` and
  `DROPPED`) and `GET /tasks?status=DONE&since=<instant>` (inclusive on `completedAt`) ·
  `POST /tasks` (defaults to `INBOX`) · `PATCH /tasks/{id}` · `DELETE /tasks/{id}`. Setting
  `DONE` stamps `completedAt`; leaving `DONE` clears it.

**Today** — `GET /day-plans/{date}` → `{date, taskIds}` (empty list when none);
`PUT /day-plans/{date} {taskIds}` replaces the ordered list (unknown, foreign, deleted or
duplicate ids → 422). Replacement holds shared locks on the owner's referenced tasks in ID order
until commit. A deleted task disappears from saved plans.

**Timer** (rules in §3.3; phase 1 implements rules 1–4, 6–8 and 11)
- `GET /timer` → `TimerSnapshot {version, status: IDLE|RUNNING|PAUSED, phase:
  FOCUS|SHORT_BREAK|LONG_BREAK, sessionId, taskId, startedAt, endsAt, pausedRemainingSeconds,
  focusedSeconds, cycleIndex, suggestedNextPhase, lastCompletedSessionId, lastFocusedAt,
  serverTime}`.
  Reading completes an expired timer first.
- `POST /timer/commands {commandId, type, expectedVersion, sessionId?, phase?,
  durationSeconds?, taskId?, extendSeconds?, intent?}` → 200 `TimerSnapshot`; 409 with the
  current snapshot in the problem's `snapshot` field when `expectedVersion` is stale or the
  transition conflicts with the timer. A repeated accepted `commandId` returns the current
  snapshot without applying twice. The server remembers the latest 200 accepted commands per user.
  - `START` (from IDLE): `sessionId` (client UUIDv7), `phase`, `durationSeconds` (60–10 800),
    optional `taskId`, `intent`.
  - `PAUSE`, `RESUME`, `EXTEND {extendSeconds 60–3 600}`, `FINISH` (early end; a focus under one
    minute of summed segments is discarded), `DISCARD`, `SWITCH_TASK {taskId|null}`.
  - Only focus sessions are stored; breaks live in the timer state only. Use `DISCARD` to skip a break.
  - `EXTEND` adds time to a running or paused timer. `SWITCH_TASK` also works while focus is
    paused and sets the task for the next segment. Idle snapshots retain the last phase.
    `START` and `SWITCH_TASK` hold a shared lock on the referenced active task until commit.
    Discarding a timer suggests focus without advancing the cycle. The long-break interval is
    captured at start. Focus totals count whole seconds after summing elapsed segment time;
    paused remaining time rounds up to a whole second.
- `GET /events` — Server-Sent Events. First event `timer` with the full snapshot, then `timer` on
  every change and `session-completed {sessionId}`, with a comment heartbeat every 25 s. Each
  stream has one writer and a queue of 16 pending notifications. The stream closes on access-token
  expiry, queue overflow or write failure. Clients reconnect with a fresh token after expiry.
  Opening a sixth stream for a user closes their oldest connection.
- A sweep every 15 s completes expired timers (rule 4).

**Sessions** — `{id, startedAt, endedAt, outcome: COMPLETED|INTERRUPTED, intent, resumeNote,
returnLink, focusedSeconds, segments: [{taskId, startedAt, endedAt}], version}`
- `GET /sessions?from=<instant>&to=<instant>` (max 62 days, inclusive start and exclusive end
  on session `startedAt`, newest first) · `PATCH /sessions/{id}
  {resumeNote?, returnLink?, intent?}` — writing a note also updates the latest note on the task
  of the session's last segment when it belongs to an active task · `DELETE /sessions/{id}`.
  Explicit `null` clears nullable task and session fields; an omitted PATCH field keeps its value.

**Settings** — `GET /settings` → `{focusMinutes, shortBreakMinutes, longBreakMinutes,
longBreakEvery, weeklyGoalHours, timeZone}`; `PUT /settings` (validated ranges). Defaults
25/5/15/4, goal 10 h, `Europe/Istanbul`. Focus and task overrides accept 1–180 minutes,
short breaks 1–60, long breaks 1–120, long-break intervals 1–12, and weekly goals 1–168 whole
hours. Time zones use IANA identifiers. Project names and task titles have limits of 120 and
200 characters respectively. Project colors use `#RRGGBB`.


### 3.8 API for phase 2 (draft 3)

Phase 2 adds rules 5, 9 and 10, the week, and the task fields phase 1 left out. Same conventions
as §3.7. Two reviews shaped it: draft 1 could leave a swept session credited and lose a live
offline session; draft 2's server-side replay of command logs needed a version history and
collided with published versions. Draft 3 keeps rule 9's original shape — the device that ran the
session uploads what it witnessed — with a lossless snapshot and an explicit adopt test.

**Attendance (rule 5): recorded, never a blocking prompt**
- `POST /timer/presence` → 204, every 45 s from a signed-in client while the timer is RUNNING.
  It runs under the timer lock and expires the timer first, so a ping that arrives after `endsAt`
  cannot make an unattended session look attended. Commands and `GET /timer` count too. The
  server keeps `timer_states.last_seen_at`; presence never bumps `version`.
- A focus that completes at `endsAt` while `last_seen_at < endsAt − 2 min` is stored as
  `AUTO_COMPLETED` with `attendedUntil = last_seen_at`. It counts in full. A browser may suspend a
  background tab while the user writes elsewhere, so missing pings are uncertainty, not proof:
  the end-of-session sheet and History show a neutral line ("Cihaz 05:12'den sonra sessizdi")
  with **Kırp**: `POST /sessions/{id}/trim` (If-Match) cuts the segments at `attendedUntil`;
  under one minute left deletes the session. Nothing asks again.

- Trim returns 204, retains the outcome and clears the cutoff on a retained session. Trimming without a cutoff returns 409.
- Attendance comes from timer commands, `GET /timer`, and explicit presence pings. Migration uses the last timer update for existing active timers.

**Offline (rule 9): the device that ran the session is its witness**
- `TimerSnapshot` includes `segments` (closed segments of the active session),
  `segmentStartedAt`, `intent`, `longBreakEvery` (captured at start) and `pausedRemainingMillis`.
  Paused time is transported in milliseconds with up to three decimal places to preserve
  microseconds. `pausedRemainingSeconds` rounds up for display. With these fields any device
  can continue the active session locally.
- A command that fails with a network error goes into a local outbox (localStorage, per user) and
  is applied to a local copy of the timer by a TypeScript port of the state machine that passes
  `contract/timer/` unchanged; its timestamp is `serverNow()` (rule 1). The device records the
  focus sessions it finishes (segments, outcome, intent) and its live state.
- On reconnect: `POST /timer/offline-sync {syncId, baseVersion, appliedCommandIds, deviceNow,
  sessions: [OfflineSession], live: LiveState}` → 200 `{snapshot, result: ADOPTED |
  STORED_SEPARATELY | ALREADY_APPLIED}`. A sync's payload is frozen under its `syncId`; after
  a 200 the client clears exactly the entries that sync carried, so work done meanwhile goes in
  the next sync.
  - Each finished session uses `OfflineSession {id, startedAt, endedAt, outcome: COMPLETED|INTERRUPTED, intent?, segments}`.
    `LiveState` has the snapshot's fields (status, phase, sessionId, taskId, startedAt, endsAt,
    pausedRemainingSeconds, pausedRemainingMillis, segments, segmentStartedAt, intent,
    longBreakEvery, cycleIndex, suggestedNextPhase). A paused upload must include
    `pausedRemainingMillis` so adoption can restore the duration from that field.
    `appliedCommandIds` lists every command the device applied since `baseVersion`, including
    ones whose response was lost.
  - A repeated `syncId` returns `ALREADY_APPLIED` with the current snapshot. Each receipt has a
    kind. Reusing an ID across commands and syncs, including listing a sync ID in
    `appliedCommandIds`, returns 422. `timer_commands` keeps each accepted server command's
    resulting version for reconciliation.
  - **Adopt** when every user change since `baseVersion` came from a command in
    `appliedCommandIds` (a START whose response was lost is the device's own change), and the
    session an expiry stored since then, if any, is neither edited nor deleted. Then, under the
    timer lock and in one transaction: that expiry's session is removed (the timer keeps its id
    in `timer_states.expired_session_id`; at most one expiry can happen without a user change);
    the device's sessions are inserted with `source = OFFLINE`. Sessions already stored by
    commands in `appliedCommandIds` keep their stored contents. A new session that overlaps a
    counted session gets `overlaps = true`. The server adopts the uploaded live state at a
    version above the current one and checks expiry as of server time. A replacement
    under the expired session's ID uses its previous session version plus one, even if the
    upload reopens it and it completes later. Adoption records previously unknown IDs in
    `appliedCommandIds` as consumed in the same transaction. A late command retry returns the
    current snapshot. Consumed IDs carry no version-chain evidence.
  - **Store separately** otherwise. The device's active session, if any, is finished as
    `INTERRUPTED` and joins its sessions. A running session ends at the earlier of `deviceNow`
    and `endsAt`, and a paused session ends at `deviceNow`. Each is stored (under
    `UUIDv5(offline-namespace, "syncId/id")` when its ID is taken) with
    `overlaps = true` so the user can decide in History. The server keeps its current live state.
  - Both paths require at most 100 segments per session, in order, within the session and at or
    before `deviceNow`. The upload must satisfy `lastCommandAt ≤ deviceNow ≤ serverNow + 5 s`
    and `0 ≤ cycleIndex ≤ 10 000`. Adoption rejects stored session IDs except the expiry and
    sessions stored by `appliedCommandIds`. A segment on a deleted task keeps its time with
    `taskId = null`. A 422 `OFFLINE_SYNC_REJECTED` moves the outbox to a "failed" slot and shows
    "Çevrimdışı oturum kaydedilemedi" with the local times for manual recovery.

- Sync and outbox IDs are distinct client UUIDv7s in the user's command ID space. Sync and
  consumed-command receipts persist independently of the 200-command replay window.
- `lastCommandAt` is the latest retained server command represented by the base version or the acknowledgement list. Missing evidence of a user change prevents adoption.
- Migration uses each existing timer version as the baseline for adoption.
- A valid upload checks ordinary server expiry before choosing whether to adopt or store separately.
- For separately stored sessions, the remap uses namespace `37d7cd09-4d34-591f-a129-ae642e64b2b5`
  and the lowercase sync and original session UUIDs joined by `/` as the name. An ID reserved by
  the live timer is taken. Distinct uploads can retain different copies of the same session.
- Separate storage retains an active focus under a minute for review. Finished device sessions follow rule 7, and breaks remain timer state only.
- Offline timestamps use four-digit years. Missing, deleted or foreign task references are cleared while retaining their segment times.
- On adoption, `lastCompletedSessionId` follows the latest uploaded finish. If the upload only removes an expiry, it falls back to the latest counted timer session.
- `lastFocusedAt` is not uploaded: on adoption the server takes it from the last segment of the uploaded sessions, so older clients need no change. When the upload removes an expiry, it falls back to the sessions still counted.
- An adopted running timer uses the device's observation time before the deadline, or its last
  segment start when the device time is already past the deadline. A newer server observation
  before that deadline still counts for the same session, even after the server expires it.
- A session finalised during adoption has source `OFFLINE`. Later server completions have source `LIVE`.

**Overlaps (rule 10)** — a session with `overlaps = true` stays out of every total (task
`focusedSeconds`, History day totals, the week) until answered in History:
`POST /sessions/{id}/resolve {action: KEEP|DISCARD}` (If-Match). `KEEP` runs under the timer
lock: it is refused with 409 while the session overlaps the live timer's segments ("Zamanlayıcı
bitince tekrar dene"); otherwise it removes from its segments the time covered by counted sessions
(done once, stored) and marks those sessions edited, so a later adoption can no longer replace
them; it clears the flag and counts the rest; nothing left deletes it. `DISCARD` deletes it. To keep this one instead of the other, delete the
other first.

**History additions** — `POST /sessions {id, startedAt, endedAt, segments, intent?, resumeNote?,
returnLink?}` adds a session by hand (`source = MANUAL`, outcome `COMPLETED`, not in the future);
an overlap with a counted session or the live timer sets `overlaps`. Session responses gain
`outcome: …|AUTO_COMPLETED`, `attendedUntil`, `overlaps`, `source`. Editing segment times stays
out (delete and add by hand instead).

- Resolve returns 204. Resolving a session whose flag is clear returns 409. KEEP advances the version of every covering session it marks edited.
- Flagged sessions report zero `focusedSeconds` in History and retain the segments that describe their recorded time.
- Manual creation returns 201, requires positive time across at most 100 segments, and uses only active tasks owned by the caller. Its notes are stored with the session.
- History writes emit `session-changed {sessionId}` over SSE after commit. Adoption emits this
  event for each inserted or removed session ID, with one event for a replacement under the
  same ID, and sends one final `timer` snapshot.

**Tasks** gain `status: WAITING` with `waitingOn` (≤ 200 chars) and `followUpOn` (date); Today
shows a "Takip zamanı" row for waiting tasks whose `followUpOn` has come and hides a planned task
while it waits. Waiting fields are optional, can be cleared with null, and persist through status
changes until edited. The default task filter includes `WAITING`.
`checklist: [{id, text, done}]` has at most 50 ordered items, each with a distinct UUID, nonblank
text of at most 200 characters, and a JSON boolean `done`. It is stored as `jsonb`. `tagIds: [...]`
contains distinct active tag IDs belonging to the user (422 otherwise). On create, omitted or
null lists start empty. On PATCH, omitted or null lists keep their values, and supplied arrays
replace the whole list. Send `[]` to clear a list. Tag IDs in responses are ordered by UUID.

The web task sheet refreshes the tag list when it opens and retains assigned IDs that the list
does not contain. Saving appends nonblank text from the new checklist item field, and the form
is disabled while saving. Removing a checklist item focuses the next item's text, the previous
item's text, or the new item field in that order. In the Tasks list, a waiting task with a future
follow-up shows "Takipte" in place of the planning action. Task row menus focus the first enabled
item on open, support arrow navigation, and return focus to the trigger on Escape.

**Tags** — `{id, name, color, version}`; `GET /tags`, `POST /tags`, `PATCH /tags/{id}`,
`DELETE /tags/{id}` (soft-deletes the tag, removes it from tasks, and advances their versions).
Names are nonblank on create and rename (including Unicode whitespace), at most 40 characters,
and unique per user among active tags using exact case-sensitive matching (409 on a duplicate).
Colors use `#RRGGBB`. Every new user starts with Yazım, Deney, Okuma, Kod and İdari. Migration
V8 gives existing users the same.

The web task and tag editors capture the starting version and retain the draft on a version
conflict. The user can load the displayed server copy or retry their edits against its displayed
version. A second conflict requires reviewing another server copy before retrying again.

**Week** — `GET /weeks/{weekStart}` (`weekStart` is a Monday in the user's time zone; 422
otherwise) → `{weekStart, focusedSeconds, goalSeconds, days: [{date, focusedSeconds}],
byProject: [{projectId?, name, seconds}], byTag: [{tagId, name, seconds}], tasksDone: [{id,
title, completedAt}], waitingOn: [{id, title, waitingOn, followUpOn}], resumeNotes: [{taskId,
title, resumeNote, returnLink}], markdown}`. A session counts on the day and week of its
`startedAt`, using eight local-midnight instants computed in Java in the user's time zone.
Days include all seven dates. Each day, project and tag sums whole segment milliseconds and
truncates its bucket to whole seconds. The week total sums the seven daily second values.
A segment on a task with two tags counts for both tags. Project and tag attribution uses the
task's current assignments, with unassigned time grouped as `Projesiz` / `No project`. Soft-deleted tasks keep
their historical time attribution. Completed tasks are those currently done with a completion
timestamp within the week. Waiting tasks are all currently open in `WAITING`. Resume notes use the latest saved
note or return link for each active task with counted focus in the week. The server renders
`markdown` in the interface language (§6.7) so the web and the desktop copy the same text.
It escapes Markdown punctuation in user text. Return links are clickable when their decoded URL
is absolute HTTP or HTTPS, with other destinations shown as plain text. Follow-up dates include
the year when it differs from the year of `weekStart`. Today's weekly line and History's weekly
bar read this.

The web caches weekly summaries separately from session lists and invalidates both caches after
session changes, including timer events and successful offline sync. The Week page confirms a
clipboard copy while the displayed Markdown matches the copied text.

**Client-only in phase 2** — start for 5 minutes (a 300 s `START`; when it completes the client
offers "Devam et", which starts a normal focus on the same task); a service worker that serves
the app shell offline (cache-first for `/assets/`, network-first for pages falling back to the
cached `index.html`); signed-in-offline (a failed refresh by network error keeps the cached
profile and the local timer instead of signing out).

### 3.9 API for phase 3: assistants (draft 2)

Phase 7 adds task writes on top of this section: see §3.14.

Goal: Claude (web, Desktop, mobile), ChatGPT and Claude Code read live FocusFlow data, so "what did
I do on the thesis this week?" is answered from the server. Read-only. Reprise's remote MCP and
OAuth design (Reprise `docs/superpowers/specs/2026-10-01-remote-mcp-design.md`
and `…-oauth-connect-design.md`, code in `com.reprise.oauth`) is the pattern: what follows lists
only where FocusFlow keeps, drops or changes it.

**Shape** — everything lives in the api, with no second process (the 1 GB host has about 390 MB
free). Three packages: `oauth` (authorization server, adapted from Reprise), `apitoken` (personal
tokens) and `mcp` (the endpoint and its tools). MCP tools call the same services the REST
controllers use, with the token's user as owner, so owner scoping stays in one place, with one
exception: the timer is read with `TimerService.readForStream` (expires, never records presence),
because an assistant's call is not the user being at the desk (§3.3 attendance). The MCP endpoint
is written by hand, not with an SDK: stateless Streamable HTTP with JSON responses is five JSON-RPC
methods. Wire-level conformance tests pin it.

**Where tokens work** — an OAuth access token (`ff_oat_…`) or a personal token (`ff_pat_…`) is
accepted on `POST /mcp` only, through its own Spring Security filter chain (`securityMatcher
("/mcp")`) whose only filter resolves those two prefixes; it refuses a session JWT. The existing
`/api/**` chain never registers that filter and refuses both prefixes with 401. An OAuth access
token must also carry the MCP resource (the grant's `resource` equals `<public-url>/mcp`). So the
audience is enforced by the chains, and no per-route scope table is needed. Scripts that write (experiment runs, word counts) come with
write scopes in phase 5.

**Scope** — one scope, `read`: tasks (with notes and checklists), projects, tags, sessions (with
notes), the timer, Today and the week. The consent page says so in plain Turkish, shows it checked
and fixed, and says links are not shared. **Links never leave through a token:** a task's `link`
and `returnLink` and resume-note links are left out of every tool result, Markdown included (they
can carry signed URLs, private document capabilities or local paths). Settings, invites, users and
anything auth-related are never readable through a token.

**MCP endpoint** — `POST /mcp` (JSON-RPC 2.0; nginx proxies `/mcp` to the api):

- Stateless: no `Mcp-Session-Id`, no SSE, every response `application/json`. `GET` and `DELETE`
  answer 405. A JSON-RPC batch (array) answers 400 with a JSON-RPC error (-32600); batches belong to
  `2025-03-26` only, which is not offered. The server does not require the client's `Accept` header
  to list both media types.
- Methods: `initialize`, `ping`, `tools/list`, `tools/call`. A notification (any method, no `id`)
  or a JSON-RPC response sent by the client answers HTTP 202 with no body. Any other method:
  JSON-RPC error -32601.
- Versions: `2025-11-25` and `2025-06-18`. `initialize` answers the client's requested version when
  it is one of these, otherwise `2025-11-25`, and always states the chosen `protocolVersion`. Later
  requests: an `MCP-Protocol-Version` header naming an unsupported version answers 400; an absent
  header is accepted and the request handled as a single message (the spec's fallback for old
  clients; a batch is still refused).
- `initialize` result: `protocolVersion`, `serverInfo {name: "FocusFlow", version}`,
  `capabilities {tools: {}}`, `instructions` (one Turkish-and-English paragraph: what the data is,
  that times are in the user's time zone, that it is read-only).
- `tools/list`: every tool has an object `inputSchema` (`{"type":"object","properties":{}}` with
  `additionalProperties: false` when it takes no arguments), a `title` and a description.
- Errors: a malformed JSON-RPC envelope → -32600; unknown tool → -32602. Invalid tool arguments
  (wrong type, bad date range, unknown task, bad cursor) → a tool result with `isError: true` and a
  one-line actionable message, so the model can correct itself.
- Guards: `Origin`, when present, must equal the public origin (403; DNS-rebinding protection).
  Body ≤ 1 MiB (413), `Content-Type: application/json` (415). 60 requests per minute per token
  (429 with `Retry-After`).
- Authentication: no or unknown bearer, an expired token or a revoked grant answer HTTP 401 with
  `WWW-Authenticate: Bearer resource_metadata="<public-url>/.well-known/oauth-protected-resource/mcp"`
  (never a tool error), so clients re-run OAuth.
- Logging: one line per request (JSON-RPC method, tool name, status, duration, the token's first
  12 characters). Never the token, the body or arguments.

**Tools** (all `annotations: {readOnlyHint: true, openWorldHint: false}`; results are one `text`
content item holding compact JSON, plus the same object as `structuredContent`, no `outputSchema`;
instants are ISO-8601 with the user's offset, durations in whole seconds). Lists page with an
opaque `cursor` (stable order, `limit` default 50, at most 100) and return `nextCursor` (null at
the end); totals always cover the whole filtered range, not the page. List rows carry no notes; a
result is capped at 256 KiB.

Time is attributed by **segment**, as in §3.8: a session that switched task credits each task (and
its project and tags) with its own segments only, and unresolved overlapping sessions stay out of
totals (they are listed, flagged).

| Tool | Arguments | Returns |
|---|---|---|
| `get_today` | — | date and time zone; the timer (phase, status, task, ends at or remaining); today's planned tasks (title, project, next step, resume note, focused today); follow-ups due; focused today; the week so far against the goal |
| `get_week` | `weekStart?` (a Monday; default the current week), `projectId?`, `tagId?` | the week's structured fields (no Markdown): totals, days, by project, by tag, tasks done, waiting on, resume notes; every task item carries `projectId` and `tagIds`; a filter applies to every section, totals included |
| `list_sessions` | `from`, `to` (dates, inclusive, ≤ 31 days), `taskId?`, `projectId?`, `cursor?`, `limit?` | sessions (start, end, phase, note, source, overlaps, attended until) each with its segments (start, end, task, project, focused seconds); the filtered total from matching segments of countable sessions |
| `list_tasks` | `status?` (INBOX, TODO, DOING, WAITING, DONE; default TODO and WAITING), `projectId?`, `tagId?`, `query?` (title contains, case-insensitive), `cursor?`, `limit?` | id, title, status, project, tags, due, follow-up, waiting on, planned for today, completed at, last focused at, focused seconds, checklist done/total, next step |
| `get_task` | `taskId` | the task in full (notes, checklist, resume note; no links) and its last 10 sessions with the task's own seconds in each |
| `list_projects` | — | projects (id, name, color, archived) and tags (id, name, color) |

**Authorization server** — Reprise's design with these changes:

- Issuer `app.public-url`; resource `<public-url>/mcp`. Metadata at
  `/.well-known/oauth-authorization-server` and protected-resource metadata at
  `/.well-known/oauth-protected-resource/mcp` (and the bare path), both served by the api and
  proxied by nginx.
- Clients: the same exact CIMD allowlist (ChatGPT, Claude, Claude Code), our display names, PKCE
  S256, `none` auth only, no DCR. Keep Reprise's details exactly: metadata advertises
  `client_id_metadata_document_supported` and `authorization_response_iss_parameter_supported`,
  a document is accepted when `token_endpoint_auth_method` is `none` **or**
  `token_endpoint_auth_methods_supported` contains it (ChatGPT prefers `private_key_jwt` and lists
  `none`), and `iss` is on every authorization response, success and error. All three documents
  fetched cleanly from `ubuntu-server` on 2026-12-15.
- RFC 8707 `resource`: a supplied value that differs from the MCP resource is refused at every
  stage (authorize, code exchange, refresh); an omitted one defaults to the MCP resource on
  authorize and to the grant's resource on token requests.
- `GET /api/v1/oauth/authorize`, `POST /api/v1/oauth/token`, consent API
  (`GET /api/v1/oauth/requests/{id}`, `POST …/approve`, `POST …/deny`) and grants
  (`GET /api/v1/oauth/grants`, `DELETE /api/v1/oauth/grants/{id}`): as in Reprise. The protocol
  endpoints are hidden from `docs/openapi.json`; consent and grants are in it.
- Access token 1 h, refresh token 30 days, rotating, strict reuse detection revoking the grant;
  opaque tokens stored as SHA-256 digests with per-token lineage rows. Pending requests and codes
  in memory (one instance). Authorize and token: 60 per minute per address.
- Migration V9: `api_tokens`, `oauth_grants`, `oauth_tokens` (scopes as a `text[]` column; there is
  one scope). Cleanup on the existing refresh-token cleanup schedule.

**Personal tokens** — `GET /api/v1/api-tokens`, `POST` (`{name ≤ 60, expiresInDays: 30 | 90 | 365}`;
the raw `ff_pat_…` value is returned once), `DELETE /api/v1/api-tokens/{id}`. Scope `read`; at most
10 active per user; `lastUsedAt` updated at most once a minute; digest-only storage. For Claude
Code (`claude mcp add --transport http focusflow <url> --header "Authorization: Bearer …"`) and
scripts.

**Web** —

- `/oauth/consent?request=<id>`: client name (from the allowlist) and redirect host, the signed-in
  account ("yasin@… olarak"), the `read` scope in plain Turkish (notes included, links not), "İzin
  ver" and "Reddet". Signed out → sign in, then back to this page: only a request id matching the
  server's format is carried through sign-in (never a path), and the page waits for an online
  session (an offline cached identity is not enough to approve). The request is bound to the user
  who first opens it and consumed atomically, as in Reprise. `no-store`, `no-referrer`, framing
  denied (already site-wide).
- `/settings/assistants` ("Asistanlar", a Settings category): a connect guide with one tab each
  for Claude, ChatGPT and Claude Code (the URL to paste, the steps), connected apps (grants, with
  client, created and last used, "Bağlantıyı kes"), personal tokens (create, shown once with copy,
  revoke).
- The service worker never answers `/api/`, `/mcp` or `/.well-known/` navigations.

**Deploy** — nginx: `location = /mcp` and `location ^~ /.well-known/oauth-` proxied to the api
(`client_max_body_size 1m` on `/mcp`). Live acceptance needs the DNS record and the certificate:
first Claude Code with a personal token, then a claude.ai custom connector, then ChatGPT developer
mode. Risk carried from Reprise: vendor CIMD hosts may start challenging fetches from Oracle's
addresses; the fallback (a pinned copy of the document in config) is decided then, not built
ahead.

**Out of scope** — write tools, DCR, MCP resources and prompts, SSE streams, protocol `2025-03-26`
and batches, OpenID Connect, token revocation endpoint (RFC 7009), per-route scopes.

Draft 2 takes Codex `gpt-6.3-astra`'s review (approve with fixes): presence-free timer reads,
a dedicated `/mcp` chain, no links through tokens, segment attribution and paging, March dropped,
Reprise's metadata details kept, the consent return, resource defaults, and wire-level details.


**Implementation notes** — FocusFlow had no scheduled refresh-token cleanup, so the session and
assistant token sweep uses Reprise's daily 03:15 UTC default. The REST week response retains its
Markdown. For MCP, a week filter selects the matching tasks and segments, and the tag breakdown
under a tag filter reports the selected tag. Daily buckets and the personal goal keep their
calendar and settings meanings. A filtered session list returns each matching session with its
full segment history and totals only its matching, countable segments. Its explicit `note` field
uses the session's resume note or falls back to its intent. Task list rows omit notes. Both lists
use cursors tied to the owner and filters. A result too large for 256 KiB returns a tool error.
Stored link fields are excluded from the tool projections and links embedded in user text are
redacted.

### 3.10 Phase 4: desktop (draft 2)

Goal: the timer and quick capture work from the macOS menu bar and the Windows tray, with global
shortcuts and native notifications, without opening a browser. Scope is §5's phase 4 row; 4b
(idle detection, mini window, start at login, auto-update, configurable shortcuts) follows.

**Shape** — `desktop/` is a Tauri 2 app (identifier `dev.ysntrkc.focusflow`) whose frontend is
the web build: `web/` built with `VITE_API_ORIGIN=https://focusflow.ysntrkc.dev` and
`VITE_NATIVE=tauri`, bundled into the app (no remote page is loaded, so the shell never runs code
it did not ship, and it boots offline without the service worker). The Rust side stays thin:
tray, menu, global shortcuts, notifications, secret storage, single instance, and a small tray
clock. Timer rules stay in the web code; Rust never talks to the API.

**Origins** — `useHttpsScheme: true`, so the app runs at `https://tauri.localhost` on Windows and
`tauri://localhost` on macOS. The Tauri CSP allows `connect-src` to Tauri IPC (`ipc:`,
`http://ipc.localhost`, `https://ipc.localhost`) and `VITE_API_ORIGIN` only. The
API's production CORS allows exactly those two origins plus the site itself, with
`allowCredentials` off (the web is same-origin and the desktop sends a bearer, never a cookie).

**Web changes (behind `VITE_NATIVE`, so the PWA build is unchanged)** — one module,
`src/native/tauri.ts`, imports `@tauri-apps/*`; the PWA build gets a no-op twin.

- API: `client.ts` builds URLs from `VITE_API_ORIGIN` and sends `credentials: 'omit'`. The refresh
  lock falls back to an in-process queue when `navigator.locks` is missing (a custom scheme is not
  guaranteed to be a secure context).
- Auth (§3.5 native transport): login, register, refresh and logout send
  `X-Refresh-Transport: body`; the returned refresh token is saved with `secret_set` after login,
  register and every refresh, sent in the body of refresh and logout, and deleted with
  `secret_delete` on logout, auth rejection of refresh (`401`/`403`), or a failed `secret_set`.
  Transient failures (`5xx`, `429`, network errors) keep the stored secret and cached offline
  session. At launch, no stored secret means signed out without calling `/auth/refresh`. A failed
  `secret_set` signs out cleanly (it never leaves a rotated-away token behind as the only copy).
- Secret storage: Windows Credential Manager through the `keyring` crate. On macOS the app is
  unsigned, so the login keychain would bind its ACL to a hash that changes with every build and
  prompt for the password after each update; until the app is signed, macOS keeps the refresh
  token in a `0600` file in the app data directory. This trade-off is written in the README.
- Links and clipboard: external links (return links, task links, the Assistants guide) open in the
  OS browser through the opener plugin; copy actions use the clipboard plugin. The Assistants MCP
  URL is built from `VITE_API_ORIGIN`, not `window.location.origin`.
- Reconnect: besides `online` events (unreliable after sleep in webviews), a window show or focus
  and the tray clock's wake signal trigger the same refetch and offline sync.
- The service worker is not registered; the PWA manifest is ignored.
- Notifications use the Tauri notification plugin, when the window is not focused, for online and
  offline completion alike; the completion sound plays only after a user gesture has unlocked
  audio, as in the browser.
- Presence pings keep their meaning (§3.8: the client is alive, not the page is visible), so they
  continue while the window is hidden; a webview that throttles them only produces the neutral
  "sessizdi" line. Real idle detection is 4b.

**Tray and tray clock** —

- The web sends `tray_state({status, phase, sessionId, endsAtEpochMs, pausedRemainingMs, taskTitle})` on every
  timer state change (instants converted with the existing server-clock offset). Rust ticks the
  tray once a second from that state, because hidden WKWebView and WebView2 pages throttle their
  timers; at `endsAt` Rust shows the completion notification itself (deduped by `sessionId`) and
  emits `timer-ended` that the web handles when it next runs (it would also expire the timer on its
  own when visible again). While idle the tray clock waits with a 15 s timeout and compares
  `SystemTime` against `Instant` across waits, emitting `system-wake` when wall-clock drift exceeds
  5 s. While a timer runs, Rust holds an App Nap activity on macOS so the tray clock keeps ticking.
- macOS: menu-bar text is the countdown (`24:13`, `‖ 24:13` when paused) next to a monochrome
  template icon; idle clears the title with `set_title(None)`. Windows: a multi-resolution `.ico`
  per state (idle, focus, break, paused) and a tooltip of at most 127 characters with the same
  text.
- Menu: the current task's title (disabled), Odaklan / Duraklat / Devam et (whichever applies),
  Molayı atla, Hızlı ekle, FocusFlow'u aç, Çıkış. A menu item emits an event that the web turns
  into the existing timer command (same idempotency and version rules as a click); if the webview
  is suspended the event waits for it.

**Window** — closing the window hides it (the timer keeps running in the tray); Çıkış quits.
Single instance: a second launch focuses the first. The window remembers its size.

**Global shortcuts** (registered at start; a registration failure shows once in Ayarlar and is
not fatal): `Ctrl+Alt+Shift+F` / `⌘⌥⇧F` start, pause or resume; `Ctrl+Alt+Shift+N` / `⌘⌥⇧N` show
the window and open quick capture. These avoid the common `⌘⇧N` (new folder, private window) and
`Ctrl+Shift+Space` (editor hints) bindings.

**Settings shortcut** — `⌘,` on macOS and `Ctrl+,` elsewhere open Ayarlar, as in most apps (not
global; only while FocusFlow is focused, and not while a dialog is open). On macOS the app menu
keeps Tauri's default items and adds "Ayarlar…" with `⌘,` after "About"; the menu shows the main
window and emits `menu-action: "settings"`. Windows and Linux have no menu bar, so the web view's
own keydown handler covers `Ctrl+,` there and in the browser.

**Builds** — GitHub Actions:
- PRs touching `desktop/`: Ubuntu with the WebKitGTK, `libxdo-dev`,
  `libayatana-appindicator3-dev` and `librsvg2-dev` packages runs `cargo fmt --check`,
  `cargo clippy -- -D warnings`, `cargo test` and `tauri build --debug --no-bundle`; a
  `windows-latest` job runs `cargo check` so Windows-only code compiles before a tag.
- `v*` tags (`release.yml`): after the desktop and mobile checks, a `create-release` job creates one
  draft GitHub Release; the macOS universal `.dmg` and Windows NSIS `.exe` legs and the Android job
  (§3.13) upload to it. `workflow_dispatch` dry runs of `desktop.yml` build the same bundles and upload them as workflow artifacts (kept 7 days)
  without creating a release. macOS runner minutes cost ten times Linux ones on a private repository, so
  macOS builds only there.
- Unsigned (owner decision 1). README: on macOS, open once, then System Settings → Privacy &
  Security → "Open Anyway" (or `xattr -dr com.apple.quarantine /Applications/FocusFlow.app`);
  on Windows, SmartScreen "More info → Run anyway". Windows notifications need the installed
  Start-menu shortcut, so testing uses the installed app, not a loose binary.

**Tests** — Rust unit tests for the tray clock (text for running, paused, idle; the completion
instant) and the icon state mapping; web tests for the native bridge (mocked `invoke`), the API
origin switch, the secret-backed auth paths (sign in saves, refresh rotates and saves, launch
without a secret stays signed out without a request, sign out deletes) and tray action → timer
command mapping. Live acceptance: the owner installs the `.dmg` and the `.exe`, signs in, runs a
focus from the tray with the window closed, gets the completion notification, and sees the
session in the browser.

**Out of scope (4b and later)** — idle detection, mini window, start at login, auto-update,
configurable shortcuts, Linux packages, code signing.

Draft 2 takes agy (`gemini-4-neon-high`)'s review (approve with fixes): a Rust tray clock instead
of a throttled 1 Hz webview push, auth through all four native-transport calls, macOS secret
storage while unsigned, pinned origins and credential-free CORS, the webview gaps (links,
clipboard, locks, reconnect), low-conflict shortcuts, current Gatekeeper steps and CI packages.
Its presence point did not hold: pings mean the client is alive (§3.8), by design.

**Implementation notes** — To avoid a startup race where global shortcut registration fails before
the webview registers its `shortcut-error` listener, Rust also keeps the error in managed state and
exposes `shortcut_error_get` for the webview to read once when **Ayarlar** opens. To avoid
main-thread deadlocks with Tauri's tray setters, `tray_state` only stores the incoming state and
notifies the tray clock condvar, while the clock thread computes diffs and dedupe state under the
mutex and drops the guard before calling any Tauri API. When the tray clock reaches `endsAt`,
`timer-ended` carries `{notified, sessionId, endsAtEpochMs}` so both Rust and the web enforce at
most one OS completion notification per `sessionId`. The `web/` Vite build omits
`<link rel="manifest">` and skips service-worker registration when `VITE_NATIVE=tauri`.

### 3.11 Phase 4b: desktop extras (draft 3)

Goal: the desktop notices when the owner walks away during a focus and asks whether that time
counts; a small always-on-top timer; the app starts at login and updates itself; the two global
shortcuts can be changed. Same shape as §3.10: timer rules stay in the web code and the api, Rust
stays thin and never talks to the API.

**Idle detection: "you were away 12 min — keep or discard?"**

- Rust reads the OS idle time (seconds since the last keyboard or mouse input): Windows
  `GetLastInputInfo` against `GetTickCount` (both 32-bit milliseconds that include sleep; the
  difference uses wrapping arithmetic), macOS
  `CGEventSourceSecondsSinceLastEventType(combinedSessionState, anyInputEventType)`. Small
  platform functions behind one `idle_seconds() -> Option<u64>`; other platforms return `None`
  (idle detection off). No idle crate, so the Linux CI build needs no new packages.
- **Span detection works on the last input instant, not on the idle counter, and on a clock that
  includes sleep but ignores wall-clock changes.** Every 5 s, outside the tray mutex, Rust samples
  `lastInputMono = monoNow − idle`, where `monoNow` is `GetTickCount64` on Windows and
  `mach_continuous_time` on macOS (both keep counting through sleep; neither moves when the user
  or NTP changes the wall clock). An away span is a forward jump of `lastInputMono` by at least
  the threshold: `[previous lastInputMono, new lastInputMono)`. A short input between two samples
  still moves it, so it is never missed, and a sleep needs no wake detection: the key press that
  wakes the machine is the new input and the last one before sleep is the old. Spans are turned
  into epoch milliseconds only when emitted (`SystemTime::now() − (monoNow − instant)`). Results
  are applied under the mutex only after re-checking the tray revision and session id.
- What a span belongs to: the tray clock keeps the focus `sessionId` of the current or most
  recent RUNNING focus, the start of its last running stretch (start or last resume) and the
  instant that stretch stopped (pause, finish, expiry, another session). A span counts when it
  overlaps that stretch; it is clipped to it and
  dropped when the clipped length is under the threshold. Detection keeps going after the session
  stops, so a return after the session expired is still caught. The tray payload gains
  `segmentStartedAtEpochMs` so Rust knows where the running stretch began. A normal IDLE (the
  session completed) keeps the pending state; sign-out calls a separate `idle_reset()`, and
  turning the setting off or a new focus session also clear it.
- When a span is found, Rust (with the guard dropped, as §3.10's notes require) emits
  `idle-returned {sessionId, fromEpochMs, toEpochMs}` to the main window only and shows it. The
  web converts each instant with `serverNow() + (epochMs − Date.now())` (its offset is kept on a
  monotonic base, so it is never added to an epoch directly), which keeps rule 1.
- Threshold: Ayarlar → Masaüstü, `Kapalı | 5 | 10 | 15 | 30` minutes, default 10 (reading a
  paper without touching the mouse is real work, so it is long and it only ever asks). The web
  stores it per device and sends it to Rust with `idle_config({thresholdSeconds | null})`.
- The sheet: "12 dk yoktun (14:05–14:17). Bu süre sayılsın mı?" with **Say** (default button;
  nothing happens) and **Çıkar**. Each span is its own entry in a queue (oldest first); spans are
  never merged, so work between them is never removed.
  - **Çıkar is online-only.** While the client is offline, has outbox entries, or has an offline
    sync pending or failed, the entry stays in the queue with Çıkar disabled ("Bağlantı gelince
    çıkarabilirsin"); it is never queued in the outbox, so it cannot race an offline sync
    (§3.8). Once the outbox and sync are clear the entry is evaluated again against the current
    server state.
  - The same focus is still RUNNING or PAUSED on the server: `EXCLUDE {sessionId, from, to}`
    (below), one atomic command. A network error retries the same `commandId` once online. A 409
    whose snapshot still has the same active session retries once with the new version (the
    range and session id are absolute, so a newer version is safe); any other 409 or 422 goes to
    the last case.
  - The session has ended and `GET /sessions/{id}` returns it as a counted `LIVE` session:
    `POST /sessions/{id}/exclude {from, to}` with its version.
  - Anything else (not found, `OFFLINE` or `MANUAL` source, flagged, or a refused request): the
    sheet says "Bu oturumu Geçmiş'ten düzeltebilirsin" and offers **Tamam**. Nothing is guessed.
- Presence pings (§3.8) are unchanged: they still mean "the client is alive". Idle detection is
  a prompt the owner answers, never an automatic edit.

**API changes (contract-first)**

- **One subtraction rule** for both endpoints below: remove `[from, to)` from every segment it
  intersects; a split keeps the original segment's `taskId`; empty pieces are dropped before any
  count. The removed time is the total positive intersection; zero removed time answers 422
  `INVALID_EXCLUDE` (a range in a gap between segments removes nothing and changes nothing).
- New timer command `EXCLUDE {sessionId, from, to}` (both instants required; online clients
  only, never in the outbox or the offline machine). Valid when the active session is a FOCUS with
  id `sessionId`, RUNNING or PAUSED, and `from < to ≤ server now`. Expiry runs first as for every
  command (an expired session → 409 with the completed snapshot); a `sessionId` that is not the
  active session → 409 with the snapshot. One transaction under the timer lock:
  - The subtraction applies to the closed segments and to the open segment `[segmentStart, now)`
    when RUNNING: if the range reaches into the open segment, its earlier part (if any) becomes a
    closed segment and the open segment restarts at `max(segmentStart, to)`.
  - RUNNING: `endsAt` moves later by the removed time. PAUSED: `pausedRemaining` grows by it.
  - Rule 6: at most 100 segments including the open one; a PAUSED result must leave room for the
    resume's segment (at most 99 closed). Otherwise 422 `SEGMENT_LIMIT`, timer unchanged.
  - It bumps the version, is idempotent by `commandId` and counts as a user change for offline
    adoption (rule 9) like every command.
  - New `contract/timer/exclude.json` cases (inside the open segment, across a task switch, paused
    cut, paused split keeping the task, range in a gap → 422, future `to` → 422, after expiry →
    409, wrong session → 409, segment limit running and paused → 422) run through the api
    machine and the web machine's validation (the web uses it to predict the result, not to queue
    it). Adoption after an `EXCLUDE` the device saw and store-separately after one it did not are
    api integration tests.
- `GET /sessions/{id}` (owner-scoped; 404 when missing or deleted) returns the session with its
  `version` and `source`, so the client checks it before editing.
- `POST /sessions/{id}/exclude {from, to}` (If-Match) applies the subtraction to a finished
  session: only counted sessions with `source = LIVE` (an `OFFLINE` or `MANUAL` session or a
  flagged one answers 409; History's delete and add-by-hand stay the general correction); at most
  100 resulting segments (else 422). A new `FocusSession.exclude(segments)` keeps `startedAt`,
  `endedAt`, the outcome and the attendance fields (removing a middle part is not a confirmation
  of the rest); the existing body-less `/trim` keeps its semantics. Under the user's session-edit
  lock; under one minute left deletes the session; marks it edited (so a later adoption cannot
  replace it, §3.8); `session-changed` after commit.
- `docs/openapi.json` and `web/src/api/types.ts` regenerate in the same commit.

**Mini window**

- A second window, label `mini`: 264×76, transparent with rounded corners, always on top, no
  decorations, not in the taskbar, not resizable, draggable by its body (`data-tauri-drag-region`),
  position remembered by the window-state plugin. On macOS it floats over other apps' full-screen
  Spaces too: macOS keeps a regular window of an inactive app out of those Spaces even with
  `FullScreenAuxiliary`, so the window is turned into a non-activating `NSPanel`
  (`tauri-nspanel`, which needs `macOSPrivateApi`) at status level that joins all Spaces, stays
  put in Mission Control, is skipped by window cycling and does not hide when FocusFlow is
  inactive. It is shown with `orderFrontRegardless`, never activating the app, so opening it or
  clicking its buttons (first click accepted) does not pull the user out of the full-screen app. Toggled from the tray menu ("Mini zamanlayıcı") and a button on the timer;
  closed with its own ×.
- It is a pure view of the tray clock: a second HTML entry, `web/mini.html`, built beside
  `index.html` (multi-page `build.rollupOptions.input`, only when `VITE_NATIVE=tauri`). It never
  boots the app (no auth, no API, no service worker, no stored secret), so two webviews never race
  over the rotating refresh token. On load it first listens to `mini-state` (emitted to the `mini`
  window only: the `TrayStatePayload`, the display string and the tray `revision`, once a second
  while running and on every change), then calls `mini_snapshot()` for the current state (an IDLE
  or PAUSED clock may send nothing for a long time); it keeps whichever has the higher revision.
- Its buttons call `mini_action(action)` (Odaklan / Duraklat / Devam et), which Rust forwards as
  the existing `tray-action` event to the main window (same command path, idempotency and version
  rules as the tray menu), `mini_open_main()` and `mini_close()`.
- Content: countdown (smaller when the text is long, e.g. paused flow), phase dot (focus / break /
  paused colours as the web), task title (one line, ellipsis), a round play / pause button and
  small × and "Aç" icon buttons, dimmed until hovered. Idle: "Hazır" and Odaklan. Turkish text, the web's theme.
- **Command isolation.** Tauri 2 exposes every `invoke_handler` command to every window unless
  the app's commands are declared in `build.rs` with `AppManifest::commands` and granted by
  capability. So `build.rs` declares all app commands; the `main` capability grants the existing
  ones plus the new main-only ones (`idle_config`, `shortcuts_get`, `shortcuts_set`,
  `mini_toggle`, autostart and updater permissions); the `mini` capability grants only
  `mini_snapshot`, `mini_action`, `mini_open_main`, `mini_close`, event listen and
  `core:window:allow-start-dragging`. A test over the capability files keeps `mini` away from
  `secret_*`, `shortcuts_set` and the updater.

**Start at login** — `tauri-plugin-autostart` (macOS LaunchAgent, Windows Run key) with the
`--autostart` argument, a switch in Ayarlar → Masaüstü, default off. The main window is created
with `visible: false`; setup shows it unless the process was started with `--autostart`. The
window-state plugin restores size and position but not visibility (`StateFlags::all() &
!VISIBLE`). The single-instance callback ignores a second launch whose arguments contain
`--autostart` and shows the window otherwise. The hidden window still runs the web app, so the
timer, tray and sync work.

**Auto-update**

- `tauri-plugin-updater` + `tauri-plugin-process` (relaunch). The repository is private, so the
  GitHub Release asset URLs need auth and cannot be the update feed. The feed is static on the
  server: `https://focusflow.ysntrkc.dev/desktop/latest.json`. `deploy/nginx-focusflow.conf` gains
  `location ^~ /desktop/ { alias /var/www/focusflow-desktop/; }` (site headers included,
  `Cache-Control: no-cache` on `latest.json`), outside the web root that `deploy.sh` replaces
  with `rsync --delete`. `server-bootstrap.sh` creates the directory; the README lists the
  one-time nginx update for the existing server.
- Signing: a Tauri updater key pair. The public key is in `tauri.conf.json`; the private key and
  its password are GitHub secrets (`TAURI_SIGNING_PRIVATE_KEY`,
  `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`) passed only to the tag-release build step, plus a `0600`
  copy on the owner's machine, never in the repository. `bundle.createUpdaterArtifacts: true`;
  the `workflow_dispatch` dry run builds with
  `--config '{"bundle":{"createUpdaterArtifacts":false}}'` and no secrets.
- Bundles: macOS `--target universal-apple-darwin --bundles app,dmg` (the updater tarball comes
  from the `.app`), Windows **NSIS only** (`--bundles nsis`; MSI is dropped so one installer type
  owns the install and the feed). The tag job first checks that `vX.Y.Z` equals the
  version in `desktop/package.json`, `Cargo.toml`, `tauri.conf.json` and
  `mobile/gradle.properties`, and each release leg
  fails unless its updater bundle and `.sig` exist after the build.
- The publish script does not verify signatures cryptographically: the app verifies each
  download against the public key before installing, so a bad signature fails the install and
  cannot run code (accepted; live acceptance covers one real update).
- Publishing stays manual like the api deploy: `deploy/publish-desktop.sh <tag> [--dry-run]`
  (run from the owner's machine, which has `gh` and SSH to the server) downloads the release's
  `.app.tar.gz`, NSIS `.exe` and their `.sig` files with `gh release download`, refuses to go on
  when any is missing or the version is not SemVer, writes `latest.json` (`version`, `pub_date`
  in RFC 3339, `notes` from the release body, platforms `darwin-aarch64` and `darwin-x86_64`
  both pointing at the universal tarball and `windows-x86_64` at the installer, each
  `signature` being the `.sig` file's content and each `url` under `/desktop/<version>/`),
  uploads the version directory, replaces `latest.json` last by an atomic rename, fetches it back
  over HTTPS to check, and keeps the two newest version directories. `--dry-run` writes
  `latest.json` locally and uploads nothing.
- Client: checks at launch and every 6 h. An available update shows once as a quiet banner and in
  Ayarlar → Masaüstü ("Sürüm 0.3.0 hazır — Yükle ve yeniden başlat"). It never installs while a
  timer is RUNNING or PAUSED: the button is disabled with the reason, the timer is checked again
  when the download finishes, and starting a timer is blocked while the install runs (on Windows
  the passive NSIS installer, `installMode: "passive"`, closes the app itself). A failed check is
  one line in Ayarlar; a failed install shows the error and the manual path (the installer on the
  GitHub Release).
- macOS stays unsigned (owner decision 1): the updater signature is Tauri's own and independent
  of Apple code signing. The README documents the manual `.dmg` reinstall if an in-place update
  is refused; live acceptance checks the replacement in `/Applications`, the relaunch, and that
  the stored refresh token survives (§3.10's `0600` file).
- Versions: `desktop/package.json`, `Cargo.toml`, `tauri.conf.json` and `appVersion` in
  `mobile/gradle.properties` carry one version; a test in the desktop gate fails when they differ.
  The first release with the updater is `desktop-v0.2.0`; shared releases start with `v0.5.0`.

**Configurable shortcuts** — Ayarlar → Masaüstü lists both shortcuts with "Değiştir" (records
the next key combination: at least two modifiers plus a letter, digit or F-key; Escape cancels)
and "Varsayılana dön". Rust owns them in managed state: the global-shortcut handler looks the
pressed shortcut up in that state, never in values captured at start. `shortcuts_set({toggle,
capture})` rejects equal or invalid pairs, unregisters the old pair, registers the new one and,
on any failure, unregisters whatever of the new pair did register and restores the old pair,
returning the error ("Bu kısayol başka bir uygulamada kullanılıyor"). The pair persists in
`shortcuts.json` in the app config directory (atomic write; a failed write is reported and the
live pair rolled back) and is read at start (§3.10's startup error path still applies). If the
rollback itself fails, the error says which shortcuts are now unregistered and the same text is
stored for `shortcut_error_get`, so Ayarlar shows it until a later set succeeds.

**Ayarlar → Masaüstü** (only in the Tauri build) — idle threshold, start at login, the two
shortcuts, app version and update status. The section replaces §3.10's one-line shortcut error.

**Tests** — Rust: span detection as a pure function over samples (threshold jump, a short input
between samples, sleep as one jump, wall-clock step backwards, tick wrap on Windows, clipping to
the running stretch, return after expiry, no span after sign-out or a new session, one event per
span); shortcut parsing, validation and rollback; capability isolation; version sync. api:
`EXCLUDE` and `/sessions/{id}/exclude` service, controller and integration tests (adoption after
an `EXCLUDE` included) plus the new contract cases. web: the sheet's three paths, its queue, its
offline behaviour and the time conversion; the mini entry from `mini_snapshot` and `mini-state`;
the Masaüstü section; update rules (never while a timer is active, START blocked during the
install); the native bridge additions. Script: `publish-desktop.sh --dry-run` against a real
release. Live acceptance: the owner walks away 12 minutes during a focus and gets the sheet;
Çıkar moves `endsAt` and History shows two segments; the mini window floats over a full-screen
editor; a login starts the app hidden in the tray; `desktop-v0.2.1` installs over
`desktop-v0.2.0` from Ayarlar on both machines and stays signed in.

**Out of scope** — Linux packages, code signing and notarisation, a distraction blocker,
idle detection on the web (a browser cannot read OS input).

Draft 2 takes Codex `gpt-6.3-astra`'s review (rework): one atomic `EXCLUDE` per away span
instead of a backdated pause plus resume (which could remove time worked after the return),
spans never merged, a session-level exclude only on server-held live sessions, span detection by
the last input instant (sleep on Windows, short inputs), command isolation through the app
manifest, the mini snapshot and window commands, hidden autostart, NSIS-only updater artifacts
with signing secrets kept to the release step, and a checked publish script.

Draft 3 takes the second review (rework): Çıkar is online-only and never queued, so it cannot
race an offline sync; one subtraction rule that removes only real intersections, keeps task ids
and leaves a paused session room to resume; a separate `FocusSession.exclude` that keeps the
outcome and attendance; `GET /sessions/{id}`; spans measured on a sleep-inclusive monotonic
clock; `idle_reset` for sign-out; the mini window listens before it reads; shortcut rollback
failures surfaced; release legs check their updater artifacts.

### 3.12 Phase 5: long-project insight (draft 3)

Goal: answer the third daily question, *am I on track for the deadline*, and let the work that
happens off the timer (training runs, writing) show up next to it. Three pull requests, in this
order, so the deadline answer ships first:

- **5a** — estimates, milestones, the forecast and its one line on Today.
- **5b** — scripts: scoped personal tokens, experiment runs, word counts, the CLI.
- **5c** — flow mode, focus rating and distractions, the Analiz page.

Same conventions as §3.7 and §3.8.

**Estimates (5a)**

- Tasks gain `estimateMinutes` (1–10 000, nullable; separate from `focusMinutes`, the per-task
  session length). Task rows show "1 sa 20 dk / 3 sa" when an estimate exists.
- *Estimate accuracy* of a set of tasks is the sum of their all-time focused time divided by the
  sum of their estimates (not an average of ratios), over the tasks that have an estimate and
  focused time above zero (a task completed off the timer would otherwise read as free).
- The week's done tasks (`WeekTasks.DoneTask`, `completedAt` in the week) gain `estimateMinutes?`
  and `focusedSeconds` (all time). That changes `WeekResponse` and MCP `get_week`'s `tasksDone`,
  so `docs/openapi.json` and the web types are regenerated. The Week page shows estimate and
  actual per done task; the weekly Markdown gains one line when the week's done tasks give an
  accuracy: "Tahmin isabeti: 1,4 (%40 uzun sürdü)", "0,8 (%20 kısa sürdü)", "1,0 (tam tuttu)".
- MCP `list_tasks` and `get_task` gain `estimateMinutes` and `milestoneId`.

**Milestones (5a)**

- `milestones {id (client UUIDv7), projectId, title ≤ 120, dueOn, estimateHours? (integer
  1–2 000), doneAt?, version, deletedAt}`. The project is fixed at creation and must be an active
  (not deleted) project of the user, archived or not. `dueOn` may be in the past (the milestone
  is then overdue).
- `GET /milestones?projectId&state=open|all`: without `projectId`, the milestones of every
  unarchived active project of the user; with it, that project's (archived included; 404 for a
  deleted or foreign project). `state=open` (default) leaves out done ones. Ordered by `dueOn`,
  then `id`; every item carries its forecast. `POST /milestones`; `PATCH /milestones/{id}`
  (If-Match; `title`, `dueOn`, `estimateHours` (null clears), `done: boolean`: the server stamps
  `doneAt` from its clock, `false` clears it); `DELETE /milestones/{id}` (If-Match, soft).
- Tasks gain `milestoneId`: an active milestone of the task's own project, else 422. Within one
  PATCH the project is applied first and `milestoneId` is checked against the result; changing the
  project without `milestoneId` clears the link; `milestoneId: null` clears it. Status changes and
  task deletion never touch the link, so done, dropped and deleted tasks keep their focus in the
  milestone's history.
- Deleting a milestone clears `milestone_id` on every task linked to it, deleted or not, and
  advances the versions of the non-deleted ones, in the same transaction.
- Deleting a project that still has active milestones (done or not) answers 422, as a project
  with active tasks does: delete the milestones or archive the project. Milestones of an archived
  project stay but leave the default list and the Today line.
- Locks follow the tag pattern (`TaskService.update`): a task create or PATCH that names a
  milestone locks it `FOR SHARE` before the task; milestone deletion locks the milestone
  `FOR UPDATE`, then its linked tasks. Milestone creation and project deletion serialise on the
  project's row lock (`ProjectReferences.requireActive`), so neither can leave a milestone in a
  deleted project.
- Web: milestones live on the Görevler page; there is no separate project page. Selecting a
  project in `ProjectsSection` shows its "Kilometre taşları" block (title, due date, focused
  against estimate as a progress bar, the status text below) and a milestone sheet (create, edit,
  mark done, delete). The sheet shows the linked task count; with none it says "Bağlı görev yok —
  ilerleme görünmez" and offers the project's open tasks as a checklist to link (one task PATCH
  each). The task edit sheet gains a milestone picker (the task's project's open milestones).

**Forecast (5a)** — computed on read in the user's time zone, never stored. Durations are whole
seconds (`…Seconds`, long) like the rest of the API and MCP; the UI rounds them. Per project, over
its open (not done) milestones:

- *Focused* (history): counted focus (`ELIGIBLE_SEGMENTS`: no unresolved overlapping session) on
  segments whose task is currently linked to the milestone, whatever the task's status, deleted
  tasks included (attribution follows current assignment, as the week's projects do, §3.8).
- *Remaining work* and `basis` (open linked tasks are INBOX, TODO, DOING or WAITING, not deleted):
  - `MILESTONE` when the milestone has an estimate: `max(0, estimateHours × 3600 − focused)`;
  - otherwise `TASKS` when at least one open linked task has an estimate: the sum over those of
    `max(0, estimateMinutes × 60 − the task's all-time focus)`;
  - otherwise none (`basis` null).

  The response also reports `linkedTasks`, `openTasks`, `unestimatedOpenTasks` and
  `overEstimateOpenTasks` (open tasks whose focus has reached their estimate). `partial` is true
  when the basis is `TASKS` and either of the last two is above zero, or when another open
  milestone of the project due on or before its date (the set its demand sums) has no basis or is
  partial: part of the work has no number. A `COMPLETE` milestone without a basis has no work
  left, so it does not make later ones partial.
- *Pace* (`paceSeconds` per week, `paceSource`) looks at the last four complete local weeks
  (Monday to Monday; week rule of §3.8: a session counts in the week of its start):
  - `HISTORY` when the project's first counted focus ever started before the current week: its
    counted focus in those four weeks divided by how many of them end after that first focus
    (1–4). The week of the first focus counts whole, so a project started mid-week reads slightly
    slow. A project with history but no focus in those weeks has pace 0: idle work falls behind,
    it never reads as on track.
  - `GOAL` when the project has no counted focus before the current week (new, or never
    focused): the weekly goal divided by one more than the number of projects with counted focus
    in those four weeks.

  | Project | First counted focus | Focus in the last four weeks | Pace |
  |---|---|---|---|
  | steady | 9 weeks ago | 20 h | `HISTORY`, 20 h / 4 = 5 h |
  | young | 2 weeks ago | 6 h | `HISTORY`, 6 h / 2 = 3 h |
  | idle | 9 weeks ago | 0 | `HISTORY`, 0 |
  | new | this week, or never | 0 | `GOAL`, weekly goal / (n + 1) |
- *Days and capacity*: `daysLeft = dueOn − today` in local dates (0 = due today, negative =
  overdue); `capacitySeconds = pace × max(0, daysLeft + 1) / 7`. Today counts as a whole day
  although part of it is spent and its focus is already in *focused*, so capacity is slightly
  optimistic; accepted.
- *Demand is cumulative*: the open milestones of a project are ordered by `dueOn`; a milestone's
  demand is the remaining work of every open milestone due on or before its date (one without a
  basis adds nothing and makes the later ones partial), so two milestones never spend the same
  hours. `gapSeconds = capacity − demand`.
- `status`, first match wins:
  1. `DONE`: `doneAt` set.
  2. `COMPLETE`: no open linked task, and either the milestone estimate is used up or there is no
     milestone estimate and at least one linked task is DONE. The work looks finished; the UI
     asks "Bitti mi?" with a done button.
  3. `NO_ESTIMATE`: no basis.
  4. `OVERDUE`: `daysLeft < 0` and remaining work above zero.
  5. `OVER_ESTIMATE`: remaining work zero while open linked tasks remain.
  6. `BEHIND`: gap below zero.
  7. `AHEAD`: gap above 20 % of demand, and not partial (a partial forecast never claims to be
     ahead).
  8. `ON_TRACK`.

  After rules 2 and 5, remaining work and so demand are above zero for the last three. Fields:
  `status`, `basis`, `partial`, `focusedSeconds`, `remainingSeconds`, `demandSeconds`,
  `capacitySeconds`, `gapSeconds`, `paceSeconds`, `paceSource`, `daysLeft` and the four task
  counts. Without a basis, and on `DONE`, the remaining, demand, capacity and gap fields are null;
  `focusedSeconds`, `daysLeft` and the counts are always present.
- *Reading it*: one read-only `REPEATABLE_READ` transaction and a fixed number of queries whatever
  the number of milestones: (a) per project, counted focus in each of the last four complete
  weeks (`width_bucket` over the five Monday midnights, as `byDayAndTask`) and the start of its
  first counted focus ever; (b) focus per milestone through `tasks.milestone_id`; (c) the open
  linked tasks' estimates and all-time focus. All three reuse `FocusedTimeRepository`'s
  `ELIGIBLE_SEGMENTS`. A pure `ForecastCalculator` (today from the injected `Clock`, the query
  results as input) applies the rules above.
- **Today's line**: the candidates are the open milestones of the planned tasks' projects, or,
  when those have none or the plan is empty, of every unarchived project. The line shows the
  nearest by `dueOn` (then `id`), so an overdue one comes first. Text: "Bölüm 3 — 12 gün kaldı,
  6 sa geride", the days part being "12 gün kaldı", "bugün" or "3 gün gecikti", the state part:

  | Status | State |
  |---|---|
  | `OVERDUE` | "6 sa iş kaldı" |
  | `BEHIND` | "6 sa geride" |
  | `AHEAD` | "4 sa önde" |
  | `ON_TRACK` | "yolunda" |
  | `OVER_ESTIMATE` | "tahmin aşıldı" |
  | `NO_ESTIMATE` | "tahmin yok" |
  | `COMPLETE` | "bitti mi?" |

  Amounts under an hour are minutes ("40 dk geride"). A partial forecast appends "· tahmin
  eksik". When later candidates are `BEHIND` or `OVERDUE` a badge counts them ("+2 geride"), so a
  comfortable near milestone cannot hide a late one.
- One tap on the line, while the timer is idle, starts a focus of the usual length (the task's
  `focusMinutes`, else the setting) on the milestone's first ready task: linked, not deleted,
  `DOING` before `TODO` (`INBOX` and `WAITING` are not ready to work on), then `dueOn` with nulls
  last, `createdAt`, `id`. With no such task, or a timer already running, it opens the milestone
  sheet on Görevler.
- MCP (§3.9) gains `list_milestones` (`projectId?`, `state?`; id, project, title, due date,
  status, `basis`, `partial` and the numeric forecast fields; no task titles, no links), read
  scope. The same pull request adds milestones and forecasts to `READ_SCOPE_DESCRIPTION`
  (`assistants/scopeCopy.ts`, "kilometre taşlarını ve tahminlerini") and to
  `McpController.INSTRUCTIONS`. Existing grants keep working without a new consent: a grant is
  for reading the user's FocusFlow data, what 5a and 5b add is of the kinds it already shares
  (titles, dates and numbers, never notes or links), and the Asistanlar page shows the current
  description to every user.

**Write-scoped tokens (5b)**

- Personal tokens gain scopes chosen at creation: `read` (MCP, as now), `runs:write`,
  `words:write`; at least one. The `scopes` column exists since V9 with a check that allows only
  `read`; V11 widens the check for `api_tokens` and keeps `oauth_tokens` at `read` only. Existing
  tokens keep `read`. The Asistanlar page's token form gets three checkboxes and shows each
  token's scopes.
- Authentication returns the token's scopes with its user. `/mcp` requires `read`: a valid
  write-only token gets 403 with `WWW-Authenticate: Bearer error="insufficient_scope"`.
- Script endpoints live under `/api/v1/ingest/**` in their own security chain, `@Order(2)` between
  the MCP chain (1) and the general chain (now 3, which matches everything left): it accepts
  only `ff_pat_…` tokens, permits only the listed method and route pairs (anything else 404),
  answers 401 for a missing or invalid token and 403 for a missing scope. Limits: 120 requests
  per minute per token, 30 failed authentications per minute per address, bodies ≤ 64 KiB (413),
  429 with `Retry-After`. The `/api/**` chain keeps refusing tokens. OAuth tokens never carry
  write scopes.
- Every link a script sends is owner-checked: `projectId` and `taskId` must be the token user's
  active rows; `project` (a name, compared case-insensitively with surrounding spaces ignored)
  must match exactly one active project of the user (422 for none or several).
- MCP data growth: the `read` scope now also covers runs (below). `READ_SCOPE_DESCRIPTION` and
  `McpController.INSTRUCTIONS` add them as 5a added milestones; existing grants keep working on
  the same ruling (5a, MCP).

**Experiment runs (5b)**

- `experiment_runs {id (client UUIDv7, idempotent), name ≤ 120, status: RUNNING | SUCCEEDED |
  FAILED | LOST, startedAt, finishedAt?, lastHeartbeatAt?, projectId?, taskId?, host ≤ 60?, note ≤
  500?, metrics jsonb, version, deletedAt}`. `metrics` is a flat object of at most 50 keys
  (≤ 40 characters) whose values are numbers or strings ≤ 200 characters.
- Ingest: `PUT /ingest/runs/{id}` creates or updates (`projectId` or `project`, `taskId`, `name`,
  `status`, `startedAt`, `finishedAt`, `metrics`, `note`, `host`); `POST
  /ingest/runs/{id}/heartbeat` → 204. `startedAt` defaults to server now on create and is fixed
  after it (a different value later → 409). Metrics merge key by key.
- Transitions (each a conditional, atomic update; the response is the stored run):

  | From | Allowed | Notes |
  |---|---|---|
  | (none) | RUNNING, SUCCEEDED, FAILED | a run may be reported after the fact |
  | RUNNING | RUNNING again (200, metrics and note merge), SUCCEEDED, FAILED, LOST (sweep only) | `finishedAt` defaults to server now; LOST sets it to the last heartbeat (`startedAt` without one) |
  | LOST | RUNNING (heartbeat or PUT; clears `finishedAt`, a PUT also stamps the heartbeat so the next sweep does not take it back), SUCCEEDED, FAILED | a real finish after silence wins |
  | SUCCEEDED / FAILED | same status again → 200, metrics and note merge | other status → 409; heartbeat → 409 |

  A repeated finishing PUT (lost response) is therefore a success, and a late RUNNING or
  heartbeat can never reopen a finished run.
- Sweep every 5 minutes: `RUNNING` with a heartbeat older than 30 minutes, or with no heartbeat
  and started more than 72 hours ago, becomes `LOST`.
- Web: `GET /runs?from&to` (≤ 62 days), `GET /runs/{id}`, `PATCH /runs/{id}` (name, note,
  project, task; status `FAILED` to end a lost or stuck run), `DELETE /runs/{id}`. History draws
  runs as thin bars on the day timeline beside sessions; Today lists running ones ("train-model —
  3 sa 12 dk"). Run time never counts as focus.
- `run-finished {runId, name, status, durationSeconds, metrics}` (at most three numeric metrics;
  `durationSeconds = finishedAt − startedAt`) over SSE after commit when a transition takes a run
  into SUCCEEDED, FAILED or LOST; a repeated finish of the same status emits nothing. Clients
  notify ("Deney bitti: train-model, 12 sa 4 dk, val_ssim 0,71"), deduped per run ID and status
  in local storage (last 200). The stream does not replay events, so on every (re)connect a
  client asks `GET /runs?finishedSince=<its last seen finish, at most 24 h back>` and notifies for
  unseen ones. `finishedSince` stands alone: combined with `from` or `to` it answers 400.
- MCP gains `list_runs` (`from`, `to` ≤ 31 days, `projectId?`, `status?`, cursor paging, 256 KiB
  cap): id, name, status, started, finished, project, task and numeric metrics only; `note`,
  `host` and string metrics never leave through a token (they can hold paths or links).

**Word counts (5b)** — `word_counts {id, projectId, countedAt, words (0–10 000 000), source ≤
60?}`; `POST /ingest/word-counts {projectId | project, words, countedAt?, source?}` (scope
`words:write`; one row per project and UTC minute, upserted atomically; a count whose `countedAt`
is older than the stored one for that minute does not replace it). Web: `GET
/projects/{id}/word-counts?from&to`; the project's block on Görevler shows a words-over-time line
and today's change; the week summary and Markdown gain "Yazım: +1 240 kelime" per project with
counts. Milestones gain `targetWords?` (1–1 000 000) here, and their forecast gains `words
{latest, target}` once the project has counts; the milestone shows `words / targetWords`. A
period's change is its latest count minus the last count before the period; with no earlier
count it is measured from the period's first count and marked "(ilk ölçümden beri)".

**CLI (5b)** — `tools/ff.py`, one Python 3 file, standard library only, configured by
`FOCUSFLOW_TOKEN` and `FOCUSFLOW_URL`: `ff run --name train-model [--project Tez] [--metrics-file
out/metrics.json] -- python train.py …` creates the run, heartbeats every 5 minutes and finishes
with the exit status. The wrapped command runs exactly once and is never delayed or failed by
FocusFlow: API calls run on a background thread with a 5 s timeout and at most three retries
(≤ 20 s per call), then give up with one warning on stderr. `FOCUSFLOW_TOKEN` is removed from
the child's environment. SIGINT and SIGTERM are forwarded to the child; `ff` exits with the
child's code (128 + n for a signal). A missing or malformed metrics file is a warning; the run
finishes without metrics. HTTPS is required except for `localhost` (`127.0.0.1`, `::1`), and redirects are not
followed. `ff run start|finish|metrics` (for scripts that cannot be wrapped) and `ff words
--project Tez <count>` report failures with a non-zero exit. README section with a `texcount
-total -sum -brief main.tex` example; `--help` in English.

**Flow mode (5c): count up, nudge, never cut off silently**

- `START` gains `mode: TIMED | FLOW` (default `TIMED`). `FLOW` is valid for `FOCUS` only and
  takes no `durationSeconds`; `TIMED` requires it. The server sets `endsAt = startedAt + 3 h`
  (the existing 10 800 s ceiling), so expiry, pause, resume, switch task, `EXCLUDE` (§3.11) and
  the tray clock keep their rules. Clients draw a flow as **focused time so far** (closed segments
  plus the open one), never as `3 h − remaining`, so an `EXCLUDE` that moved `endsAt` cannot skew
  it.
- `FINISH` on a flow focus stores `COMPLETED` (ending a flow is the normal end); rule 7's
  one-minute floor still discards. `EXTEND` on a flow answers 422 after the expiry check (an
  expired flow answers 409 like every command).
- **Reaching the cap is not a normal end:** a flow completed at `endsAt` is stored
  `AUTO_COMPLETED` with `attendedUntil` = the time of the last user command on that session
  (start, resume, switch, exclude), whether or not presence pings arrived, so the end sheet and
  History offer **Kırp** (§3.8). Three silent hours are a forgotten timer, not proof of work.
  `TimerStateMachine.expire`, which looks only at `lastSeenAt` today, gains a flow branch, and §3.3
  rule 5 names the exception. Pings did arrive, so the end sheet and History do not show the
  silent-device line; they say "Akış 3 saat sınırında durdu; son işlem 05:12".
- Offline (rule 9): `TimerSnapshot`, `LiveState` and `OfflineSession` carry `mode`;
  `OfflineSession.outcome` gains `AUTO_COMPLETED` with `attendedUntil`, so a cap reached offline
  keeps the same trim offer (the TypeScript machine records it). Validation adds the flow budget:
  closed segments plus the open segment's time to `endsAt` (or the paused remainder) at most
  10 800 s, and a finished flow's segments at most 10 800 s; an upload without `mode` for a session
  the server holds as `FLOW` is stored separately. An uploaded `AUTO_COMPLETED` is valid only for
  a `FLOW` session and requires `attendedUntil` within the session (422 otherwise), so a timed
  session that ran out silently on a device still uploads as `COMPLETED`, as before 5c.
- Clients older than 5c draw a flow as a three-hour countdown (rule 1: `endsAt − now`). The web
  updates on reload and the desktop through its updater, so the gap is short; accepted.
- Shared validation codes in both machines and the contract runners (`FLOW_DURATION`,
  `DURATION_REQUIRED`, `FLOW_EXTEND`, plus the existing ones), pinned by
  `contract/timer/flow.json`: start, pause across an hour, finish = completed, extend → 422,
  expired extend → 409, duration → 422, cap expiry = auto-completed with the cutoff, break
  suggestion. The web contract runner maps every 422 code, not only `SEGMENT_LIMIT`. The Java
  duration checks move from `TimerCommand.validateArguments()` (called by the controller) into the
  state machine, so the Java contract runner meets `DURATION_REQUIRED` and `FLOW_DURATION` too.
- After a flow focus `suggestedBreakSeconds = clamp(round(focused / 5), 5 min, 30 min)` is stored
  in the timer state and carried by the snapshot and `LiveState` (null after a timed focus); the
  timer and the end sheet start breaks with it. The cycle advances as for a timed focus.
- Nudges: at the user's `focusMinutes` and every 25 minutes after, one notification and a soft
  chime ("50 dk oldu — mola ister misin?"), no action needed. On desktop the Rust tray clock
  sends them (the webview may be throttled), deduped by `(sessionId, threshold)`; the tray
  payload gains `mode`, `focusedBeforeMs` (`segmentStartedAtEpochMs` exists since 4b)
  and `focusMinutes` (the user's setting, so the tray knows the first threshold), and
  the tray and mini window show `↑ 50:12` (`‖ ↑ 50:12` paused).
- UI: an "Akış" choice next to the presets; History marks flow sessions.

**Rating and distractions (5c)** — sessions gain `rating` (1–5, nullable) and `distractions`
(0–99, nullable), set through `PATCH /sessions/{id}`. The end sheet asks "Odak nasıldı?" with five
buttons (optional; the sheet closes without it). A "Dağıldım" button on the timer increments a
per-session counter kept in the client until the session ends (a self-observation aid, not a
record; lost with the tab by design); the sheet shows and sends it.

**Analiz page (5c)** — `GET /insights?weeks=12` (4–52) → `{heatmap: [{weekday, hour,
focusedSeconds, avgRating?}], weeks: [{weekStart, focusedSeconds, goalSeconds}], byProject:
[{projectId?, name, weeks: [seconds]}], estimateAccuracy: {tasks, ratio}?}`. `estimateAccuracy`
uses 5a's definition over the tasks completed in the window.

- Weekly numbers keep the week rule (§3.8: a session counts in the week of its start), so they
  equal the Week page. The heatmap is different on purpose: it splits each segment across the
  local hours it covers (a 23:30–00:30 focus lights two cells on two weekdays); a repeated hour
  on the DST change merges into one cell. The page says "saat bazında" under it.
- One SQL query per section, narrowed by user and range first, splitting segments only into the
  hours they intersect (`generate_series` in the user's zone); never 52 calls of the week service.
  Checked with `EXPLAIN ANALYZE` on 52 weeks of synthetic data against the production settings
  (`-Xmx256m`, PostgreSQL tuned small, §3.6).
- The page: a 7×24 best-hours heatmap, a bar chart of weeks against the goal, per-project lines,
  estimate accuracy. Plain SVG, no chart library.

**Migrations** — V10 (5a): `tasks.estimate_minutes`, `tasks.milestone_id`, `milestones`. V11
(5b): `api_tokens` scope check widened, `milestones.target_words`, `experiment_runs`,
`word_counts`. V12 (5c):
`timer_states.mode`, `timer_states.suggested_break_seconds`, `timer_states.last_command_at` (the
time of the last user command on the session, the flow cap's `attendedUntil`, kept apart from
`last_seen_at` because presence pings must not move it), `focus_sessions.mode`, `rating`,
`distractions`.

**Tests** — 5a: `ForecastCalculator` table-driven (every status in precedence order including
`COMPLETE`, both bases, `partial` capping `AHEAD` and carried to later milestones, cumulative
demand with two milestones on one date and on two dates, missing and exhausted estimates, pace
for a steady, a young, an idle and a new project with the `GOAL` share, a past due date, due
today, time zone day boundaries); ITs: an overlapping unresolved session left out and a deleted
task's focus counted, a milestone of another user or another project → 404 / 422, `If-Match`
conflicts, the project-then-milestone PATCH order, milestone delete clearing links on deleted
and live tasks, concurrent milestone delete and task link, project delete with milestones → 422,
archived projects off the default list, a fixed query count for one and for many milestones,
estimate accuracy and its Markdown line, `get_week` and `list_tasks` fields, `list_milestones`
fields (no task titles, no links); web: estimate rows, the milestone block and sheet with the
linking checklist, Today's line for every status with and without a plan, the "+N geride" badge,
the one-tap target, `READ_SCOPE_DESCRIPTION`. 5b: chain order and refusal (`/api/**` refuses
tokens, ingest refuses JWTs and never falls through to the general chain, write-only token on
`/mcp` → 403), scopes, rate limits, ownership and ambiguous names, the transition table
including a repeated RUNNING, a repeated finishing PUT that emits nothing and a late heartbeat,
the LOST sweep and its `finishedAt`, word-count upsert and change, `run-finished` and the
reconnect catch-up, `finishedSince` with `from` → 400; MCP `list_runs` field list; CLI `python -m
unittest` against a local stub server (a succeeding, a failing and a signalled child, a dead
server, a malformed metrics file, the token absent from the child's environment). 5c: flow
contract cases in both machines (the duration codes included), offline cap and budget, an
uploaded `AUTO_COMPLETED` refused for a timed session, the flow cap text, the tray flow text and
nudge dedupe (Rust), the rating sheet, insights over midnight and DST. Live acceptance (§5): a
real training script wrapped by `ff run` shows on the History timeline and notifies on the
desktop when it ends; the thesis milestone shows on track or behind with real estimates.

**Out of scope** — shutdown review (added later, §2.4), trends beyond 52 weeks (later), editing run metrics in the
web, word-count forecasts, write tools for assistants (P7, §3.14), per-task word counts, a distraction
shortcut.

Draft 2 takes Codex `gpt-6.3-astra`'s review (rework): the deadline answer ships first (5a) and
flow, rating and Analiz move to 5c; cumulative demand per project and a defined status order;
explicit history versus open work; scopes enforced on `/mcp` and the ingest chain ordered and
limited; a run transition table, sweep and reconnect catch-up; a flow cap that offers a trim, an
offline flow budget, shared validation codes, flow elapsed from segments; the CLI's process and
secret handling; MCP fields kept to safe ones; insights aligned with the week.

Draft 3 takes the second review (approve with fixes): `HISTORY` pace for an idle project (pace 0,
so it falls behind) with `GOAL` kept for new ones and a defined denominator; one milestone list
for all projects read with a fixed number of grouped queries into a pure calculator; a `basis`
field, a `COMPLETE` status and a `partial` flag that never claims ahead; a status text table,
`daysLeft` from today, and a badge for later late milestones; a one-tap target among DOING and
TODO tasks only; milestones on the Görevler page with a linking checklist; project deletion
refused while milestones exist and archived projects left out; lock order on the tag pattern;
`done: boolean` and the project-then-milestone PATCH order, with links cleared on every task when
a milestone goes; durations in seconds; estimate accuracy defined and carried through the week,
MCP and Markdown; the consent copy and the task fields in 5a, `targetWords` in 5b; and the 5b/5c
details: the ingest chain's order number, run repeats and LOST times, flow duration checks in the
state machine, the flow cap's own text and §3.3 rule 5's exception.

### 3.13 Phase 6: Android (draft 1)

Goal: an Android app for the daily loop away from the desk. A focus started on the phone shows
live in the desktop tray (§5); the countdown runs in an ongoing notification and on a home-screen
widget; the timer and quick capture work offline. Four pull requests, in this order:

- **6a** — the shared Kotlin core: timer machine, offline sync, API client, local database, CI.
  It lands in three steps: (1) the Gradle build, generated models, `TimerMachine` with the
  contract runner, `ServerClock`, UUIDv7 and the `mobile.yml` workflow; (2) the API client, auth
  and `OfflineSync`; (3) the Room mirror and queues, `EventStream` and `SyncCoordinator`.
- **6b** — the Compose UI: sign-in, Today, focus, end-of-session sheet, capture, History.
  Three steps as well: (1) the app shell: `ui` and `androidApp`, theme, strings, sign-in, quick
  capture, settings, and the foreground session that keeps the mirror fresh; (2) Today and focus;
  (3) the end-of-session sheet and History.
- **6c** — the Android parts. Three steps: (1) the foreground service, live notification and end
  alarm; (2) the widget, tile, share target and shortcuts; (3) reconnect with the app closed and
  the battery guide.
- **6d** — release: signed APK on GitHub Releases, in-app update check, README.

Same conventions as §3.7 and §3.8. The api needs no change: the phone uses the existing
`/api/v1` endpoints, the native refresh transport (§3.5, §3.10) and the `contract/timer/` cases.

**Scope** — in: sign-in and sign-out; Today (ordered list, the first task one tap from focus,
"Takip zamanı" rows); focus with presets, flow mode, task attach and switch, pause, resume,
+5 min, finish, skip, discard and start for 5 minutes; the end-of-session sheet (intent, resume
note, return link, rating, distractions, trim offer); quick capture from the app, the widget,
the share sheet and a launcher shortcut; History by day with trim, keep or discard of overlaps,
note edits and delete. Out (stay on the web): projects, tags and milestones management, the
week's Markdown copy, Analiz, runs and word counts, invites, assistants, iOS, Play Store.

**Offline scope** — the timer (rule 9) and quick capture work without a network, as on the web.
Task status changes are online only on the phone for now (owner decision, 2026-12-20); every
other screen reads the last synced copy.

**Layout** — `mobile/` is its own Gradle build with three modules. AGP 9 no longer lets a
Kotlin Multiplatform library be the application module, so the app is a separate module.

```
mobile/
├── settings.gradle.kts, build.gradle.kts, gradlew, gradle/libs.versions.toml
├── shared/        KMP library (android + jvm, the jvm target only for tests)
│   └── src/
│       ├── commonMain/kotlin/dev/ysntrkc/focusflow/
│       │   ├── api/generated/   models generated from docs/openapi.json (committed)
│       │   ├── api/             FocusFlowApi (Ktor), AuthSession, EventStream (SSE)
│       │   ├── timer/           TimerMachine, ServerClock, OfflineTimer, OfflineSync
│       │   ├── data/db/         Room entities, DAOs, FocusFlowDatabase
│       │   ├── data/            repositories, CaptureQueue
│       │   └── sync/            SyncCoordinator
│       ├── commonTest/          unit tests
│       ├── jvmTest/             ContractTimerTest over ../../contract/timer/*.json
│       └── androidMain/         SQLite driver, OkHttp engine, Keystore TokenStore
├── ui/            Compose Multiplatform screens in commonMain (android + jvm, the jvm target only
│                  for tests); strings in i18n/, fonts in composeResources
└── androidApp/    application: MainActivity, TimerService, notification, end alarm,
                   Glance widget, Quick Settings tile, share target, update check
```

`ui` and `androidApp` see only repositories and `StateFlow`s from `shared`; network and database
stay inside `shared`. Adding iOS later means an `iosArm64()` target on `shared` and `ui` plus a
small iOS shell (owner decision 1).

**Stack** (pinned to the then-current releases when 6a starts; on 2026-12-21: Kotlin 2.5.0,
AGP 9.5.3, Gradle 9.9.4, Ktor 3.6, Room 3.0.3, JDK 21 for the build): Kotlin with AGP 9 and the
`com.android.kotlin.multiplatform.library` plugin; Compose Multiplatform 1.13 with Material 3
and Navigation; Ktor client (OkHttp engine, kotlinx.serialization, the SSE plugin);
Room 3 (`androidx.room3`, KSP, `BundledSQLiteDriver`; KMP-first and coroutine-only);
kotlinx-datetime; a small UUIDv7 generator in commonMain; manual wiring in one `AppGraph` class
instead of a DI framework; Jetpack Glance for the widget. `minSdk` 29, `targetSdk` 36,
`compileSdk` 37.2 (Compose Multiplatform 1.13 requires at least 37.1).

**Models** — §3.2 planned Kotlin models from phase 5; they arrive now. Only the model classes
(kotlinx.serialization) are generated from `docs/openapi.json` into
`shared/.../api/generated/` and committed; CI fails on drift, as for the web types. API calls are
written by hand, so the client is not tied to a generator's Ktor version and RFC 9457 problems
map to one `ApiProblem` type.
The generator is a small Gradle task (`mobile/buildSrc`, `:shared:generateApiModels`):
instants, dates and UUIDs stay strings as on the web and in the contract files; inline string
enums are shared by value set and named in one table, so a new enum fails generation until it is
named; optional fields of PATCH bodies become `Patch<T>` (absent leaves the value, `Value(null)`
clears it, as the api's `PatchValue`); `:shared:checkApiModels` runs in `check` and fails on drift.

**Timer core (6a)** — a Kotlin port of `web/src/timer/machine.ts` and `offline.ts`, not a new
reading of §3.3:

- `TimerMachine` is pure: `(state, command, now) → result`, with the same validation codes as the
  TypeScript and Java machines (`FLOW_DURATION`, `DURATION_REQUIRED`, `FLOW_EXTEND`, …). `EXCLUDE`
  is online only (§3.11) and stays out of the machine.
- `ContractTimerTest` runs every `contract/timer/` file step by step on the JVM, `expire`,
  `presence` and `expect.storedSessions` included; no emulator.
- `ServerClock` (rule 1): `serverNow()` is monotonic elapsed time plus the offset learned from
  `serverTime`. On Android the monotonic source is `SystemClock.elapsedRealtime()`, because
  `System.nanoTime()` and `TimeSource.Monotonic` stop while the device is in deep sleep.
- Offline (rule 9) as §3.8: a command that fails with a network error is applied locally and
  queued; on reconnect one `POST /timer/offline-sync` carries the finished sessions and the live
  state; the payload is frozen under its `syncId` and resent unchanged after a process death;
  a 200 clears exactly what that sync carried; `OFFLINE_SYNC_REJECTED` moves the queue to a failed
  slot shown as "Çevrimdışı oturum kaydedilemedi" with the local times. The outbox lives in Room,
  not in preferences, so a killed process loses nothing.

**API client (6a)**

- Login, register, refresh and logout send `X-Refresh-Transport: body`. The refresh token is
  written to `TokenStore` after every login, register and refresh; the access token stays in
  memory. A failed store write signs out cleanly; `401`/`403` on refresh signs out; network
  errors, `5xx` and `429` keep the stored token and the cached profile (signed-in-offline), as on
  the desktop (§3.10).
- `TokenStore`: an AES-GCM key in the Android Keystore, ciphertext in DataStore. Jetpack
  `security-crypto` is deprecated and not used.
- One `Mutex` serialises refreshes; a request that gets 401 refreshes once and retries.
- With a stored refresh token but no cached profile and no network, the app waits for the network
  (`AuthState.WaitingForNetwork`) instead of signing out.
- JSON omits null fields (`explicitNulls = false`); PATCH bodies clear a field with
  `Patch.Value(null)` (see Models).
- `EventStream`: `GET /events` streamed through Ktor with the bearer header and a port of the web
  `SseParser` (no SSE plugin, so the 401 path and the parser are tested with `MockEngine`). The first event is the
  snapshot; older versions are ignored; a gap refetches `GET /timer`; token expiry closes the
  stream and it reopens with a fresh token; other drops back off from 1 s to 30 s.
  `session-completed` and `session-changed` both refresh the cached History.
- Presence: `POST /timer/presence` every 45 s while RUNNING.

**Local database (6a)** — the api has no "changed since" endpoint and one user's data is small,
so the mirror replaces each list with a full fetch when the app comes to the foreground and on
reconnect.

| Table | Holds | Written by |
|---|---|---|
| `timer_snapshot` | the latest server snapshot (one row) | SSE, command responses |
| `local_timer` | the offline local timer | `TimerMachine` |
| `tasks`, `projects`, `tags` | every non-deleted task (done and dropped too, so History can name them offline); project and tag names and colours | full refresh |
| `day_plan` | date and ordered task ids | full refresh; edits online |
| `sessions` | the last 62 days with segments | full refresh, `session-completed`, `session-changed` |
| `settings` | lengths, weekly goal, time zone | full refresh |
| `offline_timer` | queued commands and sessions, the frozen payload and the failed slot, as one JSON row so every write is atomic | offline sync |
| `account` | the last signed-in profile, to start signed-in-offline | sign-in, refresh |
| `capture_queue` | offline captures | `POST /tasks` with a client UUIDv7; 409 means already stored |

Rows are keyed by user and removed at sign-out. Each row keeps the API's JSON and copies out only
the columns queries need; instants in those columns are epoch milliseconds, because ISO strings
with and without fractions do not sort correctly. Schemas are committed under `shared/schemas/`;
migrations use Room's auto-migrations.

**App shell (6b)**

- `AppGraph` is one instance per process and holds the app state: loading, signed out, waiting for
  the network, or signed in with a `UserSession`. The session refreshes the mirror, sends the
  queues and holds the event stream while the app is in the foreground; from 6c the service does
  this while a timer runs.
- Signing out in Ayarlar deletes the local rows, after a warning when unsent work would be lost.
  A session ended by the server (401 on refresh) keeps them, so queued work is sent after the same
  user signs in again.
- Strings are Kotlin tables behind one `Strings` interface, Turkish and English, so a missing
  translation does not compile (the web's rule, §6.7). Turkish is the default; language and theme
  are chosen per device in Ayarlar.
- Colours, type (Atkinson Hyperlegible Next) and icons (Lucide) follow the web's tokens.

**Today and focus (6b)**

- `TimerController` sends one command at a time in the session's scope, so leaving a screen does not
  cancel it. While the app is visible it ends a phase at zero (it asks the server, or ends the local
  timer without a network) and reminds in flow at the focus length, then every 25 minutes.
- Bugün: **Odaklan** on the first task starts a focus at once with the task's length, or the
  settings' one. The other tasks have a menu: 5 dakika başla, move, remove. **Görev seç** adds
  open tasks, Inbox ones included. **Takip ettim** offers the next step directly (to do, or ask
  again in 1, 3 or 7 days) instead of the web's task form. Edits to the plan start from the
  server's list, because the api replaces the whole plan.
- Odak: lengths from the settings, the task and 25/50/90, or Akış; the running timer is a ring
  around the clock. On the other pages a bar above the navigation shows the timer with
  pause and resume. "Dağıldım" counts stay in memory until the end-of-session sheet, as on the web.

**End of a session and Geçmiş (6b)**

- "Nerede kaldın?" opens when the focus this phone last saw running has ended, on any device, and
  its record is in the local copy. The stored snapshot counts as seen, so a focus that ended while
  the app was closed is offered at the next start; an offline one after its sync. If a new focus
  has started by then, the sheet stays away and the notes are in Geçmiş.
- The sheet has the rating, distractions (prefilled with the "Dağıldım" taps), resume note and
  return link (prefilled from the task). After a "5 dakika başla" start it offers a full focus.
  Saving opens the Focus page when a break is suggested, instead of the web's second step.
- Geçmiş lists the 62 mirrored days with the week's goal on top. Tapping a session opens the same
  form, which sends only the changed fields, so an old session does not overwrite its task's note
  by accident. Trim and delete are in that form; overlaps have Tut and Sil in the list.
- Saving needs the network. The draft stays in the sheet when it fails, and when the session
  changed elsewhere the user chooses between the two versions, as on the web.

**Foreground service (6c)** — while the timer is RUNNING or PAUSED a foreground service holds the
event stream, the presence pings and the live notification; it stops when the timer goes idle.
It does on the phone what the Rust tray clock does on the desktop.

- Type `specialUse` (`FOREGROUND_SERVICE_SPECIAL_USE`, described with
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`): `dataSync`'s six-hour limit does not apply, and the app
  is not on Play, so no review form is needed.
- It starts from the app, a notification action, the widget or the tile. These count as user
  interaction, so Android's background start restriction does not block them. A timer started
  on another device arrives through a phone message (§3.15), whose high priority also allows the
  start; without messages it shows when the app or the widget next opens.
- A button outside the app starts the service with its action (`getForegroundService`), so it
  works when the process is gone. The service then waits for the stored session, and the action
  runs only if the button's session is still the current one.
- When the timer goes idle the notification leaves at once; the service stays 5 s longer to fetch
  the finished session for the end-of-session sheet. The id of a focus waiting for its sheet is
  stored on the phone, so the offer survives the end of the process.
- A flow reminder that comes up with the app out of sight becomes a notification.
- Doze may hold network access back. A missed presence ping only produces the neutral
  "sessizdi" line (§3.8); no time is lost.

**Live notification (6c)**

- Channel `timer` (default importance, silent), requested as a promoted ongoing notification
  (`setRequestPromotedOngoing(true)`, `POST_PROMOTED_NOTIFICATIONS`), so Android 16 shows the
  countdown on the lock screen and in the status-bar chip. Below Android 16 it is a plain ongoing
  notification. The owner's test phone runs Android 15 (HyperOS) today.
- The system draws the countdown: `setUsesChronometer(true)` and `setChronometerCountDown(true)`
  with `when` = `endsAt` converted to the device's wall clock through `ServerClock`; the app
  does not repost every second. Flow counts up from now − focused time (never 3 h − remaining,
  §3.12); paused shows "‖ 12:34" with no chronometer.
- Title: the task title or "Odak"; text: the phase. Actions: Duraklat / Devam et, +5 dk and Bitir
  during focus; Molayı atla during a break. An action becomes the usual timer
  command (same `commandId` and `expectedVersion` rules); without a network it joins the outbox.
- `POST_NOTIFICATIONS` is asked at the first focus start. Refusal leaves the app working;
  Ayarlar shows one line about it.

**End of session (6c)** — an exact alarm at `endsAt` (`setExactAndAllowWhileIdle`,
`USE_EXACT_ALARM`, the permission meant for timer apps) posts the completion notification even
when the service is throttled: channel `session-end` with sound and vibration, deduplicated by
`sessionId` as on the desktop. The alarm runs on elapsed time, so changing the phone's clock does
not move it; if the system holds it back, the service announces the end when it sees it. An
announcement is withdrawn when the timer turns out to be paused or extended on another device. Tapping it opens the end-of-session sheet; its action is
**Molaya başla**. The server still writes the completion (rule 4); the phone only announces it
and then reads the snapshot.

**Widget (6c)** — Glance, two entries in the widget list: small (2×1) with status, countdown and
one icon button (Odaklan / Duraklat / Devam et, Molayı atla during a break); medium (4×2) has room
for the task and a **Hızlı ekle** button. While idle both show Today's first task, and Odaklan
starts it with its own length. Colours follow the theme chosen in Ayarlar. Glance cannot tick seconds, so the countdown is a `Chronometer` inside
`AndroidRemoteViews`. The widget updates on every timer change and Today refresh, and every
30 minutes. Its actions start the service without opening the app; Hızlı ekle opens a small
translucent dialog activity.

**Other entry points (6c)** — a Quick Settings tile "Odak" (tap starts Today's first task, pauses
or resumes, and skips a break; its second line is the end time, as a tile cannot tick; long press
opens the app); a share target (`ACTION_SEND` `text/plain` into the Inbox) that opens the capture
dialog with the page's name and link; launcher shortcuts Odaklan and Hızlı ekle. Names the system
reads by itself (widget list, tile, share sheet) follow the phone's language.

**Reconnect (6c)** — a `ConnectivityManager` network callback, the app coming to the foreground
and the service starting all run the same steps: read the timer, offline sync, flush the capture
queue, refresh the mirror. A new network also reopens the event stream, because the old connection
can hang without an error. A network-constrained WorkManager job is queued as soon as something is
unsent and repeats until it is sent, also with the app closed or after a restart of the phone. The
widget's 30-minute update runs the same job, so a timer started elsewhere shows on it.

**Battery managers (6c)** — some vendors stop foreground services (HyperOS on the owner's
phone). The end alarm still fires and the server completes the session anyway (rule 4). On
first run the app shows a short guide with shortcuts to the vendor's autostart and "no
restrictions" battery settings, only on the brands known for this (Xiaomi, Samsung, Oppo, Huawei
and others); the same buttons stay in Ayarlar. If a vendor's page does not open, the app's own page
in the system settings does.

**Release (6d)** — the version is `appVersion` in `mobile/gradle.properties`; the version code
comes from it. It is the desktop's version too: a `v<appVersion>` tag runs `release.yml`, which
builds a release APK signed with a keystore from GitHub secrets and attaches it to the same draft
GitHub Release as the desktop files (§3.11), which the owner publishes. `deploy/android-keystore.sh` creates the keystore on the
owner's machine and sets the secrets. Losing it makes updates impossible (every user reinstalls),
so the owner keeps an offline backup.

The in-app update check asks GitHub when the app comes to the foreground, every six hours at most,
without the account's tokens. It takes the highest published `v*` release with an APK. Versions
0.1.0 and 0.2.0 look for `android-v*` tags instead, from when each platform had its own releases, so
they need one update by hand to 0.5.0 or later. A newer
version shows a "Yeni sürüm" banner; İndir opens the APK in the browser and Android installs it
over the old one. Closing the banner lasts until the next version, and Ayarlar keeps the offer. A
failed check stays silent. Debug builds do not check: their signature differs, so a release cannot
be installed over them. Install and release steps: `mobile/README.md`.

**Gates** — 6a: `cd mobile && ./gradlew check` (the contract cases included). The shared tests
need no Android SDK; cloud sessions may not reach the SDK download host, so Android builds run
in GitHub Actions. 6b–6c run `./gradlew check assemble`, which includes Android lint and the screen
tests: the real `AppGraph` and screens on the JVM against an in-memory api
(`-Pscreenshots=<dir>` also writes PNGs), and the service, notification and alarm on Robolectric
against the same api (`ui/src/testSupport`). The notification and
widget models are pure functions of the snapshot, unit tested. A `mobile.yml` workflow runs on
changes to `mobile/`, `contract/` or `docs/openapi.json`. 6d: a `v*` tag builds the signed APK (`release.yml`).

**Tests** — shared: the contract runner, `ServerClock` across a jumping wall clock, offline sync
(adopt, store separately, already applied, rejected, a resend after process death), auth paths
(sign in stores, refresh rotates and stores, a failed store signs out, network errors keep the
session), the event stream's ordering and reconnect with Ktor's `MockEngine`, the Room mirror and
queues. Android: snapshot → notification and snapshot → widget mappings, alarm scheduling and
dedupe, action → command mapping. Live acceptance (§5): install the APK and sign in; a focus
started on the phone shows in the desktop tray within a second and a pause from the desktop
pauses the phone's notification; pause and +5 dk work from the notification; a 25-minute focus
run in airplane mode appears once in History after reconnect; a widget capture appears in the
web Inbox.

**Who builds what** — Claude: the Gradle skeleton, model generation, the API client and auth,
CI, the foreground service and notification, reconnect, release. Codex `gpt-6.2-sol`: the
`TimerMachine` port with its contract runner, `OfflineSync`, the widget, tile, share target and
shortcuts. agy `gemini-4-neon-high`: the event stream, the Room schema and repositories, the
Compose screens, the update check. Codex `gpt-6.3-astra` reviews this draft before code and each
pull request's diff.

**Out of scope** — push for timers started elsewhere (added in phase 7, §3.15), offline task
status, projects, tags and milestones on the phone, the week's Markdown, Analiz, iOS, Play
Store, Wear OS.

**Risks** — the timer rules now live in three languages (Java, TypeScript, Kotlin): a rule change
lands as a contract case first and passes in all three suites. Room 3 is new (3.0.x); the
repository layer keeps a switch to Room 2 KMP or SQLDelight contained. Live Update rules and
vendor criteria may change; the notification keeps working as a plain ongoing one.

### 3.14 Phase 7: task writes for assistants (draft 1)

Goal: "add this to my thesis tasks, due Wednesday" works from Claude, and nothing is saved that the
user has not seen first. Assistants can add tasks and edit them. They cannot delete anything, drop
a task (`DROPPED`), or change projects, tags, milestones, day plans, sessions or the timer.

**Permission** — a second scope, `tasks:write`, always together with `read`:

- V13 lets `oauth_grants` hold `read` or `read` + `tasks:write`, and personal tokens hold
  `tasks:write` when they also hold `read`. Existing grants and tokens keep `read`: a connection
  gains writes only through a new consent (disconnect, connect again).
- The consent page shows the task permission as a second checkbox, **off by default**, whatever the
  client asked for. The scope is not in the discovery metadata, so clients do not start asking for
  it, and a read-only grant is not refused at refresh for sending it. The token response names the
  granted scopes.
- `tools/list` offers the three write tools only to a connection with the scope. Another connection
  that calls one gets a tool error that says how to reconnect.
- Asistanlar shows each connected app's access ("Yalnızca okuyabilir" or "Okuyabilir, görev ekleyip
  düzenleyebilir").

**Tools**

| Tool | Arguments | Returns |
|---|---|---|
| `preview_new_task` | `title`; optional status (default INBOX), project, milestone, tags, next step, due and follow-up dates, focus and estimate minutes, waiting on, notes, checklist texts | the preview: `previewId`, one-line `summary`, `changes` (field, before, after), `warnings` (an open task has the same title), `expiresAt` |
| `preview_task_edit` | `taskId`; the same fields, `appendNotes`, `addChecklistItems`, `checkItemIds`, `uncheckItemIds`, `clear` (names of fields to empty) | the same, with old and new values |
| `save_task_change` | `previewId`, `summary` | `saved`, `alreadySaved`, `taskId`, `summary` |

**The preview holds without trusting the assistant**

- A preview runs the real change in a transaction and rolls it back, so it passes the same checks as
  the save. Only the proposal is stored (`assistant_previews`: arguments, task version, summary).
  Saving takes no new values: it applies the stored proposal or nothing.
- The preview tools are marked read-only and `save_task_change` is not (`destructiveHint: true`, as
  an edit replaces values), so clients ask the user before they save. What such a prompt shows is
  the call's arguments, so the save must repeat the preview's summary, and the server refuses any
  other text: an assistant cannot ask for approval of one change and save another. The summary is
  one line without control or invisible characters, and a long value is cut with its length.
- The limit: the server cannot see whether a person read the preview. If the user tells the client
  to always allow the save tool, only the tool descriptions and server instructions ask the
  assistant to wait for a yes. That is why there is no delete and why an edit needs a fresh preview.
- An edit is bound to the task version it was previewed on. If the task changed since, nothing is
  saved and the assistant has to preview again.

**No duplicates** — a preview is saved at most once, under a row lock. A repeated or concurrent save
answers `alreadySaved: true` with the same task. A new task's id is its preview's id. Previews
expire after 1 hour, a user keeps at most 50 open ones, and the daily sweep deletes them (with what
they hold) one day after they expire.

**Links stay hidden (§3.9)** — `link` and `returnLink` cannot be set or changed. An assistant sees
"[link omitted]" where the text holds a link, so replacing or clearing such a text field is refused
(it would delete the link without anyone noticing), and so is text that repeats the placeholder.
`appendNotes` adds below the notes and keeps them. Checklist items can be added and ticked, not
reworded or removed. `null` means "not given", because some assistants send it for every optional
field; emptying a field takes `clear`.

`list_tasks` accepts `INBOX` and `DOING` too, since new tasks land in the Inbox and have to be found
again; its default is unchanged.

**Out of scope** — deleting, day planning, projects, tags, milestones, sessions and the timer; MCP
elicitation (the endpoint is stateless and has no server-to-client requests); a change history in
the UI.

### 3.15 Phase 7: phone messages (draft 1)

Goal: a timer started or changed on the web or the desktop shows on the phone within seconds, and
its end rings there, with the app closed. Firebase Cloud Messaging (FCM) carries the messages: it
is the only channel Android lets through while the phone sleeps, and it survives HyperOS's battery
manager better than a connection of our own would.

**What is sent** — a wake-up call, never content. A message has the user's id, the timer's version, whether it is
active and, when a phase has just run out, that session's id, phase, mode and task id. The phone
reads everything else from this server, so no title or note passes through Google. Messages are
data-only with high priority. A change expires with the phase it describes (one hour when paused
or idle), an end after 10 minutes, so an old one never rings.

**Who gets it** — every phone of the user that is signed in and registered, except the one whose
request made the change. An end by itself goes to all of them. An end the server only noticed more
than 10 minutes later (an outage) is not announced. Finishing or discarding by hand only updates
the phone.

**On the phone** — a message leads into the parts of §3.13: the foreground service reads the timer
and shows the live notification, the end alarm is set, and the end is announced once per
`sessionId` whether the alarm or the message comes first. An end is ignored while the same session
is still open on this phone, paused or extended there without a network (§3.3, rule 9), and so is
any message for an account that is no longer signed in here. If Google lowered the
priority the service may not start; the alarm is set all the same. A timer change needs the
notification permission, so the app now also asks for it once signed in when the server sends
messages. Ayarlar → **Diğer cihazlardaki sayaç** turns them off on that phone.

**Server** — table `push_registrations` (V14), keyed by the session family: signing out, a password
change elsewhere or an expired session stops the messages, and the nightly cleanup removes the row.
- `GET /push` → `{projectId, applicationId, apiKey, senderId}`, or 404 when messages are off. The
  app takes the Firebase project from here, so the public repository and the APK contain none.
- `PUT /push/registration {installationId}` (the Firebase installation ID; the app repeats it at
  every start) · `DELETE /push/registration`.
- Sending runs after the commit on virtual threads, so FCM can never delay or fail a command: up
  to three attempts for 401, 429 and 5xx. `UNREGISTERED` and `SENDER_ID_MISMATCH` delete the row.
- The HTTP v1 API is called directly; the Admin SDK is too heavy for this server's heap.

**Setup** — once, by the owner: a Firebase project with the Android app `dev.ysntrkc.focusflow`
gives `google-services.json` and a service-account key. `deploy/push-credentials.sh` puts both in
`/etc/focusflow/fcm/`, readable by the service only. Without them, or if they do not belong
together, the api logs one line and sends nothing. Steps: `mobile/README.md`.

**Out of scope** — messages for finished experiment runs, flow reminders, per-event choices, web
push.

---

## 4. Testing

TDD as in Reprise. api: unit tests for services, `@WebMvcTest` for controllers, Testcontainers ITs
for auth, timer completion and sync. web: Vitest + Testing Library, Playwright for the offline →
reconnect journeys and the two-device timer. mobile: JVM tests in the shared module run the
`contract/` cases. desktop: Rust unit tests for the tray and idle logic.

---

## 5. Roadmap

Estimates are in working sessions of about 2–3 hours with Claude, Codex and agy. Until the native
apps ship, the phone uses the responsive PWA.

| Phase | Scope | Done when | Estimate |
|---|---|---|---|
| 0 Foundation | Monorepo; api with auth, invites, bootstrap admin, refresh tokens; web sign-in, register and invite screens; CI; systemd + nginx deploy with backup | Owner logs in at `focusflow.ysntrkc.dev` and invites a friend | 1–2 sessions |
| 1 Daily loop (web) | Timer state machine (online), commands and event stream; sessions with segments; projects and basic tasks; Today; Inbox and quick capture (queued offline); History; resume note and return link; responsive PWA | Owner runs a thesis day from the browser; two open tabs never double-count | 3–4 sessions |
| 2 Offline and the week | Offline timer upload and reconciliation (rules 5, 9, 10) with two-device tests; weekly goal and weekly summary Markdown; tags, checklists, switch task, waiting on, start for 5 minutes, intent | A laptop offline for an afternoon loses nothing; owner takes the weekly summary into one review meeting | 3–4 sessions |
| 3 Assistants (MCP) | Remote MCP server with OAuth authorization (Reprise pattern) for Claude and ChatGPT; read tools; personal API tokens | Claude answers "what did I do on the thesis this week?" from live data | 1–2 sessions |
| 4 Desktop | Tauri shell for macOS and Windows built in CI; tray / menu-bar countdown; global shortcuts for start/pause and quick capture; native notifications. 4b (§3.11): idle detection, mini window, start at login, auto-update, configurable shortcuts | Timer and capture work from the menu bar on the Mac and the tray on Windows | 1–2 sessions (+1 for 4b) |
| 5 Long-project insight | Milestones and forecast; flow mode; rating; estimates; heatmap and trends; experiment runs and writing tracker via API token | A training script's end shows on the timeline; the forecast says on track or behind | 2–3 sessions |
| 6 Mobile (Android) | KMP shared core (timer rules, Room mirror and outbox, Ktor); Compose UI for Today, timer, capture, history; foreground notification with live countdown; widget (§3.13: 6a core, 6b UI, 6c Android parts, 6d release) | A timer started on the phone shows live in the desktop tray | 3–5 sessions |
| 7 Extras | MCP write tools (§3.14), then phone push notifications (FCM, §3.15) | A task discussed with Claude is saved from the chat after its preview; a timer that ends elsewhere notifies the phone | 1 session each |

### How the work runs

Claude leads: decides, runs every gate, commits. Codex `gpt-6.2-sol` and agy `gemini-4-neon-high`
implement self-contained pieces with a crisp brief (for example the Tauri shell, the KMP core, a
test suite for a named contract). Codex `gpt-6.3-astra` reviews designs and diffs it did not
write. Workers never commit.

---

## 6. Owner decisions (2026-12-15)

1. Phone: **Android only.** The mobile code stays Kotlin Multiplatform so iOS can be added later;
   no iOS target is built now. No Apple Developer account, so the Mac app is not notarised.
2. Server: **`ubuntu-server`**; DNS for `ysntrkc.dev` is on Cloudflare.
3. v1 data: **not imported**; start clean.
4. After phase 1: **offline and the weekly summary** first.
5. **MCP for assistants, as in Reprise:** remote MCP over HTTP with OAuth sign-in so Claude and
   ChatGPT can connect; read tools first, writes later with preview. Its own phase right after
   phase 2.
6. **Phase 6 (2026-12-20):** no push for timers started on another device (FCM is a phase 7
   candidate); task status is online only on the phone for now; the APK ships on GitHub Releases
   like the desktop builds (§3.13).
7. **Interface language (2026-12-20):** Turkish and English, Turkish by default, chosen per device
   in Settings → Dil / Language (and on the sign-in and register pages). Web strings live in
   `web/src/i18n/areas/*.ts`, Turkish beside English, resolved with `t()`; the English table must
   name every key, so a missing translation fails the type check. The choice is stored in
   localStorage `focusflow.locale` and read once at start, so changing it saves and reloads the
   window; other windows (the mini timer) follow through the storage event. The desktop shell
   gets it with `locale_set` and redraws the tray menu, the macOS app menu, the mini timer title
   and its notifications (`desktop/src-tauri/src/i18n.rs`).
   **Server text (2026-12-24):** the web and the desktop send the choice as `X-Interface-Language:
   tr|en`, and Turkish is used without it. `Accept-Language` is not read: web views fill it from the
   operating system, not from the choice in the app. The header covers the week Markdown, the name
   of the group without a project (week and Analiz), the refusal to keep an overlap while the timer
   runs, and the names of the tags a new account starts with (existing tags are the user's data and
   are never renamed). Problem details are otherwise English in both languages. The phone shows none
   of these texts, so it does not send the header. MCP has no interface language: its tool text is
   English and its server instructions carry both languages.
8. **One release for every platform (2026-12-26):** desktop and Android share a version, a `v*` tag and
   a GitHub Release, so the repository's "Latest" release shows both. A release builds both, also
   when only one changed. The older `desktop-v*` and `android-v*` releases stay as they are.
8. **Phase 7 (2026-12-24):** MCP task writes first, phone push notifications (FCM) last. Calendar
   sync is dropped for now. The distraction blocker and studying together (presence, shared rooms)
   are not wanted.
