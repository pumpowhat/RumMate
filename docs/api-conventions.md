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
- Refresh tokens have a 30-day lifetime by default. F1 stores only a hash and rotates the pair atomically on success. Reusing a rotated refresh token revokes its family. Invalid, expired or revoked refresh credentials return `401`. Use `403` when an account is blocked from refreshing. Treat network failures and `5xx` as transient. Android should retain the session for those failures and clear it on `401` or `403` from refresh.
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
@Controller('rooms/:roomId')
export class RoomsController {
  @Get('ping')
  @RoomScoped()
  ping(@CurrentMember() member: RoomMembership) {
    return { roomId: member.roomId, memberId: member.id, role: member.role };
  }
}
```

The reader interface queries by `(roomId, userId)` using `status = ACTIVE`. Until the RUM-9 schema is available, the production provider denies membership and the integration tests substitute a reader. The database provider belongs in `modules/members`.
