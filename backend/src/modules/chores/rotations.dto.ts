import { ApiProperty, ApiPropertyOptional, PartialType } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayMinSize,
  ArrayUnique,
  IsArray,
  IsBoolean,
  IsIn,
  IsInt,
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
import {
  choreCadence,
  chorePriority,
  choreStatus,
} from '../../database/schema/enums.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';
import { ChoreAssigneeDto } from './chores.dto.js';

export type RotationPriority = (typeof chorePriority.enumValues)[number];
export type RotationCadence = (typeof choreCadence.enumValues)[number];

export class CreateRotationDto {
  @ApiProperty({ maxLength: 120, example: 'Đổ rác' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @IsNotEmpty()
  @MaxLength(120)
  title!: string;

  @ApiPropertyOptional({ type: String, nullable: true, maxLength: 2000 })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() || null : value,
  )
  @IsOptional()
  @IsString()
  @MaxLength(2000)
  description?: string | null;

  @ApiProperty({ enum: chorePriority.enumValues, example: 'NORMAL' })
  @IsIn(chorePriority.enumValues)
  priority!: RotationPriority;

  @ApiProperty({ enum: choreCadence.enumValues, example: 'WEEKLY' })
  @IsIn(choreCadence.enumValues)
  cadence!: RotationCadence;

  @ApiProperty({
    minimum: 1,
    maximum: 30,
    description: 'A turn every `interval` days, weeks or months',
  })
  @IsInt()
  @Min(1)
  @Max(30)
  interval!: number;

  @ApiProperty({
    format: 'date',
    example: '2026-12-24',
    description: 'Day of the first turn; later turns are counted from it',
  })
  @IsLocalDate()
  startDate!: string;

  @ApiProperty({ example: '20:00', description: 'HH:mm in Asia/Ho_Chi_Minh' })
  @IsString()
  @Matches(/^([01]\d|2[0-3]):[0-5]\d$/, {
    message: 'dueTime must be in HH:mm format',
  })
  dueTime!: string;

  @ApiProperty({
    type: [String],
    format: 'uuid',
    description: 'Ordered active room membership IDs',
  })
  @Transform(({ value }: { value: unknown }) =>
    Array.isArray(value)
      ? value.map((item) =>
          typeof item === 'string' ? item.trim().toLowerCase() : item,
        )
      : value,
  )
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(100)
  @ArrayUnique()
  @IsUUID('all', { each: true })
  memberIds!: string[];
}

export class UpdateRotationDto extends PartialType(CreateRotationDto, {
  skipNullProperties: false,
}) {
  @ApiPropertyOptional()
  @ValidateIf((_, value) => value !== undefined)
  @IsBoolean()
  enabled?: boolean;
}

export class RotationMemberDto extends ChoreAssigneeDto {
  @ApiProperty({ minimum: 1 })
  position!: number;
}

export class RotationDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: String, nullable: true })
  description!: string | null;

  @ApiProperty({ enum: chorePriority.enumValues })
  priority!: RotationPriority;

  @ApiProperty({ enum: choreCadence.enumValues })
  cadence!: RotationCadence;

  @ApiProperty({ minimum: 1, maximum: 30 })
  interval!: number;

  @ApiProperty({ format: 'date', example: '2026-12-24' })
  startDate!: string;

  @ApiProperty({ example: '20:00' })
  dueTime!: string;

  @ApiProperty()
  enabled!: boolean;

  @ApiProperty({ type: [RotationMemberDto] })
  members!: RotationMemberDto[];
}

export class RotationListDto {
  @ApiProperty({ type: [RotationDto] })
  items!: RotationDto[];

  @ApiProperty()
  canAssign!: boolean;
}

export class RosterEntryDto {
  @ApiProperty({ format: 'uuid' })
  choreId!: string;

  @ApiProperty({ format: 'uuid' })
  rotationId!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: String, format: 'date-time' })
  dueAt!: Date;

  @ApiProperty({ enum: choreStatus.enumValues })
  status!: (typeof choreStatus.enumValues)[number];

  @ApiProperty({ type: ChoreAssigneeDto, nullable: true })
  assignee!: ChoreAssigneeDto | null;
}
