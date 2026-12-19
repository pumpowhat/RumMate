import type { INestApplication } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import {
  PUSH_SENDER,
  type PushMessage,
  type PushSender,
} from '../src/modules/notifications/push-sender.js';

// Notifications: inbox, tab badges and pushes, against PostgreSQL with
// migrations applied (`npm run db:migrate`). Pushes go to a fake sender.

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

class FakePushSender implements PushSender {
  sent: PushMessage[] = [];
  gone = new Set<string>();

  send(messages: PushMessage[]) {
    this.sent.push(...messages);
    return Promise.resolve(
      messages.map((m) => m.token).filter((token) => this.gone.has(token)),
    );
  }
}

describe('Notifications (e2e)', () => {
  const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });
  const push = new FakePushSender();
  let app: INestApplication<App>;
  let jwt: JwtService;
  const room = randomUUID();
  const [an, binh, chi] = [randomUUID(), randomUUID(), randomUUID()];
  const userIds: string[] = [];
  const AN = 0;
  const BINH = 1;
  const CHI = 2;
  const auth = (user: number) =>
    `Bearer ${jwt.sign({ sub: userIds[user], role: 'USER' })}`;
  const http = () => request(app.getHttpServer());
  const roomPath = (path: string) => `/api/v1/rooms/${room}${path}`;
  const badges = async (user: number) =>
    (
      (await http()
        .get(roomPath('/badges'))
        .set('Authorization', auth(user))
        .expect(200)) as { body: Record<string, number> }
    ).body;
  // Pushes leave after the response; wait for them to land.
  const settle = () => new Promise((resolve) => setTimeout(resolve, 100));

  beforeAll(async () => {
    const c = await pool.connect();
    try {
      await c.query('begin');
      for (const name of ['An', 'Bình', 'Chi']) {
        const { rows } = await c.query<{ id: string }>(
          `insert into users (email, display_name, password_hash)
           values ($1, $2, 'hash') returning id`,
          [`${randomUUID()}@example.com`, name],
        );
        userIds.push(rows[0].id);
      }
      await c.query(
        `insert into rooms (id, name, max_members, owner_member_id)
         values ($1, 'Phòng thông báo', 6, $2)`,
        [room, an],
      );
      await c.query(
        `insert into room_members (id, room_id, user_id, role, joined_at)
         values ($1, $4, $5, 'OWNER', '2026-10-01'),
                ($2, $4, $6, 'MEMBER', '2026-10-02'),
                ($3, $4, $7, 'MEMBER', '2026-10-03')`,
        [an, binh, chi, room, ...userIds],
      );
      await c.query(
        `insert into member_balances (member_id, room_id)
         values ($1, $4), ($2, $4), ($3, $4)`,
        [an, binh, chi, room],
      );
      await c.query('commit');
    } catch (error) {
      await c.query('rollback');
      throw error;
    } finally {
      c.release();
    }

    vi.stubEnv('JWT_ACCESS_SECRET', 'notifications-e2e-only-access-secret');
    const { AppModule } = await import('../src/app.module.js');
    const moduleRef = await Test.createTestingModule({
      imports: [AppModule],
    })
      .overrideProvider(PUSH_SENDER)
      .useValue(push)
      .compile();
    app = moduleRef.createNestApplication();
    configureApp(app);
    await app.init();
    jwt = app.get(JwtService);
  });

  afterAll(async () => {
    try {
      await app?.close();
      const c = await pool.connect();
      try {
        await c.query('begin');
        for (const table of [
          'chat_read_states',
          'messages',
          'announcement_reads',
          'announcements',
        ])
          await c.query(`delete from ${table} where room_id = $1`, [room]);
        await c.query('delete from expenses where room_id = $1', [room]);
        await c.query('delete from member_balances where room_id = $1', [room]);
        await c.query('delete from room_members where room_id = $1', [room]);
        await c.query('delete from rooms where id = $1', [room]);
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

  it('registers a device once per token and moves it to the latest account', async () => {
    const token = `token-${randomUUID()}`;
    for (const user of [AN, BINH]) {
      await http()
        .put('/api/v1/me/devices')
        .set('Authorization', auth(user))
        .send({ token })
        .expect(204);
    }
    const { rows } = await pool.query<{ user_id: string }>(
      'select user_id from device_tokens where fcm_token = $1',
      [token],
    );
    expect(rows).toEqual([{ user_id: userIds[BINH] }]);

    await http()
      .put('/api/v1/me/devices')
      .set('Authorization', auth(CHI))
      .send({ token: `chi-${randomUUID()}` })
      .expect(204);
    await http()
      .put('/api/v1/me/devices')
      .set('Authorization', auth(AN))
      .send({ token: '' })
      .expect(400);
  });

  it('notifies everyone with a share of a new expense, with their own share, but not the creator', async () => {
    push.sent = [];
    const { body: expense } = (await http()
      .post(roomPath('/expenses'))
      .set('Authorization', auth(AN))
      .send({
        title: 'Đi chợ',
        amount: 90_000,
        spentOn: '2026-11-05',
        splitMode: 'FIXED',
        members: [
          { memberId: an, weight: 30_000 },
          { memberId: binh, weight: 60_000 },
          { memberId: chi, weight: 0 },
        ],
      })
      .expect(201)) as { body: { id: string } };

    expect(await badges(AN)).toMatchObject({ expenses: 0 });
    expect(await badges(BINH)).toMatchObject({ expenses: 1 });
    // Chi's share is zero, so the expense is none of their business.
    expect(await badges(CHI)).toMatchObject({ expenses: 0 });

    const { body: inbox } = (await http()
      .get('/api/v1/me/notifications')
      .query({ roomId: room })
      .set('Authorization', auth(BINH))
      .expect(200)) as {
      body: { items: Record<string, unknown>[]; nextCursor: string | null };
    };
    expect(inbox.items).toHaveLength(1);
    expect(inbox.items[0]).toMatchObject({
      type: 'expense.created',
      category: 'expenses',
      title: 'Khoản chi mới: Đi chợ',
      data: { expenseId: expense.id },
      readAt: null,
    });
    expect(inbox.items[0].body).toContain('60.000');

    await settle();
    expect(push.sent).toHaveLength(1);
    expect(push.sent[0].data).toMatchObject({
      type: 'expense.created',
      category: 'expenses',
      roomId: room,
      roomName: 'Phòng thông báo',
      expenseId: expense.id,
      notificationId: inbox.items[0].id,
    });
  });

  it('marks a tab read and clears its badge', async () => {
    await http()
      .post('/api/v1/me/notifications/read')
      .set('Authorization', auth(BINH))
      .send({ roomId: room, category: 'expenses' })
      .expect(200)
      .expect(({ body }) => expect(body).toEqual({ updated: 1 }));
    expect(await badges(BINH)).toMatchObject({ expenses: 0 });
  });

  it('counts chat messages from the read marker and pushes them without an inbox row', async () => {
    push.sent = [];
    const send = (content: string) =>
      http()
        .post(roomPath('/messages'))
        .set('Authorization', auth(AN))
        .send({ type: 'TEXT', content })
        .expect(201) as Promise<{ body: { id: string } }>;
    await send('Chào cả phòng');
    const { body: last } = await send('Tối nay ăn gì?');

    expect(await badges(AN)).toMatchObject({ chat: 0 });
    expect(await badges(CHI)).toMatchObject({ chat: 2 });
    await settle();
    // Only Bình and Chi have devices, and An sent the messages.
    expect(push.sent.map((m) => m.data.body).sort()).toEqual(
      [
        'Tối nay ăn gì?',
        'Tối nay ăn gì?',
        'Chào cả phòng',
        'Chào cả phòng',
      ].sort(),
    );
    expect(push.sent[0].data).toMatchObject({
      type: 'message.new',
      category: 'chat',
      title: 'An',
      notificationId: '',
    });

    await http()
      .post(roomPath('/messages/read'))
      .set('Authorization', auth(CHI))
      .send({ lastReadMessageId: last.id })
      .expect(200);
    expect(await badges(CHI)).toMatchObject({ chat: 0 });

    const { rows } = await pool.query(
      `select 1 from notifications where room_id = $1 and type = 'message.new'`,
      [room],
    );
    expect(rows).toHaveLength(0);
  });

  it('drops device tokens the push service no longer knows', async () => {
    const token = `stale-${randomUUID()}`;
    push.gone.add(token);
    await http()
      .put('/api/v1/me/devices')
      .set('Authorization', auth(CHI))
      .send({ token })
      .expect(204);
    await http()
      .post(roomPath('/announcements'))
      .set('Authorization', auth(AN))
      .send({ title: 'Họp phòng', body: 'Tối thứ 6 họp phòng nhé' })
      .expect(201);
    await settle();
    const { rows } = await pool.query(
      'select 1 from device_tokens where fcm_token = $1',
      [token],
    );
    expect(rows).toHaveLength(0);
    expect(await badges(CHI)).toMatchObject({ home: 1 });
  });

  it('keeps other users out of a room’s badges', async () => {
    const outsider = jwt.sign({ sub: randomUUID(), role: 'USER' });
    await http()
      .get(roomPath('/badges'))
      .set('Authorization', `Bearer ${outsider}`)
      .expect((res) => expect([401, 403]).toContain(res.status));
  });
});
