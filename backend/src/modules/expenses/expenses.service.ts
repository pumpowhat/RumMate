import { Inject, Injectable } from '@nestjs/common';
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
import { dayNumber, type DateRange } from '../stays/stay-days.js';
import { StaysService } from '../stays/stays.service.js';

/** Longest stay period a DAYS split accepts. */
export const MAX_STAY_PERIOD_DAYS = 366;

@Injectable()
export class ExpensesService {
  constructor(
    @Inject(StaysService) private readonly stays: StaysService,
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
    const stayStarts = await this.stays.activeStayStarts(roomId, ids);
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
      const days = await this.stays.presentDaysByMember(
        roomId,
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
}
