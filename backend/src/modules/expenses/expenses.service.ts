import { Inject, Injectable } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, eq, gte, inArray, lte, sql } from 'drizzle-orm';
import type { Database } from '../../database/database.types.js';
import { absences, roomMembers } from '../../database/schema/index.js';
import type {
  PreviewSplitDto,
  PreviewSplitResponseDto,
} from './dto/preview-split.dto.js';
import {
  checkMembers,
  SplitError,
  SplitService,
  type SplitMember,
} from './split.service.js';
import { dayNumber, presentDays, type DateRange } from './stay-days.js';

/** Longest stay period a DAYS split accepts. */
export const MAX_STAY_PERIOD_DAYS = 366;

@Injectable()
export class ExpensesService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(SplitService) private readonly splitter: SplitService,
  ) {}

  /**
   * Computes the shares of an expense without saving anything, so the app
   * can show them before the expense is recorded (README §7.2, F12).
   */
  async previewSplit(
    roomId: string,
    dto: PreviewSplitDto,
  ): Promise<PreviewSplitResponseDto> {
    checkMembers(dto.members);
    const period = this.stayPeriod(dto);
    const ids = dto.members.map((m) => m.memberId.toLowerCase());
    const stayStarts = await this.activeMemberStayStarts(roomId, ids);
    const outsiders = ids.flatMap((id, i) => (stayStarts.has(id) ? [] : [i]));
    if (outsiders.length > 0) {
      throw new SplitError(
        outsiders.map((i) => ({
          field: `members.${i}.memberId`,
          message: 'memberId is not an active member of this room',
        })),
      );
    }

    let members: SplitMember[] = dto.members.map((m, i) => ({
      memberId: ids[i],
      weight: m.weight,
    }));
    if (period) {
      const days = await this.presentDaysByMember(
        roomId,
        ids,
        stayStarts,
        period,
      );
      members = ids.map((id) => ({ memberId: id, weight: days.get(id) ?? 0 }));
    }

    return {
      amount: dto.amount,
      splitMode: dto.splitMode,
      shares: this.splitter.split(dto.amount, dto.splitMode, members),
    };
  }

  /** The stay period of a DAYS split; other modes must not send one. */
  private stayPeriod(dto: PreviewSplitDto): DateRange | null {
    const { splitMode, stayFrom, stayTo } = dto;
    if (splitMode !== 'DAYS') {
      if (stayFrom !== undefined || stayTo !== undefined) {
        throw new SplitError([
          {
            field: stayFrom !== undefined ? 'stayFrom' : 'stayTo',
            message:
              'stayFrom and stayTo are only used with the DAYS split mode',
          },
        ]);
      }
      return null;
    }
    if (stayFrom === undefined || stayTo === undefined) {
      throw new SplitError([
        {
          field: stayFrom === undefined ? 'stayFrom' : 'stayTo',
          message: 'stayFrom and stayTo are required to split by days of stay',
        },
      ]);
    }
    const length = dayNumber(stayTo) - dayNumber(stayFrom) + 1;
    if (length < 1 || length > MAX_STAY_PERIOD_DAYS) {
      throw new SplitError([
        {
          field: 'stayTo',
          message: `stayTo must be on or after stayFrom, at most ${MAX_STAY_PERIOD_DAYS} days later`,
        },
      ]);
    }
    return { from: stayFrom, to: stayTo };
  }

  /**
   * Active members among `ids`, with the first day of their stay: the
   * move-in date, or the local join date when it is not set.
   */
  private async activeMemberStayStarts(
    roomId: string,
    ids: string[],
  ): Promise<Map<string, string>> {
    const rows = await this.db
      .select({
        id: roomMembers.id,
        stayStart: sql<string>`coalesce(${roomMembers.moveInOn}, (${roomMembers.joinedAt} at time zone 'Asia/Ho_Chi_Minh')::date)::text`,
      })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, ids),
        ),
      );
    return new Map(rows.map((r) => [r.id, r.stayStart]));
  }

  private async presentDaysByMember(
    roomId: string,
    ids: string[],
    stayStarts: Map<string, string>,
    period: DateRange,
  ): Promise<Map<string, number>> {
    const rows = await this.db
      .select({
        memberId: absences.memberId,
        from: absences.startDate,
        to: absences.endDate,
      })
      .from(absences)
      .where(
        and(
          eq(absences.roomId, roomId),
          eq(absences.status, 'APPROVED'),
          inArray(absences.memberId, ids),
          lte(absences.startDate, period.to),
          gte(absences.endDate, period.from),
        ),
      );
    const absentByMember = new Map<string, DateRange[]>();
    for (const row of rows) {
      const list = absentByMember.get(row.memberId) ?? [];
      list.push({ from: row.from, to: row.to });
      absentByMember.set(row.memberId, list);
    }
    return new Map(
      ids.map((id) => [
        id,
        presentDays(period, stayStarts.get(id)!, absentByMember.get(id) ?? []),
      ]),
    );
  }
}
