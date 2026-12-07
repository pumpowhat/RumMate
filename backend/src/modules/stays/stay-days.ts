/**
 * Day counting for splits by days of stay (README §7.2). Dates are local
 * calendar dates in Asia/Ho_Chi_Minh written as `YYYY-MM-DD`, and every
 * range includes both ends.
 */

export interface DateRange {
  from: string;
  to: string;
}

const MS_PER_DAY = 86_400_000;

/** Days since 1970-01-01 for a `YYYY-MM-DD` date. */
export function dayNumber(date: string): number {
  const [year, month, day] = date.split('-').map(Number);
  return Date.UTC(year, month - 1, day) / MS_PER_DAY;
}

/** Number of days in an inclusive range, or 0 when it is empty. */
export function rangeLength(range: DateRange): number {
  return Math.max(0, dayNumber(range.to) - dayNumber(range.from) + 1);
}

function overlap(a: DateRange, b: DateRange): number {
  const from = Math.max(dayNumber(a.from), dayNumber(b.from));
  const to = Math.min(dayNumber(a.to), dayNumber(b.to));
  return Math.max(0, to - from + 1);
}

/**
 * Days a member is present in `period`: the days from `stayStart` (move-in
 * date, or the local join date) to the end of the period, minus approved
 * absences. Approved absences of one member never overlap (the
 * `absences_no_overlap` constraint), so their days can be summed.
 */
export function presentDays(
  period: DateRange,
  stayStart: string,
  approvedAbsences: DateRange[],
): number {
  const stay: DateRange = {
    from:
      dayNumber(stayStart) > dayNumber(period.from) ? stayStart : period.from,
    to: period.to,
  };
  const absent = approvedAbsences.reduce(
    (sum, absence) => sum + overlap(stay, absence),
    0,
  );
  return Math.max(0, rangeLength(stay) - absent);
}

/** The first and last day of a `YYYY-MM` month. */
export function monthRange(month: string): DateRange {
  const [year, monthIndex] = month.split('-').map(Number);
  const last = new Date(Date.UTC(year, monthIndex, 0)).getUTCDate();
  return {
    from: `${month}-01`,
    to: `${month}-${String(last).padStart(2, '0')}`,
  };
}

/** The current local month in Asia/Ho_Chi_Minh, as `YYYY-MM`. */
export function currentLocalMonth(now = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Ho_Chi_Minh',
    year: 'numeric',
    month: '2-digit',
  }).format(now);
}

/** Today in Asia/Ho_Chi_Minh, as `YYYY-MM-DD`. */
export function currentLocalDate(now = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Ho_Chi_Minh',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now);
}

/** Whether `value` is a real calendar date written as `YYYY-MM-DD`. */
export function isLocalDate(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return false;
  }
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  return (
    date.getUTCFullYear() === year &&
    date.getUTCMonth() === month - 1 &&
    date.getUTCDate() === day
  );
}
