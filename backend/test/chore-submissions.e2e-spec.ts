import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray } from 'drizzle-orm';
import { io, type Socket } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  choreRotationMembers,
  choreRotations,
  choreSubmissions,
  chores,
  files,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

describe('Chore completion submissions (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let storageDir: string;
  let baseUrl: string;
  let roomId: string;
  let otherRoomId: string;
  let memberOwner: string;
  let memberAssigner: string;
  let memberPlain: string;
  let memberUnused: string;

  const userOwner = randomUUID(); // OWNER
  const userAssigner = randomUUID(); // MEMBER with chore.assign
  const userPlain = randomUUID(); // MEMBER without chore.assign
  const userUnused = randomUUID(); // MEMBER with 0 approved chores -> rate null
  const userLeaver = randomUUID(); // MEMBER who is removed in the last tests
  const people = [userOwner, userAssigner, userPlain, userUnused, userLeaver];
  const roomIds: string[] = [];

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const base = (room = roomId) => `/api/v1/rooms/${room}/chores`;

  async function addMember(
    targetRoom: string,
    userId: string,
    permissions: string[],
  ) {
    const [row] = await db
      .insert(roomMembers)
      .values({ roomId: targetRoom, userId, permissions })
      .returning({ id: roomMembers.id });
    await db
      .insert(memberBalances)
      .values({ roomId: targetRoom, memberId: row.id });
    return row.id;
  }

  async function uploadImage(userId: string, targetRoom = roomId) {
    const { body } = await http()
      .post('/api/v1/files')
      .auth(token(userId), { type: 'bearer' })
      .field('roomId', targetRoom)
      .attach('file', png, { filename: 'proof.png', contentType: 'image/png' })
      .expect(201);
    return (body as { id: string }).id;
  }

  async function createChore(
    assigneeMemberId: string,
    title: string,
    dueAt = new Date(Date.now() + 2 * 86_400_000),
  ) {
    const [row] = await db
      .insert(chores)
      .values({
        roomId,
        assignedByMemberId: memberOwner,
        assigneeMemberId,
        title,
        priority: 'NORMAL',
        dueAt,
        status: 'TODO',
      })
      .returning({ id: chores.id });
    return row.id;
  }

  beforeAll(async () => {
    storageDir = await mkdtemp(join(tmpdir(), 'rummate-f22-'));
    vi.stubEnv('JWT_ACCESS_SECRET', 'f22-e2e-only-secret-key-12345678');
    vi.stubEnv('STORAGE_DIR', storageDir);
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    const addr = app.getHttpServer().address();
    if (!addr || typeof addr === 'string') {
      throw new Error('Unexpected server address');
    }
    baseUrl = `http://127.0.0.1:${addr.port}`;
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      people.map((id, i) => ({
        id,
        displayName: ['Chi', 'An', 'Bình', 'Dũng', 'Giang'][i],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );

    const { body: room } = await http()
      .post('/api/v1/rooms')
      .auth(token(userOwner), { type: 'bearer' })
      .send({ name: 'Phòng F22 E2E', maxMembers: 6 })
      .expect(201);
    roomId = (room as { id: string }).id;
    roomIds.push(roomId);

    const { body: otherRoom } = await http()
      .post('/api/v1/rooms')
      .auth(token(userOwner), { type: 'bearer' })
      .send({ name: 'Phòng khác E2E', maxMembers: 6 })
      .expect(201);
    otherRoomId = (otherRoom as { id: string }).id;
    roomIds.push(otherRoomId);

    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, userOwner)),
      );
    memberOwner = ownerRow.id;
    memberAssigner = await addMember(roomId, userAssigner, ['chore.assign']);
    memberPlain = await addMember(roomId, userPlain, []);
    memberUnused = await addMember(roomId, userUnused, []);
  });

  afterAll(async () => {
    try {
      if (!db) return;
      await db.transaction(async (tx) => {
        if (roomIds.length > 0) {
          await tx
            .delete(notifications)
            .where(inArray(notifications.roomId, roomIds));
          await tx
            .delete(choreSubmissions)
            .where(inArray(choreSubmissions.roomId, roomIds));
          await tx.delete(chores).where(inArray(chores.roomId, roomIds));
          const rotationIds = tx
            .select({ id: choreRotations.id })
            .from(choreRotations)
            .where(inArray(choreRotations.roomId, roomIds));
          await tx
            .delete(choreRotationMembers)
            .where(inArray(choreRotationMembers.rotationId, rotationIds));
          await tx
            .delete(choreRotations)
            .where(inArray(choreRotations.roomId, roomIds));
          await tx.delete(files).where(inArray(files.roomId, roomIds));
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
      await rm(storageDir, { recursive: true, force: true });
      vi.unstubAllEnvs();
    }
  });

  it('validates input, enforces submit/review permissions, blocks self-review, and emits socket + notifications', async () => {
    const events: Array<{ roomId: string; choreId: string }> = [];
    const socket: Socket = io(`${baseUrl}/chat`, {
      auth: { token: token(userOwner) },
      transports: ['websocket'],
    });
    await new Promise<void>((resolve, reject) => {
      socket.on('connect', () => {
        socket.emit('room:join', { roomId }, (ack: { ok?: boolean }) =>
          ack?.ok ? resolve() : reject(new Error('room:join failed')),
        );
      });
      socket.on('connect_error', reject);
    });
    socket.on('chore:changed', (payload) => events.push(payload));

    try {
      const choreId = await createChore(memberAssigner, 'Lau sàn');
      const photoId = await uploadImage(userAssigner);
      const foreignPhotoId = await uploadImage(userOwner, otherRoomId);

      // Missing photoFileId -> 400
      await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({})
        .expect(400);

      // Foreign room photo -> 422
      await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ photoFileId: foreignPhotoId })
        .expect(422);

      // Non-assignee cannot submit -> 403
      await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userPlain), { type: 'bearer' })
        .send({ photoFileId: photoId })
        .expect(403);

      // Assignee submits -> 201, SUBMITTED
      const { body: sub1 } = await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ photoFileId: photoId, note: 'Đã lau xong' })
        .expect(201);
      expect(sub1.status).toBe('PENDING');
      expect(sub1.choreStatus).toBe('SUBMITTED');
      expect(sub1.photoUrl).toContain('/files/');

      // Submitting while SUBMITTED -> 409
      await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ photoFileId: photoId })
        .expect(409);

      // Non-reviewer cannot approve -> 403
      await http()
        .post(`${base()}/${choreId}/submissions/${sub1.id as string}/approve`)
        .auth(token(userPlain), { type: 'bearer' })
        .expect(403);

      // Submitter with chore.assign cannot self-approve or self-redo -> 403
      await http()
        .post(`${base()}/${choreId}/submissions/${sub1.id as string}/approve`)
        .auth(token(userAssigner), { type: 'bearer' })
        .expect(403);
      await http()
        .post(`${base()}/${choreId}/submissions/${sub1.id as string}/redo`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ reviewNote: 'Tự làm lại' })
        .expect(403);

      // Blank reviewNote -> 400
      await http()
        .post(`${base()}/${choreId}/submissions/${sub1.id as string}/redo`)
        .auth(token(userOwner), { type: 'bearer' })
        .send({ reviewNote: '   ' })
        .expect(400);

      // Owner requests redo -> 200, chore back to TODO
      const { body: redone } = await http()
        .post(`${base()}/${choreId}/submissions/${sub1.id as string}/redo`)
        .auth(token(userOwner), { type: 'bearer' })
        .send({ reviewNote: 'Chưa lau gầm bàn' })
        .expect(200);
      expect(redone.status).toBe('REJECTED');
      expect(redone.choreStatus).toBe('TODO');
      expect(redone.reviewNote).toBe('Chưa lau gầm bàn');

      // Assignee resubmits -> 201
      const { body: sub2 } = await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ photoFileId: photoId, note: 'Đã lau kỹ lại' })
        .expect(201);

      // History keeps both attempts, newest first
      const { body: history } = await http()
        .get(`${base()}/${choreId}/submissions`)
        .auth(token(userPlain), { type: 'bearer' })
        .expect(200);
      expect(history).toHaveLength(2);
      expect(history[0].id).toBe(sub2.id);
      expect(history[1].id).toBe(sub1.id);
      expect(history[1].reviewNote).toBe('Chưa lau gầm bàn');

      // Owner approves -> 200, DONE
      const { body: approved } = await http()
        .post(`${base()}/${choreId}/submissions/${sub2.id as string}/approve`)
        .auth(token(userOwner), { type: 'bearer' })
        .expect(200);
      expect(approved.status).toBe('APPROVED');
      expect(approved.choreStatus).toBe('DONE');

      // Submitting after DONE -> 409
      await http()
        .post(`${base()}/${choreId}/submissions`)
        .auth(token(userAssigner), { type: 'bearer' })
        .send({ photoFileId: photoId })
        .expect(409);

      // Verify detail route works and wasn't shadowed by /stats
      const { body: detail } = await http()
        .get(`${base()}/${choreId}`)
        .auth(token(userAssigner), { type: 'bearer' })
        .expect(200);
      expect(detail.status).toBe('DONE');
      expect(detail.latestSubmission.id).toBe(sub2.id);
      expect(detail.canReview).toBe(false);
      expect(detail.canSubmit).toBe(false);

      await new Promise((r) => setTimeout(r, 150));
      expect(
        events.some((e) => e.roomId === roomId && e.choreId === choreId),
      ).toBe(true);

      const notifRows = await db
        .select({ type: notifications.type })
        .from(notifications)
        .where(eq(notifications.roomId, roomId));
      const types = new Set(notifRows.map((n) => n.type));
      expect(types.has('chore.submitted')).toBe(true);
      expect(types.has('chore.redo')).toBe(true);
      expect(types.has('chore.approved')).toBe(true);
    } finally {
      socket.disconnect();
    }
  });

  it('serializes concurrent approvals and auto-approves owner self-submissions', async () => {
    const choreId = await createChore(memberPlain, 'Rửa chén');
    const photoId = await uploadImage(userPlain);

    const { body: sub } = await http()
      .post(`${base()}/${choreId}/submissions`)
      .auth(token(userPlain), { type: 'bearer' })
      .send({ photoFileId: photoId })
      .expect(201);

    // Owner and delegated assigner approve simultaneously -> one 200, one 409
    const [r1, r2] = await Promise.all([
      http()
        .post(`${base()}/${choreId}/submissions/${sub.id as string}/approve`)
        .auth(token(userOwner), { type: 'bearer' }),
      http()
        .post(`${base()}/${choreId}/submissions/${sub.id as string}/approve`)
        .auth(token(userAssigner), { type: 'bearer' }),
    ]);
    expect([r1.status, r2.status].sort((a, b) => a - b)).toEqual([200, 409]);

    // Owner submits own chore -> auto-approved immediately
    const ownerChoreId = await createChore(memberOwner, 'Đổ rác');
    const ownerPhotoId = await uploadImage(userOwner);
    const { body: auto } = await http()
      .post(`${base()}/${ownerChoreId}/submissions`)
      .auth(token(userOwner), { type: 'bearer' })
      .send({ photoFileId: ownerPhotoId })
      .expect(201);
    expect(auto.status).toBe('APPROVED');
    expect(auto.choreStatus).toBe('DONE');
    expect(auto.reviewer.id).toBe(memberOwner);
  });

  it('tracks late approved chores and returns null rate for members with zero approved chores', async () => {
    // Late chore (due 1 day ago) assigned to memberPlain
    const lateChoreId = await createChore(
      memberPlain,
      'Quét ban công trễ',
      new Date(Date.now() - 86_400_000),
    );
    const photoId = await uploadImage(userPlain);
    const { body: lateSub } = await http()
      .post(`${base()}/${lateChoreId}/submissions`)
      .auth(token(userPlain), { type: 'bearer' })
      .send({ photoFileId: photoId })
      .expect(201);
    await http()
      .post(
        `${base()}/${lateChoreId}/submissions/${lateSub.id as string}/approve`,
      )
      .auth(token(userOwner), { type: 'bearer' })
      .expect(200);

    const { body: stats } = await http()
      .get(`${base()}/stats`)
      .auth(token(userPlain), { type: 'bearer' })
      .expect(200);
    expect(stats.windowDays).toBe(30);

    const items = stats.items as Array<{
      member: { id: string };
      approved: number;
      onTime: number;
      rate: number | null;
    }>;

    // memberPlain: 1 on-time (from test 2) + 1 late = 2 approved, 1 onTime, rate = 0.5
    const plainStat = items.find((i) => i.member.id === memberPlain);
    expect(plainStat).toMatchObject({ approved: 2, onTime: 1, rate: 0.5 });

    // memberAssigner: 1 on-time (from test 1) -> rate = 1
    const assignerStat = items.find((i) => i.member.id === memberAssigner);
    expect(assignerStat).toMatchObject({ approved: 1, onTime: 1, rate: 1 });

    // memberOwner: 1 auto-approved on-time (from test 2) -> rate = 1
    const ownerStat = items.find((i) => i.member.id === memberOwner);
    expect(ownerStat).toMatchObject({ approved: 1, onTime: 1, rate: 1 });

    // memberUnused: 0 approved -> rate = null
    const unusedStat = items.find((i) => i.member.id === memberUnused);
    expect(unusedStat).toMatchObject({ approved: 0, onTime: 0, rate: null });
  });

  describe('with rotations and members who leave', () => {
    const rotations = () => `/api/v1/rooms/${roomId}/rotations`;
    const asOwner = () => [token(userOwner), { type: 'bearer' }] as const;

    /** A daily rotation from tomorrow whose first turn `userId` has submitted. */
    async function submittedTurn(userId: string, memberId: string) {
      const startDate = new Date(Date.now() + 86_400_000).toLocaleDateString(
        'en-CA',
        { timeZone: 'Asia/Ho_Chi_Minh' },
      );
      const { body: rotation } = await http()
        .post(rotations())
        .auth(...asOwner())
        .send({
          title: 'Đổ rác',
          priority: 'NORMAL',
          cadence: 'DAILY',
          interval: 1,
          startDate,
          dueTime: '20:00',
          memberIds: [memberId, memberAssigner],
        })
        .expect(201);
      const rotationId = (rotation as { id: string }).id;
      const [turn] = await db
        .select({ id: chores.id })
        .from(chores)
        .where(
          and(
            eq(chores.rotationId, rotationId),
            eq(chores.assigneeMemberId, memberId),
          ),
        )
        .orderBy(chores.dueAt)
        .limit(1);
      const { body: submission } = await http()
        .post(`${base()}/${turn.id}/submissions`)
        .auth(token(userId), { type: 'bearer' })
        .send({ photoFileId: await uploadImage(userId) })
        .expect(201);
      return {
        rotationId,
        choreId: turn.id,
        submissionId: (submission as { id: string }).id,
      };
    }

    const redo = (choreId: string, submissionId: string) =>
      http()
        .post(`${base()}/${choreId}/submissions/${submissionId}/redo`)
        .auth(...asOwner())
        .send({ reviewNote: 'Làm lại giúp mình' })
        .expect(200);

    const readChore = async (id: string) => {
      const [row] = await db.select().from(chores).where(eq(chores.id, id));
      return row;
    };

    it('keeps a turn sent back for a redo when its rotation changes or is deleted', async () => {
      const turn = await submittedTurn(userPlain, memberPlain);
      await redo(turn.choreId, turn.submissionId);

      await http()
        .patch(`${rotations()}/${turn.rotationId}`)
        .auth(...asOwner())
        .send({ dueTime: '21:00' })
        .expect(200);
      expect(await readChore(turn.choreId)).toMatchObject({
        status: 'TODO',
        assigneeMemberId: memberPlain,
        deletedAt: null,
      });
      // The other upcoming turns were rebuilt, one per day.
      const turns = await db
        .select({ date: chores.periodStart })
        .from(chores)
        .where(eq(chores.rotationId, turn.rotationId));
      expect(turns.length).toBeGreaterThan(1);
      expect(new Set(turns.map((t) => t.date)).size).toBe(turns.length);

      await http()
        .delete(`${rotations()}/${turn.rotationId}`)
        .auth(...asOwner())
        .expect((res) => expect(res.status).toBeLessThan(300));
      const left = await db
        .select({ id: chores.id })
        .from(chores)
        .where(eq(chores.rotationId, turn.rotationId));
      expect(left).toEqual([{ id: turn.choreId }]);
    });

    it('removes a member with a redo, and unassigns a redo of someone who left', async () => {
      const memberLeaver = await addMember(roomId, userLeaver, []);
      const redone = await submittedTurn(userLeaver, memberLeaver);
      await redo(redone.choreId, redone.submissionId);
      const waiting = await submittedTurn(userLeaver, memberLeaver);

      await http()
        .delete(`/api/v1/rooms/${roomId}/members/${memberLeaver}`)
        .auth(...asOwner())
        .expect((res) => expect(res.status).toBeLessThan(300));

      await redo(waiting.choreId, waiting.submissionId);
      expect(await readChore(waiting.choreId)).toMatchObject({
        status: 'TODO',
        assigneeMemberId: null,
      });

      const reassign = (assigneeMemberId: string) =>
        http()
          .patch(`${base()}/${waiting.choreId}`)
          .auth(...asOwner())
          .send({ assigneeMemberId });
      await reassign(memberPlain).expect(200);
      // Held again, so it follows the rotation like any other turn.
      await reassign(memberAssigner).expect(409);
    });
  });
});
