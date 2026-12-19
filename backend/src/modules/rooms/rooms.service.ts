import { randomUUID } from 'node:crypto';
import {
  ConflictException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { PERMISSIONS } from '../../database/schema/enums.js';
import { memberBalances, roomFunds } from '../../database/schema/finance.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { insertInvite } from '../invites/invite-queries.js';
import { lockOwnedRoom } from './room-lock.js';
import type { CreateRoomDto, UpdateRoomDto } from './rooms.dto.js';

@Injectable()
export class RoomsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  create(userId: string, { name, address, maxMembers }: CreateRoomDto) {
    return this.db.transaction(async (tx) => {
      const ownerMemberId = randomUUID();
      // The owner foreign key is checked at commit, after its membership exists.
      const [room] = await tx
        .insert(rooms)
        .values({ name, address, maxMembers, ownerMemberId })
        .returning();
      const [membership] = await tx
        .insert(roomMembers)
        .values({
          id: ownerMemberId,
          roomId: room.id,
          userId,
          role: 'OWNER',
          permissions: [...PERMISSIONS],
        })
        .returning();
      await tx.insert(memberBalances).values({
        roomId: room.id,
        memberId: membership.id,
        net: 0,
      });
      // A new room starts with a live invite, so the owner can share it right away (F3).
      await insertInvite(tx, room.id, membership.id, new Date());
      return { ...room, membership };
    });
  }

  listForUser(userId: string) {
    const membership = alias(roomMembers, 'membership');
    return this.db
      .select({
        id: rooms.id,
        name: rooms.name,
        role: membership.role,
        memberCount: this.db.$count(
          roomMembers,
          and(
            eq(roomMembers.roomId, rooms.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        ),
        maxMembers: rooms.maxMembers,
      })
      .from(membership)
      .innerJoin(rooms, eq(rooms.id, membership.roomId))
      .where(
        and(
          eq(membership.userId, userId),
          eq(membership.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
        ),
      )
      .orderBy(desc(membership.joinedAt), asc(rooms.id));
  }

  async get(roomId: string) {
    const [result] = await this.db
      .select({
        room: rooms,
        owner: {
          id: roomMembers.id,
          userId: users.id,
          displayName: users.displayName,
          avatarUrl: users.avatarUrl,
          avatarFileId: users.avatarFileId,
        },
        memberCount: this.db.$count(
          roomMembers,
          and(
            eq(roomMembers.roomId, rooms.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        ),
      })
      .from(rooms)
      .innerJoin(roomMembers, eq(roomMembers.id, rooms.ownerMemberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(and(eq(rooms.id, roomId), eq(rooms.status, 'ACTIVE')));

    if (!result) throw new NotFoundException('Room not found');
    const { avatarFileId, avatarUrl, ...owner } = result.owner;
    return {
      ...result.room,
      owner: {
        ...owner,
        avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
      },
      memberCount: result.memberCount,
    };
  }

  update(member: RoomMembership, { name, address, maxMembers }: UpdateRoomDto) {
    return this.db.transaction(async (tx) => {
      const room = await lockOwnedRoom(tx, member);
      if (maxMembers !== undefined) {
        const memberCount = await this.countActiveMembers(tx, room.id);
        if (maxMembers < memberCount) {
          const message =
            'Capacity cannot be lower than the active member count';
          throw new UnprocessableEntityException({
            message,
            details: [{ field: 'maxMembers', message }],
          });
        }
      }
      if (
        name === undefined &&
        address === undefined &&
        maxMembers === undefined
      ) {
        return room;
      }

      const [updated] = await tx
        .update(rooms)
        .set({ name, address, maxMembers })
        .where(eq(rooms.id, room.id))
        .returning();
      return updated;
    });
  }

  async archive(member: RoomMembership): Promise<void> {
    await this.db.transaction(async (tx) => {
      const room = await lockOwnedRoom(tx, member);
      if ((await this.countActiveMembers(tx, room.id)) !== 1) {
        throw new ConflictException('Other active members must leave first');
      }

      const [balance] = await tx
        .select({ net: memberBalances.net })
        .from(memberBalances)
        .where(eq(memberBalances.memberId, member.id))
        .for('update');
      if (balance?.net !== 0) {
        throw new ConflictException(
          'The owner must settle their balance first',
        );
      }

      const [fund] = await tx
        .select({ balance: roomFunds.balance })
        .from(roomFunds)
        .where(eq(roomFunds.roomId, room.id))
        .for('update');
      if (fund && fund.balance !== 0) {
        throw new ConflictException('The room fund must be settled first');
      }

      await tx
        .update(rooms)
        .set({ status: 'ARCHIVED', ownerMemberId: null })
        .where(eq(rooms.id, room.id));
      await tx
        .update(roomMembers)
        .set({ status: 'LEFT', role: 'MEMBER', leftAt: sql`now()` })
        .where(eq(roomMembers.id, member.id));
    });
  }

  private countActiveMembers(tx: Transaction, roomId: string) {
    return tx.$count(
      roomMembers,
      and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
    );
  }
}
