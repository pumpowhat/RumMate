import { randomUUID } from 'node:crypto';
import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { and, eq, sql } from 'drizzle-orm';
import { toBuffer } from 'qrcode';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import { Permission } from '../src/common/guards/access.types.js';
import type { Database } from '../src/database/database.types.js';
import { auditLogs } from '../src/database/schema/admin.js';
import { memberBalances } from '../src/database/schema/finance.js';
import { users } from '../src/database/schema/identity.js';
import {
  invites,
  joinRequests,
  roomMembers,
} from '../src/database/schema/rooms.js';

describe('F3 invites and join requests (e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  const owner = randomUUID();
  const reviewer = randomUUID();
  const applicant = randomUUID();
  const another = randomUUID();
  const roomPath = '/api/v1/rooms';
  const http = () => request(app.getHttpServer());
  const auth = (sub = owner) => `Bearer ${jwt.sign({ sub, role: 'USER' })}`;
  const invitesPath = (roomId: string) => `${roomPath}/${roomId}/invites`;
  const queuePath = (roomId: string) => `${roomPath}/${roomId}/join-requests`;
  const codePath = (code: string) => `/api/v1/invites/${code}`;

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'f3-e2e-only-access-token-secret');
    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = module.createNestApplication();
    configureApp(app);
    await app.init();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    await db.insert(users).values(
      [owner, reviewer, applicant, another].map((id, index) => ({
        id,
        email: `${id}@example.com`,
        displayName: ['Owner', 'Reviewer', 'Applicant', 'Another applicant'][
          index
        ],
        passwordHash: 'unused-in-e2e',
      })),
    );
  });

  afterAll(async () => {
    // F3 writes append-only audit records referencing these UUID fixtures.
    // The E2E database is disposable, so keep those records and their parents.
    try {
      await app?.close();
    } finally {
      vi.unstubAllEnvs();
    }
  });

  async function createRoom(maxMembers = 5) {
    const { body } = await http()
      .post(roomPath)
      .set('Authorization', auth())
      .send({ name: 'F3 test room', maxMembers })
      .expect(201);
    return body as { id: string; membership: { id: string } };
  }

  async function mint(roomId: string, maxUses?: number) {
    const req = http().post(invitesPath(roomId)).set('Authorization', auth());
    if (maxUses !== undefined) req.send({ maxUses });
    const { body } = await req.expect(201);
    return body as {
      code: string;
      link: string;
      expiresAt: string;
      maxUses: number | null;
    };
  }

  function submit(code: string, userId = applicant, source = 'CODE') {
    return http()
      .post(`${codePath(code)}/join`)
      .set('Authorization', auth(userId))
      .send({ source });
  }

  function approve(roomId: string, id: string, userId = owner) {
    return http()
      .post(`${queuePath(roomId)}/${id}/approve`)
      .set('Authorization', auth(userId));
  }

  function reject(roomId: string, id: string, reason: string, userId = owner) {
    return http()
      .post(`${queuePath(roomId)}/${id}/reject`)
      .set('Authorization', auth(userId))
      .send({ reason });
  }

  function pending(roomId: string, userId = owner) {
    return http()
      .get(queuePath(roomId))
      .query({ status: 'PENDING' })
      .set('Authorization', auth(userId));
  }

  it('issues a 24-hour code, serves its deep link as an authenticated PNG, and revokes it on refresh', async () => {
    const room = await createRoom();
    const path = invitesPath(room.id);
    // Creating the room issues its first code, so the owner can share it at once.
    const { body: initial } = await http()
      .get(`${path}/current`)
      .set('Authorization', auth())
      .expect(200);
    expect(initial).toMatchObject({ maxUses: null });
    const [created] = await db
      .select()
      .from(invites)
      .where(eq(invites.code, initial.code));
    expect(created.expiresAt.getTime() - created.createdAt.getTime()).toBe(
      86_400_000,
    );
    const first = await mint(room.id);
    expect(first.code).not.toBe(initial.code);
    expect(first).toMatchObject({
      maxUses: null,
      link: `roommate://join?code=${first.code}`,
    });
    expect(first.code).toMatch(/^RUM-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$/);
    const [stored] = await db
      .select()
      .from(invites)
      .where(eq(invites.code, first.code));
    expect(stored.expiresAt.getTime() - stored.createdAt.getTime()).toBe(
      86_400_000,
    );
    await http()
      .get(`${path}/current`)
      .set('Authorization', auth())
      .expect(200, first);

    const qr = `${codePath(first.code)}/qr`;
    await http().get(qr).expect(401);
    await http().get(qr).set('Authorization', auth(applicant)).expect(403);
    await http()
      .get(`${codePath('UNKNOWN')}/qr`)
      .set('Authorization', auth())
      .expect(404);
    const png = await http()
      .get(qr)
      .set('Authorization', auth())
      .expect('Content-Type', /image\/png/)
      .expect('Cache-Control', 'private, no-store')
      .expect(200);
    expect(png.body).toEqual(
      await toBuffer(first.link, { type: 'png', width: 256 }),
    );

    const second = await mint(room.id, 2);
    expect(second.code).not.toBe(first.code);
    expect(second.maxUses).toBe(2);
    const [revoked] = await db
      .select()
      .from(invites)
      .where(eq(invites.code, first.code));
    expect(revoked).toMatchObject({
      status: 'REVOKED',
      revokedAt: expect.any(Date),
    });
    await submit(first.code)
      .expect(410)
      .expect(({ body }) => {
        expect(body.message).toBe('Invite code is no longer valid');
      });
    await http()
      .get(`${path}/current`)
      .set('Authorization', auth())
      .expect(200, second);
  });

  it('returns the same request for concurrent retries and counts a rejected request as a use', async () => {
    const room = await createRoom();
    const invite = await mint(room.id, 1);
    const [first, retry] = await Promise.all([
      submit(invite.code).expect(201),
      submit(invite.code.toLowerCase()).expect(201),
    ]);
    expect(first.body).toEqual(retry.body);
    expect(first.body).toMatchObject({
      roomId: room.id,
      status: 'PENDING',
      userId: applicant,
      source: 'CODE',
    });
    expect(
      Date.parse(first.body.expiresAt) - Date.parse(first.body.requestedAt),
    ).toBe(604_800_000);
    expect(
      await db.$count(joinRequests, eq(joinRequests.roomId, room.id)),
    ).toBe(1);
    await submit(invite.code, another).expect(410);
    await reject(room.id, first.body.id, '   ').expect(400);
    await reject(room.id, first.body.id, '  No available place  ')
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          status: 'REJECTED',
          rejectReason: 'No available place',
        }),
      );
    await approve(room.id, first.body.id).expect(409);
    await reject(room.id, first.body.id, 'Again').expect(409);
    await submit(invite.code, another).expect(410);
  });

  it('keeps one current code during concurrent refresh and gives its final use to one applicant', async () => {
    const room = await createRoom();
    const [first, second] = await Promise.all([
      mint(room.id, 1),
      mint(room.id, 1),
    ]);
    const { body: current } = await http()
      .get(`${invitesPath(room.id)}/current`)
      .set('Authorization', auth())
      .expect(200);
    expect(first.code).not.toBe(second.code);
    expect([first.code, second.code]).toContain(current.code);
    const revoked = first.code === current.code ? second : first;
    await submit(revoked.code).expect(410);

    const attempts = await Promise.all([
      submit(current.code),
      submit(current.code, another),
    ]);
    expect(attempts.map(({ status }) => status).sort((a, b) => a - b)).toEqual([
      201, 410,
    ]);
    expect(
      await db.$count(joinRequests, eq(joinRequests.roomId, room.id)),
    ).toBe(1);
  });

  it('allows delegated approval, preserves a request across invite refresh, and creates the member and zero balance', async () => {
    const room = await createRoom();
    const [member] = await db
      .insert(roomMembers)
      .values({ roomId: room.id, userId: reviewer })
      .returning();
    const first = await mint(room.id);
    const { body: submitted } = await submit(
      first.code,
      applicant,
      'QR',
    ).expect(201);
    await http()
      .post(invitesPath(room.id))
      .set('Authorization', auth(reviewer))
      .send({})
      .expect(403);
    await pending(room.id, reviewer).expect(403);
    await approve(room.id, submitted.id, reviewer).expect(403);
    await reject(room.id, submitted.id, 'Denied', reviewer).expect(403);

    await db
      .update(roomMembers)
      .set({ permissions: [Permission.MemberApprove] })
      .where(eq(roomMembers.id, member.id));
    const refreshed = await http()
      .post(invitesPath(room.id))
      .set('Authorization', auth(reviewer))
      .send({})
      .expect(201);
    await submit(refreshed.body.code).expect(201, submitted);
    await pending(room.id, reviewer)
      .expect(200)
      .expect(({ body }) =>
        expect(body).toEqual({
          items: [
            expect.objectContaining({
              id: submitted.id,
              source: 'QR',
              applicant: {
                id: applicant,
                displayName: 'Applicant',
                email: `${applicant}@example.com`,
              },
            }),
          ],
          nextCursor: null,
        }),
      );
    const otherRoom = await createRoom();
    await approve(otherRoom.id, submitted.id).expect(404);
    await approve(room.id, submitted.id, reviewer)
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          status: 'APPROVED',
          reviewedByMemberId: member.id,
        }),
      );
    const [approved] = await db
      .select()
      .from(roomMembers)
      .where(
        and(eq(roomMembers.roomId, room.id), eq(roomMembers.userId, applicant)),
      );
    expect(approved).toMatchObject({
      status: 'ACTIVE',
      role: 'MEMBER',
      permissions: [Permission.ExpenseCreate],
    });
    const [balance] = await db
      .select()
      .from(memberBalances)
      .where(eq(memberBalances.memberId, approved.id));
    expect(balance).toMatchObject({ roomId: room.id, net: 0 });
    const audit = await db
      .select()
      .from(auditLogs)
      .where(eq(auditLogs.entityId, submitted.id));
    expect(audit).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          action: 'join_request.submitted',
          actorUserId: applicant,
        }),
        expect.objectContaining({
          action: 'join_request.approved',
          actorUserId: reviewer,
        }),
      ]),
    );
    await http()
      .get('/api/v1/me/rooms')
      .set('Authorization', auth(applicant))
      .expect(200)
      .expect(({ body }) =>
        expect(body).toContainEqual(expect.objectContaining({ id: room.id })),
      );
    await submit(refreshed.body.code)
      .expect(409)
      .expect(({ body }) =>
        expect(body.message).toBe('Already a member of this room'),
      );
    await pending(room.id).expect(200, { items: [], nextCursor: null });
  });

  it('checks capacity both at submission and when concurrent approvals compete for the last place', async () => {
    const full = await createRoom(1);
    await submit((await mint(full.id)).code)
      .expect(409)
      .expect(({ body }) => expect(body.message).toBe('Room is full'));
    const room = await createRoom(2);
    const invite = await mint(room.id);
    const first = await submit(invite.code).expect(201);
    const second = await submit(invite.code, another).expect(201);
    const results = await Promise.all([
      approve(room.id, first.body.id),
      approve(room.id, second.body.id),
    ]);
    expect(
      results.map((result) => result.status).sort((a, b) => a - b),
    ).toEqual([200, 409]);
    expect(results.find((result) => result.status === 409)?.body.message).toBe(
      'Room is full',
    );
    expect(await db.$count(roomMembers, eq(roomMembers.roomId, room.id))).toBe(
      2,
    );
    expect(
      await db.$count(memberBalances, eq(memberBalances.roomId, room.id)),
    ).toBe(2);
    await pending(room.id)
      .expect(200)
      .expect(({ body }) => expect(body.items).toHaveLength(1));
  });

  it('rejects elapsed invites and requests and allows a fresh submission after a pending request expires', async () => {
    const room = await createRoom();
    const first = await mint(room.id);
    const { body: created } = await submit(first.code).expect(201);
    await db
      .update(invites)
      .set({
        createdAt: sql`now() - interval '2 days'`,
        expiresAt: sql`now() - interval '1 day'`,
      })
      .where(eq(invites.code, first.code));
    await http()
      .get(`${invitesPath(room.id)}/current`)
      .set('Authorization', auth())
      .expect(404);
    await submit(first.code, another).expect(410);
    await db
      .update(joinRequests)
      .set({
        requestedAt: sql`now() - interval '8 days'`,
        expiresAt: sql`now() - interval '1 day'`,
      })
      .where(eq(joinRequests.id, created.id));
    await pending(room.id).expect(200, { items: [], nextCursor: null });
    await approve(room.id, created.id).expect(409);
    await reject(room.id, created.id, 'Too late').expect(409);
    const fresh = await submit((await mint(room.id)).code).expect(201);
    expect(fresh.body.id).not.toBe(created.id);
    const [stale] = await db
      .select()
      .from(joinRequests)
      .where(eq(joinRequests.id, created.id));
    expect(stale).toMatchObject({
      status: 'EXPIRED',
      resolvedAt: expect.any(Date),
    });
  });

  it('returns a stable cursor page and validates codes, bodies, and filters', async () => {
    const room = await createRoom();
    const path = invitesPath(room.id);
    await http().post(path).send({}).expect(401);
    for (const maxUses of [null, 0, 1.5, '2', 2_147_483_648]) {
      await http()
        .post(path)
        .set('Authorization', auth())
        .send({ maxUses })
        .expect(400);
    }
    const invite = await mint(room.id);
    await submit('UNKNOWN').expect(404);
    await submit(invite.code, applicant, 'wrong').expect(400);
    const first = await submit(invite.code).expect(201);
    const second = await submit(invite.code, another).expect(201);
    // Force a timestamp tie so the cursor has to use the UUID tiebreaker.
    await db
      .update(joinRequests)
      .set({ requestedAt: sql`now() - interval '1 minute'` })
      .where(eq(joinRequests.roomId, room.id));
    const [latest, older] = [
      String(first.body.id),
      String(second.body.id),
    ].sort((a, b) => b.localeCompare(a));
    const page = await pending(room.id).query({ limit: 1 }).expect(200);
    expect(page.body.items).toEqual([expect.objectContaining({ id: latest })]);
    await pending(room.id)
      .query({ limit: 1, cursor: page.body.nextCursor })
      .expect(200)
      .expect(({ body }) => {
        expect(body.items).toEqual([expect.objectContaining({ id: older })]);
        expect(body.nextCursor).toBeNull();
      });
    await pending(room.id).query({ cursor: 'invalid' }).expect(400);
    await http()
      .get(queuePath(room.id))
      .query({ status: 'APPROVED' })
      .set('Authorization', auth())
      .expect(400);
  });

  it('documents all seven authenticated endpoints and the binary QR response in OpenAPI', async () => {
    const { body } = await http().get('/api/docs-json').expect(200);
    const rules = [
      ['/api/v1/rooms/{roomId}/invites', 'post'],
      ['/api/v1/rooms/{roomId}/invites/current', 'get'],
      ['/api/v1/invites/{code}/qr', 'get'],
      ['/api/v1/invites/{code}/join', 'post'],
      ['/api/v1/rooms/{roomId}/join-requests', 'get'],
      ['/api/v1/rooms/{roomId}/join-requests/{id}/approve', 'post'],
      ['/api/v1/rooms/{roomId}/join-requests/{id}/reject', 'post'],
    ];
    for (const [path, method] of rules) {
      expect(body.paths[path][method]).toMatchObject({
        tags: ['Invites'],
        security: [{ bearer: [] }],
      });
    }
    expect(
      body.paths['/api/v1/invites/{code}/qr'].get.responses['200'].content[
        'image/png'
      ].schema,
    ).toEqual({ type: 'string', format: 'binary' });
  });
});
