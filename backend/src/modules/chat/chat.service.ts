import {
  BadRequestException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, inArray, isNull, sql, type SQL } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  chatReadStates,
  files,
  messageAttachments,
  messageReactions,
  messages,
  roomMembers,
  users,
} from '../../database/schema/index.js';
import type {
  ListMessagesDto,
  MessageDto,
  SendMessageDto,
} from './chat.dto.js';

const reply = alias(messages, 'reply');
const activeMessage = (id: string) =>
  and(eq(messages.id, id), isNull(messages.deletedAt));

@Injectable()
export class ChatService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly memberships: RoomMembershipReader,
  ) {}

  async list(member: RoomMembership, { before, limit }: ListMessagesDto) {
    let olderThan: SQL | undefined;
    if (before) {
      const cursor = await this.inRoom(this.db, member.roomId, before);
      if (!cursor) throw new BadRequestException('Invalid before message');
      olderThan = sql`(${messages.createdAt}, ${messages.id}) < (${cursor.createdAt}, ${cursor.id})`;
    }
    return this.readMessages(this.db, member, olderThan, limit);
  }

  async send(member: RoomMembership, dto: SendMessageDto) {
    const content = dto.content?.trim() || null;
    const fileIds = dto.fileIds ?? [];
    if (dto.type === 'TEXT' && (!content || fileIds.length)) {
      throw new BadRequestException(
        'Text messages require content and cannot attach files',
      );
    }
    if (dto.type === 'IMAGE' && !fileIds.length) {
      throw new BadRequestException('Image messages require at least one file');
    }

    return this.db.transaction(async (tx) => {
      if (dto.replyToMessageId) {
        const original = await this.inRoom(
          tx,
          member.roomId,
          dto.replyToMessageId,
        );
        if (!original || original.deletedAt) {
          throw new UnprocessableEntityException(
            'Reply target must be available in this room',
          );
        }
      }
      if (fileIds.length) {
        const attachments = await tx
          .select({ id: files.id })
          .from(files)
          .where(
            and(eq(files.roomId, member.roomId), inArray(files.id, fileIds)),
          );
        if (attachments.length !== fileIds.length) {
          throw new UnprocessableEntityException(
            'All attached files must belong to this room',
          );
        }
      }

      const [{ id }] = await tx
        .insert(messages)
        .values({
          roomId: member.roomId,
          senderMemberId: member.id,
          type: dto.type,
          content,
          replyToMessageId: dto.replyToMessageId,
        })
        .returning({ id: messages.id });

      if (fileIds.length) {
        await tx.insert(messageAttachments).values(
          fileIds.map((fileId, index) => ({
            messageId: id,
            roomId: member.roomId,
            fileId,
            position: index + 1,
          })),
        );
      }

      const [message] = await this.readMessages(
        tx,
        member,
        eq(messages.id, id),
        1,
      );
      return message;
    });
  }

  async react(userId: string, id: string, emoji: string) {
    const member = await this.memberForMessage(userId, id);
    return this.db.transaction(async (tx) => {
      const [message] = await tx
        .select({ id: messages.id })
        .from(messages)
        .where(activeMessage(id))
        .for('update');
      if (!message) throw new NotFoundException('Message not found');

      const reactionKey = and(
        eq(messageReactions.messageId, id),
        eq(messageReactions.memberId, member.id),
      );
      const [removed] = await tx
        .delete(messageReactions)
        .where(and(reactionKey, eq(messageReactions.emoji, emoji)))
        .returning({ memberId: messageReactions.memberId });
      if (removed) return { reaction: null };

      await tx
        .insert(messageReactions)
        .values({
          messageId: id,
          roomId: member.roomId,
          memberId: member.id,
          emoji,
        })
        .onConflictDoUpdate({
          target: [messageReactions.messageId, messageReactions.memberId],
          set: { emoji, createdAt: sql`now()` },
        });
      return { reaction: { memberId: member.id, emoji } };
    });
  }

  async pin(userId: string, id: string) {
    const member = await this.memberForMessage(userId, id);
    if (member.role !== 'OWNER')
      throw new ForbiddenException('Only the room owner can pin messages');

    const [updated] = await this.db
      .update(messages)
      .set({
        pinnedAt: sql`case when ${messages.pinnedAt} is null then now() end`,
        pinnedByMemberId: sql`case when ${messages.pinnedAt} is null then ${member.id}::uuid end`,
      })
      .where(activeMessage(id))
      .returning({
        pinnedAt: messages.pinnedAt,
        pinnedByMemberId: messages.pinnedByMemberId,
      });
    if (!updated) throw new NotFoundException('Message not found');
    const { pinnedAt, pinnedByMemberId } = updated;
    return {
      pin: pinnedAt && pinnedByMemberId ? { pinnedAt, pinnedByMemberId } : null,
    };
  }

  async read(member: RoomMembership, id: string) {
    const target = await this.inRoom(this.db, member.roomId, id);
    if (!target || target.deletedAt)
      throw new UnprocessableEntityException(
        'Read target must be available in this room',
      );

    await this.db
      .insert(chatReadStates)
      .values({
        memberId: member.id,
        roomId: member.roomId,
        lastReadMessageId: target.id,
      })
      .onConflictDoUpdate({
        target: chatReadStates.memberId,
        set: { lastReadMessageId: target.id, updatedAt: sql`now()` },
        setWhere: sql`(${target.createdAt}, ${target.id}::uuid) > (
        select ${messages.createdAt}, ${messages.id}
        from ${messages}
        where ${messages.id} = ${chatReadStates.lastReadMessageId}
      )`,
      });
    const [state] = await this.db
      .select({
        lastReadMessageId: chatReadStates.lastReadMessageId,
        updatedAt: chatReadStates.updatedAt,
      })
      .from(chatReadStates)
      .where(eq(chatReadStates.memberId, member.id));
    return state;
  }

  private async inRoom(db: Database | Transaction, roomId: string, id: string) {
    const [message] = await db
      .select({
        id: messages.id,
        createdAt: messages.createdAt,
        deletedAt: messages.deletedAt,
      })
      .from(messages)
      .where(and(eq(messages.roomId, roomId), eq(messages.id, id)));
    return message;
  }

  private async memberForMessage(userId: string, id: string) {
    const [message] = await this.db
      .select({ roomId: messages.roomId })
      .from(messages)
      .where(activeMessage(id));
    if (!message) throw new NotFoundException('Message not found');
    const member = await this.memberships.findActiveMember(
      message.roomId,
      userId,
    );
    if (!member)
      throw new ForbiddenException('Active room membership is required');
    return member;
  }

  private async readMessages(
    db: Database | Transaction,
    member: RoomMembership,
    condition: SQL | undefined,
    limit: number,
  ): Promise<MessageDto[]> {
    const rows = await db
      .select({
        id: messages.id,
        roomId: messages.roomId,
        type: messages.type,
        content: messages.content,
        createdAt: messages.createdAt,
        pinnedAt: messages.pinnedAt,
        pinnedByMemberId: messages.pinnedByMemberId,
        sender: {
          memberId: roomMembers.id,
          userId: users.id,
          displayName: users.displayName,
          avatarUrl: users.avatarUrl,
        },
        replyTo: { id: reply.id, type: reply.type, content: reply.content },
      })
      .from(messages)
      .leftJoin(roomMembers, eq(roomMembers.id, messages.senderMemberId))
      .leftJoin(users, eq(users.id, roomMembers.userId))
      .leftJoin(
        reply,
        and(eq(reply.id, messages.replyToMessageId), isNull(reply.deletedAt)),
      )
      .where(
        and(
          eq(messages.roomId, member.roomId),
          isNull(messages.deletedAt),
          condition,
        ),
      )
      .orderBy(desc(messages.createdAt), desc(messages.id))
      .limit(limit);
    if (!rows.length) return [];

    const ids = rows.map(({ id }) => id);
    const [attachments, reactions] = await Promise.all([
      db
        .select({
          messageId: messageAttachments.messageId,
          fileId: messageAttachments.fileId,
        })
        .from(messageAttachments)
        .where(inArray(messageAttachments.messageId, ids))
        .orderBy(messageAttachments.position),
      db
        .select({
          messageId: messageReactions.messageId,
          memberId: messageReactions.memberId,
          emoji: messageReactions.emoji,
        })
        .from(messageReactions)
        .where(inArray(messageReactions.messageId, ids))
        .orderBy(messageReactions.createdAt, messageReactions.memberId),
    ]);
    const attachmentsByMessage = groupByMessage(attachments);
    const reactionsByMessage = groupByMessage(reactions);
    return rows.map(({ pinnedAt, pinnedByMemberId, sender, ...message }) => ({
      ...message,
      sender:
        sender?.memberId && sender.userId && sender.displayName != null
          ? {
              memberId: sender.memberId,
              userId: sender.userId,
              displayName: sender.displayName,
              avatarUrl: sender.avatarUrl,
            }
          : null,
      isMine: sender?.memberId === member.id,
      pin: pinnedAt && pinnedByMemberId ? { pinnedAt, pinnedByMemberId } : null,
      attachments: (attachmentsByMessage.get(message.id) ?? []).map(
        ({ fileId }) => ({ fileId }),
      ),
      reactions: (reactionsByMessage.get(message.id) ?? []).map(
        ({ memberId, emoji }) => ({ memberId, emoji }),
      ),
    }));
  }
}

function groupByMessage<T extends { messageId: string }>(rows: T[]) {
  const grouped = new Map<string, T[]>();
  for (const row of rows) {
    const group = grouped.get(row.messageId);
    if (group) group.push(row);
    else grouped.set(row.messageId, [row]);
  }
  return grouped;
}
