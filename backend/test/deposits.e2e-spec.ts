import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, eq } from 'drizzle-orm';
import { io } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenses,
  files,
  leaveRequests,
  memberBalances,
  notifications,
  roomDeposits,
  roomMembers,
  users,
} from '../src/database/schema/index.js';
import type { RoomDepositsDto } from '../src/modules/deposits/deposits.dto.js';
import type {
  LeavePreviewDto,
  LeaveRequestDto,
} from '../src/modules/leave/leave.dto.js';

describe('Room deposit (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;

  // An owns the room, Bình lives there, Chi asks to join.
  let an: string;
  let binh: string;
  let chi: string;
  let roomId: string;
  let anId: string;
  let binhId: string;

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const send = (
    method: 'get' | 'post' | 'put' | 'patch',
    rest: string,
    user: string,
    body: object = {},
  ) =>
    http()
      [method](`/api/v1/rooms/${roomId}/${rest}`)
      .auth(token(user), { type: 'bearer' })
      .send(method === 'get' ? undefined : body);

  async function ok(...args: Parameters<typeof send>) {
    const { body } = await send(...args).expect(200);
    return body as RoomDepositsDto;
  }
  const row = (page: RoomDepositsDto, memberId: string) =>
    page.members.find((member) => member.memberId === memberId)!;
  const stored = async (memberId: string) =>
    (
      await db
        .select()
        .from(roomDeposits)
        .where(eq(roomDeposits.memberId, memberId))
    )[0];
  const inbox = (userId: string, type: string) =>
    db
      .select()
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.userId, userId),
          eq(notifications.type, type),
        ),
      );

  async function uploadedFile(room = roomId): Promise<string> {
    const [file] = await db
      .insert(files)
      .values({
        roomId: room,
        uploaderUserId: binh,
        storageKey: randomUUID(),
        mimeType: 'image/jpeg',
        sizeBytes: 10,
        sha256: randomUUID().replaceAll('-', '').padEnd(64, '0'),
      })
      .returning({ id: files.id });
    return file.id;
  }

  async function createRoom(owner: string) {
    const { body } = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name: 'Phòng 302', maxMembers: 6 })
      .expect(201);
    return body as { id: string; membership: { id: string } };
  }

  /** Chi asks to join and An approves. Returns Chi's membership id. */
  async function chiJoins(): Promise<string> {
    const invite = await send('post', 'invites', an).expect(201);
    const { code } = invite.body as { code: string };
    const asked = await http()
      .post(`/api/v1/invites/${code}/join`)
      .auth(token(chi), { type: 'bearer' })
      .send({ source: 'CODE' });
    expect(asked.status).toBeLessThan(300);
    const { id } = asked.body as { id: string };
    const approved = await send('post', `join-requests/${id}/approve`, an);
    expect(approved.status).toBeLessThan(300);
    const [member] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, chi)));
    return member.id;
  }

  /** Bình pays 1.500.000 and An confirms it. */
  async function binhPaid() {
    await ok('put', `deposits/${binhId}`, an, { amount: 1_500_000 });
    await ok('post', 'deposits/me/submit', binh, {
      amount: 1_500_000,
      proofFileId: await uploadedFile(),
    });
    await ok('post', `deposits/${binhId}/confirm`, an);
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'deposits-e2e-only-secret-key-123456');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
  });

  beforeEach(async () => {
    [an, binh, chi] = [randomUUID(), randomUUID(), randomUUID()];
    await db.insert(users).values(
      [an, binh, chi].map((id, index) => ({
        id,
        displayName: ['An', 'Bình', 'Chi'][index],
        email: `${id}@example.com`,
        passwordHash: 'not-used-by-these-tests',
      })),
    );
    const room = await createRoom(an);
    roomId = room.id;
    anId = room.membership.id;
    const [added] = await db
      .insert(roomMembers)
      .values({ roomId, userId: binh, joinedAt: new Date('2026-02-01') })
      .returning({ id: roomMembers.id });
    binhId = added.id;
    await db.insert(memberBalances).values({ roomId, memberId: binhId });
  });

  afterAll(async () => {
    try {
      await app?.close();
    } finally {
      vi.unstubAllEnvs();
    }
  });

  it('lists every member, and only the owner manages', async () => {
    const mine = await ok('get', 'deposits', an);
    expect(mine).toMatchObject({
      defaultAmount: 0,
      myMemberId: anId,
      canManage: true,
      ownerMemberId: anId,
    });
    expect(
      mine.members.map((m) => [m.displayName, m.amount, m.status]),
    ).toEqual([
      ['An', 0, null],
      ['Bình', 0, null],
    ]);
    expect(row(mine, binhId)).toMatchObject({
      canEdit: true,
      canReview: false,
    });

    const theirs = await ok('get', 'deposits', binh);
    expect(theirs.canManage).toBe(false);
    expect(theirs.members.some((m) => m.canEdit || m.canReview)).toBe(false);

    await send('get', 'deposits', chi).expect(403);
    await send('patch', 'deposits', binh, { defaultAmount: 1 }).expect(403);
    await send('put', `deposits/${binhId}`, binh, { amount: 1 }).expect(403);
    await send('post', `deposits/${binhId}/confirm`, binh).expect(403);
    await send('post', `deposits/${binhId}/reject`, binh, {
      reason: 'x',
    }).expect(403);
  });

  it('asks a new member for the default deposit', async () => {
    await ok('patch', 'deposits', an, { defaultAmount: 1_500_000 });
    // People who already live there are not asked.
    expect(await stored(binhId)).toBeUndefined();

    const chiId = await chiJoins();
    expect(await stored(chiId)).toMatchObject({
      amount: 1_500_000,
      status: 'UNPAID',
    });
    const [notice] = await inbox(chi, 'deposit.requested');
    expect(notice.payload).toMatchObject({
      category: 'room',
      body: expect.stringContaining('1.500.000') as string,
    });

    // A later default leaves what was already asked alone.
    await ok('patch', 'deposits', an, { defaultAmount: 2_000_000 });
    expect((await stored(chiId)).amount).toBe(1_500_000);
  });

  it('asks a new member for nothing without a default', async () => {
    const chiId = await chiJoins();
    expect(await stored(chiId)).toBeUndefined();
    expect(await inbox(chi, 'deposit.requested')).toHaveLength(0);
  });

  it('goes from asked to rejected to paid, away from the shared money', async () => {
    await ok('put', `deposits/${binhId}`, an, { amount: 1_500_000 });
    expect(await inbox(binh, 'deposit.requested')).toHaveLength(1);
    // Saving the same amount again does not ask twice.
    await ok('put', `deposits/${binhId}`, an, { amount: 1_500_000 });
    expect(await inbox(binh, 'deposit.requested')).toHaveLength(1);

    const proofFileId = await uploadedFile();
    await send('post', 'deposits/me/submit', binh, {
      amount: 1_000_000,
      proofFileId,
    }).expect(409);
    const sent = await ok('post', 'deposits/me/submit', binh, {
      amount: 1_500_000,
      proofFileId,
    });
    expect(row(sent, binhId)).toMatchObject({ status: 'PENDING', proofFileId });
    expect(await inbox(an, 'deposit.submitted')).toHaveLength(1);
    await send('post', 'deposits/me/submit', binh, {
      amount: 1_500_000,
      proofFileId,
    }).expect(409);
    await send('put', `deposits/${binhId}`, an, { amount: 5 }).expect(409);

    await send('post', `deposits/${binhId}/reject`, an, {
      reason: '  ',
    }).expect(400);
    const rejected = await ok('post', `deposits/${binhId}/reject`, an, {
      reason: 'Chưa nhận được tiền',
    });
    expect(row(rejected, binhId)).toMatchObject({
      status: 'UNPAID',
      proofFileId: null,
      rejectReason: 'Chưa nhận được tiền',
    });
    expect(await inbox(binh, 'deposit.rejected')).toHaveLength(1);

    await ok('post', 'deposits/me/submit', binh, {
      amount: 1_500_000,
      proofFileId,
    });
    const paid = await ok('post', `deposits/${binhId}/confirm`, an);
    expect(row(paid, binhId)).toMatchObject({
      status: 'PAID',
      rejectReason: null,
      canEdit: false,
      canReview: false,
    });
    expect(row(paid, binhId).paidAt).not.toBeNull();
    expect(await inbox(binh, 'deposit.confirmed')).toHaveLength(1);
    await send('post', `deposits/${binhId}/confirm`, an).expect(409);
    // Proven money is locked.
    await send('put', `deposits/${binhId}`, an, { amount: 5 }).expect(409);

    expect(await db.$count(expenses, eq(expenses.roomId, roomId))).toBe(0);
    const nets = await db
      .select({ net: memberBalances.net })
      .from(memberBalances)
      .where(eq(memberBalances.roomId, roomId));
    expect(nets.every(({ net }) => net === 0)).toBe(true);
  });

  it('lets the member take back a wrong photo', async () => {
    await ok('put', `deposits/${binhId}`, an, { amount: 500_000 });
    await send('post', 'deposits/me/withdraw', binh).expect(409);
    await ok('post', 'deposits/me/submit', binh, {
      amount: 500_000,
      proofFileId: await uploadedFile(),
    });
    const back = await ok('post', 'deposits/me/withdraw', binh);
    expect(row(back, binhId)).toMatchObject({
      status: 'UNPAID',
      proofFileId: null,
    });
    await send('post', `deposits/${binhId}/confirm`, an).expect(409);
  });

  it('records, corrects and exempts deposits paid outside the app', async () => {
    await send('put', `deposits/${binhId}`, an, {
      amount: 0,
      paid: true,
    }).expect(400);
    const recorded = await ok('put', `deposits/${binhId}`, an, {
      amount: 1_000_000,
      paid: true,
    });
    expect(row(recorded, binhId)).toMatchObject({
      status: 'PAID',
      canEdit: true,
    });
    expect(await inbox(binh, 'deposit.requested')).toHaveLength(0);
    expect(await inbox(binh, 'deposit.confirmed')).toHaveLength(1);

    const corrected = await ok('put', `deposits/${binhId}`, an, {
      amount: 1_200_000,
    });
    expect(row(corrected, binhId)).toMatchObject({
      amount: 1_200_000,
      status: 'UNPAID',
      paidAt: null,
    });
    await ok('put', `deposits/${binhId}`, an, { amount: 0 });
    expect(await stored(binhId)).toBeUndefined();
    await send('post', 'deposits/me/submit', binh, {
      amount: 1,
      proofFileId: await uploadedFile(),
    }).expect(404);

    // The owner has a deposit too, without telling themselves about it.
    const own = await ok('put', `deposits/${anId}`, an, {
      amount: 1_000_000,
      paid: true,
    });
    expect(row(own, anId).status).toBe('PAID');
    expect(await inbox(an, 'deposit.confirmed')).toHaveLength(0);
  });

  it('checks the member, the amount and the file', async () => {
    await send('put', `deposits/${randomUUID()}`, an, { amount: 5 }).expect(
      404,
    );
    await send('put', `deposits/${binhId}`, an, { amount: -1 }).expect(400);
    await send('put', `deposits/${binhId}`, an, { amount: 1.5 }).expect(400);
    await ok('put', `deposits/${binhId}`, an, { amount: 5 });
    const elsewhere = await createRoom(chi);
    await send('post', 'deposits/me/submit', binh, {
      amount: 5,
      proofFileId: await uploadedFile(elsewhere.id),
    }).expect(422);
  });

  it('reminds a leaving member of the deposit without blocking them', async () => {
    await binhPaid();
    const preview = await send('get', 'leave/preview', binh).expect(200);
    expect(preview.body as LeavePreviewDto).toMatchObject({
      paidDeposit: 1_500_000,
      blockers: [],
    });

    const asked = await send('post', 'leave-requests', binh, {
      depositReturned: false,
    }).expect(201);
    const leave = asked.body as LeaveRequestDto;
    expect(leave).toMatchObject({
      paidDeposit: 1_500_000,
      depositReturned: false,
    });
    const queue = await send('get', 'leave-requests', an).expect(200);
    expect((queue.body as LeaveRequestDto[])[0]).toMatchObject({
      paidDeposit: 1_500_000,
      depositReturned: false,
    });

    await send('post', `leave-requests/${leave.id}/approve`, an).expect(200);
    // Both the money and the answer stay on record.
    expect((await stored(binhId)).status).toBe('PAID');
    const [kept] = await db
      .select()
      .from(leaveRequests)
      .where(eq(leaveRequests.id, leave.id));
    expect(kept.depositReturned).toBe(false);
    expect((await ok('get', 'deposits', an)).members).toHaveLength(1);
  });

  it('refreshes an open deposit screen when members come and go', async () => {
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: token(an) },
      autoConnect: false,
      forceNew: true,
      reconnection: false,
    });
    const nextChange = () =>
      new Promise<unknown>((resolve, reject) => {
        const timer = setTimeout(
          () => reject(new Error('Missing deposit:changed')),
          2000,
        );
        socket.once('deposit:changed', (payload: unknown) => {
          clearTimeout(timer);
          resolve(payload);
        });
      });
    try {
      await new Promise<void>((resolve, reject) => {
        socket.once('connect', resolve).once('connect_error', reject).connect();
      });
      await expect(
        socket.timeout(2000).emitWithAck('room:join', { roomId }),
      ).resolves.toEqual({ ok: true });

      const joined = nextChange();
      const chiId = await chiJoins();
      await expect(joined).resolves.toEqual({ roomId });

      const removed = nextChange();
      await http()
        .delete(`/api/v1/rooms/${roomId}/members/${chiId}`)
        .auth(token(an), { type: 'bearer' })
        .expect(204);
      await expect(removed).resolves.toEqual({ roomId });
    } finally {
      socket.disconnect();
    }
  });

  it('drops an unpaid deposit when the member leaves', async () => {
    await ok('put', `deposits/${binhId}`, an, { amount: 1_500_000 });
    const preview = await send('get', 'leave/preview', binh).expect(200);
    expect((preview.body as LeavePreviewDto).paidDeposit).toBe(0);
    const asked = await send('post', 'leave-requests', binh, {
      depositReturned: true,
    }).expect(201);
    const leave = asked.body as LeaveRequestDto;
    // There was nothing to get back.
    expect(leave.depositReturned).toBeNull();
    await send('post', `leave-requests/${leave.id}/approve`, an).expect(200);
    expect((await stored(binhId)).status).toBe('CANCELLED');
  });

  it('lets the next owner review what is still open', async () => {
    await ok('put', `deposits/${anId}`, an, { amount: 700_000 });
    const chiId = await chiJoins();
    await ok('put', `deposits/${chiId}`, an, { amount: 900_000 });
    await ok('post', 'deposits/me/submit', chi, {
      amount: 900_000,
      proofFileId: await uploadedFile(),
    });
    const handover = await send('post', 'owner', an, {
      memberId: binhId,
    });
    expect(handover.status).toBeLessThan(300);
    await send('post', `deposits/${chiId}/confirm`, an).expect(403);
    const page = await ok('post', `deposits/${chiId}/confirm`, binh);
    expect(page.ownerMemberId).toBe(binhId);
    expect(row(page, chiId).status).toBe('PAID');
    expect(row(page, anId)).toMatchObject({ amount: 700_000, canEdit: true });
  });
});
