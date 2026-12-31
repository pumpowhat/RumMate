import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Transaction } from '../../database/database.types.js';
import {
  shoppingItems,
  type inventoryItems,
} from '../../database/schema/index.js';
import type { NotificationsService } from '../notifications/notifications.service.js';
import { formatLowStockBody, isLowStock } from './inventory.rules.js';

type InventoryRow = typeof inventoryItems.$inferSelect;

/**
 * Puts a low item on the shopping list unless it already has an open row
 * there. The caller holds the inventory row lock. Returns the new row's id.
 */
export async function ensureLowStockShoppingItem(
  tx: Transaction,
  item: Pick<
    InventoryRow,
    'id' | 'roomId' | 'name' | 'quantity' | 'minQuantity'
  >,
): Promise<string | null> {
  if (!isLowStock(item.quantity, item.minQuantity)) {
    return null;
  }

  const [created] = await tx
    .insert(shoppingItems)
    .values({
      roomId: item.roomId,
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

/** Call after the commit, only when a new shopping row was created. */
export async function notifyLowStock(
  notifications: NotificationsService,
  actor: RoomMembership,
  item: Parameters<typeof formatLowStockBody>[0] & { id: string },
  shoppingItemId: string,
): Promise<void> {
  await notifications.notifyApprovers(Permission.InventoryManage, {
    roomId: actor.roomId,
    type: 'inventory.low_stock',
    title: `Sắp hết: ${item.name}`,
    body: formatLowStockBody(item),
    data: { inventoryItemId: item.id, shoppingItemId },
    actorUserId: actor.userId,
  });
}
