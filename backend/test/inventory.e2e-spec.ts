import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray } from 'drizzle-orm';
import { io, type Socket } from 'socket.io-client';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  assetLoans,
  assets,
  files,
  inventoryItems,
  invites,
  memberBalances,
  notifications,
  roomMembers,
  rooms,
  shoppingItems,
  stockMovements,
  users,
} from '../src/database/schema/index.js';
import { addDays } from '../src/modules/chores/rotation-schedule.js';
import type {
  AssetDto,
  AssetListResponseDto,
  AssetLoanDto,
  AssetLoansResponseDto,
} from '../src/modules/inventory/assets.dto.js';
import type {
  InventoryItemDto,
  InventoryListResponseDto,
  RecordMovementResponseDto,
  StockMovementPageDto,
} from '../src/modules/inventory/inventory.dto.js';
import type { LeavePreviewDto } from '../src/modules/leave/leave.dto.js';
import type {
  ShoppingItemDto,
  ShoppingListResponseDto,
} from '../src/modules/shopping/shopping.dto.js';
import { currentLocalDate } from '../src/modules/stays/stay-days.js';

try {
  process.loadEnvFile('.env');
} catch {
  // CI supplies DATABASE_URL directly.
}

const minimalPng = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

interface InventoryChangedPayload {
  roomId: string;
  itemId: string;
}

interface AssetChangedPayload {
  roomId: string;
  assetId: string;
  loanId?: string;
}

describe('Inventory, assets, and loans (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let storage: string;
  let baseUrl: string;

  const ownerUserId = randomUUID(); // An (OWNER)
  const managerUserId = randomUUID(); // Bình (MEMBER + inventory.manage)
  const memberUserId = randomUUID(); // Chi (MEMBER)
  const member2UserId = randomUUID(); // Dũng (MEMBER)
  const outsiderUserId = randomUUID(); // Em (other room)
  const mainUsers = [
    ownerUserId,
    managerUserId,
    memberUserId,
    member2UserId,
    outsiderUserId,
  ];

  // Separate fixtures for F6 leave-room integration because submitting a leave
  // request writes an append-only audit_logs row referencing the room and user.
  const leaveOwnerUserId = randomUUID();
  const leaveBorrowerUserId = randomUUID();
  const leaveUsers = [leaveOwnerUserId, leaveBorrowerUserId];

  const mainRoomIds: string[] = [];
  let roomId = '';
  let otherRoomId = '';
  let ownerMemberId = '';
  let managerMemberId = '';
  let memberMemberId = '';
  let member2MemberId = '';
  let outsiderMemberId = '';

  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const http = () => request(app.getHttpServer());
  const invPath = (suffix = '', targetRoomId = roomId) =>
    `/api/v1/rooms/${targetRoomId}/inventory${suffix}`;
  const assetsPath = (suffix = '', targetRoomId = roomId) =>
    `/api/v1/rooms/${targetRoomId}/assets${suffix}`;
  const loansPath = (suffix = '', targetRoomId = roomId) =>
    `/api/v1/rooms/${targetRoomId}/asset-loans${suffix}`;
  const shoppingPath = (suffix = '', targetRoomId = roomId) =>
    `/api/v1/rooms/${targetRoomId}/shopping-items${suffix}`;

  async function addMember(
    targetRoomId: string,
    userId: string,
    permissions: string[] = [],
  ): Promise<string> {
    const [row] = await db
      .insert(roomMembers)
      .values({ roomId: targetRoomId, userId, permissions })
      .returning({ id: roomMembers.id });
    await db
      .insert(memberBalances)
      .values({ roomId: targetRoomId, memberId: row.id });
    return row.id;
  }

  async function createRoom(creatorUserId: string, name: string) {
    const { body } = await http()
      .post('/api/v1/rooms')
      .auth(token(creatorUserId), { type: 'bearer' })
      .send({ name, maxMembers: 6 })
      .expect(201);
    const created = body as { id: string; membership: { id: string } };
    return { roomId: created.id, ownerMemberId: created.membership.id };
  }

  async function uploadPhoto(userId: string, targetRoomId: string) {
    const { body } = await http()
      .post('/api/v1/files')
      .auth(token(userId), { type: 'bearer' })
      .field('roomId', targetRoomId)
      .attach('file', minimalPng, {
        filename: 'asset.png',
        contentType: 'image/png',
      })
      .expect(201);
    return (body as { id: string }).id;
  }

  async function connectRoomSocket(
    userId: string,
    targetRoomId = roomId,
  ): Promise<Socket> {
    const socket = io(`${baseUrl}/chat`, {
      auth: { token: token(userId) },
      transports: ['websocket'],
      forceNew: true,
    });
    await new Promise<void>((resolve, reject) => {
      socket.once('connect', () => {
        socket.emit(
          'room:join',
          { roomId: targetRoomId },
          (ack: { ok?: boolean; error?: string }) => {
            if (ack?.ok) resolve();
            else reject(new Error(ack?.error ?? 'room:join failed'));
          },
        );
      });
      socket.once('connect_error', reject);
    });
    return socket;
  }

  function waitForSocketEvent<T>(
    socket: Socket,
    eventName: string,
    predicate: (payload: T) => boolean,
  ): Promise<T> {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        socket.off(eventName, handler);
        reject(new Error(`Timed out waiting for ${eventName}`));
      }, 4_000);
      const handler = (payload: T) => {
        if (!predicate(payload)) return;
        clearTimeout(timer);
        socket.off(eventName, handler);
        resolve(payload);
      };
      socket.on(eventName, handler);
    });
  }

  async function createInventoryItem(
    body: {
      name: string;
      unit: string;
      quantity: number;
      minQuantity: number;
      capacity?: number | null;
    },
    actorUserId = ownerUserId,
  ): Promise<InventoryItemDto> {
    const res = await http()
      .post(invPath())
      .auth(token(actorUserId), { type: 'bearer' })
      .send(body)
      .expect(201);
    return res.body as InventoryItemDto;
  }

  async function createAsset(
    body: {
      name: string;
      ownerMemberId?: string | null;
      photoFileId?: string | null;
      location?: string | null;
      condition?: 'GOOD' | 'WORN' | 'NEEDS_REPAIR' | 'BROKEN';
    },
    actorUserId = ownerUserId,
    targetRoomId = roomId,
  ): Promise<AssetDto> {
    const res = await http()
      .post(assetsPath('', targetRoomId))
      .auth(token(actorUserId), { type: 'bearer' })
      .send(body)
      .expect(201);
    return res.body as AssetDto;
  }

  beforeAll(async () => {
    storage = await mkdtemp(join(tmpdir(), 'rummate-inventory-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', storage);
    vi.stubEnv('JWT_ACCESS_SECRET', 'inventory-e2e-only-secret-key-1234');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    const addr = app.getHttpServer().address();
    if (!addr || typeof addr === 'string') {
      throw new Error('Unexpected server address');
    }
    baseUrl = `http://127.0.0.1:${addr.port}`;
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);

    await db.insert(users).values(
      [...mainUsers, ...leaveUsers].map((id, i) => ({
        id,
        displayName: ['An', 'Bình', 'Chi', 'Dũng', 'Em', 'Hà', 'Khánh'][i],
        email: `${id}@example.com`,
        passwordHash: 'e2e-not-a-real-hash',
      })),
    );

    const main = await createRoom(ownerUserId, 'Phòng kho đồ E2E');
    roomId = main.roomId;
    ownerMemberId = main.ownerMemberId;
    mainRoomIds.push(roomId);

    managerMemberId = await addMember(roomId, managerUserId, [
      'inventory.manage',
    ]);
    memberMemberId = await addMember(roomId, memberUserId, []);
    member2MemberId = await addMember(roomId, member2UserId, []);

    const other = await createRoom(outsiderUserId, 'Phòng ngoài E2E');
    otherRoomId = other.roomId;
    outsiderMemberId = other.ownerMemberId;
    mainRoomIds.push(otherRoomId);
  });

  afterAll(async () => {
    try {
      if (db && mainRoomIds.length > 0) {
        await db.transaction(async (tx) => {
          await tx
            .delete(stockMovements)
            .where(inArray(stockMovements.roomId, mainRoomIds));
          await tx
            .delete(shoppingItems)
            .where(inArray(shoppingItems.roomId, mainRoomIds));
          await tx
            .delete(assetLoans)
            .where(inArray(assetLoans.roomId, mainRoomIds));
          await tx.delete(assets).where(inArray(assets.roomId, mainRoomIds));
          await tx
            .delete(inventoryItems)
            .where(inArray(inventoryItems.roomId, mainRoomIds));
          await tx
            .delete(notifications)
            .where(inArray(notifications.roomId, mainRoomIds));
          await tx.delete(files).where(inArray(files.roomId, mainRoomIds));
          await tx.delete(invites).where(inArray(invites.roomId, mainRoomIds));
          await tx
            .delete(memberBalances)
            .where(inArray(memberBalances.roomId, mainRoomIds));
          await tx
            .delete(roomMembers)
            .where(inArray(roomMembers.roomId, mainRoomIds));
          await tx.delete(rooms).where(inArray(rooms.id, mainRoomIds));
          await tx.delete(users).where(inArray(users.id, mainUsers));
        });
      }
      // leaveUsers and their dedicated room stay in the disposable DB because
      // submitting a leave request inserts an append-only audit_logs row.
    } finally {
      await app?.close();
      if (storage) await rm(storage, { recursive: true, force: true });
      vi.unstubAllEnvs();
    }
  });

  it('enforces inventory.manage and membership permissions on consumables and assets', async () => {
    const seededItem = await createInventoryItem({
      name: 'Nước rửa chén quyền',
      unit: 'chai',
      quantity: 3,
      minQuantity: 1,
    });
    const seededAsset = await createAsset({
      name: 'Quạt đứng quyền',
      location: 'Phòng khách',
    });

    // Non-manager gets 403 on create/update/delete for consumables & assets.
    await http()
      .post(invPath())
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ name: 'Trái phép', unit: 'cái', quantity: 1, minQuantity: 1 })
      .expect(403);
    await http()
      .patch(invPath(`/${seededItem.id}`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ name: 'Sửa trái phép' })
      .expect(403);
    await http()
      .delete(invPath(`/${seededItem.id}`))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(403);

    await http()
      .post(assetsPath())
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ name: 'Tài sản trái phép' })
      .expect(403);
    await http()
      .patch(assetsPath(`/${seededAsset.id}`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ name: 'Sửa trái phép' })
      .expect(403);
    await http()
      .delete(assetsPath(`/${seededAsset.id}`))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(403);

    // Non-member gets 403 across inventory, assets, and loans.
    await http()
      .get(invPath())
      .auth(token(outsiderUserId), { type: 'bearer' })
      .expect(403);
    await http()
      .get(assetsPath())
      .auth(token(outsiderUserId), { type: 'bearer' })
      .expect(403);
    await http()
      .get(loansPath())
      .auth(token(outsiderUserId), { type: 'bearer' })
      .expect(403);
    await http()
      .post(invPath(`/${seededItem.id}/movements`))
      .auth(token(outsiderUserId), { type: 'bearer' })
      .send({ delta: -1 })
      .expect(403);
    await http()
      .patch(assetsPath(`/${seededAsset.id}/condition`))
      .auth(token(outsiderUserId), { type: 'bearer' })
      .send({ condition: 'WORN' })
      .expect(403);

    // Delegated inventory.manage member can create, update, and archive both.
    const delegatedItem = await createInventoryItem(
      { name: 'Túi rác ủy quyền', unit: 'cuộn', quantity: 5, minQuantity: 2 },
      managerUserId,
    );
    await http()
      .patch(invPath(`/${delegatedItem.id}`))
      .auth(token(managerUserId), { type: 'bearer' })
      .send({ name: 'Túi rác lớn' })
      .expect(200);
    await http()
      .delete(invPath(`/${delegatedItem.id}`))
      .auth(token(managerUserId), { type: 'bearer' })
      .expect(204);

    const delegatedAsset = await createAsset(
      { name: 'Nồi cơm ủy quyền' },
      managerUserId,
    );
    await http()
      .patch(assetsPath(`/${delegatedAsset.id}`))
      .auth(token(managerUserId), { type: 'bearer' })
      .send({ location: 'Kệ bếp' })
      .expect(200);
    await http()
      .delete(assetsPath(`/${delegatedAsset.id}`))
      .auth(token(managerUserId), { type: 'bearer' })
      .expect(204);

    // Clean up seeded items from list view.
    await http()
      .delete(invPath(`/${seededItem.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
    await http()
      .delete(assetsPath(`/${seededAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
  });

  it('supports consumables CRUD, low-stock-first sorting, capacity clearing, and soft-archiving', async () => {
    const plenty = await createInventoryItem({
      name: 'AAA Đầy kho',
      unit: 'chai',
      quantity: 8,
      minQuantity: 2,
      capacity: 10,
    });
    const low = await createInventoryItem({
      name: 'ZZZ Sắp hết',
      unit: 'cuộn',
      quantity: 1,
      minQuantity: 3,
      capacity: 10,
    });
    expect(plenty.fillRatio).toBeCloseTo(0.8, 5);
    expect(low.isLowStock).toBe(true);

    // List sorts low-stock first regardless of alphabetical name.
    const { body: listOwner } = await http()
      .get(invPath())
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const ownerList = listOwner as InventoryListResponseDto;
    expect(ownerList.canManage).toBe(true);
    expect(ownerList.myMemberId).toBe(ownerMemberId);
    expect(ownerList.lowStockCount).toBe(1);
    const ids = ownerList.items.map((i) => i.id);
    expect(ids.indexOf(low.id)).toBeLessThan(ids.indexOf(plenty.id));

    const { body: listMember } = await http()
      .get(invPath())
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    expect((listMember as InventoryListResponseDto).canManage).toBe(false);

    // PATCH rejects direct quantity edit with 400 (forbidNonWhitelisted).
    await http()
      .patch(invPath(`/${plenty.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ quantity: 5 })
      .expect(400);

    // PATCH clears capacity: null.
    const { body: cleared } = await http()
      .patch(invPath(`/${plenty.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ capacity: null })
      .expect(200);
    expect((cleared as InventoryItemDto).capacity).toBeNull();
    expect((cleared as InventoryItemDto).fillRatio).toBeNull();

    // DELETE soft-archives item (sets archived_at) and hides it from active list/writes.
    await http()
      .delete(invPath(`/${plenty.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
    const [archivedRow] = await db
      .select({ archivedAt: inventoryItems.archivedAt })
      .from(inventoryItems)
      .where(eq(inventoryItems.id, plenty.id));
    expect(archivedRow.archivedAt).not.toBeNull();

    const { body: afterDelete } = await http()
      .get(invPath())
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    expect(
      (afterDelete as InventoryListResponseDto).items.some(
        (i) => i.id === plenty.id,
      ),
    ).toBe(false);

    await http()
      .patch(invPath(`/${plenty.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ name: 'Không sửa được' })
      .expect(404);
    await http()
      .post(invPath(`/${plenty.id}/movements`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ delta: 1 })
      .expect(404);

    // Cleanup low item.
    await http()
      .delete(invPath(`/${low.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
  });

  it('validates stock movements, preserves exact decimal precision, handles overdraw, paginates history, and serializes concurrency', async () => {
    const decimalItem = await createInventoryItem({
      name: 'Nước giặt chính xác',
      unit: 'lít',
      quantity: 0.3,
      minQuantity: 0,
    });

    // delta = 0 -> 400
    await http()
      .post(invPath(`/${decimalItem.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: 0 })
      .expect(400);

    // 0.3 - 0.1 - 0.2 = 0 exact (no IEEE-754 drift)
    const m1 = await http()
      .post(invPath(`/${decimalItem.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: -0.1, note: 'Giặt đợt 1' })
      .expect(201);
    expect((m1.body as RecordMovementResponseDto).item.quantity).toBe(0.2);

    const m2 = await http()
      .post(invPath(`/${decimalItem.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: -0.2, note: 'Giặt đợt 2' })
      .expect(201);
    expect((m2.body as RecordMovementResponseDto).item.quantity).toBe(0);
    const [dbDecimal] = await db
      .select({ quantity: inventoryItems.quantity })
      .from(inventoryItems)
      .where(eq(inventoryItems.id, decimalItem.id));
    expect(dbDecimal.quantity).toBe('0.000');

    // Overdraw -> 409 leaving stock unchanged and writing no movement row.
    await http()
      .post(invPath(`/${decimalItem.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: 2 })
      .expect(201);
    await http()
      .post(invPath(`/${decimalItem.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: -10 })
      .expect(409);

    const [dbAfterOverdraw] = await db
      .select({ quantity: inventoryItems.quantity })
      .from(inventoryItems)
      .where(eq(inventoryItems.id, decimalItem.id));
    expect(dbAfterOverdraw.quantity).toBe('2.000');

    // Cursor pagination over the 3 movements (newest first).
    const { body: page1Raw } = await http()
      .get(invPath(`/${decimalItem.id}/movements?limit=1`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const page1 = page1Raw as StockMovementPageDto;
    expect(page1.items).toHaveLength(1);
    expect(page1.items[0].delta).toBe(2);
    expect(page1.nextCursor).toBeTruthy();

    const { body: page2Raw } = await http()
      .get(
        invPath(
          `/${decimalItem.id}/movements?limit=2&cursor=${encodeURIComponent(page1.nextCursor!)}`,
        ),
      )
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);
    const page2 = page2Raw as StockMovementPageDto;
    expect(page2.items.map((m) => m.delta)).toEqual([-0.2, -0.1]);
    expect(page2.items[0].note).toBe('Giặt đợt 2');
    expect(page2.items[0].member.id).toBe(memberMemberId);
    expect(page2.nextCursor).toBeNull();

    // Concurrency: 10 simultaneous movements (5 x -1 and 5 x +2) from 10 => 15 exact.
    const concurrentItem = await createInventoryItem({
      name: 'Nước suối song song',
      unit: 'bình',
      quantity: 10,
      minQuantity: 0,
    });
    const deltas = [-1, 2, -1, 2, -1, 2, -1, 2, -1, 2];
    const results = await Promise.all(
      deltas.map((delta, i) =>
        http()
          .post(invPath(`/${concurrentItem.id}/movements`))
          .auth(token(i % 2 === 0 ? memberUserId : managerUserId), {
            type: 'bearer',
          })
          .send({ delta }),
      ),
    );
    expect(results.every((r) => r.status === 201)).toBe(true);

    const [finalRow] = await db
      .select({ quantity: inventoryItems.quantity })
      .from(inventoryItems)
      .where(eq(inventoryItems.id, concurrentItem.id));
    expect(finalRow.quantity).toBe('15.000');

    const movementRows = await db
      .select({ id: stockMovements.id })
      .from(stockMovements)
      .where(eq(stockMovements.itemId, concurrentItem.id));
    expect(movementRows).toHaveLength(10);

    await http()
      .delete(invPath(`/${decimalItem.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
    await http()
      .delete(invPath(`/${concurrentItem.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
  });

  it('deduplicates LOW_STOCK shopping items and notifications across movement, create, and patch', async () => {
    // 1. Movement dropping below minQuantity creates 1 LOW_STOCK item and notifies owner + manager (not actor).
    const paper = await createInventoryItem({
      name: 'Giấy vệ sinh E2E',
      unit: 'cuộn',
      quantity: 4,
      minQuantity: 3,
      capacity: 10,
    });

    const dropRes = await http()
      .post(invPath(`/${paper.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: -2, note: 'Thay WC' })
      .expect(201);
    expect((dropRes.body as RecordMovementResponseDto).shoppingItemCreated).toBe(
      true,
    );

    const openForPaper = await db
      .select()
      .from(shoppingItems)
      .where(
        and(
          eq(shoppingItems.roomId, roomId),
          eq(shoppingItems.inventoryItemId, paper.id),
        ),
      );
    expect(openForPaper).toHaveLength(1);
    expect(openForPaper[0].origin).toBe('LOW_STOCK');
    expect(openForPaper[0].addedByMemberId).toBeNull();
    expect(openForPaper[0].status).toBe('NEEDED');

    const notifsForPaper = (
      await db
        .select()
        .from(notifications)
        .where(
          and(
            eq(notifications.roomId, roomId),
            eq(notifications.type, 'inventory.low_stock'),
          ),
        )
    ).filter(
      (n) =>
        (n.payload as Record<string, string>).inventoryItemId === paper.id,
    );
    expect(notifsForPaper.map((n) => n.userId).sort()).toEqual(
      [ownerUserId, managerUserId].sort(),
    );
    const notifBody = String(
      (notifsForPaper[0].payload as Record<string, unknown>).body,
    );
    expect(notifBody).toContain('2/10');
    expect(notifBody).toContain('3');

    // Using stock again while still < minQuantity creates NO 2nd item and NO 2nd notification.
    const secondDrop = await http()
      .post(invPath(`/${paper.id}/movements`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ delta: -1 })
      .expect(201);
    expect(
      (secondDrop.body as RecordMovementResponseDto).shoppingItemCreated,
    ).toBe(false);

    const stillOne = await db
      .select({ id: shoppingItems.id })
      .from(shoppingItems)
      .where(
        and(
          eq(shoppingItems.roomId, roomId),
          eq(shoppingItems.inventoryItemId, paper.id),
        ),
      );
    expect(stillOne).toHaveLength(1);

    const paperNotifsAfter = (
      await db
        .select()
        .from(notifications)
        .where(
          and(
            eq(notifications.roomId, roomId),
            eq(notifications.type, 'inventory.low_stock'),
          ),
        )
    ).filter(
      (n) =>
        (n.payload as Record<string, string>).inventoryItemId === paper.id,
    );
    expect(paperNotifsAfter).toHaveLength(2);

    // 2. Creating an item already < minQuantity auto-creates 1 LOW_STOCK shopping item.
    const createdLow = await createInventoryItem({
      name: 'Bột giặt tạo thấp',
      unit: 'gói',
      quantity: 1,
      minQuantity: 2,
    });
    const createdShopping = await db
      .select()
      .from(shoppingItems)
      .where(eq(shoppingItems.inventoryItemId, createdLow.id));
    expect(createdShopping).toHaveLength(1);
    expect(createdShopping[0].origin).toBe('LOW_STOCK');

    // 3. Patching minQuantity > quantity auto-creates 1 LOW_STOCK shopping item.
    const raised = await createInventoryItem({
      name: 'Xà phòng tăng ngưỡng',
      unit: 'bánh',
      quantity: 2,
      minQuantity: 1,
    });
    await http()
      .patch(invPath(`/${raised.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ minQuantity: 5 })
      .expect(200);
    const raisedShopping = await db
      .select()
      .from(shoppingItems)
      .where(eq(shoppingItems.inventoryItemId, raised.id));
    expect(raisedShopping).toHaveLength(1);
    expect(raisedShopping[0].origin).toBe('LOW_STOCK');

    // Clean up items.
    for (const id of [paper.id, createdLow.id, raised.id]) {
      await http()
        .delete(invPath(`/${id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
    }
  });

  it('replenishes stock atomically on shopping bought, guards concurrency/archived items, and emits inventory:changed', async () => {
    const socket = await connectRoomSocket(ownerUserId);
    try {
      // Manual item rejects quantity with 400.
      const { body: manualCreated } = await http()
        .post(shoppingPath())
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ name: 'Chổi quét nhà thủ công' })
        .expect(201);
      const manualId = (manualCreated as ShoppingItemDto).id;

      await http()
        .post(shoppingPath(`/${manualId}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 40_000, quantity: 1 })
        .expect(400);

      // Active LOW_STOCK item: missing quantity -> 400, valid quantity -> 200 + movement + socket event.
      const soap = await createInventoryItem({
        name: 'Nước rửa tay bổ sung',
        unit: 'chai',
        quantity: 1,
        minQuantity: 3,
        capacity: 6,
      });
      const [soapShopping] = await db
        .select()
        .from(shoppingItems)
        .where(eq(shoppingItems.inventoryItemId, soap.id));

      // Verify shopping list exposes live inventory metadata.
      const { body: shopListRaw } = await http()
        .get(shoppingPath('?status=NEEDED'))
        .auth(token(memberUserId), { type: 'bearer' })
        .expect(200);
      const listedSoap = (shopListRaw as ShoppingListResponseDto).items.find(
        (i) => i.id === soapShopping.id,
      );
      expect(listedSoap?.inventory).toEqual({
        itemId: soap.id,
        unit: 'chai',
        quantity: 1,
        minQuantity: 3,
        capacity: 6,
        archived: false,
      });

      await http()
        .post(shoppingPath(`/${soapShopping.id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 65_000 })
        .expect(400);

      const invChangedPromise = waitForSocketEvent<InventoryChangedPayload>(
        socket,
        'inventory:changed',
        (payload) => payload.roomId === roomId && payload.itemId === soap.id,
      );

      const { body: boughtRaw } = await http()
        .post(shoppingPath(`/${soapShopping.id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 65_000, quantity: 5 })
        .expect(200);
      expect((boughtRaw as ShoppingItemDto).status).toBe('BOUGHT');
      expect((boughtRaw as ShoppingItemDto).inventory?.quantity).toBe(6);

      const eventPayload = await invChangedPromise;
      expect(eventPayload).toEqual({ roomId, itemId: soap.id });

      const soapMovements = await db
        .select()
        .from(stockMovements)
        .where(eq(stockMovements.shoppingItemId, soapShopping.id));
      expect(soapMovements).toHaveLength(1);
      expect(soapMovements[0].delta).toBe('5.000');
      expect(soapMovements[0].itemId).toBe(soap.id);

      // Sequential double bought -> 409 and stock unchanged.
      await http()
        .post(shoppingPath(`/${soapShopping.id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 65_000, quantity: 5 })
        .expect(409);
      const [soapRow] = await db
        .select({ quantity: inventoryItems.quantity })
        .from(inventoryItems)
        .where(eq(inventoryItems.id, soap.id));
      expect(soapRow.quantity).toBe('6.000');

      // Concurrent double bought -> exactly one 200 and one 409, stock added once.
      const tissue = await createInventoryItem({
        name: 'Khăn giấy song song',
        unit: 'hộp',
        quantity: 1,
        minQuantity: 2,
      });
      const [tissueShopping] = await db
        .select()
        .from(shoppingItems)
        .where(eq(shoppingItems.inventoryItemId, tissue.id));

      const [buy1, buy2] = await Promise.all([
        http()
          .post(shoppingPath(`/${tissueShopping.id}/bought`))
          .auth(token(memberUserId), { type: 'bearer' })
          .send({ price: 50_000, quantity: 3 }),
        http()
          .post(shoppingPath(`/${tissueShopping.id}/bought`))
          .auth(token(managerUserId), { type: 'bearer' })
          .send({ price: 50_000, quantity: 3 }),
      ]);
      expect([buy1.status, buy2.status].sort((a, b) => a - b)).toEqual([
        200, 409,
      ]);
      const [tissueRow] = await db
        .select({ quantity: inventoryItems.quantity })
        .from(inventoryItems)
        .where(eq(inventoryItems.id, tissue.id));
      expect(tissueRow.quantity).toBe('4.000');
      const tissueMoves = await db
        .select()
        .from(stockMovements)
        .where(eq(stockMovements.shoppingItemId, tissueShopping.id));
      expect(tissueMoves).toHaveLength(1);

      // Buying too little lists the item again; buying enough does not.
      const sponge = await createInventoryItem({
        name: 'Miếng rửa chén mua thiếu',
        unit: 'miếng',
        quantity: 0,
        minQuantity: 3,
      });
      const spongeRows = () =>
        db
          .select()
          .from(shoppingItems)
          .where(eq(shoppingItems.inventoryItemId, sponge.id));
      const [firstSponge] = await spongeRows();
      await http()
        .post(shoppingPath(`/${firstSponge.id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 5_000, quantity: 1 })
        .expect(200);
      const openSponges = (await spongeRows()).filter(
        (row) => row.status !== 'BOUGHT',
      );
      expect(openSponges).toHaveLength(1);
      expect(openSponges[0]).toMatchObject({
        origin: 'LOW_STOCK',
        status: 'NEEDED',
      });
      const spongeNotifs = (
        await db
          .select()
          .from(notifications)
          .where(eq(notifications.type, 'inventory.low_stock'))
      ).filter(
        (n) =>
          (n.payload as Record<string, string>).shoppingItemId ===
          openSponges[0].id,
      );
      expect(spongeNotifs.map((n) => n.userId).sort()).toEqual(
        [ownerUserId, managerUserId].sort(),
      );

      await http()
        .post(shoppingPath(`/${openSponges[0].id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 10_000, quantity: 2 })
        .expect(200);
      expect((await spongeRows()).map((row) => row.status)).toEqual([
        'BOUGHT',
        'BOUGHT',
      ]);

      // Archived inventory item's open LOW_STOCK shopping item marks bought without quantity and inserts no movement.
      const oldItem = await createInventoryItem({
        name: 'Món đã lưu trữ',
        unit: 'cái',
        quantity: 0,
        minQuantity: 1,
      });
      const [oldShopping] = await db
        .select()
        .from(shoppingItems)
        .where(eq(shoppingItems.inventoryItemId, oldItem.id));
      await http()
        .delete(invPath(`/${oldItem.id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);

      const { body: archivedBought } = await http()
        .post(shoppingPath(`/${oldShopping.id}/bought`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ price: 10_000 })
        .expect(200);
      expect((archivedBought as ShoppingItemDto).status).toBe('BOUGHT');
      expect((archivedBought as ShoppingItemDto).inventory?.archived).toBe(
        true,
      );
      const oldMoves = await db
        .select()
        .from(stockMovements)
        .where(eq(stockMovements.shoppingItemId, oldShopping.id));
      expect(oldMoves).toHaveLength(0);

      for (const id of [soap.id, tissue.id, sponge.id]) {
        await http()
          .delete(invPath(`/${id}`))
          .auth(token(ownerUserId), { type: 'bearer' })
          .expect(204);
      }
      await http()
        .delete(shoppingPath(`/${manualId}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
    } finally {
      socket.disconnect();
    }
  });

  it('supports assets CRUD, photos, filters, condition edits, owner-change rules, and archive guards', async () => {
    const roomPhotoId = await uploadPhoto(ownerUserId, roomId);
    const foreignPhotoId = await uploadPhoto(outsiderUserId, otherRoomId);

    // Foreign photo and foreign/inactive owner -> 422
    await http()
      .post(assetsPath())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ name: 'Ảnh phòng khác', photoFileId: foreignPhotoId })
      .expect(422);
    await http()
      .post(assetsPath())
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ name: 'Chủ phòng khác', ownerMemberId: outsiderMemberId })
      .expect(422);

    // Shared and personal assets with uploaded room photo.
    const shared = await createAsset({
      name: 'Máy giặt chung',
      ownerMemberId: null,
      photoFileId: roomPhotoId,
      location: 'Ban công',
      condition: 'GOOD',
    });
    expect(shared.owner).toBeNull();
    expect(shared.photoUrl).toContain(`/api/v1/files/${roomPhotoId}/content`);

    const worn = await createAsset({
      name: 'Quạt cũ',
      ownerMemberId: memberMemberId,
      condition: 'WORN',
    });
    const needsRepair = await createAsset({
      name: 'Ổ cắm hỏng nhẹ',
      ownerMemberId: ownerMemberId,
      condition: 'NEEDS_REPAIR',
    });
    const broken = await createAsset({
      name: 'Ấm siêu tốc hỏng',
      ownerMemberId: null,
      condition: 'BROKEN',
    });

    // Filters: owner=shared, owner=me, condition=REPAIR, condition=WORN
    const { body: sharedList } = await http()
      .get(assetsPath('?owner=shared'))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    const sharedIds = (sharedList as AssetListResponseDto).items.map(
      (a) => a.id,
    );
    expect(sharedIds).toContain(shared.id);
    expect(sharedIds).toContain(broken.id);
    expect(sharedIds).not.toContain(worn.id);

    const { body: myList } = await http()
      .get(assetsPath('?owner=me'))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    expect((myList as AssetListResponseDto).items.map((a) => a.id)).toEqual([
      worn.id,
    ]);

    const { body: repairList } = await http()
      .get(assetsPath('?condition=REPAIR'))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    const repairIds = (repairList as AssetListResponseDto).items.map(
      (a) => a.id,
    );
    expect(repairIds).toContain(needsRepair.id);
    expect(repairIds).toContain(broken.id);
    expect(repairIds).not.toContain(shared.id);
    expect(repairIds).not.toContain(worn.id);

    const { body: wornList } = await http()
      .get(assetsPath('?condition=WORN'))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    expect((wornList as AssetListResponseDto).items.map((a) => a.id)).toEqual([
      worn.id,
    ]);

    // Any active member can update condition.
    const { body: patchedCondition } = await http()
      .patch(assetsPath(`/${shared.id}/condition`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ condition: 'WORN' })
      .expect(200);
    expect((patchedCondition as AssetDto).condition).toBe('WORN');

    // Reassigning owner while borrower has PENDING loan auto-declines that request.
    const tomorrow = addDays(currentLocalDate(), 1);
    const { body: pendingForOwner } = await http()
      .post(assetsPath(`/${needsRepair.id}/loans`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ dueOn: tomorrow })
      .expect(201);
    const pendingId = (pendingForOwner as AssetLoanDto).id;

    await http()
      .patch(assetsPath(`/${needsRepair.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ ownerMemberId: memberMemberId })
      .expect(200);
    const [declinedRow] = await db
      .select({ status: assetLoans.status })
      .from(assetLoans)
      .where(eq(assetLoans.id, pendingId));
    expect(declinedRow.status).toBe('DECLINED');
    const autoDeclineNotices = async (loanId: string) =>
      (
        await db
          .select()
          .from(notifications)
          .where(eq(notifications.type, 'asset.loan_declined'))
      )
        .filter((n) => (n.payload as Record<string, string>).loanId === loanId)
        .map((n) => n.userId);
    expect(await autoDeclineNotices(pendingId)).toEqual([memberUserId]);

    // Deleting an asset that only has a PENDING loan succeeds (204) and auto-declines it.
    const pendingAsset = await createAsset({
      name: 'Bàn gấp sắp xóa',
      ownerMemberId: ownerMemberId,
    });
    const { body: pendingOnlyLoan } = await http()
      .post(assetsPath(`/${pendingAsset.id}/loans`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ dueOn: tomorrow })
      .expect(201);
    await http()
      .delete(assetsPath(`/${pendingAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(204);
    const [autoDeclined] = await db
      .select({ status: assetLoans.status })
      .from(assetLoans)
      .where(eq(assetLoans.id, (pendingOnlyLoan as AssetLoanDto).id));
    expect(autoDeclined.status).toBe('DECLINED');
    expect(
      await autoDeclineNotices((pendingOnlyLoan as AssetLoanDto).id),
    ).toEqual([memberUserId]);

    // Owner change & DELETE rejected with 409 while BORROWED or RETURN_PENDING.
    const activeAsset = await createAsset({
      name: 'Máy ảnh đang mượn',
      ownerMemberId: ownerMemberId,
    });
    const { body: reqLoan } = await http()
      .post(assetsPath(`/${activeAsset.id}/loans`))
      .auth(token(memberUserId), { type: 'bearer' })
      .send({ dueOn: tomorrow })
      .expect(201);
    const activeLoanId = (reqLoan as AssetLoanDto).id;
    await http()
      .post(loansPath(`/${activeLoanId}/approve`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);

    await http()
      .patch(assetsPath(`/${activeAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ ownerMemberId: managerMemberId })
      .expect(409);
    await http()
      .delete(assetsPath(`/${activeAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(409);

    await http()
      .post(loansPath(`/${activeLoanId}/return`))
      .auth(token(memberUserId), { type: 'bearer' })
      .expect(200);
    await http()
      .patch(assetsPath(`/${activeAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .send({ ownerMemberId: managerMemberId })
      .expect(409);
    await http()
      .delete(assetsPath(`/${activeAsset.id}`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(409);

    await http()
      .post(loansPath(`/${activeLoanId}/confirm-return`))
      .auth(token(ownerUserId), { type: 'bearer' })
      .expect(200);

    for (const id of [shared.id, worn.id, needsRepair.id, broken.id, activeAsset.id]) {
      await http()
        .delete(assetsPath(`/${id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
    }
  });

  it('enforces loan lifecycle, concurrent approvals, wrong actors, notifications, edge dates, and asset:changed socket events', async () => {
    const socket = await connectRoomSocket(ownerUserId);
    try {
      const today = currentLocalDate();
      const yesterday = addDays(today, -1);
      const tomorrow = addDays(today, 1);

      const personalAsset = await createAsset({
        name: 'Bàn ủi cá nhân',
        ownerMemberId: ownerMemberId,
      });

      // Borrowing own personal asset -> 422; past dueOn -> 400.
      await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(422);
      await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ dueOn: yesterday })
        .expect(400);

      // Two pending requests -> Promise.all approving both yields one 200 and one 409.
      const requestedEvent = waitForSocketEvent<AssetChangedPayload>(
        socket,
        'asset:changed',
        (payload) =>
          payload.roomId === roomId && payload.assetId === personalAsset.id,
      );
      const { body: loanB } = await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(201);
      const loanBId = (loanB as AssetLoanDto).id;
      await requestedEvent;

      const { body: loanC } = await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(member2UserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(201);
      const loanCId = (loanC as AssetLoanDto).id;

      // Verify GET /asset-loans lists pendingApproval for owner.
      const { body: ownerLoansBefore } = await http()
        .get(loansPath())
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(200);
      expect(
        (ownerLoansBefore as AssetLoansResponseDto).pendingApproval.map(
          (l) => l.id,
        ),
      ).toEqual(expect.arrayContaining([loanBId, loanCId]));

      // Wrong actor trying approve / decline -> 403.
      await http()
        .post(loansPath(`/${loanBId}/approve`))
        .auth(token(member2UserId), { type: 'bearer' })
        .expect(403);
      await http()
        .post(loansPath(`/${loanBId}/decline`))
        .auth(token(memberUserId), { type: 'bearer' })
        .expect(403);

      const [resB, resC] = await Promise.all([
        http()
          .post(loansPath(`/${loanBId}/approve`))
          .auth(token(ownerUserId), { type: 'bearer' }),
        http()
          .post(loansPath(`/${loanCId}/approve`))
          .auth(token(ownerUserId), { type: 'bearer' }),
      ]);
      expect([resB.status, resC.status].sort((a, b) => a - b)).toEqual([
        200, 409,
      ]);

      const winnerLoanId = resB.status === 200 ? loanBId : loanCId;
      const loserLoanId = resB.status === 200 ? loanCId : loanBId;
      const winnerUserId = resB.status === 200 ? memberUserId : member2UserId;
      const otherMemberUserId =
        resB.status === 200 ? member2UserId : memberUserId;

      // Approving the loser sequentially also returns 409.
      await http()
        .post(loansPath(`/${loserLoanId}/approve`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(409);

      // Decline the loser to exercise asset.loan_declined notification.
      await http()
        .post(loansPath(`/${loserLoanId}/decline`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(200);

      // Wrong actors on return (non-borrower) and confirm-return (borrower / non-owner) -> 403.
      await http()
        .post(loansPath(`/${winnerLoanId}/return`))
        .auth(token(otherMemberUserId), { type: 'bearer' })
        .expect(403);

      // Rapid return -> confirm-return satisfies asset_loans_chronology.
      await http()
        .post(loansPath(`/${winnerLoanId}/return`))
        .auth(token(winnerUserId), { type: 'bearer' })
        .expect(200);
      await http()
        .post(loansPath(`/${winnerLoanId}/confirm-return`))
        .auth(token(winnerUserId), { type: 'bearer' })
        .expect(403);
      await http()
        .post(loansPath(`/${winnerLoanId}/confirm-return`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(200);

      // All 5 asset loan notification types were created.
      const assetNotifs = await db
        .select({ type: notifications.type })
        .from(notifications)
        .where(eq(notifications.roomId, roomId));
      const notifTypes = new Set(assetNotifs.map((n) => n.type));
      expect(notifTypes.has('asset.loan_requested')).toBe(true);
      expect(notifTypes.has('asset.loan_approved')).toBe(true);
      expect(notifTypes.has('asset.loan_declined')).toBe(true);
      expect(notifTypes.has('asset.return_requested')).toBe(true);
      expect(notifTypes.has('asset.return_confirmed')).toBe(true);

      // Shared asset borrowed and approved by owner/inventory.manage succeeds.
      const sharedAsset = await createAsset({
        name: 'Khoan cầm tay chung',
        ownerMemberId: null,
      });
      const { body: sharedLoan } = await http()
        .post(assetsPath(`/${sharedAsset.id}/loans`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(201);
      const sharedLoanId = (sharedLoan as AssetLoanDto).id;
      await http()
        .post(loansPath(`/${sharedLoanId}/approve`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(200);
      await http()
        .post(loansPath(`/${sharedLoanId}/return`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(200);
      await http()
        .post(loansPath(`/${sharedLoanId}/confirm-return`))
        .auth(token(managerUserId), { type: 'bearer' })
        .expect(200);

      // Approving a loan whose dueOn is in the past returns 422.
      const { body: pastDueLoan } = await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(memberUserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(201);
      await db
        .update(assetLoans)
        .set({ dueOn: yesterday })
        .where(eq(assetLoans.id, (pastDueLoan as AssetLoanDto).id));
      await http()
        .post(loansPath(`/${(pastDueLoan as AssetLoanDto).id}/approve`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(422);

      // Approving a loan when the borrower has departed returns 409.
      const { body: departedLoan } = await http()
        .post(assetsPath(`/${personalAsset.id}/loans`))
        .auth(token(member2UserId), { type: 'bearer' })
        .send({ dueOn: tomorrow })
        .expect(201);
      await db
        .update(roomMembers)
        .set({ status: 'LEFT', leftAt: new Date() })
        .where(eq(roomMembers.id, member2MemberId));
      await http()
        .post(loansPath(`/${(departedLoan as AssetLoanDto).id}/approve`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(409);

      // Restore member2 status for clean state.
      await db
        .update(roomMembers)
        .set({ status: 'ACTIVE', leftAt: null })
        .where(eq(roomMembers.id, member2MemberId));

      await http()
        .delete(assetsPath(`/${personalAsset.id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
      await http()
        .delete(assetsPath(`/${sharedAsset.id}`))
        .auth(token(ownerUserId), { type: 'bearer' })
        .expect(204);
    } finally {
      socket.disconnect();
    }
  });

  it('blocks F6 leave requests for both borrower and owner during BORROWED and RETURN_PENDING, and unblocks after confirm-return', async () => {
    const leaveRoom = await createRoom(
      leaveOwnerUserId,
      'Phòng kiểm tra rời phòng F24',
    );
    const leaveBorrowerMemberId = await addMember(
      leaveRoom.roomId,
      leaveBorrowerUserId,
      [],
    );

    const dryer = await createAsset(
      {
        name: 'Máy sấy tóc rời phòng',
        ownerMemberId: leaveRoom.ownerMemberId,
      },
      leaveOwnerUserId,
      leaveRoom.roomId,
    );

    const { body: loanRaw } = await http()
      .post(assetsPath(`/${dryer.id}/loans`, leaveRoom.roomId))
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .send({ dueOn: addDays(currentLocalDate(), 2) })
      .expect(201);
    const loanId = (loanRaw as AssetLoanDto).id;
    await http()
      .post(loansPath(`/${loanId}/approve`, leaveRoom.roomId))
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .expect(200);

    // BORROWED: both borrower and owner blocked with 409 and preview lists open loans.
    const { body: borrowerPreview1 } = await http()
      .get(`/api/v1/rooms/${leaveRoom.roomId}/leave/preview`)
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .expect(200);
    expect(borrowerPreview1 as LeavePreviewDto).toMatchObject({
      blockers: ['LOANS'],
      loans: [{ loanId, assetName: 'Máy sấy tóc rời phòng', borrowed: true }],
    });

    const { body: ownerPreview1 } = await http()
      .get(`/api/v1/rooms/${leaveRoom.roomId}/leave/preview`)
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .expect(200);
    expect(ownerPreview1 as LeavePreviewDto).toMatchObject({
      blockers: ['LOANS'],
      loans: [{ loanId, assetName: 'Máy sấy tóc rời phòng', borrowed: false }],
    });

    await http()
      .post(`/api/v1/rooms/${leaveRoom.roomId}/leave-requests`)
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .send({})
      .expect(409);
    await http()
      .post(`/api/v1/rooms/${leaveRoom.roomId}/leave-requests`)
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .send({ successorMemberId: leaveBorrowerMemberId })
      .expect(409);

    // RETURN_PENDING: still blocked for both borrower and owner.
    await http()
      .post(loansPath(`/${loanId}/return`, leaveRoom.roomId))
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .expect(200);

    const { body: borrowerPreview2 } = await http()
      .get(`/api/v1/rooms/${leaveRoom.roomId}/leave/preview`)
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .expect(200);
    expect((borrowerPreview2 as LeavePreviewDto).blockers).toContain('LOANS');
    expect((borrowerPreview2 as LeavePreviewDto).loans).toHaveLength(1);

    const { body: ownerPreview2 } = await http()
      .get(`/api/v1/rooms/${leaveRoom.roomId}/leave/preview`)
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .expect(200);
    expect((ownerPreview2 as LeavePreviewDto).blockers).toContain('LOANS');
    expect((ownerPreview2 as LeavePreviewDto).loans).toHaveLength(1);

    await http()
      .post(`/api/v1/rooms/${leaveRoom.roomId}/leave-requests`)
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .send({})
      .expect(409);
    await http()
      .post(`/api/v1/rooms/${leaveRoom.roomId}/leave-requests`)
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .send({ successorMemberId: leaveBorrowerMemberId })
      .expect(409);

    // After confirm-return, borrower can submit leave request (201).
    await http()
      .post(loansPath(`/${loanId}/confirm-return`, leaveRoom.roomId))
      .auth(token(leaveOwnerUserId), { type: 'bearer' })
      .expect(200);

    await http()
      .post(`/api/v1/rooms/${leaveRoom.roomId}/leave-requests`)
      .auth(token(leaveBorrowerUserId), { type: 'bearer' })
      .send({ note: 'Đã trả xong đồ' })
      .expect(201);
  });
});
