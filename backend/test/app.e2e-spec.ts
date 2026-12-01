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
import { inArray } from 'drizzle-orm';
import { randomUUID } from 'node:crypto';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import { ApiCursorPage } from '../src/common/decorators/api-cursor-page.decorator.js';
import {
  CurrentUser,
  Roles,
} from '../src/common/decorators/auth.decorators.js';
import { RoomScoped } from '../src/common/decorators/room.decorators.js';
import { CursorPageQueryDto } from '../src/common/dto/cursor-page.dto.js';
import {
  Permission,
  type AccessUser,
  type RoomMembership,
  type SystemRole,
} from '../src/common/guards/access.types.js';
import { ROOM_MEMBERSHIP_READER } from '../src/common/guards/room-membership-reader.js';
import type { Database } from '../src/database/database.types.js';
import { users } from '../src/database/schema/identity.js';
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

  @Get('rooms/:roomId/manage')
  @RoomScoped(Permission.RoomManage)
  manage() {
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
  let db: Database;
  let jwt: JwtService;
  const findActiveMember = vi.fn();
  const adminId = randomUUID();
  const member: RoomMembership = {
    id: '33333333-3333-4333-8333-333333333333',
    userId: randomUUID(),
    roomId: '22222222-2222-4222-8222-222222222222',
    role: 'MEMBER',
    status: 'ACTIVE',
    permissions: [],
  };
  const ping = `/api/v1/rooms/${member.roomId}/ping`;
  const manage = `/api/v1/test-access/rooms/${member.roomId}/manage`;
  const token = (role: SystemRole = 'USER') =>
    `Bearer ${jwt.sign({ sub: role === 'ADMIN' ? adminId : member.userId, role })}`;

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'e2e-only-access-token-secret');
    const { AppModule } = await import('../src/app.module.js');
    const moduleFixture: TestingModule = await Test.createTestingModule({
      imports: [AppModule, MembersModule],
      controllers: [TestAccessController],
    })
      .overrideProvider(ROOM_MEMBERSHIP_READER)
      .useValue({ findActiveMember })
      .compile();

    app = moduleFixture.createNestApplication();
    configureApp(app);
    jwt = app.get(JwtService);
    db = app.get<Database>(getDrizzleToken());
    await app.init();
    await db.insert(users).values(
      (
        [
          { id: member.userId, systemRole: 'USER' },
          { id: adminId, systemRole: 'ADMIN' },
        ] as const
      ).map((user) => ({
        ...user,
        displayName: 'Guard test',
        email: `${user.id}@example.com`,
        passwordHash: 'guard-test',
      })),
    );
  });

  afterAll(async () => {
    try {
      await db
        ?.delete(users)
        .where(inArray(users.id, [member.userId, adminId]));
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
    request(app.getHttpServer()).get(ping).expect(401).expect({
      statusCode: 401,
      error: 'Unauthorized',
      message: 'Unauthorized',
    }));

  it('rejects a room request from an authenticated nonmember', () => {
    findActiveMember.mockResolvedValueOnce(null);
    return request(app.getHttpServer())
      .get(ping)
      .set('Authorization', token())
      .expect(403);
  });

  it('passes the active membership to the sample room controller', () => {
    findActiveMember.mockResolvedValueOnce(member);
    return request(app.getHttpServer())
      .get(ping)
      .set('Authorization', token())
      .expect(200)
      .expect({
        roomId: member.roomId,
        memberId: member.id,
        role: member.role,
      });
  });

  it('applies room permissions after the membership check', async () => {
    findActiveMember.mockResolvedValueOnce(member);
    await request(app.getHttpServer())
      .get(manage)
      .set('Authorization', token())
      .expect(403);
    findActiveMember.mockResolvedValueOnce({ ...member, role: 'OWNER' });
    await request(app.getHttpServer())
      .get(manage)
      .set('Authorization', token())
      .expect(200);
  });

  it('checks the system role on an admin route', async () => {
    const path = '/api/v1/test-access/admin';
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token())
      .expect(403);
    await request(app.getHttpServer())
      .get(path)
      .set('Authorization', token('ADMIN'))
      .expect(200)
      .expect({ sub: adminId, role: 'ADMIN' });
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
    expect(body.paths['/api/v1/rooms/{roomId}/ping'].get.security).toEqual([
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
});
