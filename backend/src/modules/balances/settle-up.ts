export interface MemberNet {
  memberId: string;
  /** Positive when the room owes the member, negative when they owe. */
  net: number;
}

export interface Transfer {
  fromMemberId: string;
  toMemberId: string;
  amount: number;
}

/**
 * Suggested transfers that settle every balance (README §7.4): repeatedly
 * match the largest debtor with the largest creditor and move the smaller of
 * the two amounts. Each step clears at least one member, so n members need at
 * most n − 1 transfers.
 *
 * Ties are broken by member ID, so the same balances always give the same
 * suggestion. Balances that do not add up to 0 settle as far as they can.
 */
export function settleUp(balances: readonly MemberNet[]): Transfer[] {
  const byAmount = (a: MemberNet, b: MemberNet) =>
    b.net - a.net || (a.memberId < b.memberId ? -1 : 1);
  const debtors = balances
    .filter((b) => b.net < 0)
    .map((b) => ({ memberId: b.memberId, net: -b.net }))
    .sort(byAmount);
  const creditors = balances
    .filter((b) => b.net > 0)
    .map((b) => ({ ...b }))
    .sort(byAmount);

  const transfers: Transfer[] = [];
  let d = 0;
  let c = 0;
  while (d < debtors.length && c < creditors.length) {
    const debtor = debtors[d];
    const creditor = creditors[c];
    const amount = Math.min(debtor.net, creditor.net);
    transfers.push({
      fromMemberId: debtor.memberId,
      toMemberId: creditor.memberId,
      amount,
    });
    debtor.net -= amount;
    creditor.net -= amount;
    if (debtor.net === 0) d++;
    if (creditor.net === 0) c++;
  }
  return transfers;
}
