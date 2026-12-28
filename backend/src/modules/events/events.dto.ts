import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
  IsInt,
  IsISO8601,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  Matches,
  Max,
  MaxLength,
  Min,
  ValidateIf,
} from 'class-validator';

const ISO_DATE_TIME_OFFSET =
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:\d{2})$/;

const MAX_REMIND_BEFORE_MIN = 43_200; // 30 days

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

const sent = (_: object, value: unknown) => value !== undefined;
const sentNonNull = (_: object, value: unknown) =>
  value !== undefined && value !== null;

export class ListEventsQueryDto {
  @ApiPropertyOptional({
    example: '2026-12',
    description:
      'Calendar month in Asia/Ho_Chi_Minh as YYYY-MM. Defaults to the current local month.',
  })
  @IsOptional()
  @IsString()
  @Matches(/^\d{4}-(0[1-9]|1[0-2])$/, {
    message: 'month must be in YYYY-MM format',
  })
  month?: string;
}

export class CreateEventDto {
  @ApiProperty({ maxLength: 150, example: 'Họp phòng cuối tháng' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(150)
  title!: string;

  @ApiPropertyOptional({
    type: String,
    nullable: true,
    maxLength: 2000,
    example: 'Tổng kết tiền điện nước và lịch trực tháng sau.',
  })
  @Transform(trimToNull)
  @ValidateIf(sentNonNull)
  @IsString()
  @MaxLength(2000)
  description?: string | null;

  @ApiPropertyOptional({
    type: String,
    nullable: true,
    maxLength: 150,
    example: 'Phòng khách',
  })
  @Transform(trimToNull)
  @ValidateIf(sentNonNull)
  @IsString()
  @MaxLength(150)
  location?: string | null;

  @ApiProperty({
    format: 'date-time',
    example: '2026-12-30T19:30:00+07:00',
  })
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(ISO_DATE_TIME_OFFSET, {
    message: 'startsAt must be a date and time with an offset',
  })
  startsAt!: string;

  @ApiPropertyOptional({
    type: String,
    format: 'date-time',
    nullable: true,
    example: '2026-12-30T21:00:00+07:00',
  })
  @ValidateIf(sentNonNull)
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(ISO_DATE_TIME_OFFSET, {
    message: 'endsAt must be a date and time with an offset',
  })
  endsAt?: string | null;

  @ApiPropertyOptional({
    type: Number,
    nullable: true,
    minimum: 1,
    maximum: MAX_REMIND_BEFORE_MIN,
    example: 30,
    description: 'Minutes before startsAt to send an FCM reminder',
  })
  @ValidateIf(sentNonNull)
  @IsInt()
  @Min(1)
  @Max(MAX_REMIND_BEFORE_MIN)
  remindBeforeMin?: number | null;

  @ApiPropertyOptional({
    type: [String],
    format: 'uuid',
    maxItems: 50,
    default: [],
    description: 'Active room member IDs participating in this event',
  })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(50)
  @IsUUID(undefined, { each: true })
  participantMemberIds?: string[];
}

export class UpdateEventDto {
  @ApiPropertyOptional({ maxLength: 150 })
  @Transform(trim)
  @ValidateIf(sent)
  @IsString()
  @IsNotEmpty()
  @MaxLength(150)
  title?: string;

  @ApiPropertyOptional({ type: String, nullable: true, maxLength: 2000 })
  @Transform(trimToNull)
  @ValidateIf(sentNonNull)
  @IsString()
  @MaxLength(2000)
  description?: string | null;

  @ApiPropertyOptional({ type: String, nullable: true, maxLength: 150 })
  @Transform(trimToNull)
  @ValidateIf(sentNonNull)
  @IsString()
  @MaxLength(150)
  location?: string | null;

  @ApiPropertyOptional({ format: 'date-time' })
  @ValidateIf(sent)
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(ISO_DATE_TIME_OFFSET, {
    message: 'startsAt must be a date and time with an offset',
  })
  startsAt?: string;

  @ApiPropertyOptional({
    type: String,
    format: 'date-time',
    nullable: true,
    description: 'ISO 8601 end time with offset, or null to clear',
  })
  @ValidateIf(sentNonNull)
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(ISO_DATE_TIME_OFFSET, {
    message: 'endsAt must be a date and time with an offset',
  })
  endsAt?: string | null;

  @ApiPropertyOptional({
    type: Number,
    nullable: true,
    minimum: 1,
    maximum: MAX_REMIND_BEFORE_MIN,
    description: 'Positive reminder lead time in minutes, or null to disable',
  })
  @ValidateIf(sentNonNull)
  @IsInt()
  @Min(1)
  @Max(MAX_REMIND_BEFORE_MIN)
  remindBeforeMin?: number | null;

  @ApiPropertyOptional({
    type: [String],
    format: 'uuid',
    maxItems: 50,
    description: 'Replaces the participant list when provided',
  })
  @ValidateIf(sent)
  @IsArray()
  @ArrayMaxSize(50)
  @IsUUID(undefined, { each: true })
  participantMemberIds?: string[];
}

export class EventMemberDto {
  @ApiProperty({ format: 'uuid' }) memberId!: string;
  @ApiProperty({ format: 'uuid' }) userId!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class EventSummaryDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty() title!: string;
  @ApiProperty({ type: String, nullable: true }) description!: string | null;
  @ApiProperty({ type: String, nullable: true }) location!: string | null;
  @ApiProperty({ type: String, format: 'date-time' }) startsAt!: Date;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  endsAt!: Date | null;
  @ApiProperty({ type: Number, nullable: true })
  remindBeforeMin!: number | null;
  @ApiProperty({ type: EventMemberDto }) creator!: EventMemberDto;
  @ApiProperty() participantCount!: number;
  @ApiProperty() isJoined!: boolean;
  @ApiProperty() canManage!: boolean;
  @ApiProperty({ type: String, format: 'date-time' }) createdAt!: Date;
  @ApiProperty({ type: String, format: 'date-time' }) updatedAt!: Date;
}

export class EventDetailDto extends EventSummaryDto {
  @ApiProperty({ type: [EventMemberDto] }) participants!: EventMemberDto[];
}

export class ListEventsResponseDto {
  @ApiProperty({ example: '2026-12' }) month!: string;
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
  @ApiProperty({ type: [EventSummaryDto] }) items!: EventSummaryDto[];
}
