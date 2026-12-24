import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, asc, eq, inArray, isNull } from 'drizzle-orm';
import { io } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  absences,
  choreRotationMembers,
  choreRotations,
  chores,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import { addDays } from '../src/modules/chores/rotation-schedule.js';
import { RotationsService } from '../src/modules/chores/rotations.service.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

describe('Chore rotations (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let rotations: RotationsService;
  let roomId: string;
  let otherRoomId: string;
  let memberA: string;
  let memberB: string;
  let memberC: string;
  let formerMember: string;
  let otherMember: string;

  const userA = randomUUID(); // Owner (memberA)
  const userB = randomUUID(); // Delegated chore.assign (memberB)
  const userC = randomUUID(); // Regular member without chore.assign (memberC)
  const userFormer = randomUUID();
  const people = [userA, userB, userC, userFormer];
  const roomIds: string[] = [];

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (room = roomId) => `/api/v1/rooms/${room}/rotations`;

  async function createRoom(name: string) {
    const { body } = await http()
      .post('/api/v1/rooms')
      .auth(token(userA), { type: 'bearer' })
      .send({ name, maxMembers: 6 })
      .expect(201);
    const id = (body as { id: string }).id;
    roomIds.push(id);
    return id;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'rotations-e2e-only-secret-key-1234');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    rotations = app.get(RotationsService);

    await db.insert(users).values(
      people.map((id, index) => ({
        id,
        displayName: ['An', 'Bình', 'Chi', 'Dũng'][index],
        email: `${id}@example.com`,
        passwordHash: 'not-used-by-these-tests',
      })),
    );

    roomId = await createRoom('Rotation room');
    otherRoomId = await createRoom('Other rotation room');

    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, roomId));
    memberA = ownerRow.id;

    const [otherRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(eq(roomMembers.roomId, otherRoomId));
    otherMember = otherRow.id;

    const inserted = await db
      .insert(roomMembers)
      .values([
        { roomId, userId: userB, permissions: ['chore.assign'] },
        { roomId, userId: userC, permissions: [] },
        {
          roomId,
          userId: userFormer,
          status: 'LEFT',
          joinedAt: new Date(Date.now() - 60_000),
          leftAt: new Date(),
          permissions: [],
        },
      ])
      .returning({ id: roomMembers.id, userId: roomMembers.userId });
    memberB = inserted.find((row) => row.userId === userB)!.id;
    memberC = inserted.find((row) => row.userId === userC)!.id;
    formerMember = inserted.find((row) => row.userId === userFormer)!.id;

    await db.insert(memberBalances).values([
      { roomId, memberId: memberB },
      { roomId, memberId: memberC },
      { roomId, memberId: formerMember },
    ]);
  });

  afterAll(async () => {
    try {
      if (!db) return;
      await db.transaction(async (tx) => {
        if (roomIds.length > 0) {
          await tx
            .delete(notifications)
            .where(inArray(notifications.roomId, roomIds));
          await tx.delete(absences).where(inArray(absences.roomId, roomIds));
          await tx.delete(chores).where(inArray(chores.roomId, roomIds));
          await tx
            .delete(choreRotationMembers)
            .where(inArray(choreRotationMembers.roomId, roomIds));
          await tx
            .delete(choreRotations)
            .where(inArray(choreRotations.roomId, roomIds));
          await tx.delete(invites).where(inArray(invites.roomId, roomIds));
          await tx
            .delete(memberBalances)
            .where(inArray(memberBalances.roomId, roomIds));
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

  const DAY = 86_400_000;
  const today = currentLocalDate();
  const tomorrow = addDays(today, 1);

  const post = (user: string, body: object) =>
    http()
      .post(path())
      .auth(token(user), { type: 'bearer' })
      .send({
        title: 'Quét nhà',
        priority: 'NORMAL',
        cadence: 'DAILY',
        interval: 1,
        startDate: tomorrow,
        dueTime: '20:00',
        memberIds: [memberA, memberB, memberC],
        ...body,
      });
  const patch = (id: string, body: object, user = userB) =>
    http()
      .patch(`${path()}/${id}`)
      .auth(token(user), { type: 'bearer' })
      .send(body);
  const create = async (body: object = {}) => {
    const response = await post(userB, body).expect(201);
    return (response.body as { id: string }).id;
  };
  const turnsOf = (rotationId: string) =>
    db
      .select()
      .from(chores)
      .where(and(eq(chores.rotationId, rotationId), isNull(chores.deletedAt)))
      .orderBy(asc(chores.periodStart));
  const assignees = async (rotationId: string, count: number) =>
    (await turnsOf(rotationId))
      .slice(0, count)
      .map((turn) => turn.assigneeMemberId);
  const away = (memberId: string, startDate: string, endDate: string) =>
    db.insert(absences).values({
      roomId,
      memberId,
      startDate,
      endDate,
      reason: 'HOMETOWN',
      status: 'APPROVED',
      reviewedByMemberId: memberA,
      resolvedAt: new Date(),
    });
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

  // Each test starts without rotations, absences or notifications.
  afterEach(async () => {
    await db.delete(notifications).where(eq(notifications.roomId, roomId));
    await db.delete(absences).where(eq(absences.roomId, roomId));
    await db.delete(chores).where(eq(chores.roomId, roomId));
    await db.delete(choreRotations).where(eq(choreRotations.roomId, roomId));
  });

  it('checks chore.assign and the input (403, 400, 422)', async () => {
    await post(userC, {}).expect(403);
    for (const body of [
      { memberIds: [] },
      { memberIds: [memberA, memberA.toUpperCase()] },
      { title: '  ' },
      { cadence: 'YEARLY' },
      { interval: 0 },
      { interval: 31 },
      { startDate: '2026-02-30' },
      { startDate: addDays(today, 400) },
      { dueTime: '24:00' },
    ]) {
      await post(userB, body).expect(400);
    }
    await post(userB, { memberIds: [memberA, formerMember] }).expect(422);
    await post(userB, { memberIds: [memberA, otherMember] }).expect(422);

    const id = await create();
    await patch(id, { enabled: null }).expect(400);
    await patch(id, { enabled: false }, userC).expect(403);
    await http()
      .delete(`${path()}/${id}`)
      .auth(token(userC), { type: 'bearer' })
      .expect(403);
  });

  it('creates real turns at once, skips an absent member and never repeats a day', async () => {
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: token(userC) },
      transports: ['websocket'],
    });
    try {
      await new Promise<void>((resolve, reject) => {
        socket.once('connect', () => {
          socket.emit('room:join', { roomId }, (ack: { ok?: boolean }) =>
            ack?.ok ? resolve() : reject(new Error('Could not join')),
          );
        });
        socket.once('connect_error', reject);
      });
      const changed = new Promise<{ roomId: string }>((resolve) =>
        socket.once('chore:changed', resolve),
      );

      await away(memberA, tomorrow, tomorrow);
      const id = await create();
      expect((await changed).roomId).toBe(roomId);

      expect(await turnsOf(id)).toHaveLength(28);
      expect(await assignees(id, 5)).toEqual([
        memberB,
        memberA,
        memberC,
        memberB,
        memberA,
      ]);
      expect(await inbox(userC, 'chore.assigned')).toHaveLength(1);
      // The creator is not told about their own rotation.
      expect(await inbox(userB, 'chore.assigned')).toHaveLength(0);

      const now = new Date();
      expect(await rotations.createUpcomingTurns(now, roomId)).toEqual({
        created: 0,
        failed: 0,
      });
      const later = new Date(now.getTime() + 3 * DAY);
      await rotations.createUpcomingTurns(later, roomId);
      await rotations.createUpcomingTurns(later, roomId);
      const turns = await turnsOf(id);
      expect(turns).toHaveLength(30);
      expect(new Set(turns.map((turn) => turn.periodStart)).size).toBe(30);

      const roster = await http()
        .get(`${path()}/roster`)
        .auth(token(userC), { type: 'bearer' })
        .expect(200);
      expect(roster.body).toHaveLength(30);
      expect((roster.body as unknown[])[0]).toMatchObject({
        choreId: turns[0].id,
        rotationId: id,
        status: 'TODO',
        assignee: { id: memberB, name: 'Bình' },
      });
      // The chore list only shows the coming week.
      const list = await http()
        .get(`/api/v1/rooms/${roomId}/chores?limit=100`)
        .auth(token(userC), { type: 'bearer' })
        .expect(200);
      const listed = (list.body as { items: unknown[] }).items.length;
      expect(listed).toBeGreaterThanOrEqual(6);
      expect(listed).toBeLessThanOrEqual(7);
    } finally {
      socket.disconnect();
    }
  });

  it('supports every N weeks and months', async () => {
    const weekly = await create({ cadence: 'WEEKLY', interval: 2 });
    expect((await turnsOf(weekly)).map((turn) => turn.periodStart)).toEqual([
      tomorrow,
      addDays(tomorrow, 14),
      addDays(tomorrow, 28),
    ]);
    const monthly = await create({ cadence: 'MONTHLY', interval: 1 });
    expect(await assignees(monthly, 9)).toEqual([memberA, memberB, memberC]);
  });

  it('leaves a turn open and tells the owner when everyone is away', async () => {
    await away(memberA, tomorrow, tomorrow);
    await away(memberC, tomorrow, addDays(tomorrow, 2));
    const id = await create({ memberIds: [memberA, memberC] });
    expect(await assignees(id, 3)).toEqual([null, memberA, memberA]);
    expect(await inbox(userA, 'chore.unassigned')).toHaveLength(1);
  });

  it('edits, pauses and deletes a rotation', async () => {
    const id = await create({ description: 'Cả phòng khách' });
    const before = await turnsOf(id);

    // Text changes keep the same chores.
    await patch(id, { title: 'Lau nhà', description: null }).expect(200);
    const renamed = await turnsOf(id);
    expect(renamed.map((turn) => turn.id)).toEqual(
      before.map((turn) => turn.id),
    );
    expect(renamed[0]).toMatchObject({ title: 'Lau nhà', description: null });

    // A new order starts from its first member.
    await patch(id, { memberIds: [memberC, memberA] }).expect(200);
    expect(await assignees(id, 3)).toEqual([memberC, memberA, memberC]);

    await patch(id, { cadence: 'WEEKLY' }).expect(200);
    expect((await turnsOf(id)).map((turn) => turn.periodStart)).toEqual(
      [0, 7, 14, 21].map((days) => addDays(tomorrow, days)),
    );

    await patch(id, { enabled: false }).expect(200);
    expect(await turnsOf(id)).toHaveLength(0);
    await rotations.createUpcomingTurns(new Date(), roomId);
    expect(await turnsOf(id)).toHaveLength(0);
    await patch(id, { enabled: true }).expect(200);
    expect(await assignees(id, 2)).toEqual([memberC, memberA]);

    // A submitted chore stays after the rotation is gone.
    const [done] = await turnsOf(id);
    await db
      .update(chores)
      .set({ status: 'DONE' })
      .where(eq(chores.id, done.id));
    await http()
      .delete(`${path()}/${id}`)
      .auth(token(userB), { type: 'bearer' })
      .expect(204);
    expect((await turnsOf(id)).map((turn) => turn.id)).toEqual([done.id]);
    const list = await http()
      .get(path())
      .auth(token(userB), { type: 'bearer' })
      .expect(200);
    expect(list.body).toEqual({ items: [], canAssign: true });
    await patch(id, { enabled: true }).expect(404);
  });

  it('does not recreate a single deleted turn', async () => {
    const id = await create();
    const [first] = await turnsOf(id);
    await http()
      .delete(`/api/v1/rooms/${roomId}/chores/${first.id}`)
      .auth(token(userB), { type: 'bearer' })
      .expect(204);
    await rotations.createUpcomingTurns(new Date(), roomId);
    await patch(id, { dueTime: '21:00' }).expect(200);
    const turns = await turnsOf(id);
    expect(turns).toHaveLength(27);
    expect(turns[0].assigneeMemberId).toBe(memberB);
  });

  it('reminds assignees of turns due in the next 24 hours', async () => {
    const id = await create();
    const [first] = await turnsOf(id);
    await rotations.remindDueTurns(
      new Date(first.dueAt.getTime() - DAY / 2),
      roomId,
    );
    expect(await inbox(userA, 'chore.due')).toHaveLength(1);
    expect(await inbox(userB, 'chore.due')).toHaveLength(0);
  });

  it('warns a member whose absence covers their chores', async () => {
    const id = await create({ memberIds: [memberC, memberB] });
    const request = (startDate: string, endDate: string) =>
      http()
        .post(`/api/v1/rooms/${roomId}/absences`)
        .auth(token(userC), { type: 'bearer' })
        .send({ startDate, endDate, reason: 'HOMETOWN' })
        .expect(201);

    // Their turns are the 1st, 3rd, 5th… day.
    const free = await request(addDays(tomorrow, 1), addDays(tomorrow, 1));
    expect(free.body).toMatchObject({ choreConflicts: [] });
    expect(await inbox(userC, 'chore.absence')).toHaveLength(0);

    const busy = await request(addDays(tomorrow, 2), addDays(tomorrow, 4));
    const { id: absenceId, choreConflicts } = busy.body as {
      id: string;
      choreConflicts: { title: string }[];
    };
    expect(choreConflicts.map((chore) => chore.title)).toEqual([
      'Quét nhà',
      'Quét nhà',
    ]);
    const [warning] = await inbox(userC, 'chore.absence');
    expect(warning.payload).toMatchObject({
      title: 'Bạn có 2 việc nhà trong lúc vắng',
    });

    await http()
      .post(`/api/v1/rooms/${roomId}/absences/${absenceId}/approve`)
      .auth(token(userA), { type: 'bearer' })
      .expect(200);
    const [approved] = await inbox(userC, 'absence.approved');
    expect((approved.payload as { body: string }).body).toContain(
      'Bạn còn 2 việc nhà chưa đổi ca.',
    );
    // The turns stay theirs until they swap them.
    expect((await assignees(id, 3))[2]).toBe(memberC);
  });

  // Last: it takes Chi out of the room.
  it('gives the turns of a removed member to the others', async () => {
    const id = await create();
    await http()
      .delete(`/api/v1/rooms/${roomId}/members/${memberC}`)
      .auth(token(userA), { type: 'bearer' })
      .expect((response) => expect([200, 204]).toContain(response.status));
    const turns = await turnsOf(id);
    expect(turns).toHaveLength(28);
    expect(await assignees(id, 4)).toEqual([
      memberA,
      memberB,
      memberA,
      memberB,
    ]);
  });
});
