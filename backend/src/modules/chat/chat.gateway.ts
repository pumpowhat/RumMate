import { Inject, Logger } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import {
  ConnectedSocket,
  MessageBody,
  SubscribeMessage,
  WebSocketGateway,
  type OnGatewayConnection,
  type OnGatewayInit,
} from '@nestjs/websockets';
import { isUUID } from 'class-validator';
import { and, eq, inArray } from 'drizzle-orm';
import type { Namespace, Socket } from 'socket.io';
import { Public } from '../../common/decorators/auth.decorators.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { Database } from '../../database/database.types.js';
import { roomMembers } from '../../database/schema/rooms.js';
import { JwtStrategy } from '../auth/jwt.strategy.js';
import type { NotificationCategory } from '../notifications/notification-category.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  ChatReaderDto,
  MessageDto,
  MessagePinDto,
  MessageReactionDto,
  PinnedMessageDto,
} from './chat.dto.js';

interface ChatEvents {
  'message:new': (message: Omit<MessageDto, 'isMine'>) => void;
  'message:reaction': (change: {
    roomId: string;
    messageId: string;
    memberId: string;
    reaction: MessageReactionDto | null;
  }) => void;
  'message:pin': (change: {
    roomId: string;
    messageId: string;
    pin: MessagePinDto | null;
    pinnedMessage: PinnedMessageDto | null;
  }) => void;
  /** An administrator hid the message (F25). */
  'message:deleted': (change: { roomId: string; messageId: string }) => void;
  /** Only to someone who is not in the room anymore, instead of the event they missed. */
  'room:removed': (change: { roomId: string }) => void;
  'message:read': (change: { roomId: string; reader: ChatReaderDto }) => void;
  'chore:changed': (change: { roomId: string; choreId: string }) => void;
  'event:changed': (change: { roomId: string; eventId: string }) => void;
  'shopping:changed': (change: { roomId: string; itemId: string }) => void;
  'inventory:changed': (change: { roomId: string; itemId: string }) => void;
  'asset:changed': (change: {
    roomId: string;
    assetId: string;
    loanId?: string;
  }) => void;
  'fund:changed': (change: { roomId: string }) => void;
  'deposit:changed': (change: { roomId: string }) => void;
  'payment:status': (change: {
    roomId: string;
    paymentId: string;
    status: 'PENDING' | 'CONFIRMED' | 'REJECTED' | 'CANCELLED';
    fromMemberId: string;
    toMemberId: string;
    amount: number;
  }) => void;
  /** A submit → approve request changed; the app reloads it over REST. */
  'request:status': (change: {
    roomId: string;
    kind: 'LEAVE';
    requestId: string;
    status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED';
  }) => void;
  'poll:updated': (change: {
    roomId: string;
    pollId: string;
    status: 'OPEN' | 'CLOSED';
    voterCount: number;
  }) => void;
  'expense:created': (event: {
    roomId: string;
    expenseId: string;
    messageId?: string;
    receiptId?: string;
    expense?: {
      id: string;
      title: string;
      amount: number;
      payerName: string;
    };
  }) => void;
  /** Only to the recipients' sockets; the app refreshes its tab badges. */
  'notification:new': (event: {
    roomId: string;
    category: NotificationCategory;
    type: string;
  }) => void;
}

type ChatSocketData = { userId: string; expiresAt: number };
type ChatNamespace = Namespace<never, ChatEvents, never, ChatSocketData>;
type ChatSocket = Socket<never, ChatEvents, never, ChatSocketData>;
const topic = (roomId: string) => `chat:${roomId}`;

function roomIdOf(body: unknown) {
  const roomId = (body as { roomId?: unknown } | null)?.roomId;
  return typeof roomId === 'string' && isUUID(roomId)
    ? roomId.toLowerCase()
    : null;
}

@WebSocketGateway({ namespace: '/chat' })
export class ChatGateway implements OnGatewayInit, OnGatewayConnection {
  private readonly logger = new Logger(ChatGateway.name);
  private namespace?: ChatNamespace;
  // Events go out one at a time, in the order they were published.
  private outbox: Promise<void> = Promise.resolve();

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(JwtService) private readonly jwt: JwtService,
    @Inject(JwtStrategy) private readonly strategy: JwtStrategy,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly memberships: RoomMembershipReader,
    @Inject(NotificationsService) notifications: NotificationsService,
  ) {
    notifications.onNotification(({ roomId, userIds, category, type }) =>
      this.publish('notification:new', { roomId, category, type }, userIds),
    );
  }

  afterInit(namespace: ChatNamespace) {
    this.namespace = namespace;
    namespace.use(async (socket, next) => {
      try {
        const token: unknown = socket.handshake.auth.token;
        if (typeof token !== 'string') return next(new Error('Unauthorized'));
        const payload = await this.jwt.verifyAsync<{ exp: number }>(token, {
          algorithms: ['HS256'],
        });
        const user = await this.strategy.validate(payload);
        socket.data.userId = user.sub;
        socket.data.expiresAt = payload.exp * 1_000;
        next();
      } catch {
        next(new Error('Unauthorized'));
      }
    });
  }

  handleConnection(socket: ChatSocket) {
    const delay = Math.min(socket.data.expiresAt - Date.now(), 2_147_483_647);
    const timer = setTimeout(() => socket.disconnect(), delay);
    socket.once('disconnect', () => clearTimeout(timer));
  }

  @SubscribeMessage('room:join')
  // The Socket.IO namespace middleware has already authenticated this connection.
  @Public()
  async join(
    @ConnectedSocket() socket: ChatSocket,
    @MessageBody() body: unknown,
  ) {
    const roomId = roomIdOf(body);
    if (!roomId) return { error: 'Invalid roomId' };
    // The global HTTP exception filter cannot answer a socket, so failures become an ack here.
    try {
      const member = await this.memberships.findActiveMember(
        roomId,
        socket.data.userId,
      );
      if (!member) return { error: 'Not a member of this room' };
      if (socket.connected && Date.now() < socket.data.expiresAt) {
        await socket.join(topic(member.roomId));
        return { ok: true };
      }
      return { error: 'Unauthorized' };
    } catch (error) {
      this.logger.error(error);
      return { error: 'Internal Server Error' };
    }
  }

  @SubscribeMessage('room:leave')
  @Public()
  async leave(
    @ConnectedSocket() socket: ChatSocket,
    @MessageBody() body: unknown,
  ) {
    const roomId = roomIdOf(body);
    if (!roomId) return { error: 'Invalid roomId' };
    await socket.leave(topic(roomId));
    return { ok: true };
  }

  /** Emits to the room's subscribers, or only to those of `userIds` when given. */
  publish<Event extends keyof ChatEvents>(
    event: Event,
    payload: Parameters<ChatEvents[Event]>[0],
    userIds?: readonly string[],
  ) {
    const roomId = payload.roomId;
    const args = [payload] as Parameters<ChatEvents[Event]>;
    // An event goes out only once its recipients are checked; if the check fails, it is dropped
    // rather than sent to sockets that may have lost access, and later events still go out.
    this.outbox = this.outbox
      .then(async () => {
        const namespace = this.namespace;
        if (!namespace) return;
        const recipients = await this.checkedRecipients(
          namespace,
          roomId,
          userIds && new Set(userIds),
        );
        // The adapter is local. Check current subscriptions and emit in the same turn.
        const subscribers = namespace.adapter.rooms.get(topic(roomId));
        const ids = recipients.filter((id) => subscribers?.has(id));
        if (ids.length) namespace.to(ids).emit(event, ...args);
      })
      .catch((error: unknown) => this.logger.error(error));
  }

  /** Ends every connection of an account that was locked. */
  disconnectUser(userId: string) {
    for (const socket of this.namespace?.sockets.values() ?? []) {
      if (socket.data.userId === userId) socket.disconnect();
    }
  }

  private async checkedRecipients(
    namespace: ChatNamespace,
    roomId: string,
    only?: ReadonlySet<string>,
  ) {
    const room = topic(roomId);
    const sockets = (await namespace.in(room).fetchSockets()).filter(
      (socket) => !only || only.has(socket.data.userId),
    );
    if (!sockets.length) return [];
    const userIds = [...new Set(sockets.map((socket) => socket.data.userId))];
    const active = await this.db
      .select({ userId: roomMembers.userId })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.userId, userIds),
        ),
      );
    const stillIn = new Set(active.map(({ userId }) => userId));
    const recipients: string[] = [];
    for (const socket of sockets) {
      if (stillIn.has(socket.data.userId)) recipients.push(socket.id);
      else {
        // Tells the app to close the room; the connection may still serve other rooms.
        socket.emit('room:removed', { roomId });
        socket.leave(room);
      }
    }
    return recipients;
  }
}
