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
import {
  and,
  asc,
  desc,
  eq,
  gt,
  inArray,
  isNull,
  like,
  lt,
  lte,
} from 'drizzle-orm';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { expenses } from '../../database/schema/finance.js';
import { files } from '../../database/schema/files.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import {
  meterReadings,
  utilityTariffs,
  utilityTariffTiers,
} from '../../database/schema/utilities.js';
import { MAX_EXPENSE_AMOUNT } from '../expenses/dto/preview-split.dto.js';
import { ExpensesService } from '../expenses/expenses.service.js';
import { StorageService } from '../files/storage.service.js';
import { lockOwnedRoom } from '../rooms/room-lock.js';
import {
  currentLocalDate,
  currentLocalMonth,
  monthRange,
} from '../stays/stay-days.js';
import { meterWarnings, parseMeterJson } from './meter-ocr-parser.js';
import { METER_READER, type MeterReader } from './meter-reader.js';
import {
  asDecimal,
  milliUnits,
  priceReading,
  validateTiers,
} from './utility-pricing.js';
import type {
  CreateReadingDto,
  MeterOcrResultDto,
  PreviewReadingDto,
  PutTariffDto,
  ReadingDto,
  ReadingExpenseInput,
  ReadingHistoryDto,
  ScanMeterReadingDto,
  TariffDto,
  TariffTierInput,
  UtilityKind,
} from './utilities.dto.js';

type Db = Database | Transaction;
type Tariff = typeof utilityTariffs.$inferSelect;
type Tier = typeof utilityTariffTiers.$inferSelect;
type Reading = typeof meterReadings.$inferSelect;

function canCreateExpense(
  member: Pick<RoomMembership, 'role' | 'permissions'>,
) {
  return (
    member.role === 'OWNER' ||
    member.permissions.includes(Permission.ExpenseCreate)
  );
}

function tariffBands(
  tariff: Pick<Tariff, 'flatUnitPrice'>,
  tiers: TariffTierInput[],
): TariffTierInput[] {
  return tariff.flatUnitPrice === null
    ? tiers
    : [{ lowerUsage: 0, upperUsage: null, unitPrice: tariff.flatUnitPrice }];
}

function toReading(
  reading: Reading,
  tariff: Tariff,
  tiers: TariffTierInput[],
): ReadingDto {
  const { roomId: _room, photoTakenAt: _taken, ...fields } = reading;
  return {
    ...fields,
    ...priceReading(
      reading.startIndex,
      reading.endIndex,
      tariffBands(tariff, tiers),
    ),
    startIndex: asDecimal(milliUnits(reading.startIndex)),
    endIndex: asDecimal(milliUnits(reading.endIndex)),
    amount: reading.amount,
    recordedAt: reading.recordedAt.toISOString(),
  };
}

@Injectable()
export class UtilitiesService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
    @Inject(StorageService) private readonly storage: StorageService,
    @Inject(METER_READER) private readonly reader: MeterReader,
  ) {}

  async getTariff(
    roomId: string,
    kind: UtilityKind,
    periodStart = `${currentLocalMonth()}-01`,
  ): Promise<TariffDto> {
    const tariff = await this.applicableTariff(
      this.db,
      roomId,
      kind,
      periodStart,
    );
    return {
      ...tariff,
      tiers: (await this.loadTiers(this.db, [tariff.id])).get(tariff.id) ?? [],
    };
  }

  async putTariff(
    member: RoomMembership,
    kind: UtilityKind,
    dto: PutTariffDto,
  ): Promise<TariffDto> {
    const tiers = dto.tiers ?? [];
    if (dto.pricingMode === 'FLAT') {
      if (dto.flatUnitPrice == null || tiers.length > 0) {
        throw new BadRequestException(
          'FLAT requires a flat price and no tiers',
        );
      }
    } else {
      if (dto.flatUnitPrice != null || tiers.length === 0) {
        throw new BadRequestException(
          'TIERED requires tiers and no flat price',
        );
      }
      validateTiers(tiers);
    }

    return this.db.transaction(async (tx) => {
      await lockOwnedRoom(tx, member);
      const [tariff] = await tx
        .insert(utilityTariffs)
        .values({
          roomId: member.roomId,
          kind,
          pricingMode: dto.pricingMode,
          effectiveFrom: dto.effectiveFrom,
          flatUnitPrice: dto.flatUnitPrice ?? null,
        })
        .onConflictDoNothing({
          target: [
            utilityTariffs.roomId,
            utilityTariffs.kind,
            utilityTariffs.effectiveFrom,
          ],
        })
        .returning();
      if (!tariff)
        throw new ConflictException(
          'A tariff version already exists on this date',
        );
      if (tiers.length > 0) {
        await tx.insert(utilityTariffTiers).values(
          tiers.map((tier, index) => ({
            tariffId: tariff.id,
            tierNumber: index + 1,
            lowerUsage: String(tier.lowerUsage),
            upperUsage:
              tier.upperUsage == null ? null : String(tier.upperUsage),
            unitPrice: tier.unitPrice,
          })),
        );
      }
      return { ...tariff, tiers };
    });
  }

  async preview(roomId: string, dto: PreviewReadingDto) {
    if (dto.endIndex < dto.startIndex) {
      throw new BadRequestException(
        'End index must be at least the start index',
      );
    }
    const tariff = await this.getTariff(roomId, dto.kind, dto.periodStart);
    return priceReading(
      dto.startIndex,
      dto.endIndex,
      tariffBands(tariff, tariff.tiers),
    );
  }

  async createReading(
    member: RoomMembership,
    dto: CreateReadingDto,
  ): Promise<ReadingDto> {
    return this.db.transaction(async (tx) => {
      // Serialize reading creation and tariff updates so inference and pricing use a stable period.
      await this.lockWriter(tx, member, 'update');
      const scope = and(
        eq(meterReadings.roomId, member.roomId),
        eq(meterReadings.kind, dto.kind),
      );
      const [existing] = await tx
        .select({ id: meterReadings.id })
        .from(meterReadings)
        .where(and(scope, eq(meterReadings.periodStart, dto.periodStart)));
      if (existing) throw new ConflictException('Reading already exists');
      // Each period starts where the previous one ended, so readings are
      // entered in order; a missed month is fixed by deleting the later ones.
      const [later] = await tx
        .select({ id: meterReadings.id })
        .from(meterReadings)
        .where(and(scope, gt(meterReadings.periodStart, dto.periodStart)))
        .limit(1);
      if (later) {
        throw new ConflictException('A later reading already exists');
      }

      let start = dto.startIndex?.toString();
      if (start === undefined) {
        const [previous] = await tx
          .select({ end: meterReadings.endIndex })
          .from(meterReadings)
          .where(and(scope, lt(meterReadings.periodStart, dto.periodStart)))
          .orderBy(desc(meterReadings.periodStart))
          .limit(1);
        if (!previous)
          throw new BadRequestException(
            'The first reading requires a start index',
          );
        start = previous.end;
      }
      if (milliUnits(dto.endIndex) < milliUnits(start)) {
        throw new BadRequestException(
          'End index must be at least the start index',
        );
      }

      const tariff = await this.applicableTariff(
        tx,
        member.roomId,
        dto.kind,
        dto.periodStart,
      );
      const tiers =
        (await this.loadTiers(tx, [tariff.id])).get(tariff.id) ?? [];
      const { amount } = priceReading(
        start,
        dto.endIndex,
        tariffBands(tariff, tiers),
      );

      // Coordinate attachment with the unused-file cleanup job.
      const [photo] = await tx
        .select({ id: files.id })
        .from(files)
        .where(
          and(
            eq(files.id, dto.photoFileId),
            eq(files.roomId, member.roomId),
            like(files.mimeType, 'image/%'),
          ),
        )
        .for('key share');
      if (!photo)
        throw new UnprocessableEntityException(
          'Meter photo must be an image uploaded to this room',
        );

      const [reading] = await tx
        .insert(meterReadings)
        .values({
          roomId: member.roomId,
          kind: dto.kind,
          tariffId: tariff.id,
          periodStart: dto.periodStart,
          startIndex: start,
          endIndex: String(dto.endIndex),
          amount,
          photoFileId: photo.id,
          recordedByMemberId: member.id,
        })
        .onConflictDoNothing({
          target: [
            meterReadings.roomId,
            meterReadings.kind,
            meterReadings.periodStart,
          ],
        })
        .returning();
      if (!reading) throw new ConflictException('Reading already exists');
      return toReading(reading, tariff, tiers);
    });
  }

  async history(
    member: RoomMembership,
    kind?: UtilityKind,
  ): Promise<ReadingHistoryDto> {
    const rows = await this.db
      .select({ reading: meterReadings, tariff: utilityTariffs })
      .from(meterReadings)
      .innerJoin(utilityTariffs, eq(utilityTariffs.id, meterReadings.tariffId))
      .where(
        and(
          eq(meterReadings.roomId, member.roomId),
          kind ? eq(meterReadings.kind, kind) : undefined,
        ),
      )
      .orderBy(desc(meterReadings.periodStart), asc(meterReadings.kind));
    const tiers = await this.loadTiers(this.db, [
      ...new Set(rows.map(({ tariff }) => tariff.id)),
    ]);
    return {
      items: rows.map(({ reading, tariff }) =>
        toReading(reading, tariff, tiers.get(tariff.id) ?? []),
      ),
      canCreateExpense: canCreateExpense(member),
      canManageTariffs: member.role === 'OWNER',
    };
  }

  async createExpense(
    member: RoomMembership,
    readingId: string,
    input: ReadingExpenseInput,
  ) {
    const expenseId = await this.db.transaction(async (tx) => {
      const current = await this.lockWriter(tx, member, 'share');
      if (!canCreateExpense(current)) throw new ForbiddenException();

      const [reading] = await tx
        .select()
        .from(meterReadings)
        .where(
          and(
            eq(meterReadings.id, readingId),
            eq(meterReadings.roomId, member.roomId),
          ),
        )
        .for('update');
      if (!reading) throw new NotFoundException('Meter reading not found');
      const [existing] = await tx
        .select({ id: expenses.id })
        .from(expenses)
        .where(
          and(
            eq(expenses.source, 'UTILITY'),
            eq(expenses.sourceId, reading.id),
            isNull(expenses.deletedAt),
          ),
        );
      if (reading.expenseId || existing)
        throw new ConflictException('Expense already exists for this reading');
      if (
        reading.amount <= 0 ||
        milliUnits(reading.endIndex) <= milliUnits(reading.startIndex)
      ) {
        throw new UnprocessableEntityException(
          'The reading must have positive usage and amount',
        );
      }
      if (reading.amount > MAX_EXPENSE_AMOUNT) {
        throw new UnprocessableEntityException(
          'Utility amount exceeds the expense limit',
        );
      }

      const { splitMode, splits } = input;
      if (!splits && (splitMode === 'PERCENT' || splitMode === 'FIXED')) {
        throw new BadRequestException(
          'This split mode requires member weights',
        );
      }
      const members =
        splits ??
        (await tx
          .select({ memberId: roomMembers.id })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, member.roomId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          )
          .orderBy(asc(roomMembers.id)));
      const title = reading.kind === 'ELECTRIC' ? 'Tiền điện' : 'Tiền nước';
      const [year, month] = reading.periodStart.split('-');
      const stay = monthRange(`${year}-${month}`);
      const id = await this.expenses.createInTransaction(
        tx,
        member,
        {
          title: `${title} ${month}/${year}`,
          category: 'UTILITIES',
          spentOn: currentLocalDate(),
          receiptFileId: reading.photoFileId,
          amount: reading.amount,
          splitMode,
          members,
          ...(splitMode === 'DAYS'
            ? { stayFrom: stay.from, stayTo: stay.to }
            : {}),
        },
        { source: 'UTILITY', sourceId: reading.id },
      );
      await tx
        .update(meterReadings)
        .set({ expenseId: id })
        .where(eq(meterReadings.id, reading.id));
      return id;
    });
    const expense = await this.expenses.get(member, expenseId);
    await this.expenses.notifyCreated(member, expense);
    return expense;
  }

  /**
   * Deletes a wrongly entered reading so it can be entered again. Only the
   * latest reading of a utility, with no live expense, by its recorder or
   * the owner: later periods take their start index from it.
   */
  async deleteReading(member: RoomMembership, readingId: string) {
    await this.db.transaction(async (tx) => {
      await this.lockWriter(tx, member, 'update');
      const [reading] = await tx
        .select()
        .from(meterReadings)
        .where(
          and(
            eq(meterReadings.id, readingId),
            eq(meterReadings.roomId, member.roomId),
          ),
        )
        .for('update');
      if (!reading) throw new NotFoundException('Meter reading not found');
      if (reading.recordedByMemberId !== member.id && member.role !== 'OWNER') {
        throw new ForbiddenException(
          'Only the member who recorded this reading or the room owner can delete it',
        );
      }
      if (reading.expenseId) {
        throw new ConflictException('Delete the expense of this reading first');
      }
      const [later] = await tx
        .select({ id: meterReadings.id })
        .from(meterReadings)
        .where(
          and(
            eq(meterReadings.roomId, member.roomId),
            eq(meterReadings.kind, reading.kind),
            gt(meterReadings.periodStart, reading.periodStart),
          ),
        )
        .limit(1);
      if (later) {
        throw new ConflictException('Only the latest reading can be deleted');
      }
      await tx.delete(meterReadings).where(eq(meterReadings.id, reading.id));
    });
  }

  async scanReading(
    member: RoomMembership,
    dto: ScanMeterReadingDto,
  ): Promise<MeterOcrResultDto> {
    const fileId = dto.photoFileId.toLowerCase();
    const [file] = await this.db
      .select({
        id: files.id,
        storageKey: files.storageKey,
        mimeType: files.mimeType,
      })
      .from(files)
      .where(
        and(
          eq(files.id, fileId),
          eq(files.roomId, member.roomId),
          like(files.mimeType, 'image/%'),
        ),
      );
    if (!file) {
      throw new NotFoundException('File not found');
    }

    const bytes = await this.storage.readBytes(file.storageKey);
    const raw = await this.reader.read({ bytes, mimeType: file.mimeType });
    const parsed = parseMeterJson(raw);
    if (parsed.reading === null) {
      throw new UnprocessableEntityException('Meter not readable');
    }

    const rows = await this.db
      .select({
        startIndex: meterReadings.startIndex,
        endIndex: meterReadings.endIndex,
      })
      .from(meterReadings)
      .where(
        and(
          eq(meterReadings.roomId, member.roomId),
          eq(meterReadings.kind, dto.kind),
          lt(meterReadings.periodStart, dto.periodStart),
        ),
      )
      .orderBy(desc(meterReadings.periodStart))
      .limit(4);

    const previousEnd = rows[0] ? Number(rows[0].endIndex) : null;
    const recentUsages = rows
      .slice(0, 3)
      .map((row) => Number(row.endIndex) - Number(row.startIndex));
    const warnings = meterWarnings({
      kind: dto.kind,
      reading: parsed.reading,
      detectedKind: parsed.detectedKind,
      confidence: parsed.confidence,
      previousEnd,
      recentUsages,
    });

    return {
      reading: parsed.reading,
      rawText: parsed.rawText,
      detectedKind: parsed.detectedKind,
      confidence: parsed.confidence,
      warnings,
      previousEndIndex: previousEnd,
    };
  }

  private async applicableTariff(
    db: Db,
    roomId: string,
    kind: UtilityKind,
    periodStart: string,
  ) {
    const [tariff] = await db
      .select()
      .from(utilityTariffs)
      .where(
        and(
          eq(utilityTariffs.roomId, roomId),
          eq(utilityTariffs.kind, kind),
          lte(utilityTariffs.effectiveFrom, periodStart),
        ),
      )
      .orderBy(desc(utilityTariffs.effectiveFrom))
      .limit(1);
    if (!tariff) throw new UnprocessableEntityException('Tariff not set');
    return tariff;
  }

  private async loadTiers(db: Db, tariffIds: string[]) {
    const byTariff = new Map<string, TariffTierInput[]>();
    if (tariffIds.length === 0) return byTariff;
    const rows = await db
      .select()
      .from(utilityTariffTiers)
      .where(inArray(utilityTariffTiers.tariffId, tariffIds))
      .orderBy(
        asc(utilityTariffTiers.tariffId),
        asc(utilityTariffTiers.tierNumber),
      );
    for (const tier of rows) {
      const list = byTariff.get(tier.tariffId);
      const value = this.toTier(tier);
      if (list) list.push(value);
      else byTariff.set(tier.tariffId, [value]);
    }
    return byTariff;
  }

  private toTier(tier: Tier): TariffTierInput {
    return {
      lowerUsage: Number(tier.lowerUsage),
      upperUsage: tier.upperUsage === null ? null : Number(tier.upperUsage),
      unitPrice: tier.unitPrice,
    };
  }

  private async lockWriter(
    tx: Transaction,
    member: RoomMembership,
    lock: 'share' | 'update',
  ) {
    const [room] = await tx
      .select({ status: rooms.status })
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for(lock);
    if (room?.status !== 'ACTIVE') throw new ForbiddenException();
    const [current] = await tx
      .select({ role: roomMembers.role, permissions: roomMembers.permissions })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.id, member.id), eq(roomMembers.status, 'ACTIVE')),
      );
    if (!current) throw new ForbiddenException();
    return current;
  }
}
