import { Controller, Get, type INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { Test } from '@nestjs/testing';
import { eq, like } from 'drizzle-orm';
import { createHash, randomUUID } from 'node:crypto';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import {
  CurrentMember,
  RoomScoped,
} from '../src/common/decorators/room.decorators.js';
import type { RoomMembership } from '../src/common/guards/access.types.js';
import { ROOM_MEMBERSHIP_READER } from '../src/common/guards/room-membership-reader.js';
import type { Database } from '../src/database/database.types.js';
import { refreshTokens, users } from '../src/database/schema/identity.js';
import type { MeDto, TokenPairDto } from '../src/modules/auth/auth.dto.js';
import { GoogleTokenVerifier } from '../src/modules/auth/google-token-verifier.js';
import { MembersModule } from '../src/modules/members/members.module.js';

@Controller('test-auth/rooms/:roomId')
class RoomAccessController {
  @Get()
  @RoomScoped()
  room(@CurrentMember() member: RoomMembership) {
    return { roomId: member.roomId, memberId: member.id, role: member.role };
  }
}

describe('F1 authentication (e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  const prefix = `auth-e2e-${randomUUID()}`;
  const email = (name: string, domain = 'example.com') =>
    `${prefix}-${name}@${domain}`;
  const password = 'test-password-42';
  const displayName = 'Nhật';
  const verify = vi.fn<GoogleTokenVerifier['verify']>();
  const findActiveMember = vi.fn<() => Promise<RoomMembership>>();
  const auth = (path: string) =>
    request(app.getHttpServer()).post(`/api/v1/auth/${path}`);
  const me = (accessToken: string) =>
    request(app.getHttpServer())
      .get('/api/v1/me')
      .set('Authorization', `Bearer ${accessToken}`);
  const refresh = (refreshToken: string) =>
    auth('refresh').send({ refreshToken });
  const tokenHash = (value: string) =>
    createHash('sha256').update(value).digest('hex');
  const register = async (email: string) => {
    const result = await auth('register')
      .send({ email, password, displayName })
      .expect(201);
    return result.body as TokenPairDto;
  };

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'f1-e2e-only-signing-key');
    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule, MembersModule],
      controllers: [RoomAccessController],
    })
      .overrideProvider(GoogleTokenVerifier)
      .useValue({ verify })
      .overrideProvider(ROOM_MEMBERSHIP_READER)
      .useValue({ findActiveMember })
      .compile();
    app = module.createNestApplication();
    configureApp(app);
    db = app.get<Database>(getDrizzleToken());
    await app.init();
  });

  afterAll(async () => {
    try {
      await db?.delete(users).where(like(users.email, `${prefix}-%`));
    } finally {
      try {
        await app?.close();
      } finally {
        vi.unstubAllEnvs();
      }
    }
  });

  it('normalizes email, stores password and refresh hashes, and authenticates API calls', async () => {
    const address = email('register');
    const pair = await register(`  ${address.toUpperCase()}  `);
    const { body } = await me(pair.accessToken).expect(200);
    const profile = body as MeDto;
    expect(profile).toEqual({
      id: expect.any(String),
      email: address,
      emailVerified: false,
      displayName,
      avatarUrl: null,
      systemRole: 'USER',
    });
    const [stored] = await db
      .select()
      .from(users)
      .where(eq(users.id, profile.id));
    expect(stored.passwordHash).toMatch(/^\$argon2id\$/);
    const [session] = await db
      .select()
      .from(refreshTokens)
      .where(eq(refreshTokens.userId, profile.id));
    expect(session.tokenHash).toBe(tokenHash(pair.refreshToken));

    const roomId = randomUUID();
    const membership: RoomMembership = {
      id: randomUUID(),
      roomId,
      userId: profile.id,
      status: 'ACTIVE',
      role: 'OWNER',
      permissions: [],
    };
    findActiveMember.mockResolvedValueOnce(membership);
    const login = await auth('login')
      .send({ email: address.toUpperCase(), password })
      .expect(200);
    const loggedIn = login.body as TokenPairDto;
    expect(loggedIn.refreshToken).not.toBe(pair.refreshToken);
    await request(app.getHttpServer())
      .get(`/api/v1/test-auth/rooms/${roomId}`)
      .set('Authorization', `Bearer ${loggedIn.accessToken}`)
      .expect(200)
      .expect({ roomId, memberId: membership.id, role: 'OWNER' });
  });

  it('handles racing registrations and rejects invalid passwords', async () => {
    const address = email('duplicate');
    const data = { email: address, displayName, password };
    const responses = await Promise.all([
      auth('register').send(data),
      auth('register').send({ ...data, email: address.toUpperCase() }),
    ]);
    expect(responses.map(({ status }) => status).sort((a, b) => a - b)).toEqual(
      [201, 409],
    );
    await auth('register')
      .send({ ...data, email: email('weak'), password: 'letters-only' })
      .expect(400);
    await auth('register')
      .send({ ...data, email: email('bad-type'), password: 12345678 })
      .expect(400);
  });

  it('returns the same login error for wrong passwords and nonexistent emails', async () => {
    const address = email('login');
    await register(address);
    const wrongPassword = await auth('login')
      .send({ email: address, password: 'wrong' })
      .expect(401);
    await auth('login')
      .send({ email: email('unknown'), password: 'wrong' })
      .expect(401)
      .expect(wrongPassword.body);
  });

  it('blocks already issued access tokens, login and refresh after locking a user', async () => {
    const address = email('locked');
    const tokens = await register(address);
    await db
      .update(users)
      .set({ status: 'LOCKED' })
      .where(eq(users.email, address));
    await me(tokens.accessToken).expect(401);
    await refresh(tokens.refreshToken).expect(403);
    await auth('login').send({ email: address, password }).expect(403);
  });

  it('commits the family revocation on reuse, even after the replaced token expired', async () => {
    const first = await register(email('reuse'));
    const rotation = await refresh(first.refreshToken).expect(200);
    const next = rotation.body as TokenPairDto;
    await db
      .update(refreshTokens)
      .set({
        issuedAt: new Date(Date.now() - 2000),
        expiresAt: new Date(Date.now() - 1000),
      })
      .where(eq(refreshTokens.tokenHash, tokenHash(first.refreshToken)));
    await refresh(first.refreshToken).expect(401);
    await refresh(next.refreshToken).expect(401);
    const [revoked] = await db
      .select()
      .from(refreshTokens)
      .where(eq(refreshTokens.tokenHash, tokenHash(next.refreshToken)));
    expect(revoked.revokeReason).toBe('REUSE');
  });

  it('allows only one concurrent refresh and revokes its successor on reuse', async () => {
    const tokens = await register(email('concurrent'));
    const results = await Promise.all([
      refresh(tokens.refreshToken),
      refresh(tokens.refreshToken),
    ]);
    expect(results.map(({ status }) => status).sort((a, b) => a - b)).toEqual([
      200, 401,
    ]);
    const rotated = results.find(({ status }) => status === 200)
      ?.body as TokenPairDto;
    await refresh(rotated.refreshToken).expect(401);
  });

  it('rejects expired and unknown tokens', async () => {
    const tokens = await register(email('expired'));
    await db
      .update(refreshTokens)
      .set({
        issuedAt: new Date(Date.now() - 2000),
        expiresAt: new Date(Date.now() - 1000),
      })
      .where(eq(refreshTokens.tokenHash, tokenHash(tokens.refreshToken)));
    await refresh(tokens.refreshToken).expect(401);
    await refresh('unknown-token').expect(401);
  });

  it('logs out a single session and accepts repeated logout requests', async () => {
    const address = email('logout');
    const first = await register(address);
    const rotation = await refresh(first.refreshToken).expect(200);
    const second = await auth('login')
      .send({ email: address, password })
      .expect(200);
    for (let attempt = 0; attempt < 2; attempt++) {
      await auth('logout')
        .send({ refreshToken: first.refreshToken })
        .expect(204);
    }
    await refresh((rotation.body as TokenPairDto).refreshToken).expect(401);
    await refresh((second.body as TokenPairDto).refreshToken).expect(200);
  });

  it('creates a Google account and later identifies it by subject even if the email changes', async () => {
    const sub = randomUUID();
    const address = email('google', 'gmail.com');
    verify.mockResolvedValueOnce({
      sub,
      email: address,
      email_verified: true,
      name: displayName,
    });
    const created = await auth('google')
      .send({ idToken: 'verified' })
      .expect(200);
    const profile = await me((created.body as TokenPairDto).accessToken).expect(
      200,
    );
    verify.mockResolvedValueOnce({
      sub,
      email: email('google-changed'),
      email_verified: true,
    });
    const returning = await auth('google')
      .send({ idToken: 'verified' })
      .expect(200);
    await me((returning.body as TokenPairDto).accessToken)
      .expect(200)
      .expect(profile.body);
  });

  it('links an authoritative Google email to a verified local account', async () => {
    const address = email('link', 'gmail.com');
    const tokens = await register(address);
    const profile = await me(tokens.accessToken).expect(200);
    await db
      .update(users)
      .set({ emailVerifiedAt: new Date() })
      .where(eq(users.email, address));
    verify.mockResolvedValueOnce({
      sub: randomUUID(),
      email: address,
      email_verified: true,
    });
    const linked = await auth('google')
      .send({ idToken: 'verified' })
      .expect(200);
    await me((linked.body as TokenPairDto).accessToken)
      .expect(200)
      .expect({ ...(profile.body as object), emailVerified: true });
  });

  it.each([
    ['unverified local email', 'gmail.com', false],
    ['third-party email', 'example.com', true],
  ])('does not auto-link a %s', async (_label, domain, locallyVerified) => {
    const address = email('no-link', domain);
    await register(address);
    if (locallyVerified) {
      await db
        .update(users)
        .set({ emailVerifiedAt: new Date() })
        .where(eq(users.email, address));
    }
    verify.mockResolvedValueOnce({
      sub: randomUUID(),
      email: address,
      email_verified: true,
    });
    await auth('google').send({ idToken: 'verified' }).expect(409);
    const [existing] = await db
      .select()
      .from(users)
      .where(eq(users.email, address));
    expect(existing.googleSub).toBeNull();
  });
});
