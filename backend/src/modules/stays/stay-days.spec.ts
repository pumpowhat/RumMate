import {
  currentLocalMonth,
  isLocalDate,
  monthRange,
  presentDays,
  rangeLength,
} from './stay-days.js';

const november = { from: '2026-11-01', to: '2026-11-30' };

describe('presentDays', () => {
  it('counts every day of the period for a member who stayed throughout', () => {
    expect(presentDays(november, '2026-10-15', [])).toBe(30);
  });

  it('subtracts approved absences inside the period, inclusive', () => {
    // README §7.2: Bình went home for 10 days.
    expect(
      presentDays(november, '2026-01-01', [
        { from: '2026-11-11', to: '2026-11-20' },
      ]),
    ).toBe(20);
  });

  it('only subtracts the part of an absence that falls inside the stay', () => {
    expect(
      presentDays(november, '2026-11-10', [
        { from: '2026-10-25', to: '2026-11-12' }, // 3 days after move-in
        { from: '2026-11-29', to: '2026-12-05' }, // 2 days
      ]),
    ).toBe(21 - 3 - 2);
  });

  it('starts from the move-in day and gives 0 to a later arrival', () => {
    expect(presentDays(november, '2026-11-30', [])).toBe(1);
    expect(presentDays(november, '2026-12-01', [])).toBe(0);
  });

  it('handles month and leap-year boundaries', () => {
    expect(rangeLength({ from: '2028-02-01', to: '2028-02-29' })).toBe(29);
    expect(rangeLength({ from: '2026-12-31', to: '2027-01-01' })).toBe(2);
  });
});

describe('monthRange', () => {
  it.each([
    ['2026-11', '2026-11-01', '2026-11-30'],
    ['2026-12', '2026-12-01', '2026-12-31'],
    ['2028-02', '2028-02-01', '2028-02-29'],
    ['2027-02', '2027-02-01', '2027-02-28'],
  ])('covers %s', (month, from, to) => {
    expect(monthRange(month)).toEqual({ from, to });
  });
});

describe('currentLocalMonth', () => {
  it('uses the Vietnam calendar, not UTC', () => {
    // 30 Nov 2026 18:30 UTC is already 1 Dec in Asia/Ho_Chi_Minh.
    expect(currentLocalMonth(new Date('2026-11-30T18:30:00Z'))).toBe('2026-12');
    expect(currentLocalMonth(new Date('2026-11-30T16:30:00Z'))).toBe('2026-11');
  });
});

describe('isLocalDate', () => {
  it.each(['2026-11-30', '2028-02-29'])('accepts %s', (value) => {
    expect(isLocalDate(value)).toBe(true);
  });

  it.each([
    '2026-02-30',
    '2027-02-29',
    '2026-13-01',
    '2026-1-01',
    null,
    20261130,
  ])('rejects %s', (value) => {
    expect(isLocalDate(value)).toBe(false);
  });
});
