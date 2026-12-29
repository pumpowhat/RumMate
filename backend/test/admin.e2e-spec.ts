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
  announcements,
  auditLogs,
  deviceTokens,
  leaveRequests,
  memberBalances,
  messages,
  notifications,
  ownershipTransfers,
  refreshTokens,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import type {
  AdminStatsDto,
  AdminUserDto,
  ContentReportCreatedDto,
  ContentReportDto,
} from '../src/modules/admin/admin.dto.js';

describe('Admin console and content reports (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;

  // An owns the room; Bình joined before Chi. The admin is in no room.
  let admin: string;
  let an: string;
  let binh: string;
  let chi: string;
  let roomId: string;
  let anId: string;
  let binhId: string;
  let chiId: string;
  /** In every display name, so a search finds only this test's accounts. */
  let tag: string;

  const http = () => request(app.getHttpServer());
  const token = (sub: string) =>
    jwt.sign({ sub, role: sub === admin ? 'ADMIN' : 'USER' });
  const get = (path: string, user = admin) =>
    http().get(`/api/v1/${path}`).auth(token(user), { type: 'bearer' });
  const post = (path: string, body: object = {}, user = admin) =>
    http()
      .post(`/api/v1/${path}`)
      .auth(token(user), { type: 'bearer' })
      .send(body);

  const search = async (query: Record<string, string>) =>
    (await get('admin/users').query(query).expect(200)).body as {
      items: AdminUserDto[];
      nextCursor: string | null;
    };
  const report = (user: string, body: object) =>
    post('content-reports', { roomId, reason: 'SPAM', ...body }, user);
  async function reported(user: string, body: object): Promise<string> {
    const response = await report(user, body).expect(201);
    return (response.body as ContentReportCreatedDto).id;
  }
  const resolve = (id: string, body: object) =>
    post(`admin/content-reports/${id}/resolve`, body);

  const userRow = async (id: string) =>
    (await db.select().from(users).where(eq(users.id, id)))[0];
  const ownerOf = async (id: string) =>
    (await db.select().from(rooms).where(eq(rooms.id, id)))[0].ownerMemberId;
  const audit = (entityId: string, action: string) =>
    db
      .select()
      .from(auditLogs)
      .where(
        and(eq(auditLogs.entityId, entityId), eq(auditLogs.action, action)),
      );

  async function message(memberId: string, content: string): Promise<string> {
    const [row] = await db
      .insert(messages)
      .values({ roomId, senderMemberId: memberId, type: 'TEXT', content })
      .returning({ id: messages.id });
    return row.id;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'admin-e2e-only-secret-key-12345678');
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
    [admin, an, binh, chi] = Array.from({ length: 4 }, () => randomUUID());
    tag = randomUUID().slice(0, 8);
    await db.insert(users).values(
      [admin, an, binh, chi].map((id, index) => ({
        id,
        displayName: `${['Quản trị', 'An', 'Bình', 'Chi'][index]} ${tag}`,
        email: `${id}@example.com`,
        passwordHash: 'not-used-by-these-tests',
        systemRole: id === admin ? ('ADMIN' as const) : ('USER' as const),
      })),
    );
    const response = await post(
      'rooms',
      { name: 'Phòng 302', maxMembers: 6 },
      an,
    ).expect(201);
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
    await app?.close();
    vi.unstubAllEnvs();
  });

  it('keeps every admin route for administrators', async () => {
    const id = randomUUID();
    await get('admin/stats', an).expect(403);
    await get('admin/users', an).expect(403);
    await get('admin/content-reports', an).expect(403);
    await post(`admin/users/${binh}/lock`, {}, an).expect(403);
    await post(`admin/users/${binh}/unlock`, {}, an).expect(403);
    await post(
      `admin/content-reports/${id}/resolve`,
      { status: 'DISMISSED' },
      an,
    ).expect(403);
    await http().get('/api/v1/admin/stats').expect(401);
    expect((await userRow(binh)).status).toBe('ACTIVE');
  });

  it('counts users, rooms and open reports', async () => {
    const stats = async () =>
      (await get('admin/stats').expect(200)).body as AdminStatsDto;
    // Other suites share the database, so only lower bounds are certain.
    const before = await stats();
    expect(before.users).toBeGreaterThanOrEqual(4);
    expect(before.newUsers).toBeGreaterThanOrEqual(4);
    expect(before.activeRooms).toBeGreaterThanOrEqual(1);
    for (const value of Object.values(before)) {
      expect(Number.isInteger(value)).toBe(true);
    }
    await reported(an, { targetType: 'USER', targetId: chi });
    expect((await stats()).openReports).toBeGreaterThanOrEqual(1);
  });

  it('searches by name or email, page by page', async () => {
    const all = await search({ q: tag });
    expect(all.items.map((user) => user.id).sort()).toEqual(
      [admin, an, binh, chi].sort(),
    );
    expect(all.items.find((user) => user.id === an)).toMatchObject({
      email: `${an}@example.com`,
      status: 'ACTIVE',
      systemRole: 'USER',
      roomCount: 1,
    });
    expect(all.items.find((user) => user.id === admin)?.roomCount).toBe(0);
    expect(all.items[0]).not.toHaveProperty('passwordHash');

    const first = await search({ q: tag, limit: '3' });
    const second = await search({
      q: tag,
      limit: '3',
      cursor: first.nextCursor!,
    });
    expect([...first.items, ...second.items]).toEqual(all.items);
    expect(second.nextCursor).toBeNull();

    const byEmail = await search({ q: chi.toUpperCase() });
    expect(byEmail.items.map((user) => user.id)).toEqual([chi]);
    // A wildcard is only a character.
    expect((await search({ q: `%${tag}` })).items).toEqual([]);
    expect((await search({ q: tag, status: 'LOCKED' })).items).toEqual([]);
    await get('admin/users?status=NOPE').expect(400);
  });

  it('locks an owner out and hands the room over, then unlocks', async () => {
    await db.insert(refreshTokens).values({
      userId: an,
      tokenHash: randomUUID(),
      familyId: randomUUID(),
      expiresAt: new Date(Date.now() + 86_400_000),
    });
    await db
      .insert(deviceTokens)
      .values({ userId: an, fcmToken: randomUUID() });

    const { body } = await post(`admin/users/${an}/lock`, {
      reason: 'Lừa đảo',
    }).expect(200);
    expect(body).toMatchObject({ id: an, status: 'LOCKED' });
    await get('me', an).expect(401);
    const [session] = await db
      .select()
      .from(refreshTokens)
      .where(eq(refreshTokens.userId, an));
    expect(session.revokeReason).toBe('ACCOUNT_LOCKED');
    expect(
      await db.select().from(deviceTokens).where(eq(deviceTokens.userId, an)),
    ).toEqual([]);

    // Bình stayed longest. An is still a member.
    expect(await ownerOf(roomId)).toBe(binhId);
    const members = await db
      .select({ id: roomMembers.id, role: roomMembers.role })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
      );
    expect(new Map(members.map((row) => [row.id, row.role]))).toEqual(
      new Map([
        [anId, 'MEMBER'],
        [binhId, 'OWNER'],
        [chiId, 'MEMBER'],
      ]),
    );
    const transfers = await db
      .select()
      .from(ownershipTransfers)
      .where(eq(ownershipTransfers.roomId, roomId));
    expect(transfers).toHaveLength(1);
    expect(transfers[0].reason).toBe('ACCOUNT_LOCKED');
    const [notice] = await db
      .select()
      .from(messages)
      .where(and(eq(messages.roomId, roomId), eq(messages.type, 'SYSTEM')));
    expect(notice.content).toBe(
      `Tài khoản của An ${tag} đã bị khóa. Bình ${tag} là chủ phòng mới.`,
    );
    const told = await db
      .select({ userId: notifications.userId })
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.type, 'room.owner_changed'),
        ),
      );
    expect(told.map((row) => row.userId).sort()).toEqual([binh, chi].sort());
    const [locked] = await audit(an, 'user.locked');
    expect(locked).toMatchObject({
      actorUserId: admin,
      data: { reason: 'Lừa đảo' },
    });

    // Again: nothing more happens.
    await post(`admin/users/${an}/lock`).expect(200);
    expect(await audit(an, 'user.locked')).toHaveLength(1);

    await post(`admin/users/${an}/unlock`).expect(200);
    await get('me', an).expect(200);
    expect(await ownerOf(roomId)).toBe(binhId);
    expect(await audit(an, 'user.unlocked')).toHaveLength(1);
  });

  it('keeps the owner when nobody else can take over', async () => {
    await post(`admin/users/${binh}/lock`).expect(200);
    await post(`admin/users/${chi}/lock`).expect(200);
    await post(`admin/users/${an}/lock`).expect(200);
    expect(await ownerOf(roomId)).toBe(anId);
  });

  it('moves a leave request away from a locked successor', async () => {
    await post(
      `rooms/${roomId}/leave-requests`,
      { successorMemberId: binhId },
      an,
    ).expect(201);
    await post(`admin/users/${binh}/lock`).expect(200);
    const [pending] = await db
      .select()
      .from(leaveRequests)
      .where(eq(leaveRequests.roomId, roomId));
    expect(pending).toMatchObject({
      status: 'PENDING',
      successorMemberId: chiId,
    });
  });

  it('does not lock administrators or unknown users', async () => {
    await post(`admin/users/${admin}/lock`).expect(409);
    await post(`admin/users/${randomUUID()}/lock`).expect(404);
    await post(`admin/users/${randomUUID()}/unlock`).expect(404);
    await post('admin/users/nope/lock').expect(400);
    expect((await userRow(admin)).status).toBe('ACTIVE');
  });

  it('does not hand a room to a locked member', async () => {
    await post(`admin/users/${binh}/lock`).expect(200);
    await post(`rooms/${roomId}/owner`, { memberId: binhId }, an).expect(409);
    expect(await ownerOf(roomId)).toBe(anId);
  });

  it('checks what is reported and by whom', async () => {
    const targetId = await message(chiId, 'Mua hàng giá rẻ tại đây');
    const spam = { targetType: 'MESSAGE', targetId };
    await report(an, { ...spam, reason: 'OTHER' }).expect(400);
    await report(an, { ...spam, reason: 'OTHER', detail: '  ' }).expect(400);
    await report(an, { ...spam, targetType: 'EXPENSE' }).expect(400);
    await report(chi, spam).expect(422);
    await report(admin, spam).expect(403);
    await report(an, { ...spam, targetId: randomUUID() }).expect(404);
    await report(an, { targetType: 'ANNOUNCEMENT', targetId }).expect(404);
    await report(an, { targetType: 'USER', targetId: admin }).expect(404);
    await report(an, { targetType: 'ROOM', targetId: randomUUID() }).expect(
      404,
    );

    await report(an, spam).expect(201);
    await report(an, spam).expect(409);
    // Someone else can report the same message.
    await report(binh, { ...spam, reason: 'OTHER', detail: 'Phiền' }).expect(
      201,
    );
    await report(chi, { targetType: 'ROOM', targetId: roomId }).expect(201);
  });

  it('hides a reported message', async () => {
    const targetId = await message(chiId, 'Nội dung xấu');
    const id = await reported(an, { targetType: 'MESSAGE', targetId });
    const { body } = await get('admin/content-reports')
      .query({ status: 'OPEN' })
      .expect(200);
    const queued = (body as { items: ContentReportDto[] }).items.find(
      (item) => item.id === id,
    );
    expect(queued).toMatchObject({
      status: 'OPEN',
      reporter: { userId: an },
      room: { id: roomId, name: 'Phòng 302' },
      target: {
        author: { userId: chi, status: 'ACTIVE' },
        text: 'Nội dung xấu',
        messageType: 'TEXT',
        hidden: false,
      },
    });

    await resolve(id, { status: 'DISMISSED', action: 'CONTENT_HIDDEN' }).expect(
      422,
    );
    const resolved = await resolve(id, {
      status: 'RESOLVED',
      action: 'CONTENT_HIDDEN',
      note: 'Vi phạm',
    }).expect(200);
    expect(resolved.body).toMatchObject({
      status: 'RESOLVED',
      action: 'CONTENT_HIDDEN',
      resolutionNote: 'Vi phạm',
      target: { hidden: true, text: 'Nội dung xấu' },
    });
    const chat = await get(`rooms/${roomId}/messages`, an).expect(200);
    expect(JSON.stringify(chat.body)).not.toContain(targetId);
    const [log] = await audit(id, 'content_report.resolved');
    expect(log).toMatchObject({ actorUserId: admin, roomId });
    await resolve(id, { status: 'DISMISSED' }).expect(409);
  });

  it('hides a reported announcement and dismisses a report', async () => {
    const [post1] = await db
      .insert(announcements)
      .values({
        roomId,
        authorMemberId: anId,
        title: 'Tin',
        body: 'Sai sự thật',
      })
      .returning({ id: announcements.id });
    const target = { targetType: 'ANNOUNCEMENT', targetId: post1.id };
    const dismissed = await reported(binh, target);
    const { body } = await resolve(dismissed, { status: 'DISMISSED' }).expect(
      200,
    );
    expect(body).toMatchObject({
      status: 'DISMISSED',
      action: 'NONE',
      target: { hidden: false, text: 'Tin\nSai sự thật' },
    });
    // A closed report does not block a new one.
    const again = await reported(binh, target);
    await resolve(again, {
      status: 'RESOLVED',
      action: 'CONTENT_HIDDEN',
    }).expect(200);
    const [row] = await db
      .select()
      .from(announcements)
      .where(eq(announcements.id, post1.id));
    expect(row.deletedAt).not.toBeNull();
  });

  it('locks the person behind a report, or changes nothing', async () => {
    const user = await reported(an, { targetType: 'USER', targetId: chi });
    await resolve(user, {
      status: 'RESOLVED',
      action: 'CONTENT_HIDDEN',
    }).expect(422);
    await resolve(user, { status: 'RESOLVED', action: 'USER_LOCKED' }).expect(
      200,
    );
    expect((await userRow(chi)).status).toBe('LOCKED');
    const [log] = await audit(chi, 'user.locked');
    expect(log.data).toEqual({ reportId: user });

    // The owner answers for a reported room.
    const room = await reported(binh, { targetType: 'ROOM', targetId: roomId });
    await db.update(users).set({ systemRole: 'ADMIN' }).where(eq(users.id, an));
    await resolve(room, { status: 'RESOLVED', action: 'USER_LOCKED' }).expect(
      409,
    );
    expect((await userRow(an)).status).toBe('ACTIVE');
    const { body } = await get('admin/content-reports').expect(200);
    const kept = (body as { items: ContentReportDto[] }).items.find(
      (item) => item.id === room,
    );
    expect(kept?.status).toBe('OPEN');
    await resolve(randomUUID(), { status: 'DISMISSED' }).expect(404);
  });
});
