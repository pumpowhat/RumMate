import { Injectable, UnprocessableEntityException } from '@nestjs/common';
import type { splitMode } from '../../database/schema/index.js';

/** How an expense is shared (README §7.2). */
export type SplitMode = (typeof splitMode.enumValues)[number];

export interface SplitMember {
  memberId: string;
  /**
   * PERCENT: percentage with at most 2 decimals. FIXED: whole VND.
   * DAYS: whole days present. Ignored for EQUAL.
   */
  weight?: number | null;
}

export interface SplitShare {
  memberId: string;
  /** Whole VND; the shares of one split add up to the amount. */
  share: number;
  /** The value stored in `expense_splits.weight`: percent, days or null. */
  weight: number | null;
}

interface FieldError {
  field: string;
  message: string;
}

/** A split that breaks a rule of README §7.2; answered with 422. */
export class SplitError extends UnprocessableEntityException {
  constructor(details: FieldError[]) {
    super({ message: details[0]?.message ?? 'Invalid split', details });
  }
}

const PERCENT_SCALE = 100n; // basis points: 12.34 % is 1234
const FULL_PERCENT = 100n * PERCENT_SCALE;

/**
 * Splits an amount in integer VND for the four modes of README §7.2. The
 * shares are proportional to the weights, and the few đồng left over by
 * rounding down go one each to the largest remainders (ties by member ID),
 * so the shares always add up exactly to the amount.
 */
@Injectable()
export class SplitService {
  split(amount: number, mode: SplitMode, members: SplitMember[]): SplitShare[] {
    if (!Number.isSafeInteger(amount) || amount <= 0) {
      throw new SplitError([
        {
          field: 'amount',
          message: 'amount must be a positive whole number of VND',
        },
      ]);
    }
    checkMembers(members);

    switch (mode) {
      case 'EQUAL':
        return allocate(amount, members, () => 1n).map((share, i) => ({
          memberId: members[i].memberId,
          share,
          weight: null,
        }));
      case 'PERCENT':
        return splitByPercent(amount, members);
      case 'FIXED':
        return splitByFixed(amount, members);
      case 'DAYS':
        return splitByDays(amount, members);
    }
  }
}

/** Rejects an empty member list or a repeated member with 422. */
export function checkMembers(members: Pick<SplitMember, 'memberId'>[]): void {
  if (members.length === 0) {
    throw new SplitError([
      { field: 'members', message: 'members must contain at least one member' },
    ]);
  }
  const seen = new Set<string>();
  members.forEach(({ memberId }, i) => {
    const key = memberId.toLowerCase();
    if (seen.has(key)) {
      throw new SplitError([
        {
          field: `members.${i}.memberId`,
          message: 'members must not repeat a member',
        },
      ]);
    }
    seen.add(key);
  });
}

function requireWeight(member: SplitMember, i: number, rule: string): number {
  const { weight } = member;
  if (weight === undefined || weight === null || !Number.isFinite(weight)) {
    throw new SplitError([{ field: `members.${i}.weight`, message: rule }]);
  }
  return weight;
}

function splitByPercent(amount: number, members: SplitMember[]): SplitShare[] {
  const rule =
    'weight must be a percentage above 0 and at most 100, with at most 2 decimals';
  const points = members.map((member, i) => {
    const scaled = hundredths(requireWeight(member, i, rule));
    if (scaled === null || scaled < 1 || scaled > FULL_PERCENT) {
      throw new SplitError([{ field: `members.${i}.weight`, message: rule }]);
    }
    return scaled;
  });
  const total = points.reduce((sum, p) => sum + p, 0n);
  if (total !== FULL_PERCENT) {
    throw new SplitError([
      {
        field: 'members',
        message: `percentages must add up to 100, not ${Number(total) / Number(PERCENT_SCALE)}`,
      },
    ]);
  }
  return allocate(amount, members, (_, i) => points[i]).map((share, i) => ({
    memberId: members[i].memberId,
    share,
    weight: Number(points[i]) / Number(PERCENT_SCALE),
  }));
}

/**
 * `value` in hundredths when it has at most 2 decimals, else null. Allows
 * only binary rounding noise, so 33.33 passes but 1e-9 or 12.345 do not.
 */
function hundredths(value: number): bigint | null {
  const scaled = value * Number(PERCENT_SCALE);
  const rounded = Math.round(scaled);
  return Math.abs(scaled - rounded) <= 1e-9 * Math.max(1, Math.abs(scaled))
    ? BigInt(rounded)
    : null;
}

function splitByFixed(amount: number, members: SplitMember[]): SplitShare[] {
  const rule = 'weight must be a whole, nonnegative number of VND';
  const shares = members.map((member, i) => {
    const value = requireWeight(member, i, rule);
    if (!Number.isSafeInteger(value) || value < 0) {
      throw new SplitError([{ field: `members.${i}.weight`, message: rule }]);
    }
    return value;
  });
  const total = shares.reduce((sum, s) => sum + s, 0);
  if (total !== amount) {
    throw new SplitError([
      {
        field: 'members',
        message: `fixed amounts must add up to ${amount}, not ${total}`,
      },
    ]);
  }
  return shares.map((share, i) => ({
    memberId: members[i].memberId,
    share,
    weight: null,
  }));
}

function splitByDays(amount: number, members: SplitMember[]): SplitShare[] {
  const rule = 'weight must be a whole, nonnegative number of days';
  const days = members.map((member, i) => {
    const value = requireWeight(member, i, rule);
    if (!Number.isSafeInteger(value) || value < 0) {
      throw new SplitError([{ field: `members.${i}.weight`, message: rule }]);
    }
    return value;
  });
  if (days.every((d) => d === 0)) {
    throw new SplitError([
      {
        field: 'members',
        message:
          'nobody was present in the stay period, so it cannot be split by days',
      },
    ]);
  }
  return allocate(amount, members, (_, i) => BigInt(days[i])).map(
    (share, i) => ({
      memberId: members[i].memberId,
      share,
      weight: days[i],
    }),
  );
}

/** Largest-remainder apportionment of `amount` by integer weights. */
function allocate(
  amount: number,
  members: SplitMember[],
  weightOf: (member: SplitMember, i: number) => bigint,
): number[] {
  const weights = members.map(weightOf);
  const total = weights.reduce((sum, w) => sum + w, 0n);
  const whole = BigInt(amount);
  const parts = weights.map((w, i) => ({
    i,
    base: (whole * w) / total,
    remainder: (whole * w) % total,
  }));
  let leftover = whole - parts.reduce((sum, p) => sum + p.base, 0n);
  const order = [...parts].sort(
    (a, b) =>
      (a.remainder === b.remainder ? 0 : a.remainder > b.remainder ? -1 : 1) ||
      members[a.i].memberId.localeCompare(members[b.i].memberId),
  );
  const shares = parts.map((p) => p.base);
  for (const part of order) {
    if (leftover === 0n) break;
    shares[part.i] += 1n;
    leftover -= 1n;
  }
  return shares.map(Number);
}
