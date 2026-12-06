import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';

// F5 absences and the stay calendar against PostgreSQL with migrations
// applied (`npm run db:migrate`).

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

describe('Stays and absences (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  let app: INestApplication<App>;
  const roomId = randomUUID();
  const userIds: string[] = [];
  const tokens: Record<'an' | 'binh' | 'chi', string> = {
    an: '',
    binh: '',
    chi: '',
  };
  // An owns the room (moved in Oct), Bình moved in Sep, Chi on 16 Nov.
  const [an, binh, chi] = [randomUUID(), randomUUID(), randomUUID()];
  const base = `/api/v1/rooms/${roomId}`;

  const as = (who: keyof typeof tokens) => ({
    post: (path: string, body: object = {}) =>
      request(app.getHttpServer())
        .post(`${base}${path}`)
        .set('Authorization', tokens[who])
        .send(body),
    patch: (path: string, body: object = {}) =>
      request(app.getHttpServer())
        .patch(`${base}${path}`)
        .set('Authorization', tokens[who])
        .send(body),
    get: (path: string) =>
      request(app.getHttpServer())
        .get(`${base}${path}`)
        .set('Authorization', tokens[who]),
  });
  const request_ = (
    who: keyof typeof tokens,
    startDate: string,
    endDate: string,
    extra: object = {},
  ) =>
    as(who).post('/absences', {
      startDate,
      endDate,
      reason: 'HOMETOWN',
      ...extra,
    });

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      for (let i = 0; i < 3; i++) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, ['An', 'Bình', 'Chi'][i]],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng 302', 5, $2)`,
        [roomId, an],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, move_in_on)
         values ($1, $4, $5, 'OWNER', '2026-10-01'),
                ($2, $4, $6, 'MEMBER', '2026-09-01'),
                ($3, $4, $7, 'MEMBER', '2026-11-16')`,
        [an, binh, chi, roomId, ...userIds],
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
    const jwt = app.get(JwtService);
    (['an', 'binh', 'chi'] as const).forEach((who, i) => {
      tokens[who] =
        `Bearer ${jwt.sign({ sub: userIds[i], role: 'USER' as const })}`;
    });
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        await c.query('delete from absences where room_id = $1', [roomId]);
        await c.query('delete from room_members where room_id = $1', [roomId]);
        await c.query('delete from rooms where id = $1', [roomId]);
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

  let binhNov: string;

  it('lets a member request an absence that waits for the owner', async () => {
    const { body } = await request_('binh', '2026-11-11', '2026-11-20', {
      note: '  Về quê  ',
    }).expect(201);
    expect(body).toMatchObject({
      member: { id: binh, displayName: 'Bình', userId: userIds[1] },
      startDate: '2026-11-11',
      endDate: '2026-11-20',
      reason: 'HOMETOWN',
      note: 'Về quê',
      status: 'PENDING',
      reviewedByMemberId: null,
      resolvedAt: null,
    });
    binhNov = body.id;
  });

  it('approves the owner’s own absence at once', async () => {
    const { body } = await request_('an', '2026-11-25', '2026-11-26').expect(
      201,
    );
    expect(body).toMatchObject({
      status: 'APPROVED',
      reviewedByMemberId: an,
    });
    expect(body.resolvedAt).not.toBeNull();
  });

  it('rejects overlapping dates with 409', () =>
    request_('binh', '2026-11-20', '2026-11-21').expect(409));

  it('checks dates and the note', async () => {
    const reversed = await request_('binh', '2026-12-10', '2026-12-09').expect(
      422,
    );
    expect(reversed.body.details).toEqual([
      { field: 'endDate', message: 'endDate must be on or after startDate' },
    ]);

    const beforeMoveIn = await request_(
      'chi',
      '2026-11-10',
      '2026-11-18',
    ).expect(422);
    expect(beforeMoveIn.body.details).toEqual([
      {
        field: 'startDate',
        message: 'startDate must be on or after your move-in date, 2026-11-16',
      },
    ]);

    const malformed = await as('binh')
      .post('/absences', {
        startDate: '2026-02-30',
        endDate: '2026-03-01',
        reason: 'OTHER',
        note: '   ',
      })
      .expect(400);
    const fields = malformed.body.details.map(
      (d: { field: string }) => d.field,
    );
    expect(fields).toEqual(expect.arrayContaining(['startDate', 'note']));
    expect(fields).not.toContain('endDate');
  });

  it('lets only the owner review, once', async () => {
    await as('chi').post(`/absences/${binhNov}/approve`).expect(403);
    await as('an').post(`/absences/${binhNov}/reject`, {}).expect(400);

    const { body } = await as('an')
      .post(`/absences/${binhNov}/approve`)
      .expect(200);
    expect(body).toMatchObject({ status: 'APPROVED', reviewedByMemberId: an });

    await as('an')
      .post(`/absences/${binhNov}/reject`, { rejectReason: 'Trễ quá' })
      .expect(409)
      .expect(({ body: error }) =>
        expect(error.message).toBe('The absence is already approved'),
      );
    await as('an').post(`/absences/${randomUUID()}/approve`).expect(404);
    await as('an').post('/absences/not-a-uuid/approve').expect(400);
  });

  it('rejects with a reason and frees the dates again', async () => {
    const { body: pending } = await request_(
      'chi',
      '2026-11-20',
      '2026-11-22',
    ).expect(201);
    const { body } = await as('an')
      .post(`/absences/${pending.id}/reject`, {
        rejectReason: 'Tuần đó tới lượt bạn trực',
      })
      .expect(200);
    expect(body).toMatchObject({
      status: 'REJECTED',
      rejectReason: 'Tuần đó tới lượt bạn trực',
    });
    // A rejected request no longer blocks the same dates.
    await request_('chi', '2026-11-20', '2026-11-22').expect(201);
  });

  it('lets only the requester cancel a pending absence', async () => {
    const { body: pending } = await request_(
      'binh',
      '2026-12-24',
      '2026-12-26',
      { reason: 'TRAVEL' },
    ).expect(201);
    await as('chi').post(`/absences/${pending.id}/cancel`).expect(403);
    const { body } = await as('binh')
      .post(`/absences/${pending.id}/cancel`)
      .expect(200);
    expect(body.status).toBe('CANCELLED');
  });

  it('lists absences newest first, filtered and paged', async () => {
    const all = await as('binh').get('/absences?limit=100').expect(200);
    expect(all.body.nextCursor).toBeNull();
    expect(all.body.items).toHaveLength(5);

    const pending = await as('an').get('/absences?status=PENDING').expect(200);
    expect(
      pending.body.items.map((a: { member: { id: string } }) => a.member.id),
    ).toEqual([chi]);

    const first = await as('an').get('/absences?limit=2').expect(200);
    expect(first.body.items).toHaveLength(2);
    const second = await as('an')
      .get(`/absences?limit=2&cursor=${first.body.nextCursor}`)
      .expect(200);
    const third = await as('an')
      .get(`/absences?limit=2&cursor=${second.body.nextCursor}`)
      .expect(200);
    expect(third.body.nextCursor).toBeNull();
    const pagedIds = [first, second, third].flatMap((r) =>
      r.body.items.map((a: { id: string }) => a.id),
    );
    expect(pagedIds).toEqual(all.body.items.map((a: { id: string }) => a.id));

    const mine = await as('an').get(`/absences?memberId=${binh}`).expect(200);
    expect(mine.body.items).toHaveLength(2);
    await as('an').get('/absences?cursor=nope').expect(400);
  });

  it('builds the month calendar from approved absences', async () => {
    const { body } = await as('chi').get('/stays?month=2026-11').expect(200);
    expect(body).toMatchObject({
      month: '2026-11',
      from: '2026-11-01',
      to: '2026-11-30',
    });
    const byId = Object.fromEntries(
      body.members.map((m: { member: { id: string } }) => [m.member.id, m]),
    );
    // Owner first, then by join time.
    expect(body.members[0].member.id).toBe(an);
    // An: 30 days minus 2 approved. Bình: 30 minus 10 approved.
    // Chi: 16–30 Nov is 15 days; the pending 20–22 Nov does not count.
    expect(byId[an]).toMatchObject({
      stayStart: '2026-10-01',
      presentDays: 28,
    });
    expect(byId[binh]).toMatchObject({
      stayStart: '2026-09-01',
      presentDays: 20,
    });
    expect(byId[chi]).toMatchObject({
      stayStart: '2026-11-16',
      presentDays: 15,
      absences: [
        expect.objectContaining({
          startDate: '2026-11-20',
          status: 'PENDING',
        }),
      ],
    });
    // Rejected and cancelled requests are left out.
    expect(byId[binh].absences).toHaveLength(1);
  });

  it('feeds F12 splits by days of stay', async () => {
    const { body } = await as('an')
      .post('/expenses/preview-split', {
        amount: 630_000,
        splitMode: 'DAYS',
        stayFrom: '2026-11-01',
        stayTo: '2026-11-30',
        members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
      })
      .expect(200);
    expect(body.shares.map((s: { weight: number }) => s.weight)).toEqual([
      28, 20, 15,
    ]);
  });

  it('lets a member set and clear their own move-in date', async () => {
    const moveIn = (who: keyof typeof tokens, moveInOn: unknown) =>
      as(who).patch('/members/me/move-in', { moveInOn });

    // Chi's first pending or approved absence starts on 20 Nov.
    const { body } = await moveIn('chi', '2026-11-18').expect(200);
    expect(body).toEqual({
      memberId: chi,
      moveInOn: '2026-11-18',
      stayStart: '2026-11-18',
    });
    const calendar = await as('chi').get('/stays?month=2026-11').expect(200);
    const chiStay = calendar.body.members.find(
      (m: { member: { id: string } }) => m.member.id === chi,
    );
    expect(chiStay).toMatchObject({ stayStart: '2026-11-18', presentDays: 13 });

    const late = await moveIn('chi', '2026-11-21').expect(422);
    expect(late.body.details).toEqual([
      {
        field: 'moveInOn',
        message: 'moveInOn must be on or before your first absence, 2026-11-20',
      },
    ]);
    await moveIn('chi', '2099-01-01').expect(422);
    await moveIn('chi', '2026-02-30').expect(400);
    await as('chi').patch('/members/me/move-in', {}).expect(400);

    // null falls back to the join date (today), which is after An's
    // approved 25 Nov absence, so it is refused and nothing changes.
    const cleared = await moveIn('an', null).expect(422);
    expect(cleared.body.message).toBe(
      'moveInOn must be on or before your first absence, 2026-11-25',
    );
    const after = await as('an').get('/stays?month=2026-11').expect(200);
    expect(after.body.members[0]).toMatchObject({
      member: { id: an },
      stayStart: '2026-10-01',
    });

    await request(app.getHttpServer())
      .patch(`/api/v1/rooms/${randomUUID()}/members/me/move-in`)
      .set('Authorization', tokens.an)
      .send({ moveInOn: '2026-10-01' })
      .expect(403);
  });

  it('validates the month and defaults to the current one', async () => {
    await as('an').get('/stays?month=2026-13').expect(400);
    const { body } = await as('an').get('/stays').expect(200);
    expect(body.month).toMatch(/^\d{4}-\d{2}$/);
  });

  it('is only available to members of the room', () =>
    request(app.getHttpServer())
      .get(`/api/v1/rooms/${randomUUID()}/stays`)
      .set('Authorization', tokens.an)
      .expect(403));
});
