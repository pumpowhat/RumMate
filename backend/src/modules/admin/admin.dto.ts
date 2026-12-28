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
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  messageType,
  reportAction,
  reportReason,
  reportStatus,
  reportTarget,
  userStatus,
} from '../../database/schema/enums.js';

const TARGETS = reportTarget.enumValues;
const REASONS = reportReason.enumValues;
const REPORT_STATUSES = reportStatus.enumValues;
const ACTIONS = reportAction.enumValues;
const USER_STATUSES = userStatus.enumValues;
const OUTCOMES = ['RESOLVED', 'DISMISSED'] as const;

export type ReportTarget = (typeof TARGETS)[number];
export type ReportAction = (typeof ACTIONS)[number];
type ReportReason = (typeof REASONS)[number];
type ReportStatus = (typeof REPORT_STATUSES)[number];
type UserStatus = (typeof USER_STATUSES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

export class CreateContentReportDto {
  @ApiProperty({ enum: TARGETS })
  @IsIn(TARGETS)
  targetType!: ReportTarget;

  @ApiProperty({
    format: 'uuid',
    description: 'The message, announcement, user or room ID',
  })
  @IsUUID()
  targetId!: string;

  @ApiProperty({
    format: 'uuid',
    description:
      'The room it happened in. The caller has to be an active member.',
  })
  @IsUUID()
  roomId!: string;

  @ApiProperty({ enum: REASONS })
  @IsIn(REASONS)
  reason!: ReportReason;

  @ApiPropertyOptional({
    maxLength: 1000,
    description: 'Required when the reason is OTHER',
  })
  @Transform(trim)
  @ValidateIf(
    (dto: CreateContentReportDto, value) =>
      dto.reason === 'OTHER' || value != null,
  )
  @IsString()
  @IsNotEmpty()
  @MaxLength(1000)
  detail?: string;
}

export class ContentReportCreatedDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: REPORT_STATUSES }) status!: ReportStatus;
  @ApiProperty() createdAt!: Date;
}

export class ListContentReportsQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: REPORT_STATUSES })
  @IsOptional()
  @IsIn(REPORT_STATUSES)
  status?: ReportStatus;
}

export class ResolveContentReportDto {
  @ApiProperty({ enum: OUTCOMES })
  @IsIn(OUTCOMES)
  status!: (typeof OUTCOMES)[number];

  @ApiPropertyOptional({
    enum: ACTIONS,
    default: 'NONE',
    description:
      'DISMISSED only takes NONE. CONTENT_HIDDEN is for messages and announcements. USER_LOCKED locks the author, the reported user or the room owner.',
  })
  @IsOptional()
  @IsIn(ACTIONS)
  action: ReportAction = 'NONE';

  @ApiPropertyOptional({ maxLength: 1000 })
  @Transform(trim)
  @IsOptional()
  @IsString()
  @MaxLength(1000)
  note?: string;
}

export class ListUsersQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({
    maxLength: 100,
    description: 'Part of the display name or the email',
  })
  @Transform(trim)
  @IsOptional()
  @IsString()
  @MaxLength(100)
  q?: string;

  @ApiPropertyOptional({ enum: USER_STATUSES })
  @IsOptional()
  @IsIn(USER_STATUSES)
  status?: UserStatus;
}

export class LockUserDto {
  @ApiPropertyOptional({
    maxLength: 500,
    description: 'Kept in the audit log',
  })
  @Transform(trim)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  reason?: string;
}

export class AdminUserDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() email!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
  @ApiProperty({ enum: ['USER', 'ADMIN'] }) systemRole!: 'USER' | 'ADMIN';
  @ApiProperty({ enum: USER_STATUSES }) status!: UserStatus;
  @ApiProperty() createdAt!: Date;
  @ApiProperty({ description: 'Rooms they are in now' }) roomCount!: number;
}

export class ReportedPersonDto {
  @ApiProperty({ format: 'uuid' }) userId!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
  @ApiProperty({ enum: USER_STATUSES }) status!: UserStatus;
}

export class ReportedContentDto {
  @ApiProperty({
    type: ReportedPersonDto,
    nullable: true,
    description:
      'Whom USER_LOCKED applies to: the author, the reported user or the room owner. Null when the room is archived.',
  })
  author!: ReportedPersonDto | null;
  @ApiProperty({
    type: String,
    nullable: true,
    description: 'The message, the announcement or the room name',
  })
  text!: string | null;
  @ApiProperty({
    enum: messageType.enumValues,
    nullable: true,
    description: 'Only for messages',
  })
  messageType!: (typeof messageType.enumValues)[number] | null;
  @ApiProperty({
    type: [String],
    description: 'Photos, as links that work for a few minutes',
  })
  photoUrls!: string[];
  @ApiProperty({ description: 'The content was hidden or deleted' })
  hidden!: boolean;
}

export class ReportRoomDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() name!: string;
}

export class ReporterDto {
  @ApiProperty({ format: 'uuid' }) userId!: string;
  @ApiProperty() displayName!: string;
}

export class ContentReportDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: TARGETS }) targetType!: ReportTarget;
  @ApiProperty({ format: 'uuid' }) targetId!: string;
  @ApiProperty({ enum: REASONS }) reason!: ReportReason;
  @ApiProperty({ type: String, nullable: true }) detail!: string | null;
  @ApiProperty({ enum: REPORT_STATUSES }) status!: ReportStatus;
  @ApiProperty({ enum: ACTIONS, nullable: true }) action!: ReportAction | null;
  @ApiProperty({ type: String, nullable: true })
  resolutionNote!: string | null;
  @ApiProperty() createdAt!: Date;
  @ApiProperty({ type: Date, nullable: true }) resolvedAt!: Date | null;
  @ApiProperty({ type: ReporterDto }) reporter!: ReporterDto;
  @ApiProperty({ type: ReportRoomDto, nullable: true })
  room!: ReportRoomDto | null;
  @ApiProperty({ type: ReportedContentDto }) target!: ReportedContentDto;
}

export class AdminStatsDto {
  @ApiProperty() users!: number;
  @ApiProperty() lockedUsers!: number;
  @ApiProperty({ description: 'Accounts created in the last 30 days' })
  newUsers!: number;
  @ApiProperty() activeRooms!: number;
  @ApiProperty() archivedRooms!: number;
  @ApiProperty({ description: 'Expenses that were not deleted' })
  expenses!: number;
  @ApiProperty({ description: 'Confirmed payments between members' })
  payments!: number;
  @ApiProperty({ description: 'Confirmed fund transactions' })
  fundTransactions!: number;
  @ApiProperty() openReports!: number;
}
