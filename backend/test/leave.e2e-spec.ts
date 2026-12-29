import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, eq } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  assetLoans,
  assets,
  auditLogs,
  choreRotationMembers,
  chores,
  files,
  fundTxns,
  leaveRequests,
  memberBalances,
  messages,
  notifications,
  ownershipTransfers,
  payments,
  permissionLogs,
  recurringCharges,
  roomFunds,
  roomMembers,
  rooms,
  settlements,
  users,
} from '../src/database/schema/index.js';
import type {
  LeavePreviewDto,
  LeaveRequestDto,
} from '../src/modules/leave/leave.dto.js';
import { addDays } from '../src/modules/chores/rotation-schedule.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

describe('Leaving a room (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;

  // An owns every room; Bình joined before Chi.
  let an: string;
  let binh: string;
  let chi: string;
  let roomId: string;
  let anId: string;
  let binhId: string;
  let chiId: string;

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (rest: string) => `/api/v1/rooms/${roomId}/${rest}`;
  const get = (rest: string, user: string) =>
    http().get(path(rest)).auth(token(user), { type: 'bearer' });
  const post = (rest: string, user: string, body: object = {}) =>
    http().post(path(rest)).auth(token(user), { type: 'bearer' }).send(body);

  async function preview(user: string): Promise<LeavePreviewDto> {
    const { body } = await get('leave/preview', user).expect(200);
    return body as LeavePreviewDto;
  }
  async function toReview(user: string): Promise<LeaveRequestDto[]> {
    const { body } = await get('leave-requests', user).expect(200);
    return body as LeaveRequestDto[];
  }
  async function submit(
    user: string,
    body: object = {},
  ): Promise<LeaveRequestDto> {
    const response = await post('leave-requests', user, body).expect(201);
    return response.body as LeaveRequestDto;
  }
  const resolve = (
    action: 'approve' | 'reject' | 'cancel',
    id: string,
    user: string,
    body: object = {},
  ) => post(`leave-requests/${id}/${action}`, user, body);

  const setNet = (memberId: string, net: number) =>
    db
      .update(memberBalances)
      .set({ net })
      .where(eq(memberBalances.memberId, memberId));
  const memberRow = async (memberId: string) =>
    (
      await db.select().from(roomMembers).where(eq(roomMembers.id, memberId))
    )[0];
  const roomRow = async () =>
    (await db.select().from(rooms).where(eq(rooms.id, roomId)))[0];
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
  const setLocked = (userId: string, locked: boolean) =>
    db
      .update(users)
      .set({ status: locked ? 'LOCKED' : 'ACTIVE' })
      .where(eq(users.id, userId));

  async function uploadedFile(userId: string): Promise<string> {
    const [file] = await db
      .insert(files)
      .values({
        roomId,
        uploaderUserId: userId,
        storageKey: randomUUID(),
        mimeType: 'image/jpeg',
        sizeBytes: 10,
        sha256: randomUUID().replaceAll('-', '').padEnd(64, '0'),
      })
      .returning({ id: files.id });
    return file.id;
  }

  /** Puts confirmed contributions into the fund, on top of an earlier spend. */
  async function fillFund(balance: number, contributions: [string, number][]) {
    await db.insert(roomFunds).values({ roomId, balance });
    await db.insert(fundTxns).values(
      contributions.map(([memberId, amount]) => ({
        roomId,
        memberId,
        recordedByMemberId: anId,
        kind: 'CONTRIBUTE' as const,
        amount,
        periodMonth: '2026-11-01',
        status: 'CONFIRMED' as const,
        reviewedByMemberId: anId,
        resolvedAt: new Date(),
      })),
    );
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'leave-e2e-only-secret-key-12345678');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.init();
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
    const response = await http()
      .post('/api/v1/rooms')
      .auth(token(an), { type: 'bearer' })
      .send({ name: 'Phòng 302', maxMembers: 6 })
      .expect(201);
    const room = response.body as { id: string; membership: { id: string } };
    roomId = room.id;
    anId = room.membership.id;
    const added = await db
      .insert(roomMembers)
      .values([
        { roomId, userId: binh, joinedAt: new Date('2026-02-01') },
        { roomId, userId: chi, joinedAt: new Date('2026-03-01') },
      ])
      .returning({ id: roomMembers.id, userId: roomMembers.userId });
    binhId = added.find((row) => row.userId === binh)!.id;
    chiId = added.find((row) => row.userId === chi)!.id;
    await db.insert(memberBalances).values([
      { roomId, memberId: binhId },
      { roomId, memberId: chiId },
    ]);
  });

  afterAll(async () => {
    // Leaving writes append-only audit records, so the fixtures stay in the disposable database.
    try {
      await app?.close();
    } finally {
      vi.unstubAllEnvs();
    }
  });

  it('needs an active membership', async () => {
    await http().get(path('leave/preview')).expect(401);
    const outsider = randomUUID();
    await db.insert(users).values({
      id: outsider,
      displayName: 'Dũng',
      email: `${outsider}@example.com`,
      passwordHash: 'not-used-by-these-tests',
    });
    await get('leave/preview', outsider).expect(403);
    await post('leave-requests', outsider).expect(403);
  });

  it('summarises what a member has to settle', async () => {
    await setNet(chiId, -120_000);
    await setNet(anId, 120_000);
    await fillFund(250_000, [
      [anId, 400_000],
      [binhId, 200_000],
      [chiId, 200_000],
    ]);
    const before = await preview(chi);
    expect(before).toMatchObject({
      isOwner: false,
      willArchive: false,
      net: -120_000,
      expectedNet: -120_000,
      transfers: [
        {
          from: { memberId: chiId },
          to: { memberId: anId, displayName: 'An' },
          amount: 120_000,
        },
      ],
      fundRefund: 62_500,
      successors: [],
      blockers: ['BALANCE'],
      request: null,
    });
    await post('leave-requests', chi).expect(409);

    // A payment that waits for the receiver is enough to ask, not to be approved.
    const [payment] = await db
      .insert(payments)
      .values({
        roomId,
        fromMemberId: chiId,
        toMemberId: anId,
        amount: 120_000,
        proofFileId: await uploadedFile(chi),
      })
      .returning({ id: payments.id });
    expect(await preview(chi)).toMatchObject({
      expectedNet: 0,
      pendingPayments: 1,
      blockers: [],
    });
    const asked = await submit(chi, { note: '  Chuyển chỗ làm ' });
    expect(asked).toMatchObject({
      status: 'PENDING',
      note: 'Chuyển chỗ làm',
      successor: null,
      reviewer: { memberId: anId },
      blockers: ['BALANCE', 'PAYMENTS'],
      canReview: false,
    });
    await resolve('approve', asked.id, an).expect(409);
    expect((await memberRow(chiId)).status).toBe('ACTIVE');

    await http()
      .post(`/api/v1/payments/${payment.id}/confirm`)
      .auth(token(an), { type: 'bearer' })
      .expect(200);
    const { body } = await resolve('approve', asked.id, an).expect(200);
    expect(body).toMatchObject({ status: 'APPROVED', fundRefund: 62_500 });
  });

  it('lets the owner approve a member, who hands everything over', async () => {
    await fillFund(100_000, [
      [anId, 100_000],
      [chiId, 100_000],
    ]);
    const today = currentLocalDate();
    const rotationResponse = await post('rotations', an, {
      title: 'Đổ rác',
      cadence: 'DAILY',
      dueTime: '20:00',
      memberIds: [chiId, binhId],
      startDate: addDays(today, 1),
      interval: 1,
      priority: 'NORMAL',
    });
    expect(rotationResponse.status).toBe(201);
    const inTwoDays = new Date(Date.now() + 2 * 86_400_000);
    const [manual, done] = await db
      .insert(chores)
      .values([
        {
          roomId,
          assignedByMemberId: anId,
          assigneeMemberId: chiId,
          title: 'Lau bếp',
          dueAt: inTwoDays,
        },
        {
          roomId,
          assignedByMemberId: anId,
          assigneeMemberId: chiId,
          title: 'Rửa chén',
          dueAt: inTwoDays,
          status: 'DONE',
        },
      ])
      .returning({ id: chores.id });
    const [asset] = await db
      .insert(assets)
      .values({ roomId, name: 'Bàn ủi', ownerMemberId: chiId })
      .returning({ id: assets.id });
    const [charge] = await db
      .insert(recurringCharges)
      .values({
        roomId,
        name: 'Internet',
        amount: 200_000,
        cycle: 'MONTHLY',
        dueDay: 1,
        payerMemberId: chiId,
        createdByMemberId: anId,
        splitMode: 'EQUAL',
        startsOn: today,
      })
      .returning({ id: recurringCharges.id });

    expect(await preview(chi)).toMatchObject({
      ownAssets: ['Bàn ủi'],
      pausedCharges: ['Internet'],
      fundRefund: 50_000,
      blockers: [],
    });
    const asked = await submit(chi);
    expect(await inbox(an, 'leave.requested')).toHaveLength(1);
    await post('leave-requests', chi).expect(409);

    // Only the owner sees it and may decide.
    expect(await toReview(binh)).toEqual([]);
    expect(await toReview(chi)).toEqual([]);
    expect(await toReview(an)).toMatchObject([
      { id: asked.id, canReview: true, fundRefund: 50_000, blockers: [] },
    ]);
    await resolve('approve', asked.id, binh).expect(403);
    await resolve('approve', asked.id, chi).expect(403);
    await resolve('approve', randomUUID(), an).expect(404);

    const { body } = await resolve('approve', asked.id, an).expect(200);
    expect(body).toMatchObject({
      status: 'APPROVED',
      reviewer: { memberId: anId },
      fundRefund: 50_000,
      canReview: false,
    });
    await resolve('approve', asked.id, an).expect(409);
    await get('leave/preview', chi).expect(403);

    const left = await memberRow(chiId);
    expect(left.status).toBe('LEFT');
    expect(left.leftAt).not.toBeNull();
    expect((await roomRow()).ownerMemberId).toBe(anId);

    const queue = await db
      .select({ id: choreRotationMembers.memberId })
      .from(choreRotationMembers)
      .where(eq(choreRotationMembers.roomId, roomId));
    expect(queue).toEqual([{ id: binhId }]);
    const open = await db
      .select()
      .from(chores)
      .where(and(eq(chores.roomId, roomId), eq(chores.status, 'TODO')));
    expect(open.length).toBeGreaterThan(1);
    for (const chore of open)
      expect(chore.assigneeMemberId).toBe(
        chore.id === manual.id ? null : binhId,
      );
    const [finished] = await db
      .select()
      .from(chores)
      .where(eq(chores.id, done.id));
    expect(finished.assigneeMemberId).toBe(chiId);
    const [taken] = await db
      .select()
      .from(assets)
      .where(eq(assets.id, asset.id));
    expect(taken.archivedAt).not.toBeNull();
    const [paused] = await db
      .select()
      .from(recurringCharges)
      .where(eq(recurringCharges.id, charge.id));
    expect(paused.status).toBe('PAUSED');

    const [fund] = await db
      .select()
      .from(roomFunds)
      .where(eq(roomFunds.roomId, roomId));
    expect(fund.balance).toBe(50_000);
    const refunds = await db
      .select()
      .from(fundTxns)
      .where(eq(fundTxns.leaveRequestId, asked.id));
    expect(refunds).toMatchObject([
      { kind: 'REFUND', amount: 50_000, memberId: chiId, status: 'CONFIRMED' },
    ]);
    const [record] = await db
      .select()
      .from(settlements)
      .where(eq(settlements.leaveRequestId, asked.id));
    expect(record).toMatchObject({
      kind: 'LEAVE',
      createdByMemberId: anId,
      transfers: [],
    });
    expect(record.balances).toContainEqual({ memberId: chiId, net: 0 });

    const system = await db
      .select()
      .from(messages)
      .where(and(eq(messages.roomId, roomId), eq(messages.type, 'SYSTEM')));
    expect(system).toMatchObject([
      { content: 'Chi đã rời phòng.', senderMemberId: null },
    ]);
    const { body: chat } = await get('messages', binh).expect(200);
    expect(chat).toMatchObject([
      { type: 'SYSTEM', content: 'Chi đã rời phòng.', sender: null },
    ]);
    expect(await inbox(chi, 'leave.approved')).toHaveLength(1);
    expect(await inbox(binh, 'member.left')).toHaveLength(1);
    expect(await inbox(an, 'charge.paused')).toHaveLength(1);
    const audit = await db
      .select({ action: auditLogs.action })
      .from(auditLogs)
      .where(eq(auditLogs.entityId, asked.id))
      .orderBy(auditLogs.createdAt);
    expect(audit.map((row) => row.action)).toEqual([
      'leave_request.submitted',
      'leave_request.approved',
    ]);
  });

  it('lets the reviewer reject with a reason and the member withdraw', async () => {
    const first = await submit(chi);
    await resolve('reject', first.id, an, { rejectReason: '  ' }).expect(400);
    await resolve('reject', first.id, binh, { rejectReason: 'Không' }).expect(
      403,
    );
    await resolve('reject', first.id, an, {
      rejectReason: 'Chưa trả chìa khóa',
    }).expect(200);
    expect((await preview(chi)).request).toMatchObject({
      id: first.id,
      status: 'REJECTED',
      rejectReason: 'Chưa trả chìa khóa',
    });
    expect(await inbox(chi, 'leave.rejected')).toHaveLength(1);

    const second = await submit(chi);
    await resolve('cancel', second.id, an).expect(403);
    await resolve('cancel', second.id, chi).expect(200);
    await resolve('cancel', second.id, chi).expect(409);
    expect((await preview(chi)).request).toBeNull();
    expect(await inbox(an, 'leave.cancelled')).toHaveLength(1);
    expect((await memberRow(chiId)).status).toBe('ACTIVE');
  });

  it('makes the owner pick an eligible successor, who approves and takes over', async () => {
    expect(await preview(an)).toMatchObject({
      isOwner: true,
      successors: [
        { memberId: binhId, displayName: 'Bình', awayUntil: null },
        { memberId: chiId },
      ],
    });
    await post('leave-requests', an).expect(422);
    await post('leave-requests', an, { successorMemberId: anId }).expect(422);
    await post('leave-requests', an, {
      successorMemberId: randomUUID(),
    }).expect(422);
    await post('leave-requests', binh, { successorMemberId: chiId }).expect(
      422,
    );
    await setLocked(chi, true);
    await post('leave-requests', an, { successorMemberId: chiId }).expect(422);
    await setLocked(chi, false);

    const asked = await submit(an, { successorMemberId: chiId });
    expect(asked).toMatchObject({
      successor: { memberId: chiId },
      reviewer: { memberId: chiId },
    });
    expect(await toReview(chi)).toMatchObject([{ id: asked.id }]);
    await resolve('approve', asked.id, an).expect(403);
    await resolve('approve', asked.id, binh).expect(403);
    await resolve('approve', asked.id, chi).expect(200);

    expect((await roomRow()).ownerMemberId).toBe(chiId);
    expect(await memberRow(anId)).toMatchObject({
      status: 'LEFT',
      role: 'MEMBER',
    });
    const owner = await memberRow(chiId);
    expect(owner.role).toBe('OWNER');
    expect(owner.permissions).toContain('member.approve');
    expect(
      await db
        .select()
        .from(ownershipTransfers)
        .where(eq(ownershipTransfers.roomId, roomId)),
    ).toMatchObject([
      {
        fromMemberId: anId,
        toMemberId: chiId,
        reason: 'LEAVE',
        leaveRequestId: asked.id,
        initiatedByMemberId: null,
      },
    ]);
    expect(
      await db
        .select()
        .from(permissionLogs)
        .where(eq(permissionLogs.roomId, roomId)),
    ).toHaveLength(2);
    const [told] = await inbox(binh, 'member.left');
    expect(told.payload).toMatchObject({
      body: 'An đã rời phòng. Chi là chủ phòng mới.',
    });
  });

  it('moves the review when the chosen successor is removed or locked', async () => {
    const asked = await submit(an, { successorMemberId: chiId });
    await http()
      .delete(path(`members/${chiId}`))
      .auth(token(an), { type: 'bearer' })
      .expect(204);
    const [moved] = await db
      .select()
      .from(leaveRequests)
      .where(eq(leaveRequests.id, asked.id));
    expect(moved).toMatchObject({
      status: 'PENDING',
      successorMemberId: binhId,
    });
    expect(await inbox(binh, 'leave.requested')).toHaveLength(1);
    expect(await toReview(binh)).toMatchObject([
      { id: asked.id, successor: { memberId: binhId } },
    ]);

    // Nobody can act for the room while the only other account is locked.
    await setLocked(binh, true);
    expect(await preview(an)).toMatchObject({
      blockers: ['NO_SUCCESSOR'],
      request: { reviewer: null, blockers: ['NO_SUCCESSOR'] },
    });
    await resolve('approve', asked.id, an).expect(403);
  });

  it('drops the successor when ownership moves by hand', async () => {
    const asked = await submit(an, { successorMemberId: chiId });
    await post('owner', an, { memberId: binhId }).expect(200);
    expect(await toReview(chi)).toEqual([]);
    expect(await toReview(binh)).toMatchObject([
      { id: asked.id, successor: null, reviewer: { memberId: binhId } },
    ]);
    await resolve('approve', asked.id, binh).expect(200);
    expect((await roomRow()).ownerMemberId).toBe(binhId);
  });

  it('archives the room when the last member leaves with the whole fund', async () => {
    await fillFund(70_000, [[chiId, 70_000]]);
    await db
      .update(roomMembers)
      .set({ status: 'LEFT', leftAt: new Date() })
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.role, 'MEMBER')),
      );
    expect(await preview(an)).toMatchObject({
      willArchive: true,
      successors: [],
      fundRefund: 70_000,
      blockers: [],
    });
    const asked = await submit(an);
    expect(asked).toMatchObject({ willArchive: true, canReview: true });
    await resolve('approve', asked.id, an).expect(200);
    expect(await roomRow()).toMatchObject({
      status: 'ARCHIVED',
      ownerMemberId: null,
    });
    expect((await memberRow(anId)).status).toBe('LEFT');
    const [fund] = await db
      .select()
      .from(roomFunds)
      .where(eq(roomFunds.roomId, roomId));
    expect(fund.balance).toBe(0);
  });

  it('waits until borrowed things are returned', async () => {
    const [asset] = await db
      .insert(assets)
      .values({ roomId, name: 'Máy sấy tóc', ownerMemberId: binhId })
      .returning({ id: assets.id });
    const [loan] = await db
      .insert(assetLoans)
      .values({
        roomId,
        assetId: asset.id,
        borrowerMemberId: chiId,
        decidedByMemberId: binhId,
        status: 'BORROWED',
        requestedAt: new Date(Date.now() - 60_000),
        decidedAt: new Date(),
        dueOn: currentLocalDate(),
      })
      .returning({ id: assetLoans.id });
    expect(await preview(chi)).toMatchObject({
      loans: [{ loanId: loan.id, borrowed: true, otherName: 'Bình' }],
      blockers: ['LOANS'],
    });
    expect(await preview(binh)).toMatchObject({
      loans: [{ loanId: loan.id, borrowed: false, otherName: 'Chi' }],
      blockers: ['LOANS'],
    });
    await post('leave-requests', chi).expect(409);
    await http()
      .delete(path(`members/${chiId}`))
      .auth(token(an), { type: 'bearer' })
      .expect(409);
    await db.delete(assetLoans).where(eq(assetLoans.id, loan.id));
    await submit(chi);
  });

  it('approves only once when two approvals race', async () => {
    await fillFund(90_000, [
      [anId, 30_000],
      [binhId, 30_000],
      [chiId, 30_000],
    ]);
    const asked = await submit(chi);
    const results = await Promise.all([
      resolve('approve', asked.id, an),
      resolve('approve', asked.id, an),
    ]);
    expect(new Set(results.map((r) => r.status))).toEqual(new Set([200, 409]));
    const [fund] = await db
      .select()
      .from(roomFunds)
      .where(eq(roomFunds.roomId, roomId));
    expect(fund.balance).toBe(60_000);
  });
});
