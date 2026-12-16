import { UnprocessableEntityException, type INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { eq, inArray } from 'drizzle-orm';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { io, type Socket } from 'socket.io-client';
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
const pngAlt = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64',
);

function nextEvent(socket: Socket, event: string) {
  return new Promise<unknown>((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new Error(`Missing ${event}`)),
      2_000,
    );
    socket.once(event, (payload: unknown) => {
      clearTimeout(timer);
      resolve(payload);
    });
  });
}

describe('Receipts (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let roomId: string;
  let otherRoomId: string;
  let ownerMemberId: string;
  let memberId: string;
  let restrictedMemberId: string;

  const owner = randomUUID();
  const member = randomUUID();
  const restricted = randomUUID();
  const outsider = randomUUID();
  const people = [owner, member, restricted, outsider];
  const sockets: Socket[] = [];

  const readerMock = vi.fn<ReceiptReader['read']>();
  const fakeReader: ReceiptReader = {
    read: (input) => readerMock(input),
  };

  const http = () => request(app.getHttpServer());
  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const bearer = (user: string) => ({ Authorization: `Bearer ${token(user)}` });

  async function uploadToRoom(user: string, targetRoomId: string, bytes = png) {
    const res = await http()
      .post('/api/v1/files')
      .set(bearer(user))
      .field('roomId', targetRoomId)
      .attach('file', bytes, 'receipt.png')
      .expect(201);
    return (res.body as { id: string }).id;
  }

  async function connect(userId: string) {
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: token(userId) },
      autoConnect: false,
      forceNew: true,
      reconnection: false,
      timeout: 2_000,
    });
    sockets.push(socket);
    await new Promise<void>((resolve, reject) => {
      socket.once('connect', resolve).once('connect_error', reject).connect();
    });
    return socket;
  }

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-receipts-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'receipts-e2e-only-secret');
    vi.stubEnv('GEMINI_API_KEY', '');
    vi.stubEnv('RECEIPT_SCAN_LIMIT_PER_MINUTE', '50');

    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    })
      .overrideProvider(RECEIPT_READER)
      .useValue(fakeReader)
      .compile();

    app = module.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');

    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, index) => ({
        id,
        email: `${id}@example.com`,
        displayName: `User ${index + 1}`,
        passwordHash: 'unused',
      })),
    );

    const room = await http()
      .post('/api/v1/rooms')
      .set(bearer(owner))
      .send({ name: 'Receipt Room', maxMembers: 4 })
      .expect(201);
    roomId = (room.body as { id: string }).id;

    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    ownerMemberId = ownerRow.id;

    const [memberRow] = await db
      .insert(roomMembers)
      .values({ roomId, userId: member, permissions: ['expense.create'] })
      .returning({ id: roomMembers.id });
    memberId = memberRow.id;

    const [restrictedRow] = await db
      .insert(roomMembers)
      .values({ roomId, userId: restricted, permissions: [] })
      .returning({ id: roomMembers.id });
    restrictedMemberId = restrictedRow.id;

    await db
      .insert(memberBalances)
      .values([
        { memberId, roomId, net: 0 },
        { memberId: restrictedMemberId, roomId, net: 0 },
      ]);

    const otherRoom = await http()
      .post('/api/v1/rooms')
      .set(bearer(owner))
      .send({ name: 'Other Receipt Room', maxMembers: 4 })
      .expect(201);
    otherRoomId = (otherRoom.body as { id: string }).id;
  });

  afterEach(() => {
    readerMock.mockReset();
  });

  afterAll(async () => {
    sockets.forEach((socket) => socket.disconnect());
    try {
      if (db) {
        await db.transaction(async (tx) => {
          const roomIds = [roomId, otherRoomId].filter(Boolean);
          if (roomIds.length > 0) {
            await tx
              .delete(receiptScans)
              .where(inArray(receiptScans.roomId, roomIds));
            await tx
              .delete(messageAttachments)
              .where(inArray(messageAttachments.roomId, roomIds));
            await tx.delete(messages).where(inArray(messages.roomId, roomIds));
            await tx
              .delete(expenseSplits)
              .where(inArray(expenseSplits.roomId, roomIds));
            await tx.delete(expenses).where(inArray(expenses.roomId, roomIds));
          }
          await tx.delete(files).where(inArray(files.uploaderUserId, people));
          if (roomIds.length > 0) {
            await tx
              .delete(roomFunds)
              .where(inArray(roomFunds.roomId, roomIds));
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
      }
    } finally {
      await app?.close();
      await rm(dir, { force: true, recursive: true });
      vi.unstubAllEnvs();
    }
  });

  it('scans a receipt, creates a draft + chat message, emits message:new, and confirms it into an expense', async () => {
    const today = currentLocalDate();
    const socket = await connect(member);
    try {
      expect(
        await socket.timeout(2_000).emitWithAck('room:join', { roomId }),
      ).toEqual({ ok: true });

      const fileId = await uploadToRoom(owner, roomId, png);
      const rawPayload = JSON.stringify({
        total: 240_000,
        date: today,
        time: '18:20',
        store: 'WinMart',
        category: 'FOOD',
        confidence: { total: 0.95, date: 0.85, store: 0.45, category: 0.9 },
      });
      readerMock.mockResolvedValueOnce(rawPayload);

      const messageEvent = nextEvent(socket, 'message:new');
      const scanRes = await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(owner))
        .send({ fileId })
        .expect(201);

      const draft = scanRes.body as {
        id: string;
        messageId: string;
        status: string;
        total: number;
        store: string;
        category: string;
        canEdit: boolean;
        duplicateOf?: unknown;
      };
      expect(draft).toMatchObject({
        roomId,
        fileId,
        status: 'DRAFT',
        total: 240_000,
        date: today,
        time: '18:20',
        store: 'WinMart',
        category: 'FOOD',
        confidence: { total: 0.95, date: 0.85, store: 0.45, category: 0.9 },
        defaultSplitMode: 'EQUAL',
        senderMemberId: ownerMemberId,
        canEdit: true,
      });
      expect(draft.duplicateOf).toBeUndefined();

      const [storedScan] = await db
        .select({ rawText: receiptScans.rawText })
        .from(receiptScans)
        .where(eq(receiptScans.id, draft.id));
      expect(storedScan.rawText).toBe(rawPayload);

      expect(await messageEvent).toMatchObject({
        id: draft.messageId,
        roomId,
        type: 'RECEIPT',
        attachments: [{ fileId }],
        receipt: {
          id: draft.id,
          status: 'DRAFT',
          total: 240_000,
          store: 'WinMart',
          fileId,
          senderMemberId: ownerMemberId,
        },
      });

      // Another room member sees canEdit = false; outsider gets 403.
      await http()
        .get(`/api/v1/receipts/${draft.id}`)
        .set(bearer(member))
        .expect(200)
        .expect(({ body }) => {
          expect(body).toMatchObject({ id: draft.id, canEdit: false });
        });
      await http()
        .get(`/api/v1/receipts/${draft.id}`)
        .set(bearer(outsider))
        .expect(403);

      // Non-sender cannot confirm or cancel.
      await http()
        .post(`/api/v1/receipts/${draft.id}/confirm`)
        .set(bearer(member))
        .send({
          amount: 240_000,
          date: today,
          category: 'FOOD',
          splitMode: 'EQUAL',
        })
        .expect(403);

      await http()
        .post(`/api/v1/receipts/${draft.id}/cancel`)
        .set(bearer(member))
        .expect(403);

      // Mismatched split total fails F12 split validation without resolving draft.
      await http()
        .post(`/api/v1/receipts/${draft.id}/confirm`)
        .set(bearer(owner))
        .send({
          amount: 240_000,
          date: today,
          category: 'FOOD',
          splitMode: 'FIXED',
          splits: [
            { memberId: ownerMemberId, weight: 100_000 },
            { memberId, weight: 100_000 },
          ],
        })
        .expect(422);

      // Confirm succeeds: creates expense, updates balances, flips message to EXPENSE_CARD, emits expense:created.
      const expenseEvent = nextEvent(socket, 'expense:created');
      const confirmRes = await http()
        .post(`/api/v1/receipts/${draft.id}/confirm`)
        .set(bearer(owner))
        .send({
          amount: 240_000,
          date: today,
          category: 'FOOD',
          store: 'WinMart',
          splitMode: 'EQUAL',
        })
        .expect(200);

      const confirmed = confirmRes.body as {
        receiptId: string;
        status: string;
        expense: { id: string; source: string; amount: number };
      };
      expect(confirmed).toMatchObject({
        receiptId: draft.id,
        status: 'CONFIRMED',
        expense: {
          title: 'WinMart',
          amount: 240_000,
          category: 'FOOD',
          source: 'RECEIPT',
          receiptFileId: fileId,
          payer: { memberId: ownerMemberId },
        },
      });
      expect(confirmed.expense.id).toEqual(expect.any(String));

      expect(await expenseEvent).toMatchObject({
        roomId,
        expenseId: confirmed.expense.id,
        messageId: draft.messageId,
        receiptId: draft.id,
        expense: {
          id: confirmed.expense.id,
          title: 'WinMart',
          amount: 240_000,
        },
      });

      const chatRes = await http()
        .get(`/api/v1/rooms/${roomId}/messages`)
        .set(bearer(member))
        .expect(200);
      expect(chatRes.body).toEqual(
        expect.arrayContaining([
          expect.objectContaining({
            id: draft.messageId,
            type: 'EXPENSE_CARD',
            expense: expect.objectContaining({
              id: confirmed.expense.id,
              title: 'WinMart',
              amount: 240_000,
            }),
          }),
        ]),
      );

      const [expenseRow] = await db
        .select({
          source: expenses.source,
          sourceId: expenses.sourceId,
          payerMemberId: expenses.payerMemberId,
        })
        .from(expenses)
        .where(eq(expenses.id, confirmed.expense.id));
      expect(expenseRow).toEqual({
        source: 'RECEIPT',
        sourceId: draft.id,
        payerMemberId: ownerMemberId,
      });

      const balances = await db
        .select({ memberId: memberBalances.memberId, net: memberBalances.net })
        .from(memberBalances)
        .where(eq(memberBalances.roomId, roomId));
      expect(Object.fromEntries(balances.map((b) => [b.memberId, b.net]))).toEqual({
        [ownerMemberId]: 160_000,
        [memberId]: -80_000,
        [restrictedMemberId]: -80_000,
      });

      // Re-confirming or cancelling a resolved receipt returns 409.
      await http()
        .post(`/api/v1/receipts/${draft.id}/confirm`)
        .set(bearer(owner))
        .send({
          amount: 240_000,
          date: today,
          category: 'FOOD',
          splitMode: 'EQUAL',
        })
        .expect(409)
        .expect(({ body }) => {
          expect(body).toMatchObject({ message: 'Receipt already resolved' });
        });
      await http()
        .post(`/api/v1/receipts/${draft.id}/cancel`)
        .set(bearer(owner))
        .expect(409)
        .expect(({ body }) => {
          expect(body).toMatchObject({ message: 'Receipt already resolved' });
        });

      // Duplicate detection: uploading the same image again points duplicateOf to the confirmed expense.
      const dupFileId = await uploadToRoom(member, roomId, png);
      readerMock.mockResolvedValueOnce(
        JSON.stringify({
          total: 240_000,
          date: today,
          time: '19:00',
          store: 'Other Store',
          category: 'FOOD',
          confidence: { total: 0.9, date: 0.9, store: 0.9, category: 0.9 },
        }),
      );
      const dupByHash = await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(member))
        .send({ fileId: dupFileId })
        .expect(201);
      expect(dupByHash.body).toMatchObject({
        status: 'DRAFT',
        duplicateOf: {
          expenseId: confirmed.expense.id,
          amount: 240_000,
          date: today,
        },
      });
      await http()
        .get(`/api/v1/receipts/${(dupByHash.body as { id: string }).id}`)
        .set(bearer(member))
        .expect(200)
        .expect(({ body }) => {
          expect(body).toMatchObject({
            canEdit: true,
            duplicateOf: {
              expenseId: confirmed.expense.id,
              amount: 240_000,
              date: today,
            },
          });
        });

      // Duplicate detection: different image with same total + date + store within 7 days.
      const metaFileId = await uploadToRoom(member, roomId, pngAlt);
      readerMock.mockResolvedValueOnce(
        JSON.stringify({
          total: 240_000,
          date: today,
          time: null,
          store: '  winmart ',
          category: 'FOOD',
          confidence: { total: 0.9, date: 0.9, store: 0.9, category: 0.9 },
        }),
      );
      const dupByMeta = await http()
        .post(`/api/v1/rooms/${roomId}/receipts`)
        .set(bearer(member))
        .send({ fileId: metaFileId })
        .expect(201);
      expect(dupByMeta.body).toMatchObject({
        status: 'DRAFT',
        duplicateOf: {
          expenseId: confirmed.expense.id,
          amount: 240_000,
          date: today,
        },
      });
    } finally {
      socket.disconnect();
    }
  });

  it('handles invalid OCR outputs (422) without creating drafts, maps unknown categories to OTHER, and rejects foreign files (404)', async () => {
    const fileId = await uploadToRoom(owner, roomId, pngAlt);
    const foreignFileId = await uploadToRoom(owner, otherRoomId, png);

    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(owner))
      .send({ fileId: foreignFileId })
      .expect(404);

    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(restricted))
      .send({ fileId })
      .expect(403);

    const beforeScans = await db
      .select({ id: receiptScans.id })
      .from(receiptScans)
      .where(eq(receiptScans.roomId, roomId));

    // Malformed JSON, missing total, and reader failure all return 422 and create no draft.
    readerMock.mockResolvedValueOnce('not-json');
    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(owner))
      .send({ fileId })
      .expect(422)
      .expect(({ body }) => {
        expect(body).toMatchObject({ message: 'Receipt not readable' });
      });

    readerMock.mockResolvedValueOnce(
      JSON.stringify({ total: null, date: null, store: null, category: 'FOOD' }),
    );
    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(owner))
      .send({ fileId })
      .expect(422);

    readerMock.mockRejectedValueOnce(
      new UnprocessableEntityException('Receipt not readable'),
    );
    await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(owner))
      .send({ fileId })
      .expect(422)
      .expect(({ body }) => {
        expect(body).toMatchObject({ message: 'Receipt not readable' });
      });

    const afterScans = await db
      .select({ id: receiptScans.id })
      .from(receiptScans)
      .where(eq(receiptScans.roomId, roomId));
    expect(afterScans).toHaveLength(beforeScans.length);

    // Invalid category maps to OTHER.
    readerMock.mockResolvedValueOnce(
      JSON.stringify({
        total: 85_000,
        date: currentLocalDate(),
        time: null,
        store: 'Tap hoa',
        category: 'UNKNOWN_CATEGORY',
        confidence: { total: 1.5, date: 0.7, store: -1, category: 0.2 },
      }),
    );
    const otherCatRes = await http()
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .set(bearer(owner))
      .send({ fileId })
      .expect(201);
    const otherDraft = otherCatRes.body as {
      id: string;
      messageId: string;
      category: string;
      confidence: Record<string, number>;
    };
    expect(otherDraft).toMatchObject({
      category: 'OTHER',
      confidence: { total: 1, date: 0.7, store: 0, category: 0.2 },
    });

    // Cancel keeps message and attachment in chat and marks receipt CANCELLED.
    await http()
      .post(`/api/v1/receipts/${otherDraft.id}/cancel`)
      .set(bearer(owner))
      .expect(200)
      .expect(({ body }) => {
        expect(body).toMatchObject({
          id: otherDraft.id,
          status: 'CANCELLED',
        });
      });

    const chatAfterCancel = await http()
      .get(`/api/v1/rooms/${roomId}/messages`)
      .set(bearer(owner))
      .expect(200);
    expect(chatAfterCancel.body).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          id: otherDraft.messageId,
          type: 'RECEIPT',
          attachments: [{ fileId }],
          receipt: expect.objectContaining({
            id: otherDraft.id,
            status: 'CANCELLED',
          }),
        }),
      ]),
    );
  });
});

describe('Receipts without GEMINI_API_KEY (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let roomId: string;
  const owner = randomUUID();

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-receipts-nokey-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'receipts-nokey-e2e-only-secret');
    vi.stubEnv('GEMINI_API_KEY', '');

    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();

    app = module.createNestApplication();
    configureApp(app);
    await app.init();

    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values({
      id: owner,
      email: `${owner}@example.com`,
      displayName: 'NoKey Owner',
      passwordHash: 'unused',
    });
    const room = await request(app.getHttpServer())
      .post('/api/v1/rooms')
      .auth(jwt.sign({ sub: owner, role: 'USER' }), { type: 'bearer' })
      .send({ name: 'NoKey Room', maxMembers: 2 })
      .expect(201);
    roomId = (room.body as { id: string }).id;
  });

  afterAll(async () => {
    try {
      if (db && roomId) {
        await db.transaction(async (tx) => {
          await tx
            .delete(receiptScans)
            .where(eq(receiptScans.roomId, roomId));
          await tx
            .delete(messageAttachments)
            .where(eq(messageAttachments.roomId, roomId));
          await tx.delete(messages).where(eq(messages.roomId, roomId));
          await tx.delete(files).where(eq(files.uploaderUserId, owner));
          await tx.delete(roomFunds).where(eq(roomFunds.roomId, roomId));
          await tx
            .delete(memberBalances)
            .where(eq(memberBalances.roomId, roomId));
          await tx.delete(invites).where(eq(invites.roomId, roomId));
          await tx.delete(roomMembers).where(eq(roomMembers.roomId, roomId));
          await tx.delete(rooms).where(eq(rooms.id, roomId));
          await tx.delete(users).where(eq(users.id, owner));
        });
      }
    } finally {
      await app?.close();
      await rm(dir, { force: true, recursive: true });
      vi.unstubAllEnvs();
    }
  });

  it('boots cleanly with empty GEMINI_API_KEY and returns 422 on receipt scan without creating a draft', async () => {
    const auth = jwt.sign({ sub: owner, role: 'USER' });
    const uploaded = await request(app.getHttpServer())
      .post('/api/v1/files')
      .auth(auth, { type: 'bearer' })
      .field('roomId', roomId)
      .attach('file', png, 'receipt.png')
      .expect(201);
    const fileId = (uploaded.body as { id: string }).id;

    await request(app.getHttpServer())
      .post(`/api/v1/rooms/${roomId}/receipts`)
      .auth(auth, { type: 'bearer' })
      .send({ fileId })
      .expect(422)
      .expect(({ body }) => {
        expect(body).toMatchObject({ message: 'Receipt not readable' });
      });

    const scans = await db
      .select({ id: receiptScans.id })
      .from(receiptScans)
      .where(eq(receiptScans.roomId, roomId));
    expect(scans).toEqual([]);
  });
});
