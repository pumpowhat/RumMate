import { randomBytes } from 'node:crypto';
import {
  ForbiddenException,
  Injectable,
  NotFoundException,
  ServiceUnavailableException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, eq } from 'drizzle-orm';
import { toBuffer } from 'qrcode';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database } from '../../database/database.types.js';
import { invites, roomMembers, rooms } from '../../database/schema/rooms.js';
import {
  hasInviteUses,
  inviteUnavailable,
  isLiveInvite,
  lockRoom,
  requireApprover,
} from './invite-queries.js';
import type { InviteResponseDto } from './invites.dto.js';

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const INVITE_LIFETIME_MS = 24 * 60 * 60 * 1000;

function newCode() {
  const chars = Array.from(randomBytes(12), (byte) => CODE_ALPHABET[byte & 31]);
  const groups = [0, 4, 8].map((start) =>
    chars.slice(start, start + 4).join(''),
  );
  return `RUM-${groups.join('-')}`;
}

function inviteResponse({
  code,
  expiresAt,
  maxUses,
}: typeof invites.$inferSelect): InviteResponseDto {
  return {
    code,
    expiresAt,
    maxUses,
    link: `roommate://join?code=${encodeURIComponent(code)}`,
  };
}

@Injectable()
export class InvitesService {
  constructor(@InjectDrizzle() private readonly db: Database) {}

  create(actor: RoomMembership, maxUses?: number): Promise<InviteResponseDto> {
    return this.db.transaction(async (tx) => {
      const room = await lockRoom(tx, actor.roomId);
      if (room?.status !== 'ACTIVE') throw new ForbiddenException();
      await requireApprover(tx, actor);
      const now = new Date();
      await tx
        .update(invites)
        .set({ status: 'REVOKED', revokedAt: now })
        .where(and(eq(invites.roomId, room.id), eq(invites.status, 'ACTIVE')));

      // A collision must not leave the previous code revoked without a replacement.
      for (let attempt = 0; attempt < 3; attempt++) {
        const [invite] = await tx
          .insert(invites)
          .values({
            roomId: room.id,
            createdByMemberId: actor.id,
            code: newCode(),
            createdAt: now,
            expiresAt: new Date(now.getTime() + INVITE_LIFETIME_MS),
            maxUses,
          })
          .onConflictDoNothing({ target: invites.code })
          .returning();
        if (invite) return inviteResponse(invite);
      }
      throw new ServiceUnavailableException();
    });
  }

  async current(roomId: string): Promise<InviteResponseDto> {
    const [row] = await this.db
      .select({ invite: invites })
      .from(invites)
      .innerJoin(rooms, eq(rooms.id, invites.roomId))
      .where(
        and(
          eq(invites.roomId, roomId),
          eq(invites.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
        ),
      );
    if (
      !row ||
      !isLiveInvite(row.invite, new Date()) ||
      !(await hasInviteUses(this.db, row.invite))
    ) {
      throw new NotFoundException('No usable invite found');
    }
    return inviteResponse(row.invite);
  }

  async qr(userId: string, code: string): Promise<Buffer> {
    const [row] = await this.db
      .select({
        invite: invites,
        roomStatus: rooms.status,
        memberId: roomMembers.id,
      })
      .from(invites)
      .innerJoin(rooms, eq(rooms.id, invites.roomId))
      .leftJoin(
        roomMembers,
        and(
          eq(roomMembers.roomId, invites.roomId),
          eq(roomMembers.userId, userId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .where(eq(invites.code, code.trim().toUpperCase()));
    if (!row) throw new NotFoundException('Invite code not found');
    if (!row.memberId) throw new ForbiddenException();
    if (
      row.roomStatus !== 'ACTIVE' ||
      !isLiveInvite(row.invite, new Date()) ||
      !(await hasInviteUses(this.db, row.invite))
    ) {
      throw inviteUnavailable();
    }
    return toBuffer(inviteResponse(row.invite).link, {
      type: 'png',
      width: 256,
    });
  }
}
