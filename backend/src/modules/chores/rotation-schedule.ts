import {
  currentLocalDate,
  dayNumber,
  type DateRange,
} from '../stays/stay-days.js';

const MS_PER_DAY = 86_400_000;

/** Turns are created at least this many days ahead. */
export const SCHEDULE_DAYS = 28;
/** Rare turns, e.g. every 6 months, are never created further ahead than this. */
const MAX_SCHEDULE_DAYS = 366;

/** A turn every `interval` days, weeks or months, counted from `startDate`. */
export interface Recurrence {
  cadence: 'DAILY' | 'WEEKLY' | 'MONTHLY';
  interval: number;
  /** `YYYY-MM-DD` in Asia/Ho_Chi_Minh. */
  startDate: string;
  /** `HH:mm` or `HH:mm:ss` in Asia/Ho_Chi_Minh. */
  dueTime: string;
}

/** Adds `days` calendar days to a `YYYY-MM-DD` date. */
export function addDays(date: string, days: number): string {
  const ms = (dayNumber(date) + days) * MS_PER_DAY;
  return new Date(ms).toISOString().slice(0, 10);
}

/** Adds months, using the last day of a shorter month (31/01 → 28/02). */
export function addMonths(date: string, months: number): string {
  const [year, month, day] = date.split('-').map(Number);
  const lastDay = new Date(Date.UTC(year, month + months, 0)).getUTCDate();
  return new Date(Date.UTC(year, month - 1 + months, Math.min(day, lastDay)))
    .toISOString()
    .slice(0, 10);
}

/** The deadline of the turn on `date`; Vietnam has no daylight saving time. */
export function computeDueAt(date: string, dueTime: string): Date {
  return new Date(`${date}T${dueTime.slice(0, 5)}:00+07:00`);
}

function turnDate(rule: Recurrence, index: number): string {
  const step = index * rule.interval;
  // Counting from the start date keeps a rule on the 31st from drifting to the 28th.
  if (rule.cadence === 'MONTHLY') return addMonths(rule.startDate, step);
  return addDays(rule.startDate, rule.cadence === 'WEEKLY' ? step * 7 : step);
}

/** The last turn on or before `today`, or the first one. */
function indexAt(rule: Recurrence, today: string): number {
  const [year, month] = today.split('-').map(Number);
  const [startYear, startMonth] = rule.startDate.split('-').map(Number);
  const units =
    rule.cadence === 'MONTHLY'
      ? (year - startYear) * 12 + month - startMonth
      : (dayNumber(today) - dayNumber(rule.startDate)) /
        (rule.cadence === 'WEEKLY' ? 7 : 1);
  return Math.max(0, Math.floor(units / rule.interval));
}

/**
 * Dates of the turns whose deadline is still ahead: every one in the next
 * `SCHEDULE_DAYS` days, and at least `minTurns` so each member has a turn.
 */
export function upcomingDates(
  rule: Recurrence,
  minTurns: number,
  now: Date,
): string[] {
  const today = currentLocalDate(now);
  const first = rule.startDate > today ? rule.startDate : today;
  const dates: string[] = [];
  for (let index = indexAt(rule, today); ; index += 1) {
    const date = turnDate(rule, index);
    if (computeDueAt(date, rule.dueTime) <= now) continue;
    const ahead = dayNumber(date) - dayNumber(first);
    const enough = ahead >= SCHEDULE_DAYS && dates.length >= minTurns;
    const tooFar = ahead > MAX_SCHEDULE_DAYS && dates.length > 0;
    if (enough || tooFar) return dates;
    dates.push(date);
  }
}

export interface Turn {
  date: string;
  /** Null when everyone is away. */
  memberId: string | null;
}

/**
 * README §7.8: gives each date without a turn to the member who has waited
 * longest and is not away that day. Members who have not had a turn go first,
 * in list order. That is the same as moving each assignee to the back of a
 * queue, so a skipped member is next once they are back.
 *
 * `existing` holds the turns already created, oldest first.
 */
export function planTurns(input: {
  dates: readonly string[];
  /** Member IDs in rotation order. */
  members: readonly string[];
  existing: readonly Turn[];
  absences: readonly (DateRange & { memberId: string })[];
}): Turn[] {
  const lastTurn = new Map<string, string>();
  const planned: Turn[] = [];
  let next = 0;
  for (const date of input.dates) {
    let taken = false;
    for (; input.existing[next]?.date <= date; next += 1) {
      const turn = input.existing[next];
      if (turn.memberId) lastTurn.set(turn.memberId, turn.date);
      taken = turn.date === date;
    }
    if (taken) continue;

    let memberId: string | null = null;
    for (const candidate of input.members) {
      const away = input.absences.some(
        (absence) =>
          absence.memberId === candidate &&
          absence.from <= date &&
          absence.to >= date,
      );
      if (away) continue;
      if (
        memberId === null ||
        (lastTurn.get(candidate) ?? '') < (lastTurn.get(memberId) ?? '')
      )
        memberId = candidate;
    }
    if (memberId) lastTurn.set(memberId, date);
    planned.push({ date, memberId });
  }
  return planned;
}
