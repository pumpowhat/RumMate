# RoomMate

Android app for managing shared expenses and daily life among roommates (students / young professionals renting together). Course project: CSC13009 – Mobile Application Development, Group 6 (*3changlinhngulam*).

## Repo layout

- `android/` – native Android client (standalone Gradle project; open this folder, not the repo root, in Android Studio)
- `backend/` – NestJS (Node.js + TypeScript) REST API (custom backend, **no BaaS** such as Firebase/Supabase for app data)
- `docs/` – `proposal.md` (feature list, source of truth for scope), API notes, diagrams
- `docker-compose.yml` – local PostgreSQL (and later the backend)

## Tech stack

- Mobile: Kotlin + Jetpack Compose (Material 3), Navigation Compose, `@HiltViewModel` + Repository, Retrofit + kotlinx.serialization, Coroutines + Flow, Hilt, DataStore (settings/tokens), Room (local cache), Coil; AGP 9 / Gradle 9, minSdk 27, package `com.group6.roommate`; code organised by `core/`, `data/`, `ui/`, `feature/<name>/`. Must stay within the course scope: see **Android course scope** below
- Backend: Node.js (LTS) + NestJS 12 + TypeScript (ESM: relative imports end in `.js`; tests use Vitest, so `vi.fn()` not `jest.fn()`), REST, JWT (access/refresh) via `@nestjs/jwt` + Passport, server-side Google token verification (`google-auth-library`), role- and room-based authorization with Guards
- Validation: DTOs with `class-validator` / `class-transformer` and a global `ValidationPipe`
- ORM: Drizzle ORM v1 (`drizzle-orm@1.0.0-rc.6`, pinned) via `@nestjs/drizzle`. Inject with `@InjectDrizzle() db: Database` (`src/database/database.types.ts`). Tables live in `src/database/schema/<domain>.ts`, declared with `snakeCase.table(...)` and the helpers in `src/database/columns.ts` (`id`, `money`, `timestamps`). Add constraints Drizzle can't express (triggers) as a custom migration (`npx drizzle-kit generate --custom`)
- DB: PostgreSQL; use transactions for balances and debts
- Realtime: WebSocket gateways (`@nestjs/websockets`, Socket.IO) for chat and status updates; scheduled jobs (`@nestjs/schedule`) for recurring charges, chore rotation, reminders
- Push: Firebase Cloud Messaging (`firebase-admin`) as a delivery channel only (no app data stored there)
- Images: server storage or MinIO; the app takes/picks photos with the system camera or photo picker and uploads them
- OCR: on the server with the Gemini API (`@google/genai`, model from `GEMINI_MODEL`, structured JSON output); the app only uploads the receipt photo, the server sends it to Gemini and validates the result. Tests use a fake `ReceiptReader`, never the real API
- QR invites: the server renders a QR of the deep link `roommate://join?code=…`; the phone's own camera opens the app through an `intent-filter` (no in-app scanner); charts: MPAndroidChart (F19)
- API docs: Swagger/OpenAPI via `@nestjs/swagger`; packaging: Docker

## Domain rules to keep in mind

- Roles: room owner, member, system admin. A room always has exactly one owner; on owner leave/lock, ownership must transfer (chosen successor, else longest-staying member).
- Expense split modes: equal, percentage, fixed amount, by days of stay. Split totals must equal the expense amount.
- Debt reconciliation minimizes the number of transfers; balance updates run in a single DB transaction.
- Receipt flow: photo in chat -> upload -> server OCR -> draft expense (payer = sender) -> sender confirms. Detect duplicate receipts; fall back to manual entry if OCR fails (unreadable photo, Gemini error, timeout or quota).
- Chore rotation skips absent members (data from the stay/absence calendar).
- Requests (join room, absence, payment, chore completion, leave room) follow a submit -> approve flow with status, notification and history.

## Android course scope

The Android app is graded against the CSC13009 course (core lessons plus at least one extended topic); the backend is not. `docs/android-tech.md` lists the allowed shared stack, what not to use, the extended topics applied, and the techniques for every feature F1–F25.

- Before writing an Android task, issue or screen, read that feature's row in `docs/android-tech.md` and put its techniques in the issue. Do not ask the user to restate them.
- Never add ML Kit, CameraX, a use-case/domain layer, LiveData/RxJava, XML views/Fragments, Paging 3, WorkManager or Firebase Auth/Database/Storage.
- New Android tech outside that file needs the user's approval first, and then a line in that file.

## Conventions

- Language: code, identifiers, commits and docs in English; UI strings may be Vietnamese.
- Workflow (full rules in `CONTRIBUTING.md`): `main` is protected, so never commit or push to it. Branch as `<type>/<kebab-name>` with type one of `feat|fix|refactor|docs|test|chore|ci`, then open a PR.
- PRs: squash-merged, title = imperative summary; the description must fill the template's **What**, **Why** and **How was it tested?** (at least one ticked box), which the `PR rules` check enforces. Required checks: `CI passed` and `PR rules`; no approval is required, and the repo owner merges every PR.
- Commits: short imperative subject (e.g. `Add expense split service`).
- Never commit secrets (`.env`, keystores, `google-services.json` with real keys, `backend/.env*` except `.env.example`).

## Commands

- Local DB: `docker compose up -d db` (PostgreSQL on `localhost:5432`, user/pass/db `roommate`)
- Backend (in `backend/`, copy `.env.example` to `.env` first):
  - `npm run start:dev` – watch mode on `http://localhost:3000`
  - `npm test` (Vitest unit), `npm run test:e2e` (needs the DB), `npm run lint` (oxlint), `npm run build`
  - `npm run db:generate` (SQL migration from schema changes into `drizzle/`), `npm run db:migrate`, `npm run db:studio`
- Android (in `android/`; if Gradle complains about Java, use `JAVA_HOME=/opt/android-studio/jbr`):
  - `./gradlew assembleDebug` – build APK; `./gradlew test` – unit tests
  - `./gradlew installDebug && adb shell am start -n com.group6.roommate/.MainActivity` – install and launch on a connected device
  - `adb logcat --pid=$(adb shell pidof -s com.group6.roommate)` – app logs

## Reference

Feature list (25 features in 6 groups) lives in `docs/proposal.md`; the system design (architecture, ERD, flows, API) is in `README.md`.