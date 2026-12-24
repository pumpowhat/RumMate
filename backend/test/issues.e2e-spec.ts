import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenses,
  expenseSplits,
  files,
  invites,
  issues,
  issueUpdates,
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

describe('Issues (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let storage: string;

  const owner = randomUUID();
  const reporter = randomUUID();
  const assignee = randomUUID();
  const bystander = randomUUID();
  const leftUser = randomUUID();
  const outsider = randomUUID();

  const people = [
    { id: owner, displayName: 'Minh Owner' },
    { id: reporter, displayName: 'Lan Reporter' },
    { id: assignee, displayName: 'Huy Assignee' },
    { id: bystander, displayName: 'Bao Bystander' },
    { id: leftUser, displayName: 'Cuong Left' },
    { id: outsider, displayName: 'Khach Outsider' },
  ];

  const roomIds: string[] = [];
  const http = () => request(app.getHttpServer());
  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const issuesPath = (roomId: string) => `/api/v1/rooms/${roomId}/issues`;

  beforeAll(async () => {
    storage = await mkdtemp(join(tmpdir(), 'rummate-issues-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', storage);
    vi.stubEnv('JWT_ACCESS_SECRET', 'issues-e2e-only-key');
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
      people.map((person) => ({
        ...person,
        email: `${person.id}@example.com`,
        passwordHash: 'unused-in-e2e',
      })),
    );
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
              .delete(issueUpdates)
              .where(inArray(issueUpdates.roomId, roomIds));
            await tx.delete(issues).where(inArray(issues.roomId, roomIds));
            await tx
              .delete(expenseSplits)
              .where(inArray(expenseSplits.roomId, roomIds));
            await tx.delete(expenses).where(inArray(expenses.roomId, roomIds));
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
          await tx.delete(users).where(
            inArray(
              users.id,
              people.map(({ id }) => id),
            ),
          );
        });
      }
    } finally {
      await app?.close();
      if (storage) await rm(storage, { recursive: true, force: true });
      vi.unstubAllEnvs();
    }
  });

  async function createRoomWithMembers() {
    const res = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name: 'Issue Room', maxMembers: 6 })
      .expect(201);
    const roomId = (res.body as { id: string }).id;
    const ownerMemberId = (res.body as { membership: { id: string } })
      .membership.id;
    roomIds.push(roomId);

    const inserted = await db
      .insert(roomMembers)
      .values([
        { roomId, userId: reporter, permissions: ['expense.create'] },
        { roomId, userId: assignee, permissions: ['expense.create'] },
        { roomId, userId: bystander, permissions: ['expense.create'] },
        {
          roomId,
          userId: leftUser,
          status: 'LEFT',
          joinedAt: new Date(Date.now() - 60_000),
          leftAt: new Date(),
        },
      ])
      .returning({ id: roomMembers.id, userId: roomMembers.userId });

    const byUser = new Map(inserted.map((m) => [m.userId, m.id]));
    const activeIds = [
      byUser.get(reporter)!,
      byUser.get(assignee)!,
      byUser.get(bystander)!,
    ];
    await db
      .insert(memberBalances)
      .values(activeIds.map((memberId) => ({ roomId, memberId })))
      .onConflictDoNothing();

    return {
      roomId,
      ownerMemberId,
      reporterMemberId: byUser.get(reporter)!,
      assigneeMemberId: byUser.get(assignee)!,
      bystanderMemberId: byUser.get(bystander)!,
      leftMemberId: byUser.get(leftUser)!,
    };
  }

  async function uploadPhoto(userId: string, roomId: string) {
    const res = await http()
      .post('/api/v1/files')
      .auth(token(userId), { type: 'bearer' })
      .field('roomId', roomId)
      .attach('file', png, { filename: 'photo.png', contentType: 'image/png' })
      .expect(201);
    return (res.body as { id: string }).id;
  }

  it('creates an issue with photos, validates blanks/foreign photos, lists with status filter & cursor, and notifies the room', async () => {
    const { roomId } = await createRoomWithMembers();
    const otherRes = await http()
      .post('/api/v1/rooms')
      .auth(token(outsider), { type: 'bearer' })
      .send({ name: 'Other Room', maxMembers: 4 })
      .expect(201);
    const otherRoomId = (otherRes.body as { id: string }).id;
    roomIds.push(otherRoomId);

    const roomPhoto1 = await uploadPhoto(reporter, roomId);
    const roomPhoto2 = await uploadPhoto(reporter, roomId);
    const foreignPhoto = await uploadPhoto(outsider, otherRoomId);

    // Blank title, description, or location -> 400
    await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({ title: '   ', description: 'Mô tả', location: 'Bếp' })
      .expect(400);
    await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({ title: 'Hỏng vòi', description: '', location: 'Bếp' })
      .expect(400);
    await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({ title: 'Hỏng vòi', description: 'Mô tả', location: '  ' })
      .expect(400);

    // Photo from another room -> 422
    await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({
        title: 'Vòi nước rỉ',
        description: 'Rỉ ở khớp nối',
        location: 'Bếp',
        photoFileIds: [foreignPhoto],
      })
      .expect(422);

    // Create two issues (normal then urgent)
    const first = await http()
      .post(issuesPath(roomId))
      .auth(token(bystander), { type: 'bearer' })
      .send({
        title: 'Bóng đèn WC cháy',
        description: 'Bật công tắc không sáng',
        location: 'WC',
        priority: 'NORMAL',
      })
      .expect(201);
    const firstId = (first.body as { id: string }).id;

    const second = await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({
        title: 'Vòi nước bồn rửa bị rỉ',
        description: 'Nước chảy nhỏ giọt liên tục',
        location: 'Bếp',
        priority: 'URGENT',
        photoFileIds: [roomPhoto1, roomPhoto2],
      })
      .expect(201);

    const created = second.body as {
      id: string;
      status: string;
      priority: string;
      photoCount: number;
      photos: Array<{ fileId: string; position: number; url: string }>;
      updates: Array<{ statusAfter: string | null }>;
      canManage: boolean;
    };
    expect(created.status).toBe('NEW');
    expect(created.priority).toBe('URGENT');
    expect(created.photoCount).toBe(2);
    expect(created.photos).toHaveLength(2);
    expect(created.photos[0].fileId).toBe(roomPhoto1);
    expect(created.photos[0].url).toContain(
      `/api/v1/files/${roomPhoto1}/content`,
    );
    expect(created.updates).toHaveLength(1);
    expect(created.updates[0].statusAfter).toBe('NEW');
    expect(created.canManage).toBe(true);

    // Whole room except reporter notified of the new issue
    const createdNotifs = await db
      .select({ userId: notifications.userId, type: notifications.type })
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.type, 'issue.created'),
        ),
      );
    const notifiedUsersForSecond = createdNotifs
      .filter((n) => n.userId !== bystander)
      .map((n) => n.userId);
    expect(notifiedUsersForSecond).toContain(owner);
    expect(notifiedUsersForSecond).toContain(assignee);

    // List newest first with limit=1 and cursor pagination
    const page1 = await http()
      .get(`${issuesPath(roomId)}?limit=1`)
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    const body1 = page1.body as {
      items: Array<{ id: string; thumbnailUrl: string | null }>;
      nextCursor: string | null;
    };
    expect(body1.items).toHaveLength(1);
    expect(body1.items[0].id).toBe(created.id);
    expect(body1.items[0].thumbnailUrl).toContain(roomPhoto1);
    expect(body1.nextCursor).toBeTruthy();

    const page2 = await http()
      .get(
        `${issuesPath(roomId)}?limit=1&cursor=${encodeURIComponent(body1.nextCursor!)}`,
      )
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    const body2 = page2.body as {
      items: Array<{ id: string }>;
      nextCursor: string | null;
    };
    expect(body2.items).toHaveLength(1);
    expect(body2.items[0].id).toBe(firstId);
    expect(body2.nextCursor).toBeNull();

    // Filter by status=DONE returns empty
    const doneList = await http()
      .get(`${issuesPath(roomId)}?status=DONE`)
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    expect((doneList.body as { items: unknown[] }).items).toEqual([]);
  });

  it('assigns handler, enforces permissions & active membership, notifies assignee, and enforces status transition rules', async () => {
    const { roomId, assigneeMemberId, leftMemberId } =
      await createRoomWithMembers();
    const otherRes = await http()
      .post('/api/v1/rooms')
      .auth(token(outsider), { type: 'bearer' })
      .send({ name: 'Foreign Room', maxMembers: 4 })
      .expect(201);
    const otherRoomId = (otherRes.body as { id: string }).id;
    roomIds.push(otherRoomId);

    const createRes = await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({
        title: 'Tắc bồn rửa',
        description: 'Nước thoát rất chậm',
        location: 'Bếp',
      })
      .expect(201);
    const issueId = (createRes.body as { id: string }).id;

    // Unrelated member cannot assign -> 403
    await http()
      .patch(`${issuesPath(roomId)}/${issueId}`)
      .auth(token(bystander), { type: 'bearer' })
      .send({ assigneeMemberId })
      .expect(403);

    // Assigning a member who left -> 422
    await http()
      .patch(`${issuesPath(roomId)}/${issueId}`)
      .auth(token(owner), { type: 'bearer' })
      .send({ assigneeMemberId: leftMemberId })
      .expect(422);

    // Owner assigns active assignee + schedule + estimatedCost -> 200
    const scheduled = '2026-12-26T07:00:00.000Z';
    const patched = await http()
      .patch(`${issuesPath(roomId)}/${issueId}`)
      .auth(token(owner), { type: 'bearer' })
      .send({
        assigneeMemberId,
        scheduledRepairAt: scheduled,
        estimatedCost: 350_000,
      })
      .expect(200);
    expect(
      (patched.body as { assignee: { memberId: string } }).assignee.memberId,
    ).toBe(assigneeMemberId);
    expect((patched.body as { estimatedCost: number }).estimatedCost).toBe(
      350_000,
    );

    // Assignee receives issue.assigned notification
    const assignNotifs = await db
      .select({ userId: notifications.userId, type: notifications.type })
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.type, 'issue.assigned'),
        ),
      );
    expect(assignNotifs.map((n) => n.userId)).toContain(assignee);

    // Empty update -> 400
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(assignee), { type: 'bearer' })
      .send({ body: '   ' })
      .expect(400);

    // Unrelated member cannot post update or change status -> 403 (convention 2B)
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(bystander), { type: 'bearer' })
      .send({ status: 'IN_PROGRESS' })
      .expect(403);
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(bystander), { type: 'bearer' })
      .send({ body: 'Góp ý thêm' })
      .expect(403);

    // Update with foreign photo -> 422
    const foreignPhoto = await uploadPhoto(outsider, otherRoomId);
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(assignee), { type: 'bearer' })
      .send({ photoFileIds: [foreignPhoto] })
      .expect(422);

    // Assignee moves NEW -> IN_PROGRESS with note and photo
    const updatePhoto = await uploadPhoto(assignee, roomId);
    const inProgress = await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(assignee), { type: 'bearer' })
      .send({
        body: 'Đã gọi thợ tới kiểm tra',
        status: 'IN_PROGRESS',
        photoFileIds: [updatePhoto],
      })
      .expect(201);
    expect((inProgress.body as { status: string }).status).toBe('IN_PROGRESS');
    expect(
      (inProgress.body as { updates: Array<{ photos: unknown[] }> }).updates[0]
        .photos,
    ).toHaveLength(1);

    // Backwards IN_PROGRESS -> NEW -> 409
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(owner), { type: 'bearer' })
      .send({ status: 'NEW' })
      .expect(409);

    // Move IN_PROGRESS -> DONE
    const done = await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(reporter), { type: 'bearer' })
      .send({ body: 'Đã thông xong', status: 'DONE' })
      .expect(201);
    expect((done.body as { status: string }).status).toBe('DONE');

    // Backwards DONE -> NEW and DONE -> IN_PROGRESS -> 409
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(owner), { type: 'bearer' })
      .send({ status: 'NEW' })
      .expect(409);
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/updates`)
      .auth(token(owner), { type: 'bearer' })
      .send({ status: 'IN_PROGRESS' })
      .expect(409);

    // Direct NEW -> DONE is allowed (convention 1A)
    const quick = await http()
      .post(issuesPath(roomId))
      .auth(token(owner), { type: 'bearer' })
      .send({
        title: 'Lỏng tay nắm cửa',
        description: 'Cần vặn lại ốc',
        location: 'Cửa chính',
      })
      .expect(201);
    const quickId = (quick.body as { id: string }).id;
    const quickDone = await http()
      .post(`${issuesPath(roomId)}/${quickId}/updates`)
      .auth(token(owner), { type: 'bearer' })
      .send({ body: 'Đã vặn chặt lại', status: 'DONE' })
      .expect(201);
    expect((quickDone.body as { status: string }).status).toBe('DONE');
  });

  it('unassigns a member who leaves, tells the owner and the reporter, and rejects unreadable dates', async () => {
    const { roomId, assigneeMemberId } = await createRoomWithMembers();
    const report = async (title: string) => {
      const res = await http()
        .post(issuesPath(roomId))
        .auth(token(reporter), { type: 'bearer' })
        .send({ title, description: 'Rỉ nước', location: 'Bếp' })
        .expect(201);
      return (res.body as { id: string }).id;
    };
    const patch = (id: string, body: object) =>
      http()
        .patch(`${issuesPath(roomId)}/${id}`)
        .auth(token(owner), { type: 'bearer' })
        .send(body);
    const openId = await report('Vòi nước');
    const doneId = await report('Bóng đèn');
    for (const id of [openId, doneId]) {
      await patch(id, { assigneeMemberId }).expect(200);
    }
    await http()
      .post(`${issuesPath(roomId)}/${doneId}/updates`)
      .auth(token(assignee), { type: 'bearer' })
      .send({ status: 'DONE' })
      .expect(201);

    await http()
      .delete(`/api/v1/rooms/${roomId}/members/${assigneeMemberId}`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);

    // The open issue waits for a new handler; the finished one keeps its history.
    const open = await patch(openId, { estimatedCost: 1000 }).expect(200);
    expect((open.body as { assignee: unknown }).assignee).toBeNull();
    const done = await patch(doneId, {
      assigneeMemberId,
      estimatedCost: 2000,
    }).expect(200);
    expect(
      (done.body as { assignee: { memberId: string } }).assignee.memberId,
    ).toBe(assigneeMemberId);
    // Someone who left cannot be picked again.
    await patch(openId, { assigneeMemberId }).expect(422);

    const told = await db
      .select({ userId: notifications.userId, payload: notifications.payload })
      .from(notifications)
      .where(
        and(
          eq(notifications.roomId, roomId),
          eq(notifications.type, 'issue.unassigned'),
        ),
      );
    expect(told.map((n) => n.userId).sort()).toEqual([owner, reporter].sort());
    expect(told[0].payload).toMatchObject({ issueId: openId });
    // It shows up in the notification list, not only as a push.
    const inbox = await http()
      .get(`/api/v1/me/notifications?roomId=${roomId}`)
      .auth(token(reporter), { type: 'bearer' })
      .expect(200);
    expect(
      (inbox.body as { items: { type: string }[] }).items.map((n) => n.type),
    ).toContain('issue.unassigned');

    for (const scheduledRepairAt of [
      '2026-W52-4',
      '2026-W52-4T10:00:00Z',
      '2026-358',
      '20261224',
      '2026-12-24',
    ]) {
      await patch(openId, { scheduledRepairAt }).expect(400);
    }
    await patch(openId, {
      scheduledRepairAt: '2026-12-28T14:00:00+07:00',
    }).expect(200);
  });

  it('records repair expense once with source ISSUE & category REPAIR, enforces permissions, and resets link on soft delete', async () => {
    const {
      roomId,
      ownerMemberId,
      reporterMemberId,
      assigneeMemberId,
      bystanderMemberId,
    } = await createRoomWithMembers();

    const createRes = await http()
      .post(issuesPath(roomId))
      .auth(token(reporter), { type: 'bearer' })
      .send({
        title: 'Hỏng khóa cửa',
        description: 'Khóa bị kẹt không mở được',
        location: 'Cửa chính',
      })
      .expect(201);
    const issueId = (createRes.body as { id: string }).id;

    // Unrelated bystander -> 403 (convention 3A)
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/expense`)
      .auth(token(bystander), { type: 'bearer' })
      .send({
        amount: 200_000,
        payerMemberId: bystanderMemberId,
        splitMode: 'EQUAL',
      })
      .expect(403);

    // Reporter without expense.create -> 403 (convention 3A)
    await db
      .update(roomMembers)
      .set({ permissions: [] })
      .where(eq(roomMembers.id, reporterMemberId));
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/expense`)
      .auth(token(reporter), { type: 'bearer' })
      .send({
        amount: 200_000,
        payerMemberId: reporterMemberId,
        splitMode: 'EQUAL',
      })
      .expect(403);

    // Owner records expense while issue is still NEW (convention 3C)
    const expRes = await http()
      .post(`${issuesPath(roomId)}/${issueId}/expense`)
      .auth(token(owner), { type: 'bearer' })
      .send({
        amount: 400_000,
        payerMemberId: assigneeMemberId,
        splitMode: 'EQUAL',
        splits: [
          { memberId: ownerMemberId },
          { memberId: reporterMemberId },
          { memberId: assigneeMemberId },
          { memberId: bystanderMemberId },
        ],
      })
      .expect(201);

    const expense = expRes.body as {
      id: string;
      source: string;
      category: string;
      amount: number;
      payer: { memberId: string };
      splits: Array<{ memberId: string; share: number }>;
    };
    expect(expense.source).toBe('ISSUE');
    expect(expense.category).toBe('REPAIR');
    expect(expense.amount).toBe(400_000);
    expect(expense.payer.memberId).toBe(assigneeMemberId);
    expect(expense.splits).toHaveLength(4);
    expect(expense.splits.every((s) => s.share === 100_000)).toBe(true);

    // Issue detail reflects linked expense
    const detail = await http()
      .get(`${issuesPath(roomId)}/${issueId}`)
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    const detailBody = detail.body as {
      repairExpenseId: string | null;
      repairExpense: { id: string; amount: number } | null;
      canRecordExpense: boolean;
    };
    expect(detailBody.repairExpenseId).toBe(expense.id);
    expect(detailBody.repairExpense?.id).toBe(expense.id);
    expect(detailBody.repairExpense?.amount).toBe(400_000);
    expect(detailBody.canRecordExpense).toBe(false);

    // Creating expense a second time -> 409
    await http()
      .post(`${issuesPath(roomId)}/${issueId}/expense`)
      .auth(token(owner), { type: 'bearer' })
      .send({
        amount: 200_000,
        payerMemberId: ownerMemberId,
        splitMode: 'EQUAL',
      })
      .expect(409);

    // Soft-deleting the expense clears issues.repairExpenseId so a new expense can be recorded
    await http()
      .delete(`/api/v1/rooms/${roomId}/expenses/${expense.id}`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);

    const afterDelete = await http()
      .get(`${issuesPath(roomId)}/${issueId}`)
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    expect(
      (afterDelete.body as { repairExpenseId: string | null }).repairExpenseId,
    ).toBeNull();
    expect(
      (afterDelete.body as { canRecordExpense: boolean }).canRecordExpense,
    ).toBe(true);

    // Now recording again succeeds
    const reExp = await http()
      .post(`${issuesPath(roomId)}/${issueId}/expense`)
      .auth(token(owner), { type: 'bearer' })
      .send({
        amount: 320_000,
        payerMemberId: ownerMemberId,
        splitMode: 'EQUAL',
      })
      .expect(201);
    expect((reExp.body as { amount: number }).amount).toBe(320_000);
  });
});
