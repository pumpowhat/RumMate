import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import { BalancesService } from '../src/modules/balances/balances.service.js';

// F16 balances, settle-up suggestion, drill-down and monthly snapshot against
// PostgreSQL with migrations applied (`npm run db:migrate`).

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

/** A month no real room has a snapshot for, so the test can clean it up. */
const TEST_MONTH = '1999-01';

describe('F16 balances (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  let app: INestApplication<App>;
  let jwt: JwtService;
  const room = { id: randomUUID() };
  const otherRoom = { id: randomUUID() };
  const userIds: string[] = [];
  const [an, binh, chi, stranger] = [
    randomUUID(),
    randomUUID(),
    randomUUID(),
    randomUUID(),
  ];
  const proofFile = randomUUID();
  let lunchId = '';
  let paymentId = '';

  const token = (userIndex: number) =>
    `Bearer ${jwt.sign({ sub: userIds[userIndex], role: 'USER' })}`;
  const base = (roomId = room.id) => `/api/v1/rooms/${roomId}`;
  const get = (path: string, userIndex = 0, roomId = room.id) =>
    request(app.getHttpServer())
      .get(base(roomId) + path)
      .set('Authorization', token(userIndex));
  const nets = async () => {
    const { rows } = await pool.query<{ member_id: string; net: string }>(
      'select member_id, net from member_balances where room_id = $1',
      [room.id],
    );
    return Object.fromEntries(rows.map((r) => [r.member_id, Number(r.net)]));
  };

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      // An, Bình, Chi in the room; the fourth user owns another room.
      for (const name of ['An', 'Bình', 'Chi', 'Khách']) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, name],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng đối soát', 6, $2), ($3, 'Phòng khác', 6, $4)`,
        [room.id, an, otherRoom.id, stranger],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, joined_at)
         values ($1, $2, $3, 'OWNER', '2026-10-01'),
                ($4, $2, $5, 'MEMBER', '2026-10-02'),
                ($6, $2, $7, 'MEMBER', '2026-10-03'),
                ($8, $9, $10, 'OWNER', '2026-10-01')`,
        [
          an,
          room.id,
          userIds[0],
          binh,
          userIds[1],
          chi,
          userIds[2],
          stranger,
          otherRoom.id,
          userIds[3],
        ],
      );
      await c.query(
        `insert into member_balances (member_id, room_id)
         values ($1, $4), ($2, $4), ($3, $4), ($5, $6)`,
        [an, binh, chi, room.id, stranger, otherRoom.id],
      );
      await c.query(
        `insert into files (id, room_id, uploader_user_id, storage_key, mime_type, size_bytes, sha256)
         values ($1, $2, $3, $4, 'image/jpeg', 10, repeat('0', 64))`,
        [proofFile, room.id, userIds[2], `e2e/${proofFile}`],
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
    jwt = app.get(JwtService);

    // An pays 300k for all three; Bình pays 120k for Bình and Chi.
    const post = (body: object, userIndex: number) =>
      request(app.getHttpServer())
        .post(base() + '/expenses')
        .set('Authorization', token(userIndex))
        .send({ splitMode: 'EQUAL', ...body })
        .expect(201);
    ({
      body: { id: lunchId },
    } = await post(
      {
        title: 'Đi chợ',
        amount: 300_000,
        spentOn: '2026-11-05',
        members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
      },
      0,
    ));
    await post(
      {
        title: 'Ăn trưa',
        amount: 120_000,
        spentOn: '2026-11-20',
        payerMemberId: binh,
        members: [{ memberId: binh }, { memberId: chi }],
      },
      1,
    );
    // Chi pays An back 60k; F17 is not built yet, so confirm it directly.
    const { rows } = await pool.query<{ id: string }>(
      `insert into payments (room_id, from_member_id, to_member_id, amount, proof_file_id, status, resolved_at)
       values ($1, $2, $3, 60000, $4, 'CONFIRMED', now()) returning id`,
      [room.id, chi, an, proofFile],
    );
    paymentId = rows[0].id;
    await pool.query(
      `update member_balances set net = net + case member_id when $1::uuid then 60000 else -60000 end
       where member_id in ($1, $2)`,
      [chi, an],
    );
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        await c.query('delete from settlements where room_id = any($1)', [
          [room.id, otherRoom.id],
        ]);
        await c.query(
          'delete from settlements where kind = $1 and period_start = $2',
          ['PERIOD', `${TEST_MONTH}-01`],
        );
        await c.query('delete from payments where room_id = $1', [room.id]);
        await c.query('delete from expenses where room_id = $1', [room.id]);
        await c.query('delete from files where id = $1', [proofFile]);
        await c.query('delete from member_balances where room_id = any($1)', [
          [room.id, otherRoom.id],
        ]);
        await c.query('delete from invites where room_id = any($1)', [
          [room.id, otherRoom.id],
        ]);
        await c.query('delete from room_members where room_id = any($1)', [
          [room.id, otherRoom.id],
        ]);
        await c.query('delete from rooms where id = any($1)', [
          [room.id, otherRoom.id],
        ]);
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

  it('lists every member’s balance in joining order, adding up to 0', async () => {
    const { body } = await get('/balances', 2).expect(200);
    expect(body).toEqual({
      myMemberId: chi,
      myNet: -100_000,
      items: [
        {
          memberId: an,
          displayName: 'An',
          avatarUrl: null,
          net: 140_000,
          active: true,
        },
        {
          memberId: binh,
          displayName: 'Bình',
          avatarUrl: null,
          net: -40_000,
          active: true,
        },
        {
          memberId: chi,
          displayName: 'Chi',
          avatarUrl: null,
          net: -100_000,
          active: true,
        },
      ],
    });
  });

  it('suggests the fewest transfers, largest debt first', async () => {
    const { body } = await get('/balances/settle-up').expect(200);
    expect(body.transfers).toEqual([
      {
        from: { memberId: chi, displayName: 'Chi', avatarUrl: null },
        to: { memberId: an, displayName: 'An', avatarUrl: null },
        amount: 100_000,
      },
      {
        from: { memberId: binh, displayName: 'Bình', avatarUrl: null },
        to: { memberId: an, displayName: 'An', avatarUrl: null },
        amount: 40_000,
      },
    ]);
  });

  it('shows the entries behind a balance, newest first, page by page', async () => {
    const seen: { kind: string; title: string; effect: number }[] = [];
    let cursor: string | null = null;
    do {
      const { body } = await get(
        `/balances/${chi}/details?limit=1${cursor ? `&cursor=${cursor}` : ''}`,
        1,
      ).expect(200);
      expect(body.items).toHaveLength(1);
      seen.push(...body.items);
      cursor = body.nextCursor;
    } while (cursor);

    expect(seen).toEqual([
      expect.objectContaining({
        kind: 'PAYMENT',
        id: paymentId,
        title: 'An',
        effect: 60_000,
        amount: 60_000,
      }),
      expect.objectContaining({
        kind: 'EXPENSE',
        title: 'Ăn trưa',
        date: '2026-11-20',
        effect: -60_000,
        amount: 120_000,
        paidByMember: false,
      }),
      expect.objectContaining({
        kind: 'EXPENSE',
        id: lunchId,
        date: '2026-11-05',
        effect: -100_000,
      }),
    ]);
    expect(seen.reduce((sum, e) => sum + e.effect, 0)).toBe(-100_000);

    const { body: payer } = await get(`/balances/${an}/details`).expect(200);
    expect(payer.items).toEqual([
      expect.objectContaining({
        kind: 'PAYMENT',
        title: 'Chi',
        effect: -60_000,
      }),
      expect.objectContaining({
        id: lunchId,
        effect: 200_000,
        paidByMember: true,
      }),
    ]);
  });

  it('refuses members of other rooms, outsiders and bad cursors', async () => {
    await get(`/balances/${stranger}/details`).expect(404);
    await get('/balances', 3).expect(403);
    await get('/balances/settle-up', 3).expect(403);
    await get(`/balances/${chi}/details?cursor=nope`).expect(400);
  });

  it('follows a deleted expense and settles from the new balances', async () => {
    const lunch = (await get(`/balances/${binh}/details`).expect(200)).body
      .items[0];
    await request(app.getHttpServer())
      .delete(base() + `/expenses/${lunch.id}`)
      .set('Authorization', token(1))
      .expect(204);

    expect(await nets()).toEqual({
      [an]: 140_000,
      [binh]: -100_000,
      [chi]: -40_000,
    });
    const { body } = await get(`/balances/${binh}/details`).expect(200);
    expect(body.items.map((e: { id: string }) => e.id)).toEqual([lunchId]);
    const { body: suggestion } = await get('/balances/settle-up').expect(200);
    expect(
      suggestion.transfers.map(
        (t: { from: { memberId: string }; amount: number }) => [
          t.from.memberId,
          t.amount,
        ],
      ),
    ).toEqual([
      [binh, 100_000],
      [chi, 40_000],
    ]);
  });

  it('saves one monthly snapshot per room and lists it', async () => {
    const service = app.get(BalancesService);
    // Only this file's rooms: other e2e files create and delete rooms in parallel.
    await service.snapshotPeriod(TEST_MONTH, [room.id, otherRoom.id]);
    await service.snapshotPeriod(TEST_MONTH, [room.id, otherRoom.id]);

    const { rows } = await pool.query(
      'select * from settlements where room_id = $1',
      [room.id],
    );
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      kind: 'PERIOD',
      transfers: [
        { fromMemberId: binh, toMemberId: an, amount: 100_000 },
        { fromMemberId: chi, toMemberId: an, amount: 40_000 },
      ],
    });

    const { body } = await get('/settlements').expect(200);
    expect(body).toEqual({
      items: [
        expect.objectContaining({
          id: rows[0].id,
          kind: 'PERIOD',
          periodStart: `${TEST_MONTH}-01`,
          periodEnd: `${TEST_MONTH}-31`,
          balances: [
            { memberId: an, net: 140_000 },
            { memberId: binh, net: -100_000 },
            { memberId: chi, net: -40_000 },
          ],
        }),
      ],
      nextCursor: null,
    });
  });

  it('reports a stored balance that no longer matches the ledger', async () => {
    const service = app.get(BalancesService);
    const ours = async () =>
      (await service.findDrift()).filter(
        (d) => d.memberId === an || d.memberId === binh,
      );
    expect(await ours()).toEqual([]);

    await pool.query(
      'update member_balances set net = net + case member_id when $1::uuid then 1 else -1 end where member_id in ($1, $2)',
      [an, binh],
    );
    try {
      expect(await ours()).toEqual(
        expect.arrayContaining([
          { roomId: room.id, memberId: an, stored: 140_001, ledger: 140_000 },
          {
            roomId: room.id,
            memberId: binh,
            stored: -100_001,
            ledger: -100_000,
          },
        ]),
      );
    } finally {
      await pool.query(
        'update member_balances set net = net - case member_id when $1::uuid then 1 else -1 end where member_id in ($1, $2)',
        [an, binh],
      );
    }
  });
});
