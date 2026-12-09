import { randomUUID } from 'node:crypto';
import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { eq, inArray, sql } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import { Permission } from '../src/common/guards/access.types.js';
import type { Database } from '../src/database/database.types.js';
import { PERMISSIONS } from '../src/database/schema/enums.js';
import { memberBalances, roomFunds } from '../src/database/schema/finance.js';
import { users } from '../src/database/schema/identity.js';
import { invites, roomMembers, rooms } from '../src/database/schema/rooms.js';

describe('Rooms and members (e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  const ownerId = randomUUID();
  const memberId = randomUUID();
  const outsiderId = randomUUID();
  const people = [
    { id: ownerId, displayName: 'Owner' },
    {
      id: memberId,
      displayName: 'Member',
      avatarUrl: 'https://example.com/avatar.png',
    },
    { id: outsiderId, displayName: 'Outsider' },
  ];
  const roomIds: string[] = [];
  const roomPath = '/api/v1/rooms';
  const myRoomsPath = '/api/v1/me/rooms';
  const token = (sub = ownerId) => `Bearer ${jwt.sign({ sub, role: 'USER' })}`;

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'e2e-only-access-token-secret');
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
      people.map((person) => ({
        ...person,
        email: `${person.id}@example.com`,
        passwordHash: 'unused-in-e2e',
      })),
    );
  });

  afterEach(async () => {
    if (!db || roomIds.length === 0) return;
    await db.transaction(async (tx) => {
      await tx.delete(roomFunds).where(inArray(roomFunds.roomId, roomIds));
      await tx
        .delete(memberBalances)
        .where(inArray(memberBalances.roomId, roomIds));
      await tx.delete(invites).where(inArray(invites.roomId, roomIds));
      await tx.delete(roomMembers).where(inArray(roomMembers.roomId, roomIds));
      await tx.delete(rooms).where(inArray(rooms.id, roomIds));
    });
    roomIds.length = 0;
  });

  afterAll(async () => {
    try {
      await db?.delete(users).where(
        inArray(
          users.id,
          people.map(({ id }) => id),
        ),
      );
    } finally {
      try {
        await app?.close();
      } finally {
        vi.unstubAllEnvs();
      }
    }
  });

  async function createRoom(userId = ownerId, name = 'Room 302') {
    const { body } = await request(app.getHttpServer())
      .post(roomPath)
      .set('Authorization', token(userId))
      .send({ name, maxMembers: 4 })
      .expect(201);
    const room = body as {
      id: string;
      membership: { id: string };
    };
    roomIds.push(room.id);
    return room;
  }

  async function addMember(roomId: string, userId = memberId) {
    const [member] = await db
      .insert(roomMembers)
      .values({ roomId, userId, permissions: [Permission.ChoreAssign] })
      .returning({ id: roomMembers.id });
    await db.insert(memberBalances).values({ roomId, memberId: member.id });
    return member.id;
  }

  it('creates the room, active owner and zero balance together', async () => {
    const room = await createRoom(ownerId, '  Room 302  ');
    expect(room).toMatchObject({
      name: 'Room 302',
      address: null,
      maxMembers: 4,
      ownerMemberId: room.membership.id,
      status: 'ACTIVE',
      membership: {
        roomId: room.id,
        userId: ownerId,
        role: 'OWNER',
        status: 'ACTIVE',
        permissions: [...PERMISSIONS],
        joinedAt: expect.any(String),
      },
    });
    const [balance] = await db
      .select()
      .from(memberBalances)
      .where(eq(memberBalances.memberId, room.membership.id));
    expect(balance).toMatchObject({ roomId: room.id, net: 0 });
    await request(app.getHttpServer())
      .get(`${roomPath}/${room.id}`)
      .set('Authorization', token())
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          id: room.id,
          owner: { id: room.membership.id, displayName: 'Owner' },
          memberCount: 1,
        }),
      );
  });

  it('rejects invalid room input and requires authentication', async () => {
    const http = request(app.getHttpServer());
    await http.post(roomPath).send({ name: 'Room', maxMembers: 4 }).expect(401);
    await http.get(myRoomsPath).expect(401);
    await http
      .post(roomPath)
      .set('Authorization', token())
      .send({ name: '   ', maxMembers: 2_147_483_648 })
      .expect(400)
      .expect(({ body }) =>
        expect(body.details).toEqual(
          expect.arrayContaining([
            expect.objectContaining({ field: 'name' }),
            expect.objectContaining({ field: 'maxMembers' }),
          ]),
        ),
      );
  });

  it('lists each active room with the caller role and total active member count', async () => {
    const owned = await createRoom();
    const joined = await createRoom(outsiderId, 'Shared room');
    const left = await createRoom(outsiderId, 'Previous room');
    await addMember(joined.id, ownerId);
    await db.insert(roomMembers).values({
      roomId: left.id,
      userId: ownerId,
      status: 'LEFT',
      leftAt: sql`now()`,
    });

    await request(app.getHttpServer())
      .get(myRoomsPath)
      .set('Authorization', token())
      .expect(200)
      .expect(({ body }) => {
        expect(body).toHaveLength(2);
        expect(body).toEqual(
          expect.arrayContaining([
            {
              id: owned.id,
              name: 'Room 302',
              role: 'OWNER',
              memberCount: 1,
              maxMembers: 4,
            },
            {
              id: joined.id,
              name: 'Shared room',
              role: 'MEMBER',
              memberCount: 2,
              maxMembers: 4,
            },
          ]),
        );
      });
  });

  it('lists only active members with the stored profile, role and permissions', async () => {
    const room = await createRoom();
    const membershipId = await addMember(room.id);
    await db.insert(roomMembers).values({
      roomId: room.id,
      userId: outsiderId,
      status: 'LEFT',
      leftAt: sql`now()`,
    });
    const path = `${roomPath}/${room.id}/members`;
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token(outsiderId))
      .expect(403);
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token(memberId))
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject([
          { id: room.membership.id, displayName: 'Owner', role: 'OWNER' },
          {
            id: membershipId,
            userId: memberId,
            displayName: 'Member',
            avatarUrl: 'https://example.com/avatar.png',
            role: 'MEMBER',
            permissions: [Permission.ChoreAssign],
            joinedAt: expect.any(String),
          },
        ]),
      );
  });

  it('restricts editing and archiving to the owner and enforces current capacity', async () => {
    const room = await createRoom();
    await addMember(room.id);
    const path = `${roomPath}/${room.id}`;
    const http = request(app.getHttpServer());
    await http.get(path).set('Authorization', token(outsiderId)).expect(403);
    await http
      .patch(path)
      .set('Authorization', token(memberId))
      .send({ name: 'New' })
      .expect(403);
    await http.delete(path).set('Authorization', token(memberId)).expect(403);
    await http
      .patch(path)
      .set('Authorization', token())
      .send({ name: null })
      .expect(400);
    await http
      .patch(path)
      .set('Authorization', token())
      .send({ name: 'New', maxMembers: 1 })
      .expect(422);
    await http
      .get(path)
      .set('Authorization', token())
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          name: 'Room 302',
          maxMembers: 4,
          memberCount: 2,
        }),
      );
    await http
      .patch(path)
      .set('Authorization', token())
      .send({ name: ' New ', address: '123 Main Street', maxMembers: 2 })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          name: 'New',
          address: '123 Main Street',
          maxMembers: 2,
        }),
      );
    await http
      .patch(path)
      .set('Authorization', token())
      .send({ address: null })
      .expect(200)
      .expect(({ body }) => expect(body).toMatchObject({ address: null }));
    await http.delete(path).set('Authorization', token()).expect(409);
  });

  it('rejects archiving with unsettled balances and archives an eligible room', async () => {
    const room = await createRoom();
    const path = `${roomPath}/${room.id}`;
    const http = request(app.getHttpServer());
    await db
      .update(memberBalances)
      .set({ net: -100 })
      .where(eq(memberBalances.memberId, room.membership.id));
    await http.delete(path).set('Authorization', token()).expect(409);
    await db
      .update(memberBalances)
      .set({ net: 0 })
      .where(eq(memberBalances.memberId, room.membership.id));
    await db.insert(roomFunds).values({ roomId: room.id, balance: 100 });
    await http.delete(path).set('Authorization', token()).expect(409);
    await db
      .update(roomFunds)
      .set({ balance: 0 })
      .where(eq(roomFunds.roomId, room.id));
    await http.delete(path).set('Authorization', token()).expect(204);

    const [archived] = await db
      .select()
      .from(rooms)
      .where(eq(rooms.id, room.id));
    expect(archived).toMatchObject({ status: 'ARCHIVED', ownerMemberId: null });
    const [membership] = await db
      .select()
      .from(roomMembers)
      .where(eq(roomMembers.id, room.membership.id));
    expect(membership).toMatchObject({
      status: 'LEFT',
      role: 'MEMBER',
      leftAt: expect.any(Date),
    });
    await http.get(path).set('Authorization', token()).expect(403);
    await http
      .get(myRoomsPath)
      .set('Authorization', token())
      .expect(200)
      .expect([]);
  });
});
