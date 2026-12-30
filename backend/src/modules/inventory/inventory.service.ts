import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, isNull, sql } from 'drizzle-orm';
import type { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  inventoryItems,
  roomMembers,
  rooms,
  shoppingItems,
  stockMovements,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  CreateInventoryItemDto,
  CreateStockMovementDto,
  InventoryItemDto,
  InventoryListResponseDto,
  RecordMovementResponseDto,
  StockMovementDto,
  StockMovementPageDto,
  UpdateInventoryItemDto,
} from './inventory.dto.js';
import {
  applyStockDelta,
  computeFillRatio,
  formatLowStockBody,
  formatNumeric,
  fromMillis,
  hasInventoryManagePermission,
  isLowStock,
  toMillis,
} from './inventory.rules.js';

const createdAtText = sql<string>`to_char(${stockMovements.createdAt} AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

@Injectable()
export class InventoryService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(actor: RoomMembership): Promise<InventoryListResponseDto> {
    const rows = await this.db
      .select()
      .from(inventoryItems)
      .where(
        and(
          eq(inventoryItems.roomId, actor.roomId),
          isNull(inventoryItems.archivedAt),
        ),
      )
      .orderBy(
        sql`CASE WHEN ${inventoryItems.quantity} < ${inventoryItems.minQuantity} THEN 0 ELSE 1 END`,
        asc(inventoryItems.name),
        asc(inventoryItems.id),
      );

    const items = rows.map((row) => this.toItemDto(row));
    return {
      items,
      lowStockCount: items.filter((item) => item.isLowStock).length,
      canManage: hasInventoryManagePermission(actor),
      myMemberId: actor.id,
    };
  }

  async create(
    actor: RoomMembership,
    dto: CreateInventoryItemDto,
  ): Promise<InventoryItemDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const [created] = await tx
          .insert(inventoryItems)
          .values({
            roomId: current.roomId,
            name: dto.name,
            unit: dto.unit,
            quantity: formatNumeric(toMillis(dto.quantity)),
            minQuantity: formatNumeric(toMillis(dto.minQuantity)),
            capacity:
              dto.capacity != null
                ? formatNumeric(toMillis(dto.capacity))
                : null,
          })
          .returning();

        const shoppingItemId = await this.ensureLowStockShoppingItem(
          tx,
          current.roomId,
          created,
        );
        return { item: this.toItemDto(created), shoppingItemId };
      },
      true,
    );

    await this.publishItemChanged(actor, result.item, result.shoppingItemId);
    return result.item;
  }

  async update(
    actor: RoomMembership,
    id: string,
    dto: UpdateInventoryItemDto,
  ): Promise<InventoryItemDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveItem(tx, current.roomId, id);
        const patch: Partial<typeof inventoryItems.$inferInsert> = {};
        if (dto.name !== undefined) {
          patch.name = dto.name;
        }
        if (dto.unit !== undefined) {
          patch.unit = dto.unit;
        }
        if (dto.minQuantity !== undefined) {
          patch.minQuantity = formatNumeric(toMillis(dto.minQuantity));
        }
        if (dto.capacity !== undefined) {
          patch.capacity =
            dto.capacity === null
              ? null
              : formatNumeric(toMillis(dto.capacity));
        }

        const updated =
          Object.keys(patch).length > 0
            ? (
                await tx
                  .update(inventoryItems)
                  .set(patch)
                  .where(eq(inventoryItems.id, existing.id))
                  .returning()
              )[0]
            : existing;

        const shoppingItemId = await this.ensureLowStockShoppingItem(
          tx,
          current.roomId,
          updated,
        );
        return { item: this.toItemDto(updated), shoppingItemId };
      },
      true,
    );

    await this.publishItemChanged(actor, result.item, result.shoppingItemId);
    return result.item;
  }

  async remove(actor: RoomMembership, id: string): Promise<void> {
    await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveItem(tx, current.roomId, id);
        await tx
          .update(inventoryItems)
          .set({ archivedAt: sql`clock_timestamp()` })
          .where(eq(inventoryItems.id, existing.id));
      },
      true,
    );

    this.events.publish('inventory:changed', {
      roomId: actor.roomId,
      itemId: id,
    });
  }

  async listMovements(
    actor: RoomMembership,
    id: string,
    query: CursorPageQueryDto,
  ): Promise<StockMovementPageDto> {
    const [exists] = await this.db
      .select({ id: inventoryItems.id })
      .from(inventoryItems)
      .where(
        and(eq(inventoryItems.roomId, actor.roomId), eq(inventoryItems.id, id)),
      );
    if (!exists) {
      throw new NotFoundException('Inventory item not found');
    }

    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const rows = await this.db
      .select({
        id: stockMovements.id,
        itemId: stockMovements.itemId,
        delta: stockMovements.delta,
        note: stockMovements.note,
        shoppingItemId: stockMovements.shoppingItemId,
        createdAt: stockMovements.createdAt,
        createdAtText,
        memberId: roomMembers.id,
        memberName: users.displayName,
        memberAvatarFileId: users.avatarFileId,
        memberAvatarUrl: users.avatarUrl,
      })
      .from(stockMovements)
      .innerJoin(roomMembers, eq(roomMembers.id, stockMovements.memberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(stockMovements.roomId, actor.roomId),
          eq(stockMovements.itemId, id),
          cursor
            ? sql`(${stockMovements.createdAt}, ${stockMovements.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(stockMovements.createdAt), desc(stockMovements.id))
      .limit(query.limit + 1);

    const hasMore = rows.length > query.limit;
    const pageRows = hasMore ? rows.slice(0, query.limit) : rows;
    const last = pageRows.at(-1);

    return {
      items: pageRows.map((row) => ({
        id: row.id,
        itemId: row.itemId,
        delta: fromMillis(toMillis(row.delta)),
        note: row.note,
        shoppingItemId: row.shoppingItemId,
        member: {
          id: row.memberId,
          name: row.memberName,
          avatarUrl: this.fileUrls.resolveAvatarUrl(
            row.memberAvatarFileId,
            row.memberAvatarUrl,
          ),
        },
        createdAt: row.createdAt.toISOString(),
      })),
      nextCursor:
        hasMore && last
          ? encodeCursor({ createdAt: last.createdAtText, id: last.id })
          : null,
    };
  }

  async recordMovement(
    actor: RoomMembership,
    id: string,
    dto: CreateStockMovementDto,
  ): Promise<RecordMovementResponseDto> {
    const deltaMillis = toMillis(dto.delta);
    if (deltaMillis === 0n) {
      throw new BadRequestException('Stock delta must not be zero');
    }

    const result = await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveItem(tx, current.roomId, id);
        const applied = applyStockDelta(existing.quantity, dto.delta);
        if (!applied.ok) {
          if (toMillis(existing.quantity) + deltaMillis < 0n) {
            throw new ConflictException('Not enough stock available');
          }
          throw new ConflictException('Stock quantity exceeds maximum limit');
        }

        const [updated] = await tx
          .update(inventoryItems)
          .set({ quantity: applied.nextNumeric })
          .where(eq(inventoryItems.id, existing.id))
          .returning();

        const [movement] = await tx
          .insert(stockMovements)
          .values({
            roomId: current.roomId,
            itemId: existing.id,
            memberId: current.id,
            delta: formatNumeric(deltaMillis),
            note: dto.note ?? null,
          })
          .returning();

        const [actorUser] = await tx
          .select({
            displayName: users.displayName,
            avatarFileId: users.avatarFileId,
            avatarUrl: users.avatarUrl,
          })
          .from(users)
          .where(eq(users.id, current.userId));

        const shoppingItemId = await this.ensureLowStockShoppingItem(
          tx,
          current.roomId,
          updated,
        );

        const movementDto: StockMovementDto = {
          id: movement.id,
          itemId: movement.itemId,
          delta: fromMillis(toMillis(movement.delta)),
          note: movement.note,
          shoppingItemId: movement.shoppingItemId,
          member: {
            id: current.id,
            name: actorUser?.displayName ?? '',
            avatarUrl: this.fileUrls.resolveAvatarUrl(
              actorUser?.avatarFileId ?? null,
              actorUser?.avatarUrl ?? null,
            ),
          },
          createdAt: movement.createdAt.toISOString(),
        };

        return {
          item: this.toItemDto(updated),
          movement: movementDto,
          shoppingItemId,
        };
      },
      false,
    );

    await this.publishItemChanged(actor, result.item, result.shoppingItemId);
    return {
      item: result.item,
      movement: result.movement,
      shoppingItemCreated: result.shoppingItemId !== null,
    };
  }

  private async ensureLowStockShoppingItem(
    tx: Transaction,
    roomId: string,
    item: {
      id: string;
      name: string;
      quantity: string;
      minQuantity: string;
    },
  ): Promise<string | null> {
    if (!isLowStock(item.quantity, item.minQuantity)) {
      return null;
    }

    const [created] = await tx
      .insert(shoppingItems)
      .values({
        roomId,
        name: item.name,
        origin: 'LOW_STOCK',
        addedByMemberId: null,
        inventoryItemId: item.id,
        status: 'NEEDED',
      })
      .onConflictDoNothing()
      .returning({ id: shoppingItems.id });

    return created?.id ?? null;
  }

  private async publishItemChanged(
    actor: RoomMembership,
    item: InventoryItemDto,
    shoppingItemId: string | null,
  ) {
    this.events.publish('inventory:changed', {
      roomId: actor.roomId,
      itemId: item.id,
    });
    if (!shoppingItemId) return;

    this.events.publish('shopping:changed', {
      roomId: actor.roomId,
      itemId: shoppingItemId,
    });
    await this.notifications.notifyApprovers(Permission.InventoryManage, {
      roomId: actor.roomId,
      type: 'inventory.low_stock',
      title: `Sắp hết: ${item.name}`,
      body: formatLowStockBody(item),
      data: { inventoryItemId: item.id, shoppingItemId },
      actorUserId: actor.userId,
    });
  }

  private toItemDto(row: typeof inventoryItems.$inferSelect): InventoryItemDto {
    const quantity = fromMillis(toMillis(row.quantity));
    const minQuantity = fromMillis(toMillis(row.minQuantity));
    const capacity =
      row.capacity !== null ? fromMillis(toMillis(row.capacity)) : null;

    return {
      id: row.id,
      name: row.name,
      unit: row.unit,
      quantity,
      minQuantity,
      capacity,
      isLowStock: isLowStock(row.quantity, row.minQuantity),
      fillRatio: computeFillRatio(quantity, capacity),
      createdAt: row.createdAt.toISOString(),
    };
  }

  private async lockActiveItem(tx: Transaction, roomId: string, id: string) {
    const [item] = await tx
      .select()
      .from(inventoryItems)
      .where(
        and(
          eq(inventoryItems.roomId, roomId),
          eq(inventoryItems.id, id),
          isNull(inventoryItems.archivedAt),
        ),
      )
      .for('update');
    if (!item) {
      throw new NotFoundException('Inventory item not found');
    }
    return item;
  }

  private write<T>(
    actor: RoomMembership,
    work: (tx: Transaction, member: RoomMembership) => Promise<T>,
    requireManage: boolean,
  ) {
    return this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({ status: rooms.status })
        .from(rooms)
        .where(eq(rooms.id, actor.roomId))
        .for('share');
      if (room?.status !== 'ACTIVE') {
        throw new ForbiddenException();
      }

      const [current] = await tx
        .select({
          id: roomMembers.id,
          roomId: roomMembers.roomId,
          userId: roomMembers.userId,
          role: roomMembers.role,
          status: roomMembers.status,
          permissions: roomMembers.permissions,
        })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.id, actor.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        )
        .for('share');
      if (!current) {
        throw new ForbiddenException();
      }
      if (requireManage && !hasInventoryManagePermission(current)) {
        throw new ForbiddenException(
          'You do not have permission to manage inventory',
        );
      }

      return work(tx, current);
    });
  }
}
