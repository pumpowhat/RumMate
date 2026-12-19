import {
  ForbiddenException,
  Inject,
  Injectable,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, eq, gte, inArray, lte, min, sql } from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers } from '../../database/schema/rooms.js';
import { absences } from '../../database/schema/stays.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import type {
  CalendarAbsenceDto,
  MoveInResponseDto,
  StayCalendarResponseDto,
} from './dto/stays.dto.js';
import {
  currentLocalDate,
  dayNumber,
  monthRange,
  presentDays,
  type DateRange,
} from './stay-days.js';

/** How far ahead a move-in date may be set. */
export const MAX_MOVE_IN_DAYS_AHEAD = 366;

function invalidMoveIn(message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field: 'moveInOn', message }],
  });
}

/** Move-in date, or the local join date when it is not set (README §6.1). */
export const stayStartSql = sql<string>`coalesce(${roomMembers.moveInOn}, (${roomMembers.joinedAt} at time zone 'Asia/Ho_Chi_Minh')::date)::text`;

/**
 * Stays and days present (F5). F12 splits by days of stay and F21 skips
 * absent members with these numbers.
 */
@Injectable()
export class StaysService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  /** Active members among `memberIds`, with the first day of their stay. */
  async activeStayStarts(
    roomId: string,
    memberIds: string[],
    db: Database | Transaction = this.db,
  ): Promise<Map<string, string>> {
    if (memberIds.length === 0) return new Map();
    const rows = await db
      .select({ id: roomMembers.id, stayStart: stayStartSql })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, memberIds),
        ),
      );
    return new Map(rows.map((r) => [r.id, r.stayStart]));
  }

  /**
   * Days each member is present in `period`: from their stay start, minus
   * approved absences. Members missing from `stayStarts` are left out.
   */
  async presentDaysByMember(
    roomId: string,
    stayStarts: Map<string, string>,
    period: DateRange,
  ): Promise<Map<string, number>> {
    const ids = [...stayStarts.keys()];
    const away = await this.overlappingAbsences(roomId, ids, period, [
      'APPROVED',
    ]);
    return new Map(
      ids.map((id) => [
        id,
        presentDays(
          period,
          stayStarts.get(id)!,
          (away.get(id) ?? []).map(toRange),
        ),
      ]),
    );
  }

  /**
   * Sets the caller's own move-in date, or clears it with `null` to fall
   * back to the local join date. Pending and approved absences must stay
   * within the stay, so the date may not be after the first of them.
   */
  async setMoveIn(
    member: RoomMembership,
    moveInOn: string | null,
  ): Promise<MoveInResponseDto> {
    if (
      moveInOn !== null &&
      dayNumber(moveInOn) - dayNumber(currentLocalDate()) >
        MAX_MOVE_IN_DAYS_AHEAD
    ) {
      throw invalidMoveIn(
        `moveInOn can be at most ${MAX_MOVE_IN_DAYS_AHEAD} days from today`,
      );
    }

    return this.db.transaction(async (tx) => {
      // Absence requests lock the same row, so neither change can slip
      // past the other's date check.
      const [locked] = await tx
        .select({ id: roomMembers.id })
        .from(roomMembers)
        .where(
          and(eq(roomMembers.id, member.id), eq(roomMembers.status, 'ACTIVE')),
        )
        .for('update');
      if (!locked) throw new ForbiddenException();

      const [updated] = await tx
        .update(roomMembers)
        .set({ moveInOn })
        .where(eq(roomMembers.id, member.id))
        .returning({ moveInOn: roomMembers.moveInOn, stayStart: stayStartSql });

      const [{ firstAbsence }] = await tx
        .select({ firstAbsence: min(absences.startDate) })
        .from(absences)
        .where(
          and(
            eq(absences.memberId, member.id),
            inArray(absences.status, ['PENDING', 'APPROVED']),
          ),
        );
      if (
        firstAbsence &&
        dayNumber(firstAbsence) < dayNumber(updated.stayStart)
      ) {
        throw invalidMoveIn(
          `moveInOn must be on or before your first absence, ${firstAbsence}`,
        );
      }

      return { memberId: member.id, ...updated };
    });
  }

  /** The month calendar of the active members (`GET /rooms/:id/stays`). */
  async calendar(
    roomId: string,
    month: string,
  ): Promise<StayCalendarResponseDto> {
    const period = monthRange(month);
    const members = await this.db
      .select({
        id: roomMembers.id,
        userId: roomMembers.userId,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
        stayStart: stayStartSql,
      })
      .from(roomMembers)
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(eq(roomMembers.roomId, roomId), eq(roomMembers.status, 'ACTIVE')),
      )
      .orderBy(
        asc(roomMembers.role),
        asc(roomMembers.joinedAt),
        asc(roomMembers.id),
      );
    const away = await this.overlappingAbsences(
      roomId,
      members.map((m) => m.id),
      period,
      ['PENDING', 'APPROVED'],
    );

    return {
      month,
      ...period,
      members: members.map(
        ({ stayStart, avatarFileId, avatarUrl, ...member }) => {
          const list = away.get(member.id) ?? [];
          const approved = list.filter((a) => a.status === 'APPROVED');
          return {
            member: {
              ...member,
              avatarUrl: this.fileUrls.resolveAvatarUrl(
                avatarFileId,
                avatarUrl,
              ),
            },
            stayStart,
            presentDays: presentDays(period, stayStart, approved.map(toRange)),
            absences: list,
          };
        },
      ),
    };
  }

  private async overlappingAbsences(
    roomId: string,
    memberIds: string[],
    period: DateRange,
    statuses: CalendarAbsenceDto['status'][],
  ): Promise<Map<string, CalendarAbsenceDto[]>> {
    const byMember = new Map<string, CalendarAbsenceDto[]>();
    if (memberIds.length === 0) return byMember;
    const rows = await this.db
      .select({
        id: absences.id,
        memberId: absences.memberId,
        startDate: absences.startDate,
        endDate: absences.endDate,
        reason: absences.reason,
        status: absences.status,
      })
      .from(absences)
      .where(
        and(
          eq(absences.roomId, roomId),
          inArray(absences.status, statuses),
          inArray(absences.memberId, memberIds),
          lte(absences.startDate, period.to),
          gte(absences.endDate, period.from),
        ),
      )
      .orderBy(asc(absences.startDate), asc(absences.id));
    for (const { memberId, ...absence } of rows) {
      const list = byMember.get(memberId) ?? [];
      list.push(absence as CalendarAbsenceDto);
      byMember.set(memberId, list);
    }
    return byMember;
  }
}

function toRange(absence: CalendarAbsenceDto): DateRange {
  return { from: absence.startDate, to: absence.endDate };
}
