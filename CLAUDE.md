# FocusFlow 2

Always work in English in every thread: answers, thinking, code, comments, commits, PRs, and docs. Reply in English even when the user writes in Turkish. Use another language only when the user explicitly asks for it or the content itself needs it (for example, Turkish UI text).

General focus companion for any sustained work (work hours, personal projects, exam preparation);
long research work is the first test case, but nothing is specific to it. Invite-only, multi-user. Live at `https://focusflow.ysntrkc.dev` (host `ubuntu-server`).

**Source of truth:** [docs/focusflow-design.md](docs/focusflow-design.md) — v1 review, product,
architecture, timer rules (§3.3), roadmap (§5), owner decisions (§6). Read the relevant section
before changing behaviour; update it in the same change when behaviour changes.

`AGENTS.md` is a symlink to this file.

## Layout

| Path | What | Gate |
|---|---|---|
| `api/` | Java 25, Spring Boot 4.1, PostgreSQL, Flyway (package `dev.ysntrkc.focusflow`) | `cd api && ./mvnw verify` (Testcontainers needs Docker) |
| `web/` | React 19, TypeScript, Vite, Tailwind 4, TanStack Query. Turkish + English UI (`src/i18n`) | `cd web && npm run lint && npm run typecheck && npm test && npm run build` |
| `desktop/` | Tauri 2 (Rust) shell around `web/` for macOS and Windows | `cd desktop/src-tauri && cargo fmt --check && cargo clippy -- -D warnings && cargo test` + `cd desktop && npx tauri build --debug --no-bundle` (GitHub Actions) |
| `docs/openapi.json` | API contract snapshot | `cd api && ./mvnw verify -Dit.test=OpenApiSnapshotIT -Dopenapi.write=true`, then `cd web && npm run generate:types` and `cd mobile && ./gradlew :shared:generateApiModels` |
| `mobile/` | Kotlin Multiplatform + Android (design §3.13). `shared/` is the core, `ui/` the Compose screens, `androidApp/` the application; models in `shared/.../api/generated/` come from `docs/openapi.json` | `cd mobile && ./gradlew check assemble` (needs an Android SDK: `sdk.dir` in `mobile/local.properties` or `ANDROID_HOME`) |
| `contract/` | Timer cases run by the api, web and mobile suites | — |
| `deploy/` | systemd unit, nginx site, server scripts | — |

## Conventions

Backend, API, database and testing conventions follow Reprise
(the owner's Reprise project, `CLAUDE.md`): constructor injection, records as DTOs, `Clock`
injected, RFC 9457 problem details, client UUIDv7 ids, append-only Flyway migrations, TDD with
`should_x_when_y` tests, Testcontainers ITs (`*IT`), no H2. Simpler than Reprise where Reprise
solves problems FocusFlow does not have (no MapStruct, no checkstyle).

- Web types come from `docs/openapi.json` (`src/api/types.ts`, generated); `src/api/schema.ts`
  only aliases them. Mobile models come from the same file. A contract change regenerates all of
  them in the same commit.
- Access tokens live in memory on the web; the refresh token is an httpOnly cookie. Native clients
  send `X-Refresh-Transport: body`.
- Code, commits and docs in English; UI text in Turkish and English through `t()` (`web/src/i18n/areas/*.ts`, Turkish is the source and default; design §6.7). No hardcoded UI strings.

## Workers

Claude leads, runs every gate and commits. Codex `gpt-6.2-sol` and agy `gemini-4-neon-high`
implement briefed, self-contained pieces; Codex `gpt-6.3-astra` reviews. Workers never commit.
