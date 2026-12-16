import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';

// F17 payments and VietQR against PostgreSQL with migrations applied
// (`npm run db:migrate`).

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

interface PaymentBody {
  id: string;
  status: string;
  canResend: boolean;
  amount: number;
}

describe('F17 payments (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  let app: INestApplication<App>;
  let jwt: JwtService;
  const room = randomUUID();
  const otherRoom = randomUUID();
  const userIds: string[] = [];
  const [an, binh, chi, dung, stranger] = [
    randomUUID(),
    randomUUID(),
    randomUUID(),
    randomUUID(),
    randomUUID(),
  ];
  const proof = randomUUID();
  const otherProof = randomUUID();
  let marketId = '';

  const AN = 0;
  const BINH = 1;
  const CHI = 2;
  const KHACH = 4;
  const auth = (user: number) =>
    `Bearer ${jwt.sign({ sub: userIds[user], role: 'USER' })}`;
  const http = () => request(app.getHttpServer());
  const roomPath = (path: string, roomId = room) =>
    `/api/v1/rooms/${roomId}${path}`;
  const pay = (body: Record<string, unknown>, user: number) =>
    http()
      .post(roomPath('/payments'))
      .set('Authorization', auth(user))
      .send({ amount: 100_000, proofFileId: proof, ...body });
  const action = (
    id: string,
    verb: 'confirm' | 'reject' | 'cancel',
    user: number,
    body: object = {},
  ) =>
    http()
      .post(`/api/v1/payments/${id}/${verb}`)
      .set('Authorization', auth(user))
      .send(body);
  const nets = async () => {
    const { rows } = await pool.query<{ member_id: string; net: string }>(
      'select member_id, net from member_balances where room_id = $1',
      [room],
    );
    return Object.fromEntries(rows.map((r) => [r.member_id, Number(r.net)]));
  };

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      for (const name of ['An', 'Bình', 'Chi', 'Dũng', 'Khách']) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, name],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng thanh toán', 6, $2), ($3, 'Phòng khác', 6, $4)`,
        [room, an, otherRoom, stranger],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, status, joined_at, left_at)
         values ($1, $6, $7, 'OWNER', 'ACTIVE', '2026-10-01', null),
                ($2, $6, $8, 'MEMBER', 'ACTIVE', '2026-10-02', null),
                ($3, $6, $9, 'MEMBER', 'ACTIVE', '2026-10-03', null),
                ($4, $6, $10, 'MEMBER', 'LEFT', '2026-10-04', '2026-11-01'),
                ($5, $11, $12, 'OWNER', 'ACTIVE', '2026-10-01', null)`,
        [
          an,
          binh,
          chi,
          dung,
          stranger,
          room,
          ...userIds.slice(0, 4),
          otherRoom,
          userIds[4],
        ],
      );
      await c.query(
        `insert into member_balances (member_id, room_id)
         values ($1, $5), ($2, $5), ($3, $5), ($4, $5), ($6, $7)`,
        [an, binh, chi, dung, room, stranger, otherRoom],
      );
      await c.query(
        `insert into files (id, room_id, uploader_user_id, storage_key, mime_type, size_bytes, sha256)
         values ($1, $2, $3, $4, 'image/jpeg', 10, repeat('0', 64)),
                ($5, $6, $7, $8, 'image/jpeg', 10, repeat('1', 64))`,
        [
          proof,
          room,
          userIds[2],
          `e2e/${proof}`,
          otherProof,
          otherRoom,
          userIds[4],
          `e2e/${otherProof}`,
        ],
      );
      await c.query('commit');
    } catch (error) {
      await c.query('rollback');
      throw error;
    } finally {
      c.release();
    }

    vi.stubEnv('JWT_ACCESS_SECRET', 'payments-e2e-only-access-secret');
    const { AppModule } = await import('../src/app.module.js');
    const moduleRef = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = moduleRef.createNestApplication();
    configureApp(app);
    await app.init();
    jwt = app.get(JwtService);

    // An pays 300k for An, Bình and Chi: An +200k, Bình and Chi -100k each.
    ({
      body: { id: marketId },
    } = (await http()
      .post(roomPath('/expenses'))
      .set('Authorization', auth(AN))
      .send({
        title: 'Đi chợ',
        amount: 300_000,
        spentOn: '2026-11-05',
        splitMode: 'EQUAL',
        members: [{ memberId: an }, { memberId: binh }, { memberId: chi }],
      })
      .expect(201)) as { body: { id: string } });
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        const rooms = [room, otherRoom];
        await c.query('delete from payments where room_id = any($1)', [rooms]);
        await c.query('delete from expenses where room_id = any($1)', [rooms]);
        await c.query('delete from files where room_id = any($1)', [rooms]);
        await c.query('delete from member_balances where room_id = any($1)', [
          rooms,
        ]);
        await c.query('delete from room_members where room_id = any($1)', [
          rooms,
        ]);
        await c.query('delete from rooms where id = any($1)', [rooms]);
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

  it('saves a bank account and draws a VietQR only for members who have one', async () => {
    const me = () =>
      http().get('/api/v1/me/bank-account').set('Authorization', auth(AN));
    await me()
      .expect(200)
      .expect(({ body }) => expect(body).toEqual({ account: null }));
    await http()
      .put('/api/v1/me/bank-account')
      .set('Authorization', auth(AN))
      .send({ bankBin: '123456', accountNumber: '0123', accountName: 'AN' })
      .expect(400);
    await http()
      .put('/api/v1/me/bank-account')
      .set('Authorization', auth(AN))
      .send({
        bankBin: '970436',
        accountNumber: ' 0123 456 789 ',
        accountName: '  NGUYEN VAN AN ',
      })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toEqual({
          bankBin: '970436',
          bankName: 'Vietcombank',
          accountNumber: '0123456789',
          accountName: 'NGUYEN VAN AN',
        }),
      );
    await me()
      .expect(200)
      .expect(({ body }) =>
        expect(body.account.accountNumber).toBe('0123456789'),
      );

    const qr = (memberId: string, user = CHI, query = '?amount=100000') =>
      http()
        .get(roomPath(`/members/${memberId}/vietqr${query}`))
        .set('Authorization', auth(user));
    const res = await qr(an)
      .buffer(true)
      .parse((r, done) => {
        const chunks: Buffer[] = [];
        r.on('data', (chunk: Buffer) => chunks.push(chunk));
        r.on('end', () => done(null, Buffer.concat(chunks)));
      })
      .expect(200)
      .expect('Content-Type', 'image/png');
    expect((res.body as Buffer).subarray(1, 4).toString()).toBe('PNG');
    await qr(an, CHI, '').expect(200);
    await qr(an, CHI, '?amount=0').expect(400);
    await http()
      .get(roomPath(`/members/${an}/bank-account`))
      .set('Authorization', auth(BINH))
      .expect(200)
      .expect(({ body }) =>
        expect(body).toEqual({
          bankBin: '970436',
          bankName: 'Vietcombank',
          accountNumber: '0123456789',
          accountName: 'NGUYEN VAN AN',
          transferMessage: 'RM Binh',
        }),
      );
    await http()
      .get(roomPath(`/members/${binh}/bank-account`))
      .set('Authorization', auth(AN))
      .expect(404);
    await qr(binh).expect(404); // Bình has no bank account
    await qr(an, AN).expect(404); // yourself
    await qr(dung).expect(404); // left the room
    await qr(an, KHACH).expect(403);
  });

  it('validates a new payment and leaves balances alone until it is confirmed', async () => {
    const before = await nets();
    await pay({ toMemberId: chi }, CHI).expect(400);
    await pay({ toMemberId: dung }, CHI).expect(422);
    await pay({ toMemberId: randomUUID() }, CHI).expect(422);
    await pay({ toMemberId: an, proofFileId: otherProof }, CHI).expect(422);
    await pay({ toMemberId: binh, expenseId: marketId }, CHI).expect(422);
    await pay({ toMemberId: an, amount: 0 }, CHI).expect(400);
    await pay({ toMemberId: an }, KHACH).expect(403);

    const { body } = await pay(
      { toMemberId: an, expenseId: marketId, note: '  tiền chợ  ' },
      CHI,
    ).expect(201);
    expect(body).toMatchObject({
      status: 'PENDING',
      amount: 100_000,
      from: { memberId: chi, displayName: 'Chi' },
      to: { memberId: an, displayName: 'An' },
      expenseId: marketId,
      note: 'tiền chợ',
      canResend: false,
    });
    expect(await nets()).toEqual(before);
  });

  it('lets only the receiver reject, with a note for OTHER, and the sender resend once', async () => {
    const { body: sent } = (await pay({ toMemberId: an }, BINH).expect(
      201,
    )) as { body: PaymentBody };
    await action(sent.id, 'reject', BINH, { reason: 'NOT_RECEIVED' }).expect(
      403,
    );
    await action(sent.id, 'reject', AN, { reason: 'OTHER' }).expect(400);
    await action(sent.id, 'reject', AN, { reason: 'OTHER', note: ' ' }).expect(
      400,
    );
    await action(sent.id, 'reject', AN, { reason: 'UNCLEAR_PROOF' })
      .expect(200)
      .expect(({ body }) =>
        expect(body).toMatchObject({
          status: 'REJECTED',
          rejectReason: 'UNCLEAR_PROOF',
          rejectNote: null,
          canResend: false, // only the sender resends
        }),
      );
    await http()
      .get(`/api/v1/payments/${sent.id}`)
      .set('Authorization', auth(BINH))
      .expect(200)
      .expect(({ body }) => expect(body.canResend).toBe(true));
    await action(sent.id, 'confirm', AN).expect(409);

    await pay({ toMemberId: an, resendOfPaymentId: sent.id }, CHI).expect(422);
    const { body: again } = (await pay(
      { toMemberId: an, resendOfPaymentId: sent.id },
      BINH,
    ).expect(201)) as { body: PaymentBody };
    await pay({ toMemberId: an, resendOfPaymentId: sent.id }, BINH).expect(409);
    await http()
      .get(`/api/v1/payments/${sent.id}`)
      .set('Authorization', auth(BINH))
      .expect(200)
      .expect(({ body }) => expect(body.canResend).toBe(false));
    await action(again.id, 'cancel', BINH).expect(200);
  });

  it('moves both balances exactly once when the receiver confirms', async () => {
    const before = await nets();
    const { body } = (await pay(
      { toMemberId: an, amount: 40_000 },
      BINH,
    ).expect(201)) as { body: PaymentBody };
    await action(body.id, 'confirm', BINH).expect(403);
    await action(body.id, 'confirm', CHI).expect(403);
    const view = async (user: number) =>
      (
        await http()
          .get(`/api/v1/payments/${body.id}`)
          .set('Authorization', auth(user))
          .expect(200)
      ).body as { direction: string; canRespond: boolean; canCancel: boolean };
    expect(await view(AN)).toMatchObject({
      direction: 'RECEIVED',
      canRespond: true,
      canCancel: false,
    });
    expect(await view(BINH)).toMatchObject({
      direction: 'SENT',
      canRespond: false,
      canCancel: true,
    });
    expect(await view(CHI)).toMatchObject({
      direction: 'OTHER',
      canRespond: false,
      canCancel: false,
    });

    const results = await Promise.all([
      action(body.id, 'confirm', AN),
      action(body.id, 'confirm', AN),
    ]);
    expect(results.map((r) => r.status).sort((a, b) => a - b)).toEqual([
      200, 409,
    ]);
    const after = await nets();
    expect(after[binh]).toBe(before[binh] + 40_000);
    expect(after[an]).toBe(before[an] - 40_000);
    expect(Object.values(after).reduce((a, b) => a + b, 0)).toBe(0);

    await http()
      .get(roomPath(`/balances/${binh}/details`))
      .set('Authorization', auth(BINH))
      .expect(200)
      .expect(({ body: page }) =>
        expect(page.items[0]).toMatchObject({
          kind: 'PAYMENT',
          id: body.id,
          effect: 40_000,
        }),
      );
  });

  it('lets only the sender cancel, and keeps balances unchanged', async () => {
    const before = await nets();
    const { body } = (await pay({ toMemberId: binh }, CHI).expect(201)) as {
      body: PaymentBody;
    };
    await action(body.id, 'cancel', BINH).expect(403);
    await action(body.id, 'cancel', CHI)
      .expect(200)
      .expect(({ body: row }) => expect(row.status).toBe('CANCELLED'));
    await action(body.id, 'cancel', CHI).expect(409);
    await action(body.id, 'confirm', BINH).expect(409);
    expect(await nets()).toEqual(before);
  });

  it('lists the inbox, sent and room payments page by page', async () => {
    const list = (query: string, user = AN) =>
      http()
        .get(roomPath(`/payments${query}`))
        .set('Authorization', auth(user));

    const { body: inbox } = await list('?box=inbox&status=PENDING').expect(200);
    expect(inbox.myMemberId).toBe(an);
    expect(inbox.pendingForMe).toBe(1);
    expect(inbox.items).toHaveLength(1);
    expect(inbox.items[0].from.memberId).toBe(chi);

    const { body: sent } = await list('?box=sent', CHI).expect(200);
    expect(
      sent.items.every(
        (p: { from: { memberId: string } }) => p.from.memberId === chi,
      ),
    ).toBe(true);

    const seen: string[] = [];
    let cursor: string | null = null;
    do {
      const {
        body,
      }: { body: { items: { id: string }[]; nextCursor: string | null } } =
        await list(`?limit=2${cursor ? `&cursor=${cursor}` : ''}`, BINH).expect(
          200,
        );
      seen.push(...body.items.map((p) => p.id));
      cursor = body.nextCursor;
    } while (cursor);
    const { rows } = await pool.query<{ id: string }>(
      'select id from payments where room_id = $1 order by created_at desc, id desc',
      [room],
    );
    expect(seen).toEqual(rows.map((r) => r.id));

    await list('?box=other').expect(400);
    await list('', KHACH).expect(403);
    await http()
      .get(`/api/v1/payments/${seen[0]}`)
      .set('Authorization', auth(KHACH))
      .expect(403);
  });
});
