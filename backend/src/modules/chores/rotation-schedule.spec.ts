import { describe, expect, it } from 'vitest';
import {
  absenceOverlapsWeek,
  addDays,
  computeDueAt,
  mondayOfWeek,
  normalizeDueTime,
  pickNextAssignee,
  projectRoster,
  weekRange,
} from './rotation-schedule.js';

describe('rotation-schedule', () => {
  const alice = { id: 'a', name: 'An', avatarUrl: null };
  const binh = { id: 'b', name: 'Bình', avatarUrl: null };
  const chi = { id: 'c', name: 'Chi', avatarUrl: null };

  it('finds the ISO Monday and week bounds for any calendar day', () => {
    expect(mondayOfWeek('2026-12-21')).toBe('2026-12-21'); // Monday
    expect(mondayOfWeek('2026-12-23')).toBe('2026-12-21'); // Wednesday
    expect(mondayOfWeek('2026-12-27')).toBe('2026-12-21'); // Sunday
    expect(mondayOfWeek('2026-12-28')).toBe('2026-12-28'); // Next Monday
    expect(weekRange('2026-12-21')).toEqual({
      from: '2026-12-21',
      to: '2026-12-27',
    });
    expect(addDays('2026-12-28', 7)).toBe('2027-01-04');
  });

  it('computes dueAt in Vietnam UTC+7 from periodStart, weekday, and time', () => {
    expect(normalizeDueTime('20:00:00')).toBe('20:00');
    expect(computeDueAt('2026-12-21', 1, '08:30').toISOString()).toBe(
      '2026-12-21T01:30:00.000Z',
    );
    expect(computeDueAt('2026-12-21', 7, '20:00:00').toISOString()).toBe(
      '2026-12-27T13:00:00.000Z',
    );
  });

  it('checks inclusive absence overlap against the Monday..Sunday week', () => {
    expect(
      absenceOverlapsWeek(
        { startDate: '2026-12-18', endDate: '2026-12-20' },
        '2026-12-21',
      ),
    ).toBe(false);
    expect(
      absenceOverlapsWeek(
        { startDate: '2026-12-18', endDate: '2026-12-21' },
        '2026-12-21',
      ),
    ).toBe(true);
    expect(
      absenceOverlapsWeek(
        { startDate: '2026-12-27', endDate: '2026-12-29' },
        '2026-12-21',
      ),
    ).toBe(true);
    expect(
      absenceOverlapsWeek(
        { startDate: '2026-12-28', endDate: '2026-12-30' },
        '2026-12-21',
      ),
    ).toBe(false);
  });

  it('skips absent members while keeping their queue position (README §7.8)', () => {
    const week1 = pickNextAssignee([alice, binh, chi], new Set(['a']));
    expect(week1.assignee).toEqual(binh);
    expect(week1.nextQueue).toEqual([alice, chi, binh]);

    const week2 = pickNextAssignee(week1.nextQueue, new Set());
    expect(week2.assignee).toEqual(alice);
    expect(week2.nextQueue).toEqual([chi, binh, alice]);

    const allAway = pickNextAssignee(
      [alice, binh, chi],
      new Set(['a', 'b', 'c']),
    );
    expect(allAway.assignee).toBeNull();
    expect(allAway.nextQueue).toEqual([alice, binh, chi]);
  });

  it('projects multi-week roster combining generated chores and simulated weeks', () => {
    const entries = projectRoster({
      rotations: [
        {
          id: 'rot-1',
          title: 'Đổ rác',
          dueWeekday: 2,
          dueTime: '20:00',
          enabled: true,
          // Queue already rotated after Week 1 assigned Binh (while Alice was away)
          queue: [alice, chi, binh],
        },
        {
          id: 'rot-disabled',
          title: 'Lau ban công',
          dueWeekday: 6,
          dueTime: '09:00',
          enabled: false,
          queue: [alice, binh],
        },
      ],
      existingChores: [
        {
          rotationId: 'rot-1',
          periodStart: '2026-12-21',
          title: 'Đổ rác',
          dueAt: computeDueAt('2026-12-21', 2, '20:00'),
          assignee: binh,
        },
      ],
      absences: [
        { memberId: 'c', startDate: '2027-01-05', endDate: '2027-01-06' },
      ],
      startMonday: '2026-12-21',
      weeks: 4,
    });

    expect(entries).toHaveLength(4);
    expect(
      entries.map((entry) => ({
        periodStart: entry.periodStart,
        assignee: entry.assignee?.id ?? null,
        projected: entry.projected,
      })),
    ).toEqual([
      // Week 1: already generated in DB -> Binh, does not double-rotate queue
      { periodStart: '2026-12-21', assignee: 'b', projected: false },
      // Week 2: Alice is back -> Alice, queue becomes [Chi, Binh, Alice]
      { periodStart: '2026-12-28', assignee: 'a', projected: true },
      // Week 3: Chi is away (Jan 5-6) -> Binh, queue becomes [Chi, Alice, Binh]
      { periodStart: '2027-01-04', assignee: 'b', projected: true },
      // Week 4: Chi is back -> Chi
      { periodStart: '2027-01-11', assignee: 'c', projected: true },
    ]);
  });
});
