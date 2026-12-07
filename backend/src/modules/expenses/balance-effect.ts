/**
 * How an expense moves member balances (README §7.4): the payer is owed the
 * amount and each split member owes their share. `net` is positive when the
 * others owe the member money.
 */
export interface ExpenseEffect {
  payerMemberId: string;
  amount: number;
  splits: readonly { memberId: string; share: number }[];
}

/**
 * The change to each member's `net` when `before` is replaced by `after`.
 * Pass `null` for `before` when recording and for `after` when deleting.
 * Every member of either expense is a key, even with a zero change, since
 * README §6.2 locks all of them. The changes add up to 0.
 */
export function balanceChanges(
  before: ExpenseEffect | null,
  after: ExpenseEffect | null,
): Map<string, number> {
  const changes = new Map<string, number>();
  const add = (memberId: string, delta: number) =>
    changes.set(memberId, (changes.get(memberId) ?? 0) + delta);
  const apply = (effect: ExpenseEffect, sign: 1 | -1) => {
    add(effect.payerMemberId, sign * effect.amount);
    for (const split of effect.splits) add(split.memberId, -sign * split.share);
  };
  if (before) apply(before, -1);
  if (after) apply(after, 1);
  return changes;
}
