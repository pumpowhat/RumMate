import { randomUUID } from 'node:crypto';
import pg from 'pg';

// Checks the constraints of the custom migration against a real database
// (README §6). Needs PostgreSQL with migrations applied: `npm run db:migrate`.
// Every test runs in a transaction that is rolled back, after forcing the
// deferred constraints with SET CONSTRAINTS ALL IMMEDIATE.

try {
  process.loadEnvFile('.env');
} catch {
  // CI passes DATABASE_URL directly.
}

const pool = new pg.Pool({ connectionString: process.env.DATABASE_URL });

afterAll(async () => {
  await pool.end();
});

type Client = pg.PoolClient;

async function inTx(fn: (c: Client) => Promise<void>): Promise<void> {
  const c = await pool.connect();
  try {
    await c.query('begin');
    await fn(c);
    await c.query('set constraints all immediate');
  } finally {
    await c.query('rollback');
    c.release();
  }
}

async function one<T = Record<string, unknown>>(
  c: Client,
  text: string,
  values: unknown[] = [],
): Promise<T> {
  const { rows } = await c.query(text, values);
  return rows[0] as T;
}

/** A room with an owner and `others` regular members. */
async function seedRoom(c: Client, others = 2) {
  const userIds: string[] = [];
  for (let i = 0; i <= others; i++) {
    const u = await one<{ id: string }>(
      c,
      `insert into users (email, display_name, password_hash)
       values ($1, $2, 'hash') returning id`,
      [`${randomUUID()}@example.com`, `User ${i}`],
    );
    userIds.push(u.id);
  }
  const ownerId = randomUUID();
  const room = await one<{ id: string }>(
    c,
    `insert into rooms (name, max_members, owner_member_id)
     values ('Phòng 302', 6, $1) returning id`,
    [ownerId],
  );
  await c.query(
    `insert into room_members (id, room_id, user_id, role) values ($1, $2, $3, 'OWNER')`,
    [ownerId, room.id, userIds[0]],
  );
  const members: string[] = [ownerId];
  for (const userId of userIds.slice(1)) {
    const m = await one<{ id: string }>(
      c,
      `insert into room_members (room_id, user_id) values ($1, $2) returning id`,
      [room.id, userId],
    );
    members.push(m.id);
  }
  return { roomId: room.id, members, userIds };
}

async function addExpense(
  c: Client,
  roomId: string,
  payer: string,
  amount: number,
  mode: 'EQUAL' | 'PERCENT' | 'FIXED' | 'DAYS',
  splits: Array<[member: string, share: number, weight?: number]>,
) {
  const stay = mode === 'DAYS' ? ['2026-11-01', '2026-11-30'] : [null, null];
  const e = await one<{ id: string }>(
    c,
    `insert into expenses (room_id, payer_member_id, created_by_member_id, title,
       amount, spent_on, split_mode, stay_from, stay_to)
     values ($1, $2, $2, 'Tiền điện T11', $3, '2026-11-27', $4, $5, $6) returning id`,
    [roomId, payer, amount, mode, ...stay],
  );
  for (const [member, share, weight] of splits) {
    await c.query(
      `insert into expense_splits (expense_id, member_id, room_id, share, weight)
       values ($1, $2, $3, $4, $5)`,
      [e.id, member, roomId, share, weight ?? null],
    );
  }
  return e.id;
}

describe('rooms and ownership', () => {
  it('accepts a room created together with its owner', async () => {
    await inTx(async (c) => {
      await seedRoom(c);
    });
  });

  it('rejects an active room whose owner membership is missing', async () => {
    await expect(
      inTx(async (c) => {
        await c.query(
          `insert into rooms (name, max_members, owner_member_id) values ('X', 4, $1)`,
          [randomUUID()],
        );
      }),
    ).rejects.toMatchObject({ code: expect.stringMatching(/^23(503|514)$/) });
  });

  it('transfers ownership when the old owner is demoted first', async () => {
    await inTx(async (c) => {
      const { roomId, members } = await seedRoom(c);
      const [oldOwner, newOwner] = members;
      await c.query(`update room_members set role = 'MEMBER' where id = $1`, [
        oldOwner,
      ]);
      await c.query(`update room_members set role = 'OWNER' where id = $1`, [
        newOwner,
      ]);
      await c.query(`update rooms set owner_member_id = $1 where id = $2`, [
        newOwner,
        roomId,
      ]);
    });
  });

  it('rejects a room left without an active owner at commit', async () => {
    await expect(
      inTx(async (c) => {
        const { members } = await seedRoom(c);
        await c.query(`update room_members set role = 'MEMBER' where id = $1`, [
          members[0],
        ]);
      }),
    ).rejects.toMatchObject({
      code: '23514',
      constraint: 'rooms_active_owner',
    });
  });

  it('rejects unknown and duplicate permission keys', async () => {
    await expect(
      inTx(async (c) => {
        const { members } = await seedRoom(c);
        await c.query(
          `update room_members set permissions = '{room.delete}' where id = $1`,
          [members[1]],
        );
      }),
    ).rejects.toMatchObject({ constraint: 'room_members_permission_keys' });
    await expect(
      inTx(async (c) => {
        const { members } = await seedRoom(c);
        await c.query(
          `update room_members set permissions = '{fund.manage,fund.manage}' where id = $1`,
          [members[1]],
        );
      }),
    ).rejects.toMatchObject({
      constraint: 'room_members_permissions_distinct',
    });
  });
});

describe('expenses and splits', () => {
  it('accepts splits that add up to the amount', async () => {
    await inTx(async (c) => {
      const { roomId, members } = await seedRoom(c);
      await addExpense(c, roomId, members[0], 900_000, 'DAYS', [
        [members[0], 337_500, 30],
        [members[1], 225_000, 20],
        [members[2], 337_500, 30],
      ]);
      await addExpense(c, roomId, members[1], 100_000, 'PERCENT', [
        [members[0], 50_000, 50],
        [members[1], 50_000, 50],
      ]);
    });
  });

  it('rejects splits that do not add up to the amount', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId, members } = await seedRoom(c);
        await addExpense(c, roomId, members[0], 300_000, 'EQUAL', [
          [members[0], 100_000],
          [members[1], 100_000],
        ]);
      }),
    ).rejects.toMatchObject({
      code: '23514',
      constraint: 'expenses_splits_match',
    });
  });

  it('rejects an expense without splits and weights that do not fit the mode', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId, members } = await seedRoom(c);
        await addExpense(c, roomId, members[0], 300_000, 'EQUAL', []);
      }),
    ).rejects.toMatchObject({ constraint: 'expenses_splits_match' });
    await expect(
      inTx(async (c) => {
        const { roomId, members } = await seedRoom(c);
        await addExpense(c, roomId, members[0], 100_000, 'PERCENT', [
          [members[0], 60_000, 60],
          [members[1], 40_000, 30],
        ]);
      }),
    ).rejects.toMatchObject({ constraint: 'expenses_splits_match' });
  });

  it('rejects a payer from another room', async () => {
    await expect(
      inTx(async (c) => {
        const a = await seedRoom(c);
        const b = await seedRoom(c);
        await addExpense(c, a.roomId, b.members[0], 100_000, 'FIXED', [
          [a.members[0], 100_000],
        ]);
      }),
    ).rejects.toMatchObject({ code: '23503', constraint: 'expenses_payer_fk' });
  });

  it('allows a soft-deleted expense to keep its old splits', async () => {
    await inTx(async (c) => {
      const { roomId, members } = await seedRoom(c);
      const id = await addExpense(c, roomId, members[0], 200_000, 'FIXED', [
        [members[0], 100_000],
        [members[1], 100_000],
      ]);
      await c.query(`update expenses set deleted_at = now() where id = $1`, [
        id,
      ]);
      await c.query(
        `delete from expense_splits where expense_id = $1 and member_id = $2`,
        [id, members[1]],
      );
    });
  });
});

describe('stays', () => {
  it('rejects overlapping absence requests of one member', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId, members } = await seedRoom(c);
        for (const [start, end] of [
          ['2026-11-20', '2026-11-22'],
          ['2026-11-22', '2026-11-25'],
        ]) {
          await c.query(
            `insert into absences (room_id, member_id, start_date, end_date, reason)
             values ($1, $2, $3, $4, 'HOMETOWN')`,
            [roomId, members[1], start, end],
          );
        }
      }),
    ).rejects.toMatchObject({
      code: '23P01',
      constraint: 'absences_no_overlap',
    });
  });

  it('allows a new request after the earlier one was rejected', async () => {
    await inTx(async (c) => {
      const { roomId, members } = await seedRoom(c);
      await c.query(
        `insert into absences (room_id, member_id, start_date, end_date, reason, status,
           reviewed_by_member_id, resolved_at, reject_reason)
         values ($1, $2, '2026-11-20', '2026-11-22', 'TRAVEL', 'REJECTED', $3, now(), 'Trùng lịch trực')`,
        [roomId, members[1], members[0]],
      );
      await c.query(
        `insert into absences (room_id, member_id, start_date, end_date, reason)
         values ($1, $2, '2026-11-21', '2026-11-23', 'TRAVEL')`,
        [roomId, members[1]],
      );
    });
  });
});

describe('utility tariffs', () => {
  async function tariff(
    c: Client,
    roomId: string,
    tiers: Array<[number, number | null]>,
  ) {
    const t = await one<{ id: string }>(
      c,
      `insert into utility_tariffs (room_id, kind, pricing_mode, effective_from)
       values ($1, 'ELECTRIC', 'TIERED', '2026-11-01') returning id`,
      [roomId],
    );
    for (const [i, [lower, upper]] of tiers.entries()) {
      await c.query(
        `insert into utility_tariff_tiers (tariff_id, tier_number, lower_usage, upper_usage, unit_price)
         values ($1, $2, $3, $4, 2000)`,
        [t.id, i + 1, lower, upper],
      );
    }
    return t.id;
  }

  async function flatTariff(c: Client, roomId: string, price: number | null) {
    await c.query(
      `insert into utility_tariffs (room_id, kind, pricing_mode, effective_from, flat_unit_price)
       values ($1, 'WATER', 'FLAT', '2026-11-01', $2)`,
      [roomId, price],
    );
  }

  it('accepts contiguous tiers that end open-ended', async () => {
    await inTx(async (c) => {
      const { roomId } = await seedRoom(c);
      await tariff(c, roomId, [
        [0, 100],
        [100, 200],
        [200, null],
      ]);
    });
  });

  it('rejects a gap between tiers', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId } = await seedRoom(c);
        await tariff(c, roomId, [
          [0, 100],
          [150, null],
        ]);
      }),
    ).rejects.toMatchObject({ constraint: 'utility_tariffs_tiers_valid' });
  });

  it('requires a unit price for a FLAT tariff and accepts zero', async () => {
    await inTx(async (c) => {
      const { roomId } = await seedRoom(c);
      await flatTariff(c, roomId, 0);
    });
    await expect(
      inTx(async (c) => {
        const { roomId } = await seedRoom(c);
        await flatTariff(c, roomId, null);
      }),
    ).rejects.toMatchObject({
      code: '23514',
      constraint: 'utility_tariffs_flat_price',
    });
  });

  it('rejects moving the only tier of a committed tariff to a new version', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId } = await seedRoom(c);
        const old = await tariff(c, roomId, [[0, null]]);
        // Fire the deferred checks of the first transaction, then start
        // collecting events again as a later transaction would.
        await c.query('set constraints all immediate');
        await c.query('set constraints all deferred');
        const next = await one<{ id: string }>(
          c,
          `insert into utility_tariffs (room_id, kind, pricing_mode, effective_from)
           values ($1, 'ELECTRIC', 'TIERED', '2026-12-01') returning id`,
          [roomId],
        );
        await c.query(
          `update utility_tariff_tiers set tariff_id = $1 where tariff_id = $2`,
          [next.id, old],
        );
      }),
    ).rejects.toMatchObject({ constraint: 'utility_tariffs_tiers_valid' });
  });
});

describe('household and inventory', () => {
  async function boughtItem(c: Client, price: number | null) {
    const { roomId, members } = await seedRoom(c);
    await c.query(
      `insert into shopping_items (room_id, name, added_by_member_id, status,
         bought_by_member_id, bought_at, price)
       values ($1, 'Nước rửa chén', $2, 'BOUGHT', $2, now(), $3)`,
      [roomId, members[0], price],
    );
  }

  it('requires a price when a shopping item is bought and accepts zero', async () => {
    await inTx((c) => boughtItem(c, 0));
    await expect(inTx((c) => boughtItem(c, null))).rejects.toMatchObject({
      code: '23514',
      constraint: 'shopping_items_purchase',
    });
  });

  it('reorders a rotation queue inside one transaction', async () => {
    await inTx(async (c) => {
      const { roomId, members } = await seedRoom(c);
      const r = await one<{ id: string }>(
        c,
        `insert into chore_rotations (room_id, created_by_member_id, title, start_date, queue_since, due_time)
         values ($1, $2, 'Đổ rác', '2026-12-24', '2026-12-24', '20:00') returning id`,
        [roomId, members[0]],
      );
      for (const [i, member] of members.entries()) {
        await c.query(
          `insert into chore_rotation_members (rotation_id, member_id, room_id, position)
           values ($1, $2, $3, $4)`,
          [r.id, member, roomId, i + 1],
        );
      }
      await c.query(
        `update chore_rotation_members set position = case position when 1 then 2 when 2 then 1 else position end
         where rotation_id = $1`,
        [r.id],
      );
    });
  });

  it('links a stock purchase only to a shopping item for the same inventory item', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId, members } = await seedRoom(c);
        const items: string[] = [];
        for (const name of ['Giấy vệ sinh', 'Nước rửa chén']) {
          const item = await one<{ id: string }>(
            c,
            `insert into inventory_items (room_id, name, unit) values ($1, $2, 'cuộn') returning id`,
            [roomId, name],
          );
          items.push(item.id);
        }
        const shop = await one<{ id: string }>(
          c,
          `insert into shopping_items (room_id, name, origin, inventory_item_id)
           values ($1, 'Giấy vệ sinh', 'LOW_STOCK', $2) returning id`,
          [roomId, items[0]],
        );
        await c.query(
          `insert into stock_movements (room_id, item_id, member_id, shopping_item_id, delta)
           values ($1, $2, $3, $4, 10)`,
          [roomId, items[1], members[0], shop.id],
        );
      }),
    ).rejects.toMatchObject({
      code: '23503',
      constraint: 'stock_movements_purchase_fk',
    });
  });
});

describe('join requests', () => {
  it('expires 168 hours after an explicitly supplied requested_at', async () => {
    await inTx(async (c) => {
      const { roomId, members, userIds } = await seedRoom(c);
      const invite = await one<{ id: string }>(
        c,
        `insert into invites (room_id, created_by_member_id, code)
         values ($1, $2, $3) returning id`,
        [roomId, members[0], randomUUID().slice(0, 8).toUpperCase()],
      );
      const requestedAt = new Date(Date.now() - 24 * 3600 * 1000);
      const row = await one<{ requested_at: Date; expires_at: Date }>(
        c,
        `insert into join_requests (room_id, user_id, invite_id, source, requested_at)
         values ($1, $2, $3, 'CODE', $4) returning requested_at, expires_at`,
        [roomId, userIds[1], invite.id, requestedAt],
      );
      expect(row.requested_at).toEqual(requestedAt);
      expect(row.expires_at.getTime() - row.requested_at.getTime()).toBe(
        168 * 3600 * 1000,
      );
    });
  });
});

describe('timestamps', () => {
  it('keeps millisecond precision so JS Date cursors round-trip', async () => {
    await inTx(async (c) => {
      const { userIds } = await seedRoom(c, 0);
      const { created_at } = await one<{ created_at: Date }>(
        c,
        `select created_at from users where id = $1`,
        [userIds[0]],
      );
      const exact = await one<{ same: boolean }>(
        c,
        `select created_at = $2::timestamptz as same from users where id = $1`,
        [userIds[0], created_at.toISOString()],
      );
      expect(exact.same).toBe(true);
    });
  });
});

describe('audit log', () => {
  it('cannot be updated or deleted', async () => {
    await expect(
      inTx(async (c) => {
        const { roomId } = await seedRoom(c);
        const log = await one<{ id: string }>(
          c,
          `insert into audit_logs (room_id, action, entity_type, entity_id)
           values ($1, 'room.created', 'room', $1) returning id`,
          [roomId],
        );
        await c.query(
          `update audit_logs set action = 'room.deleted' where id = $1`,
          [log.id],
        );
      }),
    ).rejects.toMatchObject({ code: '23001' });
  });
});
