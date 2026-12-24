import {
  nextPeriod,
  periodAt,
  periodRange,
  periodsDueBy,
  periodTitle,
  type ChargeRule,
} from './charge-schedule.js';

const rule = (changes: Partial<ChargeRule> = {}): ChargeRule => ({
  cycle: 'MONTHLY',
  dueDay: 5,
  startsOn: '2026-12-01',
  endsOn: null,
  resumedOn: null,
  ...changes,
});
const dueDates = (r: ChargeRule, last: string | null, until: string) =>
  periodsDueBy(r, last, until).map((p) => p.dueOn);

describe('charge schedule', () => {
  it('uses the last day of a month that is too short', () => {
    const r = rule({ dueDay: 31 });
    expect(periodAt(r, '2027-02-10')).toEqual({
      periodStart: '2027-02-01',
      dueOn: '2027-02-28',
    });
    expect(periodAt(r, '2028-02-10').dueOn).toBe('2028-02-29');
    expect(periodAt(r, '2027-01-10').dueOn).toBe('2027-01-31');
  });

  it('starts weekly periods on Monday, for every day of the week', () => {
    const r = rule({ cycle: 'WEEKLY', dueDay: 7 });
    for (const day of ['21', '24', '27']) {
      expect(periodAt(r, `2026-12-${day}`)).toEqual({
        periodStart: '2026-12-21',
        dueOn: '2026-12-27',
      });
    }
    expect(periodAt(r, '2026-12-28').periodStart).toBe('2026-12-28');
    expect(periodAt({ ...r, dueDay: 1 }, '2026-12-27').dueOn).toBe(
      '2026-12-21',
    );
  });

  it('covers the whole month or week', () => {
    expect(periodRange('MONTHLY', '2027-02-01')).toEqual({
      from: '2027-02-01',
      to: '2027-02-28',
    });
    expect(periodRange('WEEKLY', '2026-12-28')).toEqual({
      from: '2026-12-28',
      to: '2027-01-03',
    });
  });

  it('skips the first period when its due day is before the start', () => {
    expect(nextPeriod(rule({ startsOn: '2026-12-06' }), null)?.dueOn).toBe(
      '2027-01-05',
    );
    expect(nextPeriod(rule({ startsOn: '2026-12-05' }), null)?.dueOn).toBe(
      '2026-12-05',
    );
  });

  it('creates every period missed while the server was down', () => {
    expect(dueDates(rule(), null, '2027-02-05')).toEqual([
      '2026-12-05',
      '2027-01-05',
      '2027-02-05',
    ]);
    expect(dueDates(rule(), '2026-12-01', '2027-02-04')).toEqual([
      '2027-01-05',
    ]);
  });

  it('skips the periods of a pause', () => {
    const r = rule({ resumedOn: '2027-03-06' });
    expect(dueDates(r, '2026-12-01', '2027-04-30')).toEqual(['2027-04-05']);
  });

  it('stops at the end date', () => {
    const r = rule({ endsOn: '2027-01-05' });
    expect(dueDates(r, null, '2027-12-31')).toEqual([
      '2026-12-05',
      '2027-01-05',
    ]);
    expect(nextPeriod(r, '2027-01-01')).toBeNull();
    expect(nextPeriod(rule({ endsOn: '2026-12-04' }), null)).toBeNull();
  });

  it('names a period', () => {
    expect(periodTitle('Tiền phòng', 'MONTHLY', '2026-12-01')).toBe(
      'Tiền phòng · T12/2026',
    );
    expect(periodTitle('Phí rác', 'WEEKLY', '2026-12-21')).toBe(
      'Phí rác · tuần 21/12',
    );
  });
});
