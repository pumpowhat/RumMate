import {
  BadRequestException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import {
  and,
  desc,
  eq,
  inArray,
  isNotNull,
  isNull,
  sql,
  type SQL,
} from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  chatReadStates,
  expenses,
  files,
  messageAttachments,
  messageReactions,
  messages,
  polls,
  receiptScans,
  roomMembers,
  rooms,
  users,
  votes,
} from '../../database/schema/index.js';
import type {
  ChatStateDto,
  ListMessagesDto,
  MessageDto,
  PinnedMessageDto,
  SendMessageDto,
} from './chat.dto.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { ChatGateway } from './chat.gateway.js';

const reply = alias(messages, 'reply');
const expensePayer = alias(roomMembers, 'expense_payer');
const expensePayerUser = alias(users, 'expense_payer_user');
const activeMessage = (id: string) =>
  and(eq(messages.id, id), isNull(messages.deletedAt));

@Injectable()
export class ChatService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly memberships: RoomMembershipReader,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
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

  async state(member: RoomMembership): Promise<ChatStateDto> {
    const [pinnedMessage, readers] = await Promise.all([
      this.pinnedMessage(this.db, member.roomId),
      this.readers(
        and(
          eq(chatReadStates.roomId, member.roomId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      ),
    ]);
    return {
      memberId: member.id,
      canPin: member.role === 'OWNER',
      pinnedMessage,
      readers,
    };
  }

  async send(member: RoomMembership, dto: SendMessageDto) {
    const content = dto.content?.trim() || null;
    const fileIds = dto.fileIds ?? [];
    const expenseId = dto.expenseId?.toLowerCase();
    if (dto.type === 'EXPENSE_CARD' && (!expenseId || fileIds.length)) {
      throw new BadRequestException(
        'Expense cards require an expenseId and cannot attach files',
      );
    }
    if (dto.type !== 'EXPENSE_CARD' && expenseId) {
      throw new BadRequestException(
        'Only expense cards can include an expenseId',
      );
    }
    if (dto.type === 'TEXT' && (!content || fileIds.length)) {
      throw new BadRequestException(
        'Text messages require content and cannot attach files',
      );
    }
    if (dto.type === 'IMAGE' && !fileIds.length) {
      throw new BadRequestException('Image messages require at least one file');
    }

    const message = await this.db.transaction(async (tx) => {
      if (expenseId) {
        const [expense] = await tx
          .select({ id: expenses.id })
          .from(expenses)
          .where(
            and(
              eq(expenses.id, expenseId),
              eq(expenses.roomId, member.roomId),
              isNull(expenses.deletedAt),
            ),
          )
          .for('share');
        if (!expense)
          throw new UnprocessableEntityException(
            'Expense must be available in this room',
          );
      }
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
          expenseId,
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
    this.publishNewMessage(message);
    return message;
  }

  async insertPollCard(
    tx: Transaction,
    member: RoomMembership,
    pollId: string,
  ) {
    const [{ id }] = await tx
      .insert(messages)
      .values({
        roomId: member.roomId,
        senderMemberId: member.id,
        type: 'POLL_CARD',
        pollId,
      })
      .returning({ id: messages.id });
    const [message] = await this.readMessages(
      tx,
      member,
      eq(messages.id, id),
      1,
    );
    return message;
  }

  async insertReceiptMessage(
    tx: Transaction,
    member: RoomMembership,
    fileId: string,
  ): Promise<string> {
    const [{ id }] = await tx
      .insert(messages)
      .values({
        roomId: member.roomId,
        senderMemberId: member.id,
        type: 'RECEIPT',
      })
      .returning({ id: messages.id });
    await tx.insert(messageAttachments).values({
      messageId: id,
      roomId: member.roomId,
      fileId,
      position: 1,
    });
    return id;
  }

  /** A message from the app itself, e.g. that someone left. Publish it after the commit. */
  async insertSystemMessage(
    tx: Transaction,
    roomId: string,
    content: string,
  ): Promise<string> {
    const [{ id }] = await tx
      .insert(messages)
      .values({
        roomId,
        type: 'SYSTEM',
        content,
        createdAt: sql`clock_timestamp()`,
      })
      .returning({ id: messages.id });
    return id;
  }

  async publishSystemMessage(roomId: string, messageId: string): Promise<void> {
    // Nobody sent it, so it is not the reader's own message for anyone.
    const reader = { id: null, roomId };
    const [message] = await this.readMessages(
      this.db,
      reader,
      eq(messages.id, messageId),
      1,
    );
    if (message) this.publishNewMessage(message);
  }

  async readMessageById(
    db: Database | Transaction,
    member: RoomMembership,
    messageId: string,
  ): Promise<MessageDto> {
    const [message] = await this.readMessages(
      db,
      member,
      eq(messages.id, messageId),
      1,
    );
    return message;
  }

  publishNewMessage(message: MessageDto) {
    const { isMine: _isMine, ...payload } = message;
    this.events.publish('message:new', payload);
    void this.pushMessage(message);
  }

  /**
   * Pushes a member's message to the rest of the room. Not kept in the inbox:
   * the Chat tab badge comes from the read marker. Poll and expense cards
   * have their own notifications, and system messages are not pushed.
   */
  private pushMessage(message: MessageDto) {
    const sender = message.sender;
    const preview: Partial<Record<MessageDto['type'], string>> = {
      TEXT: message.content ?? '',
      IMAGE: message.content || '📷 Đã gửi ảnh',
      RECEIPT: '🧾 Đã gửi hóa đơn',
    };
    const body = preview[message.type];
    if (!sender || body === undefined) return;
    return this.notifications.notifyRoom({
      roomId: message.roomId,
      type: 'message.new',
      title: sender.displayName,
      body: body.length > 200 ? `${body.slice(0, 200)}…` : body,
      data: { messageId: message.id },
      actorUserId: sender.userId,
      inbox: false,
    });
  }

  async react(userId: string, id: string, emoji: string) {
    const member = await this.memberForMessage(userId, id);
    const result = await this.db.transaction(async (tx) => {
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
    this.events.publish('message:reaction', {
      roomId: member.roomId,
      messageId: id.toLowerCase(),
      memberId: member.id,
      ...result,
    });
    return result;
  }

  async pin(userId: string, id: string) {
    const member = await this.memberForMessage(userId, id);
    if (member.role !== 'OWNER')
      throw new ForbiddenException('Only the room owner can pin messages');

    const { pin, pinnedMessage } = await this.db.transaction(async (tx) => {
      // Serialize pin toggles in this room so the banner and message states agree.
      await tx
        .select({ id: rooms.id })
        .from(rooms)
        .where(eq(rooms.id, member.roomId))
        .for('update');
      // An ownership transfer may have committed while this waited for the lock.
      const [owner] = await tx
        .select({ id: roomMembers.id })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.id, member.id),
            eq(roomMembers.status, 'ACTIVE'),
            eq(roomMembers.role, 'OWNER'),
          ),
        );
      if (!owner)
        throw new ForbiddenException('Only the room owner can pin messages');
      const [updated] = await tx
        .update(messages)
        .set({
          pinnedAt: sql`case when ${messages.pinnedAt} is null then clock_timestamp() end`,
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
        pin:
          pinnedAt && pinnedByMemberId ? { pinnedAt, pinnedByMemberId } : null,
        pinnedMessage: await this.pinnedMessage(tx, member.roomId),
      };
    });
    this.events.publish('message:pin', {
      roomId: member.roomId,
      messageId: id.toLowerCase(),
      pin,
      pinnedMessage,
    });
    return { pin };
  }

  async read(member: RoomMembership, id: string) {
    const target = await this.inRoom(this.db, member.roomId, id);
    if (!target || target.deletedAt)
      throw new UnprocessableEntityException(
        'Read target must be available in this room',
      );

    const changed = await this.db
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
      })
      .returning({ memberId: chatReadStates.memberId });
    const [reader] = await this.readers(eq(chatReadStates.memberId, member.id));
    if (changed.length)
      this.events.publish('message:read', { roomId: member.roomId, reader });
    return {
      lastReadMessageId: reader.lastReadMessageId,
      updatedAt: reader.updatedAt,
    };
  }

  private async readers(condition: SQL | undefined) {
    const rows = await this.db
      .select({
        memberId: chatReadStates.memberId,
        lastReadMessageId: chatReadStates.lastReadMessageId,
        updatedAt: chatReadStates.updatedAt,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
      })
      .from(chatReadStates)
      .innerJoin(roomMembers, eq(roomMembers.id, chatReadStates.memberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(condition);
    return rows.map(({ avatarFileId, avatarUrl, ...reader }) => ({
      ...reader,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    }));
  }

  private async pinnedMessage(
    db: Database | Transaction,
    roomId: string,
  ): Promise<PinnedMessageDto | null> {
    const [pinned] = await db
      .select({
        id: messages.id,
        type: messages.type,
        content: sql<
          string | null
        >`coalesce(${messages.content}, ${polls.question})`,
        expenseTitle: expenses.title,
      })
      .from(messages)
      .leftJoin(
        expenses,
        and(eq(expenses.id, messages.expenseId), isNull(expenses.deletedAt)),
      )
      .leftJoin(
        polls,
        and(eq(polls.roomId, messages.roomId), eq(polls.id, messages.pollId)),
      )
      .where(
        and(
          eq(messages.roomId, roomId),
          isNotNull(messages.pinnedAt),
          isNull(messages.deletedAt),
        ),
      )
      .orderBy(desc(messages.pinnedAt), desc(messages.id))
      .limit(1);
    return pinned ?? null;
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
    member: { id: string | null; roomId: string },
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
          avatarFileId: users.avatarFileId,
        },
        replyTo: { id: reply.id, type: reply.type, content: reply.content },
        pollId: polls.id,
        pollQuestion: polls.question,
        pollVoterCount: sql<number>`case when ${polls.id} is not null then
          (select count(distinct ${votes.memberId})::int from ${votes}
           where ${votes.pollId} = ${polls.id}) else 0 end`,
        expense: {
          id: expenses.id,
          title: expenses.title,
          amount: expenses.amount,
          payerName: expensePayerUser.displayName,
        },
        receipt: {
          id: receiptScans.id,
          status: receiptScans.status,
          total: receiptScans.total,
          store: receiptScans.store,
          fileId: receiptScans.fileId,
          senderMemberId: messages.senderMemberId,
        },
      })
      .from(messages)
      .leftJoin(roomMembers, eq(roomMembers.id, messages.senderMemberId))
      .leftJoin(users, eq(users.id, roomMembers.userId))
      // A deleted expense leaves the card without `expense`, like a deleted reply.
      .leftJoin(
        expenses,
        and(eq(expenses.id, messages.expenseId), isNull(expenses.deletedAt)),
      )
      .leftJoin(
        polls,
        and(eq(polls.roomId, messages.roomId), eq(polls.id, messages.pollId)),
      )
      .leftJoin(receiptScans, eq(receiptScans.messageId, messages.id))
      .leftJoin(expensePayer, eq(expensePayer.id, expenses.payerMemberId))
      .leftJoin(expensePayerUser, eq(expensePayerUser.id, expensePayer.userId))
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
    return rows.map(
      ({
        pinnedAt,
        pinnedByMemberId,
        sender,
        expense,
        receipt,
        pollId,
        pollQuestion,
        pollVoterCount,
        ...message
      }) => ({
        ...message,
        sender:
          sender?.memberId && sender.userId && sender.displayName != null
            ? {
                memberId: sender.memberId,
                userId: sender.userId,
                displayName: sender.displayName,
                avatarUrl: this.fileUrls.resolveAvatarUrl(
                  sender.avatarFileId,
                  sender.avatarUrl,
                ),
              }
            : null,
        isMine: sender?.memberId === member.id,
        ...(expense?.id &&
          expense.title != null &&
          expense.amount != null &&
          expense.payerName != null && {
            expense: {
              id: expense.id,
              title: expense.title,
              amount: expense.amount,
              payerName: expense.payerName,
            },
          }),
        ...(pollId &&
          pollQuestion != null && {
            poll: {
              id: pollId,
              question: pollQuestion,
              voterCount: pollVoterCount,
            },
          }),
        ...(receipt?.id &&
          receipt.status != null &&
          receipt.total != null &&
          receipt.fileId != null &&
          receipt.senderMemberId != null &&
          message.type === 'RECEIPT' && {
            receipt: {
              id: receipt.id,
              status: receipt.status,
              total: receipt.total,
              store: receipt.store,
              fileId: receipt.fileId,
              senderMemberId: receipt.senderMemberId,
            },
          }),
        pin:
          pinnedAt && pinnedByMemberId ? { pinnedAt, pinnedByMemberId } : null,
        attachments: (attachmentsByMessage.get(message.id) ?? []).map(
          ({ fileId }) => ({ fileId }),
        ),
        reactions: (reactionsByMessage.get(message.id) ?? []).map(
          ({ memberId, emoji }) => ({ memberId, emoji }),
        ),
      }),
    );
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
