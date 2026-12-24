import {
  BadRequestException,
  ForbiddenException,
  Inject,
  Injectable,
  Logger,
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
  isNull,
  lte,
  sql,
} from 'drizzle-orm';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  choreRotationMembers,
  choreRotations,
  chores,
} from '../../database/schema/household.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import { addDays } from './rotation-schedule.js';
import {
  clearTurns,
  createTurns,
  lockRotation,
  rebuildTurns,
  rotationMemberIds,
  type CreatedTurn,
} from './rotation-turns.js';
import type {
  CreateRotationDto,
  RosterEntryDto,
  RotationDto,
  RotationListDto,
  RotationMemberDto,
  UpdateRotationDto,
} from './rotations.dto.js';

type Db = Database | Transaction;

/** How far ahead a rotation may start. */
const MAX_START_DAYS_AHEAD = 366;

function canAssign(member: Pick<RoomMembership, 'role' | 'permissions'>) {
  return (
    member.role === 'OWNER' ||
    member.permissions.includes(Permission.ChoreAssign)
  );
}

function checkStartDate(startDate: string | undefined, now: Date) {
  if (
    startDate !== undefined &&
    startDate > addDays(currentLocalDate(now), MAX_START_DAYS_AHEAD)
  )
    throw new BadRequestException(
      `startDate can be at most ${MAX_START_DAYS_AHEAD} days from today`,
    );
}

function formatVietnamDue(dueAt: Date): string {
  return dueAt.toLocaleString('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    hour: '2-digit',
    minute: '2-digit',
    day: '2-digit',
    month: '2-digit',
  });
}

@Injectable()
export class RotationsService {
  private readonly logger = new Logger(RotationsService.name);

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(member: RoomMembership): Promise<RotationListDto> {
    const items = await this.loadRotations(this.db, member.roomId);
    return { items, canAssign: canAssign(member) };
  }

  /** Creates a rotation together with its first turns. */
  async create(
    member: RoomMembership,
    input: CreateRotationDto,
    now = new Date(),
  ): Promise<RotationDto> {
    checkStartDate(input.startDate, now);
    const { rotation, turns } = await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      await this.checkActiveMembers(tx, member.roomId, input.memberIds);

      const [created] = await tx
        .insert(choreRotations)
        .values({
          roomId: member.roomId,
          createdByMemberId: member.id,
          title: input.title,
          description: input.description ?? null,
          priority: input.priority,
          cadence: input.cadence,
          interval: input.interval,
          startDate: input.startDate,
          queueSince: input.startDate,
          dueTime: `${input.dueTime}:00`,
        })
        .returning();
      await this.setMembers(tx, member.roomId, created.id, input.memberIds);
      const turns = await createTurns(tx, created, now);
      return {
        rotation: await this.getRotation(tx, member.roomId, created.id),
        turns,
      };
    });
    await this.announce(rotation, turns, member);
    return rotation;
  }

  /**
   * Changing when the turns happen, who takes them or `enabled` replaces the
   * upcoming turns. Other fields are copied to them, so swaps are kept.
   */
  async update(
    member: RoomMembership,
    id: string,
    input: UpdateRotationDto,
    now = new Date(),
  ): Promise<RotationDto> {
    const { rotation, turns } = await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const current = await this.lockOwnRotation(tx, member.roomId, id);

      const { memberIds, dueTime, ...fields } = input;
      if (input.startDate !== current.startDate)
        checkStartDate(input.startDate, now);
      let reordered = false;
      if (memberIds) {
        const before = await rotationMemberIds(tx, current.id);
        reordered = before.join() !== memberIds.join();
      }
      if (memberIds && reordered) {
        await this.checkActiveMembers(tx, member.roomId, memberIds);
        await this.setMembers(tx, member.roomId, current.id, memberIds);
      }

      const patch = {
        ...fields,
        dueTime: dueTime === undefined ? undefined : `${dueTime}:00`,
      };
      let updated = current;
      if (Object.values(patch).some((value) => value !== undefined)) {
        [updated] = await tx
          .update(choreRotations)
          .set(patch)
          .where(eq(choreRotations.id, current.id))
          .returning();
      }

      const rescheduled =
        updated.cadence !== current.cadence ||
        updated.interval !== current.interval ||
        updated.startDate !== current.startDate ||
        updated.dueTime !== current.dueTime ||
        updated.enabled !== current.enabled;
      let turns: CreatedTurn[] = [];
      if (rescheduled || reordered) {
        turns = await rebuildTurns(tx, updated, now, reordered);
      } else {
        await tx
          .update(chores)
          .set({
            title: updated.title,
            description: updated.description,
            priority: updated.priority,
          })
          .where(
            and(
              eq(chores.rotationId, current.id),
              eq(chores.status, 'TODO'),
              isNull(chores.deletedAt),
              gt(chores.dueAt, now),
            ),
          );
      }
      return {
        rotation: await this.getRotation(tx, member.roomId, current.id),
        turns,
      };
    });
    await this.announce(rotation, turns, member);
    return rotation;
  }

  /** Deletes a rotation and its upcoming turns; past chores stay. */
  async remove(member: RoomMembership, id: string, now = new Date()) {
    await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const rotation = await this.lockOwnRotation(tx, member.roomId, id);
      await clearTurns(tx, rotation.id, now);
      await tx
        .update(choreRotations)
        .set({ enabled: false, deletedAt: sql`clock_timestamp()` })
        .where(eq(choreRotations.id, rotation.id));
    });
    this.publishChange(member.roomId, id);
  }

  /** The created turns from today on, soonest first. */
  async roster(
    member: RoomMembership,
    now = new Date(),
  ): Promise<RosterEntryDto[]> {
    const rows = await this.db
      .select({
        choreId: chores.id,
        rotationId: chores.rotationId,
        title: chores.title,
        dueAt: chores.dueAt,
        status: chores.status,
        assigneeId: roomMembers.id,
        assigneeName: users.displayName,
        assigneeAvatar: users.avatarUrl,
        assigneeAvatarFileId: users.avatarFileId,
      })
      .from(chores)
      .leftJoin(roomMembers, eq(roomMembers.id, chores.assigneeMemberId))
      .leftJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(chores.roomId, member.roomId),
          isNull(chores.deletedAt),
          isNotNull(chores.rotationId),
          gte(chores.periodStart, currentLocalDate(now)),
        ),
      )
      .orderBy(asc(chores.dueAt), asc(chores.id));
    return rows.map((row) => ({
      choreId: row.choreId,
      rotationId: row.rotationId!,
      title: row.title,
      dueAt: row.dueAt,
      status: row.status,
      assignee:
        row.assigneeId && row.assigneeName !== null
          ? {
              id: row.assigneeId,
              name: row.assigneeName,
              avatarUrl: this.fileUrls.resolveAvatarUrl(
                row.assigneeAvatarFileId,
                row.assigneeAvatar,
              ),
            }
          : null,
    }));
  }

  /**
   * Creates the missing upcoming turns of all enabled rotations in active
   * rooms (README §7.8), or of one room. Safe to run again at any time.
   */
  async createUpcomingTurns(
    now = new Date(),
    roomId?: string,
  ): Promise<{ created: number; failed: number }> {
    const candidates = await this.db
      .select({ id: choreRotations.id, roomId: choreRotations.roomId })
      .from(choreRotations)
      .innerJoin(rooms, eq(rooms.id, choreRotations.roomId))
      .where(
        and(
          eq(choreRotations.enabled, true),
          isNull(choreRotations.deletedAt),
          eq(rooms.status, 'ACTIVE'),
          roomId ? eq(choreRotations.roomId, roomId) : undefined,
        ),
      )
      .orderBy(asc(choreRotations.roomId), asc(choreRotations.id));

    let created = 0;
    let failed = 0;
    for (const candidate of candidates) {
      try {
        const result = await this.db.transaction(async (tx) => {
          const [room] = await tx
            .select({ status: rooms.status })
            .from(rooms)
            .where(eq(rooms.id, candidate.roomId))
            .for('share');
          if (room?.status !== 'ACTIVE') return null;
          const rotation = await lockRotation(tx, candidate.id);
          if (!rotation) return null;
          return { rotation, turns: await createTurns(tx, rotation, now) };
        });
        if (!result?.turns.length) continue;
        created += result.turns.length;
        // Assignees hear about these turns from the reminder on the day.
        this.publishChange(candidate.roomId, result.turns[0].id);
        await this.notifyUnassigned(
          candidate.roomId,
          result.rotation.title,
          result.turns,
        );
      } catch (error) {
        failed += 1;
        this.logger.error(
          `Failed to create turns of rotation ${candidate.id}`,
          error,
        );
      }
    }
    return { created, failed };
  }

  /** Reminds assignees of rotation chores due in the next 24 hours. */
  async remindDueTurns(now = new Date(), roomId?: string) {
    const due = await this.db
      .select({
        id: chores.id,
        roomId: chores.roomId,
        title: chores.title,
        dueAt: chores.dueAt,
        assigneeMemberId: chores.assigneeMemberId,
      })
      .from(chores)
      .innerJoin(rooms, eq(rooms.id, chores.roomId))
      .where(
        and(
          eq(rooms.status, 'ACTIVE'),
          roomId ? eq(chores.roomId, roomId) : undefined,
          isNotNull(chores.rotationId),
          isNotNull(chores.assigneeMemberId),
          eq(chores.status, 'TODO'),
          isNull(chores.deletedAt),
          gt(chores.dueAt, now),
          lte(chores.dueAt, new Date(now.getTime() + 86_400_000)),
        ),
      )
      .orderBy(asc(chores.dueAt));
    for (const chore of due) {
      await this.notifications.notifyMembers([chore.assigneeMemberId!], {
        roomId: chore.roomId,
        type: 'chore.due',
        title: `Tới lượt bạn trực: ${chore.title}`,
        body: `Hạn ${formatVietnamDue(chore.dueAt)}`,
        data: { choreId: chore.id },
      });
    }
  }

  /** Tells the room, and each member their next turn, about a new schedule. */
  private async announce(
    rotation: RotationDto,
    turns: CreatedTurn[],
    actor: RoomMembership,
  ) {
    this.publishChange(actor.roomId, turns[0]?.id ?? rotation.id);
    for (const { id } of rotation.members) {
      const next = turns.find((turn) => turn.assigneeMemberId === id);
      if (!next) continue;
      await this.notifications.notifyMembers([id], {
        roomId: actor.roomId,
        type: 'chore.assigned',
        title: `Lịch trực: ${rotation.title}`,
        body: `Lượt kế tiếp của bạn: ${formatVietnamDue(next.dueAt)}`,
        data: { choreId: next.id },
        actorUserId: actor.userId,
      });
    }
    await this.notifyUnassigned(actor.roomId, rotation.title, turns);
  }

  /** Tells the owner about turns nobody can take. */
  private async notifyUnassigned(
    roomId: string,
    title: string,
    turns: CreatedTurn[],
  ) {
    const open = turns.filter((turn) => !turn.assigneeMemberId);
    if (!open.length) return;
    const [room] = await this.db
      .select({ ownerMemberId: rooms.ownerMemberId })
      .from(rooms)
      .where(eq(rooms.id, roomId));
    if (!room?.ownerMemberId) return;
    const days = open.slice(0, 3).map((turn) => formatVietnamDue(turn.dueAt));
    await this.notifications.notifyMembers([room.ownerMemberId], {
      roomId,
      type: 'chore.unassigned',
      title: `Chưa có người trực: ${title}`,
      body: `Cả nhóm đều vắng: ${days.join(', ')}${open.length > 3 ? '…' : ''}`,
      data: { choreId: open[0].id },
    });
  }

  /** One event is enough for many turns: the app reloads its lists. */
  private publishChange(roomId: string, choreId: string) {
    this.events.publish('chore:changed', { roomId, choreId });
  }

  private async setMembers(
    tx: Transaction,
    roomId: string,
    rotationId: string,
    memberIds: string[],
  ) {
    await tx
      .delete(choreRotationMembers)
      .where(eq(choreRotationMembers.rotationId, rotationId));
    await tx.insert(choreRotationMembers).values(
      memberIds.map((memberId, index) => ({
        rotationId,
        memberId,
        roomId,
        position: index + 1,
      })),
    );
  }

  private async lockOwnRotation(tx: Transaction, roomId: string, id: string) {
    const rotation = await lockRotation(tx, id);
    if (rotation?.roomId !== roomId)
      throw new NotFoundException('Rotation not found');
    return rotation;
  }

  private async loadRotations(
    db: Db,
    roomId: string,
    rotationId?: string,
  ): Promise<RotationDto[]> {
    const rows = await db
      .select()
      .from(choreRotations)
      .where(
        and(
          eq(choreRotations.roomId, roomId),
          isNull(choreRotations.deletedAt),
          rotationId ? eq(choreRotations.id, rotationId) : undefined,
        ),
      )
      .orderBy(asc(choreRotations.title), asc(choreRotations.id));

    if (rows.length === 0) return [];

    const memberRows = await db
      .select({
        rotationId: choreRotationMembers.rotationId,
        position: choreRotationMembers.position,
        id: roomMembers.id,
        name: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
      })
      .from(choreRotationMembers)
      .innerJoin(roomMembers, eq(roomMembers.id, choreRotationMembers.memberId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .where(
        and(
          eq(choreRotationMembers.roomId, roomId),
          inArray(
            choreRotationMembers.rotationId,
            rows.map((row) => row.id),
          ),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .orderBy(
        asc(choreRotationMembers.rotationId),
        asc(choreRotationMembers.position),
      );

    const byRotation = new Map<string, RotationMemberDto[]>();
    for (const row of memberRows) {
      const list = byRotation.get(row.rotationId) ?? [];
      list.push({
        id: row.id,
        name: row.name,
        avatarUrl: this.fileUrls.resolveAvatarUrl(
          row.avatarFileId,
          row.avatarUrl,
        ),
        position: row.position,
      });
      byRotation.set(row.rotationId, list);
    }

    return rows.map((row) => ({
      id: row.id,
      title: row.title,
      description: row.description,
      priority: row.priority,
      cadence: row.cadence,
      interval: row.interval,
      startDate: row.startDate,
      dueTime: row.dueTime.slice(0, 5),
      enabled: row.enabled,
      members: byRotation.get(row.id) ?? [],
    }));
  }

  private async getRotation(
    tx: Transaction,
    roomId: string,
    rotationId: string,
  ): Promise<RotationDto> {
    const [rotation] = await this.loadRotations(tx, roomId, rotationId);
    if (!rotation) throw new NotFoundException('Rotation not found');
    return rotation;
  }

  private async checkWriter(tx: Transaction, member: RoomMembership) {
    const [room] = await tx
      .select({ status: rooms.status })
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for('share');
    if (room?.status !== 'ACTIVE') throw new ForbiddenException();
    const [current] = await tx
      .select({ role: roomMembers.role, permissions: roomMembers.permissions })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.id, member.id), eq(roomMembers.status, 'ACTIVE')),
      );
    if (!current || !canAssign(current)) throw new ForbiddenException();
  }

  private async checkActiveMembers(
    tx: Transaction,
    roomId: string,
    memberIds: string[],
  ) {
    const active = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.status, 'ACTIVE'),
          inArray(roomMembers.id, memberIds),
        ),
      );
    if (active.length !== memberIds.length) {
      throw new UnprocessableEntityException(
        'All rotation members must be active in this room',
      );
    }
  }
}
