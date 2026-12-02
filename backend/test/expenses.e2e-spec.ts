import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';

// F12 split preview against PostgreSQL with migrations applied
// (`npm run db:migrate`), signed in as the seeded owner.

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

describe('POST /rooms/:roomId/expenses/preview-split (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  let app: INestApplication<App>;
  let auth: string;
  const room = { id: randomUUID(), ownerId: randomUUID() };
  const userIds: string[] = [];
  // An (owner, moved in Oct), Bình (away 10 days), Chi (moved in 16 Nov).
  const [an, binh, chi, outsider] = [
    room.ownerId,
    randomUUID(),
    randomUUID(),
    randomUUID(),
  ];

  const path = () => `/api/v1/rooms/${room.id}/expenses/preview-split`;
  const post = (body: object) =>
    request(app.getHttpServer())
      .post(path())
      .set('Authorization', auth)
      .send(body);

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      for (let i = 0; i < 4; i++) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, `Split ${i}`],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng chia tiền', 6, $2)`,
        [room.id, an],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, move_in_on, permissions)
         values ($1, $2, $3, 'OWNER', '2026-10-01', ARRAY['expense.create'])`,
        [an, room.id, userIds[0]],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, move_in_on)
         values ($1, $2, $3, '2026-09-01'), ($4, $2, $5, '2026-11-16')`,
        [binh, room.id, userIds[1], chi, userIds[2]],
      );
      // A member who already left the room.
      await c.query(
        `insert into room_members (id, room_id, user_id, status, joined_at, left_at)
         values ($1, $2, $3, 'LEFT', '2026-01-01', '2026-06-01')`,
        [outsider, room.id, userIds[3]],
      );
      // Bình: 10 approved days in November, plus pending and rejected
      // requests that must not count.
      await c.query(
        `insert into absences (room_id, member_id, start_date, end_date, reason, status, reviewed_by_member_id, resolved_at, reject_reason)
         values ($1, $2, '2026-11-11', '2026-11-20', 'HOMETOWN', 'APPROVED', $3, now(), null),
                ($1, $2, '2026-11-25', '2026-11-26', 'HOMETOWN', 'PENDING', null, null, null),
                ($1, $4, '2026-11-20', '2026-11-22', 'HOMETOWN', 'REJECTED', $3, now(), 'Cần ở nhà')`,
        [room.id, binh, an, chi],
      );
      await c.query('commit');
    } catch (error) {
      await c.query('rollback');
      throw error;
    } finally {
      c.release();
    }

    vi.stubEnv('JWT_ACCESS_SECRET', 'e2e-only-access-token-secret');
    const { AppModule } = await import('../src/app.module.js');
    const moduleRef = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = moduleRef.createNestApplication();
    configureApp(app);
    await app.init();
    auth = `Bearer ${app.get(JwtService).sign({ sub: userIds[0], role: 'USER' })}`;
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        await c.query('delete from absences where room_id = $1', [room.id]);
        await c.query('delete from room_members where room_id = $1', [room.id]);
        await c.query('delete from rooms where id = $1', [room.id]);
        await c.query('delete from users where id = any($1)', [userIds]);
        await c.query('commit');
      } finally {
        c.release();
      }
    } finally {
      await pool.end();
      vi.unstubAllEnvs();
    }
  });

  it('splits by days present, counting only approved absences', async () => {
    const { body } = await post({
      amount: 900_000,
      splitMode: 'DAYS',
      stayFrom: '2026-11-01',
      stayTo: '2026-11-30',
      members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
    }).expect(200);

    // An 30 days, Bình 30 − 10 approved = 20, Chi from 16 Nov = 15;
    // pending and rejected absences are ignored. 900,000 × d / 65.
    expect(body).toEqual({
      amount: 900_000,
      splitMode: 'DAYS',
      shares: [
        { memberId: an, share: 415_385, weight: 30 },
        { memberId: binh, share: 276_923, weight: 20 },
        { memberId: chi, share: 207_692, weight: 15 },
      ],
    });
  });

  it('splits by percentages and returns them as weights', async () => {
    const { body } = await post({
      amount: 250_000,
      splitMode: 'PERCENT',
      members: [
        { memberId: an, weight: 50 },
        { memberId: binh, weight: 30 },
        { memberId: chi, weight: 20 },
      ],
    }).expect(200);
    expect(body.shares.map((s: { share: number }) => s.share)).toEqual([
      125_000, 75_000, 50_000,
    ]);
  });

  it('rejects a member who is not active in the room with 422', async () => {
    const { body } = await post({
      amount: 100_000,
      splitMode: 'EQUAL',
      members: [
        { memberId: an },
        { memberId: outsider },
        { memberId: randomUUID() },
      ],
    }).expect(422);
    expect(body).toMatchObject({
      statusCode: 422,
      details: [
        { field: 'members.1.memberId' },
        { field: 'members.2.memberId' },
      ],
    });
  });

  it('rejects percentages that do not add up to 100 with 422', () =>
    post({
      amount: 100_000,
      splitMode: 'PERCENT',
      members: [
        { memberId: an, weight: 60 },
        { memberId: binh, weight: 30 },
      ],
    })
      .expect(422)
      .expect({
        statusCode: 422,
        error: 'Unprocessable Entity',
        message: 'percentages must add up to 100, not 90',
        details: [
          {
            field: 'members',
            message: 'percentages must add up to 100, not 90',
          },
        ],
      }));

  it('requires the stay period for DAYS and rejects it for other modes', async () => {
    await post({
      amount: 100_000,
      splitMode: 'DAYS',
      members: [{ memberId: an }],
    })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          {
            field: 'stayFrom',
            message:
              'stayFrom and stayTo are required to split by days of stay',
          },
        ]),
      );
    await post({
      amount: 100_000,
      splitMode: 'EQUAL',
      stayFrom: '2026-11-01',
      members: [{ memberId: an }],
    }).expect(422);
  });

  it('rejects a malformed body with 400 and field details', async () => {
    const { body } = await post({
      amount: 10.5,
      splitMode: 'HALF',
      stayFrom: '2026-02-30',
      members: [{ memberId: 'not-a-uuid' }],
    }).expect(400);
    const fields = body.details.map((d: { field: string }) => d.field);
    expect(fields).toEqual(
      expect.arrayContaining([
        'amount',
        'splitMode',
        'stayFrom',
        'members.0.memberId',
      ]),
    );
  });

  it('answers 400, not 500, for a null stay date or a nested array', async () => {
    const nullDate = await post({
      amount: 100_000,
      splitMode: 'DAYS',
      stayFrom: null,
      stayTo: '2026-11-30',
      members: [{ memberId: an }],
    }).expect(400);
    expect(
      new Set(nullDate.body.details.map((d: { field: string }) => d.field)),
    ).toEqual(new Set(['stayFrom']));

    const nested = await post({
      amount: 100_000,
      splitMode: 'EQUAL',
      members: [[{ memberId: an }]],
    }).expect(400);
    expect(nested.body.details).toEqual(
      expect.arrayContaining([expect.objectContaining({ field: 'members' })]),
    );
  });

  it('checks weights by split mode', async () => {
    // Too many decimals for a percentage, even in exponent form.
    await post({
      amount: 100_000,
      splitMode: 'PERCENT',
      members: [
        { memberId: an, weight: 1e-7 },
        { memberId: binh, weight: 100 },
      ],
    })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          expect.objectContaining({ field: 'members.0.weight' }),
        ]),
      );
    // EQUAL ignores weights.
    await post({
      amount: 100_000,
      splitMode: 'EQUAL',
      members: [
        { memberId: an, weight: -1 },
        { memberId: binh, weight: 0.001 },
      ],
    })
      .expect(200)
      .expect(({ body }) =>
        expect(body.shares.map((s: { share: number }) => s.share)).toEqual([
          50_000, 50_000,
        ]),
      );
    // No members breaks a split rule rather than the body shape.
    await post({ amount: 100_000, splitMode: 'EQUAL', members: [] })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          expect.objectContaining({ field: 'members' }),
        ]),
      );
  });

  it('is only available to members of the room', () =>
    request(app.getHttpServer())
      .post(`/api/v1/rooms/${randomUUID()}/expenses/preview-split`)
      .set('Authorization', auth)
      .send({ amount: 1, splitMode: 'EQUAL', members: [{ memberId: an }] })
      .expect(403));
});
