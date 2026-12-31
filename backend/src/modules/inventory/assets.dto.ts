import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsIn,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  MaxLength,
  ValidateIf,
} from 'class-validator';
import {
  assetCondition,
  assetLoanStatus,
} from '../../database/schema/enums.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';

export const ASSET_CONDITIONS = assetCondition.enumValues;
export const ASSET_CONDITION_FILTERS = [...ASSET_CONDITIONS, 'REPAIR'] as const;
export const ASSET_OWNER_FILTERS = ['shared', 'me'] as const;
export const ASSET_LOAN_STATUSES = assetLoanStatus.enumValues;

export type AssetCondition = (typeof ASSET_CONDITIONS)[number];
export type AssetConditionFilter = (typeof ASSET_CONDITION_FILTERS)[number];
export type AssetOwnerFilter = (typeof ASSET_OWNER_FILTERS)[number];
export type AssetLoanStatus = (typeof ASSET_LOAN_STATUSES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

const isDefined = (_: unknown, value: unknown) => value !== undefined;
const isDefinedAndNotNull = (_: unknown, value: unknown) =>
  value !== null && value !== undefined;

export class ListAssetsQueryDto {
  @ApiPropertyOptional({ enum: ASSET_OWNER_FILTERS })
  @IsOptional()
  @IsIn(ASSET_OWNER_FILTERS)
  owner?: AssetOwnerFilter;

  @ApiPropertyOptional({ enum: ASSET_CONDITION_FILTERS })
  @IsOptional()
  @IsIn(ASSET_CONDITION_FILTERS)
  condition?: AssetConditionFilter;
}

export class CreateAssetDto {
  @ApiProperty({ maxLength: 120, example: 'Bàn ủi hơi nước' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  name!: string;

  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Room member ID of owner, or null/omitted for shared asset',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsUUID()
  ownerMemberId?: string | null;

  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Uploaded image file ID in this room',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsUUID()
  photoFileId?: string | null;

  @ApiPropertyOptional({
    type: String,
    nullable: true,
    maxLength: 120,
    example: 'Tủ đồ phòng khách',
  })
  @Transform(trimToNull)
  @ValidateIf(isDefinedAndNotNull)
  @IsString()
  @MaxLength(120)
  location?: string | null;

  @ApiPropertyOptional({ enum: ASSET_CONDITIONS, default: 'GOOD' })
  @IsOptional()
  @IsIn(ASSET_CONDITIONS)
  condition?: AssetCondition;
}

export class UpdateAssetDto {
  @ApiPropertyOptional({ maxLength: 120, example: 'Bàn ủi hơi nước' })
  @Transform(trim)
  @ValidateIf(isDefined)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  name?: string;

  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Pass null to mark the asset as shared',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsUUID()
  ownerMemberId?: string | null;

  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Pass null to remove photo',
  })
  @ValidateIf(isDefinedAndNotNull)
  @IsUUID()
  photoFileId?: string | null;

  @ApiPropertyOptional({
    type: String,
    nullable: true,
    maxLength: 120,
    description: 'Pass null to clear location',
  })
  @Transform(trimToNull)
  @ValidateIf(isDefinedAndNotNull)
  @IsString()
  @MaxLength(120)
  location?: string | null;

  @ApiPropertyOptional({ enum: ASSET_CONDITIONS })
  @ValidateIf(isDefined)
  @IsIn(ASSET_CONDITIONS)
  condition?: AssetCondition;
}

export class UpdateAssetConditionDto {
  @ApiProperty({ enum: ASSET_CONDITIONS })
  @IsIn(ASSET_CONDITIONS)
  condition!: AssetCondition;
}

export class CreateAssetLoanDto {
  @ApiProperty({
    format: 'date',
    example: '2026-12-31',
    description: 'Local date in Asia/Ho_Chi_Minh, must be today or later',
  })
  @IsLocalDate()
  dueOn!: string;
}

export class AssetMemberDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class AssetActiveLoanDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: ['BORROWED', 'RETURN_PENDING'] })
  status!: 'BORROWED' | 'RETURN_PENDING';
  @ApiProperty({ format: 'date' }) dueOn!: string;
  @ApiProperty() isOverdue!: boolean;
  @ApiProperty({ type: AssetMemberDto }) borrower!: AssetMemberDto;
}

export class AssetDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty({ type: String, nullable: true }) location!: string | null;
  @ApiProperty({ enum: ASSET_CONDITIONS }) condition!: AssetCondition;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  photoFileId!: string | null;
  @ApiProperty({ type: String, nullable: true }) photoUrl!: string | null;
  @ApiProperty({ type: AssetMemberDto, nullable: true })
  owner!: AssetMemberDto | null;
  @ApiProperty({ type: AssetActiveLoanDto, nullable: true })
  activeLoan!: AssetActiveLoanDto | null;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  myPendingLoanId!: string | null;
  @ApiProperty() canEdit!: boolean;
  @ApiProperty() canBorrow!: boolean;
  @ApiProperty({ format: 'date-time' }) createdAt!: string;
}

export class AssetListResponseDto {
  @ApiProperty({ type: [AssetDto] }) items!: AssetDto[];
  @ApiProperty() canManage!: boolean;
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
}

export class AssetLoanDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ format: 'uuid' }) assetId!: string;
  @ApiProperty() assetName!: string;
  @ApiProperty({ type: String, nullable: true }) assetPhotoUrl!: string | null;
  @ApiProperty({ type: String, nullable: true }) assetLocation!: string | null;
  @ApiProperty({ type: AssetMemberDto, nullable: true })
  assetOwner!: AssetMemberDto | null;
  @ApiProperty({ type: AssetMemberDto }) borrower!: AssetMemberDto;
  @ApiProperty({ enum: ASSET_LOAN_STATUSES }) status!: AssetLoanStatus;
  @ApiProperty({ format: 'date' }) dueOn!: string;
  @ApiProperty() isOverdue!: boolean;
  @ApiProperty({ format: 'date-time' }) requestedAt!: string;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  decidedAt!: string | null;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  returnRequestedAt!: string | null;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  returnedAt!: string | null;
  @ApiProperty() canDecide!: boolean;
  @ApiProperty() canReturn!: boolean;
  @ApiProperty() canConfirmReturn!: boolean;
}

export class AssetLoansResponseDto {
  @ApiProperty({ type: [AssetLoanDto] }) pendingApproval!: AssetLoanDto[];
  @ApiProperty({ type: [AssetLoanDto] }) returnConfirmation!: AssetLoanDto[];
  @ApiProperty({ type: [AssetLoanDto] }) myLoans!: AssetLoanDto[];
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
  @ApiProperty() canManage!: boolean;
}
