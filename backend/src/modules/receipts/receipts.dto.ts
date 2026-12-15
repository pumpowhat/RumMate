import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
  IsIn,
  IsInt,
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
import { receiptStatus, splitMode } from '../../database/schema/enums.js';
import {
  EXPENSE_CATEGORIES,
  ExpenseDetailDto,
  type ExpenseCategory,
} from '../expenses/dto/expense.dto.js';
import {
  MAX_EXPENSE_AMOUNT,
  SplitMemberDto,
} from '../expenses/dto/preview-split.dto.js';
import type { SplitMode } from '../expenses/split.service.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';

export const RECEIPT_STATUSES = receiptStatus.enumValues;
export type ReceiptStatus = (typeof RECEIPT_STATUSES)[number];

const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

export class ScanReceiptDto {
  @ApiProperty({
    format: 'uuid',
    description: 'Image file uploaded to this room via POST /files',
  })
  @IsUUID()
  fileId!: string;
}

export class ConfirmReceiptDto {
  @ApiProperty({ description: 'Whole VND', example: 245_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiProperty({
    format: 'date',
    example: '2026-12-15',
    description: 'Local purchase date, not later than today',
  })
  @IsLocalDate()
  date!: string;

  @ApiProperty({ enum: EXPENSE_CATEGORIES })
  @IsIn(EXPENSE_CATEGORIES)
  category!: ExpenseCategory;

  @ApiPropertyOptional({ maxLength: 120, example: 'WinMart' })
  @Transform(trimToNull)
  @IsOptional()
  @IsString()
  @MaxLength(120)
  store?: string | null;

  @ApiPropertyOptional({ maxLength: 120, example: 'Đồ ăn WinMart' })
  @Transform(trimToNull)
  @IsOptional()
  @IsString()
  @MaxLength(120)
  title?: string | null;

  @ApiProperty({ enum: splitMode.enumValues })
  @IsIn(splitMode.enumValues)
  splitMode!: SplitMode;

  @ApiPropertyOptional({
    type: [SplitMemberDto],
    description:
      'Optional for EQUAL/DAYS (defaults to all active members in the room)',
  })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(50)
  @IsObject({ each: true, message: 'each member must be an object' })
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  splits?: SplitMemberDto[];

  @ApiPropertyOptional({ format: 'date', description: 'DAYS only' })
  @ValidateIf((_, value) => value !== undefined)
  @IsLocalDate()
  stayFrom?: string;

  @ApiPropertyOptional({ format: 'date', description: 'DAYS only' })
  @ValidateIf((_, value) => value !== undefined)
  @IsLocalDate()
  stayTo?: string;

  @ApiPropertyOptional({ type: String, maxLength: 500, nullable: true })
  @Transform(trimToNull)
  @ValidateIf((_, value) => value !== undefined && value !== null)
  @IsString()
  @MaxLength(500)
  note?: string | null;
}

export class ReceiptConfidenceDto {
  @ApiProperty({ minimum: 0, maximum: 1 })
  total!: number;

  @ApiProperty({ minimum: 0, maximum: 1 })
  date!: number;

  @ApiProperty({ minimum: 0, maximum: 1 })
  store!: number;

  @ApiProperty({ minimum: 0, maximum: 1 })
  category!: number;
}

export class ReceiptDuplicateDto {
  @ApiProperty({ format: 'uuid' })
  expenseId!: string;

  @ApiProperty({ type: 'integer' })
  amount!: number;

  @ApiProperty({ format: 'date' })
  date!: string;
}

export class ReceiptDraftDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  roomId!: string;

  @ApiProperty({ format: 'uuid' })
  messageId!: string;

  @ApiProperty({ format: 'uuid' })
  fileId!: string;

  @ApiProperty({ enum: RECEIPT_STATUSES })
  status!: ReceiptStatus;

  @ApiProperty({ type: 'integer' })
  total!: number;

  @ApiProperty({ format: 'date', nullable: true, type: String })
  date!: string | null;

  @ApiProperty({ nullable: true, type: String })
  time!: string | null;

  @ApiProperty({ nullable: true, type: String })
  store!: string | null;

  @ApiProperty({ enum: EXPENSE_CATEGORIES })
  category!: ExpenseCategory;

  @ApiProperty({ type: ReceiptConfidenceDto })
  confidence!: ReceiptConfidenceDto;

  @ApiProperty({ enum: ['EQUAL', 'DAYS'] })
  defaultSplitMode!: SplitMode;

  @ApiProperty({ format: 'uuid' })
  senderMemberId!: string;

  @ApiProperty()
  canEdit!: boolean;

  @ApiPropertyOptional({ type: ReceiptDuplicateDto })
  duplicateOf?: ReceiptDuplicateDto;

  @ApiProperty({ format: 'uuid', nullable: true, type: String })
  expenseId!: string | null;

  @ApiProperty({ format: 'date-time', nullable: true, type: String })
  resolvedAt!: Date | null;
}

export class ConfirmReceiptResponseDto {
  @ApiProperty({ format: 'uuid' })
  receiptId!: string;

  @ApiProperty({ enum: ['CONFIRMED'] })
  status!: 'CONFIRMED';

  @ApiProperty({ type: ExpenseDetailDto })
  expense!: ExpenseDetailDto;
}

export class CancelReceiptResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ enum: ['CANCELLED'] })
  status!: 'CANCELLED';

  @ApiProperty({ format: 'date-time', type: String })
  resolvedAt!: Date;
}
