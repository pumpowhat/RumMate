import { and, asc, eq, gt, gte, inArray, isNull, notExists } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import {
  choreRotationMembers,
  choreRotations,
  choreSubmissions,
  choreSwapRequests,
  chores,
} from '../../database/schema/household.js';
import { roomMembers } from '../../database/schema/rooms.js';
import { absences } from '../../database/schema/stays.js';
import { currentLocalDate } from '../stays/stay-days.js';
import { swapsOf } from './chore-swap-requests.js';
import {
  addDays,
  computeDueAt,
  planTurns,
  upcomingDates,
} from './rotation-schedule.js';

type Rotation = typeof choreRotations.$inferSelect;

/** A chore created for one turn of a rotation. */
export interface CreatedTurn {
  id: string;
  dueAt: Date;
  assigneeMemberId: string | null;
}

/**
 * These functions work on the caller's transaction, which must hold a lock on
 * the room (shared is enough) so members cannot leave halfway.
 */

/** Locks a rotation that has not been deleted. */
export async function lockRotation(tx: Transaction, id: string) {
  const [rotation] = await tx
    .select()
    .from(choreRotations)
    .where(and(eq(choreRotations.id, id), isNull(choreRotations.deletedAt)))
    .for('update');
  return rotation as Rotation | undefined;
}

/** Active members of a rotation, in rotation order. */
export async function rotationMemberIds(tx: Transaction, rotationId: string) {
  const rows = await tx
    .select({ id: choreRotationMembers.memberId })
    .from(choreRotationMembers)
    .innerJoin(roomMembers, eq(roomMembers.id, choreRotationMembers.memberId))
    .where(
      and(
        eq(choreRotationMembers.rotationId, rotationId),
        eq(roomMembers.status, 'ACTIVE'),
      ),
    )
    .orderBy(asc(choreRotationMembers.position));
  return rows.map((row) => row.id);
}

/**
 * Creates the missing upcoming chores of a locked rotation. Running it again
 * creates nothing: a day that already has a chore, even a deleted one, is done.
 */
export async function createTurns(
  tx: Transaction,
  rotation: Rotation,
  now: Date,
): Promise<CreatedTurn[]> {
  if (!rotation.enabled) return [];
  const members = await rotationMemberIds(tx, rotation.id);
  if (members.length === 0) return [];
  const dates = upcomingDates(rotation, members.length, now);

  const existing = await tx
    .select({ date: chores.periodStart, memberId: chores.assigneeMemberId })
    .from(chores)
    .where(
      and(
        eq(chores.rotationId, rotation.id),
        gte(chores.periodStart, rotation.queueSince),
      ),
    )
    .orderBy(asc(chores.periodStart));
  const away = await tx
    .select({
      memberId: absences.memberId,
      from: absences.startDate,
      to: absences.endDate,
    })
    .from(absences)
    .where(
      and(
        eq(absences.status, 'APPROVED'),
        inArray(absences.memberId, members),
        gte(absences.endDate, dates[0]),
      ),
    );
  const turns = planTurns({
    dates,
    members,
    existing: existing.map(({ date, memberId }) => ({ date: date!, memberId })),
    absences: away,
  });
  if (turns.length === 0) return [];

  const created = await tx
    .insert(chores)
    .values(
      turns.map(({ date, memberId }) => ({
        roomId: rotation.roomId,
        rotationId: rotation.id,
        periodStart: date,
        assignedByMemberId: rotation.createdByMemberId,
        assigneeMemberId: memberId,
        title: rotation.title,
        description: rotation.description,
        priority: rotation.priority,
        dueAt: computeDueAt(date, rotation.dueTime),
      })),
    )
    .onConflictDoNothing({ target: [chores.rotationId, chores.periodStart] })
    .returning({
      id: chores.id,
      dueAt: chores.dueAt,
      assigneeMemberId: chores.assigneeMemberId,
    });
  return created.sort((a, b) => a.dueAt.getTime() - b.dueAt.getTime());
}

/**
 * Removes the turns that are still ahead and not started; past ones stay, and
 * so does a turn sent back for a redo, with its submission history (F22).
 * Swap requests for a removed turn go with it.
 */
export async function clearTurns(
  tx: Transaction,
  rotationId: string,
  now: Date,
  from = currentLocalDate(now),
) {
  const turns = await tx
    .select({ id: chores.id })
    .from(chores)
    .where(
      and(
        eq(chores.rotationId, rotationId),
        eq(chores.status, 'TODO'),
        isNull(chores.deletedAt),
        gt(chores.dueAt, now),
        gte(chores.periodStart, from),
        notExists(
          tx
            .select({ id: choreSubmissions.id })
            .from(choreSubmissions)
            .where(eq(choreSubmissions.choreId, chores.id)),
        ),
      ),
    )
    .orderBy(asc(chores.id))
    .for('update');
  if (turns.length === 0) return;
  const ids = turns.map((turn) => turn.id);
  await tx.delete(choreSwapRequests).where(swapsOf(ids));
  await tx.delete(chores).where(inArray(chores.id, ids));
}

/** Replaces the upcoming turns after the rule or its members changed. */
export async function rebuildTurns(
  tx: Transaction,
  rotation: Rotation,
  now: Date,
  restartOrder = false,
): Promise<CreatedTurn[]> {
  const today = currentLocalDate(now);
  const [first] = upcomingDates(rotation, 1, now);
  // Today's turn stays unless the new rule has one today as well.
  const from = first === today ? today : addDays(today, 1);
  await clearTurns(tx, rotation.id, now, rotation.enabled ? from : today);
  if (restartOrder) {
    await tx
      .update(choreRotations)
      .set({ queueSince: first })
      .where(eq(choreRotations.id, rotation.id));
    rotation = { ...rotation, queueSince: first };
  }
  return createTurns(tx, rotation, now);
}

/**
 * Takes a departing member out of every rotation and gives their upcoming
 * turns to the others (F6). Call it after the membership stops being active.
 */
export async function leaveRotations(
  tx: Transaction,
  memberId: string,
  now = new Date(),
) {
  const left = await tx
    .delete(choreRotationMembers)
    .where(eq(choreRotationMembers.memberId, memberId))
    .returning({ rotationId: choreRotationMembers.rotationId });
  for (const { rotationId } of left.sort((a, b) =>
    a.rotationId.localeCompare(b.rotationId),
  )) {
    const rotation = await lockRotation(tx, rotationId);
    if (rotation) await rebuildTurns(tx, rotation, now);
  }
}
