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
  deviceTokens,
  eventParticipants,
  events,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import { EventsService } from '../src/modules/events/events.service.js';
import {
  PUSH_SENDER,
  type PushMessage,
  type PushSender,
} from '../src/modules/notifications/push-sender.js';

try {
  process.loadEnvFile('.env');
} catch {
  // CI supplies DATABASE_URL directly.
}

class FakePushSender implements PushSender {
  sent: PushMessage[] = [];

  send(messages: PushMessage[]) {
    this.sent.push(...messages);
    return Promise.resolve([]);
  }
}

describe('Events (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let eventsService: EventsService;
  const push = new FakePushSender();

  let baseUrl: string;
  let roomId: string;
  let otherRoomId: string;
  let ownerMemberId: string;
  let memberBId: string;
  let memberCId: string;
  let leavingMemberId: string;
  let outsiderMemberId: string;

  const ownerUserId = randomUUID(); // An (OWNER)
  const userBId = randomUUID(); // Bình (MEMBER)
  const userCId = randomUUID(); // Chi (MEMBER)
  const leavingUserId = randomUUID(); // Dũng (MEMBER, removed later)
  const outsiderUserId = randomUUID(); // Em (other room)
  const allUserIds = [
    ownerUserId,
    userBId,
    userCId,
    leavingUserId,
    outsiderUserId,
  ];
  const roomIds: string[] = [];

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (suffix = '') => `/api/v1/rooms/${roomId}/events${suffix}`;
  const settle = () => new Promise((resolve) => setTimeout(resolve, 100));

  async function addMember(targetRoomId: string, userId: string) {
    const [row] = await db
      .insert(roomMembers)
      .values({ roomId: targetRoomId, userId })
      .returning({ id: roomMembers.id });
    await db
      .insert(memberBalances)
      .values({ roomId: targetRoomId, memberId: row.id });
    return row.id;
  }

  async function connectRoomSocket(userId: string): Promise<Socket> {
    const socket = io(`${baseUrl}/chat`, {
      auth: { token: token(userId) },
      transports: ['websocket'],
      forceNew: true,
    });
    await new Promise<void>((resolve, reject) => {
      socket.once('connect', () => {
        socket.emit(
          'room:join',
          { roomId },
          (ack: { ok?: boolean; error?: string }) => {
            if (ack?.ok) resolve();
            else reject(new Error(ack?.error ?? 'join failed'));
          },
        );
      });
      socket.once('connect_error', reject);
    });
    return socket;
  }

  function waitForEventChanged(
    socket: Socket,
    expectedEventId?: string,
  ): Promise<{ roomId: string; eventId: string }> {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(
        () => reject(new Error('Timed out waiting for event:changed')),
        4_000,
      );
      const handler = (payload: { roomId: string; eventId: string }) => {
        if (expectedEventId && payload.eventId !== expectedEventId) return;
        clearTimeout(timer);
        socket.off('event:changed', handler);
        resolve(payload);
      };
      socket.on('event:changed', handler);
    });
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'events-e2e-only-secret-key-12345');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    })
      .overrideProvider(PUSH_SENDER)
      .useValue(push)
      .compile();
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
    eventsService = app.get(EventsService);

    await db.insert(users).values(
      allUserIds.map((id, index) => ({
        id,
        displayName: ['An', 'Bình', 'Chi', 'Dũng', 'Em'][index],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );

    const { body: mainRoom } = await http()
      .post('/api/v1/rooms')
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ name: 'Phòng sự kiện E2E', maxMembers: 6 })
      .expect(201);
    roomId = (mainRoom as { id: string }).id;
    roomIds.push(roomId);

    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, ownerUserId)),
      );
    ownerMemberId = ownerRow.id;
    memberBId = await addMember(roomId, userBId);
    memberCId = await addMember(roomId, userCId);
    leavingMemberId = await addMember(roomId, leavingUserId);

    const { body: secondRoom } = await http()
      .post('/api/v1/rooms')
      .auth(token(outsiderUserId), { type: 'bearer' })
      .send({ name: 'Phòng khác', maxMembers: 4 })
      .expect(201);
    otherRoomId = (secondRoom as { id: string }).id;
    roomIds.push(otherRoomId);
    const [outsiderRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, otherRoomId),
          eq(roomMembers.userId, outsiderUserId),
        ),
      );
    outsiderMemberId = outsiderRow.id;

    // Register fake FCM tokens so we can assert push delivery too.
    await db.insert(deviceTokens).values([
      { userId: ownerUserId, fcmToken: `tok-owner-${roomId}` },
      { userId: userBId, fcmToken: `tok-b-${roomId}` },
      { userId: userCId, fcmToken: `tok-c-${roomId}` },
    ]);
  });

  afterAll(async () => {
    try {
      if (db) {
        await db.transaction(async (tx) => {
          if (roomIds.length > 0) {
            await tx
              .delete(notifications)
              .where(inArray(notifications.roomId, roomIds));
            await tx
              .delete(eventParticipants)
              .where(inArray(eventParticipants.roomId, roomIds));
            await tx.delete(events).where(inArray(events.roomId, roomIds));
            await tx
              .delete(memberBalances)
              .where(inArray(memberBalances.roomId, roomIds));
            await tx.delete(invites).where(inArray(invites.roomId, roomIds));
            await tx
              .delete(roomMembers)
              .where(inArray(roomMembers.roomId, roomIds));
            await tx.delete(rooms).where(inArray(rooms.id, roomIds));
          }
          await tx
            .delete(deviceTokens)
            .where(inArray(deviceTokens.userId, allUserIds));
          await tx.delete(users).where(inArray(users.id, allUserIds));
        });
      }
    } finally {
      await app?.close();
    }
  });

  it('rejects invalid input with 400 and inactive/foreign participants with 422', async () => {
    // Blank title
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: '   ',
        startsAt: '2026-12-10T19:00:00+07:00',
      })
      .expect(400);

    // endsAt == startsAt
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00+07:00',
        endsAt: '2026-12-10T19:00:00+07:00',
      })
      .expect(400);

    // endsAt < startsAt
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00+07:00',
        endsAt: '2026-12-10T18:00:00+07:00',
      })
      .expect(400);

    // remindBeforeMin <= 0
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00+07:00',
        remindBeforeMin: 0,
      })
      .expect(400);

    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00+07:00',
        remindBeforeMin: -15,
      })
      .expect(400);

    // Invalid timestamp without offset
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00',
      })
      .expect(400);

    // Invalid month query
    await http()
      .get(path('?month=2026-13'))
      .auth(token(userBId), { type: 'bearer' })
      .expect(400);

    // Foreign participant -> 422
    await http()
      .post(path())
      .auth(token(userBId), { type: 'bearer' })
      .send({
        title: 'Họp phòng',
        startsAt: '2026-12-10T19:00:00+07:00',
        participantMemberIds: [outsiderMemberId],
      })
      .expect(422);
  });

  it('creates events, notifies chosen participants, emits event:changed, and enforces permissions', async () => {
    const socket = await connectRoomSocket(ownerUserId);
    try {
      push.sent = [];
      const createdSignal = waitForEventChanged(socket);

      // Regular member Bình creates an event selecting himself and Chi (with duplicate ID)
      const { body: created } = await http()
        .post(path())
        .auth(token(userBId), { type: 'bearer' })
        .send({
          title: 'Họp phòng cuối tháng',
          description: 'Chia lại lịch trực và tiền điện nước',
          location: 'Phòng khách',
          startsAt: '2026-12-20T19:30:00+07:00',
          endsAt: '2026-12-20T21:00:00+07:00',
          remindBeforeMin: 30,
          participantMemberIds: [memberBId, memberCId, memberCId],
        })
        .expect(201);

      const ev = created as {
        id: string;
        participantCount: number;
        isJoined: boolean;
        canManage: boolean;
        participants: Array<{ memberId: string }>;
      };
      expect(ev.participantCount).toBe(2);
      expect(ev.isJoined).toBe(true);
      expect(ev.canManage).toBe(true);
      expect(ev.participants.map((p) => p.memberId).sort()).toEqual(
        [memberBId, memberCId].sort(),
      );

      const socketPayload = await createdSignal;
      expect(socketPayload).toEqual({ roomId, eventId: ev.id });

      await settle();
      // Only Chi (not creator Bình, not unselected An) gets event.created notification
      const createdNotifs = await db
        .select()
        .from(notifications)
        .where(
          and(
            eq(notifications.roomId, roomId),
            eq(notifications.type, 'event.created'),
          ),
        );
      const forThisEvent = createdNotifs.filter(
        (n) => (n.payload as Record<string, string>).eventId === ev.id,
      );
      expect(forThisEvent).toHaveLength(1);
      expect(forThisEvent[0].userId).toBe(userCId);

      // Chi (neither creator nor owner) cannot PATCH or DELETE -> 403
      await http()
        .patch(path(`/${ev.id}`))
        .auth(token(userCId), { type: 'bearer' })
        .send({ title: 'Sửa trái phép' })
        .expect(403);

      await http()
        .delete(path(`/${ev.id}`))
        .auth(token(userCId), { type: 'bearer' })
        .expect(403);

      // Non-nullable title/startsAt cannot be null on PATCH -> 400
      await http()
        .patch(path(`/${ev.id}`))
        .auth(token(userBId), { type: 'bearer' })
        .send({ title: null })
        .expect(400);

      // Creator can PATCH (clear optional location with null, add owner An to participants)
      const patchedSignal = waitForEventChanged(socket, ev.id);
      const { body: patched } = await http()
        .patch(path(`/${ev.id}`))
        .auth(token(userBId), { type: 'bearer' })
        .send({
          title: 'Họp phòng chốt sổ',
          location: null,
          participantMemberIds: [ownerMemberId, memberBId, memberCId],
        })
        .expect(200);
      expect((patched as { title: string }).title).toBe('Họp phòng chốt sổ');
      expect((patched as { location: string | null }).location).toBeNull();
      expect((patched as { participantCount: number }).participantCount).toBe(
        3,
      );
      await patchedSignal;

      await settle();
      // Newly added participant An receives event.created; Chi does not get duplicated
      const afterPatchNotifs = (
        await db
          .select()
          .from(notifications)
          .where(
            and(
              eq(notifications.roomId, roomId),
              eq(notifications.type, 'event.created'),
            ),
          )
      ).filter((n) => (n.payload as Record<string, string>).eventId === ev.id);
      expect(afterPatchNotifs.map((n) => n.userId).sort()).toEqual(
        [ownerUserId, userCId].sort(),
      );

      // Owner can edit and delete someone else's event
      const deleteSignal = waitForEventChanged(socket, ev.id);
      await http()
        .delete(path(`/${ev.id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
      await deleteSignal;

      // Deleted event returns 404
      await http()
        .get(path(`/${ev.id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(404);
    } finally {
      socket.disconnect();
    }
  });

  it('orders monthly events earliest first and respects Asia/Ho_Chi_Minh boundaries', async () => {
    // 23:30 on Dec 31 Vietnam time -> must belong to 2026-12 and NOT 2027-01
    const { body: lateDec } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Đếm ngược giao thừa',
        startsAt: '2026-12-31T23:30:00+07:00',
      })
      .expect(201);

    // Earlier event in Dec
    const { body: midDec } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Thợ sửa máy lạnh',
        startsAt: '2026-12-05T09:00:00+07:00',
        endsAt: '2026-12-05T11:00:00+07:00',
      })
      .expect(201);

    // Multi-day event crossing Nov 30 -> Dec 1 02:00
    const { body: crossMonth } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Tiệc tất niên xuyên đêm',
        startsAt: '2026-11-30T22:00:00+07:00',
        endsAt: '2026-12-01T02:00:00+07:00',
      })
      .expect(201);

    // Event ending right at Dec 1 00:00 -> belongs ONLY to 2026-11
    const { body: novOnly } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Dọn phòng tháng 11',
        startsAt: '2026-11-30T20:00:00+07:00',
        endsAt: '2026-12-01T00:00:00+07:00',
      })
      .expect(201);

    const { body: decList } = await http()
      .get(path('?month=2026-12'))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const decIds = (decList as { items: Array<{ id: string }> }).items.map(
      (item) => item.id,
    );
    expect(decIds).toEqual([
      (crossMonth as { id: string }).id,
      (midDec as { id: string }).id,
      (lateDec as { id: string }).id,
    ]);
    expect(decIds).not.toContain((novOnly as { id: string }).id);

    const { body: janList } = await http()
      .get(path('?month=2027-01'))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const janIds = (janList as { items: Array<{ id: string }> }).items.map(
      (item) => item.id,
    );
    expect(janIds).not.toContain((lateDec as { id: string }).id);

    const { body: novList } = await http()
      .get(path('?month=2026-11'))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const novIds = (novList as { items: Array<{ id: string }> }).items.map(
      (item) => item.id,
    );
    expect(novIds).toEqual([
      (novOnly as { id: string }).id,
      (crossMonth as { id: string }).id,
    ]);
  });

  it('handles idempotent join and leave', async () => {
    const { body: created } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Ăn lẩu cuối tuần',
        startsAt: '2027-02-14T19:00:00+07:00',
        participantMemberIds: [],
      })
      .expect(201);
    const eventId = (created as { id: string }).id;

    // Join twice -> no error, no duplicate
    const firstJoin = await http()
      .post(path(`/${eventId}/join`))
      .auth(token(userBId), { type: 'bearer' })
      .expect(200);
    expect((firstJoin.body as { participantCount: number }).participantCount).toBe(
      1,
    );
    expect((firstJoin.body as { isJoined: boolean }).isJoined).toBe(true);

    const secondJoin = await http()
      .post(path(`/${eventId}/join`))
      .auth(token(userBId), { type: 'bearer' })
      .expect(200);
    expect(
      (secondJoin.body as { participantCount: number }).participantCount,
    ).toBe(1);
    expect((secondJoin.body as { isJoined: boolean }).isJoined).toBe(true);

    // Leave twice -> no error
    const firstLeave = await http()
      .delete(path(`/${eventId}/join`))
      .auth(token(userBId), { type: 'bearer' })
      .expect(200);
    expect(
      (firstLeave.body as { participantCount: number }).participantCount,
    ).toBe(0);
    expect((firstLeave.body as { isJoined: boolean }).isJoined).toBe(false);

    await http()
      .delete(path(`/${eventId}/join`))
      .auth(token(userBId), { type: 'bearer' })
      .expect(200);
  });

  it('sends reminders once per schedule, and reminds again after rescheduling', async () => {
    const baseNow = new Date('2027-03-10T10:00:00.000Z');
    const startsIn20Min = new Date(baseNow.getTime() + 20 * 60_000);
    const { body: created } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Đóng tiền phòng',
        location: 'Phòng 302',
        startsAt: startsIn20Min.toISOString(),
        remindBeforeMin: 30,
        participantMemberIds: [ownerMemberId, memberBId],
      })
      .expect(201);
    const eventId = (created as { id: string }).id;

    // First job run claims & reminds both owner (creator!) and Bình
    push.sent = [];
    const firstCount = await eventsService.sendDueReminders(baseNow);
    expect(firstCount).toBe(2);
    await settle();

    const firstRows = await db
      .select()
      .from(eventParticipants)
      .where(eq(eventParticipants.eventId, eventId));
    expect(firstRows.every((r) => r.remindedAt !== null)).toBe(true);

    const reminderNotifs1 = (
      await db
        .select()
        .from(notifications)
        .where(
          and(
            eq(notifications.roomId, roomId),
            eq(notifications.type, 'event.reminder'),
          ),
        )
    ).filter((n) => (n.payload as Record<string, string>).eventId === eventId);
    expect(reminderNotifs1.map((n) => n.userId).sort()).toEqual(
      [ownerUserId, userBId].sort(),
    );
    expect(
      push.sent.filter((m) => m.data.type === 'event.reminder' && m.data.eventId === eventId),
    ).toHaveLength(2);

    // Second job run at same/later time -> 0 reminders
    const secondCount = await eventsService.sendDueReminders(
      new Date(baseNow.getTime() + 5 * 60_000),
    );
    expect(secondCount).toBe(0);

    // Reschedule startsAt -> resets reminded_at so participants get reminded again
    const rescheduled = new Date(baseNow.getTime() + 90 * 60_000);
    await http()
      .patch(path(`/${eventId}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ startsAt: rescheduled.toISOString() })
      .expect(200);

    const resetRows = await db
      .select()
      .from(eventParticipants)
      .where(eq(eventParticipants.eventId, eventId));
    expect(resetRows.every((r) => r.remindedAt === null)).toBe(true);

    // Not due yet at baseNow (90 min before, lead time is 30 min)
    expect(await eventsService.sendDueReminders(baseNow)).toBe(0);

    // Due at 70 min after baseNow (20 min before rescheduled start)
    const thirdCount = await eventsService.sendDueReminders(
      new Date(baseNow.getTime() + 70 * 60_000),
    );
    expect(thirdCount).toBe(2);

    // Already-started event should not be reminded even if lead time changes
    await http()
      .patch(path(`/${eventId}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ remindBeforeMin: 15 })
      .expect(200);
    expect(
      await eventsService.sendDueReminders(
        new Date(rescheduled.getTime() + 60_000),
      ),
    ).toBe(0);
  });

  it('removes departing member from upcoming events while keeping past event history', async () => {
    const pastStart = new Date(Date.now() - 2 * 60 * 60_000).toISOString();
    const futureStart = new Date(Date.now() + 24 * 60 * 60_000).toISOString();

    const { body: pastEvent } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Sự kiện đã qua',
        startsAt: pastStart,
        participantMemberIds: [ownerMemberId, leavingMemberId],
      })
      .expect(201);

    const { body: futureEvent } = await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Sự kiện sắp tới',
        startsAt: futureStart,
        participantMemberIds: [ownerMemberId, leavingMemberId],
      })
      .expect(201);

    const futureId = (futureEvent as { id: string }).id;
    const pastId = (pastEvent as { id: string }).id;

    const socket = await connectRoomSocket(ownerUserId);
    try {
      const changed = waitForEventChanged(socket, futureId);

      // Owner removes Dũng from the room
      await http()
        .delete(`/api/v1/rooms/${roomId}/members/${leavingMemberId}`)
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);

      await changed;
    } finally {
      socket.disconnect();
    }

    // Removed from upcoming event
    const { body: futureDetail } = await http()
      .get(path(`/${futureId}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    expect(
      (futureDetail as { participants: Array<{ memberId: string }> }).participants.map(
        (p) => p.memberId,
      ),
    ).toEqual([ownerMemberId]);

    // Kept in past event
    const { body: pastDetail } = await http()
      .get(path(`/${pastId}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    expect(
      (pastDetail as { participants: Array<{ memberId: string }> }).participants
        .map((p) => p.memberId)
        .sort(),
    ).toEqual([ownerMemberId, leavingMemberId].sort());

    // Trying to add removed member to an event returns 422
    await http()
      .post(path())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({
        title: 'Thêm người đã rời',
        startsAt: futureStart,
        participantMemberIds: [leavingMemberId],
      })
      .expect(422);
  });
});
