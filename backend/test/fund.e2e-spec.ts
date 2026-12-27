import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, eq, inArray } from 'drizzle-orm';
import { io, type Socket } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  files,
  fundTxns,
  invites,
  memberBalances,
  notifications,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import type {
  FundDto,
  FundTransactionDto,
} from '../src/modules/fund/fund.dto.js';
import { currentLocalMonth } from '../src/modules/stays/stay-days.js';

describe('F18 shared fund (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let baseUrl: string;
  let roomId: string;
  let otherRoomId: string;
  let receipt: string;
  let foreignReceipt: string;

  const owner = randomUUID();
  const approver = randomUUID(); // payment.approve only
  const treasurer = randomUUID(); // fund.manage only
  const plain = randomUUID();
  const stranger = randomUUID();
  const people = [owner, approver, treasurer, plain, stranger];
  const memberIds: Record<string, string> = {};
  const month = currentLocalMonth();

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const call = (
    method: 'get' | 'post' | 'patch' | 'delete',
    user: string,
    path = '',
    room = roomId,
  ) =>
    request(app.getHttpServer())
      [method](`/api/v1/rooms/${room}${path}`)
      .auth(token(user), { type: 'bearer' });
  const record = (user: string, body: object) =>
    call('post', user, '/fund/transactions').send(body);
  const contribute = async (user: string, amount: number, extra = {}) => {
    const { body } = await record(user, {
      kind: 'CONTRIBUTE',
      amount,
      ...extra,
    }).expect(201);
    return body as FundTransactionDto;
  };
  const act = (user: string, id: string, verb: string) =>
    call('post', user, `/fund/transactions/${id}/${verb}`);
  const fund = async (user = owner, query = '') =>
    (await call('get', user, `/fund${query}`).expect(200)).body as FundDto;
  const typesFor = async (userId: string) =>
    (
      await db
        .select({ type: notifications.type })
        .from(notifications)
        .where(
          and(
            eq(notifications.userId, userId),
            eq(notifications.roomId, roomId),
          ),
        )
    ).map((row) => row.type);

  async function createRoom(user: string) {
    const { body } = await request(app.getHttpServer())
      .post('/api/v1/rooms')
      .auth(token(user), { type: 'bearer' })
      .send({ name: 'Phòng quỹ E2E', maxMembers: 6 })
      .expect(201);
    return (body as { id: string }).id;
  }

  async function addFile(room: string, uploaderUserId: string) {
    const [row] = await db
      .insert(files)
      .values({
        roomId: room,
        uploaderUserId,
        storageKey: `e2e/${randomUUID()}`,
        mimeType: 'image/jpeg',
        sizeBytes: 10,
        sha256: '0'.repeat(64),
      })
      .returning({ id: files.id });
    return row.id;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'fund-e2e-only-secret-key-1234567');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    baseUrl = await app.getUrl();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, i) => ({
        id,
        displayName: ['An', 'Bình', 'Chi', 'Dũng', 'Khách'][i],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );
  });

  // Every test starts with an unused fund.
  beforeEach(async () => {
    roomId = await createRoom(owner);
    otherRoomId = await createRoom(stranger);
    const [row] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    memberIds[owner] = row.id;
    for (const [userId, permissions] of [
      [approver, ['payment.approve']],
      [treasurer, ['fund.manage']],
      [plain, []],
    ] as [string, string[]][]) {
      const [member] = await db
        .insert(roomMembers)
        .values({ roomId, userId, permissions })
        .returning({ id: roomMembers.id });
      await db.insert(memberBalances).values({ roomId, memberId: member.id });
      memberIds[userId] = member.id;
    }
    receipt = await addFile(roomId, owner);
    foreignReceipt = await addFile(otherRoomId, stranger);
  });

  afterEach(async () => {
    const ids = [roomId, otherRoomId];
    await db.transaction(async (tx) => {
      await tx.delete(notifications).where(inArray(notifications.roomId, ids));
      await tx.delete(fundTxns).where(inArray(fundTxns.roomId, ids));
      await tx.delete(roomFunds).where(inArray(roomFunds.roomId, ids));
      await tx.delete(files).where(inArray(files.roomId, ids));
      await tx
        .delete(memberBalances)
        .where(inArray(memberBalances.roomId, ids));
      await tx.delete(invites).where(inArray(invites.roomId, ids));
      await tx.delete(roomMembers).where(inArray(roomMembers.roomId, ids));
      await tx.delete(rooms).where(inArray(rooms.id, ids));
    });
  });

  afterAll(async () => {
    try {
      if (db) await db.delete(users).where(inArray(users.id, people));
    } finally {
      await app?.close();
      vi.unstubAllEnvs();
    }
  });

  it('starts empty and shows who may do what', async () => {
    const mine = await fund(plain);
    expect(mine).toMatchObject({
      balance: 0,
      monthlyContribution: 0,
      month,
      myMemberId: memberIds[plain],
      pendingCount: 0,
      canManage: false,
      canApprove: false,
    });
    expect(mine.members.map((m) => [m.displayName, m.managesFund])).toEqual([
      ['An', true],
      ['Bình', false],
      ['Chi', true],
      ['Dũng', false],
    ]);
    expect(await fund(owner)).toMatchObject({
      canManage: true,
      canApprove: true,
    });
    await call('get', stranger, '/fund').expect(403);
    await call('get', owner, '/fund?month=2026-13').expect(400);
  });

  it('sets the monthly target with fund.manage only', async () => {
    await call('patch', plain, '/fund')
      .send({ monthlyContribution: 100_000 })
      .expect(403);
    await call('patch', approver, '/fund')
      .send({ monthlyContribution: 100_000 })
      .expect(403);
    for (const monthlyContribution of [-1, 1.5, '100000', null]) {
      await call('patch', treasurer, '/fund')
        .send({ monthlyContribution })
        .expect(400);
    }
    const { body } = await call('patch', treasurer, '/fund')
      .send({ monthlyContribution: 100_000 })
      .expect(200);
    expect(body).toMatchObject({ monthlyContribution: 100_000, balance: 0 });
    expect(await typesFor(plain)).toEqual(['fund.target']);
    expect(await typesFor(treasurer)).toEqual([]);
  });

  it('keeps a member contribution pending until someone else confirms it', async () => {
    await call('patch', owner, '/fund')
      .send({ monthlyContribution: 100_000 })
      .expect(200);
    const entry = await contribute(plain, 100_000, { fileId: receipt });
    expect(entry).toMatchObject({
      kind: 'CONTRIBUTE',
      status: 'PENDING',
      periodMonth: month,
      fileId: receipt,
      resolvedBy: null,
      canReview: false,
      canCancel: true,
    });
    let state = await fund();
    expect(state).toMatchObject({ balance: 0, pendingCount: 1 });
    expect(
      state.members.find((m) => m.memberId === memberIds[plain]),
    ).toMatchObject({ contributed: 0, pending: 100_000, status: 'PENDING' });
    expect(await typesFor(approver)).toContain('fund.pending');
    expect(await typesFor(treasurer)).not.toContain('fund.pending');

    await act(plain, entry.id, 'confirm').expect(403);
    await act(treasurer, entry.id, 'confirm').expect(403);
    const { body } = await act(approver, entry.id, 'confirm').expect(200);
    expect(body).toMatchObject({
      status: 'CONFIRMED',
      resolvedBy: { memberId: memberIds[approver] },
      canReview: false,
    });
    state = await fund();
    expect(state).toMatchObject({ balance: 100_000, pendingCount: 0 });
    expect(
      state.members.find((m) => m.memberId === memberIds[plain]),
    ).toMatchObject({ contributed: 100_000, pending: 0, status: 'PAID' });
    expect(await typesFor(plain)).toContain('fund.confirmed');

    await act(approver, entry.id, 'confirm').expect(409);
    await act(approver, entry.id, 'reject').expect(409);
    await act(plain, entry.id, 'cancel').expect(409);
    expect((await fund()).balance).toBe(100_000);
  });

  it('does not let an approver confirm their own contribution', async () => {
    const entry = await contribute(approver, 50_000);
    expect(entry).toMatchObject({ status: 'PENDING', canReview: false });
    await act(approver, entry.id, 'confirm').expect(403);
    await act(owner, entry.id, 'confirm').expect(200);
    expect((await fund()).balance).toBe(50_000);
  });

  it('rejects and cancels without touching the balance', async () => {
    const rejected = await contribute(plain, 70_000);
    await act(owner, rejected.id, 'reject').expect(200);
    expect(await typesFor(plain)).toContain('fund.rejected');

    const cancelled = await contribute(plain, 80_000);
    await act(owner, cancelled.id, 'cancel').expect(403);
    await act(plain, cancelled.id, 'cancel').expect(200);
    await act(owner, cancelled.id, 'confirm').expect(409);

    const state = await fund();
    expect(state).toMatchObject({ balance: 0, pendingCount: 0 });
    expect(
      state.members.find((m) => m.memberId === memberIds[plain])?.status,
    ).toBe('UNPAID');
  });

  it('records entries of a fund manager at once', async () => {
    expect(await contribute(treasurer, 100_000)).toMatchObject({
      status: 'CONFIRMED',
      member: { memberId: memberIds[treasurer] },
      resolvedBy: { memberId: memberIds[treasurer] },
    });
    expect(
      await contribute(treasurer, 60_000, {
        memberId: memberIds[plain],
        periodMonth: '2026-11',
      }),
    ).toMatchObject({
      status: 'CONFIRMED',
      periodMonth: '2026-11',
      member: { memberId: memberIds[plain] },
      recordedBy: { memberId: memberIds[treasurer] },
    });
    const { body } = await record(treasurer, {
      kind: 'SPEND',
      amount: 45_000,
      reason: '  Mua bóng đèn WC ',
      fileId: receipt,
      memberId: memberIds[plain],
    }).expect(201);
    expect(body).toMatchObject({
      kind: 'SPEND',
      status: 'CONFIRMED',
      reason: 'Mua bóng đèn WC',
      periodMonth: null,
      member: { memberId: memberIds[plain] },
    });
    expect((await fund()).balance).toBe(115_000);
    expect(await typesFor(owner)).toContain('fund.spent');

    const november = await fund(owner, '?month=2026-11');
    expect(november.members.map((m) => [m.displayName, m.contributed])).toEqual(
      [
        ['An', 0],
        ['Bình', 0],
        ['Chi', 0],
        ['Dũng', 60_000],
      ],
    );
    // The fund is separate from what members owe each other.
    const balances = await db
      .select({ net: memberBalances.net })
      .from(memberBalances)
      .where(eq(memberBalances.roomId, roomId));
    expect(balances.every((row) => row.net === 0)).toBe(true);
  });

  it('validates entries and who may record them', async () => {
    const spend = {
      kind: 'SPEND',
      amount: 1_000,
      reason: 'Mua đồ',
      fileId: receipt,
    };
    for (const body of [
      { kind: 'CONTRIBUTE', amount: 0 },
      { kind: 'CONTRIBUTE', amount: 10.5 },
      { kind: 'CONTRIBUTE', amount: 1_000, periodMonth: '2026-00' },
      { kind: 'REFUND', amount: 1_000 },
      { ...spend, reason: '   ' },
      { ...spend, reason: undefined },
      { ...spend, fileId: undefined },
    ]) {
      await record(owner, body).expect(400);
    }
    await record(plain, spend).expect(403);
    await record(approver, spend).expect(403);
    await record(plain, {
      kind: 'CONTRIBUTE',
      amount: 1_000,
      memberId: memberIds[owner],
    }).expect(403);
    await record(owner, { ...spend, fileId: foreignReceipt }).expect(422);
    await record(owner, {
      kind: 'CONTRIBUTE',
      amount: 1_000,
      memberId: randomUUID(),
    }).expect(422);
    await record(owner, spend).expect(409);
    expect(await fund()).toMatchObject({ balance: 0, pendingCount: 0 });
    expect(await db.$count(fundTxns, eq(fundTxns.roomId, roomId))).toBe(0);
  });

  it('never overspends or confirms twice under concurrent requests', async () => {
    await contribute(owner, 100_000);
    const spends = await Promise.all(
      Array.from({ length: 5 }, () =>
        record(owner, {
          kind: 'SPEND',
          amount: 40_000,
          reason: 'Mua đồ',
          fileId: receipt,
        }),
      ),
    );
    expect(spends.map((r) => r.status).toSorted((a, b) => a - b)).toEqual([
      201, 201, 409, 409, 409,
    ]);
    expect((await fund()).balance).toBe(20_000);

    const entry = await contribute(plain, 30_000);
    const confirms = await Promise.all([
      act(owner, entry.id, 'confirm'),
      act(approver, entry.id, 'confirm'),
    ]);
    expect(confirms.map((r) => r.status).toSorted((a, b) => a - b)).toEqual([
      200, 409,
    ]);
    expect((await fund()).balance).toBe(50_000);
  });

  it('pages and filters the history, newest first', async () => {
    const first = await contribute(owner, 10_000);
    const second = await contribute(plain, 20_000);
    const third = await contribute(owner, 30_000);
    const page = await call('get', plain, '/fund/transactions?limit=2').expect(
      200,
    );
    expect(page.body.items.map((t: FundTransactionDto) => t.id)).toEqual([
      third.id,
      second.id,
    ]);
    const rest = await call(
      'get',
      plain,
      `/fund/transactions?limit=2&cursor=${page.body.nextCursor as string}`,
    ).expect(200);
    expect(rest.body.items.map((t: FundTransactionDto) => t.id)).toEqual([
      first.id,
    ]);
    expect(rest.body.nextCursor).toBeNull();
    const pending = await call(
      'get',
      approver,
      '/fund/transactions?status=PENDING&kind=CONTRIBUTE',
    ).expect(200);
    expect(pending.body.items).toMatchObject([
      { id: second.id, canReview: true, canCancel: false },
    ]);
    await call('get', plain, '/fund/transactions?kind=OTHER').expect(400);
    await call('get', stranger, '/fund/transactions').expect(403);
  });

  it('hides entries of another room', async () => {
    const entry = await contribute(plain, 20_000);
    await call(
      'post',
      stranger,
      `/fund/transactions/${entry.id}/confirm`,
      otherRoomId,
    ).expect(404);
    expect((await fund()).pendingCount).toBe(1);
  });

  it('keeps a member with a pending contribution from being removed', async () => {
    const entry = await contribute(plain, 20_000);
    await call('delete', owner, `/members/${memberIds[plain]}`).expect(409);
    await act(owner, entry.id, 'confirm').expect(200);
    await call('delete', owner, `/members/${memberIds[plain]}`).expect(204);
    // Their contribution stays in the balance and the history.
    const state = await fund();
    expect(state.balance).toBe(20_000);
    expect(state.members).toHaveLength(3);
    const { body } = await call('get', owner, '/fund/transactions').expect(200);
    expect(body.items).toMatchObject([{ member: { displayName: 'Dũng' } }]);
  });

  it('tells connected members that the fund changed', async () => {
    const socket: Socket = io(`${baseUrl}/chat`, {
      auth: { token: token(plain) },
      transports: ['websocket'],
    });
    try {
      await new Promise<void>((resolve, reject) => {
        socket.on('connect', () =>
          socket.emit('room:join', { roomId }, (ack: { ok?: boolean }) =>
            ack?.ok ? resolve() : reject(new Error('room:join failed')),
          ),
        );
        socket.on('connect_error', reject);
      });
      const changed = new Promise((resolve) =>
        socket.once('fund:changed', resolve),
      );
      await contribute(owner, 10_000);
      expect(await changed).toEqual({ roomId });
    } finally {
      socket.disconnect();
    }
  });
});
