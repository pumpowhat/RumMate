import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, desc, eq, inArray } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  absences,
  choreRotationMembers,
  choreRotations,
  choreSubmissions,
  choreSwapRequests,
  chores,
  files,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import type { ChoreSwapDto } from '../src/modules/chores/chore-swaps.dto.js';
import { ChoreSwapsService } from '../src/modules/chores/chore-swaps.service.js';
import { addDays } from '../src/modules/chores/rotation-schedule.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

const DAY = 86_400_000;

describe('Chore swaps (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let roomId: string;
  const an = randomUUID(); // Owner
  const binh = randomUUID();
  const chi = randomUUID();
  const dung = randomUUID(); // In no room
  const people = [an, binh, chi, dung];
  const memberOf: Record<string, string> = {};

  const http = () => request(app.getHttpServer());
  const path = (rest = '') => `/api/v1/rooms/${roomId}/chore-swaps${rest}`;
  const as = (user: string) => ({
    get: (url: string) =>
      http()
        .get(url)
        .auth(jwt.sign({ sub: user, role: 'USER' }), {
          type: 'bearer',
        }),
    post: (url: string, body?: object) =>
      http()
        .post(url)
        .auth(jwt.sign({ sub: user, role: 'USER' }), { type: 'bearer' })
        .send(body),
    patch: (url: string, body: object) =>
      http()
        .patch(url)
        .auth(jwt.sign({ sub: user, role: 'USER' }), { type: 'bearer' })
        .send(body),
    delete: (url: string) =>
      http()
        .delete(url)
        .auth(jwt.sign({ sub: user, role: 'USER' }), { type: 'bearer' }),
  });

  /** A chore due at noon, some days ahead. */
  async function chore(user: string | null, days: number, title = 'Việc') {
    const [row] = await db
      .insert(chores)
      .values({
        roomId,
        title,
        assignedByMemberId: memberOf[an],
        assigneeMemberId: user && memberOf[user],
        dueAt: new Date(
          `${addDays(currentLocalDate(), days)}T12:00:00.000+07:00`,
        ),
      })
      .returning({ id: chores.id });
    return row.id;
  }

  async function ask(user: string, offered: string, requested: string) {
    const { body } = await as(user)
      .post(path(), { offeredChoreId: offered, requestedChoreId: requested })
      .expect(201);
    return body as ChoreSwapDto;
  }

  async function holder(choreId: string) {
    const [row] = await db
      .select({ memberId: chores.assigneeMemberId })
      .from(chores)
      .where(eq(chores.id, choreId));
    return row.memberId;
  }

  async function statusOf(id: string) {
    const [row] = await db
      .select({ status: choreSwapRequests.status })
      .from(choreSwapRequests)
      .where(eq(choreSwapRequests.id, id));
    return row?.status;
  }

  async function lastNotice(user: string) {
    const [row] = await db
      .select({ type: notifications.type, payload: notifications.payload })
      .from(notifications)
      .where(eq(notifications.userId, user))
      .orderBy(desc(notifications.createdAt))
      .limit(1);
    const { swapId } = row.payload as { swapId?: string };
    return { type: row.type, swapId };
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'chore-swaps-e2e-only-secret-key-1234');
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
      people.map((id, index) => ({
        id,
        displayName: ['An', 'Bình', 'Chi', 'Dũng'][index],
        email: `${id}@example.com`,
        passwordHash: 'not-used-by-these-tests',
      })),
    );
    const { body } = await as(an)
      .post('/api/v1/rooms', { name: 'Swap room', maxMembers: 6 })
      .expect(201);
    roomId = (body as { id: string }).id;
    await db.insert(roomMembers).values([
      { roomId, userId: binh },
      { roomId, userId: chi },
    ]);
    const rows = await db
      .select({ id: roomMembers.id, userId: roomMembers.userId })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    for (const row of rows) memberOf[row.userId] = row.id;
    await db.insert(memberBalances).values([
      { roomId, memberId: memberOf[binh] },
      { roomId, memberId: memberOf[chi] },
    ]);
  });

  afterEach(async () => {
    await db.delete(notifications).where(eq(notifications.roomId, roomId));
    await db.delete(absences).where(eq(absences.roomId, roomId));
    await db
      .delete(choreSwapRequests)
      .where(eq(choreSwapRequests.roomId, roomId));
    await db
      .delete(choreSubmissions)
      .where(eq(choreSubmissions.roomId, roomId));
    await db.delete(chores).where(eq(chores.roomId, roomId));
  });

  afterAll(async () => {
    try {
      if (!db) return;
      await db.transaction(async (tx) => {
        if (roomId) {
          await tx
            .delete(choreRotationMembers)
            .where(eq(choreRotationMembers.roomId, roomId));
          await tx
            .delete(choreRotations)
            .where(eq(choreRotations.roomId, roomId));
          await tx.delete(files).where(eq(files.roomId, roomId));
          await tx.delete(invites).where(eq(invites.roomId, roomId));
          await tx
            .delete(memberBalances)
            .where(eq(memberBalances.roomId, roomId));
          await tx.delete(roomMembers).where(eq(roomMembers.roomId, roomId));
          await tx.delete(rooms).where(eq(rooms.id, roomId));
        }
        await tx.delete(users).where(inArray(users.id, people));
      });
    } finally {
      await app?.close();
      vi.unstubAllEnvs();
    }
  });

  it('exchanges both chores when the recipient accepts', async () => {
    const mine = await chore(binh, 2, 'Quét nhà');
    const theirs = await chore(chi, 4, 'Đổ rác');
    const swap = await ask(binh, mine, theirs);
    expect(swap).toMatchObject({
      status: 'PENDING',
      requester: { id: memberOf[binh], name: 'Bình' },
      recipient: { id: memberOf[chi], name: 'Chi' },
      offered: { id: mine, title: 'Quét nhà' },
      requested: { id: theirs, title: 'Đổ rác' },
      canReview: false,
      canCancel: true,
    });
    expect(swap.expiresAt).toBe(swap.offered.dueAt);
    expect(await lastNotice(chi)).toEqual({
      type: 'chore.swap_requested',
      swapId: swap.id,
    });

    const inbox = await as(chi).get(path()).expect(200);
    expect(inbox.body).toMatchObject({
      myMemberId: memberOf[chi],
      items: [{ id: swap.id, canReview: true, canCancel: false }],
    });
    expect((await as(an).get(path()).expect(200)).body).toMatchObject({
      items: [],
    });

    const { body } = await as(chi)
      .post(path(`/${swap.id}/approve`))
      .expect(200);
    expect(body).toMatchObject({ status: 'APPROVED', canReview: false });
    expect(await holder(mine)).toBe(memberOf[chi]);
    expect(await holder(theirs)).toBe(memberOf[binh]);
    expect(await lastNotice(binh)).toMatchObject({
      type: 'chore.swap_approved',
    });
    await as(chi)
      .post(path(`/${swap.id}/approve`))
      .expect(409);
  });

  it('lets only the recipient answer and only the requester withdraw', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const first = await ask(binh, mine, theirs);
    await as(binh)
      .post(path(`/${first.id}/approve`))
      .expect(403);
    await as(chi)
      .post(path(`/${first.id}/cancel`))
      .expect(403);
    // Not even the owner sees somebody else's request.
    await as(an)
      .post(path(`/${first.id}/approve`))
      .expect(404);
    await as(dung).get(path()).expect(403);
    await as(chi)
      .post(path(`/${first.id}/reject`))
      .expect(200);
    expect(await lastNotice(binh)).toMatchObject({
      type: 'chore.swap_rejected',
    });

    const second = await ask(binh, mine, theirs);
    await as(binh)
      .post(path(`/${second.id}/cancel`))
      .expect(200);
    expect(await holder(mine)).toBe(memberOf[binh]);
    expect(await holder(theirs)).toBe(memberOf[chi]);
  });

  it('refuses chores that cannot be exchanged', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const send = (offeredChoreId: string, requestedChoreId: string) =>
      as(binh).post(path(), { offeredChoreId, requestedChoreId });

    await send(theirs, mine).expect(403);
    await send(mine, await chore(binh, 3)).expect(422);
    await send(mine, mine).expect(422);
    await send(mine, randomUUID()).expect(404);
    await send(mine, await chore(null, 3)).expect(409);
    await send(mine, await chore(chi, -1)).expect(409);
    const done = await chore(chi, 3);
    await db.update(chores).set({ status: 'DONE' }).where(eq(chores.id, done));
    await send(mine, done).expect(409);

    await send(mine, theirs).expect(201);
    await send(mine, theirs).expect(409);
    // The same pair the other way round is the same deal.
    await as(chi)
      .post(path(), { offeredChoreId: theirs, requestedChoreId: mine })
      .expect(409);
  });

  it('does not give a chore to someone who is away that day', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 5);
    const day = (days: number) => addDays(currentLocalDate(), days);
    const away = (user: string, days: number) =>
      db.insert(absences).values({
        roomId,
        memberId: memberOf[user],
        startDate: day(days),
        endDate: day(days),
        reason: 'HOMETOWN',
        status: 'APPROVED',
        reviewedByMemberId: memberOf[an],
        resolvedAt: new Date(),
      });

    // Being away on the day they give up is the reason to swap.
    await away(binh, 2);
    const swap = await ask(binh, mine, theirs);
    await away(chi, 2);
    await as(chi)
      .post(path(`/${swap.id}/approve`))
      .expect(422);
    expect(await holder(mine)).toBe(memberOf[binh]);
    expect(await statusOf(swap.id)).toBe('PENDING');

    await away(binh, 5);
    const { body } = await as(binh).get(path('/options')).expect(200);
    expect(body).toMatchObject({ mine: [{ id: mine }], others: [] });
    await as(binh)
      .post(path(), {
        offeredChoreId: mine,
        requestedChoreId: await chore(an, 5),
      })
      .expect(422);
  });

  it('lists only open chores as options', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    await chore(null, 3);
    await chore(chi, -1);
    const { body } = await as(binh).get(path('/options')).expect(200);
    expect(body).toMatchObject({ mine: [{ id: mine }] });
    expect(
      (body as { others: { id: string }[] }).others.map((item) => item.id),
    ).toEqual([theirs]);
  });

  it('cancels other requests for the same chores once one is accepted', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const owners = await chore(an, 4);
    const accepted = await ask(binh, mine, theirs);
    const rival = await ask(an, owners, theirs);
    const unrelated = await ask(an, owners, await chore(binh, 6));
    await as(chi)
      .post(path(`/${accepted.id}/approve`))
      .expect(200);
    expect(await statusOf(rival.id)).toBe('CANCELLED');
    expect(await statusOf(unrelated.id)).toBe('PENDING');
    expect(await lastNotice(an)).toEqual({
      type: 'chore.swap_cancelled',
      swapId: rival.id,
    });
  });

  it('lets only one of two answers at the same moment win', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const swap = await ask(binh, mine, theirs);
    const results = await Promise.all([
      as(chi).post(path(`/${swap.id}/approve`)),
      as(binh).post(path(`/${swap.id}/cancel`)),
    ]);
    expect(
      results.map((result) => result.status).sort((a, b) => a - b),
    ).toEqual([200, 409]);
    const swapped = (await statusOf(swap.id)) === 'APPROVED';
    expect(await holder(mine)).toBe(memberOf[swapped ? chi : binh]);
    expect(await holder(theirs)).toBe(memberOf[swapped ? binh : chi]);
  });

  it('closes requests when a chore is changed, deleted or submitted', async () => {
    const chorePath = (id: string) => `/api/v1/rooms/${roomId}/chores/${id}`;
    const pending = async () => {
      const mine = await chore(binh, 2);
      const theirs = await chore(chi, 3);
      return { mine, theirs, id: (await ask(binh, mine, theirs)).id };
    };

    const renamed = await pending();
    await as(an)
      .patch(chorePath(renamed.theirs), { title: 'Tên mới' })
      .expect(200);
    expect(await statusOf(renamed.id)).toBe('PENDING');
    await as(an)
      .patch(chorePath(renamed.theirs), {
        dueAt: new Date(Date.now() + 9 * DAY).toISOString(),
      })
      .expect(200);
    expect(await statusOf(renamed.id)).toBe('CANCELLED');
    expect(await lastNotice(binh)).toMatchObject({
      type: 'chore.swap_cancelled',
    });

    const reassigned = await pending();
    await as(an)
      .patch(chorePath(reassigned.theirs), { assigneeMemberId: memberOf[an] })
      .expect(200);
    expect(await statusOf(reassigned.id)).toBe('CANCELLED');

    const deleted = await pending();
    await as(an).delete(chorePath(deleted.mine)).expect(204);
    expect(await statusOf(deleted.id)).toBe('CANCELLED');

    const submitted = await pending();
    const [photo] = await db
      .insert(files)
      .values({
        roomId,
        uploaderUserId: chi,
        storageKey: `${randomUUID()}.jpg`,
        mimeType: 'image/jpeg',
        sizeBytes: 10,
        sha256: 'a'.repeat(64),
      })
      .returning({ id: files.id });
    await as(chi)
      .post(`${chorePath(submitted.theirs)}/submissions`, {
        photoFileId: photo.id,
      })
      .expect(201);
    expect(await statusOf(submitted.id)).toBe('CANCELLED');
  });

  it('expires requests nobody answered in time', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const swap = await ask(binh, mine, theirs);
    const service = app.get(ChoreSwapsService);
    await service.expire();
    expect(await statusOf(swap.id)).toBe('PENDING');

    await db
      .update(choreSwapRequests)
      .set({
        requestedAt: new Date(Date.now() - 2 * DAY),
        expiresAt: new Date(Date.now() - DAY),
      })
      .where(eq(choreSwapRequests.id, swap.id));
    // It already reads as expired before the hourly job gets to it.
    const { body } = await as(chi).get(path()).expect(200);
    expect(body).toMatchObject({
      items: [{ status: 'EXPIRED', canReview: false }],
    });
    await as(chi)
      .post(path(`/${swap.id}/approve`))
      .expect(409);
    await service.expire();
    expect(await statusOf(swap.id)).toBe('EXPIRED');
    expect(await lastNotice(binh)).toMatchObject({
      type: 'chore.swap_expired',
    });
  });

  it('does not block changing a rotation whose turns were swapped', async () => {
    const rotationsPath = `/api/v1/rooms/${roomId}/rotations`;
    const { body: rotation } = await as(an)
      .post(rotationsPath, {
        title: 'Rửa bát',
        priority: 'NORMAL',
        cadence: 'DAILY',
        interval: 1,
        startDate: addDays(currentLocalDate(), 1),
        dueTime: '20:00',
        memberIds: [memberOf[binh], memberOf[chi]],
      })
      .expect(201);
    const turns = await db
      .select({ id: chores.id })
      .from(chores)
      .where(eq(chores.rotationId, (rotation as { id: string }).id))
      .orderBy(chores.dueAt);
    const [first, second, third, fourth] = turns.map((turn) => turn.id);
    const accepted = await ask(binh, first, second);
    await as(chi)
      .post(path(`/${accepted.id}/approve`))
      .expect(200);
    const open = await ask(binh, third, fourth);

    await as(an)
      .patch(`${rotationsPath}/${(rotation as { id: string }).id}`, {
        dueTime: '21:00',
      })
      .expect(200);
    expect(await statusOf(open.id)).toBeUndefined();
    await as(an)
      .delete(`${rotationsPath}/${(rotation as { id: string }).id}`)
      .expect(204);
  });

  it('closes the requests of a member who leaves', async () => {
    const mine = await chore(binh, 2);
    const theirs = await chore(chi, 3);
    const swap = await ask(binh, mine, theirs);
    await as(an)
      .delete(`/api/v1/rooms/${roomId}/members/${memberOf[chi]}`)
      .expect((response) => {
        expect(response.status).toBeLessThan(300);
      });
    expect(await statusOf(swap.id)).toBe('CANCELLED');
    const [left] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.id, memberOf[chi]),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      );
    expect(left).toBeUndefined();
  });
});
