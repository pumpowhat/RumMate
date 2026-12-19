import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { eq, inArray } from 'drizzle-orm';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  files,
  invites,
  memberBalances,
  messages,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';
import type { MeDto } from '../src/modules/auth/auth.dto.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

describe('F1 profile editing (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let roomId: string;
  const alice = randomUUID();
  const bob = randomUUID();
  const googleUser = randomUUID();
  const googleAvatar = 'https://lh3.googleusercontent.com/a/original-photo';
  const people = [alice, bob, googleUser];

  const http = () => request(app.getHttpServer());
  const bearer = (sub: string) => ({
    Authorization: `Bearer ${jwt.sign({ sub, role: 'USER' })}`,
  });

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-profile-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'profile-e2e-only-secret');
    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = module.createNestApplication();
    configureApp(app);
    await app.init();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values([
      {
        id: alice,
        email: `${alice}@example.com`,
        displayName: 'Alice',
        passwordHash: 'not-used',
      },
      {
        id: bob,
        email: `${bob}@example.com`,
        displayName: 'Bob',
        passwordHash: 'not-used',
      },
      {
        id: googleUser,
        email: `${googleUser}@example.com`,
        displayName: 'Google User',
        googleSub: `sub-${googleUser}`,
        avatarUrl: googleAvatar,
      },
    ]);

    const created = await http()
      .post('/api/v1/rooms')
      .set(bearer(alice))
      .send({ name: 'Profile Test Room', maxMembers: 4 })
      .expect(201);
    roomId = (created.body as { id: string }).id;
  });

  afterAll(async () => {
    try {
      if (db && roomId) {
        await db.transaction(async (tx) => {
          await tx.delete(messages).where(eq(messages.roomId, roomId));
          await tx.delete(invites).where(eq(invites.roomId, roomId));
          await tx
            .delete(memberBalances)
            .where(eq(memberBalances.roomId, roomId));
          await tx
            .update(users)
            .set({ avatarFileId: null })
            .where(inArray(users.id, people));
          await tx.delete(files).where(inArray(files.uploaderUserId, people));
          await tx.delete(roomFunds).where(eq(roomFunds.roomId, roomId));
          await tx.delete(roomMembers).where(eq(roomMembers.roomId, roomId));
          await tx.delete(rooms).where(eq(rooms.id, roomId));
        });
      }
      if (db) {
        await db.delete(users).where(inArray(users.id, people));
      }
    } finally {
      try {
        await app?.close();
      } finally {
        vi.unstubAllEnvs();
        if (dir) await rm(dir, { recursive: true, force: true });
      }
    }
  });

  it('validates displayName trimming and length on PATCH /me', async () => {
    await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ displayName: '   ' })
      .expect(400);

    await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ displayName: 'x'.repeat(51) })
      .expect(400);

    const updated = await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ displayName: '  Alice Nguyễn  ' })
      .expect(200);
    expect((updated.body as MeDto).displayName).toBe('Alice Nguyễn');
  });

  it('preserves Google avatarUrl when only displayName is updated', async () => {
    const updated = await http()
      .patch('/api/v1/me')
      .set(bearer(googleUser))
      .send({ displayName: 'Google Renamed' })
      .expect(200);
    expect(updated.body).toMatchObject({
      displayName: 'Google Renamed',
      avatarUrl: googleAvatar,
    });
  });

  it('rejects oversized personal avatar uploads (> 5 MB) with 400', async () => {
    const big = Buffer.alloc(5 * 1024 * 1024 + 1);
    png.copy(big);
    await http()
      .post('/api/v1/files')
      .set(bearer(alice))
      .attach('file', big, 'too-big.png')
      .expect(400);
  });

  it('rejects avatarFileId owned by another user or scoped to a room with 400', async () => {
    const bobUpload = await http()
      .post('/api/v1/files')
      .set(bearer(bob))
      .attach('file', png, 'bob.png')
      .expect(201);
    const bobFileId = (bobUpload.body as { id: string }).id;

    await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ avatarFileId: bobFileId })
      .expect(400);

    const roomUpload = await http()
      .post('/api/v1/files')
      .set(bearer(alice))
      .field('roomId', roomId)
      .attach('file', png, 'room.png')
      .expect(201);
    const roomFileId = (roomUpload.body as { id: string }).id;

    await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ avatarFileId: roomFileId })
      .expect(400);
  });

  it('saves avatarFileId and serves signed avatarUrl across /me, members, room, and chat', async () => {
    const uploaded = await http()
      .post('/api/v1/files')
      .set(bearer(alice))
      .attach('file', png, 'avatar.png')
      .expect(201);
    const avatarFileId = (uploaded.body as { id: string }).id;

    const patched = await http()
      .patch('/api/v1/me')
      .set(bearer(alice))
      .send({ displayName: 'Alice Avatar', avatarFileId })
      .expect(200);
    const me = patched.body as MeDto;
    expect(me.displayName).toBe('Alice Avatar');
    expect(me.avatarUrl).toMatch(
      new RegExp(
        `^/api/v1/files/${avatarFileId}/content\\?expires=\\d+&signature=[0-9a-f]{64}$`,
      ),
    );

    const download = await http().get(me.avatarUrl!).expect(200);
    expect(download.body).toEqual(png);

    const fetchedMe = await http()
      .get('/api/v1/me')
      .set(bearer(alice))
      .expect(200);
    expect((fetchedMe.body as MeDto).avatarUrl).toContain(
      `/api/v1/files/${avatarFileId}/content`,
    );

    const membersRes = await http()
      .get(`/api/v1/rooms/${roomId}/members`)
      .set(bearer(alice))
      .expect(200);
    expect(membersRes.body).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          userId: alice,
          displayName: 'Alice Avatar',
          avatarUrl: expect.stringContaining(
            `/api/v1/files/${avatarFileId}/content`,
          ),
        }),
      ]),
    );

    const roomRes = await http()
      .get(`/api/v1/rooms/${roomId}`)
      .set(bearer(alice))
      .expect(200);
    expect(roomRes.body.owner.avatarUrl).toContain(
      `/api/v1/files/${avatarFileId}/content`,
    );

    await http()
      .post(`/api/v1/rooms/${roomId}/messages`)
      .set(bearer(alice))
      .send({ type: 'TEXT', content: 'Xin chào' })
      .expect(201);
    const chatRes = await http()
      .get(`/api/v1/rooms/${roomId}/messages`)
      .set(bearer(alice))
      .expect(200);
    expect(chatRes.body[0].sender.avatarUrl).toContain(
      `/api/v1/files/${avatarFileId}/content`,
    );
  });
});
