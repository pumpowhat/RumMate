import { describe, expect, it } from 'vitest';
import {
  addDays,
  addMonths,
  computeDueAt,
  planTurns,
  upcomingDates,
  type Recurrence,
} from './rotation-schedule.js';

const rule = (change: Partial<Recurrence>): Recurrence => ({
  cadence: 'DAILY',
  interval: 1,
  startDate: '2026-12-24',
  dueTime: '20:00:00',
  ...change,
});
/** 09:00 in Vietnam. */
const morning = (date: string) => new Date(`${date}T09:00:00+07:00`);

describe('dates', () => {
  it('adds days and months, using the last day of a shorter month', () => {
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
    expect(addMonths('2026-12-31', 2)).toBe('2027-02-28');
    expect(addMonths('2027-01-31', 13)).toBe('2028-02-29');
    expect(addMonths('2026-11-15', 1)).toBe('2026-12-15');
  });

  it('reads the due time in Vietnam', () => {
    expect(computeDueAt('2026-12-24', '20:00:00').toISOString()).toBe(
      '2026-12-24T13:00:00.000Z',
    );
    expect(computeDueAt('2026-12-24', '06:30').toISOString()).toBe(
      '2026-12-23T23:30:00.000Z',
    );
  });
});

describe('upcomingDates', () => {
  it('lists every day of the next 28 days', () => {
    const dates = upcomingDates(rule({}), 3, morning('2026-12-24'));
    expect(dates).toHaveLength(28);
    expect(dates[0]).toBe('2026-12-24');
    expect(dates.at(-1)).toBe('2027-01-20');
  });

  it('leaves out a turn whose deadline has passed today', () => {
    const [first] = upcomingDates(
      rule({ dueTime: '08:00' }),
      1,
      morning('2026-12-24'),
    );
    expect(first).toBe('2026-12-25');
  });

  it('counts intervals from the start date, however long ago it was', () => {
    expect(
      upcomingDates(rule({ interval: 10 }), 1, morning('2027-01-05')),
    ).toEqual(['2027-01-13', '2027-01-23']);
    expect(
      upcomingDates(
        rule({ cadence: 'WEEKLY', interval: 2 }),
        1,
        morning('2026-12-25'),
      ),
    ).toEqual(['2027-01-07', '2027-01-21']);
  });

  it('gives every member a turn even when turns are far apart', () => {
    expect(
      upcomingDates(
        rule({ cadence: 'MONTHLY', startDate: '2026-12-31' }),
        4,
        morning('2026-12-24'),
      ),
    ).toEqual(['2026-12-31', '2027-01-31', '2027-02-28', '2027-03-31']);
  });

  it('stops a year ahead but always has a next turn', () => {
    expect(
      upcomingDates(
        rule({ cadence: 'MONTHLY', interval: 30 }),
        4,
        morning('2026-12-25'),
      ),
    ).toEqual(['2029-06-24']);
  });

  it('starts in the future when the start date is', () => {
    const dates = upcomingDates(
      rule({ startDate: '2027-03-01' }),
      1,
      morning('2026-12-24'),
    );
    expect(dates[0]).toBe('2027-03-01');
    expect(dates).toHaveLength(28);
  });
});

describe('planTurns', () => {
  const days = (count: number) =>
    Array.from({ length: count }, (_, i) => addDays('2026-12-24', i));
  const who = (turns: { memberId: string | null }[]) =>
    turns.map((turn) => turn.memberId);

  it('takes turns in order', () => {
    const turns = planTurns({
      dates: days(5),
      members: ['a', 'b', 'c'],
      existing: [],
      absences: [],
    });
    expect(who(turns)).toEqual(['a', 'b', 'c', 'a', 'b']);
  });

  it('skips an absent member, who is next once they are back', () => {
    const turns = planTurns({
      dates: days(5),
      members: ['a', 'b', 'c'],
      existing: [],
      absences: [{ memberId: 'a', from: '2026-12-23', to: '2026-12-24' }],
    });
    expect(who(turns)).toEqual(['b', 'a', 'c', 'b', 'a']);
  });

  it('leaves a turn open when everyone is away', () => {
    const turns = planTurns({
      dates: days(3),
      members: ['a', 'b'],
      existing: [],
      absences: ['a', 'b'].map((memberId) => ({
        memberId,
        from: '2026-12-24',
        to: '2026-12-24',
      })),
    });
    expect(who(turns)).toEqual([null, 'a', 'b']);
  });

  it('continues after the existing turns without repeating a day', () => {
    const turns = planTurns({
      dates: days(4),
      members: ['a', 'b', 'c'],
      existing: [
        { date: '2026-12-23', memberId: 'a' },
        { date: '2026-12-24', memberId: 'b' },
      ],
      absences: [],
    });
    expect(turns).toEqual([
      { date: '2026-12-25', memberId: 'c' },
      { date: '2026-12-26', memberId: 'a' },
      { date: '2026-12-27', memberId: 'b' },
    ]);
  });
});
