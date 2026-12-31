# API conventions

Feature routes start with `/api/v1`. Swagger UI is available at `/api/docs` and its OpenAPI document at `/api/docs-json`. Use **Authorize** in Swagger UI to send an access token to protected endpoints. `GET /health` stays public at the root for operational checks.

## Errors

Use standard Nest HTTP exceptions. All API error responses include a numeric `statusCode`, a short HTTP `error` label and a string `message`. Validation adds a `details` array with the input field and its message. Nested fields use paths such as `items.0.name`.

```json
{
  "statusCode": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "details": [{ "field": "email", "message": "email must be an email" }]
}
```

Invalid or missing credentials return `401`. A signed-in caller without the required membership, permission or role gets `403`. Server failures return a generic message and the server logs the underlying error.

## Cursor pagination

Accept `CursorPageQueryDto` via `@Query()` and document the response with `@ApiCursorPage(ItemDto)`. The first request omits `cursor`. `limit` defaults to 20 and accepts whole numbers from 1 to 100. Return `{ items, nextCursor }` and use `null` for the last page.

Clients pass `nextCursor` unchanged with the same filters. The server encodes the last returned row's UTC `createdAt` and UUID `id` as URL-safe Base64 of `createdAt|id`. For lists with newest items first, order by `(createdAt DESC, id DESC)` and filter with `(createdAt, id) < (cursor.createdAt, cursor.id)`. Fetch one extra row to detect another page. Build the next cursor from the last row in `items`. Preserve the database timestamp's precision when building the cursor and applying the comparison. A JavaScript `Date` only keeps milliseconds.

## JWT and refresh

- Send an access token as `Authorization: Bearer <accessToken>`. F1 signs an HS256 access JWT with `JWT_ACCESS_SECRET` and application claims `{ "sub": "<user UUID>", "role": "USER" }`. The system roles are `USER` and `ADMIN`. Include the standard `exp` claim. The access lifetime defaults to 15 minutes via `JWT_ACCESS_TTL`.
- The F1 refresh endpoint is `POST /api/v1/auth/refresh` with JSON `{ "refreshToken": "..." }`. Mark it `@Public()` so an expired or absent access token does not block refresh. Success is HTTP `200` with `{ "accessToken": "...", "refreshToken": "..." }`. The client stores both tokens together and retries the original request once.
- Refresh tokens have a 30-day lifetime by default. F1 stores only a hash and rotates the pair atomically on success. Reusing a rotated refresh token revokes its family. Invalid, expired or revoked refresh credentials return `401`. Use `403` when an account is blocked from refreshing. The access tokens of a locked account get `401`, so the app tries to refresh and signs out. Treat network failures and `5xx` as transient. Android should retain the session for those failures and clear it on `401` or `403` from refresh.
- `POST /auth/forgot-password` with `{ email }` always answers `204`, so it does not reveal who has an account, and emails a code to an active one. `POST /auth/reset-password` with `{ email, code, password }` sets the password, verifies the email and signs out every device. `POST /auth/verify-email` with `{ email, code }` verifies the email; `GET /me` reports it as `emailVerified`. `POST /me/email-verification` sends a code to a signed-in user (`409` if already verified, `429` more often than once a minute or five times an hour). A wrong, used or expired code gives `422`, and a server without `SMTP_URL` gives `503`.
- When the server has SMTP, `POST /auth/register` creates the account, emails a code and answers `202 { emailVerificationRequired: true, codeSent }` without tokens. The app sends the code to `POST /auth/verify-email` and then signs in. Until then `POST /auth/login` with the right password answers the same `202` and emails a new code; `codeSent: false` means one was sent recently and still works. Accounts created without SMTP or before this rule sign in as usual, and nobody is asked for a code while the server has no SMTP.
- `@Public()` skips access-token authentication on deliberately public routes such as login, register and health. All other feature routes run the global JWT guard. `@CurrentUser()` supplies the verified `sub` and `role`. The locked-account lookup is tracked for F1/F25.

## Room permissions

`@RoomScoped()` requires active membership in the `:roomId` route parameter. `@RoomScoped(Permission.X)` also checks that permission. `@CurrentMember()` reads the membership attached by the guard. Module controllers import `MembersModule` in their Nest module so the guard can inject `ROOM_MEMBERSHIP_READER`.

| Permission key | Member access |
| --- | --- |
| `expense.create` | Granted by default by the room model |
| `payment.approve` | Delegated |
| `fund.manage` | Delegated |
| `chore.assign` | Delegated |
| `inventory.manage` | Delegated |
| `member.approve` | Delegated |
| `room.manage` | Owner only |
| `member.manage` | Owner only |

An active room owner passes room permission checks. `@Roles('ADMIN')` checks a system role separately. An admin still needs room membership on a room-scoped route. Services enforce resource rules such as only the intended recipient confirming a debt payment.

```ts
@Controller('rooms/:roomId/members')
export class MembersController {
  constructor(@Inject(MembersService) private readonly members: MembersService) {}

  @Get()
  @RoomScoped()
  list(@CurrentMember() member: RoomMembership) {
    return this.members.listActiveMembers(member.roomId);
  }
}
```

The provider in `modules/members` reads `room_members` by `(roomId, userId)` using `status = ACTIVE`. The integration tests exercise this provider against PostgreSQL.

## Room management

| Route under `/api/v1` | Response |
| --- | --- |
| `POST /rooms` | `201` with the room and the creator's `membership`. The creator becomes the active owner and starts with a zero member balance. |
| `GET /me/rooms` | The caller's active rooms with `id`, `name`, `role`, `memberCount` and `maxMembers`. |
| `GET /rooms/:roomId` | Room details with the `owner` profile and the active `memberCount`. |
| `PATCH /rooms/:roomId` | The updated room. Only the owner may edit `name`, `address` or `maxMembers`. Use `address: null` to clear the address. Capacity below the active member count returns `422`. |
| `DELETE /rooms/:roomId` | `204` after archiving the room. Only the owner may archive. Another active member or an unsettled owner or fund balance returns `409`. |
| `GET /rooms/:roomId/members` | Active room members with their display names, avatars, roles, permission grants and join timestamps. |

## Chat and image uploads

Upload an image using `POST /files` with multipart `file` and optional `roomId`.
Supply the room ID for a chat attachment. JPEG, PNG and WebP images up to 10 MB
are accepted. The response contains `id`, `mimeType` and `sizeBytes`. Files are
stored under `FILE_STORAGE_DIR` (default `./storage`). Use a persistent volume
for deployments. A daily job (03:30 local time) deletes uploads that are more
than a day old and not referenced by any row, so attach an upload within a day.

Request `GET /files/:id/url` with an access token. An active room member can
request a link for a room file. Only the uploader can request one for a personal
file. Resolve the returned `url` against the API origin, then fetch it directly
before `expiresAt` (five minutes after issue). The link grants short-lived access
to anyone holding it. Links are signed with `FILE_URL_SECRET`, or with a key
derived from `JWT_ACCESS_SECRET` when it is not set.

`GET /rooms/:roomId/messages` returns a JSON array, newest first. The default
`limit` is 20 and the maximum is 50. For older messages, pass the last returned
message ID as `before`. An empty array means there are no more messages. The
response includes sender details, `isMine` for the requesting member, ordered
`attachments`, `replyTo`, `reactions` and `pin`.

Send `{ "type": "TEXT", "content": "Hello" }` or
`{ "type": "IMAGE", "fileIds": ["<uploaded file ID>"] }` to
`POST /rooms/:roomId/messages`. `content` holds at most 2,000 characters. An
image message accepts up to ten distinct files and an optional caption. Send
`{ "type": "EXPENSE_CARD", "expenseId": "<expense ID>" }` to share an expense.
The response includes `expense: { id, title, amount, payerName }`. An unknown,
deleted or foreign expense is rejected with 422. Each message type accepts
`replyToMessageId`. Message and file references must be in the same room.

A member can set one reaction per message. Repeating its emoji removes it, and
a different emoji replaces it. Only the room owner can toggle a pin. A read
request advances the member's cursor to the target message if it is newer than
the current cursor.

### Chat realtime

Connect Socket.IO to the `/chat` namespace at the API origin with
`auth: { token: accessToken }`. Emit `room:join` with `{ roomId }`. The
acknowledgment is `{ ok: true }` or `{ error: "Not a member of this room" }`
for a nonmember. Emit `room:leave` with `{ roomId }` when the chat closes, to
stop that room's events on this socket. A socket whose user leaves or is
removed from the room stops getting its events without a disconnect.
An `EXPENSE_CARD` whose expense was deleted has no `expense` field, and its
pinned banner has a null `expenseTitle`.
Rejoin on every connection and fetch the latest messages and
`GET /rooms/:roomId/messages/state`, which returns the requesting `memberId`,
`canPin`, the latest `pinnedMessage`, and room members' `readers` cursors.

All writes use REST. The server sends these events to the joined room after
the corresponding changes are saved:

| Event | Payload |
| --- | --- |
| `message:new` | The message without `isMine`. Compare `sender.memberId` to the requesting `memberId` and deduplicate by message `id`. |
| `message:reaction` | `{ roomId, messageId, memberId, reaction }`. `reaction` is null when removed. |
| `message:pin` | `{ roomId, messageId, pin, pinnedMessage }`. `pin` is null when removed. `pinnedMessage` is the newest remaining pin or null. |
| `message:deleted` | `{ roomId, messageId }`. An administrator hid the message (F25). |
| `room:removed` | `{ roomId }`. Sent only to a user who is no longer an active member, instead of the first event they miss. The app closes the room. |
| `message:read` | `{ roomId, reader }`. The reader has `memberId`, `displayName`, `avatarUrl`, `lastReadMessageId` and `updatedAt`. |

## Chores (F20)

`GET /rooms/:roomId/chores` returns `{ items, nextCursor, myMemberId, canAssign }`
for active room members. It sorts live chores by `dueAt`, then ID, both ascending.
Pass `assigneeId` (a membership ID), `status` (`TODO`, `SUBMITTED`, `DONE`),
and the previous page's `cursor` as needed. Each item includes `assignee`
(`{ id, name, avatarUrl }` or null) and `rotationId`. Overdue is derived from
`dueAt` for `TODO` chores.

The owner and members with `chore.assign` can POST, PATCH or DELETE. POST accepts
`title`, optional `description`, `dueAt` (a future ISO 8601 timestamp with
offset), `priority` (`LOW`, `NORMAL`, `HIGH`) and optional `assigneeMemberId`.
PATCH leaves omitted fields alone. Null clears the description or manual
assignment. An inactive or foreign assignee gives 422. PATCH and DELETE return
409 for a submitted or completed chore. Reassigning a rotation chore also gives
409. DELETE sets `deletedAt` and returns 204.

After a committed change, joined room members receive `chore:changed` with
`{ roomId, choreId }` on the shared `/chat` Socket.IO namespace. Reload the filtered
list on this event and on reconnect.

### Chore rotations (F21)

- `GET /rooms/:roomId/rotations` returns `{ items, canAssign }` for active room members. Each rotation has `id`, `title`, `description`, `priority`, `cadence` (`DAILY`, `WEEKLY`, `MONTHLY`), `interval` (1–30), `startDate`, `dueTime` (`HH:mm` in `Asia/Ho_Chi_Minh`), `enabled`, and active `members` in rotation order. There is a turn every `interval` days, weeks or months from `startDate`.
- `POST /rooms/:roomId/rotations` requires `chore.assign` (or room owner) and creates the first turns at once. Takes `{ title, description?, priority, cadence, interval, startDate, dueTime, memberIds }`. Empty or duplicate `memberIds`, or a `startDate` more than 366 days ahead, returns `400`; any member not active in the room returns `422`.
- `PATCH /rooms/:roomId/rotations/:id` requires `chore.assign`. Accepts the same fields plus `enabled`. A new title, description or priority is copied to the upcoming turns. Any other change replaces them; a new member order starts from its first member.
- `DELETE /rooms/:roomId/rotations/:id` requires `chore.assign` and returns `204`. Upcoming turns are removed and past chores stay.
- `GET /rooms/:roomId/rotations/roster` returns the created turns from today on: `[{ choreId, rotationId, title, dueAt, status, assignee }]`. `assignee` is null when everyone is away that day. `GET /rooms/:roomId/chores` lists rotation chores only up to 7 days ahead.
- Every day at `00:10` a job creates the turns that come into range (README §7.8), and at `07:00` assignees are reminded of turns due in the next 24 hours (`chore.due`). Saving a rotation tells each member their next turn (`chore.assigned`); the owner hears about turns nobody can take (`chore.unassigned`).
- `POST /rooms/:roomId/absences` also returns `choreConflicts: [{ id, title, dueAt }]`, the member's unfinished chores due while they are away, and sends them a `chore.absence` notification. The chores stay theirs until they swap them.

### Chore swaps

A member offers one of their chores for one of another member's. Only the recipient answers, and accepting exchanges both assignees in one transaction. A chore can be swapped while it is `TODO`, assigned and before its deadline, whether it is a manual chore or a rotation turn.

| Route | Behavior |
| --- | --- |
| `GET /rooms/:roomId/chore-swaps` | `{ items, myMemberId }`: the caller's last 50 requests, sent and received, open ones first. Each has `status`, `message`, `requester`, `recipient`, the `offered` and `requested` chore, `expiresAt`, and `canReview` and `canCancel` for the caller. |
| `GET /rooms/:roomId/chore-swaps/options` | `{ mine, others }`: the open chores the caller can offer and ask for. Chores due while the caller is away are left out of `others`. |
| `POST /rooms/:roomId/chore-swaps` | `{ offeredChoreId, requestedChoreId, message? }`. `403` if the offered chore is not the caller's, `404` for an unknown chore, `409` if a chore is submitted, overdue or unassigned, or if the pair already has an open request, `422` if both chores are the caller's or someone would get a chore due while they are away. |
| `POST /rooms/:roomId/chore-swaps/:id/approve` | Recipient. Checks everything again, exchanges the chores and cancels the other open requests for them. |
| `POST /rooms/:roomId/chore-swaps/:id/reject` | Recipient. |
| `POST /rooms/:roomId/chore-swaps/:id/cancel` | Requester. |

A request expires at the earlier of the two deadlines; it reads as `EXPIRED` from then on, and an hourly job saves that. Answering a closed request returns `409`. Reassigning, rescheduling, submitting or deleting a chore cancels its open requests, and so does a member leaving. Replacing the turns of a rotation removes the requests for those turns. Each change emits `chore:changed` for both chores and sends `chore.swap_requested`, `chore.swap_approved`, `chore.swap_rejected`, `chore.swap_cancelled` or `chore.swap_expired` with `{ swapId }`.

## Recurring charges (F14)

Every member can read; only the room owner can change charges. Dates are local (`Asia/Ho_Chi_Minh`).

| Route | Behavior |
| --- | --- |
| `GET /rooms/:roomId/recurring-charges` | Returns `{ items, canManage }`, active charges first. `nextDueOn` is null when the charge is paused, ended or past its last period. `members` is empty when `allMembers` is true. |
| `GET /rooms/:roomId/recurring-charges/periods?limit=30` | The created periods, latest due date first. `status` is `UPCOMING` (no expense yet), `COLLECTING` (`outstandingCount` members have not paid their share back), `COLLECTED`, or `DELETED` (its expense was deleted). |
| `POST /rooms/:roomId/recurring-charges` | Takes `name`, `amount`, `cycle` (`MONTHLY` or `WEEKLY`), `dueDay`, `payerMemberId`, `splitMode` and optional `category`, `remindDaysBefore` (0–14, default 3), `startsOn` (default today), `endsOn`. Send `members` with weights, or `allMembers: true` for `EQUAL` and `DAYS`. A period due today is posted at once. |
| `PATCH /rooms/:roomId/recurring-charges/:id` | Same fields, all optional. Applies to periods without an expense. A new due day that has already passed bills the current period today. Changing `cycle` after the first period returns `409`. |
| `POST /rooms/:roomId/recurring-charges/:id/pause` | No new period until `resume`. Periods due during the pause are skipped. |
| `POST /rooms/:roomId/recurring-charges/:id/resume` | Returns `422` while the payer or a split member is no longer active. |
| `POST /rooms/:roomId/recurring-charges/:id/end` | Final. Any later change returns `409`. |

On its due date a period becomes a normal expense with `source: RECURRING`, so balances, payments and `expense.created` work as in F12. A `DAYS` split counts the days of the whole month or week of the period. If a period cannot be posted, for example because the payer left, the charge is paused, the owner gets `charge.paused`, and the period is posted after `resume`. `charge.due` reminds the payer and members once, `remindDaysBefore` days ahead.

## Shared fund (F18)

Every member can read the fund. It is a separate pool of cash: entries never change member balances.

| Route | Behavior |
| --- | --- |
| `GET /rooms/:roomId/fund?month=2026-12` | Returns `balance`, `monthlyContribution`, `pendingCount`, `myMemberId`, `canManage`, `canApprove` and the active `members` with what each `contributed` and has `pending` for the month. `status` is `PAID` (reached the target, or gave anything when there is none), `PENDING`, `PARTIAL` or `UNPAID`. `month` defaults to the current local month. |
| `PATCH /rooms/:roomId/fund` | Needs `fund.manage`. Sets `monthlyContribution` per member; `0` removes the target. |
| `GET /rooms/:roomId/fund/transactions?kind=&status=&cursor=` | The history, newest first, with `canReview` and `canCancel` for the caller. `amount` is always positive; `kind` gives the direction. |
| `POST /rooms/:roomId/fund/transactions` | Takes `kind` (`CONTRIBUTE` or `SPEND`), `amount` and optional `memberId`, `periodMonth`, `reason`, `fileId`. With `fund.manage` the entry is `CONFIRMED` at once. Anyone else can only contribute for themselves, and it stays `PENDING`. `SPEND` needs `fund.manage`, a `reason` and a receipt `fileId`; spending more than the balance returns `409`. |
| `POST /rooms/:roomId/fund/transactions/:id/confirm` | Needs `payment.approve`, and never works on your own contribution. Adds the amount to the balance. |
| `POST /rooms/:roomId/fund/transactions/:id/reject` | Same rule as `confirm`. The balance does not change. |
| `POST /rooms/:roomId/fund/transactions/:id/cancel` | The contributor withdraws a pending contribution. |

Resolving an entry twice returns `409`. A member with a pending contribution cannot be removed from the room (`409`) until it is resolved. Each change emits `fund:changed` with `{ roomId }` and sends a `fund.*` notification.

## Room deposit (F26)

What each member put down for the room. The landlord holds the money, so a deposit is not an expense: it never changes balances, the fund or the reports. Every member can read the list; only the owner manages it (`403` otherwise). Every route returns the whole updated list.

| Route | Behavior |
| --- | --- |
| `GET /rooms/:roomId/deposits` | `defaultAmount`, `myMemberId`, `ownerMemberId`, `canManage` and the active `members`, the owner first. Each has `amount`, `status` (`UNPAID`, `PENDING`, `PAID`, or null when nothing is asked), `proofFileId`, `rejectReason`, `paidAt`, and `canEdit` and `canReview` for the caller. |
| `PATCH /rooms/:roomId/deposits` | Owner. `{ defaultAmount }` is asked from each member approved from now on; `0` asks for nothing. |
| `PUT /rooms/:roomId/deposits/:memberId` | Owner. `{ amount, paid? }`. `amount: 0` exempts the member. `paid: true` records a deposit paid outside the app, which the owner can still correct. Returns `409` while a transfer waits for a review, or once a proven transfer was confirmed. |
| `POST /rooms/:roomId/deposits/me/submit` | `{ amount, proofFileId }`. `UNPAID` → `PENDING`. `409` if it was already sent or paid, or if `amount` is not the current one; `404` if nothing is asked; `422` if the file is not in this room. |
| `POST /rooms/:roomId/deposits/me/withdraw` | The member takes the proof back. `PENDING` → `UNPAID`. |
| `POST /rooms/:roomId/deposits/:memberId/confirm` | Owner. `PENDING` → `PAID`. |
| `POST /rooms/:roomId/deposits/:memberId/reject` | Owner. Needs a non-blank `reason`. `PENDING` → `UNPAID` with `rejectReason`. |

Approving a join request creates the default deposit in the same transaction. After an ownership transfer the new owner reviews what is still open. When a member leaves, an unpaid or pending deposit is cancelled and a paid one stays on record. Each change, and each member who joins or leaves, emits `deposit:changed` with `{ roomId }`. Members get `deposit.requested`, `deposit.confirmed` and `deposit.rejected`; the owner gets `deposit.submitted`.

## Utilities (F15)

| Route | Behavior |
| --- | --- |
| `GET /rooms/:roomId/tariffs?kind=ELECTRIC` | Returns the latest tariff effective on or before the first day of the current month in Vietnam. Send `periodStart=YYYY-MM-01` to look up an earlier or future billing month. `kind` can be `ELECTRIC` or `WATER`. |
| `PUT /rooms/:roomId/tariffs/:kind` | Owner only. Saves a version on `effectiveFrom` and returns `200`; reusing that date for the same utility returns `409`. Use `flatUnitPrice` for `FLAT` or ordered `tiers` for `TIERED`. The first tier starts at zero, each upper bound is the next lower bound, and the final tier has an omitted or null `upperUsage`. |
| `POST /rooms/:roomId/meter-readings/preview` | Takes `kind`, `startIndex`, `endIndex` and optional `periodStart`. Returns `201` with `usage`, `amount` and the billed tier rows in `breakdown`. |
| `POST /rooms/:roomId/meter-readings/ocr` | Reads an uploaded room meter photo (`kind`, `photoFileId`, `periodStart`) with Gemini and returns `200` with `{ reading, rawText, detectedKind, confidence, warnings, previousEndIndex }`. `warnings` can include `LOW_CONFIDENCE`, `KIND_MISMATCH`, `BELOW_PREVIOUS`, and `UNUSUAL_SPIKE`. Returns `404` when the image is missing from the room, `422` when unreadable, and `429` with `Retry-After` when rate-limited. Shares `GEMINI_API_KEY`, `GEMINI_MODEL`, and the F13 per-user/per-room rate-limit settings with separate `meter-ocr:*` counters. |
| `POST /rooms/:roomId/meter-readings` | Saves one reading for a utility per billing month. Takes `kind`, `periodStart`, `endIndex`, and a `photoFileId` from `POST /files` in the same room. If `startIndex` is absent, use the nearest earlier reading's end index. A first reading requires an explicit start index. A duplicate month returns `409 Reading already exists`. Readings are entered in month order: a month older than an existing reading returns `409 A later reading already exists`. |
| `GET /rooms/:roomId/meter-readings` | Returns `{ items, canCreateExpense, canManageTariffs }`. Each item includes indexes, usage, the original tariff's breakdown, the photo ID and any linked expense ID. Filter by `kind`. Items are newest billing month first. |
| `POST /rooms/:roomId/meter-readings/:id/expense` | Requires `expense.create`. Takes `splitMode` and optional `splits: [{ memberId, weight? }]`. `EQUAL` and `DAYS` default to active members, and `DAYS` uses the full billing month. `PERCENT` and `FIXED` require weighted splits. Returns the F12 expense with category `UTILITIES` and attaches the meter photo. A second conversion returns `409`. The expense keeps the reading's amount: `PATCH /expenses/:id` may change the split, payer, title or date, and returns `422` for another amount. Deleting the expense clears the reading's `expenseId`, so it can be converted again. |
| `DELETE /rooms/:roomId/meter-readings/:id` | Deletes a wrongly entered reading and returns `204`. Only the recorder or the owner, only the latest reading of that utility, and only while it has no expense (`409` otherwise; delete the expense first). |

Indexes and usage support three decimal places. The end index may equal the start index. Tier subtotals retain fractional VND, and the final amount rounds once, half up to whole VND. A reading can be saved with a zero amount. Converting it to an expense returns `422`. Preview and save return `422 Tariff not set` when the billing month has no applicable tariff.

## Expenses (F12)

| Route under `/api/v1` | Response |
| --- | --- |
| `POST /rooms/:roomId/expenses` | `201` with the expense and its splits. Needs `expense.create`. `payerMemberId` defaults to the caller and need not be in the split. The split fields follow `preview-split`. The expense, its splits and the balance changes are saved in one transaction. |
| `GET /rooms/:roomId/expenses` | Live expenses, latest `spentOn` first, with the caller's `myShare`. Optional `category`. The cursor also encodes `spentOn`, so pass `nextCursor` back unchanged. |
| `GET /rooms/:roomId/expenses/:id` | The expense with every member's `share` and `weight`. |
| `PATCH /rooms/:roomId/expenses/:id` | The updated expense. Only its recorder or the owner may edit. `amount`, `splitMode` and `members` replace the split and must be sent together (`400` otherwise). Use `null` to clear `note` or `receiptFileId`. |
| `DELETE /rooms/:roomId/expenses/:id` | `204`. Only its recorder or the owner. Hides the expense, keeps the splits and reverses the balance changes. |

Every write locks the affected `member_balances` rows in `member_id` order. An inactive payer or split member, a `spentOn` after today or a `receiptFileId` from another room returns `422`. Changing the balance of a member who has left returns `409`.

## Announcements (F8)

The endpoints use `/api/v1/rooms/:roomId/announcements` and require an active room membership.

| Method and suffix | Response and access |
| --- | --- |
| `GET /` | Cursor page of visible announcements. Pinned announcements come first, ordered by pin time. Both groups use creation time and ID as tie-breakers. Pass `nextCursor` back unchanged. |
| `GET /:id` | One visible announcement with its author, read counts and the caller's `canEdit`, `canDelete` and `canPin` flags. |
| `POST /` | `201` with the new announcement. Supply `body` and optionally `title` and a same-room `imageFileId` obtained from `POST /files`. |
| `PATCH /:id` | The updated announcement. Only its author can edit. Send `null` to clear the title or image and omit fields to preserve them. |
| `DELETE /:id` | `204`. The author or room owner can hide the announcement. Read rows are retained. |
| `POST /:id/pin` or `DELETE /:id/pin` | `204`. The owner can set or clear a pin. Repeating a request preserves the existing pin state. |
| `POST /:id/read` | `204`. Marks the announcement read without changing an existing read time. An author's read does not count. |
| `GET /:id/readers` | Readers as `{ displayName, avatarUrl, readAt }`, most recent first. |

`readerTotal` and `readCount` use current active memberships and exclude the author's account. A missing or deleted announcement returns `404`. A file that is unavailable in the room returns `422`.

## Issues (F11)

Endpoints live under `/api/v1/rooms/:roomId/issues` and require active room membership.

| Method and suffix | Response and access |
| --- | --- |
| `GET /` | Cursor page of issues ordered newest first (`createdAt DESC, id DESC`). Optional `status` (`NEW`, `IN_PROGRESS`, `DONE`). Each item includes reporter, optional assignee, `photoCount`, signed `thumbnailUrl`, schedule, `estimatedCost`, and `repairExpenseId`. |
| `GET /:id` | Full issue detail with signed `photos`, newest-first `updates` (each with signed `photos`), live `repairExpense` summary (if any), `canManage`, and `canRecordExpense`. |
| `POST /` | `201`. Any active member may report an issue with non-blank `title`, `description`, `location`, optional `priority` (`NORMAL` \| `URGENT`, default `NORMAL`), and optional same-room `photoFileIds`. Writes the initial `NEW` timeline update and notifies the room (`issue.created`). |
| `PATCH /:id` | `200`. Room owner, reporter, or current assignee (`403` otherwise) may update `assigneeMemberId` (active room member or `null`; inactive/foreign returns `422`), `scheduledRepairAt`, or `estimatedCost`. Notifies a newly assigned member (`issue.assigned`). An unchanged assignee is not checked again. `scheduledRepairAt` needs a date, a time and an offset. |
| `POST /:id/updates` | `201`. Room owner, reporter, or current assignee (`403` otherwise) posts a note (`body`), a `status` (`NEW`, `IN_PROGRESS`, `DONE`), and/or same-room `photoFileIds`. Empty updates return `400`. Status transitions are forward-only (`NEW -> IN_PROGRESS`, `IN_PROGRESS -> DONE`, `NEW -> DONE`); moving backwards returns `409`. |
| `POST /:id/expense` | `201`. Room owner, reporter, or current assignee with `expense.create` (`403` otherwise) records a repair expense at any issue status via `ExpensesService.createInTransaction` (`source: ISSUE`, `category: REPAIR`). Recording a second live expense returns `409`. Soft-deleting the expense clears `issues.repair_expense_id` so a replacement can be recorded. |

When a member leaves the room, their `NEW` and `IN_PROGRESS` issues become unassigned, and the owner and each issue's reporter get `issue.unassigned` with `data.issueId`. `DONE` issues keep their assignee.

## Shopping (F23)

Endpoints live under `/api/v1/rooms/:roomId/shopping-items` and require active room membership. Every mutation publishes `shopping:changed` (`{ roomId, itemId }`) to the room's Socket.IO subscribers.

| Method and suffix | Response and access |
| --- | --- |
| `GET /` | Cursor page ordered newest first (`createdAt DESC, id DESC`). Optional `status` (`NEEDED`, `CLAIMED`, `BOUGHT`). Returns `{ items, nextCursor, unboughtCount, myMemberId, isOwner, canCreateExpense }`. Each item includes `addedBy`, `claimedBy`, `boughtBy`, `boughtAt`, `price`, live `expenseId`, `inventory` (`{ itemId, unit, quantity, minQuantity, capacity, archived }` or `null`), `canDelete`, and `canCreateExpense`. |
| `POST /` | `201`. Adds a `MANUAL` item (`status = NEEDED`, blank `name` → `400`). |
| `DELETE /:id` | `204`. Adder or room owner only (`403` otherwise); already `BOUGHT` returns `409`. |
| `POST /:id/claim` | `200`. Claims a `NEEDED` item under a row lock (`409` if claimed by another member or already `BOUGHT`). Repeating by the same member is idempotent. |
| `DELETE /:id/claim` | `200`. Releases a `CLAIMED` item back to `NEEDED`. Claimer or room owner only (`403` otherwise); already `BOUGHT` returns `409`. |
| `POST /:id/bought` | `200`. Marks an unclaimed or self-claimed item as `BOUGHT` with integer VND `price >= 0` (`400` if negative/invalid; `409` if claimed by another member or already `BOUGHT`). Accepts optional `quantity` (`> 0`, up to 3 decimals, max `999_999_999.999`): required for an active `LOW_STOCK` item (`400` if missing/invalid), atomically increments `inventory_items.quantity`, inserts one `stock_movements` row linked to `shopping_item_id`, and emits `inventory:changed` after commit (`409` on overflow). Rejected with `400` for `MANUAL` items. If the linked inventory item is archived, marks `BOUGHT` without requiring `quantity` or creating a stock movement. |
| `POST /:id/expense` | `201`. Needs `expense.create` (`403` otherwise). Creates a `HOUSEHOLD` expense with `source: SHOPPING`, `amount = item.price`, and `payerMemberId = item.boughtByMemberId`. Unbought or zero-price item returns `422`; a second live expense returns `409`. Soft-deleting the expense clears `shopping_items.expense_id` so another can be created. |

When a member is removed from the room, their `CLAIMED` shopping items are released back to `NEEDED`.

## Events (F10)

Endpoints live under `/api/v1/rooms/:roomId/events` and require active room membership. Every mutation (create, update, delete, join/leave, and removing a departing member from upcoming events) publishes `event:changed` (`{ roomId, eventId }`) on the shared `/chat` Socket.IO namespace.

| Method and suffix | Response and access |
| --- | --- |
| `GET /?month=YYYY-MM` | Events overlapping the requested `Asia/Ho_Chi_Minh` calendar month (defaults to the current local month), ordered earliest `startsAt` first. Returns `{ month, myMemberId, items }` with `creator`, `participantCount`, `isJoined`, and `canManage`. |
| `GET /:id` | Full event detail including the ordered `participants` list (`memberId`, `userId`, `displayName`, `avatarUrl`). Missing event returns `404`. |
| `POST /` | `201`. Any active member may create an event (`title`, optional `description`, `location`, `startsAt`, `endsAt`, `remindBeforeMin`, `participantMemberIds`). Blank `title`, `endsAt <= startsAt`, or `remindBeforeMin <= 0` return `400`; inactive or foreign participants return `422`. Notifies selected participants (excluding the creator) with `event.created` (`data.eventId`). |
| `PATCH /:id` | `200`. Creator or room owner only (`403` otherwise). Omitted fields stay unchanged; `null` clears optional fields (`description`, `location`, `endsAt`, `remindBeforeMin`). Replacing `participantMemberIds` checks only newly added members (`422` if inactive/foreign) and notifies them with `event.created`. Changing `startsAt` or `remindBeforeMin` resets `reminded_at` so participants are reminded again. |
| `DELETE /:id` | `204`. Creator or room owner only (`403` otherwise). Hard-deletes the event and its participant rows. |
| `POST /:id/join` | `200`. Idempotently adds the caller to the event and returns the updated detail. |
| `DELETE /:id/join` | `200`. Idempotently removes the caller from the event and returns the updated detail. |

A scheduled job runs every minute, atomically stamps `event_participants.reminded_at` for active participants of upcoming events (`startsAt > now` and `startsAt - remindBeforeMin <= now`), and delivers `event.reminder` with `data.eventId`. When a member is removed from the room, they are removed from upcoming events while past events retain their participant history.

## Reports (F19)

Every active room member can read financial reports (`403` for non-members or departed members). All totals are computed directly from live `expenses` and `expense_splits` (`deleted_at IS NULL`); shared fund transactions (F18) and member debt payments (F17) are excluded. PDF and CSV exports happen client-side on Android.

| Route under `/api/v1` | Behavior |
| --- | --- |
| `GET /rooms/:roomId/reports/summary?period=WEEK\|MONTH\|YEAR&date=YYYY-MM-DD` | Returns the spending summary for the `Asia/Ho_Chi_Minh` period containing `date` (`period` defaults to `MONTH`, `date` defaults to today; invalid values return `400`). Weeks run Monday through Sunday. Returns `{ period, from, to, total, previousTotal, changePercent, byCategory, byMember, trend }`. `changePercent` is the rounded integer delta vs `previousTotal`, or `null` when `previousTotal` is `0`. `byCategory` lists categories with `amount > 0`, largest first. `byMember` lists `{ member: { memberId, displayName, avatarUrl, active }, paid, share }` for every active member plus any departed member (`active: false`) who paid or shared an expense in the period. `trend` lists `{ from, to, total }` for the 6 weeks or 6 months ending at the period, or the 4 quarters (`Q1`–`Q4`) of the year. The sums of `byCategory.amount`, `byMember.paid` and `byMember.share` each equal `total`. |

## Chore completion (F22)

Endpoints extend `/api/v1/rooms/:roomId/chores` and require active room membership. Every transition emits `chore:changed` (`{ roomId, choreId }`).

| Method and suffix | Response and access |
| --- | --- |
| `GET /stats` | Returns `{ windowDays: 30, items }` for all active members: `{ member, approved, onTime, rate }`. Counts `APPROVED` submissions whose `submittedAt` is within the last 30 days. On-time when `submittedAt <= dueAt`. `rate` is in `[0, 1]` rounded to 3 decimals, or `null` when `approved === 0`. |
| `GET /:id` | Returns `ChoreDetailDto` with `myMemberId`, `canAssign`, `canEdit`, `canSubmit`, `canReview`, and `latestSubmission` (with signed `photoUrl`). |
| `GET /:id/submissions` | Returns submission history newest first (`submittedAt DESC, id DESC`). |
| `POST /:id/submissions` | `201`. Assignee only (`403` otherwise) while chore is `TODO` (`409` otherwise). Accepts `{ photoFileId, note? }` (`400` if missing/invalid UUID, `422` if not a same-room image). Owner submitting their own chore is auto-approved (`status: APPROVED`, `choreStatus: DONE`). Otherwise sets `choreStatus: SUBMITTED` and notifies reviewers (`chore.submitted`). |
| `POST /:id/submissions/:submissionId/approve` | `200`. Owner or `chore.assign`, never self-review (`403`). Serialized with row locks (`409` if already processed). Moves submission to `APPROVED`, chore to `DONE`, and notifies the submitter (`chore.approved`). |
| `POST /:id/submissions/:submissionId/redo` | `200`. Same review permissions and locks as approve. Requires non-blank `{ reviewNote }` (`400`). Moves submission to `REJECTED`, chore back to `TODO`, keeps full history, and notifies the submitter (`chore.redo`). If the submitter is no longer in the room, the chore becomes unassigned instead. |

Changing or deleting a rotation, or a member leaving it, keeps an upcoming turn that already has a submission. `PATCH /:id` can assign a rotated chore only while nobody holds it (`409` otherwise).

All chore notifications carry `data.choreId` so tapping a notification opens that chore directly.

## Leaving a room (F6)

Endpoints live under `/api/v1/rooms/:roomId` and require active room membership. Every change publishes `request:status` (`{ roomId, kind: "LEAVE", requestId, status }`) to the room's Socket.IO subscribers.

| Method and suffix | Response and access |
| --- | --- |
| `GET /leave/preview` | What the caller has to sort out: `net`, `expectedNet` (once every pending payment is confirmed), the suggested `transfers` that involve them, `loans`, `ownAssets`, `openChores`, `pausedCharges`, `fundRefund`, `paidDeposit` (F26, `0` when none), and `successors` (owner only, longest-staying first). `blockers` lists what stops a request: `BALANCE`, `LOANS` or `NO_SUCCESSOR`. `request` is their pending request, or their last one if it was rejected. |
| `GET /leave-requests` | The pending requests the caller has to review. Empty for everyone else. |
| `POST /leave-requests` | `201`. Body `{ successorMemberId?, note?, depositReturned? }`. `depositReturned` says whether the landlord gave the deposit back: it is stored for the reviewer and the record, never blocks the request, and is ignored without a paid deposit. An owner must name an active member with an unlocked account (`422` otherwise), unless they are the last member. Anyone else must not send one (`422`). An open balance, an open loan or an earlier pending request returns `409`. |
| `POST /leave-requests/:id/approve` | `200`. The owner, or for the owner's own request the successor (`403` otherwise). If the chosen successor can no longer take over, it is the longest-staying member who can. Returns `409` while `blockers` of the request is not empty. |
| `POST /leave-requests/:id/reject` | `200`. Same reviewer. Needs a non-blank `rejectReason` (`400`). |
| `POST /leave-requests/:id/cancel` | `200`. The requester only (`403` otherwise). |

The approval is one transaction. It ends the membership, moves ownership if the owner leaves, takes the member out of rotations, shopping, upcoming events, open issues and recurring charges, unassigns their manual chores, archives their own assets, pays back their share of the fund as a `REFUND`, and stores a `LEAVE` settlement. The room gets `member.left` and a `SYSTEM` chat message. When the last member leaves, the room is archived and the refund is the whole fund.

Removing a member (`DELETE /members/:id`) follows the same settlement checks and handover, without a refund.

## Administration and content reports (F25)

Routes under `/api/v1/admin` need the system role `ADMIN` (`403` otherwise), not a room membership. There is no endpoint that grants the role: set `users.system_role` in the database.

| Method and path | Response and access |
| --- | --- |
| `POST /content-reports` | `201`. Body `{ targetType, targetId, roomId, reason, detail? }`. `targetType` is `MESSAGE`, `ANNOUNCEMENT`, `USER` or `ROOM`; `detail` is required for the reason `OTHER`. The caller must be an active member of the room (`403`), and the target must be in it (`404`). Returns `422` for the caller's own content and `409` while the caller has an open report on the same target. |
| `GET /admin/stats` | Counts: `users`, `lockedUsers`, `newUsers` (30 days), `activeRooms`, `archivedRooms`, `expenses`, `payments` and `fundTransactions` (confirmed only), `openReports`. |
| `GET /admin/users?q=&status=` | Cursor page, newest first. `q` matches part of the display name or the email. |
| `POST /admin/users/:id/lock` | `200`. Body `{ reason? }`. Locking a locked account changes nothing. An administrator cannot be locked (`409`). |
| `POST /admin/users/:id/unlock` | `200`. The account can sign in again. |
| `GET /admin/content-reports?status=` | Cursor page, newest first. Each item has the reported content in `target`, also after it was hidden. |
| `POST /admin/content-reports/:id/resolve` | `200`. Body `{ status, action?, note? }`. `status` is `RESOLVED` or `DISMISSED`; a dismissed report only takes the action `NONE` (`422`). `CONTENT_HIDDEN` is for messages and announcements (`422` otherwise). `USER_LOCKED` locks the author, the reported user or the room owner. Returns `409` when the report is already closed. |

A lock is one transaction. It revokes the refresh tokens, removes the push devices, and hands every room the user owns to the longest-staying member with an unlocked account. A room where nobody can take over keeps its owner. A pending leave request that waited for the user moves to the next successor. After the commit the user's sockets are closed and the rooms are told. An unlock does not give rooms back.

## Inventory and assets (F24)

Endpoints live under `/api/v1/rooms/:roomId` and require active room membership. Managers are the room owner and active members with `inventory.manage`. Quantities use `numeric(15, 3)` scaled integer math (up to 3 decimal places, max `999_999_999.999`).

### Consumables (`/inventory`)

| Method and suffix | Response and access |
| --- | --- |
| `GET /inventory` | `200`. Active items (`archivedAt IS NULL`) ordered by `isLowStock DESC, name ASC, id ASC`. Returns `{ items, lowStockCount, canManage, myMemberId }`. Each item includes `quantity`, `minQuantity`, `capacity`, `isLowStock` (`quantity < minQuantity`), and `fillRatio` (`clamp(quantity / capacity, 0, 1)` or `null`). |
| `POST /inventory` | `201`. Needs `inventory.manage` (`403` otherwise). Takes `{ name, unit, quantity, minQuantity, capacity? }`. Checks low stock after insert. |
| `PATCH /inventory/:id` | `200`. Needs `inventory.manage` (`403` otherwise); missing/archived returns `404`. Takes `{ name?, unit?, minQuantity?, capacity? }` (`null` clears `capacity`). Rejects `quantity` with `400`. Checks low stock after update. |
| `DELETE /inventory/:id` | `204`. Needs `inventory.manage` (`403` otherwise); missing/archived returns `404`. Soft-archives by setting `archivedAt`. |
| `GET /inventory/:id/movements` | `200`. Cursor page (`cursor`, `limit`) ordered newest first (`createdAt DESC, id DESC`). Returns `404` only if the item does not exist in the room. Each movement includes `delta`, `note`, `shoppingItemId`, and `member`. |
| `POST /inventory/:id/movements` | `201`. Any active member. Takes `{ delta, note? }` (`delta === 0` or > 3 decimals → `400`). Missing/archived returns `404`. Overdraw (`quantity + delta < 0`) or overflow returns `409` without changing stock. Returns `{ item, movement, shoppingItemCreated }`. |

**Low-stock automation and lock ordering:** `POST /inventory`, `PATCH /inventory/:id`, and `POST /inventory/:id/movements` check `quantity < minQuantity`. When true, they insert one `LOW_STOCK` shopping item (`addedByMemberId = null`, `status = NEEDED`) with `ON CONFLICT DO NOTHING` against the partial unique open-item index. Only a newly created row triggers `shopping:changed` and `inventory.low_stock`. When `POST /shopping-items/:id/bought` replenishes a linked item, it reads `inventoryItemId` first, locks `inventory_items` `FOR UPDATE` before `shopping_items` `FOR UPDATE`, and rechecks the link and status under those locks to avoid deadlocks and duplicate replenishment. If the purchase leaves the item below `minQuantity`, the same transaction adds a new `LOW_STOCK` row, with the same event and notification.

### Assets and loans (`/assets`, `/asset-loans`)

| Method and suffix | Response and access |
| --- | --- |
| `GET /assets` | `200`. Active assets ordered by `name ASC, id ASC`. Optional `owner` (`shared` \| `me`) and `condition` (`GOOD` \| `WORN` \| `NEEDS_REPAIR` \| `BROKEN` \| `REPAIR` matching `NEEDS_REPAIR` or `BROKEN`). Returns `{ items, canManage, myMemberId }` with signed `photoUrl`, `owner` (`null` = shared), `activeLoan`, `myPendingLoanId`, `canEdit`, and `canBorrow`. |
| `POST /assets` | `201`. Needs `inventory.manage` (`403` otherwise). Takes `{ name, ownerMemberId?, photoFileId?, location?, condition? }` (default `GOOD`). Inactive/foreign `ownerMemberId` or non-image/foreign `photoFileId` returns `422`. |
| `PATCH /assets/:id` | `200`. Needs `inventory.manage` (`403` otherwise); missing/archived returns `404`. `null` clears `ownerMemberId`, `photoFileId`, or `location`. Changing `ownerMemberId` while on loan (`BORROWED`/`RETURN_PENDING`) returns `409`; changing it to a member with a `PENDING` request auto-declines that request. |
| `DELETE /assets/:id` | `204`. Needs `inventory.manage` (`403` otherwise); missing/archived returns `404`. Active loan (`BORROWED`/`RETURN_PENDING`) returns `409`. Auto-declines remaining `PENDING` requests and sets `archivedAt`. |
| `PATCH /assets/:id/condition` | `200`. Any active member. Updates `condition` (`404` if missing/archived). |
| `POST /assets/:id/loans` | `201`. Any active member. Takes `{ dueOn }` (`YYYY-MM-DD`, past date → `400`). Returns `404` if missing/archived, `422` if borrowing own asset, `409` if already on loan or caller already has a `PENDING` request. |
| `GET /asset-loans` | `200`. Returns `{ pendingApproval, returnConfirmation, myLoans, myMemberId, canManage }` excluding archived assets and inactive borrowers. `isOverdue` is derived dynamically when `status = BORROWED` and `dueOn < today` (`Asia/Ho_Chi_Minh`). |
| `POST /asset-loans/:id/approve` | `200`. Owner (personal asset) or `inventory.manage` (shared asset); `403` otherwise. Returns `404` if missing, `409` if asset archived, loan not `PENDING`, borrower inactive, or another active loan exists, `422` if borrower became owner or `dueOn` has passed. |
| `POST /asset-loans/:id/decline` | `200`. Same decider rules as `approve` (`403` otherwise, `409` if not `PENDING`). |
| `POST /asset-loans/:id/return` | `200`. Borrower only (`403` otherwise, `409` if not `BORROWED`). Moves loan to `RETURN_PENDING`. |
| `POST /asset-loans/:id/confirm-return` | `200`. Same decider rules as `approve` (`403` otherwise, `409` if not `RETURN_PENDING`). Moves loan to `RETURNED`. |

Writes in `InventoryModule` lock `rooms` `FOR SHARE` and the acting `room_members` row `FOR SHARE` before locking the consumable or asset row (then loan row) `FOR UPDATE`. Loan transition timestamps use `greatest(clock_timestamp(), previousTimestamp)` to satisfy strict chronology constraints. Active loans (`BORROWED` / `RETURN_PENDING`) block leaving or removing either the borrower or the asset owner in F6 until confirmed returned.

### Realtime events and notifications

Events are emitted after commit on `/chat`: `inventory:changed` (`{ roomId, itemId }`), `asset:changed` (`{ roomId, assetId, loanId? }`), and `shopping:changed` (`{ roomId, itemId }`) when a low-stock shopping item is created or bought. Notifications all belong to the `home` tab category and exclude the actor: `inventory.low_stock`, `asset.loan_requested`, `asset.loan_approved`, `asset.loan_declined`, `asset.return_requested`, and `asset.return_confirmed`. A request auto-declined by deleting the asset or changing its owner also sends `asset.loan_declined` to the borrower.
