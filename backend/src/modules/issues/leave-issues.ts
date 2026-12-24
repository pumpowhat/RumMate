import { and, eq, ne } from 'drizzle-orm';
import type { Transaction } from '../../database/database.types.js';
import { issues, roomMembers, users } from '../../database/schema/index.js';

export interface UnassignedIssue {
  id: string;
  title: string;
  location: string;
  /** Name of the member who left. */
  assigneeName: string;
  /** Active members who can assign someone else: the owner and the reporter. */
  managerIds: string[];
}

/**
 * Takes a departing member off the issues they were handling, and
 * returns those so the people who can reassign them are told after the commit.
 * Finished issues keep their assignee as history. Call it once the member is no
 * longer active.
 */
export async function leaveIssues(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<UnassignedIssue[]> {
  const unassigned = await tx
    .update(issues)
    .set({ assigneeMemberId: null })
    .where(
      and(
        eq(issues.roomId, roomId),
        eq(issues.assigneeMemberId, memberId),
        ne(issues.status, 'DONE'),
      ),
    )
    .returning({
      id: issues.id,
      title: issues.title,
      location: issues.location,
      reporterMemberId: issues.reporterMemberId,
    });
  if (unassigned.length === 0) return [];

  const [leaver] = await tx
    .select({ name: users.displayName })
    .from(roomMembers)
    .innerJoin(users, eq(users.id, roomMembers.userId))
    .where(eq(roomMembers.id, memberId));
  const active = await tx
    .select({ id: roomMembers.id, role: roomMembers.role })
    .from(roomMembers)
    .where(
      and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
    );
  return unassigned.map(({ reporterMemberId, ...issue }) => ({
    ...issue,
    assigneeName: leaver.name,
    managerIds: active
      .filter((m) => m.role === 'OWNER' || m.id === reporterMemberId)
      .map((m) => m.id),
  }));
}
