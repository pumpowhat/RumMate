import { Inject, Injectable } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { sql } from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database } from '../../database/database.types.js';
import type { ExpenseCategory } from '../expenses/dto/expense.dto.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { currentLocalDate } from '../stays/stay-days.js';
import {
  bucketDailyTotals,
  computeChangePercent,
  resolveReportWindow,
} from './report-period.js';
import type {
  ReportSummaryDto,
  ReportSummaryQueryDto,
} from './reports.dto.js';

interface CategoryRow {
  category: ExpenseCategory;
  amount: string;
}

interface MemberRow {
  member_id: string;
  display_name: string;
  avatar_url: string | null;
  avatar_file_id: string | null;
  active: boolean;
  paid: string;
  share: string;
}

interface TotalRow {
  total: string;
}

interface DailyRow {
  spent_on: string;
  total: string;
}

@Injectable()
export class ReportsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  /**
   * Financial spending summary for a room (F19), derived solely from live
   * `expenses` and `expense_splits` in `Asia/Ho_Chi_Minh` calendar periods.
   */
  async summary(
    member: RoomMembership,
    query: ReportSummaryQueryDto,
  ): Promise<ReportSummaryDto> {
    const period = query.period ?? 'MONTH';
    const anchorDate = query.date ?? currentLocalDate();
    const window = resolveReportWindow(period, anchorDate);
    const { from, to } = window.current;
    const trendFrom = window.trend[0].from;
    const trendTo = window.trend[window.trend.length - 1].to;

    const [categoryRes, memberRes, prevRes, trendRes] = await Promise.all([
      this.db.execute<CategoryRow>(sql`
        select e.category, sum(e.amount) as amount
        from expenses e
        where e.room_id = ${member.roomId}
          and e.deleted_at is null
          and e.spent_on between ${from}::date and ${to}::date
        group by e.category
        order by sum(e.amount) desc, e.category asc
      `),
      this.db.execute<MemberRow>(sql`
        with paid_agg as (
          select e.payer_member_id as member_id, sum(e.amount) as paid
          from expenses e
          where e.room_id = ${member.roomId}
            and e.deleted_at is null
            and e.spent_on between ${from}::date and ${to}::date
          group by e.payer_member_id
        ),
        share_agg as (
          select s.member_id, sum(s.share) as share
          from expense_splits s
          join expenses e
            on e.room_id = s.room_id and e.id = s.expense_id
          where e.room_id = ${member.roomId}
            and e.deleted_at is null
            and e.spent_on between ${from}::date and ${to}::date
          group by s.member_id
        )
        select m.id as member_id,
          u.display_name,
          u.avatar_url,
          u.avatar_file_id,
          (m.status = 'ACTIVE') as active,
          coalesce(p.paid, 0) as paid,
          coalesce(s.share, 0) as share
        from room_members m
        join users u on u.id = m.user_id
        left join paid_agg p on p.member_id = m.id
        left join share_agg s on s.member_id = m.id
        where m.room_id = ${member.roomId}
          and (
            m.status = 'ACTIVE'
            or coalesce(p.paid, 0) > 0
            or coalesce(s.share, 0) > 0
          )
        order by coalesce(p.paid, 0) desc,
          coalesce(s.share, 0) desc,
          m.status <> 'ACTIVE',
          m.joined_at asc,
          m.id asc
      `),
      this.db.execute<TotalRow>(sql`
        select coalesce(sum(e.amount), 0) as total
        from expenses e
        where e.room_id = ${member.roomId}
          and e.deleted_at is null
          and e.spent_on between ${window.previous.from}::date and ${window.previous.to}::date
      `),
      this.db.execute<DailyRow>(sql`
        select e.spent_on::text as spent_on, sum(e.amount) as total
        from expenses e
        where e.room_id = ${member.roomId}
          and e.deleted_at is null
          and e.spent_on between ${trendFrom}::date and ${trendTo}::date
        group by e.spent_on
      `),
    ]);

    const byCategory = categoryRes.rows
      .map((row) => ({
        category: row.category,
        amount: Number(row.amount),
      }))
      .filter((row) => row.amount > 0);

    const total = byCategory.reduce((sum, item) => sum + item.amount, 0);
    const previousTotal = Number(prevRes.rows[0]?.total ?? 0);

    const byMember = memberRes.rows.map((row) => ({
      member: {
        memberId: row.member_id,
        displayName: row.display_name,
        avatarUrl: this.fileUrls.resolveAvatarUrl(
          row.avatar_file_id,
          row.avatar_url,
        ),
        active: row.active,
      },
      paid: Number(row.paid),
      share: Number(row.share),
    }));

    const trend = bucketDailyTotals(
      window.trend,
      trendRes.rows.map((row) => ({
        spentOn: row.spent_on,
        total: Number(row.total),
      })),
    );

    return {
      period,
      from,
      to,
      total,
      previousTotal,
      changePercent: computeChangePercent(total, previousTotal),
      byCategory,
      byMember,
      trend,
    };
  }
}
