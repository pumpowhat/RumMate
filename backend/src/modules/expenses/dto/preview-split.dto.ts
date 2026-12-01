import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  IsArray,
  IsDateString,
  IsIn,
  IsInt,
  IsNumber,
  IsOptional,
  IsUUID,
  Matches,
  Max,
  Min,
  ValidateNested,
} from 'class-validator';
import { splitMode } from '../../../database/schema/index.js';
import type { SplitMode } from '../split.service.js';

const SPLIT_MODES = splitMode.enumValues;
const LOCAL_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** Upper bound for one expense: 1,000 billion VND, far below 2^53. */
export const MAX_EXPENSE_AMOUNT = 1_000_000_000_000;

export class SplitMemberDto {
  @ApiProperty({ format: 'uuid' })
  @IsUUID()
  memberId!: string;

  @ApiPropertyOptional({
    description:
      'PERCENT: percentage (max 2 decimals). FIXED: whole VND. Ignored for EQUAL and DAYS.',
    example: 50,
  })
  @IsOptional()
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 2 })
  @Min(0)
  weight?: number;
}

export class PreviewSplitDto {
  @ApiProperty({ description: 'Whole VND', example: 900_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiProperty({ enum: SPLIT_MODES, example: 'DAYS' })
  @IsIn(SPLIT_MODES)
  splitMode!: SplitMode;

  @ApiProperty({ type: [SplitMemberDto] })
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(50)
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  members!: SplitMemberDto[];

  @ApiPropertyOptional({
    description: 'First day of the stay period (DAYS only), local date',
    example: '2026-11-01',
  })
  @IsOptional()
  @Matches(LOCAL_DATE, { message: 'stayFrom must be a date like 2026-11-01' })
  @IsDateString({ strict: true })
  stayFrom?: string;

  @ApiPropertyOptional({
    description: 'Last day of the stay period, inclusive (DAYS only)',
    example: '2026-11-30',
  })
  @IsOptional()
  @Matches(LOCAL_DATE, { message: 'stayTo must be a date like 2026-11-30' })
  @IsDateString({ strict: true })
  stayTo?: string;
}

export class SplitShareDto {
  @ApiProperty({ format: 'uuid' })
  memberId!: string;

  @ApiProperty({ description: 'Whole VND', example: 337_500 })
  share!: number;

  @ApiProperty({
    nullable: true,
    type: Number,
    description:
      'Stored in expense_splits.weight: percent (PERCENT), days (DAYS), null otherwise',
    example: 30,
  })
  weight!: number | null;
}

export class PreviewSplitResponseDto {
  @ApiProperty({ example: 900_000 })
  amount!: number;

  @ApiProperty({ enum: SPLIT_MODES, example: 'DAYS' })
  splitMode!: SplitMode;

  @ApiProperty({ type: [SplitShareDto] })
  shares!: SplitShareDto[];
}
