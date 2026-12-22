import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, asc, eq, inArray } from 'drizzle-orm';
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
import {
  addDays,
  mondayOfWeek,
} from '../src/modules/chores/rotation-schedule.js';
import { RotationsService } from '../src/modules/chores/rotations.service.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

describe('Chore rotations (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let rotationsService: RotationsService;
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
    rotationsService = app.get(RotationsService);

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

  it('enforces chore.assign permissions and validates memberIds (403, 400, 422)', async () => {
    // No chore.assign -> 403
    await http()
      .post(path())
      .auth(token(userC), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        priority: 'NORMAL',
        dueWeekday: 2,
        dueTime: '20:00',
        memberIds: [memberA, memberB],
      })
      .expect(403);

    // Empty memberIds -> 400
    await http()
      .post(path())
      .auth(token(userB), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        priority: 'NORMAL',
        dueWeekday: 2,
        dueTime: '20:00',
        memberIds: [],
      })
      .expect(400);

    // Duplicate memberIds -> 400
    await http()
      .post(path())
      .auth(token(userB), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        priority: 'NORMAL',
        dueWeekday: 2,
        dueTime: '20:00',
        memberIds: [memberA, memberA.toUpperCase()],
      })
      .expect(400);

    // Former member -> 422
    await http()
      .post(path())
      .auth(token(userB), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        priority: 'NORMAL',
        dueWeekday: 2,
        dueTime: '20:00',
        memberIds: [memberA, formerMember],
      })
      .expect(422);

    // Member from another room -> 422
    await http()
      .post(path())
      .auth(token(userB), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        priority: 'NORMAL',
        dueWeekday: 2,
        dueTime: '20:00',
        memberIds: [memberA, otherMember],
      })
      .expect(422);
  });

  it('skips absent member while preserving queue position, stays idempotent on double run, and emits chore:changed + notification', async () => {
    const week1 = mondayOfWeek(currentLocalDate());
    const week2 = addDays(week1, 7);

    // Create rotation with queue [A, B, C]
    const created = await http()
      .post(path())
      .auth(token(userB), { type: 'bearer' })
      .send({
        title: 'Đổ rác',
        description: 'Mang rác xuống hầm',
        priority: 'HIGH',
        dueWeekday: 3,
        dueTime: '20:00',
        memberIds: [memberA, memberB, memberC],
      })
      .expect(201);
    const rotationId = (created.body as { id: string }).id;
    expect(created.body).toMatchObject({
      title: 'Đổ rác',
      dueWeekday: 3,
      dueTime: '20:00',
      enabled: true,
      members: [
        { id: memberA, name: 'An', position: 1 },
        { id: memberB, name: 'Bình', position: 2 },
        { id: memberC, name: 'Chi', position: 3 },
      ],
    });

    // Member C (no chore.assign) can view list and roster, canAssign = false
    const listed = await http()
      .get(path())
      .auth(token(userC), { type: 'bearer' })
      .expect(200);
    expect(listed.body).toMatchObject({ canAssign: false });

    // Approved absence for A during week1
    await db.insert(absences).values({
      roomId,
      memberId: memberA,
      startDate: week1,
      endDate: addDays(week1, 2),
      reason: 'HOMETOWN',
      status: 'APPROVED',
      reviewedByMemberId: memberA,
      resolvedAt: new Date(),
    });

    // Connect socket to observe chore:changed
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: token(userC) },
      transports: ['websocket'],
    });
    await new Promise<void>((resolve, reject) => {
      socket.once('connect', () => {
        socket.emit('room:join', { roomId }, (ack: { ok?: boolean }) => {
          if (ack?.ok) resolve();
          else reject(new Error('Failed to join room socket'));
        });
      });
      socket.once('connect_error', reject);
    });
    const changedEvent = new Promise<{ roomId: string; choreId: string }>(
      (resolve) => socket.once('chore:changed', resolve),
    );

    try {
      // Run job for week1 -> A is absent, so B is assigned; queue becomes [A, C, B]
      const firstRun = await rotationsService.generateForWeek(week1);
      expect(firstRun.created).toBeGreaterThanOrEqual(1);
      const event = await changedEvent;
      expect(event.roomId).toBe(roomId);

      // Run job a SECOND time for week1 -> strictly idempotent (no new chore, no extra rotation)
      await rotationsService.generateForWeek(week1);

      const week1Chores = await db
        .select()
        .from(chores)
        .where(
          and(eq(chores.rotationId, rotationId), eq(chores.periodStart, week1)),
        );
      expect(week1Chores).toHaveLength(1);
      expect(week1Chores[0].assigneeMemberId).toBe(memberB);

      const queueAfterWeek1 = await db
        .select({
          memberId: choreRotationMembers.memberId,
          position: choreRotationMembers.position,
        })
        .from(choreRotationMembers)
        .where(eq(choreRotationMembers.rotationId, rotationId))
        .orderBy(asc(choreRotationMembers.position));
      expect(queueAfterWeek1).toEqual([
        { memberId: memberA, position: 1 },
        { memberId: memberC, position: 2 },
        { memberId: memberB, position: 3 },
      ]);

      // Notification sent to userB (assignee)
      const bNotifs = await db
        .select()
        .from(notifications)
        .where(
          and(
            eq(notifications.roomId, roomId),
            eq(notifications.userId, userB),
            eq(notifications.type, 'chore.assigned'),
          ),
        );
      expect(bNotifs.length).toBeGreaterThanOrEqual(1);

      // Roster shows week1 (projected: false -> B) and week2 (projected: true -> A)
      const rosterRes = await http()
        .get(`${path()}/roster?weeks=4`)
        .auth(token(userC), { type: 'bearer' })
        .expect(200);
      const entries = (
        rosterRes.body as {
          periodStart: string;
          rotationId: string;
          assignee: { id: string } | null;
          projected: boolean;
        }[]
      ).filter((item) => item.rotationId === rotationId);
      expect(entries.map((e) => [e.periodStart, e.assignee?.id, e.projected])).toEqual([
        [week1, memberB, false],
        [week2, memberA, true],
        [addDays(week1, 14), memberC, true],
        [addDays(week1, 21), memberB, true],
      ]);

      // Week 2: A is back -> A gets assigned!
      await rotationsService.generateForWeek(week2);
      const [week2Chore] = await db
        .select()
        .from(chores)
        .where(
          and(eq(chores.rotationId, rotationId), eq(chores.periodStart, week2)),
        );
      expect(week2Chore.assigneeMemberId).toBe(memberA);
    } finally {
      socket.disconnect();
    }
  });

  it('creates an unassigned chore and notifies owner when everyone is absent, and skips disabled rotations', async () => {
    const week3 = addDays(mondayOfWeek(currentLocalDate()), 14);
    const week4 = addDays(mondayOfWeek(currentLocalDate()), 21);

    const created = await http()
      .post(path())
      .auth(token(userA), { type: 'bearer' })
      .send({
        title: 'Lau nhà',
        priority: 'LOW',
        dueWeekday: 6,
        dueTime: '09:30',
        memberIds: [memberA, memberB],
      })
      .expect(201);
    const rotationId = (created.body as { id: string }).id;

    // Both A and B have approved absences in week3
    await db.insert(absences).values([
      {
        roomId,
        memberId: memberA,
        startDate: week3,
        endDate: addDays(week3, 3),
        reason: 'TRAVEL',
        status: 'APPROVED',
        reviewedByMemberId: memberA,
        resolvedAt: new Date(),
      },
      {
        roomId,
        memberId: memberB,
        startDate: addDays(week3, 1),
        endDate: addDays(week3, 4),
        reason: 'HOMETOWN',
        status: 'APPROVED',
        reviewedByMemberId: memberA,
        resolvedAt: new Date(),
      },
    ]);

    await rotationsService.generateForWeek(week3);

    const [unassignedChore] = await db
      .select()
      .from(chores)
      .where(
        and(eq(chores.rotationId, rotationId), eq(chores.periodStart, week3)),
      );
    expect(unassignedChore).toBeDefined();
    expect(unassignedChore.assigneeMemberId).toBeNull();

    // Owner (userA) notified with chore.unassigned
    const ownerNotifs = await db
      .select()
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.userId, userA),
          eq(notifications.type, 'chore.unassigned'),
        ),
      );
    expect(ownerNotifs.length).toBeGreaterThanOrEqual(1);

    // Disable rotation via PATCH -> week4 must NOT generate a chore
    await http()
      .patch(`${path()}/${rotationId}`)
      .auth(token(userB), { type: 'bearer' })
      .send({ enabled: false, title: 'Lau nhà chung' })
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ enabled: false, title: 'Lau nhà chung' }),
      );

    // Member C cannot PATCH -> 403
    await http()
      .patch(`${path()}/${rotationId}`)
      .auth(token(userC), { type: 'bearer' })
      .send({ enabled: true })
      .expect(403);

    await rotationsService.generateForWeek(week4);
    const week4Chores = await db
      .select()
      .from(chores)
      .where(
        and(eq(chores.rotationId, rotationId), eq(chores.periodStart, week4)),
      );
    expect(week4Chores).toHaveLength(0);
  });
});
