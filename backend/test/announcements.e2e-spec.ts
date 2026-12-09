import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray, sql } from 'drizzle-orm';
import request, { type Response } from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  announcementReads,
  announcements,
  files,
  invites,
  memberBalances,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

describe('Announcements (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let storage: string;
  const owner = randomUUID();
  const writer = randomUUID();
  const reader = randomUUID();
  const outsider = randomUUID();
  const people = [
    { id: owner, displayName: 'Owner' },
    { id: writer, displayName: 'Writer' },
    {
      id: reader,
      displayName: 'Reader',
      avatarUrl: 'https://example.com/reader.png',
    },
    { id: outsider, displayName: 'Outsider' },
  ];
  const roomIds: string[] = [];
  const http = () => request(app.getHttpServer());
  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const path = (roomId: string) => `/api/v1/rooms/${roomId}/announcements`;

  beforeAll(async () => {
    storage = await mkdtemp(join(tmpdir(), 'rummate-announcements-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', storage);
    vi.stubEnv('JWT_ACCESS_SECRET', 'announcements-e2e-only-key');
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
      if (db)
        await db.transaction(async (tx) => {
          if (roomIds.length > 0) {
            await tx
              .delete(announcements)
              .where(inArray(announcements.roomId, roomIds));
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
    } finally {
      await app?.close();
      if (storage) await rm(storage, { recursive: true, force: true });
      vi.unstubAllEnvs();
    }
  });

  async function room() {
    const response = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name: 'Announcement room', maxMembers: 5 })
      .expect(201);
    const roomId = (response.body as { id: string }).id;
    roomIds.push(roomId);
    await db.insert(roomMembers).values([
      { roomId, userId: writer },
      { roomId, userId: reader },
    ]);
    return roomId;
  }

  async function post(
    roomId: string,
    userId = writer,
    fields: Record<string, unknown> = { body: 'Meeting on Monday' },
  ) {
    const { body } = await http()
      .post(path(roomId))
      .auth(token(userId), { type: 'bearer' })
      .send(fields)
      .expect(201);
    return body as { id: string };
  }

  async function upload(roomId: string) {
    const { body } = await http()
      .post('/api/v1/files')
      .auth(token(writer), { type: 'bearer' })
      .field('roomId', roomId)
      .attach('file', png, 'photo.png')
      .expect(201);
    return (body as { id: string }).id;
  }

  it('allows any member to post, only the author to edit and either the author or owner to delete', async () => {
    const roomId = await room();
    const feed = path(roomId);
    await http().get(feed).expect(401);
    await http()
      .get(feed)
      .auth(token(outsider), { type: 'bearer' })
      .expect(403);
    await http()
      .post(feed)
      .auth(token(outsider), { type: 'bearer' })
      .send({ body: 'Outside' })
      .expect(403);
    const { id } = await post(roomId, writer, {
      title: '  Title  ',
      body: '  Original  ',
    });
    const item = `${feed}/${id}`;
    await http()
      .get(item)
      .auth(token(writer), { type: 'bearer' })
      .expect(200)
      .expect(({ body }) => {
        expect(body).toMatchObject({
          id,
          title: 'Title',
          body: 'Original',
          imageFileId: null,
          pinnedAt: null,
          author: { userId: writer, displayName: 'Writer', avatarUrl: null },
          canEdit: true,
          canDelete: true,
          canPin: false,
          readCount: 0,
          readerTotal: 2,
          readByMe: false,
        });
      });
    await http()
      .patch(item)
      .auth(token(owner), { type: 'bearer' })
      .send({ body: 'Owner edit' })
      .expect(403);
    await http()
      .delete(item)
      .auth(token(reader), { type: 'bearer' })
      .expect(403);
    await http()
      .post(`${item}/pin`)
      .auth(token(writer), { type: 'bearer' })
      .expect(403);
    await http()
      .delete(`${item}/pin`)
      .auth(token(reader), { type: 'bearer' })
      .expect(403);
    await http()
      .patch(item)
      .auth(token(writer), { type: 'bearer' })
      .send({ body: '  Revised  ' })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({ title: 'Title', body: 'Revised' }),
      );
    const otherRoom = await room();
    await http()
      .get(`${path(otherRoom)}/${id}`)
      .auth(token(writer), { type: 'bearer' })
      .expect(404);
    await http()
      .delete(item)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);
    const another = await post(roomId);
    await http()
      .delete(`${feed}/${another.id}`)
      .auth(token(writer), { type: 'bearer' })
      .expect(204);
  });

  it('validates text and accepts only same-room images, with nullable fields clearable', async () => {
    const roomId = await room();
    const other = await room();
    const feed = path(roomId);
    const headers = { type: 'bearer' } as const;
    for (const input of [
      { body: ' \t\n ' },
      { title: ' \t ', body: 'Content' },
      { body: null },
      { body: 'Content', imageFileId: 'invalid' },
    ]) {
      await http()
        .post(feed)
        .auth(token(writer), headers)
        .send(input)
        .expect(400);
    }
    const ownPhoto = await upload(roomId);
    const otherPhoto = await upload(other);
    await http()
      .post(feed)
      .auth(token(writer), headers)
      .send({ body: 'Content', imageFileId: otherPhoto })
      .expect(422);
    const { id } = await post(roomId, writer, {
      title: 'Image',
      body: 'Content',
      imageFileId: ownPhoto,
    });
    const item = `${feed}/${id}`;
    await http()
      .get(item)
      .auth(token(reader), headers)
      .expect(200)
      .expect(({ body }) => expect(body.imageFileId).toBe(ownPhoto));
    await http()
      .patch(item)
      .auth(token(writer), headers)
      .send({ imageFileId: otherPhoto })
      .expect(422);
    await http()
      .patch(item)
      .auth(token(writer), headers)
      .send({ body: null })
      .expect(400);
    await http()
      .patch(item)
      .auth(token(writer), headers)
      .send({ title: '' })
      .expect(400);
    await http()
      .patch(item)
      .auth(token(writer), headers)
      .send({ title: null, imageFileId: null })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          title: null,
          imageFileId: null,
          body: 'Content',
        }),
      );
  });

  it('pages by pin time, creation time and ID across pinned and unpinned groups', async () => {
    const roomId = await room();
    const feed = path(roomId);
    const older = await post(roomId);
    const middle = await post(roomId);
    const newer = await post(roomId);
    await db
      .update(announcements)
      .set({ createdAt: sql`'2026-11-01T10:00:00.001Z'::timestamptz` })
      .where(eq(announcements.id, older.id));
    await db
      .update(announcements)
      .set({ createdAt: sql`'2026-11-01T10:00:00.002Z'::timestamptz` })
      .where(eq(announcements.id, middle.id));
    await db
      .update(announcements)
      .set({ createdAt: sql`'2026-11-01T10:00:00.003Z'::timestamptz` })
      .where(eq(announcements.id, newer.id));
    await http()
      .post(`${feed}/${middle.id}/pin`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);
    await http()
      .post(`${feed}/${older.id}/pin`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);
    await db
      .update(announcements)
      .set({ pinnedAt: new Date('2026-11-02T10:00:00.001Z') })
      .where(eq(announcements.id, middle.id));
    await db
      .update(announcements)
      .set({ pinnedAt: new Date('2026-11-02T10:00:00.002Z') })
      .where(eq(announcements.id, older.id));
    await http()
      .post(`${feed}/${middle.id}/pin`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);
    let cursor: string | null = null;
    for (const [index, { id }] of [older, middle, newer].entries()) {
      const { body }: Response = await http()
        .get(feed)
        .query({ limit: 1, ...(cursor ? { cursor } : {}) })
        .auth(token(owner), { type: 'bearer' })
        .expect(200);
      expect(body.items).toEqual([
        expect.objectContaining({ id, canPin: true }),
      ]);
      cursor = (body as { nextCursor: string | null }).nextCursor;
      if (index < 2) expect(cursor).toEqual(expect.any(String));
    }
    expect(cursor).toBeNull();
    await http()
      .delete(`${feed}/${middle.id}/pin`)
      .auth(token(owner), { type: 'bearer' })
      .expect(204);
    const first = await http()
      .get(feed)
      .query({ limit: 2 })
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    expect(first.body.items.map((item: { id: string }) => item.id)).toEqual([
      older.id,
      newer.id,
    ]);
    await http()
      .get(feed)
      .query({ cursor: 'invalid' })
      .auth(token(owner), { type: 'bearer' })
      .expect(400);
  });

  it('counts only active readers, makes read marking idempotent and retains reads on deletion', async () => {
    const roomId = await room();
    const feed = path(roomId);
    const { id } = await post(roomId);
    const item = `${feed}/${id}`;
    const mark = (user: string) =>
      http().post(`${item}/read`).auth(token(user), { type: 'bearer' });
    await mark(writer).expect(204);
    await Promise.all([mark(reader).expect(204), mark(reader).expect(204)]);
    await mark(owner).expect(204);
    await http()
      .get(item)
      .auth(token(reader), { type: 'bearer' })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          readByMe: true,
          readCount: 2,
          readerTotal: 2,
        }),
      );
    const all = await http()
      .get(`${item}/readers`)
      .auth(token(writer), { type: 'bearer' })
      .expect(200);
    expect(all.body).toEqual(
      expect.arrayContaining([
        {
          displayName: 'Reader',
          avatarUrl: people[2].avatarUrl,
          readAt: expect.any(String),
        },
        { displayName: 'Owner', avatarUrl: null, readAt: expect.any(String) },
      ]),
    );
    await db
      .update(roomMembers)
      .set({ status: 'LEFT', leftAt: sql`clock_timestamp()` })
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, reader)),
      );
    await http()
      .get(item)
      .auth(token(writer), { type: 'bearer' })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          readCount: 1,
          readerTotal: 1,
          readByMe: false,
        }),
      );
    await http()
      .get(`${item}/readers`)
      .auth(token(writer), { type: 'bearer' })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toEqual([
          { displayName: 'Owner', avatarUrl: null, readAt: expect.any(String) },
        ]),
      );
    await http()
      .delete(item)
      .auth(token(writer), { type: 'bearer' })
      .expect(204);
    await http()
      .get(feed)
      .auth(token(writer), { type: 'bearer' })
      .expect(200)
      .expect({ items: [], nextCursor: null });
    await http().get(item).auth(token(owner), { type: 'bearer' }).expect(404);
    await http()
      .get(`${item}/readers`)
      .auth(token(owner), { type: 'bearer' })
      .expect(404);
    await http()
      .patch(item)
      .auth(token(writer), { type: 'bearer' })
      .send({ body: 'Hidden' })
      .expect(404);
    await mark(owner).expect(404);
    const reads = await db
      .select()
      .from(announcementReads)
      .where(eq(announcementReads.announcementId, id));
    expect(reads).toHaveLength(2);
  });
});
