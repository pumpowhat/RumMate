import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { eq, inArray } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenses,
  expenseSplits,
  files,
  fundTxns,
  invites,
  memberBalances,
  notifications,
  payments,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import type { ExpenseCategory } from '../src/modules/expenses/dto/expense.dto.js';
import {
  currentLocalDate,
  monthRange,
} from '../src/modules/stays/stay-days.js';

interface SummaryResponse {
  period: 'WEEK' | 'MONTH' | 'YEAR';
  from: string;
  to: string;
  total: number;
  previousTotal: number;
  changePercent: number | null;
  byCategory: { category: ExpenseCategory; amount: number }[];
  byMember: {
    member: {
      memberId: string;
      displayName: string;
      avatarUrl: string | null;
      active: boolean;
    };
    paid: number;
    share: number;
  }[];
  trend: { from: string; to: string; total: number }[];
}

describe('F19 financial reports (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let roomId: string;
  let otherRoomId: string;

  const owner = randomUUID();
  const memberB = randomUUID();
  const departed = randomUUID();
  const stranger = randomUUID();
  const people = [owner, memberB, departed, stranger];
  const memberIds: Record<string, string> = {};

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });

  const getSummary = (user: string, query = '', room = roomId) =>
    request(app.getHttpServer())
      .get(`/api/v1/rooms/${room}/reports/summary${query}`)
      .auth(token(user), { type: 'bearer' });

  async function createRoom(user: string, name: string) {
    const { body } = await request(app.getHttpServer())
      .post('/api/v1/rooms')
      .auth(token(user), { type: 'bearer' })
      .send({ name, maxMembers: 6 })
      .expect(201);
    return (body as { id: string }).id;
  }

  async function insertExpense(opts: {
    room?: string;
    payerMemberId: string;
    title: string;
    amount: number;
    category: ExpenseCategory;
    spentOn: string;
    splits: { memberId: string; share: number }[];
    deletedAt?: Date | null;
  }) {
    const targetRoom = opts.room ?? roomId;
    const expenseId = randomUUID();
    await db.transaction(async (tx) => {
      await tx.insert(expenses).values({
        id: expenseId,
        roomId: targetRoom,
        payerMemberId: opts.payerMemberId,
        createdByMemberId: opts.payerMemberId,
        title: opts.title,
        amount: opts.amount,
        category: opts.category,
        spentOn: opts.spentOn,
        splitMode: 'FIXED',
        deletedAt: opts.deletedAt ?? null,
      });
      await tx.insert(expenseSplits).values(
        opts.splits.map((s) => ({
          expenseId,
          roomId: targetRoom,
          memberId: s.memberId,
          share: s.share,
        })),
      );
    });
    return expenseId;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'reports-e2e-only-secret-key-1234567');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.init();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, i) => ({
        id,
        displayName: ['An', 'Bình', 'Cường', 'Khách'][i],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );
  });

  beforeEach(async () => {
    roomId = await createRoom(owner, 'Phòng báo cáo E2E');
    otherRoomId = await createRoom(stranger, 'Phòng khác E2E');

    const [ownerMember] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    memberIds[owner] = ownerMember.id;

    const [strangerMember] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, otherRoomId));
    memberIds[stranger] = strangerMember.id;

    const [activeB] = await db
      .insert(roomMembers)
      .values({ roomId, userId: memberB })
      .returning({ id: roomMembers.id });
    await db.insert(memberBalances).values({ roomId, memberId: activeB.id });
    memberIds[memberB] = activeB.id;

    const [leftC] = await db
      .insert(roomMembers)
      .values({
        roomId,
        userId: departed,
        status: 'LEFT',
        joinedAt: new Date('2025-01-01T00:00:00Z'),
        leftAt: new Date('2026-11-20T00:00:00Z'),
      })
      .returning({ id: roomMembers.id });
    await db.insert(memberBalances).values({ roomId, memberId: leftC.id });
    memberIds[departed] = leftC.id;
  });

  afterEach(async () => {
    const ids = [roomId, otherRoomId];
    await db.transaction(async (tx) => {
      await tx.delete(notifications).where(inArray(notifications.roomId, ids));
      await tx.delete(fundTxns).where(inArray(fundTxns.roomId, ids));
      await tx.delete(roomFunds).where(inArray(roomFunds.roomId, ids));
      await tx.delete(payments).where(inArray(payments.roomId, ids));
      await tx.delete(expenseSplits).where(inArray(expenseSplits.roomId, ids));
      await tx.delete(expenses).where(inArray(expenses.roomId, ids));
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

  it('rejects unauthenticated, non-member, departed member, and invalid queries', async () => {
    await request(app.getHttpServer())
      .get(`/api/v1/rooms/${roomId}/reports/summary`)
      .expect(401);

    await getSummary(stranger, '?period=MONTH&date=2026-11-15').expect(403);
    await getSummary(departed, '?period=MONTH&date=2026-11-15').expect(403);

    await getSummary(owner, '?period=DAY&date=2026-11-15').expect(400);
    await getSummary(owner, '?period=month&date=2026-11-15').expect(400);
    await getSummary(owner, '?period=&date=2026-11-15').expect(400);
    await getSummary(owner, '?period=MONTH&date=2026-02-30').expect(400);
    await getSummary(owner, '?period=MONTH&date=not-a-date').expect(400);
    await getSummary(owner, '?period=MONTH&date=').expect(400);
    await getSummary(owner, '?period=MONTH&date=2026-11-15', 'bad-uuid').expect(
      403,
    );
  });

  it('returns total = 0 cleanly for an empty period without error', async () => {
    const { body } = await getSummary(
      owner,
      '?period=MONTH&date=2026-08-15',
    ).expect(200);
    const report = body as SummaryResponse;

    expect(report.period).toBe('MONTH');
    expect(report.from).toBe('2026-08-01');
    expect(report.to).toBe('2026-08-31');
    expect(report.total).toBe(0);
    expect(report.previousTotal).toBe(0);
    expect(report.changePercent).toBeNull();
    expect(report.byCategory).toEqual([]);
    // Only active members appear when departed member has no spending in period.
    expect(report.byMember.map((m) => m.member.displayName)).toEqual([
      'An',
      'Bình',
    ]);
    expect(report.byMember.every((m) => m.paid === 0 && m.share === 0)).toBe(
      true,
    );
    expect(report.trend).toHaveLength(6);
    expect(report.trend.every((p) => p.total === 0)).toBe(true);
  });

  it('defaults to current Asia/Ho_Chi_Minh month when period and date are omitted', async () => {
    const today = currentLocalDate();
    const expected = monthRange(today.slice(0, 7));

    const { body } = await getSummary(owner).expect(200);
    const report = body as SummaryResponse;

    expect(report.period).toBe('MONTH');
    expect(report.from).toBe(expected.from);
    expect(report.to).toBe(expected.to);
  });

  it('aggregates categories, members (including departed), trend, and ignores deleted/other-room/fund/payment rows', async () => {
    // Previous month (Oct 2026): 1,000,000
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Tiền phòng T10',
      amount: 1_000_000,
      category: 'RENT',
      spentOn: '2026-10-05',
      splits: [
        { memberId: memberIds[owner], share: 500_000 },
        { memberId: memberIds[memberB], share: 500_000 },
      ],
    });

    // Current month (Nov 2026): 1,500,000 across 3 categories + departed member
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Tiền phòng T11',
      amount: 900_000,
      category: 'RENT',
      spentOn: '2026-11-01',
      splits: [
        { memberId: memberIds[owner], share: 300_000 },
        { memberId: memberIds[memberB], share: 300_000 },
        { memberId: memberIds[departed], share: 300_000 },
      ],
    });
    await insertExpense({
      payerMemberId: memberIds[departed],
      title: 'Đi siêu thị T11',
      amount: 400_000,
      category: 'FOOD',
      spentOn: '2026-11-10',
      splits: [
        { memberId: memberIds[owner], share: 200_000 },
        { memberId: memberIds[memberB], share: 200_000 },
      ],
    });
    await insertExpense({
      payerMemberId: memberIds[memberB],
      title: 'Sửa vòi nước',
      amount: 200_000,
      category: 'REPAIR',
      spentOn: '2026-11-15',
      splits: [
        { memberId: memberIds[owner], share: 100_000 },
        { memberId: memberIds[memberB], share: 100_000 },
      ],
    });

    // Soft-deleted expense in Nov 2026 — MUST NOT count.
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Khoản đã xoá',
      amount: 777_000,
      category: 'OTHER',
      spentOn: '2026-11-12',
      splits: [{ memberId: memberIds[owner], share: 777_000 }],
      deletedAt: new Date('2026-11-13T00:00:00Z'),
    });

    // Other room expense in Nov 2026 — MUST NOT count.
    await insertExpense({
      room: otherRoomId,
      payerMemberId: memberIds[stranger],
      title: 'Phòng khác',
      amount: 5_000_000,
      category: 'RENT',
      spentOn: '2026-11-10',
      splits: [{ memberId: memberIds[stranger], share: 5_000_000 }],
    });

    // Out-of-scope F17 payment & F18 fund txn — MUST NOT affect report.
    const [proofFile] = await db
      .insert(files)
      .values({
        roomId,
        uploaderUserId: owner,
        storageKey: `e2e/${randomUUID()}`,
        mimeType: 'image/jpeg',
        sizeBytes: 10,
        sha256: '1'.repeat(64),
      })
      .returning({ id: files.id });
    await db.insert(payments).values({
      roomId,
      fromMemberId: memberIds[memberB],
      toMemberId: memberIds[owner],
      amount: 250_000,
      proofFileId: proofFile.id,
      status: 'CONFIRMED',
      resolvedAt: new Date('2026-11-18T10:00:00Z'),
    });
    await db.insert(roomFunds).values({ roomId, balance: 500_000 });
    await db.insert(fundTxns).values({
      roomId,
      memberId: memberIds[owner],
      recordedByMemberId: memberIds[owner],
      kind: 'SPEND',
      amount: 350_000,
      reason: 'Chi quỹ chung',
      fileId: proofFile.id,
      status: 'CONFIRMED',
      reviewedByMemberId: memberIds[owner],
      resolvedAt: new Date('2026-11-18T10:00:00Z'),
    });

    const { body } = await getSummary(
      memberB,
      '?period=MONTH&date=2026-11-25',
    ).expect(200);
    const report = body as SummaryResponse;

    expect(report.total).toBe(1_500_000);
    expect(report.previousTotal).toBe(1_000_000);
    expect(report.changePercent).toBe(50);

    expect(report.byCategory).toEqual([
      { category: 'RENT', amount: 900_000 },
      { category: 'FOOD', amount: 400_000 },
      { category: 'REPAIR', amount: 200_000 },
    ]);

    // Check invariants: sum(byCategory) == sum(paid) == sum(share) == total
    const catSum = report.byCategory.reduce((s, c) => s + c.amount, 0);
    const paidSum = report.byMember.reduce((s, m) => s + m.paid, 0);
    const shareSum = report.byMember.reduce((s, m) => s + m.share, 0);
    expect(catSum).toBe(report.total);
    expect(paidSum).toBe(report.total);
    expect(shareSum).toBe(report.total);

    // Departed member Cường is still included with active: false
    const byName = new Map(
      report.byMember.map((m) => [m.member.displayName, m]),
    );
    expect(byName.get('An')).toMatchObject({
      member: { active: true },
      paid: 900_000,
      share: 600_000,
    });
    expect(byName.get('Cường')).toMatchObject({
      member: { active: false },
      paid: 400_000,
      share: 300_000,
    });
    expect(byName.get('Bình')).toMatchObject({
      member: { active: true },
      paid: 200_000,
      share: 600_000,
    });

    expect(report.trend).toEqual([
      { from: '2026-06-01', to: '2026-06-30', total: 0 },
      { from: '2026-07-01', to: '2026-07-31', total: 0 },
      { from: '2026-08-01', to: '2026-08-31', total: 0 },
      { from: '2026-09-01', to: '2026-09-30', total: 0 },
      { from: '2026-10-01', to: '2026-10-31', total: 1_000_000 },
      { from: '2026-11-01', to: '2026-11-30', total: 1_500_000 },
    ]);
  });

  it('places Dec 31 and Jan 1 expenses into the right month and year', async () => {
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Tất niên 31/12',
      amount: 600_000,
      category: 'FOOD',
      spentOn: '2025-12-31',
      splits: [
        { memberId: memberIds[owner], share: 300_000 },
        { memberId: memberIds[memberB], share: 300_000 },
      ],
    });
    await insertExpense({
      payerMemberId: memberIds[memberB],
      title: 'Đầu năm 01/01',
      amount: 450_000,
      category: 'HOUSEHOLD',
      spentOn: '2026-01-01',
      splits: [
        { memberId: memberIds[owner], share: 225_000 },
        { memberId: memberIds[memberB], share: 225_000 },
      ],
    });

    const decMonth = (
      await getSummary(owner, '?period=MONTH&date=2025-12-31').expect(200)
    ).body as SummaryResponse;
    expect(decMonth.from).toBe('2025-12-01');
    expect(decMonth.to).toBe('2025-12-31');
    expect(decMonth.total).toBe(600_000);
    expect(decMonth.byCategory).toEqual([{ category: 'FOOD', amount: 600_000 }]);

    const janMonth = (
      await getSummary(owner, '?period=MONTH&date=2026-01-01').expect(200)
    ).body as SummaryResponse;
    expect(janMonth.from).toBe('2026-01-01');
    expect(janMonth.to).toBe('2026-01-31');
    expect(janMonth.total).toBe(450_000);
    expect(janMonth.previousTotal).toBe(600_000);
    expect(janMonth.changePercent).toBe(-25);

    const year2025 = (
      await getSummary(owner, '?period=YEAR&date=2025-12-31').expect(200)
    ).body as SummaryResponse;
    expect(year2025.total).toBe(600_000);
    expect(year2025.trend).toEqual([
      { from: '2025-01-01', to: '2025-03-31', total: 0 },
      { from: '2025-04-01', to: '2025-06-30', total: 0 },
      { from: '2025-07-01', to: '2025-09-30', total: 0 },
      { from: '2025-10-01', to: '2025-12-31', total: 600_000 },
    ]);

    const year2026 = (
      await getSummary(owner, '?period=YEAR&date=2026-01-01').expect(200)
    ).body as SummaryResponse;
    expect(year2026.total).toBe(450_000);
    expect(year2026.previousTotal).toBe(600_000);
    expect(year2026.changePercent).toBe(-25);
    expect(year2026.trend).toEqual([
      { from: '2026-01-01', to: '2026-03-31', total: 450_000 },
      { from: '2026-04-01', to: '2026-06-30', total: 0 },
      { from: '2026-07-01', to: '2026-09-30', total: 0 },
      { from: '2026-10-01', to: '2026-12-31', total: 0 },
    ]);
  });

  it('aggregates WEEK period (Mon–Sun) and 6-week trend', async () => {
    // Previous week Sunday (2026-11-08): 200,000
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Chủ nhật tuần trước',
      amount: 200_000,
      category: 'FOOD',
      spentOn: '2026-11-08',
      splits: [{ memberId: memberIds[owner], share: 200_000 }],
    });
    // Current week Monday (2026-11-09) + Sunday (2026-11-15): 150k + 150k = 300k
    await insertExpense({
      payerMemberId: memberIds[owner],
      title: 'Thứ hai',
      amount: 150_000,
      category: 'FOOD',
      spentOn: '2026-11-09',
      splits: [{ memberId: memberIds[owner], share: 150_000 }],
    });
    await insertExpense({
      payerMemberId: memberIds[memberB],
      title: 'Chủ nhật',
      amount: 150_000,
      category: 'UTILITIES',
      spentOn: '2026-11-15',
      splits: [{ memberId: memberIds[memberB], share: 150_000 }],
    });

    const { body } = await getSummary(
      owner,
      '?period=WEEK&date=2026-11-12',
    ).expect(200);
    const report = body as SummaryResponse;

    expect(report.from).toBe('2026-11-09');
    expect(report.to).toBe('2026-11-15');
    expect(report.total).toBe(300_000);
    expect(report.previousTotal).toBe(200_000);
    expect(report.changePercent).toBe(50);
    expect(report.trend).toHaveLength(6);
    expect(report.trend[4]).toEqual({
      from: '2026-11-02',
      to: '2026-11-08',
      total: 200_000,
    });
    expect(report.trend[5]).toEqual({
      from: '2026-11-09',
      to: '2026-11-15',
      total: 300_000,
    });
  });

  it('resolves uploaded avatarFileId to a signed download URL in byMember', async () => {
    const [avatarFile] = await db
      .insert(files)
      .values({
        roomId: null,
        uploaderUserId: owner,
        storageKey: `e2e/avatar-${randomUUID()}`,
        mimeType: 'image/png',
        sizeBytes: 20,
        sha256: '2'.repeat(64),
      })
      .returning({ id: files.id });
    await db
      .update(users)
      .set({ avatarFileId: avatarFile.id })
      .where(eq(users.id, owner));

    try {
      const { body } = await getSummary(
        owner,
        '?period=MONTH&date=2026-11-15',
      ).expect(200);
      const report = body as SummaryResponse;
      const an = report.byMember.find((m) => m.member.displayName === 'An');
      expect(an?.member.avatarUrl).toMatch(
        new RegExp(`^/api/v1/files/${avatarFile.id}/content\\?expires=`),
      );
    } finally {
      await db
        .update(users)
        .set({ avatarFileId: null })
        .where(eq(users.id, owner));
      await db.delete(files).where(eq(files.id, avatarFile.id));
    }
  });
});
