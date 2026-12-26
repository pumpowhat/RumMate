import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { eq, inArray } from 'drizzle-orm';
import { io, type Socket } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenseSplits,
  expenses,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  shoppingItems,
  users,
} from '../src/database/schema/index.js';

describe('Shopping items (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let roomId: string;
  let baseUrl: string;
  let memberA: string;
  let memberB: string;

  const userA = randomUUID(); // OWNER
  const userB = randomUUID(); // MEMBER with expense.create
  const userC = randomUUID(); // MEMBER without expense.create
  const people = [userA, userB, userC];
  const roomIds: string[] = [];

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (suffix = '') => `/api/v1/rooms/${roomId}/shopping-items${suffix}`;

  async function addMember(userId: string, permissions: string[]) {
    const [row] = await db
      .insert(roomMembers)
      .values({ roomId, userId, permissions })
      .returning({ id: roomMembers.id });
    await db.insert(memberBalances).values({ roomId, memberId: row.id });
    return row.id;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'shopping-e2e-only-secret-key-1234');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    const addr = app.getHttpServer().address();
    if (!addr || typeof addr === 'string') {
      throw new Error('Unexpected server address');
    }
    baseUrl = `http://127.0.0.1:${addr.port}`;
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, i) => ({
        id,
        displayName: ['An', 'Bình', 'Chi'][i],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );

    const { body: room } = await http()
      .post('/api/v1/rooms')
      .auth(token(userA), { type: 'bearer' })
      .send({ name: 'Phòng mua sắm E2E', maxMembers: 6 })
      .expect(201);
    roomId = (room as { id: string }).id;
    roomIds.push(roomId);

    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.userId, userA));
    memberA = ownerRow.id;
    memberB = await addMember(userB, ['expense.create']);
    await addMember(userC, []);
  });

  afterAll(async () => {
    try {
      if (!db) return;
      await db.transaction(async (tx) => {
        if (roomIds.length > 0) {
          await tx
            .delete(notifications)
            .where(inArray(notifications.roomId, roomIds));
          await tx
            .delete(shoppingItems)
            .where(inArray(shoppingItems.roomId, roomIds));
          await tx
            .delete(expenseSplits)
            .where(inArray(expenseSplits.roomId, roomIds));
          await tx.delete(expenses).where(inArray(expenses.roomId, roomIds));
          await tx
            .delete(memberBalances)
            .where(inArray(memberBalances.roomId, roomIds));
          await tx.delete(invites).where(inArray(invites.roomId, roomIds));
          await tx
            .delete(roomMembers)
            .where(inArray(roomMembers.roomId, roomIds));
          await tx.delete(rooms).where(inArray(rooms.id, roomIds));
        }
        await tx.delete(users).where(inArray(users.id, people));
      });
    } finally {
      await app?.close();
      vi.unstubAllEnvs();
    }
  });

  it('validates input, filters/paginates list, enforces delete rules, and emits shopping:changed', async () => {
    const events: Array<{ roomId: string; itemId: string }> = [];
    const socket: Socket = io(`${baseUrl}/chat`, {
      auth: { token: token(userA) },
      transports: ['websocket'],
    });
    await new Promise<void>((resolve, reject) => {
      socket.on('connect', () => {
        socket.emit('room:join', { roomId }, (ack: { ok?: boolean }) =>
          ack?.ok ? resolve() : reject(new Error('room:join failed')),
        );
      });
      socket.on('connect_error', reject);
    });
    socket.on('shopping:changed', (payload) => events.push(payload));

    try {
      // Blank name -> 400
      await http()
        .post(path())
        .auth(token(userB), { type: 'bearer' })
        .send({ name: '   ' })
        .expect(400);

      // Create two items
      const { body: item1 } = await http()
        .post(path())
        .auth(token(userB), { type: 'bearer' })
        .send({ name: 'Nước rửa chén' })
        .expect(201);
      const id1 = (item1 as { id: string }).id;

      const { body: item2 } = await http()
        .post(path())
        .auth(token(userC), { type: 'bearer' })
        .send({ name: 'Túi rác' })
        .expect(201);
      const id2 = (item2 as { id: string }).id;

      // Pagination limit=1
      const { body: page1 } = await http()
        .get(path('?limit=1'))
        .auth(token(userA), { type: 'bearer' })
        .expect(200);
      expect(page1.unboughtCount).toBe(2);
      expect(page1.items).toHaveLength(1);
      expect(page1.nextCursor).toBeTruthy();

      const { body: page2 } = await http()
        .get(path(`?limit=1&cursor=${page1.nextCursor as string}`))
        .auth(token(userA), { type: 'bearer' })
        .expect(200);
      expect(page2.items).toHaveLength(1);
      expect(page2.items[0].id).not.toBe(page1.items[0].id);

      // Member C cannot delete member B's item -> 403
      await http()
        .delete(path(`/${id1}`))
        .auth(token(userC), { type: 'bearer' })
        .expect(403);

      // Adder (B) can delete own unbought item -> 204
      await http()
        .delete(path(`/${id1}`))
        .auth(token(userB), { type: 'bearer' })
        .expect(204);

      // Owner (A) can delete C's unbought item -> 204
      await http()
        .delete(path(`/${id2}`))
        .auth(token(userA), { type: 'bearer' })
        .expect(204);

      // Wait briefly for outbox delivery
      await new Promise((r) => setTimeout(r, 150));
      expect(events.some((e) => e.roomId === roomId && e.itemId === id1)).toBe(
        true,
      );
      expect(events.some((e) => e.roomId === roomId && e.itemId === id2)).toBe(
        true,
      );
    } finally {
      socket.disconnect();
    }
  });

  it('serializes concurrent claims and guards unclaim and markBought', async () => {
    const { body: created } = await http()
      .post(path())
      .auth(token(userA), { type: 'bearer' })
      .send({ name: 'Giấy vệ sinh' })
      .expect(201);
    const itemId = (created as { id: string }).id;

    // Concurrent claim -> exactly one 200 and one 409
    const [resB, resC] = await Promise.all([
      http()
        .post(path(`/${itemId}/claim`))
        .auth(token(userB), { type: 'bearer' }),
      http()
        .post(path(`/${itemId}/claim`))
        .auth(token(userC), { type: 'bearer' }),
    ]);
    const statuses = [resB.status, resC.status].sort((a, b) => a - b);
    expect(statuses).toEqual([200, 409]);

    const winnerToken = resB.status === 200 ? token(userB) : token(userC);
    const loserToken = resB.status === 200 ? token(userC) : token(userB);

    // Negative price -> 400
    await http()
      .post(path(`/${itemId}/bought`))
      .auth(winnerToken, { type: 'bearer' })
      .send({ price: -1000 })
      .expect(400);

    // Non-claimer marking bought -> 409
    await http()
      .post(path(`/${itemId}/bought`))
      .auth(loserToken, { type: 'bearer' })
      .send({ price: 50_000 })
      .expect(409);

    // Non-claimer cannot unclaim -> 403
    await http()
      .delete(path(`/${itemId}/claim`))
      .auth(loserToken, { type: 'bearer' })
      .expect(403);

    // Unclaim by winner -> 200, then claim by B -> 200
    await http()
      .delete(path(`/${itemId}/claim`))
      .auth(winnerToken, { type: 'bearer' })
      .expect(200);
    await http()
      .post(path(`/${itemId}/claim`))
      .auth(token(userB), { type: 'bearer' })
      .expect(200);

    // Mark bought with price 0 -> 200
    const { body: bought } = await http()
      .post(path(`/${itemId}/bought`))
      .auth(token(userB), { type: 'bearer' })
      .send({ price: 0 })
      .expect(200);
    expect(bought.status).toBe('BOUGHT');
    expect(bought.price).toBe(0);

    // Marking bought again -> 409
    await http()
      .post(path(`/${itemId}/bought`))
      .auth(token(userB), { type: 'bearer' })
      .send({ price: 10_000 })
      .expect(409);

    // Deleting bought item -> 409
    await http()
      .delete(path(`/${itemId}`))
      .auth(token(userA), { type: 'bearer' })
      .expect(409);

    // Creating expense on zero-price item -> 422
    await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userA), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(422);
  });

  it('creates SHOPPING expense, enforces permissions/422/409, and allows re-creating after expense delete', async () => {
    const { body: created } = await http()
      .post(path())
      .auth(token(userA), { type: 'bearer' })
      .send({ name: 'Nước giặt OMO' })
      .expect(201);
    const itemId = (created as { id: string }).id;

    // Expense on unbought item -> 422
    await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userA), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(422);

    // Missing expense.create -> 403
    await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userC), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(403);

    // Mark bought by memberB for 150,000 VND
    await http()
      .post(path(`/${itemId}/bought`))
      .auth(token(userB), { type: 'bearer' })
      .send({ price: 150_000 })
      .expect(200);

    // Still 403 for memberC after bought
    await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userC), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(403);

    // Create expense by owner -> 201, payer = buyer (memberB), source = SHOPPING, category = HOUSEHOLD
    const { body: exp1 } = await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userA), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(201);
    expect(exp1.source).toBe('SHOPPING');
    expect(exp1.category).toBe('HOUSEHOLD');
    expect(exp1.amount).toBe(150_000);
    expect(exp1.payer.memberId).toBe(memberB);

    // Verify list returns live expenseId and canCreateExpense = false
    const { body: listAfter } = await http()
      .get(path('?status=BOUGHT'))
      .auth(token(userA), { type: 'bearer' })
      .expect(200);
    const listed = (
      listAfter.items as Array<{
        id: string;
        expenseId: string | null;
        canCreateExpense: boolean;
      }>
    ).find((i) => i.id === itemId);
    expect(listed?.expenseId).toBe(exp1.id);
    expect(listed?.canCreateExpense).toBe(false);

    // Second expense -> 409
    await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userA), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(409);

    // Soft-delete expense -> 204
    await http()
      .delete(`/api/v1/rooms/${roomId}/expenses/${exp1.id as string}`)
      .auth(token(userA), { type: 'bearer' })
      .expect(204);

    // Recreate expense -> 201
    const { body: exp2 } = await http()
      .post(path(`/${itemId}/expense`))
      .auth(token(userB), { type: 'bearer' })
      .send({ splitMode: 'EQUAL' })
      .expect(201);
    expect(exp2.id).not.toBe(exp1.id);
    expect(exp2.source).toBe('SHOPPING');
    expect(exp2.amount).toBe(150_000);
    expect(exp2.payer.memberId).toBe(memberB);
    expect(memberA).toBeTruthy();
  });
});
