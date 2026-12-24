import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, gt, isNull, sql, type SQL } from 'drizzle-orm';
import { DrizzleQueryError } from 'drizzle-orm/errors';
import { DatabaseError } from 'pg';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { chores } from '../../database/schema/household.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { absences } from '../../database/schema/stays.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  AbsenceChoreDto,
  AbsenceResponseDto,
  CreateAbsenceDto,
  CreatedAbsenceDto,
  ListAbsencesQueryDto,
} from './dto/stays.dto.js';
import { dayNumber, rangeLength } from './stay-days.js';
import { StaysService } from './stays.service.js';

/** Longest absence one request may cover. */
export const MAX_ABSENCE_DAYS = 366;

const requestedAtText = sql<string>`to_char(${absences.requestedAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

function violates(error: unknown, constraint: string): boolean {
  return (
    error instanceof DrizzleQueryError &&
    error.cause instanceof DatabaseError &&
    error.cause.constraint === constraint
  );
}

/**
 * Absence requests (F5) follow the request lifecycle of README §7.1: the
 * member submits, the owner approves or rejects, or the member withdraws
 * while it is pending. The owner's own absence is approved on submission.
 */
@Injectable()
export class AbsencesService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StaysService) private readonly stays: StaysService,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async create(
    member: RoomMembership,
    dto: CreateAbsenceDto,
  ): Promise<CreatedAbsenceDto> {
    const { startDate, endDate } = dto;
    if (dayNumber(endDate) < dayNumber(startDate)) {
      throw unprocessable('endDate', 'endDate must be on or after startDate');
    }
    if (rangeLength({ from: startDate, to: endDate }) > MAX_ABSENCE_DAYS) {
      throw unprocessable(
        'endDate',
        `an absence can last at most ${MAX_ABSENCE_DAYS} days`,
      );
    }

    let id: string;
    try {
      id = await this.db.transaction(async (tx) => {
        // Serialises with move-in date changes (StaysService.setMoveIn).
        await tx
          .select({ id: roomMembers.id })
          .from(roomMembers)
          .where(eq(roomMembers.id, member.id))
          .for('update');
        const stayStart = (
          await this.stays.activeStayStarts(member.roomId, [member.id], tx)
        ).get(member.id);
        if (!stayStart) throw new ForbiddenException();
        if (dayNumber(startDate) < dayNumber(stayStart)) {
          throw unprocessable(
            'startDate',
            `startDate must be on or after your move-in date, ${stayStart}`,
          );
        }

        const selfApproved = member.role === 'OWNER';
        const [created] = await tx
          .insert(absences)
          .values({
            roomId: member.roomId,
            memberId: member.id,
            startDate,
            endDate,
            reason: dto.reason,
            note: dto.note ?? null,
            ...(selfApproved && {
              status: 'APPROVED' as const,
              reviewedByMemberId: member.id,
              resolvedAt: sql`now()`,
            }),
          })
          .returning({ id: absences.id });
        return created.id;
      });
    } catch (error) {
      if (violates(error, 'absences_no_overlap')) {
        throw new ConflictException(
          'These dates overlap another pending or approved absence',
        );
      }
      throw error;
    }
    const absence = await this.get(member.roomId, id);
    // The owner's own absence is approved at once, so nobody needs to review it.
    if (absence.status === 'PENDING') {
      const [owner] = await this.db
        .select({ memberId: rooms.ownerMemberId })
        .from(rooms)
        .where(eq(rooms.id, member.roomId));
      if (owner?.memberId)
        await this.notifications.notifyMembers([owner.memberId], {
          roomId: member.roomId,
          type: 'absence.requested',
          title: 'Yêu cầu vắng mặt',
          body: `${absence.member.displayName} vắng ${dateRange(absence)}`,
          data: { absenceId: absence.id },
          actorUserId: member.userId,
        });
    }
    const choreConflicts = await this.choresDuring(absence);
    if (choreConflicts.length > 0) {
      const names = choreConflicts
        .slice(0, 3)
        .map((chore) => `${chore.title} ${shortDate(chore.dueAt)}`);
      await this.notifications.notifyMembers([member.id], {
        roomId: member.roomId,
        type: 'chore.absence',
        title: `Bạn có ${choreConflicts.length} việc nhà trong lúc vắng`,
        body: `${names.join(', ')}${choreConflicts.length > 3 ? '…' : ''}. Hãy xin đổi ca trực.`,
        data: { absenceId: absence.id, choreId: choreConflicts[0].id },
      });
    }
    return Object.assign(absence, { choreConflicts });
  }

  /** Unfinished chores the member still has to do while they are away. */
  private choresDuring(
    absence: AbsenceResponseDto,
  ): Promise<AbsenceChoreDto[]> {
    return this.db
      .select({ id: chores.id, title: chores.title, dueAt: chores.dueAt })
      .from(chores)
      .where(
        and(
          eq(chores.assigneeMemberId, absence.member.id),
          eq(chores.status, 'TODO'),
          isNull(chores.deletedAt),
          gt(chores.dueAt, sql`now()`),
          sql`(${chores.dueAt} at time zone 'Asia/Ho_Chi_Minh')::date between ${absence.startDate}::date and ${absence.endDate}::date`,
        ),
      )
      .orderBy(asc(chores.dueAt), asc(chores.id));
  }

  async list(
    roomId: string,
    query: ListAbsencesQueryDto,
  ): Promise<CursorPage<AbsenceResponseDto>> {
    const filters: (SQL | undefined)[] = [eq(absences.roomId, roomId)];
    if (query.status) filters.push(eq(absences.status, query.status));
    if (query.memberId) {
      filters.push(eq(absences.memberId, query.memberId.toLowerCase()));
    }
    if (query.cursor) {
      const { createdAt, id } = decodeCursor(query.cursor);
      filters.push(
        sql`(${absences.requestedAt}, ${absences.id}) < (${createdAt}::timestamptz, ${id}::uuid)`,
      );
    }

    const rows = await this.select()
      .where(and(...filters))
      .orderBy(desc(absences.requestedAt), desc(absences.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map((row) => toResponse(row, this.fileUrls)),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({ createdAt: last.requestedAtText, id: last.id })
          : null,
    };
  }

  approve(member: RoomMembership, absenceId: string) {
    return this.resolve(member, absenceId, { status: 'APPROVED' });
  }

  reject(member: RoomMembership, absenceId: string, rejectReason: string) {
    return this.resolve(member, absenceId, {
      status: 'REJECTED',
      rejectReason,
    });
  }

  /** The requester withdraws their own pending absence. */
  async cancel(
    member: RoomMembership,
    absenceId: string,
  ): Promise<AbsenceResponseDto> {
    await this.db.transaction(async (tx) => {
      const absence = await this.lockPending(tx, member.roomId, absenceId);
      if (absence.memberId !== member.id) {
        throw new ForbiddenException(
          'Only the requester may cancel an absence',
        );
      }
      await tx
        .update(absences)
        .set({ status: 'CANCELLED', resolvedAt: sql`now()` })
        .where(eq(absences.id, absenceId));
    });
    return this.get(member.roomId, absenceId);
  }

  private async resolve(
    member: RoomMembership,
    absenceId: string,
    decision:
      { status: 'APPROVED' } | { status: 'REJECTED'; rejectReason: string },
  ): Promise<AbsenceResponseDto> {
    await this.db.transaction(async (tx) => {
      // Share-lock the room so ownership cannot move during the review.
      const [room] = await tx
        .select({ ownerMemberId: rooms.ownerMemberId })
        .from(rooms)
        .where(eq(rooms.id, member.roomId))
        .for('share');
      if (room?.ownerMemberId !== member.id) {
        throw new ForbiddenException('Only the room owner may review absences');
      }

      await this.lockPending(tx, member.roomId, absenceId);
      await tx
        .update(absences)
        .set({
          ...decision,
          reviewedByMemberId: member.id,
          resolvedAt: sql`now()`,
        })
        .where(eq(absences.id, absenceId));
    });
    const absence = await this.get(member.roomId, absenceId);
    const approved = decision.status === 'APPROVED';
    const conflicts = approved ? await this.choresDuring(absence) : [];
    await this.notifications.notifyMembers([absence.member.id], {
      roomId: member.roomId,
      type: approved ? 'absence.approved' : 'absence.rejected',
      title: approved ? 'Đã duyệt lịch vắng mặt' : 'Lịch vắng mặt bị từ chối',
      body: approved
        ? dateRange(absence) +
          (conflicts.length > 0
            ? `. Bạn còn ${conflicts.length} việc nhà chưa đổi ca.`
            : '')
        : `${dateRange(absence)}: ${absence.rejectReason ?? ''}`,
      data: { absenceId: absence.id },
      actorUserId: member.userId,
    });
    return absence;
  }

  /** Locks an absence of the room and checks that it is still pending. */
  private async lockPending(tx: Transaction, roomId: string, id: string) {
    const [absence] = await tx
      .select({ memberId: absences.memberId, status: absences.status })
      .from(absences)
      .where(and(eq(absences.id, id), eq(absences.roomId, roomId)))
      .for('update');
    if (!absence) throw new NotFoundException('Absence not found');
    if (absence.status !== 'PENDING') {
      throw new ConflictException(
        `The absence is already ${absence.status.toLowerCase()}`,
      );
    }
    return absence;
  }

  private async get(roomId: string, id: string): Promise<AbsenceResponseDto> {
    const [row] = await this.select().where(
      and(eq(absences.id, id), eq(absences.roomId, roomId)),
    );
    if (!row) throw new NotFoundException('Absence not found');
    return toResponse(row, this.fileUrls);
  }

  private select() {
    return this.db
      .select({
        id: absences.id,
        memberId: absences.memberId,
        userId: roomMembers.userId,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
        startDate: absences.startDate,
        endDate: absences.endDate,
        reason: absences.reason,
        note: absences.note,
        status: absences.status,
        requestedAt: absences.requestedAt,
        requestedAtText,
        reviewedByMemberId: absences.reviewedByMemberId,
        resolvedAt: absences.resolvedAt,
        rejectReason: absences.rejectReason,
      })
      .from(absences)
      .innerJoin(roomMembers, eq(roomMembers.id, absences.memberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .$dynamic();
  }
}

type AbsenceRow = Awaited<ReturnType<AbsencesService['select']>>[number];

function toResponse(
  row: AbsenceRow,
  fileUrls: FileUrlSigner,
): AbsenceResponseDto {
  const {
    memberId,
    userId,
    displayName,
    avatarUrl,
    avatarFileId,
    requestedAtText,
    ...rest
  } = row;
  void requestedAtText;
  return {
    ...rest,
    member: {
      id: memberId,
      userId,
      displayName,
      avatarUrl: fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    },
  };
}

function shortDate(date: Date) {
  return date.toLocaleDateString('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    day: '2-digit',
    month: '2-digit',
  });
}

/** `24/12 – 26/12` for notification text. */
function dateRange({ startDate, endDate }: AbsenceResponseDto) {
  const short = (date: string) => date.slice(8, 10) + '/' + date.slice(5, 7);
  return startDate === endDate
    ? short(startDate)
    : `${short(startDate)} – ${short(endDate)}`;
}
