import { describe, expect, it } from 'vitest';
import { settleUp, type MemberNet } from './settle-up.js';

const net = (memberId: string, value: number): MemberNet => ({
  memberId,
  net: value,
});

describe('settleUp', () => {
  it('settles the README example in three transfers', () => {
    const transfers = settleUp([
      net('an', 350_000),
      net('binh', -50_000),
      net('chi', -150_000),
      net('dung', -150_000),
    ]);
    expect(transfers).toEqual([
      { fromMemberId: 'chi', toMemberId: 'an', amount: 150_000 },
      { fromMemberId: 'dung', toMemberId: 'an', amount: 150_000 },
      { fromMemberId: 'binh', toMemberId: 'an', amount: 50_000 },
    ]);
  });

  it('needs at most n − 1 transfers and zeroes every balance', () => {
    const balances = [
      net('a', 120_000),
      net('b', 80_000),
      net('c', -30_000),
      net('d', -70_000),
      net('e', -100_000),
    ];
    const transfers = settleUp(balances);
    expect(transfers.length).toBeLessThanOrEqual(balances.length - 1);
    const left = new Map(balances.map((b) => [b.memberId, b.net]));
    for (const t of transfers) {
      expect(t.amount).toBeGreaterThan(0);
      left.set(t.fromMemberId, left.get(t.fromMemberId)! + t.amount);
      left.set(t.toMemberId, left.get(t.toMemberId)! - t.amount);
    }
    expect([...left.values()].every((v) => v === 0)).toBe(true);
  });

  it('suggests nothing when everyone is settled', () => {
    expect(settleUp([net('a', 0), net('b', 0)])).toEqual([]);
    expect(settleUp([])).toEqual([]);
  });

  it('breaks ties by member ID so the suggestion is stable', () => {
    const forward = settleUp([
      net('b', -10),
      net('a', -10),
      net('y', 10),
      net('x', 10),
    ]);
    const shuffled = settleUp([
      net('x', 10),
      net('a', -10),
      net('y', 10),
      net('b', -10),
    ]);
    expect(forward).toEqual(shuffled);
    expect(forward[0]).toEqual({
      fromMemberId: 'a',
      toMemberId: 'x',
      amount: 10,
    });
  });

  it('does not change the balances it is given', () => {
    const balances = [net('a', 5), net('b', -5)];
    settleUp(balances);
    expect(balances).toEqual([net('a', 5), net('b', -5)]);
  });
});

describe('previousMonth', () => {
  it('steps back one month, across a year', async () => {
    const { previousMonth } = await import('./balances-jobs.service.js');
    expect(previousMonth('2026-12')).toBe('2026-11');
    expect(previousMonth('2027-01')).toBe('2026-12');
  });
});
