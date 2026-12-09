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
import {
  invites,
  permissionLogs,
  roomMembers,
  rooms,
} from '../src/database/schema/rooms.js';
import { absences, ownershipTransfers } from '../src/database/schema/stays.js';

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
      await tx.delete(absences).where(inArray(absences.roomId, roomIds));
      await tx
        .delete(permissionLogs)
        .where(inArray(permissionLogs.roomId, roomIds));
      await tx
        .delete(ownershipTransfers)
        .where(inArray(ownershipTransfers.roomId, roomIds));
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

  describe('F4 member management', () => {
    const managePaths = (roomId: string, membershipId: string) => {
      const room = `${roomPath}/${roomId}`;
      const member = `${room}/members/${membershipId}`;
      return {
        room,
        member,
        permissions: `${member}/permissions`,
        owner: `${room}/owner`,
      };
    };

    it('replaces delegated permissions and exposes a scoped, paginated audit history', async () => {
      const room = await createRoom();
      const membershipId = await addMember(room.id);
      const otherRoom = await createRoom(outsiderId);
      const otherMembershipId = await addMember(otherRoom.id);
      const paths = managePaths(room.id, membershipId);
      const otherPaths = managePaths(otherRoom.id, otherMembershipId);
      const history = `${paths.room}/permission-logs`;
      const queue = `${paths.room}/join-requests`;
      const http = request(app.getHttpServer());
      const memberAuth = token(memberId);
      const grants = [Permission.InventoryManage, Permission.MemberApprove];

      await http.get(queue).set('Authorization', memberAuth).expect(403);
      await http
        .patch(paths.permissions)
        .set('Authorization', token())
        .send({ permissions: [...grants].reverse() })
        .expect(200)
        .expect(({ body }) =>
          expect(body).toMatchObject({ id: membershipId, permissions: grants }),
        );
      await http.get(queue).set('Authorization', memberAuth).expect(200);
      await http
        .patch(paths.permissions)
        .set('Authorization', token())
        .send({ permissions: grants })
        .expect(200);
      await http
        .patch(paths.permissions)
        .set('Authorization', token())
        .send({ permissions: [] })
        .expect(200);
      await http.get(queue).set('Authorization', memberAuth).expect(403);
      await http
        .patch(otherPaths.permissions)
        .set('Authorization', token(outsiderId))
        .send({ permissions: [] })
        .expect(200);

      await http
        .get(history)
        .set('Authorization', token(outsiderId))
        .expect(403);
      await http
        .get(history)
        .query({ memberId: 'invalid' })
        .set('Authorization', memberAuth)
        .expect(400);
      await http
        .get(history)
        .query({ cursor: 'invalid' })
        .set('Authorization', memberAuth)
        .expect(400);
      await http
        .get(history)
        .query({ memberId: otherMembershipId })
        .set('Authorization', memberAuth)
        .expect(200)
        .expect({ items: [], nextCursor: null });
      const actor = {
        memberId: membershipId,
        changedByMemberId: room.membership.id,
        changedByDisplayName: 'Owner',
      };
      const { body: first } = await http
        .get(history)
        .query({ limit: 1 })
        .set('Authorization', memberAuth)
        .expect(200);
      expect(first).toMatchObject({
        items: [
          {
            ...actor,
            before: grants,
            after: [],
            createdAt: expect.any(String),
          },
        ],
        nextCursor: expect.any(String),
      });
      const { body: second } = await http
        .get(history)
        .query({ limit: 1, cursor: first.nextCursor, memberId: membershipId })
        .set('Authorization', memberAuth)
        .expect(200);
      expect(second).toMatchObject({
        items: [
          {
            ...actor,
            before: [Permission.ChoreAssign],
            after: grants,
            createdAt: expect.any(String),
          },
        ],
        nextCursor: null,
      });
    });

    it('rejects unauthorized callers, invalid grants, and invalid membership targets', async () => {
      const room = await createRoom();
      const membershipId = await addMember(room.id);
      const otherRoom = await createRoom(outsiderId);
      const http = request(app.getHttpServer());
      const ownerAuth = token();
      const memberAuth = token(memberId);
      const paths = managePaths(room.id, membershipId);
      const grants = [Permission.MemberApprove];
      await http
        .patch(paths.permissions)
        .set('Authorization', ownerAuth)
        .send({ permissions: grants })
        .expect(200);

      function mutations(targetId: string, auth: string) {
        const target = managePaths(room.id, targetId);
        return [
          http
            .patch(target.permissions)
            .set('Authorization', auth)
            .send({ permissions: [] }),
          http.delete(target.member).set('Authorization', auth),
          http
            .post(target.owner)
            .set('Authorization', auth)
            .send({ memberId: targetId }),
        ];
      }

      for (const mutation of mutations(membershipId, memberAuth)) {
        await mutation.expect(403);
      }
      for (const mutation of mutations(room.membership.id, ownerAuth)) {
        await mutation
          .expect(409)
          .expect(({ body }) =>
            expect(body.message).toBe('Cannot change the room owner'),
          );
      }
      for (const permissions of [
        'chore.assign',
        [42],
        ['room.manage'],
        ['member.manage'],
        [...grants, ...grants],
      ]) {
        await http
          .patch(paths.permissions)
          .set('Authorization', ownerAuth)
          .send({ permissions })
          .expect(400);
      }
      await db
        .update(roomMembers)
        .set({ status: 'LEFT', leftAt: sql`clock_timestamp()` })
        .where(eq(roomMembers.id, membershipId));
      for (const targetId of [
        randomUUID(),
        otherRoom.membership.id,
        membershipId,
      ]) {
        for (const mutation of mutations(targetId, ownerAuth)) {
          await mutation.expect(404);
        }
      }
    });

    it('removes a settled member, cancelling their pending requests, and refuses one who owes', async () => {
      const room = await createRoom();
      const membershipId = await addMember(room.id);
      const paths = managePaths(room.id, membershipId);
      const http = request(app.getHttpServer());
      const memberAuth = token(memberId);
      await db
        .update(memberBalances)
        .set({ net: -100 })
        .where(eq(memberBalances.memberId, membershipId));
      await http.get(paths.room).set('Authorization', memberAuth).expect(200);
      // Same rule as leaving: the balance is settled first.
      await http
        .delete(paths.member)
        .set('Authorization', token())
        .expect(409)
        .expect(({ body }) =>
          expect(body.message).toBe('Member must settle their balance first'),
        );
      await db
        .update(memberBalances)
        .set({ net: 0 })
        .where(eq(memberBalances.memberId, membershipId));
      const [absence] = await db
        .insert(absences)
        .values({
          roomId: room.id,
          memberId: membershipId,
          startDate: '2026-12-20',
          endDate: '2026-12-25',
          reason: 'HOMETOWN',
        })
        .returning();
      await http.delete(paths.member).set('Authorization', token()).expect(204);
      const [cancelled] = await db
        .select()
        .from(absences)
        .where(eq(absences.id, absence.id));
      expect(cancelled).toMatchObject({
        status: 'CANCELLED',
        resolvedAt: expect.any(Date),
      });
      await http.get(paths.room).set('Authorization', memberAuth).expect(403);
      await http
        .get(`${paths.room}/permission-logs`)
        .set('Authorization', memberAuth)
        .expect(403);
      await http
        .get(myRoomsPath)
        .set('Authorization', memberAuth)
        .expect(200)
        .expect([]);
      await http.delete(paths.member).set('Authorization', token()).expect(404);

      const [removed] = await db
        .select()
        .from(roomMembers)
        .where(eq(roomMembers.id, membershipId));
      expect(removed).toMatchObject({
        status: 'REMOVED',
        leftAt: expect.any(Date),
      });
      const [balance] = await db
        .select()
        .from(memberBalances)
        .where(eq(memberBalances.memberId, membershipId));
      expect(balance.net).toBe(0);
    });

    it('serializes concurrent ownership transfers and authorizes only the new owner', async () => {
      const room = await createRoom();
      const successor = await addMember(room.id);
      const alternate = await addMember(room.id, outsiderId);
      const paths = managePaths(room.id, room.membership.id);
      const http = request(app.getHttpServer());
      const formerOwnerAuth = token();
      const results = await Promise.all(
        [successor, alternate].map((memberId) =>
          http
            .post(paths.owner)
            .set('Authorization', formerOwnerAuth)
            .send({ memberId }),
        ),
      );
      expect(results.map(({ status }) => status).sort((a, b) => a - b)).toEqual(
        [200, 403],
      );
      const winnerIndex = results.findIndex(({ status }) => status === 200);
      const newOwner = [successor, alternate][winnerIndex];
      expect(results[winnerIndex].body).toEqual({ ownerMemberId: newOwner });
      const [updatedRoom] = await db
        .select()
        .from(rooms)
        .where(eq(rooms.id, room.id));
      expect(updatedRoom.ownerMemberId).toBe(newOwner);
      const members = await db
        .select()
        .from(roomMembers)
        .where(eq(roomMembers.roomId, room.id));
      expect(
        members
          .filter(({ role, status }) => role === 'OWNER' && status === 'ACTIVE')
          .map(({ id }) => id),
      ).toEqual([newOwner]);
      expect(members.find(({ id }) => id === room.membership.id)).toMatchObject(
        { role: 'MEMBER', permissions: ['expense.create'] },
      );
      expect(members.find(({ id }) => id === newOwner)?.permissions).toEqual(
        [...PERMISSIONS].sort(),
      );
      // Both permission changes that come with the handover are in the history.
      const logs = await db
        .select()
        .from(permissionLogs)
        .where(eq(permissionLogs.roomId, room.id));
      expect(logs.map(({ memberId }) => memberId).sort()).toEqual(
        [room.membership.id, newOwner].sort(),
      );
      const transfers = await db
        .select()
        .from(ownershipTransfers)
        .where(eq(ownershipTransfers.roomId, room.id));
      expect(transfers).toEqual([
        expect.objectContaining({
          fromMemberId: room.membership.id,
          toMemberId: newOwner,
          initiatedByMemberId: room.membership.id,
          reason: 'MANUAL',
          leaveRequestId: null,
        }),
      ]);
      await http
        .delete(managePaths(room.id, newOwner).member)
        .set('Authorization', formerOwnerAuth)
        .expect(403);
      await http
        .patch(paths.permissions)
        .set('Authorization', token([memberId, outsiderId][winnerIndex]))
        .send({ permissions: [] })
        .expect(200);
    });

    it('publishes the F4 endpoints and response codes in Swagger', async () => {
      const { body } = await request(app.getHttpServer())
        .get('/api/docs-json')
        .expect(200);
      const prefix = `${roomPath}/{roomId}`;
      const operations = [
        [
          `${prefix}/members/{memberId}/permissions`,
          'patch',
          ['200', '400', '401', '403', '404', '409'],
        ],
        [
          `${prefix}/members/{memberId}`,
          'delete',
          ['204', '401', '403', '404', '409'],
        ],
        [`${prefix}/owner`, 'post', ['200', '400', '401', '403', '404', '409']],
        [`${prefix}/permission-logs`, 'get', ['200', '400', '401', '403']],
      ] as const;
      for (const [path, method, codes] of operations) {
        const operation = body.paths[path][method];
        expect(operation.security).toContainEqual({ bearer: [] });
        expect(Object.keys(operation.responses)).toEqual(
          expect.arrayContaining([...codes]),
        );
      }
      expect(
        body.components.schemas.UpdateMemberPermissionsDto.properties
          .permissions,
      ).toMatchObject({
        type: 'array',
        items: { enum: [...PERMISSIONS] },
      });
    });
  });
});
