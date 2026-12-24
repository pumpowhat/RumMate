import { addDays, addMonths } from '../chores/rotation-schedule.js';
import { dayNumber, monthRange, type DateRange } from '../stays/stay-days.js';

export type ChargeCycle = 'MONTHLY' | 'WEEKLY';

/** When a recurring charge is due (README §6.2, `RECURRING_CHARGE`). */
export interface ChargeRule {
  cycle: ChargeCycle;
  /** Day of the month (a short month uses its last day), or ISO weekday. */
  dueDay: number;
  startsOn: string;
  endsOn: string | null;
  /** Periods due before this date are skipped, e.g. those of a pause. */
  resumedOn: string | null;
}

/** Dates are local (Asia/Ho_Chi_Minh), written as `YYYY-MM-DD`. */
export interface ChargePeriod {
  /** First day of the month, or Monday of the week. */
  periodStart: string;
  dueOn: string;
}

type Cycle = Pick<ChargeRule, 'cycle' | 'dueDay'>;

/** The period that contains `date`. */
export function periodAt(rule: Cycle, date: string): ChargePeriod {
  if (rule.cycle === 'WEEKLY') {
    // 1970-01-01 was a Thursday, so day 0 is 3 days after a Monday.
    const periodStart = addDays(date, -((dayNumber(date) + 3) % 7));
    return { periodStart, dueOn: addDays(periodStart, rule.dueDay - 1) };
  }
  const { from, to } = monthRange(date.slice(0, 7));
  const dueOn = addDays(from, rule.dueDay - 1);
  return { periodStart: from, dueOn: dueOn < to ? dueOn : to };
}

/** Every day of the period, for a split by days of stay. */
export function periodRange(
  cycle: ChargeCycle,
  periodStart: string,
): DateRange {
  return cycle === 'WEEKLY'
    ? { from: periodStart, to: addDays(periodStart, 6) }
    : monthRange(periodStart.slice(0, 7));
}

/** The first date a period of this charge may be due. */
function firstDate(rule: ChargeRule): string {
  return rule.resumedOn && rule.resumedOn > rule.startsOn
    ? rule.resumedOn
    : rule.startsOn;
}

/** The charge's periods in order, after the last one already created. */
function* periodsAfter(
  rule: ChargeRule,
  lastPeriodStart: string | null,
): Generator<ChargePeriod> {
  const from = firstDate(rule);
  const next = (periodStart: string) =>
    periodAt(
      rule,
      rule.cycle === 'WEEKLY'
        ? addDays(periodStart, 7)
        : addMonths(periodStart, 1),
    );
  let period = periodAt(rule, from);
  while (
    period.dueOn < from ||
    (lastPeriodStart !== null && period.periodStart <= lastPeriodStart)
  ) {
    period = next(period.periodStart);
  }
  while (rule.endsOn === null || period.dueOn <= rule.endsOn) {
    yield period;
    period = next(period.periodStart);
  }
}

/** The next period to create, or null when the charge has ended by then. */
export function nextPeriod(
  rule: ChargeRule,
  lastPeriodStart: string | null,
): ChargePeriod | null {
  return periodsAfter(rule, lastPeriodStart).next().value ?? null;
}

/** The missing periods due on or before `until`, also after some downtime. */
export function periodsDueBy(
  rule: ChargeRule,
  lastPeriodStart: string | null,
  until: string,
): ChargePeriod[] {
  const periods: ChargePeriod[] = [];
  for (const period of periodsAfter(rule, lastPeriodStart)) {
    if (period.dueOn > until) break;
    periods.push(period);
  }
  return periods;
}

/** `Tiền phòng · T12/2026`, or `Phí rác · tuần 21/12` for a weekly charge. */
export function periodTitle(
  name: string,
  cycle: ChargeCycle,
  periodStart: string,
): string {
  const [year, month, day] = periodStart.split('-');
  return cycle === 'WEEKLY'
    ? `${name} · tuần ${day}/${month}`
    : `${name} · T${Number(month)}/${year}`;
}
