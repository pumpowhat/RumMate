import { ApiProperty, ApiPropertyOptional, PartialType } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
  IsBoolean,
  IsIn,
  IsInt,
  IsNotEmpty,
  IsObject,
  IsOptional,
  IsString,
  IsUUID,
  Max,
  MaxLength,
  Min,
  ValidateIf,
  ValidateNested,
} from 'class-validator';
import {
  chargeCycle,
  chargeStatus,
  splitMode,
} from '../../database/schema/index.js';
import {
  EXPENSE_CATEGORIES,
  ExpenseMemberDto,
  type ExpenseCategory,
} from '../expenses/dto/expense.dto.js';
import {
  MAX_EXPENSE_AMOUNT,
  SplitMemberDto,
} from '../expenses/dto/preview-split.dto.js';
import type { SplitMode } from '../expenses/split.service.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';
import type { ChargeCycle } from './charge-schedule.js';

export type ChargeStatus = (typeof chargeStatus.enumValues)[number];
export const PERIOD_STATUSES = [
  'UPCOMING',
  'COLLECTING',
  'COLLECTED',
  'DELETED',
] as const;
export type PeriodStatus = (typeof PERIOD_STATUSES)[number];

/** Applies when the field is sent, including as null. */
const sent = (_: object, value: unknown) => value !== undefined;

export class CreateRecurringChargeDto {
  // The expense title adds the period to it, within its 120 characters.
  @ApiProperty({ maxLength: 100, example: 'Tiền phòng' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @IsNotEmpty()
  @MaxLength(100)
  name!: string;

  @ApiProperty({ description: 'Whole VND per period', example: 4_800_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiPropertyOptional({ enum: EXPENSE_CATEGORIES, default: 'RENT' })
  @ValidateIf(sent)
  @IsIn(EXPENSE_CATEGORIES)
  category?: ExpenseCategory;

  @ApiProperty({ enum: chargeCycle.enumValues })
  @IsIn(chargeCycle.enumValues)
  cycle!: ChargeCycle;

  @ApiProperty({
    minimum: 1,
    maximum: 31,
    description:
      'MONTHLY: day of the month, a short month uses its last day. WEEKLY: 1 (Monday) to 7 (Sunday).',
    example: 5,
  })
  @IsInt()
  @Min(1)
  @Max(31)
  dueDay!: number;

  @ApiPropertyOptional({ minimum: 0, maximum: 14, default: 3 })
  @ValidateIf(sent)
  @IsInt()
  @Min(0)
  @Max(14)
  remindDaysBefore?: number;

  @ApiProperty({
    format: 'uuid',
    description: 'Active member who pays the provider up front',
  })
  @IsUUID()
  payerMemberId!: string;

  @ApiProperty({ enum: splitMode.enumValues })
  @IsIn(splitMode.enumValues)
  splitMode!: SplitMode;

  @ApiPropertyOptional({
    description:
      'Split among everyone active when the period is posted. EQUAL and DAYS only. Defaults to true without members.',
  })
  @ValidateIf(sent)
  @IsBoolean()
  allMembers?: boolean;

  @ApiPropertyOptional({
    type: [SplitMemberDto],
    description:
      'Required unless allMembers. weight is a percentage for PERCENT and VND for FIXED.',
  })
  @ValidateIf(sent)
  @IsArray()
  @ArrayMaxSize(50)
  @IsObject({ each: true, message: 'each member must be an object' })
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  members?: SplitMemberDto[];

  @ApiPropertyOptional({
    format: 'date',
    example: '2026-12-24',
    description: 'No period is due before it. Defaults to today.',
  })
  @ValidateIf(sent)
  @IsLocalDate()
  startsOn?: string;

  @ApiPropertyOptional({
    type: String,
    format: 'date',
    nullable: true,
    description: 'Last day a period may be due; null for no end',
  })
  @IsOptional()
  @IsLocalDate()
  endsOn?: string | null;
}

/** Omitted fields keep their value; null is accepted only for `endsOn`. */
export class UpdateRecurringChargeDto extends PartialType(
  CreateRecurringChargeDto,
  { skipNullProperties: false },
) {}

export class ListChargePeriodsDto {
  @ApiPropertyOptional({ default: 30, minimum: 1, maximum: 100 })
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(100)
  limit = 30;
}

export class ChargeMemberDto extends ExpenseMemberDto {
  @ApiProperty({
    type: Number,
    nullable: true,
    description: 'Percent (PERCENT), VND (FIXED), null otherwise',
  })
  weight!: number | null;
}

export class RecurringChargeDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  name!: string;

  @ApiProperty({ description: 'Whole VND per period' })
  amount!: number;

  @ApiProperty({ enum: EXPENSE_CATEGORIES })
  category!: ExpenseCategory;

  @ApiProperty({ enum: chargeCycle.enumValues })
  cycle!: ChargeCycle;

  @ApiProperty()
  dueDay!: number;

  @ApiProperty()
  remindDaysBefore!: number;

  @ApiProperty({ enum: splitMode.enumValues })
  splitMode!: SplitMode;

  @ApiProperty()
  allMembers!: boolean;

  @ApiProperty({
    type: [ChargeMemberDto],
    description: 'Empty when allMembers is true',
  })
  members!: ChargeMemberDto[];

  @ApiProperty({ type: ExpenseMemberDto })
  payer!: ExpenseMemberDto;

  @ApiProperty({ format: 'date' })
  startsOn!: string;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  endsOn!: string | null;

  @ApiProperty({ enum: chargeStatus.enumValues })
  status!: ChargeStatus;

  @ApiProperty({
    type: String,
    format: 'date',
    nullable: true,
    description: 'Null when paused, ended or past the last period',
  })
  nextDueOn!: string | null;
}

export class RecurringChargeListDto {
  @ApiProperty({ type: [RecurringChargeDto] })
  items!: RecurringChargeDto[];

  @ApiProperty({ description: 'Whether the caller may change the charges' })
  canManage!: boolean;
}

export class ChargePeriodDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  chargeId!: string;

  @ApiProperty({ example: 'Tiền phòng · T12/2026' })
  title!: string;

  @ApiProperty({ format: 'date' })
  periodStart!: string;

  @ApiProperty({ format: 'date' })
  dueOn!: string;

  @ApiProperty({ description: 'Whole VND' })
  amount!: number;

  @ApiProperty({
    enum: PERIOD_STATUSES,
    description:
      'UPCOMING: no expense yet. COLLECTING: some members have not paid their share back. DELETED: its expense was deleted.',
  })
  status!: PeriodStatus;

  @ApiProperty({ description: 'Members who still owe the payer their share' })
  outstandingCount!: number;

  @ApiProperty({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Null when UPCOMING or DELETED',
  })
  expenseId!: string | null;
}
