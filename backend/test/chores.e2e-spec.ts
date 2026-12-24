import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, eq, inArray } from 'drizzle-orm';
import { io } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  choreRotations,
  chores,
  invites,
  memberBalances,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';

describe('Chores (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let roomId: string;
  let otherRoomId: string;
  let assigner: string;
  let ownerMember: string;
  let member: string;
  let otherMember: string;
  let formerMember: string;
  const owner = randomUUID();
  const permitted = randomUUID();
  const viewer = randomUUID();
  const former = randomUUID();
  const people = [owner, permitted, viewer, former];
  const roomIds: string[] = [];
  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const path = (room = roomId) => `/api/v1/rooms/${room}/chores`;
  const date = (hours: number) =>
    new Date(Date.now() + hours * 3_600_000).toISOString();
  const input = () => ({
    title: 'Clean kitchen',
    priority: 'NORMAL',
    dueAt: date(24),
  });
  const create = (changes: Record<string, unknown> = {}, user = owner) =>
    http()
      .post(path())
      .auth(token(user), { type: 'bearer' })
      .send({ ...input(), ...changes });
  const list = (query = '', user = owner) =>
    http()
      .get(path() + query)
      .auth(token(user), { type: 'bearer' });
  const update = (id: string, changes: Record<string, unknown>, user = owner) =>
    http()
      .patch(`${path()}/${id}`)
      .auth(token(user), { type: 'bearer' })
      .send(changes);
  const remove = (id: string, user = owner) =>
    http().delete(`${path()}/${id}`).auth(token(user), { type: 'bearer' });

  async function createRoom(name: string) {
    const { body } = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name, maxMembers: 6 })
      .expect(201);
    const id = (body as { id: string }).id;
    roomIds.push(id);
    return id;
  }

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'chores-e2e-only-secret-key-1234');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    await db.insert(users).values(
      people.map((id, index) => ({
        id,
        email: `${id}@example.com`,
        displayName: ['Minh', 'Lan', 'Huy', 'An'][index],
        avatarUrl: index === 2 ? 'https://example.com/huy.png' : null,
        passwordHash: 'not-used-by-these-tests',
      })),
    );
    roomId = await createRoom('Chores room');
    otherRoomId = await createRoom('Another chores room');
    const [ownerRow] = await db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, owner)),
      );
    ownerMember = ownerRow.id;
    const members = await db
      .insert(roomMembers)
      .values([
        { roomId, userId: permitted, permissions: ['chore.assign'] },
        { roomId, userId: viewer },
        {
          roomId,
          userId: former,
          status: 'LEFT',
          joinedAt: new Date(date(-48)),
          leftAt: new Date(date(-24)),
        },
        { roomId: otherRoomId, userId: former },
      ])
      .returning({ id: roomMembers.id });
    [assigner, member, formerMember, otherMember] = members.map(({ id }) => id);
  });

  afterAll(async () => {
    try {
      if (!db) return;
      await db.transaction(async (tx) => {
        if (roomIds.length > 0) {
          await tx.delete(chores).where(inArray(chores.roomId, roomIds));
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

  it('lets active members read and restricts mutations to the owner or a member with chore.assign', async () => {
    const { body } = await create(
      { assigneeMemberId: member },
      permitted,
    ).expect(201);
    const id = (body as { id: string }).id;
    expect(body).toMatchObject({
      status: 'TODO',
      assignee: {
        id: member,
        name: 'Huy',
        avatarUrl: 'https://example.com/huy.png',
      },
    });
    await list('', viewer)
      .expect(200)
      .expect(({ body: page }) => {
        expect(page).toMatchObject({ myMemberId: member, canAssign: false });
      });
    await list('', permitted)
      .expect(200)
      .expect(({ body: page }) => {
        expect(page).toMatchObject({ myMemberId: assigner, canAssign: true });
      });
    await list('', former).expect(403);
    await create({}, viewer).expect(403);
    await update(id, { title: 'Blocked' }, viewer).expect(403);
    await remove(id, viewer).expect(403);

    await update(
      id,
      { title: 'Trimmed', description: '   ', assigneeMemberId: null },
      permitted,
    )
      .expect(200)
      .expect(({ body: row }) => {
        expect(row).toMatchObject({
          title: 'Trimmed',
          description: null,
          assignee: null,
        });
      });
    await remove(id, permitted).expect(204);
    await update(id, { title: 'Gone' }).expect(404);
    await list()
      .expect(200)
      .expect(({ body: page }) => {
        expect(page).not.toMatchObject({
          items: expect.arrayContaining([expect.objectContaining({ id })]),
        });
      });
    const [deleted] = await db
      .select({ deletedAt: chores.deletedAt })
      .from(chores)
      .where(eq(chores.id, id));
    expect(deleted.deletedAt).toBeInstanceOf(Date);
  });

  it('validates deadlines, titles and active same-room assignees on creation and update', async () => {
    await create({ title: '   ' }).expect(400);
    await create({ dueAt: date(-1) }).expect(400);
    await create({ dueAt: '2030-06-12T15:00:00' }).expect(400);
    for (const id of [formerMember, otherMember, randomUUID()]) {
      await create({ assigneeMemberId: id }).expect(422);
    }
    const result = await create({ title: '  Laundry  ' }).expect(201);
    const id = (result.body as { id: string }).id;
    expect(result.body).toMatchObject({ title: 'Laundry', assignee: null });
    await update(id, { dueAt: date(-1) }).expect(400);
    await update(id, { assigneeMemberId: formerMember }).expect(422);
    await update(id, { title: null }).expect(400);
    await http()
      .patch(`${path(otherRoomId)}/${id}`)
      .auth(token(owner), { type: 'bearer' })
      .send({ title: 'Other room' })
      .expect(404);
  });

  it('sorts nearest deadline first, paginates equal deadlines and combines filters', async () => {
    const due = date(-2);
    const rows = await db
      .insert(chores)
      .values([
        {
          roomId,
          assignedByMemberId: ownerMember,
          assigneeMemberId: member,
          title: 'Early A',
          dueAt: new Date(due),
          status: 'DONE',
        },
        {
          roomId,
          assignedByMemberId: ownerMember,
          assigneeMemberId: member,
          title: 'Early B',
          dueAt: new Date(due),
          status: 'DONE',
        },
        {
          roomId,
          assignedByMemberId: ownerMember,
          assigneeMemberId: member,
          title: 'Later',
          dueAt: new Date(date(10)),
          status: 'DONE',
        },
        {
          roomId,
          assignedByMemberId: ownerMember,
          assigneeMemberId: assigner,
          title: 'Other',
          dueAt: new Date(date(-9)),
          status: 'DONE',
        },
      ])
      .returning({ id: chores.id });
    const ids = rows
      .slice(0, 2)
      .map(({ id }) => id)
      .sort()
      .concat(rows[2].id);
    const filter = `?assigneeId=${member}&status=DONE&limit=1`;
    let cursor: string | null = null;
    for (const id of ids) {
      const res = await list(
        filter + (cursor ? `&cursor=${cursor}` : ''),
      ).expect(200);
      const page = res.body as {
        items: { id: string }[];
        nextCursor: string | null;
      };
      expect(page.items.map((row) => row.id)).toEqual([id]);
      cursor = page.nextCursor;
    }
    expect(cursor).toBeNull();
    await list('?cursor=unknown-cursor').expect(400);
    await list('?status=OVERDUE').expect(400);
  });

  it('protects submitted and completed chores and keeps generated assignments fixed', async () => {
    for (const status of ['SUBMITTED', 'DONE'] as const) {
      const [chore] = await db
        .insert(chores)
        .values({
          roomId,
          assignedByMemberId: ownerMember,
          title: 'Fixed',
          status,
          dueAt: new Date(date(4)),
        })
        .returning({ id: chores.id });
      await update(chore.id, { title: 'Blocked' })
        .expect(409)
        .expect(({ body }) => {
          expect(body).toMatchObject({ message: 'Chore already submitted' });
        });
      await remove(chore.id)
        .expect(409)
        .expect(({ body }) => {
          expect(body).toMatchObject({ message: 'Chore already submitted' });
        });
    }
    const [rotation] = await db
      .insert(choreRotations)
      .values({
        roomId,
        createdByMemberId: ownerMember,
        title: 'Rotate',
        startDate: '2026-12-14',
        queueSince: '2026-12-14',
        dueTime: '09:00',
      })
      .returning({ id: choreRotations.id });
    const [generated] = await db
      .insert(chores)
      .values({
        roomId,
        assignedByMemberId: ownerMember,
        assigneeMemberId: member,
        title: 'Rotate',
        rotationId: rotation.id,
        periodStart: '2026-12-14',
        dueAt: new Date(date(5)),
      })
      .returning({ id: chores.id });
    await update(generated.id, { assigneeMemberId: assigner }).expect(409);
    await update(generated.id, { assigneeMemberId: null }).expect(409);
    await update(generated.id, {
      title: 'Updated rotation chore',
      assigneeMemberId: member,
    }).expect(200);
  });

  it('publishes chore:changed to a subscribed room member after each persisted mutation', async () => {
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: token(viewer) },
      autoConnect: false,
      forceNew: true,
      reconnection: false,
    });
    try {
      await new Promise<void>((resolve, reject) => {
        socket.once('connect', resolve).once('connect_error', reject).connect();
      });
      await expect(
        socket.timeout(2000).emitWithAck('room:join', { roomId }),
      ).resolves.toEqual({ ok: true });
      const nextChange = () =>
        new Promise<unknown>((resolve, reject) => {
          const timer = setTimeout(
            () => reject(new Error('Missing chore:changed')),
            2000,
          );
          socket.once('chore:changed', (payload: unknown) => {
            clearTimeout(timer);
            resolve(payload);
          });
        });
      const created = nextChange();
      const result = await create().expect(201);
      const id = (result.body as { id: string }).id;
      await expect(created).resolves.toEqual({ roomId, choreId: id });
      const updated = nextChange();
      await update(id, { priority: 'HIGH' }).expect(200);
      await expect(updated).resolves.toEqual({ roomId, choreId: id });
      const removed = nextChange();
      await remove(id).expect(204);
      await expect(removed).resolves.toEqual({ roomId, choreId: id });
    } finally {
      socket.disconnect();
    }
  });
});
