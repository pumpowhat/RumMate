import { randomUUID } from 'node:crypto';
import {
  Body,
  Controller,
  Get,
  Post,
  Query,
  type INestApplication,
} from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { ApiProperty } from '@nestjs/swagger';
import { Test, TestingModule } from '@nestjs/testing';
import { IsEmail } from 'class-validator';
import { inArray, sql } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import { ApiCursorPage } from '../src/common/decorators/api-cursor-page.decorator.js';
import {
  CurrentUser,
  Roles,
} from '../src/common/decorators/auth.decorators.js';
import {
  CurrentMember,
  RoomScoped,
} from '../src/common/decorators/room.decorators.js';
import { CursorPageQueryDto } from '../src/common/dto/cursor-page.dto.js';
import {
  Permission,
  type AccessUser,
  type RoomMembership,
  type SystemRole,
} from '../src/common/guards/access.types.js';
import type { Database } from '../src/database/database.types.js';
import { users } from '../src/database/schema/identity.js';
import { roomMembers, rooms } from '../src/database/schema/rooms.js';
import { MembersModule } from '../src/modules/members/members.module.js';

class SampleBody {
  @ApiProperty({ type: String })
  @IsEmail()
  email!: string;
}

@Controller('test-access')
class TestAccessController {
  @Post('validation')
  validateBody(@Body() body: SampleBody) {
    return body;
  }

  @Get('admin')
  @Roles('ADMIN')
  admin(@CurrentUser() user: AccessUser) {
    return user;
  }

  @Get('rooms/:roomId/membership')
  @RoomScoped()
  membership(@CurrentMember() member: RoomMembership) {
    return member;
  }

  @Get('rooms/:roomId/manage')
  @RoomScoped(Permission.RoomManage)
  manage() {
    return { status: 'ok' };
  }

  @Get('rooms/:roomId/assign-chore')
  @RoomScoped(Permission.ChoreAssign)
  assignChore() {
    return { status: 'ok' };
  }

  @Get('list')
  @ApiCursorPage(SampleBody)
  list(@Query() query: CursorPageQueryDto) {
    return { items: [], nextCursor: null, limit: query.limit };
  }

  @Get('failure')
  failure() {
    throw new Error('internal failure for the test log');
  }
}

// Needs PostgreSQL: `docker compose up -d db` locally, a service container in CI.
describe('Backend platform (e2e)', () => {
  let app: INestApplication<App>;
  let jwt: JwtService;
  let db: Database;
  const roomId = randomUUID();
  const otherRoomId = randomUUID();
  const ownerUserId = randomUUID();
  const memberUserId = randomUUID();
  const formerUserId = randomUUID();
  const otherRoomOwnerUserId = randomUUID();
  const adminUserId = randomUUID();
  const userIds = [
    ownerUserId,
    memberUserId,
    formerUserId,
    otherRoomOwnerUserId,
    adminUserId,
  ];
  const ownerMemberId = randomUUID();
  const memberId = randomUUID();
  const otherRoomOwnerMemberId = randomUUID();
  const room = `/api/v1/rooms/${roomId}`;
  const membership = `/api/v1/test-access/rooms/${roomId}/membership`;
  const manage = `/api/v1/test-access/rooms/${roomId}/manage`;
  const token = (userId = memberUserId, role: SystemRole = 'USER') =>
    `Bearer ${jwt.sign({ sub: userId, role })}`;

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'e2e-only-access-token-secret');
    const { AppModule } = await import('../src/app.module.js');
    const moduleFixture: TestingModule = await Test.createTestingModule({
      imports: [AppModule, MembersModule],
      controllers: [TestAccessController],
    }).compile();

    app = moduleFixture.createNestApplication();
    configureApp(app);
    jwt = app.get(JwtService);
    db = app.get<Database>(getDrizzleToken());
    await app.init();
    await db.transaction(async (tx) => {
      await tx.insert(users).values(
        userIds.map((id) => ({
          id,
          email: `${id}@example.com`,
          displayName: 'Test member',
          passwordHash: 'unused-in-e2e',
          systemRole:
            id === adminUserId ? ('ADMIN' as const) : ('USER' as const),
        })),
      );
      await tx.insert(rooms).values([
        { id: roomId, name: 'Test room', maxMembers: 4, ownerMemberId },
        {
          id: otherRoomId,
          name: 'Other room',
          maxMembers: 4,
          ownerMemberId: otherRoomOwnerMemberId,
        },
      ]);
      await tx.insert(roomMembers).values([
        { id: ownerMemberId, roomId, userId: ownerUserId, role: 'OWNER' },
        {
          id: otherRoomOwnerMemberId,
          roomId: otherRoomId,
          userId: otherRoomOwnerUserId,
          role: 'OWNER',
        },
        { roomId, userId: formerUserId, status: 'LEFT', leftAt: sql`now()` },
        { roomId, userId: memberUserId, status: 'LEFT', leftAt: sql`now()` },
        {
          id: memberId,
          roomId,
          userId: memberUserId,
          permissions: [Permission.ChoreAssign],
        },
      ]);
    });
  });

  afterAll(async () => {
    try {
      await db?.transaction(async (tx) => {
        const roomIds = [roomId, otherRoomId];
        await tx
          .delete(roomMembers)
          .where(inArray(roomMembers.roomId, roomIds));
        await tx.delete(rooms).where(inArray(rooms.id, roomIds));
        await tx.delete(users).where(inArray(users.id, userIds));
      });
    } finally {
      try {
        await app?.close();
      } finally {
        vi.unstubAllEnvs();
      }
    }
  });

  it('GET /health reports the database as up', () => {
    return request(app.getHttpServer())
      .get('/health')
      .expect(200)
      .expect({ status: 'ok', database: 'up' });
  });

  it('rejects an unauthenticated room request with the standard 401', () =>
    request(app.getHttpServer()).get(room).expect(401).expect({
      statusCode: 401,
      error: 'Unauthorized',
      message: 'Unauthorized',
    }));

  it('rejects a member of a different room', () =>
    request(app.getHttpServer())
      .get(room)
      .set('Authorization', token(otherRoomOwnerUserId))
      .expect(403));

  it('rejects a former member whose membership is LEFT', () =>
    request(app.getHttpServer())
      .get(room)
      .set('Authorization', token(formerUserId))
      .expect(403));

  it('passes the active membership when an earlier membership is LEFT', () =>
    request(app.getHttpServer())
      .get(membership)
      .set('Authorization', token())
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          id: memberId,
          roomId,
          role: 'MEMBER',
          status: 'ACTIVE',
        }),
      ));

  it('uses the stored room role for owner-only actions', async () => {
    await request(app.getHttpServer())
      .get(manage)
      .set('Authorization', token())
      .expect(403);
    await request(app.getHttpServer())
      .get(manage)
      .set('Authorization', token(ownerUserId))
      .expect(200);
  });

  it('uses the stored permission grants for a member', () =>
    request(app.getHttpServer())
      .get(`/api/v1/test-access/rooms/${roomId}/assign-chore`)
      .set('Authorization', token())
      .expect(200));

  it('checks the system role on an admin route', async () => {
    const path = '/api/v1/test-access/admin';
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token())
      .expect(403);
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token(adminUserId, 'ADMIN'))
      .expect(200)
      .expect({ sub: adminUserId, role: 'ADMIN' });
  });

  it('rejects invalid body fields with a string message and field details', () =>
    request(app.getHttpServer())
      .post('/api/v1/test-access/validation')
      .set('Authorization', token())
      .send({ email: 'invalid' })
      .expect(400)
      .expect({
        statusCode: 400,
        error: 'Bad Request',
        message: 'Validation failed',
        details: [{ field: 'email', message: 'email must be an email' }],
      }));

  it('uses the default page size and rejects values outside the page limit', async () => {
    const path = '/api/v1/test-access/list';
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token())
      .expect(200)
      .expect({ items: [], nextCursor: null, limit: 20 });
    await request(app.getHttpServer())
      .get(`${path}?limit=100`)
      .set('Authorization', token())
      .expect(200)
      .expect({ items: [], nextCursor: null, limit: 100 });
    await request(app.getHttpServer())
      .get(`${path}?limit=101`)
      .set('Authorization', token())
      .expect(400);
  });

  it('hides the internal error and stack from a 500 response', () =>
    request(app.getHttpServer())
      .get('/api/v1/test-access/failure')
      .set('Authorization', token())
      .expect(500)
      .expect({
        statusCode: 500,
        error: 'Internal Server Error',
        message: 'Internal Server Error',
      }));

  it('serves Swagger UI and documents Bearer auth and cursor pages', async () => {
    await request(app.getHttpServer())
      .get('/api/docs')
      .expect(200)
      .expect(/Swagger UI/);
    const { body } = await request(app.getHttpServer())
      .get('/api/docs-json')
      .expect(200);
    expect(body.components.securitySchemes.bearer).toMatchObject({
      type: 'http',
      scheme: 'bearer',
    });
    expect(body.paths['/api/v1/rooms/{roomId}'].get.security).toEqual([
      { bearer: [] },
    ]);
    expect(
      body.paths['/api/v1/test-access/list'].get.responses['200'].content[
        'application/json'
      ].schema,
    ).toMatchObject({
      properties: {
        items: { items: { $ref: '#/components/schemas/SampleBody' } },
        nextCursor: { nullable: true },
      },
    });
  });

  it('documents the room and member API and removes the temporary ping route', async () => {
    const http = request(app.getHttpServer());
    const { body } = await http.get('/api/docs-json').expect(200);
    const roomOperations = body.paths['/api/v1/rooms/{roomId}'];
    expect(
      body.paths['/api/v1/rooms'].post.responses['201'].content[
        'application/json'
      ].schema,
    ).toEqual({
      $ref: '#/components/schemas/CreatedRoomResponseDto',
    });
    expect(
      roomOperations.get.responses['200'].content['application/json'].schema,
    ).toEqual({
      $ref: '#/components/schemas/RoomDetailResponseDto',
    });
    expect(roomOperations.patch.responses).toHaveProperty('422');
    expect(roomOperations.delete.responses).toHaveProperty('204');
    expect(roomOperations.delete.responses).toHaveProperty('409');
    expect(
      body.paths['/api/v1/me/rooms'].get.responses['200'].content[
        'application/json'
      ].schema,
    ).toEqual({
      type: 'array',
      items: { $ref: '#/components/schemas/MyRoomResponseDto' },
    });
    const members = body.paths['/api/v1/rooms/{roomId}/members'].get;
    expect(members.tags).toEqual(['Members']);
    expect(members.responses['200'].content['application/json'].schema).toEqual(
      {
        type: 'array',
        items: { $ref: '#/components/schemas/RoomMemberResponseDto' },
      },
    );
    expect(body.paths).not.toHaveProperty('/api/v1/rooms/{roomId}/ping');
    await http.get(`${room}/ping`).set('Authorization', token()).expect(404);
  });
});
