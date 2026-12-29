# FocusFlow

A focus timer and planner for work that needs sustained attention: a work day, personal projects,
exam preparation, a thesis. It answers three questions every day: what do I do now, where did I
leave off, and am I on track for the deadline?

One timer runs across the web, desktop and Android apps. Start it on one device and it shows live
on the others.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/today-dark.png">
  <img src="docs/screenshots/today-light.png" alt="Today page with the current task, the note on where you left off and a running focus timer">
</picture>

## Download

| Platform | How to get it |
|---|---|
| macOS (universal) | `FocusFlow_<version>_universal.dmg` on the [releases page](https://github.com/ysntrkc/focusflow/releases) |
| Windows (x64) | `FocusFlow_<version>_x64-setup.exe` on the [releases page](https://github.com/ysntrkc/focusflow/releases) |
| Android 10 or later | `focusflow-<version>.apk` on the [releases page](https://github.com/ysntrkc/focusflow/releases) |
| Web | [focusflow.ysntrkc.dev](https://focusflow.ysntrkc.dev), also installable as an app from the browser |

From version 0.5.0 on, one release holds the files of every platform. The hosted instance is
**invite-only**: you need an invite from its administrator to register.

The desktop installers are not signed with an Apple or Windows certificate, so the first launch
needs an extra step. See the install notes for [desktop](desktop/README.md#installing-unsigned-builds)
and [Android](mobile/README.md#install).

## Features

- **Focus timer** with presets, fullscreen mode, a five-minute start for hard tasks and a count-up
  flow mode. Switching task mid-session keeps the time on the right task.
- **"Where I left off" notes** and a return link, shown the next time you open the task.
- **Today, tasks and inbox**: a short daily list, projects and tags, tasks waiting on someone else,
  and one-line quick capture that does not break your focus.
- **Weekly goal and summary**, ready to copy as Markdown into meeting notes.
- **Milestones and trends**: a deadline forecast and a history of your best hours.
- **Works offline** where it matters: the timer and quick capture sync when the connection returns.
- **Assistants and scripts**: an [MCP](https://modelcontextprotocol.io) server that lets assistants
  read your data and, if you allow it, add and edit tasks after a preview; and a
  [command-line tool](tools/README.md) that reports experiment runs and word counts.

The interface is in Turkish (default) and English.

## Screenshots

The tasks and hours shown are sample data.

**Tasks and milestones**, with a forecast for each deadline:

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/tasks-dark.png">
  <img src="docs/screenshots/tasks-light.png" alt="Tasks page with two milestones, their progress and deadline forecast">
</picture>

**Insights**, with your most productive hours and weekly focus against the goal:

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/insights-dark.png">
  <img src="docs/screenshots/insights-light.png" alt="Insights page with a heat map of focus hours and weekly bars against the goal">
</picture>

**Android**, with the day's plan and the same timer:

<p>
  <img src="docs/screenshots/android-today.png" width="300" alt="Today screen of the Android app">
  <img src="docs/screenshots/android-focus.png" width="300" alt="Running focus timer in the Android app">
</p>

## Development

| Directory | Contents |
|---|---|
| [`api/`](api/README.md) | Java 25, Spring Boot, PostgreSQL |
| `web/` | React, TypeScript, Vite, Tailwind |
| [`desktop/`](desktop/README.md) | Tauri (Rust) shell around the web app |
| [`mobile/`](mobile/README.md) | Kotlin Multiplatform and Compose, Android |
| `contract/` | Timer cases shared by the API, web and mobile tests |
| [`deploy/`](deploy/README.md) | systemd unit, nginx site and server scripts |
| [`tools/`](tools/README.md) | `ff.py` command-line tool |

To run it locally, start the API as described in [api/README.md](api/README.md) (needs Docker for
PostgreSQL), then the web app with Node.js 24 or later:

```bash
cd web
npm ci
npm run dev   # proxies /api to localhost:8080
```

Register the first administrator with the bootstrap invite code you set for the API.

Product decisions, architecture and roadmap are in the
[design document](docs/focusflow-design.md).

## License

FocusFlow is licensed under the [GNU Affero General Public License v3.0](LICENSE)
(`AGPL-3.0-only`). If you run a modified version as a network service, you must offer its source
to the service's users.

## Contact

Questions and bug reports: open a GitHub issue, or write to yasintarakci42@gmail.com.
