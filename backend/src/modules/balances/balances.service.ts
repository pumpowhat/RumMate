import { Inject, Injectable, Logger, NotFoundException } from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, inArray, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database } from '../../database/database.types.js';
import { settlements } from '../../database/schema/finance.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import {
  decodeLedgerCursor,
  encodeLedgerCursor,
} from '../expenses/ledger-cursor.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { monthRange } from '../stays/stay-days.js';
import type {
  BalanceEntryDto,
  BalanceEntryKind,
  BalanceMemberDto,
  BalancesDto,
  MemberBalanceDto,
  SettlementDto,
  SettleUpDto,
} from './dto/balance.dto.js';
import { settleUp, type MemberNet, type Transfer } from './settle-up.js';

interface BalanceRow {
  member_id: string;
  display_name: string;
  avatar_url: string | null;
  avatar_file_id: string | null;
  net: string;
  active: boolean;
}

interface EntryRow {
  kind: BalanceEntryKind;
  id: string;
  title: string;
  date: string;
  at: Date;
  effect: string;
  amount: string;
  paid_by_member: boolean;
}

export interface BalanceDrift {
  roomId: string;
  memberId: string;
  stored: number;
  ledger: number;
}

const settlementCreatedAt = sql<string>`to_char(${settlements.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')`;

@Injectable()
export class BalancesService {
  private readonly logger = new Logger(BalancesService.name);

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  /** Every active member's balance, plus former members who still have one. */
  async list(member: RoomMembership): Promise<BalancesDto> {
    const items = await this.roomBalances(member.roomId);
    return {
      myMemberId: member.id,
      myNet: items.find((item) => item.memberId === member.id)?.net ?? 0,
      items,
    };
  }

  /** The fewest transfers that settle the room, from the stored balances. */
  async settleUp(member: RoomMembership): Promise<SettleUpDto> {
    const items = await this.roomBalances(member.roomId);
    const byId = new Map(items.map((item) => [item.memberId, item]));
    const who = (memberId: string): BalanceMemberDto => {
      const { displayName, avatarUrl } = byId.get(memberId)!;
      return { memberId, displayName, avatarUrl };
    };
    return {
      transfers: settleUp(items).map((t) => ({
        from: who(t.fromMemberId),
        to: who(t.toMemberId),
        amount: t.amount,
      })),
    };
  }

  /**
   * The ledger entries behind one member's balance, newest first: each live
   * expense they paid or share in, and each confirmed payment they sent or
   * received. Their effects add up to the member's balance.
   */
  async entries(
    member: RoomMembership,
    memberId: string,
    query: { cursor?: string; limit: number },
  ): Promise<CursorPage<BalanceEntryDto>> {
    const [target] = await this.db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, member.roomId),
          eq(roomMembers.id, memberId),
        ),
      );
    if (!target) throw new NotFoundException('Member not found');

    const cursor = query.cursor ? decodeLedgerCursor(query.cursor) : undefined;
    const { rows } = await this.db.execute<EntryRow>(sql`
      select kind, id, title, day::text as date, at, effect, amount, paid_by_member
      from (
        select 'EXPENSE' as kind, e.id, e.title, e.spent_on as day, e.created_at as at,
          (case when e.payer_member_id = ${memberId} then e.amount else 0 end)
            - coalesce(s.share, 0) as effect,
          e.amount, e.payer_member_id = ${memberId} as paid_by_member
        from expenses e
        left join expense_splits s on s.expense_id = e.id and s.member_id = ${memberId}
        where e.room_id = ${member.roomId}
          and e.deleted_at is null
          and (e.payer_member_id = ${memberId} or s.member_id is not null)
        union all
        select 'PAYMENT', p.id, u.display_name,
          (p.resolved_at at time zone 'Asia/Ho_Chi_Minh')::date, p.resolved_at,
          case when p.from_member_id = ${memberId} then p.amount else -p.amount end,
          p.amount, false
        from payments p
        join room_members other on other.id = case
          when p.from_member_id = ${memberId} then p.to_member_id
          else p.from_member_id end
        join users u on u.id = other.user_id
        where p.room_id = ${member.roomId}
          and p.status = 'CONFIRMED'
          and (p.from_member_id = ${memberId} or p.to_member_id = ${memberId})
      ) entries
      where ${
        cursor
          ? sql`(day, at, id) < (${cursor.spentOn}::date, ${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
          : sql`true`
      }
      order by day desc, at desc, id desc
      limit ${query.limit + 1}`);

    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map((row) => ({
        kind: row.kind,
        id: row.id,
        title: row.title,
        date: row.date,
        effect: Number(row.effect),
        amount: Number(row.amount),
        paidByMember: row.paid_by_member,
      })),
      nextCursor:
        rows.length > query.limit && last
          ? encodeLedgerCursor({
              spentOn: last.date,
              createdAt: new Date(last.at).toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  /** The room's saved reconciliations, newest first. */
  async settlementHistory(
    roomId: string,
    query: { cursor?: string; limit: number },
  ): Promise<CursorPage<SettlementDto>> {
    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const rows = await this.db
      .select({
        id: settlements.id,
        kind: settlements.kind,
        periodStart: settlements.periodStart,
        periodEnd: settlements.periodEnd,
        balances: settlements.balances,
        transfers: settlements.transfers,
        createdAt: settlements.createdAt,
        createdAtText: settlementCreatedAt,
      })
      .from(settlements)
      .where(
        and(
          eq(settlements.roomId, roomId),
          cursor
            ? sql`(${settlements.createdAt}, ${settlements.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(settlements.createdAt), desc(settlements.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: page.map(({ createdAtText: _cursor, ...row }) => ({
        ...row,
        balances: row.balances as MemberNet[],
        transfers: row.transfers as Transfer[],
      })),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({ createdAt: last.createdAtText, id: last.id })
          : null,
    };
  }

  /**
   * Saves a `PERIOD` snapshot of every active room's balances and suggested
   * transfers for `month` (`YYYY-MM`), or only of `roomIds` when given. A room
   * that already has one for that month keeps it, so running twice changes
   * nothing. A room that fails is logged and skipped, so it does not stop the
   * others. Returns how many were saved.
   */
  async snapshotPeriod(month: string, roomIds?: string[]): Promise<number> {
    const { from, to } = monthRange(month);
    const active = await this.db
      .select({ id: rooms.id })
      .from(rooms)
      .where(
        and(
          eq(rooms.status, 'ACTIVE'),
          roomIds ? inArray(rooms.id, roomIds) : undefined,
        ),
      );
    let saved = 0;
    for (const room of active) {
      try {
        const balances = (await this.roomBalances(room.id)).map(
          ({ memberId, net }) => ({ memberId, net }),
        );
        const inserted = await this.db
          .insert(settlements)
          .values({
            roomId: room.id,
            kind: 'PERIOD',
            periodStart: from,
            periodEnd: to,
            balances,
            transfers: settleUp(balances),
          })
          .onConflictDoNothing()
          .returning({ id: settlements.id });
        saved += inserted.length;
      } catch (error) {
        this.logger.error(
          `Could not save the ${month} reconciliation of room ${room.id}`,
          error instanceof Error ? error.stack : String(error),
        );
      }
    }
    return saved;
  }

  /**
   * Balances that differ from the ledger they are built from (README §7.4):
   * live expenses and their splits, and confirmed payments.
   */
  async findDrift(): Promise<BalanceDrift[]> {
    const { rows } = await this.db.execute<{
      room_id: string;
      member_id: string;
      stored: string;
      ledger: string;
    }>(sql`
      with ledger as (
        select e.payer_member_id as member_id, e.amount as delta
        from expenses e where e.deleted_at is null
        union all
        select s.member_id, -s.share
        from expense_splits s join expenses e on e.id = s.expense_id
        where e.deleted_at is null
        union all
        select p.from_member_id, p.amount from payments p where p.status = 'CONFIRMED'
        union all
        select p.to_member_id, -p.amount from payments p where p.status = 'CONFIRMED'
      ), sums as (
        select member_id, sum(delta) as net from ledger group by member_id
      )
      select b.room_id, b.member_id, b.net as stored, coalesce(s.net, 0) as ledger
      from member_balances b
      left join sums s on s.member_id = b.member_id
      where b.net <> coalesce(s.net, 0)
      order by b.room_id, b.member_id`);
    return rows.map((row) => ({
      roomId: row.room_id,
      memberId: row.member_id,
      stored: Number(row.stored),
      ledger: Number(row.ledger),
    }));
  }

  private async roomBalances(roomId: string): Promise<MemberBalanceDto[]> {
    const { rows } = await this.db.execute<BalanceRow>(sql`
      select m.id as member_id, u.display_name, u.avatar_url, u.avatar_file_id,
        coalesce(b.net, 0) as net, m.status = 'ACTIVE' as active
      from room_members m
      join users u on u.id = m.user_id
      left join member_balances b on b.member_id = m.id
      where m.room_id = ${roomId}
        and (m.status = 'ACTIVE' or coalesce(b.net, 0) <> 0)
      order by m.status <> 'ACTIVE', m.joined_at, m.id`);
    return rows.map((row) => ({
      memberId: row.member_id,
      displayName: row.display_name,
      avatarUrl: this.fileUrls.resolveAvatarUrl(
        row.avatar_file_id,
        row.avatar_url,
      ),
      net: Number(row.net),
      active: row.active,
    }));
  }
}
