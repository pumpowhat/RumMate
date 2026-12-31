import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, inArray, isNull, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  expenses,
  inventoryItems,
  roomMembers,
  shoppingItems,
  stockMovements,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import type { ExpenseDetailDto } from '../expenses/dto/expense.dto.js';
import { ExpensesService } from '../expenses/expenses.service.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import {
  applyStockDelta,
  formatNumeric,
  fromMillis,
  toMillis,
} from '../inventory/inventory.rules.js';
import {
  ensureLowStockShoppingItem,
  notifyLowStock,
} from '../inventory/low-stock.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate, monthRange } from '../stays/stay-days.js';
import type {
  CreateShoppingExpenseDto,
  CreateShoppingItemDto,
  ListShoppingItemsQueryDto,
  MarkBoughtDto,
  ShoppingItemDto,
  ShoppingListResponseDto,
  ShoppingMemberDto,
} from './shopping.dto.js';
import {
  canCreateShoppingExpense,
  canDeleteShoppingItem,
  canUnclaimShoppingItem,
  hasExpenseCreatePermission,
  type ShoppingActor,
} from './shopping.rules.js';

type Db = Database | Transaction;

const addedMember = alias(roomMembers, 'shopping_added_by');
const addedUser = alias(users, 'shopping_added_user');
const claimedMember = alias(roomMembers, 'shopping_claimed_by');
const claimedUser = alias(users, 'shopping_claimed_user');
const boughtMember = alias(roomMembers, 'shopping_bought_by');
const boughtUser = alias(users, 'shopping_bought_user');

const createdAtText = sql<string>`to_char(${shoppingItems.createdAt} AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

@Injectable()
export class ShoppingService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  async list(
    actor: RoomMembership,
    query: ListShoppingItemsQueryDto,
  ): Promise<ShoppingListResponseDto> {
    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const conditions = [eq(shoppingItems.roomId, actor.roomId)];
    if (query.status) conditions.push(eq(shoppingItems.status, query.status));
    if (cursor) {
      conditions.push(
        sql`(${shoppingItems.createdAt}, ${shoppingItems.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`,
      );
    }

    const [rows, unboughtCount] = await Promise.all([
      this.selectItems(this.db)
        .where(and(...conditions))
        .orderBy(desc(shoppingItems.createdAt), desc(shoppingItems.id))
        .limit(query.limit + 1),
      this.db.$count(
        shoppingItems,
        and(
          eq(shoppingItems.roomId, actor.roomId),
          inArray(shoppingItems.status, ['NEEDED', 'CLAIMED']),
        ),
      ),
    ]);

    const hasMore = rows.length > query.limit;
    const pageRows = hasMore ? rows.slice(0, query.limit) : rows;
    const last = pageRows.at(-1);

    return {
      items: pageRows.map((row) => this.toDto(actor, row)),
      nextCursor:
        hasMore && last
          ? encodeCursor({ createdAt: last.createdAtText, id: last.id })
          : null,
      unboughtCount,
      myMemberId: actor.id,
      isOwner: actor.role === 'OWNER',
      canCreateExpense: hasExpenseCreatePermission(actor),
    };
  }

  async create(
    actor: RoomMembership,
    dto: CreateShoppingItemDto,
  ): Promise<ShoppingItemDto> {
    const [inserted] = await this.db
      .insert(shoppingItems)
      .values({
        roomId: actor.roomId,
        name: dto.name,
        origin: 'MANUAL',
        addedByMemberId: actor.id,
        status: 'NEEDED',
      })
      .returning({ id: shoppingItems.id });
    this.publishChange(actor.roomId, inserted.id);
    return this.getById(this.db, actor, inserted.id);
  }

  async remove(actor: RoomMembership, id: string): Promise<void> {
    await this.db.transaction(async (tx) => {
      const item = await this.lockItem(tx, actor.roomId, id);
      if (item.status === 'BOUGHT') {
        throw new ConflictException('Cannot delete an item already bought');
      }
      if (!canDeleteShoppingItem(actor, item)) {
        throw new ForbiddenException(
          'Only the member who added this item or the room owner can delete it',
        );
      }
      await tx.delete(shoppingItems).where(eq(shoppingItems.id, item.id));
    });
    this.publishChange(actor.roomId, id);
  }

  async claim(actor: RoomMembership, id: string): Promise<ShoppingItemDto> {
    const changed = await this.db.transaction(async (tx) => {
      const item = await this.lockItem(tx, actor.roomId, id);
      if (item.status === 'BOUGHT') {
        throw new ConflictException('Item has already been bought');
      }
      if (item.status === 'CLAIMED') {
        if (item.claimedByMemberId !== actor.id) {
          throw new ConflictException(
            'Item is already claimed by another member',
          );
        }
        return false;
      }
      await tx
        .update(shoppingItems)
        .set({ status: 'CLAIMED', claimedByMemberId: actor.id })
        .where(eq(shoppingItems.id, item.id));
      return true;
    });
    if (changed) this.publishChange(actor.roomId, id);
    return this.getById(this.db, actor, id);
  }

  async unclaim(actor: RoomMembership, id: string): Promise<ShoppingItemDto> {
    const changed = await this.db.transaction(async (tx) => {
      const item = await this.lockItem(tx, actor.roomId, id);
      if (item.status === 'BOUGHT') {
        throw new ConflictException('Item has already been bought');
      }
      if (item.status === 'NEEDED') return false;
      if (!canUnclaimShoppingItem(actor, item)) {
        throw new ForbiddenException(
          'Only the member who claimed this item or the room owner can unclaim it',
        );
      }
      await tx
        .update(shoppingItems)
        .set({ status: 'NEEDED', claimedByMemberId: null })
        .where(eq(shoppingItems.id, item.id));
      return true;
    });
    if (changed) this.publishChange(actor.roomId, id);
    return this.getById(this.db, actor, id);
  }

  async markBought(
    actor: RoomMembership,
    id: string,
    dto: MarkBoughtDto,
  ): Promise<ShoppingItemDto> {
    const replenished = await this.db.transaction(async (tx) => {
      const [probe] = await tx
        .select({ inventoryItemId: shoppingItems.inventoryItemId })
        .from(shoppingItems)
        .where(
          and(
            eq(shoppingItems.roomId, actor.roomId),
            eq(shoppingItems.id, id),
          ),
        );
      if (!probe) throw new NotFoundException('Shopping item not found');

      // README §6.3 lock ordering: lock inventory_items BEFORE shopping_items.
      let lockedInventory: typeof inventoryItems.$inferSelect | undefined;
      if (probe.inventoryItemId !== null) {
        const [inv] = await tx
          .select()
          .from(inventoryItems)
          .where(
            and(
              eq(inventoryItems.roomId, actor.roomId),
              eq(inventoryItems.id, probe.inventoryItemId),
            ),
          )
          .for('update');
        lockedInventory = inv;
      }

      const item = await this.lockItem(tx, actor.roomId, id);
      if (item.status === 'BOUGHT') {
        throw new ConflictException('Item has already been bought');
      }
      if (item.status === 'CLAIMED' && item.claimedByMemberId !== actor.id) {
        throw new ConflictException('Item is claimed by another member');
      }

      if (item.inventoryItemId === null) {
        if (dto.quantity !== undefined) {
          throw new BadRequestException(
            'Quantity is only valid for inventory items',
          );
        }
      } else {
        if (item.inventoryItemId !== probe.inventoryItemId) {
          throw new ConflictException('Item changed; please retry');
        }
        if (lockedInventory && lockedInventory.archivedAt === null) {
          if (dto.quantity == null || dto.quantity <= 0) {
            throw new BadRequestException(
              'Quantity is required for inventory items',
            );
          }
          const applied = applyStockDelta(
            lockedInventory.quantity,
            dto.quantity,
          );
          if (!applied.ok) {
            throw new ConflictException(
              'Stock quantity exceeds maximum limit',
            );
          }

          const [stocked] = await tx
            .update(inventoryItems)
            .set({ quantity: applied.nextNumeric })
            .where(eq(inventoryItems.id, lockedInventory.id))
            .returning();

          await tx
            .update(shoppingItems)
            .set({
              status: 'BOUGHT',
              boughtByMemberId: actor.id,
              boughtAt: new Date(),
              price: dto.price,
            })
            .where(eq(shoppingItems.id, item.id));

          await tx.insert(stockMovements).values({
            roomId: actor.roomId,
            itemId: lockedInventory.id,
            memberId: actor.id,
            shoppingItemId: item.id,
            delta: formatNumeric(toMillis(dto.quantity)),
          });

          // Bought too little: list it again, now that this row is closed.
          const reopenedId = await ensureLowStockShoppingItem(tx, stocked);
          return { item: stocked, reopenedId };
        }
      }

      await tx
        .update(shoppingItems)
        .set({
          status: 'BOUGHT',
          boughtByMemberId: actor.id,
          boughtAt: new Date(),
          price: dto.price,
        })
        .where(eq(shoppingItems.id, item.id));

      return null;
    });
    this.publishChange(actor.roomId, id);
    if (replenished) {
      const { item, reopenedId } = replenished;
      this.events.publish('inventory:changed', {
        roomId: actor.roomId,
        itemId: item.id,
      });
      if (reopenedId) {
        this.publishChange(actor.roomId, reopenedId);
        await notifyLowStock(
          this.notifications,
          actor,
          {
            id: item.id,
            name: item.name,
            unit: item.unit,
            quantity: Number(item.quantity),
            minQuantity: Number(item.minQuantity),
            capacity: item.capacity === null ? null : Number(item.capacity),
          },
          reopenedId,
        );
      }
    }
    return this.getById(this.db, actor, id);
  }

  async createExpense(
    actor: RoomMembership,
    id: string,
    dto: CreateShoppingExpenseDto,
  ): Promise<ExpenseDetailDto> {
    const expenseId = await this.db.transaction(async (tx) => {
      const current = await this.lockActiveMember(tx, actor);
      if (!hasExpenseCreatePermission(current)) {
        throw new ForbiddenException(
          'You do not have permission to create expenses',
        );
      }

      const item = await this.lockItem(tx, actor.roomId, id);
      if (item.status !== 'BOUGHT') {
        throw new UnprocessableEntityException(
          'Shopping item must be bought before creating an expense',
        );
      }
      if (item.price === null || item.price <= 0) {
        throw new UnprocessableEntityException(
          'Shopping item price must be greater than 0',
        );
      }

      const [existing] = await tx
        .select({ id: expenses.id })
        .from(expenses)
        .where(
          and(
            eq(expenses.source, 'SHOPPING'),
            eq(expenses.sourceId, item.id),
            isNull(expenses.deletedAt),
          ),
        );
      if (item.expenseId || existing) {
        throw new ConflictException(
          'Expense already exists for this shopping item',
        );
      }

      if (
        !dto.splits &&
        (dto.splitMode === 'PERCENT' || dto.splitMode === 'FIXED')
      ) {
        throw new BadRequestException(
          'This split mode requires member weights',
        );
      }

      const members =
        dto.splits ??
        (await tx
          .select({ memberId: roomMembers.id })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, actor.roomId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          ));
      const today = currentLocalDate();
      const stay =
        dto.splitMode === 'DAYS'
          ? dto.stayFrom && dto.stayTo
            ? { from: dto.stayFrom, to: dto.stayTo }
            : monthRange(today.slice(0, 7))
          : undefined;

      const createdExpenseId = await this.expenses.createInTransaction(
        tx,
        current,
        {
          title: (dto.title ?? item.name).slice(0, 120),
          category: 'HOUSEHOLD',
          amount: item.price,
          payerMemberId: item.boughtByMemberId ?? current.id,
          spentOn: dto.spentOn ?? today,
          splitMode: dto.splitMode,
          members,
          ...(stay ? { stayFrom: stay.from, stayTo: stay.to } : {}),
          note: dto.note,
        },
        { source: 'SHOPPING', sourceId: item.id },
      );

      await tx
        .update(shoppingItems)
        .set({ expenseId: createdExpenseId })
        .where(eq(shoppingItems.id, item.id));

      return createdExpenseId;
    });

    const expense = await this.expenses.get(actor, expenseId);
    await this.expenses.notifyCreated(actor, expense);
    this.publishChange(actor.roomId, id);
    return expense;
  }

  private publishChange(roomId: string, itemId: string) {
    this.events.publish('shopping:changed', { roomId, itemId });
  }

  private async lockActiveMember(
    tx: Transaction,
    actor: RoomMembership,
  ): Promise<RoomMembership> {
    const [member] = await tx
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
          eq(roomMembers.id, actor.id),
          eq(roomMembers.roomId, actor.roomId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .for('share');
    if (!member) {
      throw new ForbiddenException('Active room membership is required');
    }
    return member;
  }

  private async lockItem(tx: Transaction, roomId: string, id: string) {
    const [item] = await tx
      .select()
      .from(shoppingItems)
      .where(and(eq(shoppingItems.roomId, roomId), eq(shoppingItems.id, id)))
      .for('update');
    if (!item) throw new NotFoundException('Shopping item not found');
    return item;
  }

  private selectItems(db: Db) {
    return db
      .select({
        id: shoppingItems.id,
        name: shoppingItems.name,
        origin: shoppingItems.origin,
        status: shoppingItems.status,
        addedByMemberId: shoppingItems.addedByMemberId,
        claimedByMemberId: shoppingItems.claimedByMemberId,
        boughtByMemberId: shoppingItems.boughtByMemberId,
        boughtAt: shoppingItems.boughtAt,
        price: shoppingItems.price,
        liveExpenseId: expenses.id,
        inventoryItemId: shoppingItems.inventoryItemId,
        invUnit: inventoryItems.unit,
        invQuantity: inventoryItems.quantity,
        invMinQuantity: inventoryItems.minQuantity,
        invCapacity: inventoryItems.capacity,
        invArchivedAt: inventoryItems.archivedAt,
        createdAt: shoppingItems.createdAt,
        createdAtText,
        addedName: addedUser.displayName,
        addedAvatarUrl: addedUser.avatarUrl,
        addedAvatarFileId: addedUser.avatarFileId,
        claimedName: claimedUser.displayName,
        claimedAvatarUrl: claimedUser.avatarUrl,
        claimedAvatarFileId: claimedUser.avatarFileId,
        boughtName: boughtUser.displayName,
        boughtAvatarUrl: boughtUser.avatarUrl,
        boughtAvatarFileId: boughtUser.avatarFileId,
      })
      .from(shoppingItems)
      .leftJoin(addedMember, eq(addedMember.id, shoppingItems.addedByMemberId))
      .leftJoin(addedUser, eq(addedUser.id, addedMember.userId))
      .leftJoin(
        claimedMember,
        eq(claimedMember.id, shoppingItems.claimedByMemberId),
      )
      .leftJoin(claimedUser, eq(claimedUser.id, claimedMember.userId))
      .leftJoin(
        boughtMember,
        eq(boughtMember.id, shoppingItems.boughtByMemberId),
      )
      .leftJoin(boughtUser, eq(boughtUser.id, boughtMember.userId))
      .leftJoin(
        expenses,
        and(
          eq(expenses.id, shoppingItems.expenseId),
          isNull(expenses.deletedAt),
        ),
      )
      .leftJoin(
        inventoryItems,
        and(
          eq(inventoryItems.roomId, shoppingItems.roomId),
          eq(inventoryItems.id, shoppingItems.inventoryItemId),
        ),
      );
  }

  private async getById(
    db: Db,
    actor: ShoppingActor,
    id: string,
  ): Promise<ShoppingItemDto> {
    const [row] = await this.selectItems(db).where(eq(shoppingItems.id, id));
    if (!row) throw new NotFoundException('Shopping item not found');
    return this.toDto(actor, row);
  }

  private toMember(
    id: string | null,
    name: string | null,
    avatarFileId: string | null,
    avatarUrl: string | null,
  ): ShoppingMemberDto | null {
    if (!id || !name) return null;
    return {
      id,
      name,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    };
  }

  private toDto(
    actor: ShoppingActor,
    row: Awaited<ReturnType<ShoppingService['selectItems']>>[number],
  ): ShoppingItemDto {
    const expenseId = row.liveExpenseId ?? null;
    return {
      id: row.id,
      name: row.name,
      origin: row.origin,
      status: row.status,
      addedBy: this.toMember(
        row.addedByMemberId,
        row.addedName,
        row.addedAvatarFileId,
        row.addedAvatarUrl,
      ),
      claimedBy: this.toMember(
        row.claimedByMemberId,
        row.claimedName,
        row.claimedAvatarFileId,
        row.claimedAvatarUrl,
      ),
      boughtBy: this.toMember(
        row.boughtByMemberId,
        row.boughtName,
        row.boughtAvatarFileId,
        row.boughtAvatarUrl,
      ),
      boughtAt: row.boughtAt ? row.boughtAt.toISOString() : null,
      price: row.price,
      expenseId,
      inventory:
        row.inventoryItemId !== null &&
        row.invUnit !== null &&
        row.invQuantity !== null &&
        row.invMinQuantity !== null
          ? {
              itemId: row.inventoryItemId,
              unit: row.invUnit,
              quantity: fromMillis(toMillis(row.invQuantity)),
              minQuantity: fromMillis(toMillis(row.invMinQuantity)),
              capacity:
                row.invCapacity !== null
                  ? fromMillis(toMillis(row.invCapacity))
                  : null,
              archived: row.invArchivedAt !== null,
            }
          : null,
      createdAt: row.createdAt.toISOString(),
      canDelete: canDeleteShoppingItem(actor, {
        status: row.status,
        addedByMemberId: row.addedByMemberId,
      }),
      canCreateExpense: canCreateShoppingExpense(actor, {
        status: row.status,
        price: row.price,
        expenseId,
      }),
    };
  }
}
