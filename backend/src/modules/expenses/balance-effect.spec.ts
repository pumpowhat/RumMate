import { balanceChanges, type ExpenseEffect } from './balance-effect.js';

const sum = (changes: Map<string, number>) =>
  [...changes.values()].reduce((a, b) => a + b, 0);

describe('balanceChanges', () => {
  const electricity: ExpenseEffect = {
    payerMemberId: 'an',
    amount: 900_000,
    splits: [
      { memberId: 'an', share: 337_500 },
      { memberId: 'binh', share: 225_000 },
      { memberId: 'chi', share: 337_500 },
    ],
  };

  it('credits the payer the amount and debits each share when recording', () => {
    const changes = balanceChanges(null, electricity);
    expect(Object.fromEntries(changes)).toEqual({
      an: 900_000 - 337_500,
      binh: -225_000,
      chi: -337_500,
    });
    expect(sum(changes)).toBe(0);
  });

  it('reverses the effect when deleting', () => {
    const changes = balanceChanges(electricity, null);
    expect(Object.fromEntries(changes)).toEqual({
      an: -562_500,
      binh: 225_000,
      chi: 337_500,
    });
  });

  it('moves only the difference when editing, keeping every member as a key', () => {
    const edited: ExpenseEffect = {
      payerMemberId: 'binh',
      amount: 600_000,
      splits: [
        { memberId: 'an', share: 300_000 },
        { memberId: 'dung', share: 300_000 },
      ],
    };
    const changes = balanceChanges(electricity, edited);
    expect(Object.fromEntries(changes)).toEqual({
      an: -562_500 - 300_000,
      binh: 225_000 + 600_000,
      chi: 337_500,
      dung: -300_000,
    });
    expect(sum(changes)).toBe(0);
  });

  it('keeps members with no net change so their rows are still locked', () => {
    const changes = balanceChanges(electricity, electricity);
    expect([...changes.keys()].sort()).toEqual(['an', 'binh', 'chi']);
    expect([...changes.values()].every((v) => v === 0)).toBe(true);
  });
});
