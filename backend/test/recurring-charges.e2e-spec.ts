import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, asc, eq, inArray } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  chargePeriods,
  expenses,
  expenseSplits,
  files,
  invites,
  memberBalances,
  notifications,
  payments,
  recurringCharges,
  recurringChargeShares,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import { addDays } from '../src/modules/chores/rotation-schedule.js';
import { periodAt } from '../src/modules/recurring-charges/charge-schedule.js';
import type {
  ChargePeriodDto,
  RecurringChargeDto,
} from '../src/modules/recurring-charges/recurring-charges.dto.js';
import { RecurringChargesService } from '../src/modules/recurring-charges/recurring-charges.service.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

describe('Recurring charges (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let service: RecurringChargesService;

  const [an, binh, chi] = [randomUUID(), randomUUID(), randomUUID()];
  const people = [an, binh, chi];
  const roomIds: string[] = [];
  const today = currentLocalDate();
  const weekday = (date: string) =>
    ((new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7) + 1;

  // Every test gets its own room: An owns it, Bình and Chi are members.
  let roomId: string;
  let anId: string;
  let binhId: string;
  let chiId: string;

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (rest = '') =>
    `/api/v1/rooms/${roomId}/recurring-charges${rest}`;
  const post = (body: object, rest = '', user = an) =>
    http().post(path(rest)).auth(token(user), { type: 'bearer' }).send(body);
  const patch = (id: string, body: object) =>
    http()
      .patch(path(`/${id}`))
      .auth(token(an), { type: 'bearer' })
      .send(body);

  /** Weekly and due today, so the first period is posted at once. */
  const dueToday = (changes: object = {}) => ({
    name: 'Phí rác',
    amount: 90_000,
    cycle: 'WEEKLY',
    dueDay: weekday(today),
    payerMemberId: anId,
    splitMode: 'EQUAL',
    ...changes,
  });
  /** Due in 3 days: created and reminded, but not posted. */
  const dueSoon = (changes: object = {}) =>
    dueToday({ dueDay: weekday(addDays(today, 3)), ...changes });

  async function create(body: object): Promise<RecurringChargeDto> {
    const response = await post(body).expect(201);
    return response.body as RecurringChargeDto;
  }
  async function listPeriods(user = an): Promise<ChargePeriodDto[]> {
    const response = await http()
      .get(path('/periods'))
      .auth(token(user), { type: 'bearer' })
      .expect(200);
    return response.body as ChargePeriodDto[];
  }
  const liveExpenses = () =>
    db
      .select()
      .from(expenses)
      .where(eq(expenses.roomId, roomId))
      .orderBy(asc(expenses.spentOn));
  async function balances() {
    const rows = await db
      .select()
      .from(memberBalances)
      .where(eq(memberBalances.roomId, roomId));
    const net = new Map(rows.map((row) => [row.memberId, row.net]));
    return [anId, binhId, chiId].map((id) => net.get(id));
  }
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
  /** Pretends the charge has been running since `startsOn`. */
  const backdate = (id: string, startsOn: string) =>
    db
      .update(recurringCharges)
      .set({ startsOn, resumedOn: null })
      .where(eq(recurringCharges.id, id));
  const leave = (memberId: string) =>
    db
      .update(roomMembers)
      .set({ status: 'LEFT', leftAt: new Date() })
      .where(eq(roomMembers.id, memberId));

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'recurring-e2e-only-secret-key-1234');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.init();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    service = app.get(RecurringChargesService);
    await db.insert(users).values(
      people.map((id, index) => ({
        id,
        displayName: ['An', 'Bình', 'Chi'][index],
        email: `${id}@example.com`,
        passwordHash: 'not-used-by-these-tests',
      })),
    );
  });

  beforeEach(async () => {
    const response = await http()
      .post('/api/v1/rooms')
      .auth(token(an), { type: 'bearer' })
      .send({ name: 'Recurring room', maxMembers: 6 })
      .expect(201);
    roomId = (response.body as { id: string }).id;
    roomIds.push(roomId);
    const [owner] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    anId = owner.id;
    // Moved in long ago, so a split by days counts whole periods.
    await db
      .update(roomMembers)
      .set({ moveInOn: '2026-01-01' })
      .where(eq(roomMembers.id, anId));
    const added = await db
      .insert(roomMembers)
      .values([
        { roomId, userId: binh, moveInOn: '2026-01-01' },
        { roomId, userId: chi, moveInOn: '2026-01-01' },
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
    try {
      if (!db || roomIds.length === 0) return;
      await db.transaction(async (tx) => {
        for (const table of [
          notifications,
          payments,
          chargePeriods,
          recurringChargeShares,
          recurringCharges,
          expenseSplits,
          expenses,
          files,
          memberBalances,
        ])
          await tx.delete(table).where(inArray(table.roomId, roomIds));
        await tx.delete(invites).where(inArray(invites.roomId, roomIds));
        await tx
          .delete(roomMembers)
          .where(inArray(roomMembers.roomId, roomIds));
        await tx.delete(rooms).where(inArray(rooms.id, roomIds));
        await tx.delete(users).where(inArray(users.id, people));
      });
    } finally {
      await app?.close();
      vi.unstubAllEnvs();
    }
  });

  it('lets members read and only the owner change charges', async () => {
    await http().get(path()).expect(401);
    await post(dueToday(), '', binh).expect(403);
    const charge = await create(dueSoon());
    const { body } = await http()
      .get(path())
      .auth(token(binh), { type: 'bearer' })
      .expect(200);
    expect(body).toMatchObject({
      canManage: false,
      items: [{ id: charge.id, name: 'Phí rác', payer: { displayName: 'An' } }],
    });
    for (const action of ['pause', 'resume', 'end'])
      await post({}, `/${charge.id}/${action}`, binh).expect(403);
    await post({}, `/${randomUUID()}/pause`).expect(404);
  });

  it('posts a period that is due today as an expense and moves balances', async () => {
    const charge = await create(dueToday());
    expect(charge).toMatchObject({
      allMembers: true,
      members: [],
      status: 'ACTIVE',
      startsOn: today,
      nextDueOn: addDays(today, 7),
    });
    const [expense, ...others] = await liveExpenses();
    expect(others).toHaveLength(0);
    expect(expense).toMatchObject({
      amount: 90_000,
      category: 'RENT',
      source: 'RECURRING',
      spentOn: today,
      payerMemberId: anId,
    });
    expect(await balances()).toEqual([60_000, -30_000, -30_000]);
    // The owner did not type this expense in, so they hear about it too.
    for (const user of people)
      expect(await inbox(user, 'expense.created')).toHaveLength(1);

    await service.runPeriods(roomId);
    expect(await liveExpenses()).toHaveLength(1);
  });

  it('creates an upcoming period and reminds everyone once', async () => {
    const charge = await create(dueSoon());
    expect(charge.nextDueOn).toBe(addDays(today, 3));
    expect(await liveExpenses()).toHaveLength(0);
    expect(await listPeriods(binh)).toMatchObject([
      { status: 'UPCOMING', dueOn: addDays(today, 3), expenseId: null },
    ]);

    await Promise.all([
      service.remindUpcoming(roomId),
      service.remindUpcoming(roomId),
    ]);
    for (const user of people)
      expect(await inbox(user, 'charge.due')).toHaveLength(1);
    const [toBinh] = await inbox(binh, 'charge.due');
    expect(toBinh.payload).toMatchObject({
      category: 'expenses',
      chargeId: charge.id,
      body: expect.stringContaining('An trả trước 90.000') as string,
    });
  });

  it('catches up after downtime without billing twice', async () => {
    const charge = await create(dueToday());
    await backdate(charge.id, addDays(today, -14));
    // As if only the current period had never been created either.
    await db
      .update(chargePeriods)
      .set({
        periodStart: periodAt(charge, addDays(today, -14)).periodStart,
        dueOn: addDays(today, -14),
      })
      .where(eq(chargePeriods.chargeId, charge.id));
    const runs = await Promise.all([
      service.runPeriods(roomId),
      service.runPeriods(roomId),
    ]);
    expect(runs.reduce((sum, run) => sum + run.posted, 0)).toBe(2);
    expect((await liveExpenses()).map((e) => e.spentOn)).toEqual([
      addDays(today, -7),
      today,
      today,
    ]);
  });

  it('splits by percent, by amount and by days of stay', async () => {
    await create(
      dueToday({
        splitMode: 'PERCENT',
        amount: 100_000,
        members: [
          { memberId: anId, weight: 50 },
          { memberId: binhId.toUpperCase(), weight: 33.33 },
          { memberId: chiId, weight: 16.67 },
        ],
      }),
    );
    expect(await balances()).toEqual([50_000, -33_330, -16_670]);
    const fixed = await create(
      dueToday({
        splitMode: 'FIXED',
        amount: 100_000,
        payerMemberId: binhId,
        members: [{ memberId: chiId, weight: 100_000 }],
      }),
    );
    expect(fixed).toMatchObject({
      allMembers: false,
      members: [{ displayName: 'Chi', weight: 100_000 }],
    });
    expect(await balances()).toEqual([50_000, 66_670, -116_670]);
    await create(dueToday({ splitMode: 'DAYS', amount: 21_000 }));
    expect(await balances()).toEqual([64_000, 59_670, -123_670]);
    const byDays = (await liveExpenses()).find((e) => e.splitMode === 'DAYS')!;
    expect(byDays.stayTo).toBe(addDays(byDays.stayFrom!, 6));
  });

  it('rejects dates and splits that could never be posted', async () => {
    const cases: [object, number, string][] = [
      [{ dueDay: 8 }, 400, 'dueDay'],
      [{ startsOn: addDays(today, -1) }, 422, 'startsOn'],
      [{ endsOn: addDays(today, -1) }, 422, 'endsOn'],
      [
        { startsOn: addDays(today, 5), endsOn: addDays(today, 4) },
        422,
        'endsOn',
      ],
      [{ payerMemberId: randomUUID() }, 422, 'payerMemberId'],
      [{ members: [] }, 422, 'members'],
      [{ members: [{ memberId: randomUUID() }] }, 422, 'members.0.memberId'],
      [{ allMembers: true, splitMode: 'PERCENT' }, 422, 'allMembers'],
      [
        {
          splitMode: 'FIXED',
          members: [
            { memberId: anId, weight: 90_000 },
            { memberId: binhId, weight: 0 },
          ],
        },
        422,
        'members.1.weight',
      ],
      [
        { splitMode: 'PERCENT', members: [{ memberId: anId, weight: 99 }] },
        422,
        'members',
      ],
    ];
    for (const [changes, status, field] of cases) {
      const { body } = await post(dueToday(changes)).expect(status);
      expect(body).toMatchObject({ details: [{ field }] });
    }
    for (const field of ['category', 'remindDaysBefore', 'startsOn'])
      await post(dueToday({ [field]: null })).expect(400);
    expect(await liveExpenses()).toHaveLength(0);
  });

  it('uses edits for the next period and keeps posted ones', async () => {
    const charge = await create(dueToday());
    const { body } = await patch(charge.id, {
      name: 'Rác',
      amount: 120_000,
      payerMemberId: binhId,
      members: [{ memberId: anId }, { memberId: binhId }],
      endsOn: addDays(today, 20),
    }).expect(200);
    expect(body).toMatchObject({
      name: 'Rác',
      amount: 120_000,
      allMembers: false,
      payer: { memberId: binhId },
      endsOn: addDays(today, 20),
      nextDueOn: addDays(today, 7),
    });
    expect((await liveExpenses()).map((e) => e.amount)).toEqual([90_000]);
    await patch(charge.id, { cycle: 'MONTHLY' }).expect(409);
    await patch(charge.id, { name: null }).expect(400);
    // The stored members have no percentages yet.
    await patch(charge.id, { splitMode: 'PERCENT' }).expect(422);
    const cleared = await patch(charge.id, { endsOn: null }).expect(200);
    expect(cleared.body).toMatchObject({ endsOn: null });
  });

  it('moves the upcoming period when the due day changes', async () => {
    const charge = await create(dueSoon());
    // The new day may fall in this week or in the next one.
    const { body } = await patch(charge.id, {
      dueDay: weekday(addDays(today, 2)),
    }).expect(200);
    const { nextDueOn } = body as RecurringChargeDto;
    const open = (await listPeriods()).filter((p) => p.status === 'UPCOMING');
    expect(open.length).toBeLessThanOrEqual(1);
    if (open.length) expect(open[0].dueOn).toBe(nextDueOn);
    expect(weekday(nextDueOn!)).toBe(weekday(addDays(today, 2)));
    expect(nextDueOn! >= today).toBe(true);
  });

  // Needs a day before and one after today in the same week.
  it.skipIf(weekday(today) === 1 || weekday(today) === 7)(
    'bills today when the new due day has already passed',
    async () => {
      const tomorrow = addDays(today, 1);
      const monday = periodAt(
        { cycle: 'WEEKLY', dueDay: 1 },
        today,
      ).periodStart;
      const charge = await create(dueToday({ dueDay: weekday(tomorrow) }));
      expect(await liveExpenses()).toHaveLength(0);
      const { body } = await patch(charge.id, { dueDay: 1 }).expect(200);
      expect((await liveExpenses()).map((e) => e.spentOn)).toEqual([today]);
      expect(body).toMatchObject({ nextDueOn: addDays(monday, 7) });
    },
  );

  it('skips the periods of a pause', async () => {
    const charge = await create(dueSoon());
    const paused = await post({}, `/${charge.id}/pause`).expect(200);
    expect(paused.body).toMatchObject({ status: 'PAUSED', nextDueOn: null });
    expect(await listPeriods()).toHaveLength(0);
    await backdate(charge.id, addDays(today, -30));
    await service.runPeriods(roomId);
    expect(await listPeriods()).toHaveLength(0);

    const resumed = await post({}, `/${charge.id}/resume`).expect(200);
    expect(resumed.body).toMatchObject({
      status: 'ACTIVE',
      nextDueOn: addDays(today, 3),
    });
    expect(await liveExpenses()).toHaveLength(0);
  });

  it('ends for good, by hand or after the end date', async () => {
    const charge = await create(dueSoon());
    const { body } = await post({}, `/${charge.id}/end`).expect(200);
    expect(body).toMatchObject({ status: 'ENDED', nextDueOn: null });
    expect(await listPeriods()).toHaveLength(0);
    await post({}, `/${charge.id}/resume`).expect(409);
    await patch(charge.id, { name: 'Khác' }).expect(409);

    const dated = await create(dueToday());
    await db
      .update(recurringCharges)
      .set({ startsOn: addDays(today, -9), endsOn: addDays(today, -1) })
      .where(eq(recurringCharges.id, dated.id));
    await service.runPeriods(roomId);
    const [row] = await db
      .select()
      .from(recurringCharges)
      .where(eq(recurringCharges.id, dated.id));
    expect(row.status).toBe('ENDED');
  });

  it('pauses when the payer has left and posts once that is fixed', async () => {
    const charge = await create(dueSoon({ payerMemberId: binhId }));
    await db
      .update(chargePeriods)
      .set({
        periodStart: periodAt(charge, today).periodStart,
        dueOn: today,
      })
      .where(eq(chargePeriods.chargeId, charge.id));
    await leave(binhId);

    await service.runPeriods(roomId);
    expect(await liveExpenses()).toHaveLength(0);
    expect(await inbox(an, 'charge.paused')).toHaveLength(1);
    await post({}, `/${charge.id}/resume`).expect(422);
    await patch(charge.id, { payerMemberId: chiId }).expect(200);
    await post({}, `/${charge.id}/resume`).expect(200);
    // Split among the two who are still here.
    expect(await balances()).toEqual([-45_000, 0, 45_000]);
  });

  it('takes a removed member out and pauses what depended on them', async () => {
    const everyone = await create(dueSoon({ name: 'Cả phòng' }));
    const equal = await create(
      dueSoon({
        name: 'Hai người',
        members: [{ memberId: anId }, { memberId: binhId }],
      }),
    );
    const percent = await create(
      dueSoon({
        name: 'Phần trăm',
        splitMode: 'PERCENT',
        members: [
          { memberId: anId, weight: 60 },
          { memberId: binhId, weight: 40 },
        ],
      }),
    );
    const paidByBinh = await create(
      dueSoon({ name: 'Bình trả', payerMemberId: binhId }),
    );
    const onlyBinh = await create(
      dueSoon({ name: 'Chỉ Bình', members: [{ memberId: binhId }] }),
    );
    await http()
      .delete(`/api/v1/rooms/${roomId}/members/${binhId}`)
      .auth(token(an), { type: 'bearer' })
      .expect(204);
    const rows = await db
      .select({ id: recurringCharges.id, status: recurringCharges.status })
      .from(recurringCharges)
      .where(eq(recurringCharges.roomId, roomId));
    const status = new Map(rows.map((row) => [row.id, row.status]));
    expect(
      [everyone, equal, percent, paidByBinh, onlyBinh].map((c) =>
        status.get(c.id),
      ),
    ).toEqual(['ACTIVE', 'ACTIVE', 'PAUSED', 'PAUSED', 'PAUSED']);
    expect(await inbox(an, 'charge.paused')).toHaveLength(3);
  });

  it('shows who still has to pay a period back', async () => {
    await create(dueToday());
    const [period] = await listPeriods(binh);
    expect(period).toMatchObject({
      status: 'COLLECTING',
      outstandingCount: 2,
      amount: 90_000,
    });
    const [proof] = await db
      .insert(files)
      .values({
        roomId,
        uploaderUserId: binh,
        storageKey: `test/${randomUUID()}`,
        mimeType: 'image/png',
        sizeBytes: 1,
        sha256: 'a'.repeat(64),
      })
      .returning({ id: files.id });
    const pay = (fromMemberId: string, amount: number) =>
      db.insert(payments).values({
        roomId,
        fromMemberId,
        toMemberId: anId,
        amount,
        expenseId: period.expenseId,
        proofFileId: proof.id,
        status: 'CONFIRMED',
        resolvedAt: new Date(),
      });
    await pay(binhId, 30_000);
    await pay(chiId, 10_000);
    expect(await listPeriods()).toMatchObject([
      { status: 'COLLECTING', outstandingCount: 1 },
    ]);
    await pay(chiId, 20_000);
    expect(await listPeriods()).toMatchObject([
      { status: 'COLLECTED', outstandingCount: 0 },
    ]);
  });

  it('does not bill a period again after its expense is deleted', async () => {
    await create(dueToday());
    const [{ expenseId }] = await listPeriods();
    await http()
      .delete(`/api/v1/rooms/${roomId}/expenses/${expenseId}`)
      .auth(token(an), { type: 'bearer' })
      .expect(204);
    await service.runPeriods(roomId);
    expect(await balances()).toEqual([0, 0, 0]);
    expect(await listPeriods()).toMatchObject([
      { status: 'DELETED', outstandingCount: 0, expenseId: null },
    ]);
  });
});
