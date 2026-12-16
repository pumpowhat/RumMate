import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { eq, inArray } from 'drizzle-orm';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenseSplits,
  expenses,
  files,
  invites,
  memberBalances,
  messageAttachments,
  messages,
  receiptScans,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import {
  RECEIPT_READER,
  type ReceiptReader,
} from '../src/modules/receipts/receipt-reader.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

describe('Receipt scan rate limiting (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let roomId: string;
  const members = Array.from({ length: 8 }, () => randomUUID());
  const outsider = randomUUID();
  const people = [...members, outsider];

  const readerMock = vi.fn<ReceiptReader['read']>();
  const fakeReader: ReceiptReader = {
    read: (input) => readerMock(input),
  };

  const http = () => request(app.getHttpServer());
  const bearer = (user: string) => ({
    Authorization: `Bearer ${jwt.sign({ sub: user, role: 'USER' })}`,
  });

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-receipts-ratelimit-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'receipts-ratelimit-e2e-secret');
    vi.stubEnv('GEMINI_API_KEY', '');

    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    })
      .overrideProvider(RECEIPT_READER)
      .useValue(fakeReader)
      .compile();

    app = module.createNestApplication();
    configureApp(app);
    await app.init();

    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, index) => ({
        id,
        email: `${id}@example.com`,
        displayName: `RateLimit User ${index + 1}`,
        passwordHash: 'unused',
      })),
    );

    const room = await http()
      .post('/api/v1/rooms')
      .set(bearer(members[0]))
      .send({ name: 'RateLimit Room', maxMembers: 10 })
      .expect(201);
    roomId = (room.body as { id: string }).id;

    const insertedMembers = await db
      .insert(roomMembers)
      .values(
        members.slice(1).map((userId) => ({
          roomId,
          userId,
          permissions: ['expense.create'],
        })),
      )
      .returning({ id: roomMembers.id });

    await db.insert(memberBalances).values(
      insertedMembers.map(({ id }) => ({
        memberId: id,
        roomId,
        net: 0,
      })),
    );
  });

  afterAll(async () => {
    try {
      if (db) {
        await db.transaction(async (tx) => {
          if (roomId) {
            await tx
              .delete(receiptScans)
              .where(eq(receiptScans.roomId, roomId));
            await tx
              .delete(messageAttachments)
              .where(eq(messageAttachments.roomId, roomId));
            await tx.delete(messages).where(eq(messages.roomId, roomId));
            await tx
              .delete(expenseSplits)
              .where(eq(expenseSplits.roomId, roomId));
            await tx.delete(expenses).where(eq(expenses.roomId, roomId));
          }
          await tx.delete(files).where(inArray(files.uploaderUserId, people));
          if (roomId) {
            await tx.delete(roomFunds).where(eq(roomFunds.roomId, roomId));
            await tx
              .delete(memberBalances)
              .where(eq(memberBalances.roomId, roomId));
            await tx.delete(invites).where(eq(invites.roomId, roomId));
            await tx
              .delete(roomMembers)
              .where(eq(roomMembers.roomId, roomId));
            await tx.delete(rooms).where(eq(rooms.id, roomId));
          }
          await tx.delete(users).where(inArray(users.id, people));
        });
      }
    } finally {
      await app?.close();
      await rm(dir, { force: true, recursive: true });
      vi.unstubAllEnvs();
    }
  });

  it('enforces per-user (5/min) and per-room (30/hour) scan limits with Retry-After and skips Gemini while leaving other endpoints unlimited', async () => {
    const today = currentLocalDate();
    const validPayload = () =>
      JSON.stringify({
        total: 50_000,
        date: today,
        time: null,
        store: 'Circle K',
        category: 'FOOD',
        confidence: { total: 0.9, date: 0.9, store: 0.9, category: 0.9 },
      });
    readerMock.mockImplementation(() => Promise.resolve(validPayload()));

    const uploaded = await http()
      .post('/api/v1/files')
      .set(bearer(members[0]))
      .field('roomId', roomId)
      .attach('file', png, 'receipt.png')
      .expect(201);
    const fileId = (uploaded.body as { id: string }).id;

    // 1. User 1 performs 5 scans successfully; 6th scan in 1 minute returns 429 without calling Gemini.
    let firstDraftId = '';
    for (let i = 0; i < 5; i++) {
      const res = await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(members[0]))
        .send({ fileId })
        .expect(201);
      if (i === 0) firstDraftId = (res.body as { id: string }).id;
    }

    readerMock.mockClear();
    const userBlocked = await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(members[0]))
      .send({ fileId })
      .expect(429);
    const userRetryAfter = Number(userBlocked.headers['retry-after']);
    expect(Number.isInteger(userRetryAfter)).toBe(true);
    expect(userRetryAfter).toBeGreaterThan(0);
    expect(userRetryAfter).toBeLessThanOrEqual(60);
    expect(readerMock).not.toHaveBeenCalled();

    // 2. Another member in the same room can still scan while user 1 is blocked.
    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(members[1]))
      .send({ fileId })
      .expect(201);
    expect(readerMock).toHaveBeenCalledTimes(1);

    // 3. Other endpoints remain unthrottled for the blocked user, and outsiders still get 403 without counting.
    await http()
      .post(`/api/v1/rooms/${roomId}/messages`)
      .set(bearer(members[0]))
      .send({ type: 'TEXT', content: 'Still allowed' })
      .expect(201);
    await http()
      .get(`/api/v1/rooms/${roomId}/expenses`)
      .set(bearer(members[0]))
      .expect(200);
    await http()
      .post(`/api/v1/receipts/${firstDraftId}/confirm`)
      .set(bearer(members[0]))
      .send({
        amount: 50_000,
        date: today,
        category: 'FOOD',
        splitMode: 'EQUAL',
      })
      .expect(200);
    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(outsider))
      .send({ fileId })
      .expect(403);

    // 4. Reach 30 scans in the room within 1 hour (member[0]=5, member[1]=1+4, members[2..5]=5 each).
    for (let i = 0; i < 4; i++) {
      await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(members[1]))
        .send({ fileId })
        .expect(201);
    }
    for (const user of members.slice(2, 6)) {
      for (let i = 0; i < 5; i++) {
        await http()
          .post(`/api/v1/rooms/${roomId}/receipts`)
          .set(bearer(user))
          .send({ fileId })
          .expect(201);
      }
    }

    // 5. 31st scan in the room returns 429 for any member (even ones with 0 scans) without calling Gemini.
    for (const freshMember of [members[6], members[7]]) {
      readerMock.mockClear();
      const roomBlocked = await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(freshMember))
        .send({ fileId })
        .expect(429);
      const roomRetryAfter = Number(roomBlocked.headers['retry-after']);
      expect(Number.isInteger(roomRetryAfter)).toBe(true);
      expect(roomRetryAfter).toBeGreaterThan(60);
      expect(roomRetryAfter).toBeLessThanOrEqual(3_600);
      expect(readerMock).not.toHaveBeenCalled();
    }
  });
});
