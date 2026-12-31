# RoomMate

> One app for everything a shared room needs: expenses, debts, chat, chores and supplies.

RoomMate is a native Android app for students and young professionals who rent a room together (typically 3–6 people). It replaces the usual mix of a Zalo/Messenger group, an Excel sheet and a notebook with a single place where **sending a receipt photo in the group chat turns it into a shared expense**, debts are settled with the fewest possible transfers, and every request (join, absence, payment, chore, leave) goes through a clear submit → approve flow with full history.

| | |
| --- | --- |
| **Course** | CSC13009 – Mobile Application Development |
| **Group** | 6 – *3changlinhngulam* |
| **Platform** | Native Android + custom NestJS backend (no BaaS) |
| **Status** | Project skeleton ready; features not implemented yet |

---

## Table of contents

1. [Problem and solution](#1-problem-and-solution)
2. [Actors and roles](#2-actors-and-roles)
3. [Features](#3-features)
4. [Use cases](#4-use-cases)
5. [System design](#5-system-design)
6. [Data model](#6-data-model)
7. [Core business logic](#7-core-business-logic)
8. [Key flows (sequence diagrams)](#8-key-flows-sequence-diagrams)
9. [API overview](#9-api-overview)
10. [Demo scenario](#10-demo-scenario)
11. [Repository layout](#11-repository-layout)
12. [Getting started](#12-getting-started)
13. [Conventions](#13-conventions)
14. [Team](#14-team)
15. [References](#15-references)

---

## 1. Problem and solution

### The problem

People sharing a rented room split rent, electricity, water, internet, chores and supplies, but they talk little and feel awkward about money. Today this happens across a chat group and a spreadsheet:

- receipts get lost in the chat scroll,
- nobody is sure who paid and who still owes,
- chores and supplies are tracked by memory,
- small mistakes turn into conflict.

### The solution

```mermaid
flowchart LR
    subgraph Before["Before: scattered tools"]
        direction TB
        Z["Zalo / Messenger group<br/>receipts, announcements"]
        X["Excel sheet<br/>who owes whom"]
        N["Notebook / memory<br/>chores, supplies"]
    end

    subgraph After["After: RoomMate"]
        direction TB
        C["Room chat"] -->|"receipt photo + OCR"| E["Shared expense"]
        E --> D["Debts, settled with<br/>the fewest transfers"]
        C --> P["Polls, events, notices"]
        CH["Chore rotation"] --- INV["Inventory to shopping list"]
    end

    Before ==>|"one app, one source of truth"| After
```

### What makes it different

Splitwise and Flatastic do not fit the Vietnamese rental context well. RoomMate focuses on:

| Differentiator | Why it matters |
| --- | --- |
| **Chat tied to expenses** | A receipt sent in chat becomes a draft expense. There is no second app and no re-typing. |
| **Utilities by meter reading** | Electricity and water are billed from meter indexes with tiered pricing, the way landlords actually charge. |
| **Split by days of stay** | Someone who went home for two weeks pays less, based on the room's stay/absence calendar. |
| **Payment confirmation** | The payer uploads a transfer screenshot and the receiver confirms it. No "I already sent it!" disputes. |
| **Ownership handover** | A room always has exactly one owner, even when the owner moves out or gets locked. |

---

## 2. Actors and roles

| Actor | Who | Main responsibilities |
| --- | --- | --- |
| **Member** | Anyone who joined a room | Chat, send receipts, record expenses, pay debts, do chores, log supply usage, create and vote in polls |
| **Room owner** | Exactly one member per room | Everything a member can do, plus: approve members, edit permissions, approve absence/leave requests, manage inventory, transfer ownership |
| **System admin** | RoomMate operators | Lock/unlock accounts, handle reported content, view system-wide statistics |

A user can belong to **several rooms** and have a different role in each one. The owner role is per room. The admin role is system-wide.

```mermaid
flowchart LR
    U["User account"] -->|"joins 0..n"| RM["Room membership"]
    RM -->|"role"| R1["MEMBER"]
    RM -->|"role"| R2["OWNER<br/>exactly 1 per room"]
    U -->|"system role"| A["ADMIN<br/>system-wide"]
```

---

## 3. Features

The 26 features are organised into 6 groups. Supporting features that are not counted (profile and settings, dark mode, search and filter, push notifications) are available everywhere.

### Group 1 – Accounts, rooms and members

| # | Feature | Summary |
| --- | --- | --- |
| F1 | Authentication | Email/password and Google sign-in, email verification, forgot/reset password, refresh-token sessions |
| F2 | Room management | Create/edit/dissolve rooms (name, address, photo, max members), switch between joined rooms |
| F3 | Invite and approve members | Expiring invite code + QR, scan to request joining, owner approves/rejects |
| F4 | Member permissions | Per-member permission matrix, remove member, hand over ownership manually, permission change history |
| F5 | Stay and absence calendar | Move-in date, absence requests with reason (owner approves), monthly stay calendar. Feeds F12 and F21 |
| F6 | Leave room, settlement and ownership transfer | Debt summary, hand back items, removal from chores, mandatory successor for the owner, automatic fallback, settlement record |

### Group 2 – Communication and collaboration

| # | Feature | Summary |
| --- | --- | --- |
| F7 | Room chat | Realtime text and images, replies, reactions, pins, read receipts. Quick actions: **Upload receipt**, **Create expense**, **Create poll**, shown as cards in the chat |
| F8 | Announcement board | Post/edit/delete with images, pin, see who has read it |
| F9 | Polls | Single/multiple choice, deadline, close, results chart |
| F10 | Shared events | Room meetings, repairs, guests. Participants, month view, reminders |
| F11 | Issue reports | Report breakages with photos, assign a handler, status new → in progress → done, record the repair cost |

### Group 3 – Shared finance

| # | Feature | Summary |
| --- | --- | --- |
| F12 | Expenses and splitting | Payer, amount, category, receipt photo. Split **equally / by percentage / by fixed amount / by days of stay**. Splits must add up to the total |
| F13 | Automatic receipt recognition | Chat photo → server OCR (Gemini) → extract total, date and store → suggest category → draft expense (payer = sender) → sender confirms. Duplicate warning, manual fallback |
| F14 | Recurring charges | Rent, internet, etc. Cycle, due day, split mode, automatic periods, reminders, pause/end |
| F15 | Utilities by meter | Start/end indexes with meter photo, configurable tiered price, automatic calculation and split, reading history |
| F16 | Debt reconciliation | Net balance per member, suggested **minimum transfers**, drill-down into the items behind each balance |
| F17 | Payment confirmation | Payer transfers with the receiver's **VietQR** (bank, amount and message prefilled), uploads proof, receiver confirms/rejects with a reason, balances update |
| F18 | Shared fund | Contribute, spend with a reason, balance, history, monthly contribution target |
| F19 | Financial reports | Charts by month, category and member, period comparison, PDF/CSV export |
| F26 | Room deposit | The owner sets a default deposit and each member's amount. A new member is asked for it on approval, pays the owner by **VietQR** with proof, and the owner confirms. Leaving members are reminded to collect it from the landlord. Kept apart from expenses, debts and reports |

### Group 4 – Chores and duty roster

| # | Feature | Summary |
| --- | --- | --- |
| F20 | Chore assignment | Title, description, due date, priority, assignee, filters |
| F21 | Automatic rotation | Recurring chores (every N days, weeks or months) rotate in a set order and **skip absent members** (from F5) |
| F22 | Completion check | Submit a photo, reviewer accepts or asks for a redo, on-time rate per member |

### Group 5 – Shopping and shared items

| # | Feature | Summary |
| --- | --- | --- |
| F23 | Shared shopping list | Add items, claim, mark as bought with price, create the matching expense (F12) |
| F24 | Consumables and shared assets | Two tabs. **Consumables**: stock levels and a minimum; low stock is added to the shopping list automatically. **Assets**: photo, owner or shared, location, condition. Only users with permission can add, edit or delete |

### Group 6 – System administration

| # | Feature | Summary |
| --- | --- | --- |
| F25 | Admin console | Find and lock/unlock accounts, handle reported content, dashboard (users, rooms, transactions) |

### How the features connect

Several features feed data into others. Data flows along these edges:

```mermaid
flowchart LR
    F5["F5 Stay calendar"] -->|"days of stay"| F12["F12 Expenses"]
    F5 -->|"absent members"| F21["F21 Rotation"]
    F7["F7 Chat"] -->|"receipt photo"| F13["F13 Receipt OCR"]
    F13 -->|"confirmed draft"| F12
    F7 -->|"quick action"| F9["F9 Polls"]
    F14["F14 Recurring"] -->|"each period"| F12
    F15["F15 Utilities"] -->|"computed bill"| F12
    F11["F11 Issues"] -->|"repair cost"| F12
    F23["F23 Shopping"] -->|"bought item"| F12
    F24["F24 Inventory"] -->|"low stock"| F23
    F12 --> F16["F16 Reconciliation"]
    F17["F17 Payments"] --> F16
    F16 --> F19["F19 Reports"]
    F18["F18 Fund"] --> F19
    F3["F3 Invites"] -->|"approved member"| F26["F26 Deposit"]
    F26 -->|"paid deposit"| F6
    F21 --> F20["F20 Chores"] --> F22["F22 Completion"]
    F16 -->|"outstanding debt"| F6["F6 Leave room"]
    F24 -->|"items held"| F6
    F20 -->|"pending chores"| F6
```

---

## 4. Use cases

### 4.1 Use case overview

The room owner inherits every member use case. Arrows to a box mean the actor can perform every use case in it.

```mermaid
flowchart LR
    Member(("Member"))
    Owner(("Room owner"))
    Admin(("System admin"))
    Guest(("Guest"))
    Google[/"Google OAuth"/]
    Sched[/"Scheduler"/]

    subgraph SYS["RoomMate"]
        direction TB
        subgraph G1["Accounts and rooms"]
            UC1(["Register / Sign in"])
            UC2(["Create room"])
            UC3(["Join room via QR / code"])
            UC4(["Declare stay / request absence"])
            UC5(["Request to leave room"])
        end
        subgraph G2["Communication"]
            UC6(["Chat in room"])
            UC7(["Read / post announcements"])
            UC8(["Create poll / vote"])
            UC9(["Manage events"])
            UC10(["Report issue"])
        end
        subgraph G3["Finance"]
            UC11(["Record and split expense"])
            UC12(["Scan receipt in chat"])
            UC13(["View balances / settle-up plan"])
            UC14(["Pay debt with proof"])
            UC15(["Confirm received payment"])
            UC16(["Contribute to fund"])
            UC17(["View / export reports"])
        end
        subgraph G4["Chores and supplies"]
            UC18(["Submit chore completion"])
            UC19(["Shopping list"])
            UC20(["Log supply usage"])
        end
        subgraph G5["Owner only"]
            UC21(["Approve join / absence / leave"])
            UC22(["Edit permissions / remove member"])
            UC23(["Transfer ownership"])
            UC24(["Configure recurring charges and utilities"])
            UC25(["Configure chore rotation / review chores"])
            UC26(["Manage inventory and assets"])
        end
        subgraph G6["Administration"]
            UC27(["Lock / unlock accounts"])
            UC28(["Moderate reported content"])
            UC29(["System dashboard"])
        end
        UC30(["Generate periods, rotate roster, send reminders"])
    end

    Guest --> UC1
    UC1 -.->|"uses"| Google
    Member --> G1
    Member --> G2
    Member --> G3
    Member --> G4
    Owner -.->|"is a"| Member
    Owner --> G5
    Admin --> G6
    Sched --> UC30
```

> Some G5 actions can be **delegated** to a member through the permission matrix (F4), such as managing inventory or assigning chores. See [7.6](#76-authorization-model).

### 4.2 Use case specifications (key flows)

#### UC12 – Scan receipt in chat (F7, F12, F13)

| | |
| --- | --- |
| **Actor** | Member (sender) |
| **Precondition** | Signed in, active member of the room, has the `expense.create` permission |
| **Trigger** | Taps **Upload receipt** in the chat toolbar |
| **Main flow** | 1. Takes or picks a photo. 2. The app uploads the image. 3. The server reads the text with OCR. 4. The server extracts total, date and store, suggests a category and checks for duplicates. 5. The server posts the image to the chat and creates a **draft expense** (payer = sender, room's default split). 6. The sender reviews or edits the fields and confirms. 7. The expense and its splits are saved in one transaction and balances update. 8. The room is notified and the chat card turns into an expense card. |
| **Alternative flows** | **4a.** No text or no total found → the manual expense form opens with the photo attached. **4b.** Possible duplicate → a warning shows the matching expense. The sender can still confirm or cancel. **6a.** The sender cancels → the draft becomes `CANCELLED` and the image stays in the chat. |
| **Postcondition** | Exactly one expense is linked to the receipt and the chat message. Each member's share is recorded. |

#### UC14 / UC15 – Pay a debt and confirm it (F16, F17)

| | |
| --- | --- |
| **Actors** | Payer (debtor), Receiver (creditor) |
| **Precondition** | F16 shows that the payer owes the receiver |
| **Main flow** | 1. The payer picks a suggested transfer (or enters an amount) and attaches a transfer screenshot. 2. A payment is created as `PENDING` and the receiver gets a push notification. 3. The receiver confirms. 4. The payment becomes `CONFIRMED` and both balances update in one transaction. |
| **Alternative flows** | **3a.** The receiver rejects with a reason → `REJECTED`, balances are unchanged and the payer is notified. **1a.** The payer cancels while the payment is still pending → `CANCELLED`. |
| **Business rules** | Only the receiver can confirm. The amount must be greater than 0. Overpaying is allowed and simply flips the balance. |

#### UC5 / UC23 – Leave the room and hand over ownership (F6)

| | |
| --- | --- |
| **Actor** | Leaving member (possibly the owner), current or new owner as approver |
| **Main flow** | 1. The member submits a leave request. 2. The system builds a **settlement summary**: outstanding debts, items they hold, upcoming chores. 3. If the member is the owner, they **must pick a successor** before submitting. 4. The approver (the owner, or the successor when the owner leaves) approves. 5. In one transaction: membership becomes `LEFT`, ownership is transferred if needed, the member is removed from rotations and held items are reassigned. 6. A settlement record and an ownership-transfer entry are stored and the room is notified. |
| **Alternative flows** | **3a.** The owner's account is locked by an admin, or the owner leaves without a successor → the system auto-assigns the **longest-staying active member**. **3b.** The owner is the last member → the room is archived. |
| **Invariant** | A room with at least one active member always has exactly one owner. |

---

## 5. System design

### 5.1 Architecture overview

```mermaid
flowchart TB
    subgraph Device["Android device"]
        direction TB
        UI["UI layer<br/>screens, ViewModels"]
        Repo["Repositories<br/>single source of truth for the UI"]
        Net["REST client"]
        WS["Socket.IO client"]
        Cache[("Local cache<br/>Room")]
        FCMc["FCM receiver"]
        UI --> Repo
        Repo --> Net
        Repo --> WS
        Repo --> Cache
    end

    subgraph Server["Backend: Docker"]
        direction TB
        API["NestJS REST API<br/>JWT, Guards, ValidationPipe"]
        GW["WebSocket gateway<br/>Socket.IO, one channel per room"]
        JOBS["Scheduler<br/>@nestjs/schedule"]
        OCR["Receipt OCR<br/>ReceiptReader → Gemini API"]
        DOM["Domain modules<br/>rooms, finance, chores, inventory..."]
        API --> DOM
        GW --> DOM
        JOBS --> DOM
        DOM --> OCR
    end

    DB[("PostgreSQL")]
    OBJ[("MinIO / server storage<br/>receipts, proofs, photos")]
    FCM["Firebase Cloud Messaging<br/>delivery only"]
    GOOG["Google OAuth<br/>ID token verification"]
    SMTP["SMTP<br/>verification and reset emails"]
    SW["Swagger UI<br/>/api/docs"]

    Net -->|"HTTPS + JWT"| API
    WS <-->|"WSS + JWT"| GW
    DOM --> DB
    DOM --> OBJ
    DOM -->|"push"| FCM
    FCM -.-> FCMc
    API --> GOOG
    API --> SMTP
    API --- SW
```

**Design principles**

- **No BaaS for app data.** All app data lives in our PostgreSQL. Firebase is used **only** to deliver push notifications, and no app data is stored there.
- **The server is the source of truth for money.** The client never computes final balances. It only displays what the server returns.
- **OCR and parsing run on the server.** The app only takes the photo and uploads it, so it needs no on-device ML library and stays within the course scope. The server sends the photo to the Gemini API, which returns the fields as JSON that matches a fixed schema. The server validates that JSON before it trusts it, so the prompt, schema and model can change without releasing a new app version.
- **REST for commands, WebSocket for events.** All writes go through REST, where they are validated, authorized and transactional. The gateway only broadcasts what changed.

### 5.2 Tech stack

| Layer | Technology |
| --- | --- |
| Mobile | Kotlin + Jetpack Compose (Material 3), Navigation Compose, MVVM (`@HiltViewModel`) + Repository, Retrofit + kotlinx.serialization, Coroutines + Flow, Hilt, DataStore, Room, Coil; AGP 9 / Gradle 9, minSdk 27. Techniques per feature: [docs/android-tech.md](docs/android-tech.md) |
| QR invites | Deep link `roommate://join?code=…` rendered as a QR by the server, opened by the phone's camera through an `intent-filter` |
| Charts | MPAndroidChart |
| Backend | Node.js (LTS) + **NestJS 12** + TypeScript (ESM), Vitest, oxlint |
| Auth | `@nestjs/jwt` + Passport (access/refresh JWT), `google-auth-library` for Google ID tokens |
| Validation | DTOs with `class-validator` / `class-transformer`, global `ValidationPipe` |
| ORM | Drizzle ORM v1 via `@nestjs/drizzle` (`node-postgres` driver), SQL migrations from Drizzle Kit |
| Database | PostgreSQL |
| Realtime | `@nestjs/websockets` + Socket.IO |
| Jobs | `@nestjs/schedule` (cron) |
| Receipt OCR | Gemini API via `@google/genai` (Google AI Studio key, model set by `GEMINI_MODEL`, a Flash-tier model), called from the server with structured JSON output |
| Push | Firebase Cloud Messaging via `firebase-admin` |
| File storage | MinIO (S3-compatible) or server disk |
| API docs | Swagger / OpenAPI via `@nestjs/swagger` |
| Packaging | Docker, `docker-compose` |

### 5.3 Backend module structure

Each feature group is a NestJS module with the same layout: `controller` (HTTP) → `service` (business rules, transactions) → Drizzle queries. Cross-cutting pieces live in `common/`.

```mermaid
flowchart TB
    subgraph Core["Core / shared"]
        AUTH["auth"]
        USERS["users"]
        FILES["files"]
        NOTIF["notifications<br/>DB + FCM + WS"]
        COMMON["common<br/>guards, decorators,<br/>filters, interceptors"]
    end

    subgraph Rooms["Rooms"]
        ROOMS["rooms"]
        MEMBERS["members<br/>permissions, ownership"]
        INVITES["invites"]
        STAYS["stays"]
    end

    subgraph Collab["Collaboration"]
        CHAT["chat + gateway"]
        ANN["announcements"]
        POLLS["polls"]
        EVENTS["events"]
        ISSUES["issues"]
    end

    subgraph Finance["Finance"]
        EXP["expenses + splits"]
        RCPT["receipts"]
        REC["recurring-charges"]
        UTIL["utilities"]
        BAL["balances"]
        PAY["payments"]
        FUND["fund"]
        REP["reports"]
    end

    subgraph House["Household"]
        CHORES["chores + rotation"]
        SHOP["shopping"]
        INV["inventory + assets"]
    end

    ADMIN["admin"]

    RCPT --> EXP
    REC --> EXP
    UTIL --> EXP
    SHOP --> EXP
    ISSUES --> EXP
    EXP --> BAL
    PAY --> BAL
    EXP --> STAYS
    CHORES --> STAYS
    INV --> SHOP
    CHAT --> RCPT
    MEMBERS --> BAL
    Finance --> NOTIF
    Collab --> NOTIF
    House --> NOTIF
```

### 5.4 Android app structure

```mermaid
flowchart LR
    subgraph Presentation
        S["Screens"] --> VM["ViewModel<br/>UI state"]
    end
    subgraph Data
        R["Repository"] --> REM["Remote<br/>Retrofit + Socket.IO"]
        R --> LOC["Local cache<br/>Room"]
    end
    VM --> R
```

Main navigation, scoped to the **currently selected room**:

| Tab | Contents |
| --- | --- |
| **Chat** | Room chat with receipt / expense / poll quick actions |
| **Money** | Expenses, balances and settle-up, payments, fund, recurring charges, utilities, reports |
| **Chores** | My chores, rotation calendar, review queue |
| **Home** | Inventory, assets, shopping list, announcements, events, issues |
| **Room** | Members, permissions, invites, stay calendar, requests, leave room |

A room switcher in the top bar changes the active room. Profile and settings (dark mode, notifications) sit outside the room scope.

### 5.5 Realtime and notifications

```mermaid
flowchart LR
    W["REST write<br/>e.g. confirm expense"] --> TX["DB transaction commits"]
    TX --> EVT["Domain event<br/>expense.created"]
    EVT --> NS["NotificationService"]
    NS --> DBN[("notifications table<br/>in-app inbox")]
    NS --> GW["Socket.IO: emit to<br/>room:roomId"]
    NS --> FCM["FCM: push to members<br/>who are offline or in the background"]
```

- Clients join the Socket.IO channel `room:{roomId}` after connecting. The JWT is checked during the handshake and membership is checked before joining a channel.
- Events are emitted **after commit**, so clients never see data that was rolled back.
- When a socket reconnects, the client re-fetches the latest page through REST, so missed events do not matter.

**Notifications**

- `NotificationService.notify…` runs after commit and never fails the request. Each recipient gets an inbox row (`notifications.payload` holds `title`, `body`, `category` and the item ids), a `notification:new` socket event and an FCM **data** message, so the app builds every notification itself. The actor is never notified.
- `category` is the bottom-bar tab: `chat`, `expenses` (expenses, payments), `chores`, `home` (announcements, polls) and `room` (join requests, absences). Chat messages are pushed but not stored: the Chat badge counts messages after the member's read marker.
- `GET /rooms/{roomId}/badges` returns the count per tab (100 means more than 99). `GET /me/notifications?roomId=` lists the inbox, `POST /me/notifications/read` marks ids, a room or one tab of it as read, and `PUT` / `DELETE /me/devices` register or remove the phone's FCM token.
- Without `FIREBASE_CREDENTIALS_PATH` (server) or `google-services.json` (app) pushes are off; badges and the inbox still work.

**Socket events (server → client)**

| Event | Payload | Used by |
| --- | --- | --- |
| `message:new`, `message:updated` | message | F7 |
| `message:deleted` | `{roomId, messageId}` | F25: an administrator hid the message |
| `message:read` | `{memberId, lastReadMessageId}` | F7 read receipts |
| `typing` | `{memberId}` | F7 |
| `expense:created`, `expense:updated` | expense card | F7, F12, F13 |
| `balance:changed` | `{memberId, net}`[] | F16 |
| `payment:status` | payment | F17 |
| `fund:changed` | `{roomId}` | F18 |
| `deposit:changed` | `{roomId}` | F26 |
| `poll:updated` | poll results | F9 |
| `request:status` | join / absence / leave request | F3, F5, F6 |
| `notification:new` | `{roomId, category, type}`, only to the recipients | All: tab badges |

### 5.6 Scheduled jobs

All schedules use the `Asia/Ho_Chi_Minh` time zone. Jobs are **idempotent**: each one checks a unique key, such as `(charge_id, period_start)`, so re-running a job never creates duplicates.

| Job | Schedule | Action | Feature |
| --- | --- | --- | --- |
| Generate recurring periods | Hourly at :05 | Create the next charge period `remind_days_before` days ahead, and post its expense on the due date. The 00:05 run does the work; the later ones catch up if the server was off | F14 |
| Due-date reminders | Hourly, 08:00–20:00 | Notify the payer and members once about each upcoming charge period. Debt reminders are planned | F14, F16 |
| Create rotation turns | Daily 00:10 | Create the missing upcoming chores of each rotation, skipping absent members | F21 |
| Rotation reminders | Daily 07:00 | Remind assignees of rotation chores due in the next 24 hours | F21 |
| Chore deadlines | Hourly | Remind assignees, and tell the owner when a chore is overdue | F20, F22 |
| Event reminders | Every minute | Notify participants before an event starts | F10 |
| Close polls | Every minute | Close polls whose deadline has passed and push results | F9 |
| Expire invites and requests | Hourly | Mark expired invites and stale join, absence and chore swap requests as `EXPIRED` | F3, F5, chore swaps |
| Monthly reconciliation | 1st of the month, 00:30 | Save a `PERIOD` settlement snapshot of every room's balances and suggested transfers | F16 |
| Balance consistency check | Daily 03:00 | Recompute balances from the ledger and report rows that differ from `MEMBER_BALANCE` | F16 |

### 5.7 Security

| Concern | Approach |
| --- | --- |
| Passwords | Hashed with bcrypt/argon2. Strength rules are enforced at registration |
| Sessions | Short-lived access JWT (~15 min) and long-lived refresh token (~30 days), **rotated** on every use and stored hashed. Reuse revokes the whole token family |
| Google sign-in | The app sends the Google ID token. The server verifies signature, audience and expiry with `google-auth-library`, then links the account by `google_sub` |
| Authorization | Guards in order: JWT → room membership → permission (see [7.6](#76-authorization-model)) |
| Input | DTO validation with whitelist mode. Unknown fields are rejected |
| Files | Type and size checked, served through short-lived signed URLs, never public buckets |
| Locked accounts | A lock revokes refresh tokens and disconnects sockets immediately |
| Secrets | `.env` only (never committed). `.env.example` documents the variables |

---

## 6. Data model

All money is stored as **integer VND (`bigint`)**, never as floating point. IDs are UUIDs. Timestamps are stored in UTC. The model is split into three diagrams for readability.

For the tables documented below, columns are `NOT NULL` with no default unless specified. A standalone UUID primary key defaults to `gen_random_uuid()`. A room-scoped foreign key to a member, or to another room-owned record, includes `room_id` to prevent cross-room references. Referenced pairs such as `(room_id, id)` have a matching unique key. Foreign keys use `ON DELETE RESTRICT` unless indicated. A member who leaves or is removed keeps their membership record for history.

### 6.1 Identity, rooms and membership

```mermaid
erDiagram
    USER ||--o{ ROOM_MEMBER : "belongs to"
    USER ||--o{ REFRESH_TOKEN : has
    USER ||--o{ DEVICE_TOKEN : has
    USER ||--o{ ACCOUNT_ACTION_TOKEN : requests
    REFRESH_TOKEN |o--o| REFRESH_TOKEN : replaces
    ROOM ||--o{ ROOM_MEMBER : has
    ROOM ||--o{ INVITE : issues
    ROOM ||--o{ JOIN_REQUEST : receives
    ROOM_MEMBER |o--o| ROOM : owns
    ROOM_MEMBER ||--o{ INVITE : creates
    INVITE ||--o{ JOIN_REQUEST : "used by"
    USER ||--o{ JOIN_REQUEST : submits
    ROOM_MEMBER |o--o{ JOIN_REQUEST : reviews
    ROOM ||--o{ OWNERSHIP_TRANSFER : logs
    ROOM_MEMBER ||--o{ ABSENCE : declares
    ROOM_MEMBER ||--o{ LEAVE_REQUEST : submits
    ROOM_MEMBER |o--o{ LEAVE_REQUEST : "succeeds in"
    ROOM_MEMBER |o--o{ ABSENCE : reviews
    LEAVE_REQUEST |o--o| OWNERSHIP_TRANSFER : triggers
    ROOM_MEMBER ||--o{ PERMISSION_LOG : "is subject of"
    ROOM_MEMBER ||--o{ PERMISSION_LOG : writes

    USER {
        uuid id PK
        text email UK
        text password_hash "optional"
        text google_sub UK "optional"
        text display_name
        text avatar_url "optional"
        enum system_role "USER | ADMIN"
        enum status "ACTIVE | LOCKED"
        timestamptz email_verified_at
        boolean email_verification_required
        text bank_bin "optional, F17"
        text bank_account_number "optional, F17"
        text bank_account_name "optional, F17"
        timestamptz created_at
    }
    ROOM {
        uuid id PK
        text name
        text address
        uuid photo_file_id FK
        int max_members
        uuid owner_member_id FK
        enum default_split_mode "EQUAL | DAYS"
        bigint default_deposit "VND, asked from new members"
        enum status "ACTIVE | ARCHIVED"
        timestamptz created_at
    }
    ROOM_MEMBER {
        uuid id PK
        uuid room_id FK
        uuid user_id FK
        enum role "OWNER | MEMBER"
        text[] permissions
        enum status "ACTIVE | LEFT | REMOVED"
        timestamptz joined_at
        date move_in_on
        timestamptz left_at
    }
    INVITE {
        uuid id PK
        uuid room_id FK
        uuid created_by_member_id FK
        text code UK
        enum status "ACTIVE | REVOKED | EXPIRED"
        timestamptz created_at
        timestamptz expires_at
        timestamptz revoked_at
        int max_uses
    }
    JOIN_REQUEST {
        uuid id PK
        uuid room_id FK
        uuid user_id FK
        uuid invite_id FK
        enum source "QR | CODE"
        enum status "PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED"
        timestamptz requested_at
        timestamptz expires_at
        timestamptz resolved_at
        uuid reviewed_by_member_id FK
        text reject_reason
    }
    ABSENCE {
        uuid id PK
        uuid room_id FK
        uuid member_id FK
        date start_date
        date end_date
        enum reason "HOMETOWN | BUSINESS_TRIP | TRAVEL | OTHER"
        text note
        enum status "PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED"
        timestamptz requested_at
        uuid reviewed_by_member_id FK
        timestamptz resolved_at
        text reject_reason
    }
    LEAVE_REQUEST {
        uuid id PK
        uuid room_id FK
        uuid member_id FK
        uuid successor_member_id FK
        text note
        enum status "PENDING | APPROVED | REJECTED | CANCELLED"
        bigint fund_refund "VND"
        boolean deposit_returned "null when not asked or answered"
        timestamptz requested_at
        uuid reviewed_by_member_id FK
        timestamptz resolved_at
        text reject_reason
    }
    OWNERSHIP_TRANSFER {
        uuid id PK
        uuid room_id FK
        uuid from_member_id FK
        uuid to_member_id FK
        enum reason "MANUAL | LEAVE | ACCOUNT_LOCKED"
        uuid leave_request_id FK, UK
        uuid initiated_by_member_id FK "null when automatic"
        timestamptz created_at
    }
    REFRESH_TOKEN {
        uuid id PK
        uuid user_id FK
        text token_hash UK
        uuid family_id
        uuid replaced_token_id FK, UK
        timestamptz issued_at
        timestamptz expires_at
        timestamptz revoked_at
        enum revoke_reason "ROTATED | LOGOUT | REUSE | ACCOUNT_LOCKED | PASSWORD_RESET"
    }
    DEVICE_TOKEN {
        uuid id PK
        uuid user_id FK
        text fcm_token UK
        timestamptz created_at
        timestamptz last_seen_at
    }
    ACCOUNT_ACTION_TOKEN {
        uuid id PK
        uuid user_id FK
        enum purpose "VERIFY_EMAIL | RESET_PASSWORD"
        text token_hash UK
        text email_at_issue
        timestamptz created_at
        timestamptz expires_at
        timestamptz consumed_at
    }
    PERMISSION_LOG {
        uuid id PK
        uuid room_id FK
        uuid member_id FK
        uuid changed_by_member_id FK
        text[] before
        text[] after
        timestamptz created_at
    }
```

#### Constraints and indexes

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `USER` | `password_hash`, `google_sub`, `avatar_url`, `email_verified_at` and the three `bank_*` columns are nullable. Defaults are `system_role = USER`, `status = ACTIVE`, `email_verification_required = false` and `created_at = now()`. | Store a nonblank, trimmed, lowercase email with a unique key. Require a nonblank display name and at least one login method. A present `google_sub` is nonblank and unique. The bank account (F17 VietQR) is all set or all null: a 6-digit NAPAS `bank_bin`, a 4–19 character alphanumeric `bank_account_number` and a nonblank `bank_account_name`. |
| `REFRESH_TOKEN` | `replaced_token_id`, `revoked_at` and `revoke_reason` are nullable. `issued_at` defaults to `now()`. `user_id` references `USER` with `CASCADE`. The optional predecessor FK targets the unique `(user_id, family_id, id)` and uses deferred `NO ACTION` so a whole family can be deleted together. | Unique `token_hash`, unique `replaced_token_id`, and partial unique `(user_id, family_id)` where `revoked_at IS NULL`. A root has no predecessor and is unique per `(user_id, family_id)`. Require `expires_at > issued_at` and set the revocation reason and time together, with `revoked_at >= issued_at`. Index `(user_id, family_id, issued_at)` for revocation and `(expires_at)` for cleanup. |
| `DEVICE_TOKEN` | `user_id` references `USER` with `CASCADE`. `created_at` and `last_seen_at` default to `now()`. | `fcm_token` is globally unique and nonblank. Registration upserts by token and updates `last_seen_at`, so an installation that switches accounts only receives pushes for its current user. Index `(user_id)` for delivery. |
| `ACCOUNT_ACTION_TOKEN` | `consumed_at` is nullable and `created_at` defaults to `now()`. `user_id` references `USER` with `CASCADE`. | The token hash is unique. `expires_at > created_at`. Consume once in the same transaction as verifying the current email or resetting the password. Match the purpose and current email against the issued token. Index `(user_id, purpose, created_at DESC)` for invalidating previous codes and `(expires_at)` for cleanup. |
| `ROOM` | `address`, `photo_file_id` and `owner_member_id` are nullable. The optional `FILE` FK uses `SET NULL`. The same-room owner FK uses `NO ACTION` and is initially deferred. Defaults are `status = ACTIVE`, `default_split_mode = EQUAL`, `default_deposit = 0` and `created_at = now()`. | A trimmed name must be nonempty, `max_members > 0` and `default_deposit >= 0`. Restrict `default_split_mode` to `EQUAL` or `DAYS` so an OCR draft can use the room default without per-expense percentages or amounts. `owner_member_id` is required for `ACTIVE` and null for `ARCHIVED`. Creation preallocates the owner membership ID. A deferred constraint trigger on room and membership changes verifies that the pointer identifies an active owner at commit. Ownership transfer, archival and capacity changes lock the room row. Reject a capacity below the number of active members. |
| `ROOM_MEMBER` | `move_in_on` and `left_at` are nullable. Defaults are `role = MEMBER`, `status = ACTIVE`, `joined_at = now()` and `permissions = ARRAY['expense.create']`. `room_id` and `user_id` reference `ROOM` and `USER`. | Partial unique `(room_id, user_id)` for `status = 'ACTIVE'` serves `RoomMemberGuard` in RUM-11 and room member lists. Partial unique `(room_id)` for `role = 'OWNER' AND status = 'ACTIVE'` allows at most one active owner. Index `(user_id, joined_at DESC)` for the user's active rooms and history. `left_at` is null exactly while active, must be at or after `joined_at` when set, and an owner must be active. Show the move-in date or fall back to the local join date. For a new member's expense history, `EXPENSE.spent_on` starts at the local membership join date, inclusive. |
| `INVITE` | `max_uses` is nullable for unlimited uses. `revoked_at` is nullable. Defaults are `status = ACTIVE`, `created_at = now()` and `expires_at = now() + interval '24 hours'`. The creator FK points to a room member. | `code` is globally unique, nonblank and stored in trimmed uppercase. `expires_at > created_at` and `max_uses > 0` when set. `revoked_at` is present exactly for `REVOKED`. Partial unique `(room_id)` for `status = 'ACTIVE'` supports one current code per room. Refresh ends the old code and inserts its replacement in a room-locked transaction. Partial index `(expires_at)` for active invites drives the expiry job. |
| `JOIN_REQUEST` | `resolved_at`, `reviewed_by_member_id` and `reject_reason` are nullable. Defaults are `status = PENDING` and `requested_at = now()`. On insert, set `expires_at = requested_at + interval '168 hours'` (7 days). The request references the applicant `USER`, the originating invite and, when reviewed, a same-room member. | Partial unique `(room_id, user_id)` for `PENDING`. Index `(room_id, requested_at DESC)` for pending reviews, `(user_id, status, requested_at DESC)` for the room picker, `(room_id, invite_id)` for usage counts and `(expires_at)` for pending expiry. Require expiry after submission, a resolution timestamp exactly for terminal states, a reviewer for approval/rejection, and a nonempty reason for rejection. Each committed request consumes one invite use, including requests later rejected, cancelled or expired. A retry that returns the same request consumes no additional use. Check the invite deadline and count requests across all statuses under the invite lock before inserting. Pending requests retain their own deadline when the code is refreshed or expires. Approval locks the room, rechecks the deadline, reviewer authority, room capacity and existing active membership, then creates the membership and resolves the request atomically. Record transitions with actor and time in `AUDIT_LOG` as in §7.1. |
| `PERMISSION_LOG` | `created_at` defaults to `now()`. Both actor and subject are same-room `ROOM_MEMBER` FKs. | `before` and `after` are distinct, canonical sets of allowed permission keys. Update `ROOM_MEMBER.permissions` and append the audit row in the same transaction. Index `(room_id, member_id, created_at DESC)` for a member's history. |

F1 uses the verified Google subject as the provider identity and links by email only after the server verifies the provider's email claim and the account-linking requirements. Store hashes for refresh and account action tokens. To rotate, lock the user row, check that the user is active, and verify the presented token hash. Revoke the current token with `ROTATED` and insert its successor in the same family in one transaction. If the presented token was already rotated, revoke the family's remaining live token before returning the authentication failure. Keep rotated token hashes at least as long as the family has a usable token. Logout revokes a family. Account lock and password reset revoke all user families under the same lock.

An account that signs up while the server has SMTP gets `email_verification_required = true` and no session until it enters the emailed code. If the mailbox belongs to someone else, its owner can take the account over with a password reset.

Verification and reset emails carry an eight-character code that the user types into the app, because mail clients drop links with the app's own scheme. The server stores only an HMAC of the code, keyed with `JWT_ACCESS_SECRET`. A reset code works for 15 minutes and a verification code for 24 hours; a newer code replaces it. Each account gets at most one code a minute and five an hour per purpose.

Constrain the permission array to distinct, non-null keys from §7.6. The `OWNER` role grants owner-only actions. The **Treasurer** chip follows `fund.manage`. The room picker uses both active memberships and pending requests. The server renders the QR of the deep link `roommate://join?code=…`; scanning it with the phone's camera opens the app's join screen. The approval count and remaining capacity are derived from pending joins and active memberships.

#### Constraints and indexes: stays, leaving and ownership

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `ABSENCE` | `note`, `reviewed_by_member_id`, `resolved_at` and `reject_reason` are nullable. Defaults are `status = PENDING` and `requested_at = now()`. The member and reviewer are same-room `ROOM_MEMBER` FKs. | `end_date >= start_date`; both dates are inclusive local dates in `Asia/Ho_Chi_Minh` and fall within the stay (from `move_in_on`, or the local join date if it is not set, until `left_at`). `reason = OTHER` requires a nonblank `note`. A resolution timestamp is set exactly for terminal states, a reviewer for `APPROVED` and `REJECTED`, and a nonblank `reject_reason` for `REJECTED`. An exclusion constraint `EXCLUDE USING gist (member_id WITH =, daterange(start_date, end_date, '[]') WITH &&) WHERE (status IN ('PENDING', 'APPROVED'))` stops overlapping requests (needs `btree_gist`). A GiST index on `(room_id, daterange(start_date, end_date, '[]'))` for approved rows serves the month calendar, F12 day counts and F21 rotation. Index `(room_id, status, requested_at DESC)` for the owner's review list. The owner's own absence is approved on submission with the owner as reviewer. The expiry job sets `EXPIRED` on pending requests whose `end_date` has passed. Approval does not change expenses already split by days: `EXPENSE_SPLIT.weight` keeps the day count used at the time. |
| `LEAVE_REQUEST` | `successor_member_id`, `note`, `deposit_returned`, `reviewed_by_member_id`, `resolved_at` and `reject_reason` are nullable. Defaults are `status = PENDING`, `fund_refund = 0` and `requested_at = now()`. Member, successor and reviewer are same-room `ROOM_MEMBER` FKs. | Partial unique `(member_id)` for `PENDING`. A successor is required when the requester is the owner and another active member exists. The successor must differ from the requester and be an active member. A non-owner has no successor. `fund_refund >= 0`. `deposit_returned` keeps the answer of a member with a `PAID` deposit (F26) and never blocks the request. Resolution fields follow the `ABSENCE` rules. The approver is the owner. When the owner is leaving, the approver is the effective successor: the chosen successor while they are an active member with an active account, otherwise the longest-staying other active member (§7.7). If the chosen successor leaves or their account is locked while the request is pending, the transaction that ends their membership or locks the account also points `successor_member_id` at that fallback and notifies them, so the request never waits on an ineligible approver. If no other active member remains, it clears the successor. A manual handover while the owner's request is pending also clears it, and the new owner reviews the request. An owner who is the last active member approves their own request, and approval archives the room (§7.7). Archiving also requires `fund_refund` to equal `ROOM_FUND.balance`, so the last member takes the remaining cash and the fund ends at zero. Submission requires the requester's balance to be covered by their pending or confirmed payments. It also requires no open asset loan of theirs. Approval locks the room row, then the leaving member's `MEMBER_BALANCE` and the `ROOM_FUND` row. It rechecks that the balance is exactly zero, that no `PENDING` payment has the member as sender or receiver, that none of their fund contributions is `PENDING`, that the reviewer is still the approver defined above, and that no `BORROWED` or `RETURN_PENDING` loan exists where the member is the borrower or owns the asset. The sender cancels, and the receiver confirms or rejects, every pending payment first, so a duplicate transfer cannot recreate a balance after departure. In the same transaction it:<br>• sets the membership to `LEFT` with `left_at`;<br>• removes the member from rotation queues;<br>• pauses every recurring charge that is not `ENDED` and has the member as payer (see `RECURRING_CHARGE_SHARE`);<br>• reassigns their open `TODO` chores: upcoming turns go to the next eligible members in their queue (§7.8), while manual chores and turns that are already due become unassigned for the owner to reassign;<br>• archives the assets they own, since they take them along;<br>• writes the `LEAVE` settlement record;<br>• recalculates `fund_refund` from the locked fund and records it as a `REFUND` fund transaction (the member's share of the balance, in proportion to the confirmed contributions of the active members, rounded down);<br>• transfers ownership when the requester is the owner. Index `(room_id, status, requested_at DESC)` for pending requests. |
| `OWNERSHIP_TRANSFER` | `leave_request_id` and `initiated_by_member_id` are nullable. `created_at` defaults to `now()`. Both members, the initiator and the leave request are same-room FKs. | `from_member_id <> to_member_id`. `leave_request_id` is required for `LEAVE` and null otherwise, and unique. `MANUAL` requires an initiator (the current owner); `ACCOUNT_LOCKED` has none and records the admin in `AUDIT_LOG`. Insert the row in the same transaction that changes the two roles and updates `ROOM.owner_member_id`, so the deferred owner check in this section's room rules passes at commit. Demote the current owner to `MEMBER` before promoting the new owner: the partial unique index on the active owner cannot be deferred. Index `(room_id, created_at DESC)` for the ownership history. |

### 6.2 Finance

```mermaid
erDiagram
    ROOM ||--o{ EXPENSE : records
    EXPENSE ||--|{ EXPENSE_SPLIT : "split into"
    ROOM_MEMBER ||--o{ EXPENSE_SPLIT : owes
    ROOM_MEMBER ||--o{ EXPENSE : pays
    ROOM_MEMBER ||--o{ EXPENSE : records
    RECURRING_CHARGE ||--o{ RECURRING_CHARGE_SHARE : "split among"
    ROOM_MEMBER ||--o{ RECURRING_CHARGE_SHARE : "takes part in"
    ROOM ||--o{ RECEIPT_SCAN : scans
    MESSAGE ||..o| RECEIPT_SCAN : "holds receipt"
    FILE ||..o{ RECEIPT_SCAN : "is scanned"
    EXPENSE |o..o| RECEIPT_SCAN : confirms
    EXPENSE |o..o{ RECEIPT_SCAN : "is duplicate candidate"
    RECURRING_CHARGE ||--o{ CHARGE_PERIOD : generates
    CHARGE_PERIOD |o--o| EXPENSE : posts
    ROOM ||--o{ UTILITY_TARIFF : configures
    ROOM ||--o{ METER_READING : records
    UTILITY_TARIFF ||--o{ UTILITY_TARIFF_TIER : defines
    UTILITY_TARIFF ||--o{ METER_READING : prices
    ROOM_MEMBER ||--o{ METER_READING : records
    METER_READING |o--o| EXPENSE : creates
    ROOM_MEMBER ||--o{ PAYMENT : "sends / receives"
    EXPENSE |o--o{ PAYMENT : "paid back by"
    PAYMENT |o--o| PAYMENT : "resends"
    ROOM_MEMBER ||--|| MEMBER_BALANCE : has
    ROOM ||--o| ROOM_FUND : keeps
    ROOM_FUND ||--o{ FUND_TXN : "fund ledger"
    ROOM_MEMBER ||--o{ FUND_TXN : "contributes / spends"
    LEAVE_REQUEST |o--o| FUND_TXN : refunds
    ROOM ||--o{ ROOM_DEPOSIT : "is secured by"
    ROOM_MEMBER ||--o| ROOM_DEPOSIT : "puts down"
    ROOM ||--o{ SETTLEMENT : "reconciled in"
    LEAVE_REQUEST |o--o| SETTLEMENT : "closed by"

    EXPENSE {
        uuid id PK
        uuid room_id FK
        uuid payer_member_id FK
        uuid created_by_member_id FK
        text title
        bigint amount "VND"
        enum category "FOOD | UTILITIES | RENT | HOUSEHOLD | REPAIR | OTHER"
        date spent_on
        enum split_mode "EQUAL | PERCENT | FIXED | DAYS"
        date stay_from "DAYS only"
        date stay_to "DAYS only"
        enum source "MANUAL | RECEIPT | RECURRING | UTILITY | SHOPPING | ISSUE"
        uuid source_id
        uuid receipt_file_id FK
        text note
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }
    EXPENSE_SPLIT {
        uuid expense_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        bigint share "VND"
        numeric weight "percent or days, precision 7, scale 2"
    }
    RECEIPT_SCAN {
        uuid id PK
        uuid room_id FK
        uuid message_id FK, UK
        uuid file_id FK
        text raw_text
        bigint total
        date receipt_date
        time receipt_time "local time printed on the receipt"
        text store
        text category_guess
        jsonb field_confidence
        uuid duplicate_expense_id FK
        uuid expense_id FK, UK
        enum status "DRAFT | CONFIRMED | CANCELLED"
        timestamptz created_at
        timestamptz resolved_at
    }
    RECURRING_CHARGE {
        uuid id PK
        uuid room_id FK
        uuid payer_member_id FK "pays the provider up front"
        uuid created_by_member_id FK
        text name
        bigint amount "VND"
        enum category "FOOD | UTILITIES | RENT | HOUSEHOLD | REPAIR | OTHER"
        enum cycle "MONTHLY | WEEKLY"
        int due_day "day of month, or ISO weekday"
        int remind_days_before
        enum split_mode "EQUAL | PERCENT | FIXED | DAYS"
        bool all_members
        date starts_on
        date ends_on
        date resumed_on
        enum status "ACTIVE | PAUSED | ENDED"
        timestamptz created_at
        timestamptz updated_at
    }
    RECURRING_CHARGE_SHARE {
        uuid charge_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        numeric weight "percent or VND, precision 15, scale 2"
    }
    CHARGE_PERIOD {
        uuid id PK
        uuid room_id FK
        uuid charge_id FK
        date period_start "unique with charge_id"
        date due_on
        timestamptz reminded_at
        uuid expense_id FK, UK
        timestamptz created_at
    }
    UTILITY_TARIFF {
        uuid id PK
        uuid room_id FK
        enum kind "ELECTRIC | WATER"
        enum pricing_mode "FLAT | TIERED"
        date effective_from
        bigint flat_unit_price "VND per kWh or m3"
    }
    UTILITY_TARIFF_TIER {
        uuid tariff_id PK, FK
        int tier_number PK
        numeric lower_usage "precision 15, scale 3"
        numeric upper_usage "precision 15, scale 3"
        bigint unit_price "VND per kWh or m3"
    }
    METER_READING {
        uuid id PK
        uuid room_id FK
        enum kind "ELECTRIC | WATER"
        uuid tariff_id FK
        date period_start
        numeric start_index "precision 15, scale 3"
        numeric end_index "precision 15, scale 3"
        uuid photo_file_id FK
        uuid recorded_by_member_id FK
        timestamptz recorded_at
        timestamptz photo_taken_at
        bigint amount
        uuid expense_id FK
    }
    PAYMENT {
        uuid id PK
        uuid room_id FK
        uuid from_member_id FK
        uuid to_member_id FK
        bigint amount "VND"
        uuid expense_id FK "optional: the bill it pays back"
        uuid proof_file_id FK
        text note
        enum status "PENDING | CONFIRMED | REJECTED | CANCELLED"
        enum reject_reason "NOT_RECEIVED | WRONG_AMOUNT | UNCLEAR_PROOF | OTHER"
        text reject_note
        uuid resend_of_payment_id FK, UK
        timestamptz created_at
        timestamptz resolved_at
    }
    MEMBER_BALANCE {
        uuid member_id PK, FK
        uuid room_id FK
        bigint net "positive means others owe them"
        timestamptz updated_at
    }
    ROOM_FUND {
        uuid room_id PK, FK
        bigint balance "VND"
        bigint monthly_contribution "VND per member"
        timestamptz updated_at
    }
    FUND_TXN {
        uuid id PK
        uuid room_id FK
        uuid member_id FK "contributor, spender or refund recipient"
        uuid recorded_by_member_id FK
        enum kind "CONTRIBUTE | SPEND | REFUND"
        bigint amount "VND"
        date period_month "CONTRIBUTE only"
        text reason
        uuid file_id FK "transfer proof or receipt"
        uuid leave_request_id FK, UK
        enum status "PENDING | CONFIRMED | REJECTED | CANCELLED"
        uuid reviewed_by_member_id FK
        timestamptz created_at
        timestamptz resolved_at
    }
    ROOM_DEPOSIT {
        uuid member_id PK, FK
        uuid room_id FK
        bigint amount "VND"
        enum status "UNPAID | PENDING | PAID | CANCELLED"
        uuid proof_file_id FK
        timestamptz submitted_at
        text reject_reason
        uuid confirmed_by_member_id FK
        timestamptz paid_at
        timestamptz created_at
        timestamptz updated_at
    }
    SETTLEMENT {
        uuid id PK
        uuid room_id FK
        enum kind "PERIOD | LEAVE"
        date period_start
        date period_end
        uuid leave_request_id FK, UK
        jsonb balances "memberId, net"
        jsonb transfers "fromMemberId, toMemberId, amount"
        uuid created_by_member_id FK "null for the scheduled job"
        timestamptz created_at
    }
```

#### Constraints and indexes: expenses, debts, payments and fund

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `EXPENSE` | `stay_from`, `stay_to`, `source_id`, `receipt_file_id`, `note` and `deleted_at` are nullable. Defaults are `category = OTHER`, `source = MANUAL` and `created_at = updated_at = now()`. Payer and recorder are same-room `ROOM_MEMBER` FKs; `receipt_file_id` references a same-room `FILE` with `SET NULL (receipt_file_id)`. | Nonblank `title` and `amount > 0`. `stay_from` and `stay_to` are required exactly for `DAYS`, with `stay_to >= stay_from`. `source_id` is null exactly for `MANUAL`; partial unique `(source, source_id)` where `source <> 'MANUAL'` and `deleted_at IS NULL` makes posting from a receipt, period, reading, shopping item or issue idempotent; deleting the expense frees its source, and deleting a `UTILITY` expense also clears the reading's `expense_id` so the reading can be posted again. A `UTILITY` expense keeps the reading's amount on edit. Every live expense has at least one split, and the splits add up to `amount`: a deferred constraint trigger on `EXPENSE` and `EXPENSE_SPLIT` checks it at commit (the API returns `422` before that). Index live rows `(room_id, spent_on DESC, created_at DESC, id DESC)` for the ledger, `(room_id, category, spent_on)` for F19, and `(room_id, payer_member_id, spent_on DESC)` for the balance drill-down. Create, edit and delete run in one transaction that locks the `MEMBER_BALANCE` rows of the payer and every old and new split member in `member_id` order, reverses the old effect and applies the new one. Delete sets `deleted_at`; a hidden expense keeps its splits for history. |
| `EXPENSE_SPLIT` | `weight` is nullable. Reference the expense with `CASCADE` and the member, both including `room_id`. | PK `(expense_id, member_id)` and `share >= 0`. `weight` is null for `EQUAL` and `FIXED`, a percentage in `(0, 100]` for `PERCENT` (the weights add up to 100), and the whole number of days present for `DAYS` (the expense's total days are positive). The day count is a snapshot of §7.2 at save time. Split members must be active members when the expense is recorded. Index `(room_id, member_id, expense_id)` for "my share" lists and the drill-down. |
| `RECURRING_CHARGE` | `ends_on` and `resumed_on` are nullable. Periods due before `resumed_on` are never created: it is set when a paused charge resumes or its schedule changes. Defaults are `category = RENT`, `cycle = MONTHLY`, `remind_days_before = 3`, `split_mode = EQUAL`, `all_members = true`, `status = ACTIVE` and `created_at = updated_at = now()`. Payer and creator are same-room members. | Nonblank `name`, `amount > 0` and `remind_days_before` between 0 and 14. `due_day` is 1–31 for `MONTHLY` (a short month uses its last day) and 1–7 for `WEEKLY`. `ends_on >= starts_on` when set. `all_members` is allowed only for `EQUAL` and `DAYS`, and means every active member at posting time. Otherwise the share rows list the participants. `ENDED` is final; the job also ends a charge once `ends_on` has passed. Partial index `(status, room_id)` for `ACTIVE` charges serves the daily job. |
| `RECURRING_CHARGE_SHARE` | `weight` is nullable. Reference the charge with `CASCADE` and the member, both including `room_id`. | PK `(charge_id, member_id)`. `weight` is null for `EQUAL` and `DAYS`, a percentage adding up to 100 for `PERCENT`, and VND adding up to the charge amount for `FIXED`. Edit the charge and its shares in one transaction. When a member leaves (F6), delete their row; a `PERCENT` or `FIXED` charge then becomes `PAUSED` and the owner is notified to fix the shares. The same transaction pauses every charge that is not `ENDED` and uses the leaving member as payer, whatever its split mode or `all_members` setting, so no later period credits a `LEFT` membership. The owner picks an active payer before resuming it. |
| `CHARGE_PERIOD` | `reminded_at` and `expense_id` are nullable. `created_at` defaults to `now()`. The charge and expense FKs include `room_id`; the expense uses `SET NULL (expense_id)`. | Unique `(charge_id, period_start)` keeps the job idempotent, and `expense_id` is unique. `period_start` is the first day of the local month, or the Monday of the week. The job inserts the period `remind_days_before` days before `due_on`, and a daytime job sends the reminder. Pausing or ending the charge deletes a period that is not due yet. On `due_on` it locks the period and the charge, and posts the expense with `source = RECURRING`, `source_id` set to the period, `payer = charge payer` and the charge's split. If the charge is no longer `ACTIVE` or its payer is no longer an active member, the job does not post: it pauses the charge if needed and notifies the owner, and the period is posted once the owner resumes the charge with an active payer. Deleting the posted expense keeps the link, so the period is not billed again. Index `(due_on)` where `expense_id IS NULL` for posting. The collection chip ("Đã đủ", "Còn 1 người") counts the split members other than the payer with `share > 0` whose `CONFIRMED` payments linked to the posted expense, sent from them to the payer, add up to less than their share. A partial payment therefore still counts as outstanding. |
| `PAYMENT` | `expense_id`, `note`, `reject_reason`, `reject_note`, `resend_of_payment_id` and `resolved_at` are nullable. Defaults are `status = PENDING` and `created_at = now()`. Sender, receiver, the linked expense and the earlier payment are same-room FKs. `proof_file_id` references a same-room `FILE`. | `from_member_id <> to_member_id` and `amount > 0`. `resolved_at` is set exactly for terminal states. `reject_reason` is set exactly for `REJECTED`, and `OTHER` needs a nonblank `reject_note`. A resend points to a `REJECTED` payment and each one can be resent once. A payment with `expense_id` requires a live expense whose payer is the receiver and on which the sender has a split with `share > 0`. Only the receiver confirms or rejects, and only the sender cancels a pending payment. Creating or resending a payment locks both `MEMBER_BALANCE` rows in `member_id` order and requires both memberships to be `ACTIVE`. Confirmation locks the payment, then both `MEMBER_BALANCE` rows in `member_id` order, rechecks that the payment is still `PENDING` and both memberships are still `ACTIVE`, sets `CONFIRMED`, and applies `from += amount` and `to -= amount` in one transaction. Because leave approval holds the leaving member's balance lock while it checks for pending payments and ends the membership, the two cannot interleave. Rejection and cancellation leave balances unchanged. Index `(room_id, to_member_id, status, created_at DESC)` for "waiting for you", `(room_id, from_member_id, created_at DESC)` and `(room_id, created_at DESC, id DESC)` for history, and `(expense_id, status)` for collection chips. |
| `MEMBER_BALANCE` | `net` defaults to 0 and `updated_at` to `now()`. The PK is the `ROOM_MEMBER` FK (with `room_id`). | Insert the row in the same transaction that creates the membership. The `net` values of a room add up to 0. A nightly consistency check recomputes each balance from live expenses, splits and confirmed payments (§7.4) and reports any difference. Index `(room_id)` for the balance screen. The settle-up suggestion is computed from these rows on request. |
| `ROOM_FUND` | Created on first use with an upsert. `balance` and `monthly_contribution` default to 0 and `updated_at` to `now()`. | `balance >= 0` and `monthly_contribution >= 0`. Every change to `balance` happens in the transaction that confirms a fund transaction, with the fund row locked. `CONTRIBUTE` adds, while `SPEND` and `REFUND` subtract, so the check rejects spending more than the fund holds. |
| `FUND_TXN` | `period_month`, `reason`, `file_id`, `leave_request_id`, `reviewed_by_member_id` and `resolved_at` are nullable. Defaults are `status = PENDING` and `created_at = now()`. Members, the file and the leave request are same-room FKs. | `amount > 0`. `period_month` is required exactly for `CONTRIBUTE` and is the first day of a month. `SPEND` needs a nonblank `reason` and a receipt `file_id`. `REFUND` needs `leave_request_id` (unique) and is created `CONFIRMED` by the leave approval. When that approval archives the room, the refund is the whole remaining balance. A member's own `CONTRIBUTE` starts `PENDING` and is confirmed or rejected by a holder of `payment.approve`. A holder of `fund.manage` records entries as `CONFIRMED` directly. A reviewer and `resolved_at` are set exactly for terminal states. Index `(room_id, created_at DESC, id DESC)` for the history, `(room_id, period_month, member_id)` for the monthly "Đã góp / Chưa góp" list, and `(room_id)` where `status = 'PENDING'` for approvals. |
| `ROOM_DEPOSIT` | `proof_file_id`, `submitted_at`, `reject_reason`, `confirmed_by_member_id` and `paid_at` are nullable. `status` defaults to `UNPAID`. The PK is the `ROOM_MEMBER` FK (with `room_id`); the proof and the confirmer are same-room FKs. | `amount > 0`; no row means nothing is asked. `PENDING` needs a proof and `submitted_at`. `paid_at` and `confirmed_by_member_id` are set exactly for `PAID`. `reject_reason` is only set while `UNPAID`. Approving a join request adds a row when `ROOM.default_deposit > 0`. Owner changes lock the room row first, then the deposit. A `PENDING` deposit, or a `PAID` one with a proof, cannot be edited. Departure turns `UNPAID` and `PENDING` into `CANCELLED` and keeps `PAID`. The landlord holds the money, so deposits never touch expenses, balances, the fund or reports. Index `(room_id, status)`. |
| `SETTLEMENT` | `period_start`, `period_end`, `leave_request_id` and `created_by_member_id` are nullable. `created_at` defaults to `now()`. | `PERIOD` needs both period dates with `period_end >= period_start` and unique `(room_id, period_start)`. `LEAVE` needs a unique `leave_request_id`. `balances` is an array of `{ memberId, net }` that adds up to 0, and `transfers` is an array of `{ fromMemberId, toMemberId, amount }` from §7.4. Rows are immutable snapshots: the F16 monthly record (job or on demand) and the F6 leave record. Index `(room_id, created_at DESC)`. |

Balances only change in the transactions above. Each one locks `MEMBER_BALANCE` rows in `member_id` order (§7.4). The fund is a separate pool of cash. Fund transactions never change member balances, and debts are never paid from the fund.

#### Constraints and indexes

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `RECEIPT_SCAN` | `receipt_date`, `receipt_time`, `store`, `category_guess`, `duplicate_expense_id`, `expense_id` and `resolved_at` are nullable. Defaults are `status = DRAFT`, `field_confidence = '{}'` and `created_at = now()`. Reference the same-room `MESSAGE`, `FILE` and both `EXPENSE` links. The optional duplicate candidate uses `SET NULL (duplicate_expense_id)`. | Unique `message_id` and `expense_id`. Require `total > 0` and a date if a time is present. Confidence scores for store, date/time, total and category are in `[0, 1]`. Require the expense ID only and always for `CONFIRMED`. Require `resolved_at >= created_at` for both terminal states and null for `DRAFT`. Index `(room_id, total, receipt_date, created_at DESC)` for parsed candidates and `(room_id, file_id)` for joining to `FILE.sha256`. |
| `UTILITY_TARIFF` | `flat_unit_price` is nullable. `room_id` references `ROOM`. `kind` sets the unit to kWh for `ELECTRIC` or m³ for `WATER`. | Unique `(room_id, kind, effective_from)` for selecting the latest tariff effective on the first day of a billing month. A `FLAT` tariff has a nonnegative price and zero tiers; `TIERED` has a null flat price and at least one tier. Validate tier presence and continuity at commit. Once a reading references a tariff, the tariff and its tiers are frozen. A rate change adds a new version. |
| `UTILITY_TARIFF_TIER` | `upper_usage` is nullable on the final, open-ended tier. Deleting an unreferenced tariff cascades to its tiers. Each tier is a row so its order, bounds and unit price have explicit types and constraints. | PK `(tariff_id, tier_number)` serves ordered pricing. `tier_number >= 1`, `lower_usage >= 0`, `upper_usage > lower_usage` when set and `unit_price >= 0`. The ordered tiers must start at zero, be consecutively numbered, share boundaries with no gaps or overlaps, and end in exactly one open-ended tier. The first cumulative upper bound of `100` yields the label `1–100 kWh`. |
| `METER_READING` | `photo_taken_at` and `expense_id` are nullable. `recorded_at` defaults to `now()`. Reference the tariff by `(room_id, kind, tariff_id)` using its unique `(room_id, kind, id)` so the room and utility match. `recorded_by_member_id` identifies the member who supplied the proof. `photo_file_id` references `FILE`. The expense FK uses `SET NULL (expense_id)`. | `period_start` is the first day of the local billing month. Check `start_index >= 0`, `end_index >= start_index`, `amount >= 0` and `amount = 0` when usage is zero. Unique `(room_id, kind, period_start)` also serves the six latest periods in descending order. Unique `expense_id` allows one link per expense. Recompute usage and tier subtotals from the stored reading and tariff, rounding the total once to whole VND. Lock the reading when creating the expense, require positive usage and amount, and link it atomically via the shared expense flow. A reading with no expense is shown as unshared. |

For F13, create the `DRAFT` scan and its same-room `RECEIPT` message together. The message supplies the sender and the scan supplies the image. The room's default split initializes the draft and the confirmation request supplies the final split. With no text or usable total, keep the uploaded photo for manual entry. Find duplicate candidates in the same room by `FILE.sha256` or by total and receipt date with a matching normalized store within the seven-day window in §7.5. Confirmed scans use their confirmed amount and date for matching. A warning may point to an existing expense and never prohibits confirmation.

Confirm under a lock on the draft. Persist corrected fields, create the expense and splits, update balances and change the message from `RECEIPT` to `EXPENSE_CARD` in one transaction. Both the confirmed scan and the card link to the same expense. Link the original file and set `EXPENSE.source = RECEIPT` and `source_id = RECEIPT_SCAN.id`. A retry returns the linked expense. Cancellation sets the scan to `CANCELLED` under the same lock and leaves its `RECEIPT` message and image in chat.

### 6.3 Collaboration, chores and inventory

```mermaid
erDiagram
    ROOM ||--o{ MESSAGE : contains
    MESSAGE ||--o{ MESSAGE_REACTION : has
    ROOM_MEMBER ||--o| CHAT_READ_STATE : tracks
    ROOM ||--o{ ANNOUNCEMENT : posts
    ROOM_MEMBER ||--o{ ANNOUNCEMENT : authors
    ANNOUNCEMENT ||--o{ ANNOUNCEMENT_READ : has
    ROOM_MEMBER ||--o{ ANNOUNCEMENT_READ : reads
    ROOM ||--o{ POLL : runs
    POLL ||--|{ POLL_OPTION : offers
    POLL_OPTION ||--o{ VOTE : receives
    ROOM ||--o{ EVENT : schedules
    ROOM ||--o{ ISSUE : tracks
    ROOM ||--o{ CHORE_ROTATION : defines
    CHORE_ROTATION ||--o{ CHORE_ROTATION_MEMBER : orders
    ROOM_MEMBER ||--o{ CHORE_ROTATION_MEMBER : takes_turns
    CHORE_ROTATION |o--o{ CHORE : generates
    ROOM ||--o{ CHORE : has
    ROOM_MEMBER ||--o{ CHORE : assigns
    ROOM_MEMBER |o--o{ CHORE : handles
    CHORE ||--o{ CHORE_SUBMISSION : "proved by"
    ROOM_MEMBER ||--o{ CHORE_SUBMISSION : submits
    ROOM_MEMBER |o--o{ CHORE_SUBMISSION : reviews
    CHORE ||--o{ CHORE_SWAP_REQUEST : "offered in"
    CHORE ||--o{ CHORE_SWAP_REQUEST : "requested in"
    ROOM_MEMBER ||--o{ CHORE_SWAP_REQUEST : sends
    ROOM_MEMBER ||--o{ CHORE_SWAP_REQUEST : receives
    ROOM ||--o{ SHOPPING_ITEM : lists
    EXPENSE |o--o| SHOPPING_ITEM : records
    ROOM ||--o{ INVENTORY_ITEM : stocks
    INVENTORY_ITEM ||--o{ STOCK_MOVEMENT : logs
    INVENTORY_ITEM |o--o{ SHOPPING_ITEM : "low stock adds"
    ROOM ||--o{ ASSET : owns
    USER ||--o{ CONTENT_REPORT : files
    USER |o--o{ CONTENT_REPORT : resolves
    ROOM |o--o{ CONTENT_REPORT : "reported in"
    USER |o--o{ AUDIT_LOG : acts
    ROOM |o--o{ AUDIT_LOG : scopes
    ROOM |o..o{ FILE : scopes
    USER ||..o{ FILE : uploads
    ROOM_MEMBER |o..o{ MESSAGE : sends
    MESSAGE |o..o{ MESSAGE : "is replied to"
    MESSAGE ||--o{ MESSAGE_ATTACHMENT : includes
    FILE ||..o{ MESSAGE_ATTACHMENT : provides
    EXPENSE |o..o{ MESSAGE : "is shown in"
    POLL |o..o{ MESSAGE : "is shown in"
    MESSAGE ||..o{ CHAT_READ_STATE : "is last read"
    ROOM_MEMBER ||--o{ MESSAGE_REACTION : reacts
    ROOM_MEMBER ||--o{ VOTE : casts
    EVENT ||--o{ EVENT_PARTICIPANT : includes
    ROOM_MEMBER ||--o{ EVENT_PARTICIPANT : attends
    ISSUE ||--o{ ISSUE_PHOTO : includes
    FILE ||..o{ ISSUE_PHOTO : provides
    ISSUE ||..o{ ISSUE_UPDATE : logs
    ISSUE_UPDATE ||--o{ ISSUE_UPDATE_PHOTO : includes
    FILE ||..o{ ISSUE_UPDATE_PHOTO : provides
    FILE |o..o{ ASSET : depicts
    ASSET ||..o{ ASSET_LOAN : "is loaned in"
    ROOM_MEMBER ||..o{ ASSET_LOAN : borrows
    SHOPPING_ITEM |o..o| STOCK_MOVEMENT : replenishes

    MESSAGE {
        uuid id PK
        uuid room_id FK
        uuid sender_member_id FK
        enum type "TEXT | IMAGE | RECEIPT | EXPENSE_CARD | POLL_CARD | SYSTEM"
        text content
        uuid reply_to_message_id FK
        uuid expense_id FK
        uuid poll_id FK
        uuid pinned_by_member_id FK
        timestamptz pinned_at
        timestamptz created_at
        timestamptz deleted_at
    }
    MESSAGE_ATTACHMENT {
        uuid message_id PK, FK
        int position PK
        uuid room_id FK
        uuid file_id FK
    }
    CHAT_READ_STATE {
        uuid member_id PK, FK
        uuid room_id FK
        uuid last_read_message_id FK
        timestamptz updated_at
    }
    MESSAGE_REACTION {
        uuid message_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        text emoji
        timestamptz created_at
    }
    FILE {
        uuid id PK
        uuid room_id FK "null for personal or unattached upload"
        uuid uploader_user_id FK
        text storage_key UK
        text mime_type
        bigint size_bytes
        text sha256
        timestamptz created_at
    }
    ANNOUNCEMENT {
        uuid id PK
        uuid room_id FK
        uuid author_member_id FK
        text title
        text body
        uuid image_file_id FK
        timestamptz created_at
        timestamptz updated_at
        timestamptz pinned_at
        timestamptz deleted_at
    }
    ANNOUNCEMENT_READ {
        uuid announcement_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        timestamptz read_at
    }
    POLL {
        uuid id PK
        uuid room_id FK
        uuid creator_member_id FK
        text question
        bool multiple
        timestamptz deadline
        enum status "OPEN | CLOSED"
        timestamptz created_at
        timestamptz closed_at
    }
    POLL_OPTION {
        uuid id PK
        uuid room_id FK
        uuid poll_id FK
        text label
        int position
    }
    VOTE {
        uuid option_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        uuid poll_id FK
        bool multiple "matches poll"
        timestamptz created_at
    }
    EVENT {
        uuid id PK
        uuid room_id FK
        uuid creator_member_id FK
        text title
        text description
        text location
        timestamptz starts_at
        timestamptz ends_at
        int remind_before_min
        timestamptz created_at
        timestamptz updated_at
    }
    EVENT_PARTICIPANT {
        uuid event_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        timestamptz reminded_at
    }
    ISSUE {
        uuid id PK
        uuid room_id FK
        uuid reporter_member_id FK
        uuid assignee_member_id FK
        text title
        text description
        text location
        enum priority "NORMAL | URGENT"
        enum status "NEW | IN_PROGRESS | DONE"
        timestamptz scheduled_repair_at
        bigint estimated_cost
        uuid repair_expense_id FK
        timestamptz created_at
        timestamptz updated_at
    }
    ISSUE_PHOTO {
        uuid issue_id PK, FK
        int position PK
        uuid room_id FK
        uuid file_id FK
    }
    ISSUE_UPDATE {
        uuid id PK
        uuid room_id FK
        uuid issue_id FK
        uuid author_member_id FK
        text body
        enum status_after "NEW | IN_PROGRESS | DONE"
        timestamptz created_at
    }
    ISSUE_UPDATE_PHOTO {
        uuid update_id PK, FK
        int position PK
        uuid room_id FK
        uuid file_id FK
    }
    CHORE_ROTATION {
        uuid id PK
        uuid room_id FK
        uuid created_by_member_id FK
        text title
        text description
        enum priority "LOW | NORMAL | HIGH"
        enum cadence "DAILY | WEEKLY | MONTHLY"
        int interval
        date start_date
        time due_time "local time"
        bool enabled
        date queue_since
        timestamptz deleted_at
    }
    CHORE_ROTATION_MEMBER {
        uuid rotation_id PK, FK
        uuid member_id PK, FK
        uuid room_id FK
        int position
    }
    CHORE {
        uuid id PK
        uuid room_id FK
        uuid rotation_id FK
        date period_start
        uuid assigned_by_member_id FK
        uuid assignee_member_id FK
        text title
        text description
        enum priority "LOW | NORMAL | HIGH"
        timestamptz due_at
        enum status "TODO | SUBMITTED | DONE"
        timestamptz created_at
        timestamptz deleted_at
    }
    CHORE_SUBMISSION {
        uuid id PK
        uuid room_id FK
        uuid chore_id FK
        uuid submitted_by_member_id FK
        uuid photo_file_id FK
        uuid reviewer_member_id FK
        enum status "PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED"
        text note
        text review_note
        timestamptz submitted_at
        timestamptz expires_at
        timestamptz resolved_at
    }
    CHORE_SWAP_REQUEST {
        uuid id PK
        uuid room_id FK
        uuid requester_member_id FK
        uuid recipient_member_id FK
        uuid offered_chore_id FK
        uuid requested_chore_id FK
        text message
        enum status "PENDING | APPROVED | REJECTED | CANCELLED | EXPIRED"
        timestamptz requested_at
        timestamptz expires_at
        timestamptz resolved_at
    }
    SHOPPING_ITEM {
        uuid id PK
        uuid room_id FK
        text name
        enum origin "MANUAL | LOW_STOCK"
        uuid added_by_member_id FK
        timestamptz created_at
        uuid claimed_by_member_id FK
        uuid bought_by_member_id FK
        timestamptz bought_at
        enum status "NEEDED | CLAIMED | BOUGHT"
        bigint price
        uuid expense_id FK
        uuid inventory_item_id FK
    }
    INVENTORY_ITEM {
        uuid id PK
        uuid room_id FK
        text name
        text unit
        numeric quantity "precision 15, scale 3"
        numeric min_quantity "precision 15, scale 3"
        numeric capacity "reference stock level, precision 15, scale 3"
        timestamptz created_at
        timestamptz archived_at
    }
    STOCK_MOVEMENT {
        uuid id PK
        uuid room_id FK
        uuid item_id FK
        uuid member_id FK
        uuid shopping_item_id FK, UK
        numeric delta "precision 15, scale 3, negative means usage"
        text note
        timestamptz created_at
    }
    ASSET {
        uuid id PK
        uuid room_id FK
        text name
        uuid owner_member_id FK "null means shared"
        uuid photo_file_id FK
        text location
        enum condition "GOOD | WORN | NEEDS_REPAIR | BROKEN"
        timestamptz created_at
        timestamptz archived_at
    }
    ASSET_LOAN {
        uuid id PK
        uuid room_id FK
        uuid asset_id FK
        uuid borrower_member_id FK
        uuid decided_by_member_id FK
        enum status "PENDING | BORROWED | DECLINED | RETURN_PENDING | RETURNED"
        timestamptz requested_at
        date due_on
        timestamptz decided_at
        timestamptz return_requested_at
        uuid return_confirmed_by_member_id FK
        timestamptz returned_at
    }
    CONTENT_REPORT {
        uuid id PK
        uuid reporter_user_id FK
        uuid room_id FK "null for a user report from outside a room"
        enum target_type "MESSAGE | ANNOUNCEMENT | USER | ROOM"
        uuid target_id
        enum reason "SPAM | HARASSMENT | INAPPROPRIATE | SCAM | OTHER"
        text detail
        enum status "OPEN | RESOLVED | DISMISSED"
        enum action "NONE | CONTENT_HIDDEN | USER_LOCKED"
        uuid resolved_by_user_id FK
        text resolution_note
        timestamptz created_at
        timestamptz resolved_at
    }
    AUDIT_LOG {
        uuid id PK
        uuid room_id FK "null for system-wide actions"
        uuid actor_user_id FK "null for scheduled jobs"
        text action "e.g. absence.approved"
        text entity_type
        uuid entity_id
        jsonb data
        timestamptz created_at
    }
```

#### Constraints and indexes

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `MESSAGE` | `sender_member_id`, `content`, `reply_to_message_id`, `expense_id`, `poll_id`, `pinned_by_member_id`, `pinned_at` and `deleted_at` are nullable. `created_at` defaults to `now()`. Sender, reply, pin actor and card FKs include `room_id`. | A sender is required except for `SYSTEM`. Only `EXPENSE_CARD` requires `expense_id` and only `POLL_CARD` requires `poll_id`. Neither ID is allowed on other types. `TEXT` and `SYSTEM` require a nonblank body. A reply cannot point to itself. Store pin time and actor together. Index `(room_id, created_at DESC, id DESC)` for stable cursor pagination and `(room_id, pinned_at DESC)` for live pinned messages. Keep the row when hiding a message so replies and read cursors stay valid. |
| `MESSAGE_ATTACHMENT` | The message and file are same-room FKs. Deleting the parent message uses `CASCADE`. | PK `(message_id, position)`, unique `(message_id, file_id)` and `position > 0`. Create image messages and at least one attachment together. Index `(room_id, file_id)` for reverse lookups and file cleanup. |
| `CHAT_READ_STATE` | `updated_at` defaults to `now()`. Both FKs are same-room. Deleting the membership uses `CASCADE`. | PK `member_id`. There is no row before the first read. Advance the cursor only to a later `(created_at, id)` using an atomic upsert. Index `(room_id, last_read_message_id)` for joining room read cursors to messages. |
| `MESSAGE_REACTION` | `created_at` defaults to `now()`. Both FKs are same-room. Deleting the message uses `CASCADE`. | PK `(message_id, member_id)` and nonblank `emoji`. Upsert replaces a member's reaction. Index `(room_id, member_id)` for member history. |
| `FILE` | `room_id` is nullable. `created_at` defaults to `now()`. `uploader_user_id` references `USER`. | Unique storage key, nonblank MIME type, `size_bytes > 0`, and lowercase 64-character hexadecimal `sha256`. Index `(room_id, sha256)` for duplicate lookup and `(uploader_user_id, created_at DESC)` for uploads. A hash match is allowed. See file access below. |
| `POLL` | The creator is a same-room member. `closed_at` is nullable. Defaults are `multiple = false`, `status = OPEN` and `created_at = now()`. | Require a nonblank question, at least two options when published, and `deadline > created_at`. `closed_at` is required only when closed. Keep a unique key on `(room_id, id, multiple)` for the vote FK. Index `(room_id, created_at DESC, id DESC)` for the feed and `(deadline)` for the open-poll closing job. |
| `POLL_OPTION` | The poll FK includes `room_id` and uses `CASCADE`. | Unique `(poll_id, position)`, use positive positions and nonblank labels. Keep a unique key on `(room_id, poll_id, id)` for the vote FK. |
| `VOTE` | `created_at` defaults to `now()`. Reference the same-room member and `POLL_OPTION(room_id, poll_id, id)` with `CASCADE` from the option. Match the mode via `POLL(room_id, id, multiple)` with `CASCADE`. | PK `(option_id, member_id)` and partial unique `(poll_id, member_id)` where `multiple = false`. Index `(poll_id, member_id)` for a member's ballot. Lock the poll to submit, replace or withdraw a ballot or to close it. Require active membership to vote and reject changes after the deadline or closing. Freeze option identities and the mode once voting starts. Count each option's votes and count distinct voting members for participation. |
| `EVENT` | `description`, `location`, `ends_at` and `remind_before_min` are nullable. `created_at` and `updated_at` default to `now()`. The creator is a same-room member. | Require a nonblank title, `ends_at > starts_at` if set, and positive lead time if a reminder is configured. Index `(room_id, starts_at, id)` for calendar queries and `(starts_at)` for events with reminders. Store instants and calculate calendar boundaries in `Asia/Ho_Chi_Minh`. |
| `EVENT_PARTICIPANT` | `reminded_at` is nullable. Reference the same-room event with `CASCADE` and the member. | PK `(event_id, member_id)` and index `(room_id, member_id, event_id)` for participant calendars. Join inserts the active member's row and leaving removes it. Derive the count and joined state from membership in this table. Claim and enqueue a reminder together, with notification deduplication per event, participant and start time. Reset reminder markers when rescheduling the event. |
| `ISSUE` | `assignee_member_id`, `scheduled_repair_at`, `estimated_cost` and `repair_expense_id` are nullable. Defaults are `priority = NORMAL`, `status = NEW` and `created_at = updated_at = now()`. Reporter, assignee and repair expense are same-room FKs. The expense link uses `SET NULL (repair_expense_id)`. | Require nonblank title, description and location, and nonnegative expected cost. Unique `repair_expense_id` when set. Read actual cost from the linked expense. Index `(room_id, status, created_at DESC, id DESC)` for the list, and `(room_id, assignee_member_id, status)` for assigned work. |
| `ISSUE_PHOTO` | Reference the same-room issue with `CASCADE` and the same-room file. | PK `(issue_id, position)`, unique `(issue_id, file_id)` and positive positions. Count linked photos for the list. Index `(room_id, file_id)` for reverse lookups. |
| `ISSUE_UPDATE` | `body` and `status_after` are nullable. `created_at` defaults to `now()`. Issue and author are same-room FKs. | Create an update with a nonblank note, a status or at least one photo. Index `(issue_id, created_at DESC, id DESC)` for the timeline. Write the initial `NEW` update with the issue and append later status changes in the same transaction as updating `ISSUE.status`. |
| `ISSUE_UPDATE_PHOTO` | Reference the same-room update with `CASCADE` and the same-room file. | PK `(update_id, position)`, unique `(update_id, file_id)` and positive positions. Create the update and its attachments together. Index `(room_id, file_id)` for reverse lookups. |
| `INVENTORY_ITEM` | `capacity` and `archived_at` are nullable. `quantity` and `min_quantity` default to zero and `created_at` to `now()`. | Require a nonblank name and unit, nonnegative quantities and a positive capacity when set. Index active items by `(room_id, name, id)` where `archived_at IS NULL`. Use `quantity / capacity` for the fill indicator when capacity is set, and `quantity < min_quantity` for low stock. Track percentage-only items in percentage units with capacity 100. |
| `STOCK_MOVEMENT` | `shopping_item_id` and `note` are nullable. `created_at` defaults to `now()`. Item and acting member are same-room FKs. A purchase references the unique `SHOPPING_ITEM(room_id, inventory_item_id, id)` using `(room_id, item_id, shopping_item_id)`. | Require nonzero `delta`. A linked purchase requires positive `delta` and is unique per `shopping_item_id`. Index `(item_id, created_at DESC, id DESC)` for history. Lock the inventory item, reject an overdraw, update stock and append its movement in one transaction. |
| `ASSET` | `owner_member_id`, `photo_file_id`, `location` and `archived_at` are nullable. Defaults are `condition = GOOD` and `created_at = now()`. Owner and photo are same-room FKs. The photo uses `SET NULL (photo_file_id)`. | Require a nonblank name. Index active assets by `(room_id, owner_member_id, condition, id)` and `(room_id, condition, id)` for filters. The repair filter includes `NEEDS_REPAIR` and `BROKEN`. The asset retains its owner when lent. |
| `ASSET_LOAN` | `decided_by_member_id`, `decided_at`, `return_requested_at`, `return_confirmed_by_member_id` and `returned_at` are nullable. `status` defaults to `PENDING` and `requested_at` to `now()`. Asset, borrower and both decision actors are same-room FKs. | Require decision time and actor in every state except `PENDING`. Require a return request timestamp exactly for `RETURN_PENDING` and `RETURNED`, and confirmation actor and time exactly for `RETURNED`. The approval time is the time of the loan. Partial unique `(asset_id, borrower_member_id)` for `PENDING` and `(asset_id)` for `BORROWED` or `RETURN_PENDING`. Index `(room_id, status, requested_at DESC)` for requests and `(room_id, borrower_member_id, status, due_on)` for held assets and return dates. |
| `ANNOUNCEMENT` | `title`, `image_file_id`, `pinned_at` and `deleted_at` are nullable. `created_at` and `updated_at` default to `now()`. `author_member_id` references a room member and `image_file_id` references `FILE`. | Body must be nonblank. A present title must be nonblank; a post with no title uses a body excerpt. `pinned_at` determines the pin state. Index `(room_id, pinned_at DESC NULLS LAST, created_at DESC)` for posts with `deleted_at IS NULL`. Removing a post hides it and retains its reads and moderation history. |
| `ANNOUNCEMENT_READ` | `read_at` defaults to `now()`. Both FKs include `room_id` and reference the post and its reader. Physical deletion of an announcement cascades to its read rows. | PK `(announcement_id, member_id)` serves the readers list and makes repeated marking a read idempotent. Both surfaces count active room members excluding the author's user ID, and only count those memberships' reads in the numerator. |
| `CHORE_ROTATION` | `description` and `deleted_at` are nullable. Defaults are `cadence = WEEKLY`, `interval = 1`, `priority = NORMAL` and `enabled = true`. `created_by_member_id` references a room member. | A title is nonblank and `interval` ranges from 1 to 30. Turns fall every `interval` days, weeks or months from `start_date`; `due_time` is a wall-clock time in `Asia/Ho_Chi_Minh`. Turns before `queue_since` do not count toward the current member order. Partial index `(room_id, id)` for enabled, live rotations supports the scheduled job. Disabling or deleting a rule removes its upcoming chores and keeps past ones. |
| `CHORE_ROTATION_MEMBER` | References a rotation and room member in the same room. Deleting its rotation cascades to the queue entries. | PK `(rotation_id, member_id)` avoids duplicate members. `position > 0` and deferrable unique `(rotation_id, position)` allow atomic queue reordering. Only active members are eligible; remove the queue row on leave or removal. |
| `CHORE` | `rotation_id`, `period_start`, `description`, `assignee_member_id` and `deleted_at` are nullable. Defaults are `priority = NORMAL`, `status = TODO` and `created_at = now()`. `assigned_by_member_id` is the member who created the assignment, or the rotation creator for a generated chore. | A title is nonblank. A generated chore has both `rotation_id` and `period_start`, the local date of its turn; a manual chore has neither. Unique `(rotation_id, period_start)` makes generation idempotent. Lock the rotation while creating its turns. Index live chores by `(room_id, assignee_member_id, status, due_at)` for My Chores and `(due_at)` for `TODO` deadline jobs. Overdue is derived from due time; a rejected attempt sends the chore back to `TODO`. |
| `CHORE_SUBMISSION` | `note`, `review_note`, `reviewer_member_id`, `expires_at` and `resolved_at` are nullable. Defaults are `status = PENDING` and `submitted_at = now()`. The image is a required `FILE` FK. The chore, submitter and reviewer FKs include `room_id`. | Partial unique `(chore_id)` for `PENDING` and another for `APPROVED`. Index `(chore_id, submitted_at DESC)` for history and `(room_id, submitted_by_member_id, submitted_at DESC)` for approved attempts in the 30-day report. Only the current assignee submits. Approval or redo requires a reviewer and redo requires a nonblank `review_note`. Resolution time is set for every terminal status; an optional expiry follows submission and expiry is valid only after that deadline. Lock the chore when submitting or reviewing, record the actor and time, and move the chore and attempt together. An approved attempt is on time if `submitted_at <= due_at`. |
| `CHORE_SWAP_REQUEST` | `message` and `resolved_at` are nullable. Defaults are `status = PENDING` and `requested_at = now()`. All four member/chore FKs include `room_id`. Set `expires_at` to the earlier of the two chore deadlines. | The members must differ, as must the two chores. Require `expires_at > requested_at` and a resolution timestamp exactly for terminal states. Prevent duplicate pending requests for the same pair in either direction with a partial unique expression index on `LEAST(offered_chore_id, requested_chore_id)` and `GREATEST(offered_chore_id, requested_chore_id)`. Index pending requests by `(room_id, recipient_member_id, requested_at DESC)` for the inbox, each chore ID for overlap checks and `(expires_at)` for the expiry job. Only the recipient can approve or reject. Lock both chores in ID order on submission or acceptance, and recheck both active assignees, availability for the exchanged dates, deadlines and `TODO` state. On acceptance, transfer both assignments, resolve the accepted swap and cancel other pending requests involving the same chores atomically. Record the actor and time. |
| `SHOPPING_ITEM` | `added_by_member_id`, `claimed_by_member_id`, `bought_by_member_id`, `bought_at`, `price`, `inventory_item_id` and `expense_id` are nullable. Defaults are `origin = MANUAL`, `status = NEEDED` and `created_at = now()`. The optional expense FK uses `SET NULL (expense_id)`. | Name is nonblank. `MANUAL` items have a creator and `LOW_STOCK` items have an inventory link and no creator. `NEEDED` has no claimant and `CLAIMED` requires one. Only `BOUGHT` has a buyer, purchase time and nonnegative `price`, and only `BOUGHT` may link an expense. `UNIQUE (room_id, inventory_item_id, id)` is the target of `STOCK_MOVEMENT(room_id, item_id, shopping_item_id)`. Unique `expense_id` prevents reuse. Partial unique `(room_id, inventory_item_id)` for linked `NEEDED` or `CLAIMED` items deduplicates low-stock work. Index `(room_id, status, created_at DESC)` serves the shopping list. When marking a linked item bought, lock its `INVENTORY_ITEM` row first, then the `SHOPPING_ITEM` row. Recheck the link and status under those locks, then mark it bought and add the stock movement once in the same transaction. For an unlinked item, lock only `SHOPPING_ITEM`. Expense creation locks the shopping row and reuses an existing link on retry. |

Chat cards use explicit references to their expense or poll. Create a card and its target together when created from chat. For a receipt card, resolve the scan by its unique `message_id`. Keep expenses with confirmed receipts and card references for history when hiding a ledger entry. The author and all room members whose cursor reaches a message can be shown as readers without storing a receipt per message.

Keep unattached and personal uploads private to the uploader. A room attachment must reference a file with the same `room_id`. For a room photo uploaded before room creation, verify it belongs to the creator and assign its scope in the room-creation transaction before setting the photo FK. Authorize room members before issuing signed URLs and never use the hash as an authorization key. Retain referenced files and clean up unused objects.

For low stock, reuse the linked `NEEDED` or `CLAIMED` shopping item if one exists. Enforce one such row per `(room_id, inventory_item_id)` via a partial unique index. When actions lock both tables, lock the inventory row before the linked shopping row. The purchase and stock movement commit together. The unique purchase link makes replenishment safe to retry.

The asset owner, or an authorized room manager for shared property, approves or declines a request. The borrower reports a return and the owner or authorized manager confirms it. Lock the asset during approval and return transitions. For approval, require an active borrower, a due date on or after the local approval date, and an unarchived asset with no active loan. Enforce chronological timestamps. Keep the item unavailable while the return awaits confirmation. Determine overdue from `due_on` while the loan is `BORROWED`. F6 can list both active states by borrower and resolve custody before completing departure.

The roster lists the saved chores of the coming turns. A swap can refer only to two persisted assignments. The roster can display an accepted swap from its request record. The 30-day on-time rate is the share of approved attempts submitted by the due time among approved attempts submitted in the reporting window.

#### Constraints and indexes: moderation and audit

| Table | Nulls, defaults and foreign keys | Constraints, indexes and transactions |
| --- | --- | --- |
| `CONTENT_REPORT` | `room_id`, `detail`, `action`, `resolved_by_user_id`, `resolution_note` and `resolved_at` are nullable. Defaults are `status = OPEN` and `created_at = now()`. Reporter and resolver reference `USER`, and `room_id` references `ROOM`. `target_id` has no FK because its table depends on `target_type`. | `room_id` is required for `MESSAGE`, `ANNOUNCEMENT` and `ROOM` (the reported room itself), and the service checks that the target exists in that room and that the reporter is an active member there. `reason = OTHER` needs a nonblank `detail`. Resolver, `resolved_at` and `action` are set exactly for `RESOLVED` and `DISMISSED` (`DISMISSED` uses `NONE`), and the resolver is an `ADMIN`. Partial unique `(reporter_user_id, target_type, target_id)` for `OPEN` reports avoids duplicates. Index `(status, created_at DESC, id DESC)` for the admin queue and `(target_type, target_id)` for report counts. Resolve the report and apply its action in one transaction. `CONTENT_HIDDEN` sets `deleted_at` on the message or announcement. `USER_LOCKED` sets `USER.status = LOCKED`, revokes refresh tokens and transfers ownership with `ACCOUNT_LOCKED` (§7.7). |
| `AUDIT_LOG` | `room_id`, `actor_user_id` and `data` are nullable. `created_at` defaults to `now()`. | Append-only: the app never updates or deletes rows. `action` is a nonblank `<entity>.<verb>` key. Write the row in the same transaction as the change it records (request transitions in §7.1, permission changes, ownership, admin lock and unlock, report resolution). Index `(room_id, created_at DESC)` for room history, `(entity_type, entity_id, created_at DESC)` for one record's timeline and `(actor_user_id, created_at DESC)` for admin review. The F25 dashboard counts users, rooms and confirmed transactions with aggregate queries; it stores no counters. |

Also not shown is `NOTIFICATION` (user, type, payload, read_at).

---

## 7. Core business logic

### 7.1 Request lifecycle (shared by all submit → approve flows)

Join requests (F3), absences (F5), leave requests (F6), payments (F17), chore submissions (F22) and chore swaps follow the same state machine. Every transition is logged with actor and time and triggers a notification.

```mermaid
stateDiagram-v2
    [*] --> PENDING: submit
    PENDING --> APPROVED: approver accepts
    PENDING --> REJECTED: approver rejects
    PENDING --> CANCELLED: requester withdraws
    PENDING --> EXPIRED: deadline passes
    APPROVED --> [*]
    REJECTED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
```

| Request | Approver | Side effect on approval |
| --- | --- | --- |
| Join room | Owner, or a member with `member.approve` | Create an active membership |
| Absence | Owner | The period counts as absent for day-based splits and rotation |
| Payment | **Receiver only** | Update both balances |
| Chore completion | Reviewer (owner or assigner). "Redo" sends the chore back to `TODO` | Chore marked `DONE`, on-time stats updated |
| Chore swap | Recipient of the swap request | The two eligible assignments are exchanged atomically |
| Leave room | Owner, or the effective successor (7.7) if the owner is leaving | Settlement and ownership transfer (7.7) |

### 7.2 Expense splitting

Every split is calculated in integer VND. Rounding leftovers (a few đồng) are distributed with the **largest-remainder method**, so the shares always add up exactly to the amount.

| Mode | Input | Share of member *i* |
| --- | --- | --- |
| Equal | selected members *n* | `amount / n` |
| Percentage | `pᵢ`, Σpᵢ = 100 | `amount × pᵢ / 100` |
| Fixed amount | `fᵢ`, Σfᵢ = amount | `fᵢ` |
| Days of stay | days present `dᵢ` from F5 | `amount × dᵢ / Σd` |

`dᵢ` is the number of days in the expense period (`stay_from` to `stay_to`, inclusive) from the member's move-in date (`ROOM_MEMBER.move_in_on`, or the local join date if it is not set) to their leave date, minus **approved** absence days. The count is saved in `EXPENSE_SPLIT.weight`, so an absence approved later does not change an expense that was already split.

**Example: split by days of stay.** Electricity is 900,000 đ for a 30-day month.

| Member | Absent | Days present | Share |
| --- | --- | --- | --- |
| An | – | 30 | 900,000 × 30/80 = **337,500** |
| Bình | 10 days (went home) | 20 | 900,000 × 20/80 = **225,000** |
| Chi | – | 30 | **337,500** |
| **Total** | | **80** | **900,000** ✓ |

The server rejects any expense whose splits do not add up to the amount (`422`).

### 7.3 Utilities with tiered pricing (F15)

```
usage = end_index − start_index
flat_cost = usage × flat_unit_price
tiered_cost = Σ max(0, min(usage, upper_usage or ∞) − lower_usage) × unit_price
```

Each room sets its electricity and water tariffs. Round the final cost to the nearest VND, with halves rounded up. For example, the prototype bills 418 kWh as `100 × 2,000 + 100 × 2,500 + 100 × 3,000 + 118 × 3,500 = 1,163,000 VND`. A zero-usage reading can be saved without an expense. A positive bill can become an expense with any split mode, usually by days of stay. The meter photo is attached as proof.

### 7.4 Debt reconciliation: minimum transfers (F16)

1. **Net balance** per member = Σ amounts paid − Σ own shares + Σ payments sent − Σ payments received, over live expenses and confirmed payments.
   A positive balance means the member is owed money, a negative one means they owe. The balances always sum to 0.
2. **Simplify** with a greedy algorithm: repeatedly match the largest debtor with the largest creditor and transfer `min(|debt|, credit)`. This needs **at most n − 1 transfers** for n members.

```mermaid
flowchart LR
    subgraph Raw["Raw debts: 5 transfers"]
        direction LR
        rB["Bình"] -->|"200k"| rA["An"]
        rC["Chi"] -->|"150k"| rA
        rC -->|"100k"| rB
        rD["Dũng"] -->|"50k"| rB
        rD -->|"100k"| rC
    end
    subgraph Simple["After simplification: 3 transfers"]
        direction LR
        sB["Bình"] -->|"50k"| sA["An"]
        sC["Chi"] -->|"150k"| sA
        sD["Dũng"] -->|"150k"| sA
    end
    Raw ==>|"net: An +350, Bình −50,<br/>Chi −150, Dũng −150"| Simple
```

Finding the true global minimum is NP-hard in general. The greedy approach is the standard practical choice and is optimal for typical room sizes in most cases.

**Concurrency.** `MEMBER_BALANCE` is updated in the **same transaction** as the expense or payment. Balance rows are locked with `SELECT … FOR UPDATE` in a fixed order (by `member_id`) to avoid deadlocks when two people record expenses at the same time. A drill-down endpoint recomputes the balance from the ledger (expenses + payments), and a periodic consistency check compares the two.

### 7.5 Receipt recognition pipeline (F13)

```mermaid
flowchart TB
    A["Photo from chat<br/>uploaded"] --> B["ReceiptReader → Gemini API<br/>photo + prompt + JSON schema"]
    B --> C{"Valid JSON<br/>with a total?"}
    C -->|"no, or Gemini error,<br/>timeout, quota"| M["Manual expense form<br/>photo attached"]
    C -->|"yes"| D["Server validation"]
    D --> D1["Total: integer VND > 0"]
    D --> D2["Date: ISO date, not in the future"]
    D --> D3["Store: trimmed text or null"]
    D --> D4["Category: one of the expense categories, else OTHER"]
    D1 --> F{"Duplicate?"}
    D2 --> F
    D3 --> F
    D4 --> F
    F -->|"same image hash, or same<br/>total + date + store in 7 days"| W["Warn: possible duplicate<br/>link to the existing expense"]
    F -->|"no"| G["Draft expense<br/>payer = sender<br/>room's default split"]
    W --> G
    G --> H{"Sender confirms?"}
    H -->|"edit + confirm"| I["CONFIRMED: expense + splits<br/>balances updated, room notified"]
    H -->|"cancel"| J["CANCELLED"]
```

- **Reader.** `ReceiptReader` is an interface. The production implementation calls the Gemini API through `@google/genai` with `GEMINI_API_KEY` and the model in `GEMINI_MODEL` (a Flash-tier model from Google AI Studio). It sends the photo with a prompt and a `responseSchema`: `{ total, date, time, store, category, confidence: { total, date, store, category } }`. Unit and E2E tests use a fake reader and never call the real API.
- **Trust nothing as is.** The model's JSON is checked like user input. A missing or non-positive total means the photo is unreadable, a category outside the enum becomes `OTHER`, and every confidence is clamped to `[0, 1]`. Fields with a confidence below 0.6 are highlighted for the sender to check.
- **Failures.** A Gemini error, a timeout (15 s) or an exhausted quota counts as an unreadable photo: the API returns 422 and the app opens the manual form with the photo attached. No draft is created.
- **Rate limiting.** `POST /rooms/:roomId/receipts` uses an in-memory `@nestjs/throttler` guard scoped to that endpoint only: by default 5 scans/minute per user (`RECEIPT_SCAN_LIMIT_PER_MINUTE`) and 30 scans/hour per room (`RECEIPT_SCAN_LIMIT_PER_HOUR`), because Gemini quota is shared across the project. Exceeding either limit returns `429 Too Many Requests` with a `Retry-After` header and skips Gemini; other endpoints are not throttled.
- **Raw output.** The model's JSON response is stored in `raw_text`, so prompt or model changes can be compared on real receipts.
- **Privacy.** The free tier of the Gemini API may use submitted content to improve Google's products. Receipt photos sent in the demo are treated as non-sensitive.

```mermaid
stateDiagram-v2
    [*] --> DRAFT: OCR parsed
    DRAFT --> CONFIRMED: sender confirms, expense created
    DRAFT --> CANCELLED: sender cancels
    CONFIRMED --> [*]
    CANCELLED --> [*]
```

### 7.6 Authorization model

Every room-scoped request (`/rooms/:roomId/...`) passes through three guards:

```mermaid
flowchart LR
    R["Request"] --> G1{"JwtAuthGuard<br/>valid access token?<br/>account active?"}
    G1 -->|"no"| E401["401"]
    G1 -->|"yes"| G2{"RoomMemberGuard<br/>active member of :roomId?"}
    G2 -->|"no"| E403a["403"]
    G2 -->|"yes"| G3{"PermissionGuard<br/>@RequirePermission(...)"}
    G3 -->|"no"| E403b["403"]
    G3 -->|"yes"| H["Controller handler"]
```

Admin routes use `@Roles('ADMIN')` instead of the room guards. **Resource-level rules** are checked in services. For example, only the receiver can confirm a payment, and only the sender can confirm their own receipt draft.

**Permission matrix (defaults, editable per member by the owner)**

| Permission | Owner | Member (default) | Can be delegated |
| --- | :---: | :---: | :---: |
| `expense.create`: add, edit or delete own expenses | ✅ | ✅ | ✅ |
| `payment.approve`: confirm room-fund contributions | ✅ | ❌ | ✅ |
| `fund.manage`: record room-fund contributions and spending | ✅ | ❌ | ✅ |
| `chore.assign`: create and assign chores, review submissions | ✅ | ❌ | ✅ |
| `inventory.manage`: add, edit or delete items and assets, set minimum stock | ✅ | ❌ | ✅ |
| `member.approve`: approve join requests | ✅ | ❌ | ✅ |
| Edit permissions, remove members, approve absence/leave, transfer ownership, set and confirm deposits, edit/dissolve room | ✅ | ❌ | ❌ (owner only) |

Every member can always chat, log stock usage, update asset condition, vote, report issues, pay debts and confirm payments sent to them.

### 7.7 Ownership transfer

```mermaid
flowchart TB
    T["Trigger: owner leaves,<br/>owner account locked,<br/>or manual handover"] --> S{"Successor chosen<br/>and still active?"}
    S -->|"yes"| X["Transfer to the successor"]
    S -->|"no"| L{"Other active members?"}
    L -->|"yes"| Y["Transfer to the longest-staying member<br/>earliest joined_at, ties broken by earliest account"]
    L -->|"no"| Z["Archive the room"]
    X --> N["In one transaction: update roles,<br/>room.owner_member_id, OWNERSHIP_TRANSFER log"]
    Y --> N
    N --> P["Notify the whole room<br/>+ system message in chat"]
```

A partial unique index allows at most one active owner per room. The deferred check in [§6.1](#61-identity-rooms-and-membership) requires exactly one for each active room and verifies its owner reference.

A pending owner leave request uses the same order to pick its approver. When the chosen successor stops being eligible before approval, the request moves to the longest-staying other active member, or to the owner alone if nobody else is left (see `LEAVE_REQUEST` in §6.1).

### 7.8 Chore rotation (F21)

Turns are created ahead as real chores: every turn in the next 28 days, and at least one turn per member (at most a year ahead). This happens when a rotation is saved, and a daily job adds the days that come into range:

```
for each upcoming turn date without a chore:
  assignee = the active member who has waited longest since their last turn
             and has no approved absence on that date
             (members without a turn yet go first, in list order)
  insert the chore once for (rotation_id, date), unassigned if everyone is away
if some turns are unassigned → notify the owner
```

A skipped member keeps their place, so they are next once they are back. Changing the schedule, the order or `enabled` replaces the upcoming turns; a new order starts from its first member. When a member leaves (F6), their upcoming turns go to the others.

An absence requested **after** its turns were created does not move them. The member is told which chores fall in the absence, both on the request and again on approval, and has to ask someone to swap.

### 7.9 Inventory → shopping (F24 → F23)

When a stock movement brings `quantity` below `min_quantity`, a `SHOPPING_ITEM` linked to the inventory item is created, unless an open one already exists. When it is marked as **bought**: stock is added back, and the buyer can optionally create the expense in one tap.

---

## 8. Key flows (sequence diagrams)

### 8.1 Google sign-in and token refresh

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant App as Android app
    participant G as Google
    participant API as NestJS API
    participant DB as PostgreSQL

    U->>App: Tap "Sign in with Google"
    App->>G: Google Sign-In
    G-->>App: ID token
    App->>API: POST /auth/google { idToken }
    API->>G: Verify signature / audience / expiry
    G-->>API: Claims (sub, email, name)
    API->>DB: Upsert user by google_sub / email
    API->>DB: Store hashed refresh token (new family)
    API-->>App: { accessToken (15m), refreshToken (30d) }
    Note over App,API: Later, when the access token expires
    App->>API: POST /auth/refresh { refreshToken }
    API->>DB: Check hash, revoke old one, issue new (rotation)
    API-->>App: New token pair
```

Set `GOOGLE_CLIENT_ID` to the Web OAuth client ID Android requests tokens for.
When it is empty, `POST /auth/google` returns `503` and password sign-in is available.
Google sign-in identifies returning users by their Google subject. Linking an
existing account by email requires a verified RumMate email and a Google-verified
Gmail or Workspace address. Other email collisions return `409`.

Each successful refresh starts a new `JWT_REFRESH_TTL` window for the same
session. Logout revokes that session's refresh tokens. Authenticated requests
check the account's current status so locked users receive `403` immediately.

### 8.2 Receipt in chat → shared expense

```mermaid
sequenceDiagram
    autonumber
    actor S as Sender
    participant App as Android app
    participant API as NestJS API
    participant DB as PostgreSQL
    participant WS as Socket.IO
    participant FCM as FCM

    S->>App: Tap "Upload receipt", take photo
    App->>API: POST /files (image)
    API-->>App: fileId
    App->>API: POST /rooms/:id/receipts { fileId }
    API->>API: Gemini reads the photo → total, date, store, category (JSON)
    API->>DB: Duplicate check (hash, total+date+store)
    API->>DB: TX: insert MESSAGE(RECEIPT) + RECEIPT_SCAN(DRAFT)
    API-->>WS: message:new → room:id (pending card)
    API-->>App: Draft { fields, confidence, duplicateOf? }
    S->>App: Review, edit, choose split, confirm
    App->>API: POST /receipts/:rid/confirm { amount, date, category, split }
    API->>DB: TX: EXPENSE + EXPENSE_SPLIT, lock + update MEMBER_BALANCE, scan CONFIRMED
    API-->>WS: expense:created, balance:changed
    API-->>FCM: Push "An added 245,000 đ – Bách Hóa Xanh"
    API-->>App: 201 Expense
```

### 8.3 Payment with proof and confirmation

```mermaid
sequenceDiagram
    autonumber
    actor P as Payer
    actor R as Receiver
    participant API as NestJS API
    participant DB as PostgreSQL

    P->>API: GET /rooms/:id/balances/settle-up
    API-->>P: [ Payer → Receiver: 150,000 ]
    P->>API: GET /rooms/:id/members/:receiver/vietqr?amount=150000
    API-->>P: VietQR PNG (receiver's bank, amount, "RM <payer>")
    Note over P: Scans it with a banking app and transfers
    P->>API: POST /rooms/:id/payments { to, amount, proofFileId }
    API->>DB: Insert PAYMENT (PENDING)
    API-->>R: Push + payment:status
    alt Receiver confirms
        R->>API: POST /payments/:pid/confirm
        API->>DB: TX: PAYMENT CONFIRMED, update both balances
        API-->>P: Push "Payment confirmed"
    else Receiver rejects
        R->>API: POST /payments/:pid/reject { reason }
        API->>DB: PAYMENT REJECTED (balances unchanged)
        API-->>P: Push "Rejected: <reason>"
    end
```

### 8.4 Owner leaves the room

```mermaid
sequenceDiagram
    autonumber
    actor O as Owner
    actor N as Successor
    participant API as NestJS API
    participant DB as PostgreSQL

    O->>API: GET /rooms/:id/leave/preview
    API-->>O: Settlement summary (debts, held items, chores)
    O->>API: POST /rooms/:id/leave-requests { successorMemberId }
    alt No successor given
        API-->>O: 422 "Owner must choose a successor"
    else Successor given
        API->>DB: Insert LEAVE_REQUEST (PENDING)
        API-->>N: Push "Approve the owner's leave and become owner"
        N->>API: POST /rooms/:id/leave-requests/:lid/approve
        API->>DB: TX: owner → LEFT, successor → OWNER, remove from rotations,<br/>reassign items, OWNERSHIP_TRANSFER + settlement record
        API-->>O: Push "You have left the room"
        API-->>N: Room notified + system message in chat
    end
```

---

## 9. API overview

The base path is `/api/v1`. Full interactive docs are generated by Swagger at **`/api/docs`**. Room-scoped resources are nested under `/rooms/:roomId`.

| Area | Representative endpoints |
| --- | --- |
| Auth | `POST /auth/register` · `POST /auth/login` · `POST /auth/google` · `POST /auth/refresh` · `POST /auth/logout` · `POST /auth/verify-email` · `POST /auth/forgot-password` · `POST /auth/reset-password` · `POST /me/email-verification` |
| Me | `GET /me` · `PATCH /me` · `GET /me/rooms` · `POST /me/devices` (FCM token) |
| Rooms | `POST /rooms` · `GET/PATCH/DELETE /rooms/:roomId` |
| Members | `GET /rooms/:roomId/members` · `PATCH /rooms/:roomId/members/:memberId/permissions` · `DELETE /rooms/:roomId/members/:memberId` · `POST /rooms/:roomId/owner` · `GET /rooms/:roomId/permission-logs?memberId=` |
| Invites | `POST /rooms/:roomId/invites` · `GET /rooms/:roomId/invites/current` · `GET /invites/:code/qr` · `POST /invites/:code/join` · `GET /rooms/:roomId/join-requests?status=PENDING` · `POST /rooms/:roomId/join-requests/:id/approve` · `POST /rooms/:roomId/join-requests/:id/reject` |
| Stays | `GET /rooms/:roomId/stays?month=` · `PATCH /rooms/:roomId/members/me/move-in` · `GET/POST /rooms/:roomId/absences` · `POST /rooms/:roomId/absences/:id/approve\|reject\|cancel` |
| Leave | `GET /rooms/:roomId/leave/preview` · `GET\|POST /rooms/:roomId/leave-requests` · `POST /rooms/:roomId/leave-requests/:id/approve\|reject\|cancel` |
| Chat | `GET /rooms/:roomId/messages?before=` · `POST /rooms/:roomId/messages` · `POST /messages/:id/reactions` · `POST /messages/:id/pin` · `POST /rooms/:roomId/messages/read` |
| Collaboration | `/rooms/:roomId/announcements` · `/polls` (`/votes`, `/close`) · `/events` · `/issues` |
| Expenses | `GET/POST /rooms/:roomId/expenses?category=` · `GET/PATCH/DELETE /rooms/:roomId/expenses/:id` · `POST /rooms/:roomId/expenses/preview-split` |
| Receipts | `POST /rooms/:roomId/receipts` · `POST /receipts/:id/confirm` · `POST /receipts/:id/cancel` |
| Recurring / utilities | `/rooms/:roomId/recurring-charges` (`/periods`, `/:id/pause\|resume\|end`) · `/rooms/:roomId/tariffs` · `/rooms/:roomId/meter-readings` |
| Balances | `GET /rooms/:roomId/balances` · `GET /rooms/:roomId/balances/settle-up` · `GET /rooms/:roomId/balances/:memberId/details` · `GET /rooms/:roomId/settlements` |
| Payments | `GET\|POST /rooms/:roomId/payments` · `GET /payments/:id` · `POST /payments/:id/confirm\|reject\|cancel` · `GET /rooms/:roomId/members/:memberId/vietqr?amount=` (PNG) · `GET /rooms/:roomId/members/:memberId/bank-account` · `GET /banks` · `GET\|PUT\|DELETE /me/bank-account` |
| Fund | `GET /rooms/:roomId/fund?month=` · `PATCH /rooms/:roomId/fund` · `GET\|POST /rooms/:roomId/fund/transactions` · `POST /rooms/:roomId/fund/transactions/:id/confirm\|reject\|cancel` |
| Deposits | `GET\|PATCH /rooms/:roomId/deposits` · `PUT /rooms/:roomId/deposits/:memberId` · `POST /rooms/:roomId/deposits/me/submit\|withdraw` · `POST /rooms/:roomId/deposits/:memberId/confirm\|reject` |
| Reports | `GET /rooms/:roomId/reports/summary?period=WEEK\|MONTH\|YEAR&date=YYYY-MM-DD` |
| Chores | `/rooms/:roomId/chores` · `/rooms/:roomId/rotations` · `/rooms/:roomId/chore-swaps` · `POST /chores/:id/submissions` · `POST /submissions/:id/approve\|redo` |
| Shopping / inventory | `/rooms/:roomId/shopping-items` (`/claim`, `/bought`) · `/rooms/:roomId/inventory` (`/movements`) · `/rooms/:roomId/assets` (`/:id/condition`, `/:id/loans`) · `/rooms/:roomId/asset-loans` (`/approve\|decline\|return\|confirm-return`) |
| Files | `POST /files` (multipart) · `GET /files/:id/url` (signed URL) |
| Reports (content) | `POST /content-reports` |
| Admin | `GET /admin/users?q=` · `POST /admin/users/:id/lock\|unlock` · `GET /admin/content-reports` · `POST /admin/content-reports/:id/resolve` · `GET /admin/stats` |

**Conventions:** JSON with camelCase. Money is an integer VND. Dates are ISO 8601. Lists use cursor pagination (`?cursor=&limit=`). Errors have the shape `{ statusCode, error, message, details? }`.

---

## 10. Demo scenario

The planned end-to-end demo touches every feature group:

```mermaid
flowchart TB
    S1["1. Create room"] --> S2["2. Invite by QR, owner approves"]
    S2 --> S3["3. Declare stays, one member requests absence"]
    S3 --> S4["4. Set up rent (recurring) and enter meter readings"]
    S4 --> S5["5. Record an expense split by days of stay"]
    S5 --> S6["6. Send a grocery receipt photo in chat<br/>OCR reads the total, sender confirms the draft"]
    S6 --> S7["7. View settle-up, send proof, receiver confirms payment"]
    S7 --> S8["8. Create a chore rotation, submit a completion photo"]
    S8 --> S9["9. Owner updates inventory,<br/>low-stock item lands on the shopping list"]
    S9 --> S10["10. View the month-end financial report"]
    S10 --> S11["11. Owner leaves: picks a successor,<br/>settlement and ownership transfer"]
```

| Step | Features shown |
| --- | --- |
| 1–3 | F1, F2, F3, F5 |
| 4–5 | F14, F15, F12 |
| 6 | F7, F13, F12 |
| 7 | F16, F17 |
| 8 | F20, F21, F22 |
| 9 | F24, F23 |
| 10 | F19 |
| 11 | F6, F4 |

---

## 11. Repository layout

`android/` and `backend/` are independent projects inside one repository. Folders marked *(empty)* exist but have no code yet.

```
RoomMate/
├── android/                         # Gradle project: open THIS folder in Android Studio
│   ├── app/
│   │   ├── build.gradle.kts
│   │   └── src/
│   │       ├── main/
│   │       │   ├── AndroidManifest.xml
│   │       │   ├── java/com/group6/roommate/
│   │       │   │   ├── RoomMateApp.kt   # Application class
│   │       │   │   ├── MainActivity.kt  # single activity, Compose host
│   │       │   │   ├── core/            # network, auth (tokens), di, util          (empty)
│   │       │   │   ├── data/            # remote (API, socket), local, repository, model (empty)
│   │       │   │   ├── ui/
│   │       │   │   │   ├── theme/       # RoomMateTheme (light/dark)
│   │       │   │   │   ├── components/  # shared composables                      (empty)
│   │       │   │   │   └── navigation/  # nav graph                               (empty)
│   │       │   │   └── feature/         # one package per feature: Screen + ViewModel (empty)
│   │       │   │       ├── auth/  room/  member/  stay/
│   │       │   │       ├── chat/  announcement/  poll/  event/  issue/
│   │       │   │       ├── expense/  receipt/  balance/  payment/  fund/  report/
│   │       │   │       ├── chore/  shopping/  inventory/
│   │       │   │       └── admin/
│   │       │   └── res/                 # strings, themes, icons
│   │       ├── test/                    # JVM unit tests
│   │       └── androidTest/             # instrumented tests
│   ├── gradle/libs.versions.toml        # dependency versions (version catalog)
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradlew
│
├── backend/                         # NestJS 12 API (ESM, Vitest)
│   ├── src/
│   │   ├── main.ts
│   │   ├── app.module.ts
│   │   ├── common/                  # guards, decorators, filters, interceptors, pipes (empty)
│   │   ├── config/                  # env validation (env.validation.ts)
│   │   ├── database/                # Drizzle module, column helpers, schema/ (one file per domain)
│   │   └── modules/                 # one Nest module per feature area               (empty)
│   │       ├── auth/  users/  files/  notifications/
│   │       ├── rooms/  members/  invites/  stays/
│   │       ├── chat/  announcements/  polls/  events/  issues/
│   │       ├── expenses/  receipts/  recurring-charges/  utilities/
│   │       ├── balances/  payments/  fund/  reports/
│   │       ├── chores/  shopping/  inventory/
│   │       └── admin/
│   ├── test/                        # e2e tests
│   ├── drizzle/                     # generated SQL migrations (commit them)
│   ├── drizzle.config.ts            # Drizzle Kit config
│   ├── .env.example
│   └── package.json
│
├── docs/
│   ├── proposal.md                  # project proposal (feature list)
│   ├── android-tech.md              # Android techniques per feature (course scope)
│   └── diagrams/
├── docker-compose.yml               # local PostgreSQL
├── CLAUDE.md
└── README.md
```

Each backend module will follow `*.module.ts`, `*.controller.ts`, `*.service.ts`, `dto/` and `*.spec.ts`.

---

## 12. Getting started

### Prerequisites

- Node.js LTS + npm
- Docker + Docker Compose
- Android Studio (it also installs the Android SDK, `adb` and a JDK)
- Later: a Firebase project (FCM only) and a Google OAuth client ID

### 1. Database

```bash
docker compose up -d db          # PostgreSQL at localhost:5432 (user/pass/db: roommate)
DB_PORT=5433 docker compose up -d db   # if port 5432 is already taken; use :5433 in DATABASE_URL
```

### 2. Backend

```bash
cd backend
cp .env.example .env             # fill in the values, never commit .env
npm install
npm run db:migrate               # apply the SQL migrations in drizzle/
npm run start:dev                # http://localhost:3000, check GET /health
```

| Command | Purpose |
| --- | --- |
| `npm run start:dev` | Start in watch mode |
| `npm test` | Unit tests (Vitest) |
| `npm run test:e2e` | End-to-end tests (needs the database running) |
| `npm run db:generate` | Generate a SQL migration in `drizzle/` from changes in `src/database/schema/` |
| `npm run db:migrate` | Apply pending migrations |
| `npm run db:studio` | Browse the database in Drizzle Studio |
| `npm run lint` | Lint (oxlint) |
| `npm run build` | Compile to `dist/` |

### 3. Android app

**Option A: Android Studio.** Choose *File → Open → `RoomMate/android`*, plug in a phone with USB debugging enabled (or start an emulator), then press **Run**.

**Option B: terminal / VS Code.** No IDE needed:

```bash
cd android
./gradlew installDebug                                        # build + install on the connected device
adb shell am start -n com.group6.roommate/.MainActivity       # launch
adb logcat --pid=$(adb shell pidof -s com.group6.roommate)    # app logs
```

| Task | Command |
| --- | --- |
| Check that the phone is detected | `adb devices` |
| Wireless debugging (Android 11+) | `adb pair <ip:port>`, then `adb connect <ip:port>` |
| Start an emulator | `emulator -list-avds`, then `emulator -avd <name>` |
| Unit tests | `./gradlew test` |
| Gradle cannot find a suitable Java | `export JAVA_HOME=/opt/android-studio/jbr` (the JDK bundled with Android Studio) |

To reach the local backend, debug builds use `http://10.0.2.2:3000` from the emulator. On a real phone (USB or wireless debugging), run `adb reverse tcp:3000 tcp:3000` and build with `-PrummateDebugApiBaseUrl=http://localhost:3000/api/v1/`, or set that property in `~/.gradle/gradle.properties`. Debug builds allow cleartext HTTP only to `10.0.2.2` and `localhost`.

To test Google sign-in, set `rummateGoogleWebClientId` in `~/.gradle/gradle.properties` and set `GOOGLE_CLIENT_ID` in the backend environment to the same Web OAuth client ID. Build again after setting the Android property. Without the configuration, the app shows that Google sign-in is unavailable and still supports email and password.

To test forgotten passwords and email verification (F1), set `SMTP_URL`. For local work, run `docker run --rm -p 1025:1025 -p 8025:8025 axllent/mailpit`, set `SMTP_URL=smtp://localhost:1025` and read the emails at `http://localhost:8025`. To send real email through Gmail, create an app password and set `SMTP_URL=smtps://you%40gmail.com:<app password>@smtp.gmail.com:465`. Without it, the app says that email is unavailable, sign-up asks for no code, and everything else works. With it, every new account needs a mailbox you can read, so use Mailpit for made-up addresses.

To test receipt OCR (F13), create a key in [Google AI Studio](https://aistudio.google.com/apikey) and set `GEMINI_API_KEY` and `GEMINI_MODEL`. Never commit the key. Without it, every receipt falls back to the manual expense form.

### Environment variables (`backend/.env.example`)

```dotenv
NODE_ENV=development
PORT=3000
DATABASE_URL=postgresql://roommate:roommate@localhost:5432/roommate
JWT_ACCESS_SECRET=change-me
JWT_ACCESS_TTL=15m
JWT_REFRESH_TTL=30d
# Web OAuth client ID for tokens sent by Android. Empty disables Google sign-in.
GOOGLE_CLIENT_ID=
# Sends the codes for sign-up and forgotten passwords. Empty turns both off.
SMTP_URL=
# Sender, e.g. RumMate <you@gmail.com>. Empty uses the SMTP user.
MAIL_FROM=
STORAGE_ENDPOINT=http://localhost:9000
STORAGE_ACCESS_KEY=
STORAGE_SECRET_KEY=
STORAGE_BUCKET=roommate
FIREBASE_CREDENTIALS_PATH=./firebase-admin.json
# Receipt OCR (F13). Key from Google AI Studio; empty makes every scan fall back to manual entry.
GEMINI_API_KEY=
# Pick a current Flash-tier model from AI Studio.
GEMINI_MODEL=
# Receipt scan rate limits (F13).
RECEIPT_SCAN_LIMIT_PER_MINUTE=5
RECEIPT_SCAN_LIMIT_PER_HOUR=30
TZ=Asia/Ho_Chi_Minh
```

---

## 13. Conventions

- **Language:** code, identifiers, commits and docs are in English. UI strings may be in Vietnamese.
- **Workflow:** `main` is protected. Work on `<type>/<short-name>` branches (`feat/`, `fix/`, `docs/`, …), open a pull request with the template filled in, and merge after CI passes and one teammate approves. See [CONTRIBUTING.md](CONTRIBUTING.md).
- **Commits:** short imperative subject, such as `Add expense split service`.
- **Secrets:** never commit `.env`, keystores, `google-services.json` or Firebase admin credentials.
- **Money:** always integer VND, and every balance change happens inside a DB transaction.

---

## 14. Team

| # | Student ID | Name |
| --- | --- | --- |
| 1 | 24120103 | Hoàng Trọng Nghĩa |
| 2 | 24120110 | Nguyễn Hoàng Nhật |
| 3 | 24120069 | Trần Hoài Bảo Khang |

---

## 15. References

- [Flatastic](https://www.flatastic-app.com): chores and expenses for shared flats
- [Splitwise](https://www.splitwise.com): group expense splitting
- [Android Developers](https://developer.android.com)
- [NestJS documentation](https://docs.nestjs.com) ([WebSockets](https://docs.nestjs.com/websockets/gateways), [Task scheduling](https://docs.nestjs.com/techniques/task-scheduling), [OpenAPI](https://docs.nestjs.com/openapi/introduction))
- [PostgreSQL documentation](https://www.postgresql.org/docs/)
- [Firebase Cloud Messaging](https://firebase.google.com/docs/cloud-messaging)
- [Gemini API](https://ai.google.dev/gemini-api/docs) ([structured output](https://ai.google.dev/gemini-api/docs/structured-output))
- [Android deep links](https://developer.android.com/training/app-links/deep-linking)
- [MPAndroidChart](https://github.com/PhilJay/MPAndroidChart)
