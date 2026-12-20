# FocusFlow API

Java 25, Spring Boot and PostgreSQL 18. Run these commands from `api/`.

```sh
docker run --rm -d --name focusflow-postgres -p 127.0.0.1:5432:5432 -e POSTGRES_DB=focusflow -e POSTGRES_USER=focusflow -e POSTGRES_PASSWORD=focusflow postgres:18-alpine
export BOOTSTRAP_INVITE_CODE="$(openssl rand -hex 24)"
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Submit the configured bootstrap code to register the first administrator. Flyway applies migrations at startup. Swagger UI is available on `http://localhost:8080/swagger-ui.html` in dev.

## Environment

Set `SPRING_PROFILES_ACTIVE` to `dev`, `test`, or `prod` when launching the jar. The production server binds to `127.0.0.1:8080` with a five-connection pool.

| Variable | Purpose |
| --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Production PostgreSQL connection. Use a JDBC URL. |
| `JWT_SECRET` | Required in production. Standard base64 encoding of at least 64 random bytes. Dev generates an ephemeral key when this is unset. |
| `BOOTSTRAP_INVITE_CODE` | Optional after initial setup. Accepted while the users table is empty. |
| `APP_PUBLIC_URL` | Public origin for invite links, the OAuth issuer, and MCP. Use HTTPS in production and omit the trailing slash. Dev defaults to `http://localhost:5173`. |
| `CORS_ALLOWED_ORIGINS` | Comma-separated exact allowed origins (no credentials). Dev defaults to `http://localhost:5173`; production uses `https://focusflow.ysntrkc.dev,tauri://localhost,https://tauri.localhost`. |
| `APP_OAUTH_ACCESS_TTL`, `APP_OAUTH_REFRESH_TTL` | OAuth token lifetimes. Defaults are `1h` and `30d`. |
| `APP_AUTH_TOKEN_CLEANUP_CRON` | UTC token cleanup schedule. Defaults to `0 15 3 * * *`. |

## Endpoints

All paths below are under `/api/v1`.

| Method and path | Access and purpose |
| --- | --- |
| `GET /health` | Public deployment smoke check |
| `POST /auth/register`, `POST /auth/login` | Public registration by invite and password login |
| `POST /auth/refresh` | Rotate a refresh token and return a new access token |
| `POST /auth/logout` | Bearer JWT and a refresh token to end its session |
| `GET /users/me`, `PATCH /users/me` | Bearer JWT to read the profile or edit its display name |
| `POST /users/me/password` | Bearer JWT and current password to replace the password and revoke other refresh sessions |
| `POST /invites`, `GET /invites`, `DELETE /invites/{id}` | Admin creation, listing, and revocation |
| `GET/PUT /settings` | Read or replace personal timer, goal, and time zone settings |
| `GET/POST /projects`, `PATCH/DELETE /projects/{id}` | List, create, archive, edit, or remove projects |
| `GET/POST /tasks`, `PATCH/DELETE /tasks/{id}` | Filter, create, edit, or remove tasks, including waiting details, checklists, and tags |
| `GET/POST /tags`, `PATCH/DELETE /tags/{id}` | List, create, edit, or remove personal task tags |
| `GET /weeks/{weekStart}` | Read the Monday-starting week in the user's time zone, including its Turkish Markdown summary |
| `GET/PUT /day-plans/{date}` | Read or replace the day's ordered task list |
| `GET /timer`, `POST /timer/commands`, `GET /events` | Read the timer, send a versioned command, or stream updates |
| `POST /timer/presence`, `POST /timer/offline-sync` | Record timer attendance or sync an offline timer and its sessions |
| `GET /sessions?from&to`, `PATCH/DELETE /sessions/{id}` | Read focus history or edit or remove a session |
| `POST /sessions`, `POST /sessions/{id}/trim`, `POST /sessions/{id}/resolve` | Add manual history, trim at the attendance cutoff, or keep or discard an overlap |
| `GET /oauth/requests/{id}`, `POST /oauth/requests/{id}/approve`, `POST /oauth/requests/{id}/deny` | Session JWT for reading, approving, or denying an assistant's pending authorization |
| `GET /oauth/grants`, `DELETE /oauth/grants/{id}` | Session JWT for listing and revoking the caller's connected assistants |
| `GET /api-tokens`, `POST /api-tokens`, `DELETE /api-tokens/{id}` | Session JWT for listing, creating, and revoking the caller's personal tokens |

Session access tokens last 15 minutes. Refresh tokens last 30 days per rotation. Browsers receive an HTTP-only `ff_refresh` cookie with `SameSite=Strict` and production `Secure`. Native clients send `X-Refresh-Transport: body` and submit `{"refreshToken":"…"}` when refreshing or logging out.

### Assistant protocol

| Method and path | Access and purpose |
| --- | --- |
| `GET /.well-known/oauth-authorization-server` | Public metadata for authorization code with PKCE S256 and refresh rotation |
| `GET /.well-known/oauth-protected-resource/mcp`, `GET /.well-known/oauth-protected-resource` | Public metadata for the MCP resource |
| `GET /api/v1/oauth/authorize` | Validate an allowlisted CIMD client and redirect to `/oauth/consent?request=…` |
| `POST /api/v1/oauth/token` | Public form-encoded code exchange or refresh for a known client |
| `POST /mcp` | Stateless JSON-RPC over Streamable HTTP, versions `2025-11-25` and `2025-06-18` |

Configure the exact CIMD client IDs and display names in `app.oauth.clients`. OAuth clients use
public-client authentication (`none`) and the resource `<APP_PUBLIC_URL>/mcp`. The scope is
`read`. Session JWTs authorize the management routes. OAuth access tokens (`ff_oat_`) and
personal tokens (`ff_pat_`) authorize MCP. Create a personal token with
`{"name":"Claude Code","expiresInDays":90}`. The allowed lifetimes are 30, 90 and 365 days.
Save the `token` field from the create response when it is displayed.

```sh
claude mcp add --transport http focusflow "${APP_PUBLIC_URL}/mcp" --header "Authorization: Bearer ${FOCUSFLOW_API_TOKEN}"
```

The six tools are `get_today`, `get_week`, `list_sessions`, `list_tasks`, `get_task` and
`list_projects`. Discover their input schemas with `tools/list`. Use `nextCursor` with the same
filters to continue a list. Assistant outputs omit stored link fields and redact links in text.

`./mvnw test` runs unit and MVC slice tests. `./mvnw verify` also runs the PostgreSQL Testcontainers tests. Update the OpenAPI snapshot with `./mvnw verify -Dit.test=OpenApiSnapshotIT -Dopenapi.write=true`.
