import { describe, expect, it } from 'vitest';
import {
  canManageEvent,
  dedupeMemberIds,
  formatEventTimeVn,
  isValidMonth,
  isValidTimeRange,
  overlapsMonth,
  parseMonthBounds,
  shouldResetEventReminders,
} from './events.rules.js';

describe('events.rules', () => {
  it('validates YYYY-MM month strings', () => {
    expect(isValidMonth('2026-01')).toBe(true);
    expect(isValidMonth('2026-12')).toBe(true);
    expect(isValidMonth('2026-00')).toBe(false);
    expect(isValidMonth('2026-13')).toBe(false);
    expect(isValidMonth('2026-1')).toBe(false);
    expect(isValidMonth('2026-12-01')).toBe(false);
  });

  it('computes Asia/Ho_Chi_Minh month boundaries accurately', () => {
    const dec = parseMonthBounds('2026-12');
    expect(dec.start.toISOString()).toBe('2026-11-30T17:00:00.000Z');
    expect(dec.end.toISOString()).toBe('2026-12-31T17:00:00.000Z');

    const jan = parseMonthBounds('2027-01');
    expect(jan.start.toISOString()).toBe('2026-12-31T17:00:00.000Z');
    expect(jan.end.toISOString()).toBe('2027-01-31T17:00:00.000Z');
  });

  it('places 23:30 on the last day of the month in the right Vietnam month', () => {
    const dec = parseMonthBounds('2026-12');
    const jan = parseMonthBounds('2027-01');
    const lateDec = new Date('2026-12-31T23:30:00+07:00');
    expect(overlapsMonth(lateDec, null, dec)).toBe(true);
    expect(overlapsMonth(lateDec, null, jan)).toBe(false);
  });

  it('handles multi-day events crossing month boundaries', () => {
    const nov = parseMonthBounds('2026-11');
    const dec = parseMonthBounds('2026-12');
    const startsNov = new Date('2026-11-30T22:00:00+07:00');

    // Ends right at midnight on Dec 1 -> November only
    const endsAtMidnight = new Date('2026-12-01T00:00:00+07:00');
    expect(overlapsMonth(startsNov, endsAtMidnight, nov)).toBe(true);
    expect(overlapsMonth(startsNov, endsAtMidnight, dec)).toBe(false);

    // Ends at 02:00 on Dec 1 -> overlaps both November and December
    const endsInDec = new Date('2026-12-01T02:00:00+07:00');
    expect(overlapsMonth(startsNov, endsInDec, nov)).toBe(true);
    expect(overlapsMonth(startsNov, endsInDec, dec)).toBe(true);
  });

  it('validates event time ranges', () => {
    const start = new Date('2026-12-28T19:00:00+07:00');
    expect(isValidTimeRange(start, null)).toBe(true);
    expect(isValidTimeRange(start, new Date('2026-12-28T20:00:00+07:00'))).toBe(
      true,
    );
    expect(isValidTimeRange(start, new Date('2026-12-28T19:00:00+07:00'))).toBe(
      false,
    );
    expect(isValidTimeRange(start, new Date('2026-12-28T18:59:00+07:00'))).toBe(
      false,
    );
  });

  it('allows only creator or owner to manage an event', () => {
    expect(
      canManageEvent(
        { id: 'm1', role: 'MEMBER' },
        { creatorMemberId: 'm1' },
      ),
    ).toBe(true);
    expect(
      canManageEvent(
        { id: 'm2', role: 'OWNER' },
        { creatorMemberId: 'm1' },
      ),
    ).toBe(true);
    expect(
      canManageEvent(
        { id: 'm3', role: 'MEMBER' },
        { creatorMemberId: 'm1' },
      ),
    ).toBe(false);
  });

  it('resets reminders when start time or lead time changes', () => {
    const base = {
      startsAt: new Date('2026-12-28T19:00:00+07:00'),
      remindBeforeMin: 30,
    };
    expect(
      shouldResetEventReminders(base, {
        startsAt: new Date('2026-12-28T12:00:00.000Z'),
        remindBeforeMin: 30,
      }),
    ).toBe(false);
    expect(
      shouldResetEventReminders(base, {
        startsAt: new Date('2026-12-28T19:30:00+07:00'),
        remindBeforeMin: 30,
      }),
    ).toBe(true);
    expect(
      shouldResetEventReminders(base, {
        startsAt: base.startsAt,
        remindBeforeMin: 15,
      }),
    ).toBe(true);
  });

  it('deduplicates and lowercases participant member IDs', () => {
    expect(dedupeMemberIds(['ABC', 'def', 'abc'])).toEqual(['abc', 'def']);
  });

  it('formats event timestamp in Vietnam time', () => {
    expect(formatEventTimeVn(new Date('2026-12-31T16:30:00.000Z'))).toBe(
      '23:30 · 31/12/2026',
    );
  });
});
