import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { ShoppingStatus } from './shopping.dto.js';

export type ShoppingActor = Pick<RoomMembership, 'id' | 'role' | 'permissions'>;

export function hasExpenseCreatePermission(actor: ShoppingActor): boolean {
  return (
    actor.role === 'OWNER' ||
    actor.permissions.includes(Permission.ExpenseCreate)
  );
}

export function canDeleteShoppingItem(
  actor: Pick<ShoppingActor, 'id' | 'role'>,
  item: { status: ShoppingStatus; addedByMemberId: string | null },
): boolean {
  return (
    item.status !== 'BOUGHT' &&
    (actor.role === 'OWNER' || item.addedByMemberId === actor.id)
  );
}

export function canUnclaimShoppingItem(
  actor: Pick<ShoppingActor, 'id' | 'role'>,
  item: { claimedByMemberId: string | null },
): boolean {
  return actor.role === 'OWNER' || item.claimedByMemberId === actor.id;
}

export function canCreateShoppingExpense(
  actor: ShoppingActor,
  item: {
    status: ShoppingStatus;
    price: number | null;
    expenseId: string | null;
  },
): boolean {
  return (
    item.status === 'BOUGHT' &&
    item.price !== null &&
    item.price > 0 &&
    item.expenseId === null &&
    hasExpenseCreatePermission(actor)
  );
}
