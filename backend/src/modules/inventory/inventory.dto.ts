import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsNotEmpty,
  IsNumber,
  IsOptional,
  IsPositive,
  IsString,
  Max,
  MaxLength,
  Min,
  NotEquals,
  ValidateIf,
} from 'class-validator';
import { MAX_STOCK_QUANTITY } from './inventory.rules.js';

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToUndefined = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || undefined : value;

const isDefined = (_: unknown, value: unknown) => value !== undefined;
const isDefinedAndNotNull = (_: unknown, value: unknown) =>
  value !== null && value !== undefined;

export class CreateInventoryItemDto {
  @ApiProperty({ maxLength: 120, example: 'Giấy vệ sinh' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  name!: string;

  @ApiProperty({ maxLength: 30, example: 'cuộn' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(30)
  unit!: string;

  @ApiProperty({
    minimum: 0,
    maximum: MAX_STOCK_QUANTITY,
    example: 4,
    description: 'Initial stock quantity (up to 3 decimal places)',
  })
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @Min(0)
  @Max(MAX_STOCK_QUANTITY)
  quantity!: number;

  @ApiProperty({
    minimum: 0,
    maximum: MAX_STOCK_QUANTITY,
    example: 3,
    description: 'Low-stock threshold (up to 3 decimal places)',
  })
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @Min(0)
  @Max(MAX_STOCK_QUANTITY)
  minQuantity!: number;

  @ApiPropertyOptional({
    type: Number,
    nullable: true,
    minimum: 0.001,
    maximum: MAX_STOCK_QUANTITY,
    example: 10,
    description: 'Optional full storage capacity (> 0, up to 3 decimal places)',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @IsPositive()
  @Max(MAX_STOCK_QUANTITY)
  capacity?: number | null;
}

/**
 * Intentionally omits `quantity` so the global ValidationPipe
 * (`forbidNonWhitelisted: true`) rejects direct quantity edits with 400.
 */
export class UpdateInventoryItemDto {
  @ApiPropertyOptional({ maxLength: 120, example: 'Giấy vệ sinh' })
  @Transform(trim)
  @ValidateIf(isDefined)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  name?: string;

  @ApiPropertyOptional({ maxLength: 30, example: 'cuộn' })
  @Transform(trim)
  @ValidateIf(isDefined)
  @IsString()
  @IsNotEmpty()
  @MaxLength(30)
  unit?: string;

  @ApiPropertyOptional({
    minimum: 0,
    maximum: MAX_STOCK_QUANTITY,
    example: 3,
  })
  @ValidateIf(isDefined)
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @Min(0)
  @Max(MAX_STOCK_QUANTITY)
  minQuantity?: number;

  @ApiPropertyOptional({
    type: Number,
    nullable: true,
    minimum: 0.001,
    maximum: MAX_STOCK_QUANTITY,
    example: 10,
    description: 'Pass null to clear capacity',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @IsPositive()
  @Max(MAX_STOCK_QUANTITY)
  capacity?: number | null;
}

export class CreateStockMovementDto {
  @ApiProperty({
    minimum: -MAX_STOCK_QUANTITY,
    maximum: MAX_STOCK_QUANTITY,
    example: -2,
    description: 'Non-zero stock change (negative for usage, up to 3 decimals)',
  })
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @NotEquals(0)
  @Min(-MAX_STOCK_QUANTITY)
  @Max(MAX_STOCK_QUANTITY)
  delta!: number;

  @ApiPropertyOptional({ maxLength: 500, example: 'Dùng tuần này' })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  note?: string;
}

export class InventoryItemDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty() unit!: string;
  @ApiProperty() quantity!: number;
  @ApiProperty() minQuantity!: number;
  @ApiProperty({ type: Number, nullable: true }) capacity!: number | null;
  @ApiProperty() isLowStock!: boolean;
  @ApiProperty({ type: Number, nullable: true }) fillRatio!: number | null;
  @ApiProperty({ format: 'date-time' }) createdAt!: string;
}

export class InventoryListResponseDto {
  @ApiProperty({ type: [InventoryItemDto] }) items!: InventoryItemDto[];
  @ApiProperty() lowStockCount!: number;
  @ApiProperty() canManage!: boolean;
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
}

export class StockMovementMemberDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class StockMovementDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ format: 'uuid' }) itemId!: string;
  @ApiProperty() delta!: number;
  @ApiProperty({ type: String, nullable: true }) note!: string | null;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  shoppingItemId!: string | null;
  @ApiProperty({ type: StockMovementMemberDto })
  member!: StockMovementMemberDto;
  @ApiProperty({ format: 'date-time' }) createdAt!: string;
}

export class StockMovementPageDto {
  @ApiProperty({ type: [StockMovementDto] }) items!: StockMovementDto[];
  @ApiProperty({ type: String, nullable: true }) nextCursor!: string | null;
}

export class RecordMovementResponseDto {
  @ApiProperty({ type: InventoryItemDto }) item!: InventoryItemDto;
  @ApiProperty({ type: StockMovementDto }) movement!: StockMovementDto;
  @ApiProperty() shoppingItemCreated!: boolean;
}
