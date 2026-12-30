import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  IsArray,
  IsIn,
  IsInt,
  IsNotEmpty,
  IsNumber,
  IsObject,
  IsOptional,
  IsPositive,
  IsString,
  Max,
  MaxLength,
  Min,
  ValidateNested,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  shoppingOrigin,
  shoppingStatus,
  splitMode,
} from '../../database/schema/enums.js';
import {
  MAX_EXPENSE_AMOUNT,
  SplitMemberDto,
} from '../expenses/dto/preview-split.dto.js';
import type { SplitMode } from '../expenses/split.service.js';
import { MAX_STOCK_QUANTITY } from '../inventory/inventory.rules.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';

export const SHOPPING_STATUSES = shoppingStatus.enumValues;
export const SHOPPING_ORIGINS = shoppingOrigin.enumValues;
export type ShoppingStatus = (typeof SHOPPING_STATUSES)[number];
export type ShoppingOrigin = (typeof SHOPPING_ORIGINS)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToUndefined = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || undefined : value;

export class ListShoppingItemsQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: SHOPPING_STATUSES })
  @IsOptional()
  @IsIn(SHOPPING_STATUSES)
  status?: ShoppingStatus;
}

export class CreateShoppingItemDto {
  @ApiProperty({ maxLength: 120, example: 'Túi đựng rác 90 cuộn' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  name!: string;
}

export class MarkBoughtDto {
  @ApiProperty({ description: 'Whole VND (>= 0)', example: 45_000 })
  @IsInt()
  @Min(0)
  @Max(MAX_EXPENSE_AMOUNT)
  price!: number;

  @ApiPropertyOptional({
    minimum: 0.001,
    maximum: MAX_STOCK_QUANTITY,
    example: 6,
    description:
      'Quantity bought (up to 3 decimal places). Required for active LOW_STOCK items; rejected for MANUAL items.',
  })
  @IsOptional()
  @IsNumber({ allowNaN: false, allowInfinity: false, maxDecimalPlaces: 3 })
  @IsPositive()
  @Max(MAX_STOCK_QUANTITY)
  quantity?: number;
}

export class CreateShoppingExpenseDto {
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
  @IsObject({ each: true, message: 'each split member must be an object' })
  @ValidateNested({ each: true })
  @Type(() => SplitMemberDto)
  splits?: SplitMemberDto[];

  @ApiPropertyOptional({ format: 'date', description: 'DAYS split start date' })
  @IsOptional()
  @IsLocalDate()
  stayFrom?: string;

  @ApiPropertyOptional({ format: 'date', description: 'DAYS split end date' })
  @IsOptional()
  @IsLocalDate()
  stayTo?: string;

  @ApiPropertyOptional({ format: 'date', description: 'Defaults to today' })
  @IsOptional()
  @IsLocalDate()
  spentOn?: string;

  @ApiPropertyOptional({ maxLength: 120 })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  title?: string;

  @ApiPropertyOptional({ maxLength: 500 })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  note?: string;
}

export class ShoppingMemberDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class ShoppingInventoryDto {
  @ApiProperty({ format: 'uuid' }) itemId!: string;
  @ApiProperty() unit!: string;
  @ApiProperty() quantity!: number;
  @ApiProperty() minQuantity!: number;
  @ApiProperty({ type: Number, nullable: true }) capacity!: number | null;
  @ApiProperty() archived!: boolean;
}

export class ShoppingItemDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ enum: SHOPPING_ORIGINS }) origin!: ShoppingOrigin;
  @ApiProperty({ enum: SHOPPING_STATUSES }) status!: ShoppingStatus;
  @ApiProperty({ type: ShoppingMemberDto, nullable: true })
  addedBy!: ShoppingMemberDto | null;
  @ApiProperty({ type: ShoppingMemberDto, nullable: true })
  claimedBy!: ShoppingMemberDto | null;
  @ApiProperty({ type: ShoppingMemberDto, nullable: true })
  boughtBy!: ShoppingMemberDto | null;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  boughtAt!: string | null;
  @ApiProperty({ type: Number, nullable: true }) price!: number | null;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  expenseId!: string | null;
  @ApiProperty({ type: ShoppingInventoryDto, nullable: true })
  inventory!: ShoppingInventoryDto | null;
  @ApiProperty({ format: 'date-time' }) createdAt!: string;
  @ApiProperty() canDelete!: boolean;
  @ApiProperty() canCreateExpense!: boolean;
}

export class ShoppingListResponseDto {
  @ApiProperty({ type: [ShoppingItemDto] }) items!: ShoppingItemDto[];
  @ApiProperty({ type: String, nullable: true }) nextCursor!: string | null;
  @ApiProperty() unboughtCount!: number;
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
  @ApiProperty() isOwner!: boolean;
  @ApiProperty() canCreateExpense!: boolean;
}
