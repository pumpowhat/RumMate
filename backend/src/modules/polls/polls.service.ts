import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { Cron, CronExpression } from '@nestjs/schedule';
import {
  and,
  count,
  countDistinct,
  desc,
  eq,
  inArray,
  lte,
  sql,
} from 'drizzle-orm';
import type {
  CursorPage,
  CursorPageQueryDto,
} from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  pollOptions,
  polls,
  roomMembers,
  votes,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { ChatService } from '../chat/chat.service.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  CreatePollDto,
  PollDetailDto,
  PollSummaryDto,
} from './polls.dto.js';

type PollRow = typeof polls.$inferSelect;
const pollKey = (roomId: string, id: string) =>
  and(eq(polls.roomId, roomId), eq(polls.id, id));

function statusOf(poll: Pick<PollRow, 'status' | 'deadline'>) {
  return poll.deadline.getTime() <= Date.now() ? 'CLOSED' : poll.status;
}

@Injectable()
export class PollsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatService) private readonly chat: ChatService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
  ) {}

  async list(
    roomId: string,
    { cursor, limit }: CursorPageQueryDto,
  ): Promise<CursorPage<PollSummaryDto>> {
    const position = cursor ? decodeCursor(cursor) : null;
    const rows = await this.db
      .select({
        id: polls.id,
        question: polls.question,
        deadline: polls.deadline,
        status: polls.status,
        cursorTime: sql<string>`to_char(${polls.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`,
      })
      .from(polls)
      .where(
        and(
          eq(polls.roomId, roomId),
          position
            ? sql`(${polls.createdAt}, ${polls.id}) < (${position.createdAt}::timestamptz, ${position.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(polls.createdAt), desc(polls.id))
      .limit(limit + 1);
    const items = rows.slice(0, limit);
    const last = items.at(-1);
    return {
      items: items.map(({ cursorTime: _cursorTime, ...poll }) => ({
        ...poll,
        status: statusOf(poll),
      })),
      nextCursor:
        rows.length > limit && last
          ? encodeCursor({ createdAt: last.cursorTime, id: last.id })
          : null,
    };
  }

  async create(member: RoomMembership, dto: CreatePollDto) {
    const deadline = new Date(dto.deadline);
    const { id, card } = await this.db.transaction(async (tx) => {
      await this.lockMember(tx, member);
      const createdAt = new Date();
      if (!Number.isFinite(deadline.getTime()) || deadline <= createdAt) {
        throw new BadRequestException('Deadline must be in the future');
      }
      const [{ id }] = await tx
        .insert(polls)
        .values({
          roomId: member.roomId,
          creatorMemberId: member.id,
          question: dto.question.trim(),
          multiple: dto.multiple,
          deadline,
          createdAt,
        })
        .returning({ id: polls.id });
      await tx.insert(pollOptions).values(
        dto.options.map((label, index) => ({
          roomId: member.roomId,
          pollId: id,
          label: label.trim(),
          position: index + 1,
        })),
      );
      const card = dto.postToChat
        ? await this.chat.insertPollCard(tx, member, id)
        : null;
      return { id, card };
    });
    if (card) this.chat.publishNewMessage(card);
    const poll = await this.detail(member, id);
    await this.notifications.notifyRoom({
      roomId: member.roomId,
      type: 'poll.created',
      title: 'Biểu quyết mới',
      body: dto.question.trim(),
      data: { pollId: id },
      actorUserId: member.userId,
    });
    return poll;
  }

  detail(member: RoomMembership, id: string): Promise<PollDetailDto> {
    return this.db.transaction(
      async (tx) => {
        const [poll] = await tx
          .select()
          .from(polls)
          .where(pollKey(member.roomId, id));
        if (!poll) throw new NotFoundException('Poll not found');
        const options = await tx
          .select({
            id: pollOptions.id,
            label: pollOptions.label,
            votes: count(votes.optionId),
          })
          .from(pollOptions)
          .leftJoin(votes, eq(votes.optionId, pollOptions.id))
          .where(eq(pollOptions.pollId, id))
          .groupBy(pollOptions.id)
          .orderBy(pollOptions.position);
        const selection = await tx
          .select({ optionId: votes.optionId })
          .from(votes)
          .where(and(eq(votes.pollId, id), eq(votes.memberId, member.id)));
        const [participation] = await tx
          .select({ voterCount: countDistinct(votes.memberId) })
          .from(votes)
          .where(eq(votes.pollId, id));
        const [membership] = await tx
          .select({ memberCount: count() })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, member.roomId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          );
        const status = statusOf(poll);
        return {
          id: poll.id,
          question: poll.question,
          deadline: poll.deadline,
          multiple: poll.multiple,
          status,
          options,
          myOptionIds: selection.map(({ optionId }) => optionId).sort(),
          voterCount: participation.voterCount,
          memberCount: membership.memberCount,
          canClose:
            status === 'OPEN' &&
            (poll.creatorMemberId === member.id || member.role === 'OWNER'),
        };
      },
      { isolationLevel: 'repeatable read', accessMode: 'read only' },
    );
  }

  async replaceVote(member: RoomMembership, id: string, optionIds: string[]) {
    const pollId = await this.db.transaction(async (tx) => {
      await this.lockMember(tx, member);
      const poll = await this.lockPoll(tx, member.roomId, id);
      if (statusOf(poll) === 'CLOSED')
        throw new ConflictException('Poll is closed');
      if (!poll.multiple && optionIds.length > 1) {
        throw new BadRequestException('Only one option is allowed');
      }
      if (optionIds.length) {
        const choices = await tx
          .select({ id: pollOptions.id })
          .from(pollOptions)
          .where(
            and(
              eq(pollOptions.pollId, poll.id),
              inArray(pollOptions.id, optionIds),
            ),
          );
        if (choices.length !== optionIds.length) {
          throw new UnprocessableEntityException(
            'Options must belong to this poll',
          );
        }
      }
      await tx
        .delete(votes)
        .where(and(eq(votes.pollId, poll.id), eq(votes.memberId, member.id)));
      if (optionIds.length) {
        await tx.insert(votes).values(
          optionIds.map((optionId) => ({
            optionId,
            memberId: member.id,
            roomId: member.roomId,
            pollId: poll.id,
            multiple: poll.multiple,
          })),
        );
      }
      return poll.id;
    });
    const result = await this.detail(member, pollId);
    this.publish(member.roomId, result.id, result.status, result.voterCount);
    return result;
  }

  async close(member: RoomMembership, id: string) {
    const changed = await this.db.transaction(async (tx) => {
      const { role } = await this.lockMember(tx, member);
      const poll = await this.lockPoll(tx, member.roomId, id);
      if (poll.creatorMemberId !== member.id && role !== 'OWNER') {
        throw new ForbiddenException(
          'Only the creator or room owner can close this poll',
        );
      }
      if (poll.status === 'CLOSED') return false;
      await tx
        .update(polls)
        .set({ status: 'CLOSED', closedAt: sql`clock_timestamp()` })
        .where(eq(polls.id, poll.id));
      return true;
    });
    const result = await this.detail(member, id);
    if (changed)
      this.publish(member.roomId, result.id, result.status, result.voterCount);
    return result;
  }

  @Cron(CronExpression.EVERY_MINUTE)
  async closeExpired() {
    const closed = await this.db
      .update(polls)
      .set({ status: 'CLOSED', closedAt: sql`clock_timestamp()` })
      .where(and(eq(polls.status, 'OPEN'), lte(polls.deadline, sql`now()`)))
      .returning({ id: polls.id, roomId: polls.roomId });
    if (!closed.length) return;

    const counts = await this.db
      .select({
        pollId: votes.pollId,
        voterCount: countDistinct(votes.memberId),
      })
      .from(votes)
      .where(
        inArray(
          votes.pollId,
          closed.map(({ id }) => id),
        ),
      )
      .groupBy(votes.pollId);
    const totals = new Map(
      counts.map(({ pollId, voterCount }) => [pollId, voterCount]),
    );
    for (const { id, roomId } of closed) {
      this.publish(roomId, id, 'CLOSED', totals.get(id) ?? 0);
    }
  }

  private async lockMember(tx: Transaction, member: RoomMembership) {
    const [current] = await tx
      .select({ role: roomMembers.role })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, member.roomId),
          eq(roomMembers.id, member.id),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .for('share');
    if (!current)
      throw new ForbiddenException('Active room membership is required');
    return current;
  }

  private async lockPoll(tx: Transaction, roomId: string, id: string) {
    const [poll] = await tx
      .select()
      .from(polls)
      .where(pollKey(roomId, id))
      .for('update');
    if (!poll) throw new NotFoundException('Poll not found');
    return poll;
  }

  private publish(
    roomId: string,
    pollId: string,
    status: PollSummaryDto['status'],
    voterCount: number,
  ) {
    this.events.publish('poll:updated', { roomId, pollId, status, voterCount });
  }
}
