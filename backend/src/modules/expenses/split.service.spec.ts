import {
  SplitError,
  SplitService,
  type SplitMember,
  type SplitMode,
} from './split.service.js';

const A = '00000000-0000-4000-8000-00000000000a';
const B = '00000000-0000-4000-8000-00000000000b';
const C = '00000000-0000-4000-8000-00000000000c';

describe('SplitService', () => {
  const service = new SplitService();
  const shares = (amount: number, mode: SplitMode, members: SplitMember[]) =>
    service.split(amount, mode, members).map((s) => s.share);
  const errorOf = (fn: () => unknown) => {
    try {
      fn();
    } catch (error) {
      expect(error).toBeInstanceOf(SplitError);
      return (error as SplitError).getResponse();
    }
    throw new Error('expected a SplitError');
  };

  describe('EQUAL', () => {
    it('gives the leftover đồng to the first member by ID', () => {
      expect(
        service.split(100_000, 'EQUAL', [
          { memberId: B },
          { memberId: A },
          { memberId: C },
        ]),
      ).toEqual([
        { memberId: B, share: 33_333, weight: null },
        { memberId: A, share: 33_334, weight: null },
        { memberId: C, share: 33_333, weight: null },
      ]);
    });

    it('ignores weights', () => {
      expect(
        shares(10, 'EQUAL', [
          { memberId: A, weight: 90 },
          { memberId: B, weight: 10 },
        ]),
      ).toEqual([5, 5]);
    });
  });

  describe('PERCENT', () => {
    it('splits by percentages with two decimals and keeps them as weights', () => {
      expect(
        service.split(1_000_000, 'PERCENT', [
          { memberId: A, weight: 33.33 },
          { memberId: B, weight: 33.33 },
          { memberId: C, weight: 33.34 },
        ]),
      ).toEqual([
        { memberId: A, share: 333_300, weight: 33.33 },
        { memberId: B, share: 333_300, weight: 33.33 },
        { memberId: C, share: 333_400, weight: 33.34 },
      ]);
    });

    it('rounds by largest remainder', () => {
      // 100,001 × 50 % = 50,000.5 each: one member gets the extra đồng.
      expect(
        shares(100_001, 'PERCENT', [
          { memberId: B, weight: 50 },
          { memberId: A, weight: 50 },
        ]),
      ).toEqual([50_000, 50_001]);
    });

    it('rejects percentages that do not add up to 100', () => {
      expect(
        errorOf(() =>
          service.split(100, 'PERCENT', [
            { memberId: A, weight: 50 },
            { memberId: B, weight: 40 },
          ]),
        ),
      ).toMatchObject({
        message: 'percentages must add up to 100, not 90',
        details: [{ field: 'members' }],
      });
    });

    it.each([0, 100.5, 12.345, 1e-7, 1e-9, -1, undefined])(
      'rejects the percentage %s',
      (weight) => {
        expect(
          errorOf(() =>
            service.split(100, 'PERCENT', [
              { memberId: A, weight: 100 },
              { memberId: B, weight },
            ]),
          ),
        ).toMatchObject({ details: [{ field: 'members.1.weight' }] });
      },
    );
  });

  describe('FIXED', () => {
    it('uses the amounts as shares and stores no weight', () => {
      expect(
        service.split(150_000, 'FIXED', [
          { memberId: A, weight: 100_000 },
          { memberId: B, weight: 50_000 },
          { memberId: C, weight: 0 },
        ]),
      ).toEqual([
        { memberId: A, share: 100_000, weight: null },
        { memberId: B, share: 50_000, weight: null },
        { memberId: C, share: 0, weight: null },
      ]);
    });

    it('rejects amounts that do not add up', () => {
      expect(
        errorOf(() =>
          service.split(150_000, 'FIXED', [
            { memberId: A, weight: 100_000 },
            { memberId: B, weight: 40_000 },
          ]),
        ),
      ).toMatchObject({
        message: 'fixed amounts must add up to 150000, not 140000',
      });
    });

    it('rejects a fractional amount', () => {
      expect(
        errorOf(() =>
          service.split(10, 'FIXED', [
            { memberId: A, weight: 4.5 },
            { memberId: B, weight: 5.5 },
          ]),
        ),
      ).toMatchObject({ details: [{ field: 'members.0.weight' }] });
    });
  });

  describe('DAYS', () => {
    it('matches the electricity example of README §7.2', () => {
      expect(
        service.split(900_000, 'DAYS', [
          { memberId: A, weight: 30 },
          { memberId: B, weight: 20 },
          { memberId: C, weight: 30 },
        ]),
      ).toEqual([
        { memberId: A, share: 337_500, weight: 30 },
        { memberId: B, share: 225_000, weight: 20 },
        { memberId: C, share: 337_500, weight: 30 },
      ]);
    });

    it('gives nothing to a member with no days present', () => {
      expect(
        shares(1_000, 'DAYS', [
          { memberId: A, weight: 0 },
          { memberId: B, weight: 7 },
        ]),
      ).toEqual([0, 1_000]);
    });

    it('rejects a period where nobody was present', () => {
      expect(
        errorOf(() =>
          service.split(1_000, 'DAYS', [
            { memberId: A, weight: 0 },
            { memberId: B, weight: 0 },
          ]),
        ),
      ).toMatchObject({ details: [{ field: 'members' }] });
    });
  });

  it('rejects no members, a repeated member and a nonpositive amount', () => {
    expect(errorOf(() => service.split(100, 'EQUAL', []))).toMatchObject({
      details: [{ field: 'members' }],
    });
    expect(
      errorOf(() =>
        service.split(100, 'EQUAL', [
          { memberId: A },
          { memberId: A.toUpperCase() },
        ]),
      ),
    ).toMatchObject({ details: [{ field: 'members.1.memberId' }] });
    expect(
      errorOf(() => service.split(0, 'EQUAL', [{ memberId: A }])),
    ).toMatchObject({ details: [{ field: 'amount' }] });
  });

  it('always adds up to the amount with nonnegative shares (random inputs)', () => {
    // Small deterministic PRNG (mulberry32) so a failure is reproducible.
    let seed = 0x5eed;
    const random = () => {
      seed = (seed + 0x6d2b79f5) | 0;
      let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4_294_967_296;
    };
    const int = (max: number) => Math.floor(random() * max);

    for (let run = 0; run < 2_000; run++) {
      const amount = 1 + int(run % 2 ? 50_000_000 : 1_000);
      const n = 1 + int(8);
      const ids = Array.from(
        { length: n },
        (_, i) => `00000000-0000-4000-8000-${String(i).padStart(12, '0')}`,
      );
      const mode = (['EQUAL', 'PERCENT', 'FIXED', 'DAYS'] as const)[run % 4];

      let weights: number[];
      if (mode === 'PERCENT') {
        // Basis points that add up to 10,000, each at least 1.
        const cuts = Array.from({ length: n - 1 }, () => 1 + int(9_999)).sort(
          (a, b) => a - b,
        );
        const points = [...cuts, 10_000].map(
          (c, i) => c - ([0, ...cuts][i] ?? 0),
        );
        if (points.some((p) => p <= 0)) continue;
        weights = points.map((p) => p / 100);
      } else if (mode === 'FIXED') {
        const cuts = Array.from({ length: n - 1 }, () => int(amount + 1)).sort(
          (a, b) => a - b,
        );
        weights = [...cuts, amount].map((c, i) => c - ([0, ...cuts][i] ?? 0));
      } else {
        weights = Array.from({ length: n }, () => int(32));
        if (mode === 'DAYS' && !weights.some((w) => w > 0)) weights[0] = 1;
      }

      const result = service.split(
        amount,
        mode,
        ids.map((memberId, i) => ({ memberId, weight: weights[i] })),
      );
      expect(result.reduce((sum, s) => sum + s.share, 0)).toBe(amount);
      for (const s of result) {
        expect(Number.isInteger(s.share) && s.share >= 0).toBe(true);
      }
    }
  });
});
