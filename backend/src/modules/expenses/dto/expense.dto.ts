import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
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
import { CursorPageQueryDto } from '../../../common/dto/cursor-page.dto.js';
import {
  expenseCategory,
  expenseSource,
  splitMode,
} from '../../../database/schema/index.js';
import { IsLocalDate } from '../../stays/dto/stays.dto.js';
import type { SplitMode } from '../split.service.js';
import {
  MAX_EXPENSE_AMOUNT,
  PreviewSplitDto,
  SplitMemberDto,
} from './preview-split.dto.js';

export const EXPENSE_CATEGORIES = expenseCategory.enumValues;
export const EXPENSE_SOURCES = expenseSource.enumValues;
export type ExpenseCategory = (typeof EXPENSE_CATEGORIES)[number];
export type ExpenseSource = (typeof EXPENSE_SOURCES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;
/** Trims a string and treats an empty one as no value. */
const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

/** Applies when the field is sent, including as null. */
const sent = (_: object, value: unknown) => value !== undefined;
/** Applies when the field is sent with a value; null clears it. */
const sentNonNull = (_: object, value: unknown) =>
  value !== undefined && value !== null;

export class CreateExpenseDto extends PreviewSplitDto {
  @ApiProperty({ maxLength: 120, example: 'Tiền điện tháng 11' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  title!: string;

  @ApiPropertyOptional({ enum: EXPENSE_CATEGORIES, default: 'OTHER' })
  @IsOptional()
  @IsIn(EXPENSE_CATEGORIES)
  category?: ExpenseCategory;

  @ApiProperty({
    format: 'date',
    example: '2026-12-01',
    description: 'Local date of the purchase; not later than today',
  })
  @IsLocalDate()
  spentOn!: string;

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'Room member who paid. Defaults to the caller.',
  })
  @IsOptional()
  @IsUUID()
  payerMemberId?: string;

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'An image uploaded to this room with POST /files',
  })
  @IsOptional()
  @IsUUID()
  receiptFileId?: string;

  @ApiPropertyOptional({ maxLength: 500 })
  @Transform(trimToNull)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  note?: string | null;
}

/**
 * Every field is optional. `amount`, `splitMode` and `members` replace the
 * split, so they are sent together (with `stayFrom` and `stayTo` for DAYS);
 * the service answers 400 when only some of them are sent.
 */
export class UpdateExpenseDto {
  @ApiPropertyOptional({ maxLength: 120 })
  @Transform(trim)
  @ValidateIf(sent)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  title?: string;

  @ApiPropertyOptional({ enum: EXPENSE_CATEGORIES })
  @ValidateIf(sent)
  @IsIn(EXPENSE_CATEGORIES)
  category?: ExpenseCategory;

  @ApiPropertyOptional({ format: 'date', example: '2026-12-01' })
  @ValidateIf(sent)
  @IsLocalDate()
  spentOn?: string;

  @ApiPropertyOptional({ format: 'uuid' })
  @ValidateIf(sent)
  @IsUUID()
  payerMemberId?: string;

  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'null removes the receipt photo',
  })
  @ValidateIf(sentNonNull)
  @IsUUID()
  receiptFileId?: string | null;

  @ApiPropertyOptional({
    type: String,
    maxLength: 500,
    nullable: true,
    description: 'null or an empty string clears the note',
  })
  @Transform(trimToNull)
  @ValidateIf(sentNonNull)
  @IsString()
  @MaxLength(500)
  note?: string | null;

  @ApiPropertyOptional({ description: 'Whole VND', example: 900_000 })
  @ValidateIf(sent)
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount?: number;

  @ApiPropertyOptional({ enum: splitMode.enumValues })
  @ValidateIf(sent)
  @IsIn(splitMode.enumValues)
  splitMode?: SplitMode;

  @ApiPropertyOptional({ type: [SplitMemberDto] })
  @ValidateIf(sent)
  @IsArray()
  @ArrayMaxSize(50)
  @IsObject({ each: true, message: 'each member must be an object' })
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  members?: SplitMemberDto[];

  @ApiPropertyOptional({ format: 'date', description: 'DAYS only' })
  @ValidateIf(sent)
  @IsLocalDate()
  stayFrom?: string;

  @ApiPropertyOptional({ format: 'date', description: 'DAYS only' })
  @ValidateIf(sent)
  @IsLocalDate()
  stayTo?: string;
}

export class ListExpensesQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: EXPENSE_CATEGORIES })
  @IsOptional()
  @IsIn(EXPENSE_CATEGORIES)
  category?: ExpenseCategory;
}

export class ExpenseMemberDto {
  @ApiProperty({ format: 'uuid', description: 'Room membership ID' })
  memberId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class ExpenseSplitDto extends ExpenseMemberDto {
  @ApiProperty({ description: 'Whole VND', example: 337_500 })
  share!: number;

  @ApiProperty({
    type: Number,
    nullable: true,
    description: 'Percent (PERCENT), days present (DAYS), null otherwise',
    example: 30,
  })
  weight!: number | null;
}

export class ExpenseSummaryDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ description: 'Whole VND', example: 900_000 })
  amount!: number;

  @ApiProperty({ enum: EXPENSE_CATEGORIES })
  category!: ExpenseCategory;

  @ApiProperty({ format: 'date' })
  spentOn!: string;

  @ApiProperty({ enum: splitMode.enumValues })
  splitMode!: SplitMode;

  @ApiProperty({ enum: EXPENSE_SOURCES })
  source!: ExpenseSource;

  @ApiProperty({ type: ExpenseMemberDto })
  payer!: ExpenseMemberDto;

  @ApiProperty({
    description: 'The caller’s share in VND, 0 when they are not in the split',
  })
  myShare!: number;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  receiptFileId!: string | null;

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: Date;
}

export class ExpenseDetailDto extends ExpenseSummaryDto {
  @ApiProperty({ format: 'uuid' })
  roomId!: string;

  @ApiProperty({ format: 'uuid', description: 'Member who recorded it' })
  createdByMemberId!: string;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  stayFrom!: string | null;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  stayTo!: string | null;

  @ApiProperty({ type: String, nullable: true })
  note!: string | null;

  @ApiProperty({ type: String, format: 'date-time' })
  updatedAt!: Date;

  @ApiProperty({ type: [ExpenseSplitDto] })
  splits!: ExpenseSplitDto[];
}
