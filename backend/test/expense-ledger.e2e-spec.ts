import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';

// F12 expense create, list, get, edit and delete against PostgreSQL with
// migrations applied (`npm run db:migrate`).

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

describe('Expenses ledger (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  let app: INestApplication<App>;
  const room = { id: randomUUID() };
  const userIds: string[] = [];
  // An (owner), Bình (member, away 10 days in Nov), Chi (member without
  // expense.create, moved in 16 Nov), Dũng (left the room).
  const [an, binh, chi, dung] = [
    randomUUID(),
    randomUUID(),
    randomUUID(),
    randomUUID(),
  ];
  const tokens: Record<string, string> = {};
  const roomFile = randomUUID();
  const personalFile = randomUUID();

  const base = () => `/api/v1/rooms/${room.id}/expenses`;
  const as = (memberId: string) => ({
    post: (body: object, path = '') =>
      request(app.getHttpServer())
        .post(base() + path)
        .set('Authorization', tokens[memberId])
        .send(body),
    get: (path = '') =>
      request(app.getHttpServer())
        .get(base() + path)
        .set('Authorization', tokens[memberId]),
    patch: (id: string, body: object) =>
      request(app.getHttpServer())
        .patch(`${base()}/${id}`)
        .set('Authorization', tokens[memberId])
        .send(body),
    delete: (id: string) =>
      request(app.getHttpServer())
        .delete(`${base()}/${id}`)
        .set('Authorization', tokens[memberId]),
  });

  const balances = async (): Promise<Record<string, number>> => {
    const { rows } = await pool.query<{ member_id: string; net: string }>(
      'select member_id, net from member_balances where room_id = $1',
      [room.id],
    );
    return Object.fromEntries(rows.map((r) => [r.member_id, Number(r.net)]));
  };

  /** Balances recomputed from live expenses (README §7.4, no payments yet). */
  const ledgerBalances = async (): Promise<Record<string, number>> => {
    const { rows } = await pool.query<{ member_id: string; net: string }>(
      `select m.id as member_id,
              coalesce((select sum(e.amount) from expenses e
                         where e.payer_member_id = m.id and e.deleted_at is null), 0)
            - coalesce((select sum(s.share) from expense_splits s
                         join expenses e on e.id = s.expense_id
                         where s.member_id = m.id and e.deleted_at is null), 0) as net
         from room_members m where m.room_id = $1`,
      [room.id],
    );
    return Object.fromEntries(rows.map((r) => [r.member_id, Number(r.net)]));
  };

  const equalLunch = {
    title: 'Ăn trưa',
    amount: 300_000,
    category: 'FOOD',
    spentOn: '2026-11-28',
    splitMode: 'EQUAL',
    members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
  };

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      for (let i = 0; i < 4; i++) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, ['An', 'Bình', 'Chi', 'Dũng'][i]],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng sổ chi', 6, $2)`,
        [room.id, an],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, move_in_on)
         values ($1, $2, $3, 'OWNER', '2026-10-01')`,
        [an, room.id, userIds[0]],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, move_in_on, permissions)
         values ($1, $2, $3, '2026-09-01', ARRAY['expense.create']),
                ($4, $2, $5, '2026-11-16', '{}'::text[])`,
        [binh, room.id, userIds[1], chi, userIds[2]],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, status, joined_at, left_at)
         values ($1, $2, $3, 'LEFT', '2026-01-01', '2026-06-01')`,
        [dung, room.id, userIds[3]],
      );
      await c.query(
        `insert into member_balances (member_id, room_id)
         values ($1, $5), ($2, $5), ($3, $5), ($4, $5)`,
        [an, binh, chi, dung, room.id],
      );
      await c.query(
        `insert into absences (room_id, member_id, start_date, end_date, reason, status, reviewed_by_member_id, resolved_at)
         values ($1, $2, '2026-11-11', '2026-11-20', 'HOMETOWN', 'APPROVED', $3, now())`,
        [room.id, binh, an],
      );
      await c.query(
        `insert into files (id, room_id, uploader_user_id, storage_key, mime_type, size_bytes, sha256)
         values ($1, $2, $3, $4, 'image/jpeg', 100, $5),
                ($6, null, $3, $7, 'image/jpeg', 100, $5)`,
        [
          roomFile,
          room.id,
          userIds[0],
          `e2e/${roomFile}`,
          'a'.repeat(64),
          personalFile,
          `e2e/${personalFile}`,
        ],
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
    [an, binh, chi, dung].forEach((member, i) => {
      tokens[member] = `Bearer ${jwt.sign({ sub: userIds[i], role: 'USER' })}`;
    });
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        await c.query('delete from expenses where room_id = $1', [room.id]);
        await c.query('delete from files where id = any($1)', [
          [roomFile, personalFile],
        ]);
        await c.query('delete from member_balances where room_id = $1', [
          room.id,
        ]);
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

  afterEach(async () => {
    // Every write keeps the balances equal to the ledger and adding up to 0.
    const stored = await balances();
    expect(stored).toEqual(await ledgerBalances());
    expect(Object.values(stored).reduce((a, b) => a + b, 0)).toBe(0);
  });

  it('records an expense, defaults the payer to the caller and moves balances', async () => {
    const before = await balances();
    const { body } = await as(binh)
      .post({ ...equalLunch, receiptFileId: roomFile, note: '  quán cơm  ' })
      .expect(201);

    expect(body).toMatchObject({
      roomId: room.id,
      title: 'Ăn trưa',
      amount: 300_000,
      category: 'FOOD',
      spentOn: '2026-11-28',
      splitMode: 'EQUAL',
      source: 'MANUAL',
      payer: { memberId: binh, displayName: 'Bình' },
      createdByMemberId: binh,
      myShare: 100_000,
      receiptFileId: roomFile,
      note: 'quán cơm',
      stayFrom: null,
      stayTo: null,
    });
    expect(body.splits).toHaveLength(3);
    expect(body.splits.map((s: { share: number }) => s.share).sort()).toEqual([
      100_000, 100_000, 100_000,
    ]);

    const after = await balances();
    expect(after[binh] - before[binh]).toBe(200_000);
    expect(after[an] - before[an]).toBe(-100_000);
    expect(after[chi] - before[chi]).toBe(-100_000);
  });

  it('records a DAYS split with the day counts as weights', async () => {
    const { body } = await as(an)
      .post({
        title: 'Tiền điện tháng 11',
        amount: 900_000,
        category: 'UTILITIES',
        spentOn: '2026-12-01',
        splitMode: 'DAYS',
        stayFrom: '2026-11-01',
        stayTo: '2026-11-30',
        members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
      })
      .expect(201);
    expect(body).toMatchObject({
      stayFrom: '2026-11-01',
      stayTo: '2026-11-30',
      myShare: 415_385,
    });
    // An 30 days, Bình 20 (10 approved away), Chi 15 (from 16 Nov).
    const byMember = Object.fromEntries(
      body.splits.map(
        (s: { memberId: string; share: number; weight: number }) => [
          s.memberId,
          [s.share, s.weight],
        ],
      ),
    );
    expect(byMember).toEqual({
      [an]: [415_385, 30],
      [binh]: [276_923, 20],
      [chi]: [207_692, 15],
    });
  });

  it('lists live expenses by purchase date with the caller’s share and pages', async () => {
    const first = await as(chi).get('?limit=1').expect(200);
    expect(first.body.items).toHaveLength(1);
    expect(first.body.items[0]).toMatchObject({
      title: 'Tiền điện tháng 11',
      spentOn: '2026-12-01',
      myShare: 207_692,
      payer: { memberId: an, displayName: 'An' },
    });
    expect(first.body.nextCursor).toEqual(expect.any(String));

    const second = await as(chi)
      .get(`?limit=1&cursor=${first.body.nextCursor}`)
      .expect(200);
    expect(second.body.items[0]).toMatchObject({
      title: 'Ăn trưa',
      myShare: 100_000,
    });

    const food = await as(chi).get('?category=FOOD').expect(200);
    expect(food.body.items.map((e: { title: string }) => e.title)).toEqual([
      'Ăn trưa',
    ]);
    expect(food.body.nextCursor).toBeNull();

    await as(chi).get('?cursor=bogus').expect(400);
    await as(chi).get('?category=PETS').expect(400);
  });

  it('answers 404 for an unknown expense and 400 for a malformed ID', async () => {
    await as(an).get(`/${randomUUID()}`).expect(404);
    await as(an).get('/not-a-uuid').expect(400);
  });

  it('edits fields without touching balances, and replaces the split', async () => {
    const { body: created } = await as(binh).post(equalLunch).expect(201);
    const before = await balances();

    const renamed = await as(binh)
      .patch(created.id, { title: 'Ăn tối', note: '', category: 'OTHER' })
      .expect(200);
    expect(renamed.body).toMatchObject({
      title: 'Ăn tối',
      note: null,
      category: 'OTHER',
      amount: 300_000,
    });
    expect(await balances()).toEqual(before);

    const resplit = await as(binh)
      .patch(created.id, {
        amount: 400_000,
        payerMemberId: an,
        splitMode: 'FIXED',
        members: [
          { memberId: binh, weight: 250_000 },
          { memberId: chi, weight: 150_000 },
        ],
      })
      .expect(200);
    expect(resplit.body).toMatchObject({
      amount: 400_000,
      splitMode: 'FIXED',
      payer: { memberId: an },
      myShare: 250_000,
    });
    const after = await balances();
    // Old: Bình +200k, An −100k, Chi −100k. New: An +400k, Bình −250k, Chi −150k.
    expect(after[an] - before[an]).toBe(100_000 + 400_000);
    expect(after[binh] - before[binh]).toBe(-200_000 - 250_000);
    expect(after[chi] - before[chi]).toBe(100_000 - 150_000);
  });

  it('requires amount, splitMode and members together when changing the split', async () => {
    const { body: created } = await as(binh).post(equalLunch).expect(201);
    const { body } = await as(binh)
      .patch(created.id, { amount: 500_000 })
      .expect(400);
    expect(body.details.map((d: { field: string }) => d.field)).toEqual([
      'splitMode',
      'members',
    ]);
    await as(binh).patch(created.id, { title: null }).expect(400);
  });

  it('lets only the recorder or the owner change an expense', async () => {
    const { body: byAn } = await as(an).post(equalLunch).expect(201);
    await as(binh)
      .patch(byAn.id, { title: 'Của tôi' })
      .expect(403)
      .expect(({ body }) =>
        expect(body.message).toBe(
          'Only the member who recorded this expense or the room owner can change it',
        ),
      );
    await as(binh).delete(byAn.id).expect(403);

    const { body: byBinh } = await as(binh).post(equalLunch).expect(201);
    await as(an).patch(byBinh.id, { title: 'Chủ phòng sửa' }).expect(200);

    // Chi has no expense.create permission at all.
    await as(chi).post(equalLunch).expect(403);
    await as(chi).patch(byBinh.id, { title: 'x' }).expect(403);
  });

  it('deletes an expense, reverses its balances and hides it', async () => {
    const before = await balances();
    const { body: created } = await as(binh).post(equalLunch).expect(201);
    await as(binh).delete(created.id).expect(204);

    expect(await balances()).toEqual(before);
    await as(binh).get(`/${created.id}`).expect(404);
    await as(binh).delete(created.id).expect(404);
    const { body: list } = await as(binh).get('?limit=100').expect(200);
    expect(list.items.map((e: { id: string }) => e.id)).not.toContain(
      created.id,
    );
    // The splits stay for history.
    const { rowCount } = await pool.query(
      'select 1 from expense_splits where expense_id = $1',
      [created.id],
    );
    expect(rowCount).toBe(3);
  });

  it('rejects inactive members, future dates and foreign files with 422', async () => {
    await as(an)
      .post({ ...equalLunch, payerMemberId: dung })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          expect.objectContaining({ field: 'payerMemberId' }),
        ]),
      );
    await as(an)
      .post({ ...equalLunch, members: [{ memberId: an }, { memberId: dung }] })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          expect.objectContaining({ field: 'members.1.memberId' }),
        ]),
      );
    await as(an)
      .post({ ...equalLunch, spentOn: '2999-01-01' })
      .expect(422)
      .expect(({ body }) =>
        expect(body.details).toEqual([
          expect.objectContaining({ field: 'spentOn' }),
        ]),
      );
    await as(an)
      .post({ ...equalLunch, receiptFileId: personalFile })
      .expect(422);
    await as(an)
      .post({
        ...equalLunch,
        splitMode: 'PERCENT',
        members: [
          { memberId: an, weight: 60 },
          { memberId: binh, weight: 30 },
        ],
      })
      .expect(422);
    await as(an)
      .post({ ...equalLunch, title: '   ' })
      .expect(400);
  });

  it('refuses to change an expense of a member who left with 409', async () => {
    // Recorded while Dũng still lived there, settled when he left.
    const id = randomUUID();
    const c = await pool.connect();
    try {
      await c.query('begin');
      await c.query(
        `insert into expenses (id, room_id, payer_member_id, created_by_member_id, title, amount, spent_on, split_mode)
         values ($1, $2, $3, $3, 'Nước uống', 100000, '2026-05-01', 'EQUAL')`,
        [id, room.id, an],
      );
      await c.query(
        `insert into expense_splits (expense_id, room_id, member_id, share)
         values ($1, $2, $3, 50000), ($1, $2, $4, 50000)`,
        [id, room.id, an, dung],
      );
      // Keep balances equal to the ledger: An was paid back by Dũng's leave.
      await c.query(
        `update member_balances set net = net + 50000 where member_id = $1`,
        [an],
      );
      await c.query(
        `update member_balances set net = net - 50000 where member_id = $1`,
        [dung],
      );
      await c.query('commit');
    } catch (error) {
      await c.query('rollback');
      throw error;
    } finally {
      c.release();
    }

    await as(an).delete(id).expect(409);
    await as(an)
      .patch(id, {
        amount: 100_000,
        splitMode: 'EQUAL',
        members: [{ memberId: an }],
      })
      .expect(409);
    // A text-only edit does not touch balances, so it is still allowed.
    await as(an).patch(id, { title: 'Nước uống tháng 5' }).expect(200);
  });

  it('keeps balances consistent when expenses are recorded at the same time', async () => {
    const results = await Promise.all(
      Array.from({ length: 8 }, (_, i) =>
        as(i % 2 ? an : binh).post({
          ...equalLunch,
          amount: 30_000 + i,
          members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
        }),
      ),
    );
    expect(results.map((r) => r.status)).toEqual(Array(8).fill(201));
  });
});
