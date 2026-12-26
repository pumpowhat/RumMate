import { describe, expect, it } from 'vitest';
import {
  canCreateShoppingExpense,
  canDeleteShoppingItem,
  canUnclaimShoppingItem,
} from './shopping.rules.js';

describe('shopping rules', () => {
  const owner = { id: 'm-owner', role: 'OWNER' as const, permissions: [] };
  const adder = {
    id: 'm-adder',
    role: 'MEMBER' as const,
    permissions: ['expense.create' as const],
  };
  const viewer = {
    id: 'm-viewer',
    role: 'MEMBER' as const,
    permissions: [],
  };

  it('allows only adder or owner to delete unbought items', () => {
    expect(
      canDeleteShoppingItem(adder, {
        status: 'NEEDED',
        addedByMemberId: adder.id,
      }),
    ).toBe(true);
    expect(
      canDeleteShoppingItem(owner, {
        status: 'CLAIMED',
        addedByMemberId: adder.id,
      }),
    ).toBe(true);
    expect(
      canDeleteShoppingItem(viewer, {
        status: 'NEEDED',
        addedByMemberId: adder.id,
      }),
    ).toBe(false);
    expect(
      canDeleteShoppingItem(owner, {
        status: 'BOUGHT',
        addedByMemberId: owner.id,
      }),
    ).toBe(false);
  });

  it('allows only claimer or owner to unclaim', () => {
    expect(
      canUnclaimShoppingItem(adder, { claimedByMemberId: adder.id }),
    ).toBe(true);
    expect(
      canUnclaimShoppingItem(owner, { claimedByMemberId: adder.id }),
    ).toBe(true);
    expect(
      canUnclaimShoppingItem(viewer, { claimedByMemberId: adder.id }),
    ).toBe(false);
  });

  it('allows creating expense only for bought positive-price items without a live expense', () => {
    const ready = {
      status: 'BOUGHT' as const,
      price: 45_000,
      expenseId: null,
    };
    expect(canCreateShoppingExpense(owner, ready)).toBe(true);
    expect(canCreateShoppingExpense(adder, ready)).toBe(true);
    expect(canCreateShoppingExpense(viewer, ready)).toBe(false);
    expect(
      canCreateShoppingExpense(owner, { ...ready, price: 0 }),
    ).toBe(false);
    expect(
      canCreateShoppingExpense(owner, { ...ready, status: 'CLAIMED' }),
    ).toBe(false);
    expect(
      canCreateShoppingExpense(owner, { ...ready, expenseId: 'exp-1' }),
    ).toBe(false);
  });
});
