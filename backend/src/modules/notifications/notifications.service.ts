import { Inject, Injectable, Logger } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, inArray, isNull, ne, or, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import { encodeCursor, decodeCursor } from '../../common/utils/cursor.js';
import type { Database } from '../../database/database.types.js';
import {
  chatReadStates,
  deviceTokens,
  messages,
  notifications,
  roomMembers,
  rooms,
} from '../../database/schema/index.js';
import {
  categoryOf,
  notificationCategories,
  type NotificationCategory,
} from './notification-category.js';
import type {
  BadgesDto,
  ListNotificationsDto,
  MarkReadDto,
  NotificationDto,
} from './notifications.dto.js';
import { PUSH_SENDER, type PushSender } from './push-sender.js';

export interface NotifyInput {
  roomId: string;
  /** `<area>.<event>`, e.g. `expense.created`; the area picks the tab (see categoryOf). */
  type: string;
  title: string;
  body: string;
  /** Ids the app needs to open the right screen, e.g. `{ expenseId }`. */
  data?: Record<string, string>;
  /** Never notified about their own action. */
  actorUserId?: string;
  /** False for chat messages: they are pushed but not kept in the inbox. */
  inbox?: boolean;
}

/** Sent to the user's sockets so the app refreshes its tab badges. */
export interface NotificationEvent {
  roomId: string;
  userIds: string[];
  category: NotificationCategory;
  type: string;
}

type Listener = (event: NotificationEvent) => void;

const BADGE_CAP = 99;
const readMessage = alias(messages, 'read_message');

/**
 * Tells people about things that happened in their rooms (README §5.5): an
 * inbox row per recipient, a socket event for the badges and an FCM push.
 * Call it after the transaction commits, so nobody hears about rolled-back
 * work. It never throws: a failed notification must not fail the request.
 */
@Injectable()
export class NotificationsService {
  private readonly logger = new Logger(NotificationsService.name);
  private readonly listeners: Listener[] = [];

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(PUSH_SENDER) private readonly push: PushSender,
  ) {}

  /** Lets the socket gateway forward events without this module depending on it. */
  onNotification(listener: Listener) {
    this.listeners.push(listener);
  }

  /** Notifies every active member of the room. */
  async notifyRoom(input: NotifyInput) {
    await this.guard(input, async () => {
      const members = await this.db
        .select({ userId: roomMembers.userId })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, input.roomId),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        );
      await this.deliver(
        members.map((m) => m.userId),
        input,
      );
    });
  }

  /** Notifies the owner and the active members holding `permission`. */
  async notifyApprovers(permission: string, input: NotifyInput) {
    await this.guard(input, async () => {
      const members = await this.db
        .select({ userId: roomMembers.userId })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, input.roomId),
            eq(roomMembers.status, 'ACTIVE'),
            or(
              eq(roomMembers.role, 'OWNER'),
              sql`${permission} = any(${roomMembers.permissions})`,
            ),
          ),
        );
      await this.deliver(
        members.map((m) => m.userId),
        input,
      );
    });
  }

  /** Notifies room members by membership id. */
  async notifyMembers(memberIds: string[], input: NotifyInput) {
    if (!memberIds.length) return;
    await this.guard(input, async () => {
      const members = await this.db
        .select({ userId: roomMembers.userId })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, input.roomId),
            inArray(
              roomMembers.id,
              memberIds.map((id) => id.toLowerCase()),
            ),
          ),
        );
      await this.deliver(
        members.map((m) => m.userId),
        input,
      );
    });
  }

  /** Notifies users who may not be members yet, e.g. someone asking to join. */
  async notifyUsers(userIds: string[], input: NotifyInput) {
    await this.guard(input, () => this.deliver(userIds, input));
  }

  async registerDevice(userId: string, token: string) {
    // Upsert by token: a phone that switches accounts only gets the new user's pushes.
    await this.db
      .insert(deviceTokens)
      .values({ userId, fcmToken: token })
      .onConflictDoUpdate({
        target: deviceTokens.fcmToken,
        set: { userId, lastSeenAt: sql`now()` },
      });
  }

  async removeDevice(userId: string, token: string) {
    await this.db
      .delete(deviceTokens)
      .where(
        and(eq(deviceTokens.userId, userId), eq(deviceTokens.fcmToken, token)),
      );
  }

  async list(
    userId: string,
    { roomId, cursor, limit }: ListNotificationsDto,
  ): Promise<{ items: NotificationDto[]; nextCursor: string | null }> {
    const after = cursor ? decodeCursor(cursor) : null;
    const rows = await this.db
      .select({
        id: notifications.id,
        roomId: notifications.roomId,
        type: notifications.type,
        payload: notifications.payload,
        readAt: notifications.readAt,
        createdAt: notifications.createdAt,
      })
      .from(notifications)
      .where(
        and(
          eq(notifications.userId, userId),
          roomId ? eq(notifications.roomId, roomId.toLowerCase()) : undefined,
          after
            ? sql`(${notifications.createdAt}, ${notifications.id}) < (${after.createdAt}::timestamptz, ${after.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(notifications.createdAt), desc(notifications.id))
      .limit(limit + 1);
    const page = rows.slice(0, limit);
    const last = page.at(-1);
    return {
      items: page.map((row) => {
        const { title, body, category, ...data } = row.payload as Record<
          string,
          string
        >;
        return {
          id: row.id,
          roomId: row.roomId,
          type: row.type,
          category: category as NotificationCategory,
          title,
          body,
          data,
          readAt: row.readAt,
          createdAt: row.createdAt,
        };
      }),
      nextCursor:
        rows.length > limit && last
          ? encodeCursor({
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  /** Marks the given notifications, or a room's (optionally one tab's), as read. */
  async markRead(userId: string, { ids, roomId, category }: MarkReadDto) {
    if (!ids?.length && !roomId) return { updated: 0 };
    const updated = await this.db
      .update(notifications)
      .set({ readAt: sql`now()` })
      .where(
        and(
          eq(notifications.userId, userId),
          isNull(notifications.readAt),
          ids?.length
            ? inArray(
                notifications.id,
                ids.map((id) => id.toLowerCase()),
              )
            : undefined,
          roomId ? eq(notifications.roomId, roomId.toLowerCase()) : undefined,
          category
            ? sql`${notifications.payload}->>'category' = ${category}`
            : undefined,
        ),
      )
      .returning({ id: notifications.id });
    return { updated: updated.length };
  }

  /**
   * Counts per tab for the member's room: unread chat messages from others
   * (from the chat read marker) and unread inbox rows for the other tabs.
   */
  async badges(member: { id: string; roomId: string; userId: string }) {
    const [chat] = await this.db
      .select({ count: sql<number>`count(*)::int` })
      .from(messages)
      .innerJoin(roomMembers, eq(roomMembers.id, member.id))
      .leftJoin(chatReadStates, eq(chatReadStates.memberId, member.id))
      .leftJoin(
        readMessage,
        eq(readMessage.id, chatReadStates.lastReadMessageId),
      )
      .where(
        and(
          eq(messages.roomId, member.roomId),
          isNull(messages.deletedAt),
          or(
            isNull(messages.senderMemberId),
            ne(messages.senderMemberId, member.id),
          ),
          sql`${messages.createdAt} >= ${roomMembers.joinedAt}`,
          sql`(${readMessage.id} is null or (${messages.createdAt}, ${messages.id}) > (${readMessage.createdAt}, ${readMessage.id}))`,
        ),
      );
    const rows = await this.db
      .select({
        category: sql<string>`${notifications.payload}->>'category'`,
        count: sql<number>`count(*)::int`,
      })
      .from(notifications)
      .where(
        and(
          eq(notifications.userId, member.userId),
          eq(notifications.roomId, member.roomId),
          isNull(notifications.readAt),
        ),
      )
      .groupBy(sql`1`);
    const badges: BadgesDto = {
      chat: 0,
      expenses: 0,
      chores: 0,
      home: 0,
      room: 0,
    };
    for (const row of rows) {
      if (row.category in badges && row.category !== 'chat')
        badges[row.category as NotificationCategory] = row.count;
    }
    badges.chat = chat?.count ?? 0;
    for (const key of notificationCategories)
      badges[key] = Math.min(badges[key], BADGE_CAP + 1);
    return badges;
  }

  private async guard(input: NotifyInput, work: () => Promise<void>) {
    try {
      await work();
    } catch (error) {
      this.logger.error(`Notification ${input.type} failed`, error as Error);
    }
  }

  private async deliver(userIds: string[], input: NotifyInput) {
    const recipients = [...new Set(userIds)].filter(
      (id) => id !== input.actorUserId,
    );
    if (!recipients.length) return;
    const category = categoryOf(input.type);
    const payload = {
      ...input.data,
      title: input.title,
      body: input.body,
      category,
    };

    const ids = new Map<string, string>();
    if (input.inbox !== false) {
      const rows = await this.db
        .insert(notifications)
        .values(
          recipients.map((userId) => ({
            userId,
            roomId: input.roomId,
            type: input.type,
            payload,
          })),
        )
        .returning({ id: notifications.id, userId: notifications.userId });
      for (const row of rows) ids.set(row.userId, row.id);
    }

    const event: NotificationEvent = {
      roomId: input.roomId,
      userIds: recipients,
      category,
      type: input.type,
    };
    for (const listener of this.listeners) {
      try {
        listener(event);
      } catch (error) {
        this.logger.error(error);
      }
    }

    // The request does not wait for FCM.
    void this.sendPushes(recipients, input, payload, ids).catch(
      (error: unknown) => this.logger.error('Push failed', error as Error),
    );
  }

  private async sendPushes(
    recipients: string[],
    input: NotifyInput,
    payload: Record<string, string>,
    ids: Map<string, string>,
  ) {
    const [tokens, [room]] = await Promise.all([
      this.db
        .select({ userId: deviceTokens.userId, token: deviceTokens.fcmToken })
        .from(deviceTokens)
        .where(inArray(deviceTokens.userId, recipients)),
      this.db
        .select({ name: rooms.name })
        .from(rooms)
        .where(eq(rooms.id, input.roomId)),
    ]);
    if (!tokens.length) return;
    const gone = await this.push.send(
      tokens.map(({ userId, token }) => ({
        token,
        data: {
          ...payload,
          type: input.type,
          roomId: input.roomId,
          roomName: room?.name ?? '',
          notificationId: ids.get(userId) ?? '',
        },
      })),
    );
    if (gone.length)
      await this.db
        .delete(deviceTokens)
        .where(inArray(deviceTokens.fcmToken, gone));
  }
}
