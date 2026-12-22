import {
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
  gte,
  inArray,
  isNotNull,
  isNull,
  lte,
  notInArray,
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
import { absences } from '../../database/schema/stays.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import {
  addDays,
  computeDueAt,
  mondayOfWeek,
  normalizeDueTime,
  pickNextAssignee,
  projectRoster,
  weekRange,
  type ExistingRotatedChore,
} from './rotation-schedule.js';
import type {
  CreateRotationDto,
  RosterEntryDto,
  RotationDto,
  RotationListDto,
  RotationMemberDto,
  UpdateRotationDto,
} from './rotations.dto.js';

type Db = Database | Transaction;

function canAssign(member: Pick<RoomMembership, 'role' | 'permissions'>) {
  return (
    member.role === 'OWNER' ||
    member.permissions.includes(Permission.ChoreAssign)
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

  async create(
    member: RoomMembership,
    input: CreateRotationDto,
  ): Promise<RotationDto> {
    return this.db.transaction(async (tx) => {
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
          cadence: 'WEEKLY',
          dueWeekday: input.dueWeekday,
          dueTime: `${input.dueTime}:00`,
          enabled: true,
        })
        .returning({ id: choreRotations.id });

      await tx.insert(choreRotationMembers).values(
        input.memberIds.map((memberId, index) => ({
          rotationId: created.id,
          memberId,
          roomId: member.roomId,
          position: index + 1,
        })),
      );

      return this.getRotation(tx, member.roomId, created.id);
    });
  }

  async update(
    member: RoomMembership,
    id: string,
    input: UpdateRotationDto,
  ): Promise<RotationDto> {
    return this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const [existing] = await tx
        .select({ id: choreRotations.id })
        .from(choreRotations)
        .where(
          and(
            eq(choreRotations.id, id),
            eq(choreRotations.roomId, member.roomId),
          ),
        )
        .for('update');
      if (!existing) throw new NotFoundException('Rotation not found');

      if (input.memberIds !== undefined) {
        await this.checkActiveMembers(tx, member.roomId, input.memberIds);
        await tx
          .delete(choreRotationMembers)
          .where(eq(choreRotationMembers.rotationId, existing.id));
        await tx.insert(choreRotationMembers).values(
          input.memberIds.map((memberId, index) => ({
            rotationId: existing.id,
            memberId,
            roomId: member.roomId,
            position: index + 1,
          })),
        );
      }

      const patch = {
        title: input.title,
        description: input.description,
        priority: input.priority,
        dueWeekday: input.dueWeekday,
        dueTime:
          input.dueTime === undefined ? undefined : `${input.dueTime}:00`,
        enabled: input.enabled,
      };
      if (Object.values(patch).some((value) => value !== undefined)) {
        await tx
          .update(choreRotations)
          .set(patch)
          .where(eq(choreRotations.id, existing.id));
      }

      return this.getRotation(tx, member.roomId, existing.id);
    });
  }

  async roster(
    member: RoomMembership,
    weeks: number,
    now = new Date(),
  ): Promise<RosterEntryDto[]> {
    const startMonday = mondayOfWeek(currentLocalDate(now));
    const endSunday = addDays(startMonday, weeks * 7 - 1);
    const periodStarts = Array.from({ length: weeks }, (_, index) =>
      addDays(startMonday, index * 7),
    );

    const rotations = await this.loadRotations(this.db, member.roomId);
    if (rotations.length === 0) return [];

    const existingRows = await this.db
      .select({
        rotationId: chores.rotationId,
        periodStart: chores.periodStart,
        title: chores.title,
        dueAt: chores.dueAt,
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
          inArray(chores.periodStart, periodStarts),
        ),
      );

    const existingChores: ExistingRotatedChore[] = existingRows
      .filter(
        (
          row,
        ): row is typeof row & { rotationId: string; periodStart: string } =>
          row.rotationId !== null && row.periodStart !== null,
      )
      .map((row) => ({
        rotationId: row.rotationId,
        periodStart: row.periodStart,
        title: row.title,
        dueAt: row.dueAt,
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

    const approvedAbsences = await this.db
      .select({
        memberId: absences.memberId,
        startDate: absences.startDate,
        endDate: absences.endDate,
      })
      .from(absences)
      .where(
        and(
          eq(absences.roomId, member.roomId),
          eq(absences.status, 'APPROVED'),
          lte(absences.startDate, endSunday),
          gte(absences.endDate, startMonday),
        ),
      );

    return projectRoster({
      rotations: rotations.map((rotation) => ({
        id: rotation.id,
        title: rotation.title,
        dueWeekday: rotation.dueWeekday,
        dueTime: rotation.dueTime,
        enabled: rotation.enabled,
        queue: rotation.members.map(({ id, name, avatarUrl }) => ({
          id,
          name,
          avatarUrl,
        })),
      })),
      existingChores,
      absences: approvedAbsences,
      startMonday,
      weeks,
    });
  }

  /**
   * Generates the weekly chores for all enabled rotations in active rooms
   * (README §7.8). Safe to call multiple times in the same week.
   */
  async generateForWeek(
    periodDate = currentLocalDate(),
  ): Promise<{ created: number; failed: number }> {
    const periodStart = mondayOfWeek(periodDate);
    const candidates = await this.db
      .select({
        id: choreRotations.id,
        roomId: choreRotations.roomId,
      })
      .from(choreRotations)
      .innerJoin(rooms, eq(rooms.id, choreRotations.roomId))
      .where(
        and(eq(choreRotations.enabled, true), eq(rooms.status, 'ACTIVE')),
      )
      .orderBy(asc(choreRotations.roomId), asc(choreRotations.id));

    let created = 0;
    let failed = 0;
    for (const candidate of candidates) {
      try {
        const result = await this.generateOne(
          candidate.id,
          candidate.roomId,
          periodStart,
        );
        if (result) created += 1;
      } catch (error) {
        failed += 1;
        this.logger.error(
          `Failed to generate weekly chore for rotation ${candidate.id} in room ${candidate.roomId}`,
          error,
        );
      }
    }
    return { created, failed };
  }

  private async generateOne(
    rotationId: string,
    roomId: string,
    periodStart: string,
  ): Promise<{ choreId: string } | null> {
    const generated = await this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({
          status: rooms.status,
          ownerMemberId: rooms.ownerMemberId,
        })
        .from(rooms)
        .where(eq(rooms.id, roomId))
        .for('share');
      if (room?.status !== 'ACTIVE' || !room.ownerMemberId) return null;
      const ownerMemberId = room.ownerMemberId;

      const [rotation] = await tx
        .select()
        .from(choreRotations)
        .where(
          and(
            eq(choreRotations.id, rotationId),
            eq(choreRotations.roomId, roomId),
          ),
        )
        .for('update');
      if (!rotation?.enabled) return null;

      const queueRows = await tx
        .select({ id: choreRotationMembers.memberId })
        .from(choreRotationMembers)
        .innerJoin(
          roomMembers,
          eq(roomMembers.id, choreRotationMembers.memberId),
        )
        .where(
          and(
            eq(choreRotationMembers.rotationId, rotation.id),
            eq(roomMembers.roomId, roomId),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        )
        .orderBy(asc(choreRotationMembers.position));

      const { from, to } = weekRange(periodStart);
      const absentIds = new Set<string>();
      if (queueRows.length > 0) {
        const away = await tx
          .select({ memberId: absences.memberId })
          .from(absences)
          .where(
            and(
              eq(absences.roomId, roomId),
              eq(absences.status, 'APPROVED'),
              inArray(
                absences.memberId,
                queueRows.map((row) => row.id),
              ),
              lte(absences.startDate, to),
              gte(absences.endDate, from),
            ),
          );
        for (const row of away) absentIds.add(row.memberId);
      }

      const { assignee, nextQueue } = pickNextAssignee(queueRows, absentIds);
      const dueAt = computeDueAt(
        periodStart,
        rotation.dueWeekday,
        rotation.dueTime,
      );

      const [inserted] = await tx
        .insert(chores)
        .values({
          roomId,
          rotationId: rotation.id,
          periodStart,
          assignedByMemberId: ownerMemberId,
          assigneeMemberId: assignee?.id ?? null,
          title: rotation.title,
          description: rotation.description,
          priority: rotation.priority,
          dueAt,
        })
        .onConflictDoNothing({
          target: [chores.rotationId, chores.periodStart],
        })
        .returning({ id: chores.id });

      if (!inserted) return null;

      if (assignee !== null) {
        const activeIds = nextQueue.map((item) => item.id);
        await tx
          .delete(choreRotationMembers)
          .where(
            and(
              eq(choreRotationMembers.rotationId, rotation.id),
              notInArray(choreRotationMembers.memberId, activeIds),
            ),
          );
        for (let index = 0; index < nextQueue.length; index += 1) {
          await tx
            .update(choreRotationMembers)
            .set({ position: index + 1 })
            .where(
              and(
                eq(choreRotationMembers.rotationId, rotation.id),
                eq(choreRotationMembers.memberId, nextQueue[index].id),
              ),
            );
        }
      }

      return {
        choreId: inserted.id,
        roomId,
        title: rotation.title,
        dueAt,
        assigneeId: assignee?.id ?? null,
        ownerMemberId,
      };
    });

    if (!generated) return null;

    this.events.publish('chore:changed', {
      roomId: generated.roomId,
      choreId: generated.choreId,
    });

    const due = formatVietnamDue(generated.dueAt);
    if (generated.assigneeId) {
      await this.notifications.notifyMembers([generated.assigneeId], {
        roomId: generated.roomId,
        type: 'chore.assigned',
        title: `Việc trực tuần này: ${generated.title}`,
        body: `Hạn ${due}`,
        data: { choreId: generated.choreId },
      });
    } else {
      await this.notifications.notifyMembers([generated.ownerMemberId], {
        roomId: generated.roomId,
        type: 'chore.unassigned',
        title: `Chưa có người trực: ${generated.title}`,
        body: `Cả nhóm đều vắng trong tuần này (hạn ${due})`,
        data: { choreId: generated.choreId },
      });
    }

    return { choreId: generated.choreId };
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
      dueWeekday: row.dueWeekday,
      dueTime: normalizeDueTime(row.dueTime),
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
