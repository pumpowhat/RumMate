import { type DateRange, monthRange } from '../stays/stay-days.js';

export const REPORT_PERIODS = ['WEEK', 'MONTH', 'YEAR'] as const;
export type ReportPeriod = (typeof REPORT_PERIODS)[number];

export interface ReportWindow {
  current: DateRange;
  previous: DateRange;
  trend: DateRange[];
}

export interface DailyExpenseTotal {
  spentOn: string;
  total: number;
}

export interface TrendTotalPoint extends DateRange {
  total: number;
}

const MS_PER_DAY = 86_400_000;

function parseDateParts(date: string): [number, number, number] {
  const [year, month, day] = date.split('-').map(Number);
  return [year, month, day];
}

function formatUtcDate(date: Date): string {
  const year = String(date.getUTCFullYear()).padStart(4, '0');
  const month = String(date.getUTCMonth() + 1).padStart(2, '0');
  const day = String(date.getUTCDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

function addDays(date: string, deltaDays: number): string {
  const [year, month, day] = parseDateParts(date);
  return formatUtcDate(
    new Date(Date.UTC(year, month - 1, day) + deltaDays * MS_PER_DAY),
  );
}

function shiftMonth(year: number, month: number, deltaMonths: number): string {
  const totalMonths = year * 12 + (month - 1) + deltaMonths;
  const nextYear = Math.floor(totalMonths / 12);
  const nextMonth = ((totalMonths % 12) + 12) % 12;
  return `${String(nextYear).padStart(4, '0')}-${String(nextMonth + 1).padStart(2, '0')}`;
}

function weekRangeContaining(date: string): DateRange {
  const [year, month, day] = parseDateParts(date);
  const utcDay = new Date(Date.UTC(year, month - 1, day)).getUTCDay();
  // Monday = 0, Sunday = 6 (ISO week).
  const offsetFromMonday = (utcDay + 6) % 7;
  const monday = addDays(date, -offsetFromMonday);
  return { from: monday, to: addDays(monday, 6) };
}

/**
 * Resolves the inclusive calendar date ranges (Asia/Ho_Chi_Minh `YYYY-MM-DD`)
 * for the requested period, its immediately preceding period, and its trend
 * series (6 weeks, 6 months, or 4 calendar quarters of the year).
 */
export function resolveReportWindow(
  period: ReportPeriod,
  date: string,
): ReportWindow {
  const [year, month] = parseDateParts(date);

  if (period === 'WEEK') {
    const current = weekRangeContaining(date);
    const previous = {
      from: addDays(current.from, -7),
      to: addDays(current.to, -7),
    };
    const trend: DateRange[] = [];
    for (let i = -5; i <= 0; i++) {
      trend.push({
        from: addDays(current.from, i * 7),
        to: addDays(current.to, i * 7),
      });
    }
    return { current, previous, trend };
  }

  if (period === 'MONTH') {
    const current = monthRange(shiftMonth(year, month, 0));
    const previous = monthRange(shiftMonth(year, month, -1));
    const trend: DateRange[] = [];
    for (let i = -5; i <= 0; i++) {
      trend.push(monthRange(shiftMonth(year, month, i)));
    }
    return { current, previous, trend };
  }

  const y = String(year).padStart(4, '0');
  const prevY = String(year - 1).padStart(4, '0');
  return {
    current: { from: `${y}-01-01`, to: `${y}-12-31` },
    previous: { from: `${prevY}-01-01`, to: `${prevY}-12-31` },
    trend: [
      { from: `${y}-01-01`, to: `${y}-03-31` },
      { from: `${y}-04-01`, to: `${y}-06-30` },
      { from: `${y}-07-01`, to: `${y}-09-30` },
      { from: `${y}-10-01`, to: `${y}-12-31` },
    ],
  };
}

/**
 * Rounded integer percentage delta versus the previous period, or `null` when
 * the previous period has no spending (`previousTotal <= 0`).
 */
export function computeChangePercent(
  total: number,
  previousTotal: number,
): number | null {
  if (previousTotal <= 0) return null;
  const pct = Math.round(((total - previousTotal) / previousTotal) * 100);
  return Object.is(pct, -0) ? 0 : pct;
}

/**
 * Aggregates daily totals (`YYYY-MM-DD`) into non-overlapping trend buckets.
 * ISO `YYYY-MM-DD` strings compare lexicographically in calendar order.
 */
export function bucketDailyTotals(
  buckets: DateRange[],
  rows: DailyExpenseTotal[],
): TrendTotalPoint[] {
  const totals = buckets.map(() => 0);
  for (const row of rows) {
    for (let i = 0; i < buckets.length; i++) {
      if (row.spentOn >= buckets[i].from && row.spentOn <= buckets[i].to) {
        totals[i] += row.total;
        break;
      }
    }
  }
  return buckets.map((bucket, index) => ({
    from: bucket.from,
    to: bucket.to,
    total: totals[index],
  }));
}
