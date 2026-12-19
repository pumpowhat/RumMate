import { applyDecorators } from '@nestjs/common';
import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  IsArray,
  IsIn,
  IsInt,
  IsObject,
  IsOptional,
  IsUUID,
  Matches,
  Max,
  Min,
  ValidateNested,
  ValidateBy,
} from 'class-validator';
import {
  pricingMode,
  splitMode,
  utilityKind,
} from '../../database/schema/enums.js';
import { SplitMemberDto } from '../expenses/dto/preview-split.dto.js';
import type { SplitMode } from '../expenses/split.service.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';

export const UTILITY_KINDS = utilityKind.enumValues;
export type UtilityKind = (typeof UTILITY_KINDS)[number];
export type PricingMode = (typeof pricingMode.enumValues)[number];
export const METER_OCR_WARNINGS = [
  'LOW_CONFIDENCE',
  'KIND_MISMATCH',
  'BELOW_PREVIOUS',
  'UNUSUAL_SPIKE',
] as const;
export type MeterOcrWarning = (typeof METER_OCR_WARNINGS)[number];

const quantity = () =>
  ValidateBy({
    name: 'meterQuantity',
    validator: {
      validate: (value: unknown) =>
        typeof value === 'number' &&
        value <= 999_999_999_999.999 &&
        /^\d+(\.\d{1,3})?$/.test(String(value)),
      defaultMessage: (args) =>
        `${args?.property ?? 'Quantity'} must be a nonnegative number with at most three decimal places`,
    },
  });
const price = () =>
  applyDecorators(IsInt(), Min(0), Max(Number.MAX_SAFE_INTEGER));
const period = () =>
  applyDecorators(
    IsLocalDate(),
    Matches(/^\d{4}-\d{2}-01$/, {
      message: 'periodStart must be the first day of a month',
    }),
  );

export class TariffKindDto {
  @ApiProperty({ enum: UTILITY_KINDS })
  @IsIn(UTILITY_KINDS)
  kind!: UtilityKind;
}

export class TariffQueryDto extends TariffKindDto {
  @ApiPropertyOptional({
    format: 'date',
    description:
      'First day of the billing month. Defaults to the current local month.',
  })
  @IsOptional()
  @period()
  periodStart?: string;
}

export class TariffTierInput {
  @ApiProperty({ example: 0 })
  @quantity()
  lowerUsage!: number;

  @ApiPropertyOptional({ type: Number, nullable: true, example: 100 })
  @IsOptional()
  @quantity()
  upperUsage?: number | null;

  @ApiProperty({ example: 2000, description: 'Whole VND per kWh or m³' })
  @price()
  unitPrice!: number;
}

export class PutTariffDto {
  @ApiProperty({ enum: pricingMode.enumValues })
  @IsIn(pricingMode.enumValues)
  pricingMode!: PricingMode;

  @ApiPropertyOptional({ example: 18000, description: 'Required for FLAT' })
  @IsOptional()
  @price()
  flatUnitPrice?: number;

  @ApiPropertyOptional({
    type: [TariffTierInput],
    description:
      'Required for TIERED, ordered from zero to an unlimited final tier',
  })
  @IsOptional()
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(50)
  @IsObject({ each: true })
  @ValidateNested({ each: true })
  @Type(() => TariffTierInput)
  tiers?: TariffTierInput[];

  @ApiProperty({ format: 'date', example: '2026-12-01' })
  @IsLocalDate()
  effectiveFrom!: string;
}

export class PreviewReadingDto extends TariffQueryDto {
  @ApiProperty({ example: 1000 })
  @quantity()
  startIndex!: number;

  @ApiProperty({ example: 1418 })
  @quantity()
  endIndex!: number;
}

export class CreateReadingDto extends TariffKindDto {
  @ApiProperty({ format: 'date', example: '2026-12-01' })
  @period()
  periodStart!: string;

  @ApiPropertyOptional({
    example: 1000,
    description: 'Defaults to the previous reading’s end index',
  })
  @IsOptional()
  @quantity()
  startIndex?: number;

  @ApiProperty({ example: 1418 })
  @quantity()
  endIndex!: number;

  @ApiProperty({ format: 'uuid' })
  @IsUUID()
  photoFileId!: string;
}

export class ReadingHistoryQueryDto {
  @ApiPropertyOptional({ enum: UTILITY_KINDS })
  @IsOptional()
  @IsIn(UTILITY_KINDS)
  kind?: UtilityKind;
}

export class ReadingExpenseInput {
  @ApiProperty({ enum: splitMode.enumValues })
  @IsIn(splitMode.enumValues)
  splitMode!: SplitMode;

  @ApiPropertyOptional({
    type: [SplitMemberDto],
    description:
      'Defaults to active members for EQUAL and DAYS. Required for PERCENT and FIXED.',
  })
  @IsOptional()
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(50)
  @IsObject({ each: true })
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  splits?: SplitMemberDto[];
}

export class TariffDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: UTILITY_KINDS }) kind!: UtilityKind;
  @ApiProperty({ enum: pricingMode.enumValues }) pricingMode!: PricingMode;
  @ApiProperty({ format: 'date' }) effectiveFrom!: string;
  @ApiProperty({ type: Number, nullable: true }) flatUnitPrice!: number | null;
  @ApiProperty({ type: [TariffTierInput] }) tiers!: TariffTierInput[];
}

export class ReadingBreakdownDto extends TariffTierInput {
  @ApiProperty() tierNumber!: number;
  @ApiProperty() usage!: number;
  @ApiProperty({ description: 'VND before rounding the bill total' })
  subtotal!: number;
}

export class ReadingPreviewDto {
  @ApiProperty() usage!: number;
  @ApiProperty({ description: 'Total rounded to whole VND' }) amount!: number;
  @ApiProperty({ type: [ReadingBreakdownDto] })
  breakdown!: ReadingBreakdownDto[];
}

export class ReadingDto extends ReadingPreviewDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: UTILITY_KINDS }) kind!: UtilityKind;
  @ApiProperty({ format: 'uuid' }) tariffId!: string;
  @ApiProperty({ format: 'date' }) periodStart!: string;
  @ApiProperty() startIndex!: number;
  @ApiProperty() endIndex!: number;
  @ApiProperty({ format: 'uuid' }) photoFileId!: string;
  @ApiProperty({ format: 'uuid' }) recordedByMemberId!: string;
  @ApiProperty({ format: 'date-time' }) recordedAt!: string;
  @ApiProperty({ type: String, format: 'uuid', nullable: true }) expenseId!:
    string | null;
}

export class ReadingHistoryDto {
  @ApiProperty({ type: [ReadingDto] }) items!: ReadingDto[];
  @ApiProperty() canCreateExpense!: boolean;
  @ApiProperty() canManageTariffs!: boolean;
}

export class ScanMeterReadingDto extends TariffKindDto {
  @ApiProperty({ format: 'uuid' })
  @IsUUID()
  photoFileId!: string;

  @ApiProperty({ format: 'date', example: '2026-12-01' })
  @period()
  periodStart!: string;
}

export class MeterOcrResultDto {
  @ApiProperty({ example: 1418.5 })
  reading!: number;

  @ApiProperty({ type: String, nullable: true, example: '01418.5' })
  rawText!: string | null;

  @ApiProperty({ enum: [...UTILITY_KINDS, 'UNKNOWN'] })
  detectedKind!: UtilityKind | 'UNKNOWN';

  @ApiProperty({ example: 0.94 })
  confidence!: number;

  @ApiProperty({ enum: METER_OCR_WARNINGS, isArray: true })
  warnings!: MeterOcrWarning[];

  @ApiProperty({ type: Number, nullable: true, example: 1000 })
  previousEndIndex!: number | null;
}
