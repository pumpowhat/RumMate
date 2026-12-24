import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  ArrayUnique,
  IsArray,
  IsIn,
  IsInt,
  IsISO8601,
  IsNotEmpty,
  IsObject,
  IsOptional,
  IsString,
  IsUUID,
  Matches,
  Max,
  MaxLength,
  Min,
  ValidateIf,
  ValidateNested,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  issuePriority,
  issueStatus,
  splitMode,
} from '../../database/schema/enums.js';
import {
  MAX_EXPENSE_AMOUNT,
  SplitMemberDto,
} from '../expenses/dto/preview-split.dto.js';
import type { SplitMode } from '../expenses/split.service.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';

export const ISSUE_PRIORITIES = issuePriority.enumValues;
export const ISSUE_STATUSES = issueStatus.enumValues;
export type IssuePriority = (typeof ISSUE_PRIORITIES)[number];
export type IssueStatus = (typeof ISSUE_STATUSES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToUndefined = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || undefined : value;

const sentNonNull = (_: object, value: unknown) =>
  value !== undefined && value !== null;

export class ListIssuesQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: ISSUE_STATUSES })
  @IsOptional()
  @IsIn(ISSUE_STATUSES)
  status?: IssueStatus;
}

export class CreateIssueDto {
  @ApiProperty({ maxLength: 150, example: 'Vòi nước bồn rửa bị rỉ' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(150)
  title!: string;

  @ApiProperty({
    maxLength: 2000,
    example: 'Rỉ nước liên tục ở khớp nối dưới bồn rửa chén.',
  })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(2000)
  description!: string;

  @ApiProperty({ maxLength: 120, example: 'Bếp' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  location!: string;

  @ApiPropertyOptional({ enum: ISSUE_PRIORITIES, default: 'NORMAL' })
  @IsOptional()
  @IsIn(ISSUE_PRIORITIES)
  priority?: IssuePriority;

  @ApiPropertyOptional({
    type: [String],
    format: 'uuid',
    maxItems: 10,
    description: 'Image file IDs uploaded to this room via POST /files',
  })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(10)
  @ArrayUnique()
  @IsUUID(undefined, { each: true })
  photoFileIds?: string[];
}

export class UpdateIssueDto {
  @ApiPropertyOptional({
    type: String,
    format: 'uuid',
    nullable: true,
    description: 'Active room member ID, or null to unassign',
  })
  @ValidateIf(sentNonNull)
  @IsUUID()
  assigneeMemberId?: string | null;

  @ApiPropertyOptional({
    type: String,
    format: 'date-time',
    nullable: true,
    description: 'ISO 8601 repair schedule timestamp, or null to clear',
  })
  @ValidateIf(sentNonNull)
  @IsISO8601({ strict: true, strictSeparator: true })
  // ISO week and ordinal dates are valid too, but Date cannot parse them.
  @Matches(
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:\d{2})$/,
    { message: 'scheduledRepairAt must be a date and time with an offset' },
  )
  scheduledRepairAt?: string | null;

  @ApiPropertyOptional({
    type: Number,
    nullable: true,
    description: 'Estimated repair cost in whole VND (>= 0), or null to clear',
  })
  @ValidateIf(sentNonNull)
  @IsInt()
  @Min(0)
  @Max(MAX_EXPENSE_AMOUNT)
  estimatedCost?: number | null;
}

export class CreateIssueUpdateDto {
  @ApiPropertyOptional({ maxLength: 2000 })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @MaxLength(2000)
  body?: string;

  @ApiPropertyOptional({ enum: ISSUE_STATUSES })
  @IsOptional()
  @IsIn(ISSUE_STATUSES)
  status?: IssueStatus;

  @ApiPropertyOptional({
    type: [String],
    format: 'uuid',
    maxItems: 10,
    description: 'Image file IDs uploaded to this room via POST /files',
  })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(10)
  @ArrayUnique()
  @IsUUID(undefined, { each: true })
  photoFileIds?: string[];
}

export class CreateIssueExpenseDto {
  @ApiProperty({ description: 'Whole VND', example: 350_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'Room member who paid. Defaults to the caller.',
  })
  @IsOptional()
  @IsUUID()
  payerMemberId?: string;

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

  @ApiPropertyOptional({ maxLength: 120 })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @MaxLength(120)
  title?: string;

  @ApiPropertyOptional({ format: 'date' })
  @IsOptional()
  @IsLocalDate()
  spentOn?: string;
}

export class IssueMemberDto {
  @ApiProperty({ format: 'uuid' }) memberId!: string;
  @ApiProperty({ format: 'uuid' }) userId!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class IssuePhotoDto {
  @ApiProperty({ format: 'uuid' }) fileId!: string;
  @ApiProperty() position!: number;
  @ApiProperty() url!: string;
}

export class IssueUpdateDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ type: IssueMemberDto }) author!: IssueMemberDto;
  @ApiProperty({ type: String, nullable: true }) body!: string | null;
  @ApiProperty({ enum: ISSUE_STATUSES, nullable: true })
  statusAfter!: IssueStatus | null;
  @ApiProperty({ type: [IssuePhotoDto] }) photos!: IssuePhotoDto[];
  @ApiProperty({ type: String, format: 'date-time' }) createdAt!: Date;
}

export class IssueExpenseRefDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() title!: string;
  @ApiProperty() amount!: number;
  @ApiProperty({ format: 'date' }) spentOn!: string;
}

export class IssueSummaryDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() title!: string;
  @ApiProperty() description!: string;
  @ApiProperty() location!: string;
  @ApiProperty({ enum: ISSUE_PRIORITIES }) priority!: IssuePriority;
  @ApiProperty({ enum: ISSUE_STATUSES }) status!: IssueStatus;
  @ApiProperty({ type: IssueMemberDto }) reporter!: IssueMemberDto;
  @ApiProperty({ type: IssueMemberDto, nullable: true })
  assignee!: IssueMemberDto | null;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  scheduledRepairAt!: Date | null;
  @ApiProperty({ type: Number, nullable: true }) estimatedCost!: number | null;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  repairExpenseId!: string | null;
  @ApiProperty() photoCount!: number;
  @ApiProperty({ type: String, nullable: true }) thumbnailUrl!: string | null;
  @ApiProperty({ type: String, format: 'date-time' }) createdAt!: Date;
  @ApiProperty({ type: String, format: 'date-time' }) updatedAt!: Date;
}

export class IssueDetailDto extends IssueSummaryDto {
  @ApiProperty({ type: [IssuePhotoDto] }) photos!: IssuePhotoDto[];
  @ApiProperty({ type: [IssueUpdateDto] }) updates!: IssueUpdateDto[];
  @ApiProperty({ type: IssueExpenseRefDto, nullable: true })
  repairExpense!: IssueExpenseRefDto | null;
  @ApiProperty() canManage!: boolean;
  @ApiProperty() canRecordExpense!: boolean;
}
