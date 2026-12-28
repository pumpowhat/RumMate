import type { RoomMembership } from '../../common/guards/access.types.js';

export const VN_TIME_ZONE = 'Asia/Ho_Chi_Minh';
const VN_OFFSET_MS = 7 * 60 * 60 * 1000;
const MONTH_PATTERN = /^(\d{4})-(0[1-9]|1[0-2])$/;

export interface MonthBounds {
  /** Inclusive start of the month at 00:00:00+07:00. */
  start: Date;
  /** Exclusive start of the next month at 00:00:00+07:00. */
  end: Date;
}

export function isValidMonth(value: string): boolean {
  return MONTH_PATTERN.test(value);
}

/** Exact UTC instants for `[YYYY-MM-01 00:00+07, nextMonth-01 00:00+07)`. */
export function parseMonthBounds(month: string): MonthBounds {
  const match = MONTH_PATTERN.exec(month);
  if (!match) {
    throw new Error(`Invalid month: ${month}`);
  }
  const year = Number(match[1]);
  const monthIndex = Number(match[2]) - 1;
  const start = new Date(Date.UTC(year, monthIndex, 1) - VN_OFFSET_MS);
  const end = new Date(Date.UTC(year, monthIndex + 1, 1) - VN_OFFSET_MS);
  return { start, end };
}

/**
 * Whether an event falls in `[bounds.start, bounds.end)`.
 * An event ending right at `bounds.start` (00:00 on the 1st) belongs only to the
 * previous month; one that starts before and ends strictly after `bounds.start`
 * overlaps this month as well.
 */
export function overlapsMonth(
  startsAt: Date,
  endsAt: Date | null,
  bounds: MonthBounds,
): boolean {
  if (startsAt >= bounds.end) return false;
  if (startsAt >= bounds.start) return true;
  return endsAt !== null && endsAt > bounds.start;
}

export function isValidTimeRange(startsAt: Date, endsAt: Date | null): boolean {
  return endsAt === null || endsAt.getTime() > startsAt.getTime();
}

export function canManageEvent(
  actor: Pick<RoomMembership, 'id' | 'role'>,
  event: { creatorMemberId: string },
): boolean {
  return actor.role === 'OWNER' || actor.id === event.creatorMemberId;
}

/** Reset reminder markers whenever the start time or reminder lead changes. */
export function shouldResetEventReminders(
  before: { startsAt: Date; remindBeforeMin: number | null },
  after: { startsAt: Date; remindBeforeMin: number | null },
): boolean {
  return (
    before.startsAt.getTime() !== after.startsAt.getTime() ||
    before.remindBeforeMin !== after.remindBeforeMin
  );
}

export function dedupeMemberIds(ids: readonly string[]): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of ids) {
    const id = raw.toLowerCase();
    if (!seen.has(id)) {
      seen.add(id);
      result.push(id);
    }
  }
  return result;
}

const vnDateTimeFormatter = new Intl.DateTimeFormat('en-GB', {
  timeZone: VN_TIME_ZONE,
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
});

/** Formats an instant as `HH:mm · dd/MM/yyyy` in `Asia/Ho_Chi_Minh`. */
export function formatEventTimeVn(date: Date): string {
  const parts = Object.fromEntries(
    vnDateTimeFormatter
      .formatToParts(date)
      .map((part) => [part.type, part.value]),
  );
  return `${parts.hour}:${parts.minute} · ${parts.day}/${parts.month}/${parts.year}`;
}
