import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsIn,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  Matches,
  MaxLength,
  ValidateBy,
  ValidateIf,
  type ValidationOptions,
} from 'class-validator';
import { CursorPageQueryDto } from '../../../common/dto/cursor-page.dto.js';
import {
  absenceReason,
  requestStatus,
} from '../../../database/schema/enums.js';
import { MemberProfileResponseDto } from '../../members/members.dto.js';
import { isLocalDate } from '../stay-days.js';

export const ABSENCE_REASONS = absenceReason.enumValues;
export const REQUEST_STATUSES = requestStatus.enumValues;
export type AbsenceReason = (typeof ABSENCE_REASONS)[number];
export type RequestStatus = (typeof REQUEST_STATUSES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;
/** Trims a string and treats an empty one as no value. */
const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

/** A real calendar date written as `YYYY-MM-DD` (local, Asia/Ho_Chi_Minh). */
export function IsLocalDate(options?: ValidationOptions) {
  return ValidateBy(
    {
      name: 'isLocalDate',
      validator: {
        validate: (value) => isLocalDate(value),
        defaultMessage: (args) =>
          `${args?.property ?? 'value'} must be a date like 2026-11-20`,
      },
    },
    options,
  );
}

export class CreateAbsenceDto {
  @ApiProperty({ format: 'date', example: '2026-11-20' })
  @IsLocalDate()
  startDate!: string;

  @ApiProperty({
    format: 'date',
    example: '2026-11-22',
    description: 'Last day away, inclusive',
  })
  @IsLocalDate()
  endDate!: string;

  @ApiProperty({ enum: ABSENCE_REASONS, example: 'HOMETOWN' })
  @IsIn(ABSENCE_REASONS)
  reason!: AbsenceReason;

  @ApiPropertyOptional({
    maxLength: 500,
    description: 'Required when reason is OTHER',
    example: 'Về quê ăn cưới',
  })
  @Transform(trimToNull)
  @ValidateIf(
    (dto: CreateAbsenceDto) => dto.reason === 'OTHER' || dto.note != null,
  )
  @IsString()
  @IsNotEmpty({ message: 'note is required when reason is OTHER' })
  @MaxLength(500)
  note?: string | null;
}

export class UpdateMoveInDto {
  @ApiProperty({
    type: String,
    format: 'date',
    nullable: true,
    example: '2026-11-01',
    description:
      'First day living in the room. null falls back to the local join date.',
  })
  @ValidateIf((dto: UpdateMoveInDto) => dto.moveInOn !== null)
  @IsLocalDate()
  moveInOn!: string | null;
}

export class MoveInResponseDto {
  @ApiProperty({ format: 'uuid', description: 'Room membership ID' })
  memberId!: string;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  moveInOn!: string | null;

  @ApiProperty({
    format: 'date',
    description: 'Move-in date, or the local join date when it is not set',
  })
  stayStart!: string;
}

export class RejectAbsenceDto {
  @ApiProperty({ maxLength: 500, example: 'Tuần đó tới lượt bạn trực' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(500)
  rejectReason!: string;
}

export class ListAbsencesQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: REQUEST_STATUSES })
  @IsOptional()
  @IsIn(REQUEST_STATUSES)
  status?: RequestStatus;

  @ApiPropertyOptional({ format: 'uuid', description: 'Room member ID' })
  @IsOptional()
  @IsUUID()
  memberId?: string;
}

export class StayCalendarQueryDto {
  @ApiPropertyOptional({
    example: '2026-11',
    description: 'Defaults to the current month in Asia/Ho_Chi_Minh',
  })
  @IsOptional()
  @Matches(/^\d{4}-(0[1-9]|1[0-2])$/, {
    message: 'month must look like 2026-11',
  })
  month?: string;
}

export class AbsenceResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ type: MemberProfileResponseDto })
  member!: MemberProfileResponseDto;

  @ApiProperty({ format: 'date' })
  startDate!: string;

  @ApiProperty({ format: 'date' })
  endDate!: string;

  @ApiProperty({ enum: ABSENCE_REASONS })
  reason!: AbsenceReason;

  @ApiProperty({ type: String, nullable: true })
  note!: string | null;

  @ApiProperty({ enum: REQUEST_STATUSES })
  status!: RequestStatus;

  @ApiProperty({ type: String, format: 'date-time' })
  requestedAt!: Date;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  reviewedByMemberId!: string | null;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: Date | null;

  @ApiProperty({ type: String, nullable: true })
  rejectReason!: string | null;
}

export class AbsenceChoreDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: String, format: 'date-time' })
  dueAt!: Date;
}

export class CreatedAbsenceDto extends AbsenceResponseDto {
  @ApiProperty({
    type: [AbsenceChoreDto],
    description:
      'Your unfinished chores due while you are away. They stay yours until you swap them.',
  })
  choreConflicts!: AbsenceChoreDto[];
}

export class CalendarAbsenceDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'date' })
  startDate!: string;

  @ApiProperty({ format: 'date' })
  endDate!: string;

  @ApiProperty({ enum: ABSENCE_REASONS })
  reason!: AbsenceReason;

  @ApiProperty({ enum: ['PENDING', 'APPROVED'] })
  status!: 'PENDING' | 'APPROVED';
}

export class MemberStayDto {
  @ApiProperty({ type: MemberProfileResponseDto })
  member!: MemberProfileResponseDto;

  @ApiProperty({
    format: 'date',
    description: 'Move-in date, or the local join date when it is not set',
  })
  stayStart!: string;

  @ApiProperty({
    type: 'integer',
    description: 'Days present in the month, minus approved absences',
    example: 20,
  })
  presentDays!: number;

  @ApiProperty({
    type: [CalendarAbsenceDto],
    description: 'Pending and approved absences that overlap the month',
  })
  absences!: CalendarAbsenceDto[];
}

export class StayCalendarResponseDto {
  @ApiProperty({ example: '2026-11' })
  month!: string;

  @ApiProperty({ format: 'date', example: '2026-11-01' })
  from!: string;

  @ApiProperty({ format: 'date', example: '2026-11-30' })
  to!: string;

  @ApiProperty({ type: [MemberStayDto] })
  members!: MemberStayDto[];
}
