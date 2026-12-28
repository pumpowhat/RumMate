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
  asc,
  eq,
  gt,
  gte,
  inArray,
  isNotNull,
  lt,
  or,
  sql,
} from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  eventParticipants,
  events,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { MembersService } from '../members/members.service.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalMonth } from '../stays/stay-days.js';
import type {
  CreateEventDto,
  EventDetailDto,
  EventMemberDto,
  EventSummaryDto,
  ListEventsQueryDto,
  ListEventsResponseDto,
  UpdateEventDto,
} from './events.dto.js';
import {
  canManageEvent,
  dedupeMemberIds,
  formatEventTimeVn,
  isValidTimeRange,
  parseMonthBounds,
  shouldResetEventReminders,
} from './events.rules.js';

type Db = Database | Transaction;

const creatorMember = alias(roomMembers, 'event_creator');
const creatorUser = alias(users, 'event_creator_user');
const participantMember = alias(roomMembers, 'event_participant_member');
const participantUser = alias(users, 'event_participant_user');

interface ClaimedReminderRow {
  event_id: string;
  room_id: string;
  member_id: string;
  title: string;
  location: string | null;
  starts_at: Date | string;
}

@Injectable()
export class EventsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly gateway: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(MembersService) members: MembersService,
  ) {
    members.onEventChanged(({ roomId, eventId }) =>
      this.publishChanged(roomId, eventId),
    );
  }

  async list(
    actor: RoomMembership,
    query: ListEventsQueryDto,
  ): Promise<ListEventsResponseDto> {
    const month = query.month ?? currentLocalMonth();
    const bounds = parseMonthBounds(month);

    const rows = await this.selectEvents(this.db)
      .where(
        and(
          eq(events.roomId, actor.roomId),
          lt(events.startsAt, bounds.end),
          or(
            gte(events.startsAt, bounds.start),
            and(isNotNull(events.endsAt), gt(events.endsAt, bounds.start)),
          ),
        ),
      )
      .orderBy(asc(events.startsAt), asc(events.id));

    const stats = await this.loadParticipantStats(
      this.db,
      actor.roomId,
      actor.id,
      rows.map((row) => row.id),
    );

    return {
      month,
      myMemberId: actor.id,
      items: rows.map((row) => {
        const meta = stats.get(row.id);
        return this.toSummary(
          actor,
          row,
          meta?.count ?? 0,
          meta?.isJoined ?? false,
        );
      }),
    };
  }

  async get(actor: RoomMembership, id: string): Promise<EventDetailDto> {
    return this.getDetail(this.db, actor, id);
  }

  async create(
    actor: RoomMembership,
    dto: CreateEventDto,
  ): Promise<EventDetailDto> {
    const startsAt = new Date(dto.startsAt);
    const endsAt = dto.endsAt ? new Date(dto.endsAt) : null;
    if (!isValidTimeRange(startsAt, endsAt)) {
      throw new BadRequestException({
        message: 'Validation failed',
        details: [{ field: 'endsAt', message: 'endsAt must be after startsAt' }],
      });
    }

    const participantIds = dedupeMemberIds(dto.participantMemberIds ?? []);

    const { id, detail } = await this.write(actor, async (tx, member) => {
      await this.checkActiveMembers(tx, member.roomId, participantIds);

      const [created] = await tx
        .insert(events)
        .values({
          roomId: member.roomId,
          creatorMemberId: member.id,
          title: dto.title.trim(),
          description: dto.description ?? null,
          location: dto.location ?? null,
          startsAt,
          endsAt,
          remindBeforeMin: dto.remindBeforeMin ?? null,
        })
        .returning({ id: events.id });

      if (participantIds.length > 0) {
        await tx.insert(eventParticipants).values(
          participantIds.map((memberId) => ({
            eventId: created.id,
            memberId,
            roomId: member.roomId,
          })),
        );
      }

      const detail = await this.getDetail(tx, member, created.id);
      return { id: created.id, detail };
    });

    this.publishChanged(actor.roomId, id);
    if (participantIds.length > 0) {
      await this.notifyInvited(actor, detail, participantIds);
    }
    return detail;
  }

  async update(
    actor: RoomMembership,
    id: string,
    dto: UpdateEventDto,
  ): Promise<EventDetailDto> {
    const { detail, addedIds } = await this.write(actor, async (tx, member) => {
      const existing = await this.lockEvent(tx, member.roomId, id);
      if (!canManageEvent(member, existing)) {
        throw new ForbiddenException(
          'Only the creator or room owner can modify this event',
        );
      }

      const nextStartsAt =
        dto.startsAt !== undefined ? new Date(dto.startsAt) : existing.startsAt;
      const nextEndsAt =
        dto.endsAt !== undefined
          ? dto.endsAt === null
            ? null
            : new Date(dto.endsAt)
          : existing.endsAt;
      if (!isValidTimeRange(nextStartsAt, nextEndsAt)) {
        throw new BadRequestException({
          message: 'Validation failed',
          details: [
            { field: 'endsAt', message: 'endsAt must be after startsAt' },
          ],
        });
      }

      const nextRemindBeforeMin =
        dto.remindBeforeMin !== undefined
          ? dto.remindBeforeMin
          : existing.remindBeforeMin;

      const resetReminders = shouldResetEventReminders(existing, {
        startsAt: nextStartsAt,
        remindBeforeMin: nextRemindBeforeMin,
      });

      await tx
        .update(events)
        .set({
          title: dto.title !== undefined ? dto.title.trim() : existing.title,
          description:
            dto.description !== undefined
              ? dto.description
              : existing.description,
          location:
            dto.location !== undefined ? dto.location : existing.location,
          startsAt: nextStartsAt,
          endsAt: nextEndsAt,
          remindBeforeMin: nextRemindBeforeMin,
          updatedAt: sql`clock_timestamp()`,
        })
        .where(and(eq(events.roomId, member.roomId), eq(events.id, id)));

      let addedIds: string[] = [];
      if (dto.participantMemberIds !== undefined) {
        const nextIds = dedupeMemberIds(dto.participantMemberIds);
        const currentRows = await tx
          .select({ memberId: eventParticipants.memberId })
          .from(eventParticipants)
          .where(
            and(
              eq(eventParticipants.roomId, member.roomId),
              eq(eventParticipants.eventId, id),
            ),
          );
        const currentSet = new Set(currentRows.map((row) => row.memberId));
        const nextSet = new Set(nextIds);

        addedIds = nextIds.filter((memberId) => !currentSet.has(memberId));
        const removedIds = [...currentSet].filter(
          (memberId) => !nextSet.has(memberId),
        );

        await this.checkActiveMembers(tx, member.roomId, addedIds);

        if (removedIds.length > 0) {
          await tx
            .delete(eventParticipants)
            .where(
              and(
                eq(eventParticipants.roomId, member.roomId),
                eq(eventParticipants.eventId, id),
                inArray(eventParticipants.memberId, removedIds),
              ),
            );
        }
        if (addedIds.length > 0) {
          await tx
            .insert(eventParticipants)
            .values(
              addedIds.map((memberId) => ({
                eventId: id,
                memberId,
                roomId: member.roomId,
              })),
            )
            .onConflictDoNothing();
        }
      }

      if (resetReminders) {
        await tx
          .update(eventParticipants)
          .set({ remindedAt: null })
          .where(
            and(
              eq(eventParticipants.roomId, member.roomId),
              eq(eventParticipants.eventId, id),
            ),
          );
      }

      const detail = await this.getDetail(tx, member, id);
      return { detail, addedIds };
    });

    this.publishChanged(actor.roomId, id);
    if (addedIds.length > 0) {
      await this.notifyInvited(actor, detail, addedIds);
    }
    return detail;
  }

  async remove(actor: RoomMembership, id: string): Promise<void> {
    await this.write(actor, async (tx, member) => {
      const existing = await this.lockEvent(tx, member.roomId, id);
      if (!canManageEvent(member, existing)) {
        throw new ForbiddenException(
          'Only the creator or room owner can delete this event',
        );
      }
      await tx
        .delete(events)
        .where(and(eq(events.roomId, member.roomId), eq(events.id, id)));
    });
    this.publishChanged(actor.roomId, id);
  }

  async join(actor: RoomMembership, id: string): Promise<EventDetailDto> {
    const { detail, changed } = await this.write(actor, async (tx, member) => {
      await this.lockEvent(tx, member.roomId, id);
      const inserted = await tx
        .insert(eventParticipants)
        .values({
          eventId: id,
          memberId: member.id,
          roomId: member.roomId,
        })
        .onConflictDoNothing()
        .returning({ memberId: eventParticipants.memberId });
      const detail = await this.getDetail(tx, member, id);
      return { detail, changed: inserted.length > 0 };
    });
    if (changed) this.publishChanged(actor.roomId, id);
    return detail;
  }

  async leave(actor: RoomMembership, id: string): Promise<EventDetailDto> {
    const { detail, changed } = await this.write(actor, async (tx, member) => {
      await this.lockEvent(tx, member.roomId, id);
      const deleted = await tx
        .delete(eventParticipants)
        .where(
          and(
            eq(eventParticipants.roomId, member.roomId),
            eq(eventParticipants.eventId, id),
            eq(eventParticipants.memberId, member.id),
          ),
        )
        .returning({ memberId: eventParticipants.memberId });
      const detail = await this.getDetail(tx, member, id);
      return { detail, changed: deleted.length > 0 };
    });
    if (changed) this.publishChanged(actor.roomId, id);
    return detail;
  }

  /**
   * Claims all unreminded active participants whose upcoming events are inside
   * their reminder lead window and delivers `event.reminder` notifications.
   */
  async sendDueReminders(now = new Date()): Promise<number> {
    const claimed = await this.db.transaction(async (tx) => {
      const result = await tx.execute<ClaimedReminderRow>(sql`
        update event_participants ep
        set reminded_at = ${now}
        from events e, room_members rm
        where ep.room_id = e.room_id
          and ep.event_id = e.id
          and rm.room_id = e.room_id
          and rm.id = ep.member_id
          and ep.reminded_at is null
          and rm.status = 'ACTIVE'
          and e.remind_before_min is not null
          and e.starts_at > ${now}
          and e.starts_at - make_interval(mins => e.remind_before_min) <= ${now}
        returning
          ep.event_id,
          ep.room_id,
          ep.member_id,
          e.title,
          e.location,
          e.starts_at
      `);
      return result.rows;
    });

    if (claimed.length === 0) return 0;

    const byEvent = new Map<
      string,
      {
        roomId: string;
        title: string;
        location: string | null;
        startsAt: Date;
        memberIds: string[];
      }
    >();

    for (const row of claimed) {
      const existing = byEvent.get(row.event_id);
      if (existing) {
        existing.memberIds.push(row.member_id);
      } else {
        byEvent.set(row.event_id, {
          roomId: row.room_id,
          title: row.title,
          location: row.location,
          startsAt:
            row.starts_at instanceof Date
              ? row.starts_at
              : new Date(row.starts_at),
          memberIds: [row.member_id],
        });
      }
    }

    for (const [eventId, batch] of byEvent) {
      const when = formatEventTimeVn(batch.startsAt);
      const body = batch.location
        ? `Bắt đầu lúc ${when} · ${batch.location}`
        : `Bắt đầu lúc ${when}`;
      await this.notifications.notifyMembers(batch.memberIds, {
        roomId: batch.roomId,
        type: 'event.reminder',
        title: `Sắp diễn ra: ${batch.title}`,
        body,
        data: { eventId },
      });
    }

    return claimed.length;
  }

  private async notifyInvited(
    actor: RoomMembership,
    event: EventDetailDto,
    memberIds: string[],
  ) {
    const when = formatEventTimeVn(event.startsAt);
    const body = event.location ? `${when} · ${event.location}` : when;
    await this.notifications.notifyMembers(memberIds, {
      roomId: actor.roomId,
      type: 'event.created',
      title: `Sự kiện mới: ${event.title}`,
      body,
      data: { eventId: event.id },
      actorUserId: actor.userId,
    });
  }

  private publishChanged(roomId: string, eventId: string) {
    this.gateway.publish('event:changed', { roomId, eventId });
  }

  private selectEvents(db: Db) {
    return db
      .select({
        id: events.id,
        title: events.title,
        description: events.description,
        location: events.location,
        startsAt: events.startsAt,
        endsAt: events.endsAt,
        remindBeforeMin: events.remindBeforeMin,
        creatorMemberId: events.creatorMemberId,
        creatorUserId: creatorMember.userId,
        creatorName: creatorUser.displayName,
        creatorAvatarFileId: creatorUser.avatarFileId,
        creatorAvatarUrl: creatorUser.avatarUrl,
        createdAt: events.createdAt,
        updatedAt: events.updatedAt,
      })
      .from(events)
      .innerJoin(
        creatorMember,
        and(
          eq(creatorMember.roomId, events.roomId),
          eq(creatorMember.id, events.creatorMemberId),
        ),
      )
      .innerJoin(creatorUser, eq(creatorUser.id, creatorMember.userId));
  }

  private async getDetail(
    db: Db,
    actor: RoomMembership,
    id: string,
  ): Promise<EventDetailDto> {
    const [row] = await this.selectEvents(db).where(
      and(eq(events.roomId, actor.roomId), eq(events.id, id)),
    );
    if (!row) throw new NotFoundException('Event not found');

    const participants = await db
      .select({
        memberId: participantMember.id,
        userId: participantMember.userId,
        displayName: participantUser.displayName,
        avatarFileId: participantUser.avatarFileId,
        avatarUrl: participantUser.avatarUrl,
      })
      .from(eventParticipants)
      .innerJoin(
        participantMember,
        and(
          eq(participantMember.roomId, eventParticipants.roomId),
          eq(participantMember.id, eventParticipants.memberId),
        ),
      )
      .innerJoin(
        participantUser,
        eq(participantUser.id, participantMember.userId),
      )
      .where(
        and(
          eq(eventParticipants.roomId, actor.roomId),
          eq(eventParticipants.eventId, id),
        ),
      )
      .orderBy(asc(participantUser.displayName), asc(participantMember.id));

    const mappedParticipants: EventMemberDto[] = participants.map((p) => ({
      memberId: p.memberId,
      userId: p.userId,
      displayName: p.displayName,
      avatarUrl: this.fileUrls.resolveAvatarUrl(p.avatarFileId, p.avatarUrl),
    }));

    const summary = this.toSummary(
      actor,
      row,
      mappedParticipants.length,
      mappedParticipants.some((p) => p.memberId === actor.id),
    );
    return {
      id: summary.id,
      title: summary.title,
      description: summary.description,
      location: summary.location,
      startsAt: summary.startsAt,
      endsAt: summary.endsAt,
      remindBeforeMin: summary.remindBeforeMin,
      creator: summary.creator,
      participantCount: summary.participantCount,
      isJoined: summary.isJoined,
      canManage: summary.canManage,
      createdAt: summary.createdAt,
      updatedAt: summary.updatedAt,
      participants: mappedParticipants,
    };
  }

  private async loadParticipantStats(
    db: Db,
    roomId: string,
    actorMemberId: string,
    eventIds: readonly string[],
  ): Promise<Map<string, { count: number; isJoined: boolean }>> {
    if (eventIds.length === 0) return new Map();
    const rows = await db
      .select({
        eventId: eventParticipants.eventId,
        memberId: eventParticipants.memberId,
      })
      .from(eventParticipants)
      .where(
        and(
          eq(eventParticipants.roomId, roomId),
          inArray(eventParticipants.eventId, [...eventIds]),
        ),
      );
    const map = new Map<string, { count: number; isJoined: boolean }>();
    for (const row of rows) {
      const current = map.get(row.eventId) ?? { count: 0, isJoined: false };
      current.count += 1;
      if (row.memberId === actorMemberId) current.isJoined = true;
      map.set(row.eventId, current);
    }
    return map;
  }

  private toSummary(
    actor: RoomMembership,
    row: Awaited<ReturnType<EventsService['selectEvents']>>[number],
    participantCount: number,
    isJoined: boolean,
  ): EventSummaryDto {
    return {
      id: row.id,
      title: row.title,
      description: row.description,
      location: row.location,
      startsAt: row.startsAt,
      endsAt: row.endsAt,
      remindBeforeMin: row.remindBeforeMin,
      creator: {
        memberId: row.creatorMemberId,
        userId: row.creatorUserId,
        displayName: row.creatorName,
        avatarUrl: this.fileUrls.resolveAvatarUrl(
          row.creatorAvatarFileId,
          row.creatorAvatarUrl,
        ),
      },
      participantCount,
      isJoined,
      canManage: canManageEvent(actor, {
        creatorMemberId: row.creatorMemberId,
      }),
      createdAt: row.createdAt,
      updatedAt: row.updatedAt,
    };
  }

  private async lockEvent(tx: Transaction, roomId: string, id: string) {
    const [row] = await tx
      .select()
      .from(events)
      .where(and(eq(events.roomId, roomId), eq(events.id, id)))
      .for('update');
    if (!row) throw new NotFoundException('Event not found');
    return row;
  }

  private async checkActiveMembers(
    tx: Transaction,
    roomId: string,
    memberIds: readonly string[],
  ) {
    if (memberIds.length === 0) return;
    const rows = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, [...memberIds]),
        ),
      )
      .for('key share');
    if (rows.length !== memberIds.length) {
      throw new UnprocessableEntityException(
        'All participants must be active members of this room',
      );
    }
  }

  private write<T>(
    actor: RoomMembership,
    work: (tx: Transaction, member: RoomMembership) => Promise<T>,
  ) {
    return this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({ status: rooms.status })
        .from(rooms)
        .where(eq(rooms.id, actor.roomId))
        .for('share');
      if (room?.status !== 'ACTIVE') throw new ForbiddenException();

      const [current] = await tx
        .select({
          role: roomMembers.role,
          permissions: roomMembers.permissions,
        })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.id, actor.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        );
      if (!current) throw new ForbiddenException();

      return work(tx, {
        ...actor,
        role: current.role,
        permissions: current.permissions,
      });
    });
  }
}
