import { dayNumber, type DateRange } from '../stays/stay-days.js';

const MS_PER_DAY = 86_400_000;

/** Adds `days` calendar days to a `YYYY-MM-DD` date. */
export function addDays(date: string, days: number): string {
  const ms = (dayNumber(date) + days) * MS_PER_DAY;
  return new Date(ms).toISOString().slice(0, 10);
}

/** ISO Monday (`YYYY-MM-DD`) of the week containing `date`. */
export function mondayOfWeek(date: string): string {
  const [year, month, day] = date.split('-').map(Number);
  const utcDay = new Date(Date.UTC(year, month - 1, day)).getUTCDay();
  const daysSinceMonday = (utcDay + 6) % 7;
  return addDays(date, -daysSinceMonday);
}

/** Inclusive Monday..Sunday date range for a week starting on `periodStart`. */
export function weekRange(periodStart: string): DateRange {
  return { from: periodStart, to: addDays(periodStart, 6) };
}

/** Normalizes PostgreSQL `HH:mm:ss` or `HH:mm` into `HH:mm`. */
export function normalizeDueTime(dueTime: string): string {
  return dueTime.slice(0, 5);
}

/**
 * Computes the UTC instant for a weekly chore deadline in Asia/Ho_Chi_Minh
 * (`+07:00`, no DST). `dueWeekday` is ISO 1 (Monday) .. 7 (Sunday).
 */
export function computeDueAt(
  periodStart: string,
  dueWeekday: number,
  dueTime: string,
): Date {
  const dueDate = addDays(periodStart, dueWeekday - 1);
  return new Date(`${dueDate}T${normalizeDueTime(dueTime)}:00+07:00`);
}

/** Whether an inclusive absence range overlaps the Monday..Sunday chore week. */
export function absenceOverlapsWeek(
  absence: { startDate: string; endDate: string },
  periodStart: string,
): boolean {
  const { from, to } = weekRange(periodStart);
  return absence.startDate <= to && absence.endDate >= from;
}

/**
 * README §7.8: picks the first member in `queue` who is not absent and moves
 * them to the back of the queue. Skipped absent members keep their positions.
 */
export function pickNextAssignee<T extends { id: string }>(
  queue: readonly T[],
  absentMemberIds: ReadonlySet<string>,
): { assignee: T | null; nextQueue: T[] } {
  const index = queue.findIndex((member) => !absentMemberIds.has(member.id));
  if (index === -1) {
    return { assignee: null, nextQueue: [...queue] };
  }
  const assignee = queue[index];
  return {
    assignee,
    nextQueue: [
      ...queue.slice(0, index),
      ...queue.slice(index + 1),
      assignee,
    ],
  };
}

export interface RosterAssignee {
  id: string;
  name: string;
  avatarUrl: string | null;
}

export interface RosterRotationInput {
  id: string;
  title: string;
  dueWeekday: number;
  dueTime: string;
  enabled: boolean;
  queue: readonly RosterAssignee[];
}

export interface ExistingRotatedChore {
  rotationId: string;
  periodStart: string;
  title: string;
  dueAt: Date;
  assignee: RosterAssignee | null;
}

export interface ProjectedRosterEntry {
  periodStart: string;
  rotationId: string;
  title: string;
  assignee: RosterAssignee | null;
  dueAt: Date;
  projected: boolean;
}

/**
 * Builds the multi-week roster combining already-generated chores (`projected: false`)
 * with simulated upcoming weeks (`projected: true`) using README §7.8.
 */
export function projectRoster(input: {
  rotations: readonly RosterRotationInput[];
  existingChores: readonly ExistingRotatedChore[];
  absences: readonly { memberId: string; startDate: string; endDate: string }[];
  startMonday: string;
  weeks: number;
}): ProjectedRosterEntry[] {
  const byKey = new Map<string, ExistingRotatedChore>();
  for (const chore of input.existingChores) {
    byKey.set(`${chore.rotationId}:${chore.periodStart}`, chore);
  }

  const periodStarts = Array.from({ length: input.weeks }, (_, index) =>
    addDays(input.startMonday, index * 7),
  );
  const absentByPeriod = new Map<string, Set<string>>();
  for (const periodStart of periodStarts) {
    const absent = new Set<string>();
    for (const absence of input.absences) {
      if (absenceOverlapsWeek(absence, periodStart)) {
        absent.add(absence.memberId);
      }
    }
    absentByPeriod.set(periodStart, absent);
  }

  const entries: ProjectedRosterEntry[] = [];
  for (const rotation of input.rotations) {
    let simQueue = [...rotation.queue];
    for (const periodStart of periodStarts) {
      const existing = byKey.get(`${rotation.id}:${periodStart}`);
      if (existing) {
        entries.push({
          periodStart,
          rotationId: rotation.id,
          title: existing.title,
          assignee: existing.assignee,
          dueAt: existing.dueAt,
          projected: false,
        });
        continue;
      }
      if (!rotation.enabled) continue;
      const absent = absentByPeriod.get(periodStart) ?? new Set<string>();
      const { assignee, nextQueue } = pickNextAssignee(simQueue, absent);
      simQueue = nextQueue;
      entries.push({
        periodStart,
        rotationId: rotation.id,
        title: rotation.title,
        assignee,
        dueAt: computeDueAt(periodStart, rotation.dueWeekday, rotation.dueTime),
        projected: true,
      });
    }
  }

  entries.sort(
    (a, b) =>
      a.periodStart.localeCompare(b.periodStart) ||
      a.dueAt.getTime() - b.dueAt.getTime() ||
      a.rotationId.localeCompare(b.rotationId),
  );
  return entries;
}
