import { describe, expect, it } from 'vitest';
import {
  bucketDailyTotals,
  computeChangePercent,
  resolveReportWindow,
} from './report-period.js';

describe('report-period', () => {
  it('resolves WEEK as Monday through Sunday with 6 trend weeks', () => {
    const mon = resolveReportWindow('WEEK', '2026-11-09');
    const wed = resolveReportWindow('WEEK', '2026-11-11');
    const sun = resolveReportWindow('WEEK', '2026-11-15');

    expect(mon).toEqual(wed);
    expect(sun).toEqual(wed);
    expect(wed.current).toEqual({ from: '2026-11-09', to: '2026-11-15' });
    expect(wed.previous).toEqual({ from: '2026-11-02', to: '2026-11-08' });
    expect(wed.trend).toEqual([
      { from: '2026-10-05', to: '2026-10-11' },
      { from: '2026-10-12', to: '2026-10-18' },
      { from: '2026-10-19', to: '2026-10-25' },
      { from: '2026-10-26', to: '2026-11-01' },
      { from: '2026-11-02', to: '2026-11-08' },
      { from: '2026-11-09', to: '2026-11-15' },
    ]);
  });

  it('resolves cross-year WEEK boundaries correctly', () => {
    const dec29 = resolveReportWindow('WEEK', '2026-12-29');
    const jan01 = resolveReportWindow('WEEK', '2027-01-01');

    expect(dec29).toEqual(jan01);
    expect(dec29.current).toEqual({ from: '2026-12-28', to: '2027-01-03' });
    expect(dec29.previous).toEqual({ from: '2026-12-21', to: '2026-12-27' });
    expect(dec29.trend).toHaveLength(6);
    expect(dec29.trend[0]).toEqual({ from: '2026-11-23', to: '2026-11-29' });
    expect(dec29.trend[5]).toEqual({ from: '2026-12-28', to: '2027-01-03' });
  });

  it('resolves MONTH across Dec 31 / Jan 1 and leap years with 6 trend months', () => {
    const dec = resolveReportWindow('MONTH', '2026-12-31');
    expect(dec.current).toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(dec.previous).toEqual({ from: '2026-11-01', to: '2026-11-30' });
    expect(dec.trend).toEqual([
      { from: '2026-07-01', to: '2026-07-31' },
      { from: '2026-08-01', to: '2026-08-31' },
      { from: '2026-09-01', to: '2026-09-30' },
      { from: '2026-10-01', to: '2026-10-31' },
      { from: '2026-11-01', to: '2026-11-30' },
      { from: '2026-12-01', to: '2026-12-31' },
    ]);

    const jan = resolveReportWindow('MONTH', '2027-01-01');
    expect(jan.current).toEqual({ from: '2027-01-01', to: '2027-01-31' });
    expect(jan.previous).toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(jan.trend[0]).toEqual({ from: '2026-08-01', to: '2026-08-31' });
    expect(jan.trend[5]).toEqual({ from: '2027-01-01', to: '2027-01-31' });

    const leapFeb = resolveReportWindow('MONTH', '2024-02-15');
    expect(leapFeb.current).toEqual({ from: '2024-02-01', to: '2024-02-29' });

    const nonLeapFeb = resolveReportWindow('MONTH', '2026-02-15');
    expect(nonLeapFeb.current).toEqual({ from: '2026-02-01', to: '2026-02-28' });
  });

  it('resolves YEAR with previous year and 4 calendar quarters', () => {
    const y2026 = resolveReportWindow('YEAR', '2026-12-31');
    expect(y2026.current).toEqual({ from: '2026-01-01', to: '2026-12-31' });
    expect(y2026.previous).toEqual({ from: '2025-01-01', to: '2025-12-31' });
    expect(y2026.trend).toEqual([
      { from: '2026-01-01', to: '2026-03-31' },
      { from: '2026-04-01', to: '2026-06-30' },
      { from: '2026-07-01', to: '2026-09-30' },
      { from: '2026-10-01', to: '2026-12-31' },
    ]);

    const y2027 = resolveReportWindow('YEAR', '2027-01-01');
    expect(y2027.current).toEqual({ from: '2027-01-01', to: '2027-12-31' });
    expect(y2027.previous).toEqual({ from: '2026-01-01', to: '2026-12-31' });
  });

  it('computes rounded integer changePercent and returns null when previousTotal is 0', () => {
    expect(computeChangePercent(500_000, 0)).toBeNull();
    expect(computeChangePercent(0, 0)).toBeNull();
    expect(computeChangePercent(150_000, 100_000)).toBe(50);
    expect(computeChangePercent(98_000, 100_000)).toBe(-2);
    expect(computeChangePercent(0, 100_000)).toBe(-100);
    expect(Object.is(computeChangePercent(100_000, 100_000), 0)).toBe(true);
  });

  it('buckets daily totals cleanly into trend ranges including Dec 31 vs Jan 1', () => {
    const window = resolveReportWindow('MONTH', '2027-01-01');
    const points = bucketDailyTotals(window.trend, [
      { spentOn: '2026-12-31', total: 300_000 },
      { spentOn: '2027-01-01', total: 450_000 },
      { spentOn: '2027-01-15', total: 50_000 },
    ]);

    expect(points).toEqual([
      { from: '2026-08-01', to: '2026-08-31', total: 0 },
      { from: '2026-09-01', to: '2026-09-30', total: 0 },
      { from: '2026-10-01', to: '2026-10-31', total: 0 },
      { from: '2026-11-01', to: '2026-11-30', total: 0 },
      { from: '2026-12-01', to: '2026-12-31', total: 300_000 },
      { from: '2027-01-01', to: '2027-01-31', total: 500_000 },
    ]);
  });
});
