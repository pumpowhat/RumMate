import { randomBytes } from 'node:crypto';
import {
  ConflictException,
  ForbiddenException,
  GoneException,
  ServiceUnavailableException,
} from '@nestjs/common';
import { and, eq } from 'drizzle-orm';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  invites,
  joinRequests,
  roomMembers,
  rooms,
} from '../../database/schema/rooms.js';

type Invite = typeof invites.$inferSelect;

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const INVITE_LIFETIME_MS = 24 * 60 * 60 * 1000;

function newCode() {
  const chars = Array.from(randomBytes(12), (byte) => CODE_ALPHABET[byte & 31]);
  const groups = [0, 4, 8].map((start) =>
    chars.slice(start, start + 4).join(''),
  );
  return `RUM-${groups.join('-')}`;
}

/** Inserts a fresh 24-hour code; the caller revokes any previous one in the same transaction. */
export async function insertInvite(
  tx: Transaction,
  roomId: string,
  createdByMemberId: string,
  now: Date,
  maxUses?: number,
): Promise<Invite> {
  for (let attempt = 0; attempt < 3; attempt++) {
    const [invite] = await tx
      .insert(invites)
      .values({
        roomId,
        createdByMemberId,
        code: newCode(),
        createdAt: now,
        expiresAt: new Date(now.getTime() + INVITE_LIFETIME_MS),
        maxUses,
      })
      .onConflictDoNothing({ target: invites.code })
      .returning();
    if (invite) return invite;
  }
  throw new ServiceUnavailableException();
}

export function inviteUnavailable() {
  return new GoneException('Invite code is no longer valid');
}

export function isLiveInvite(invite: Invite, now: Date) {
  return invite.status === 'ACTIVE' && invite.expiresAt > now;
}

export async function hasInviteUses(
  db: Database | Transaction,
  invite: Invite,
) {
  return (
    invite.maxUses === null ||
    (await db.$count(
      joinRequests,
      and(
        eq(joinRequests.roomId, invite.roomId),
        eq(joinRequests.inviteId, invite.id),
      ),
    )) < invite.maxUses
  );
}

export async function lockRoom(tx: Transaction, roomId: string) {
  const [room] = await tx
    .select({
      id: rooms.id,
      status: rooms.status,
      maxMembers: rooms.maxMembers,
      defaultDeposit: rooms.defaultDeposit,
    })
    .from(rooms)
    .where(eq(rooms.id, roomId))
    .for('update');
  return room;
}

export async function requireApprover(tx: Transaction, actor: RoomMembership) {
  const [member] = await tx
    .select({ role: roomMembers.role, permissions: roomMembers.permissions })
    .from(roomMembers)
    .where(
      and(
        eq(roomMembers.id, actor.id),
        eq(roomMembers.roomId, actor.roomId),
        eq(roomMembers.status, 'ACTIVE'),
      ),
    )
    .for('share');
  if (
    !member ||
    (member.role !== 'OWNER' &&
      !member.permissions.includes(Permission.MemberApprove))
  ) {
    throw new ForbiddenException();
  }
}

export async function requireNonMember(
  tx: Transaction,
  roomId: string,
  userId: string,
) {
  if (
    await tx.$count(
      roomMembers,
      and(
        eq(roomMembers.roomId, roomId),
        eq(roomMembers.status, 'ACTIVE'),
        eq(roomMembers.userId, userId),
      ),
    )
  ) {
    throw new ConflictException('Already a member of this room');
  }
}

export async function requireRoomCapacity(
  tx: Transaction,
  roomId: string,
  maxMembers: number,
) {
  const count = await tx.$count(
    roomMembers,
    and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
  );
  if (count >= maxMembers) {
    throw new ConflictException('Room is full');
  }
}

export const joinRequestFields = {
  id: joinRequests.id,
  roomId: joinRequests.roomId,
  userId: joinRequests.userId,
  source: joinRequests.source,
  status: joinRequests.status,
  requestedAt: joinRequests.requestedAt,
  expiresAt: joinRequests.expiresAt,
  resolvedAt: joinRequests.resolvedAt,
  reviewedByMemberId: joinRequests.reviewedByMemberId,
  rejectReason: joinRequests.rejectReason,
};
