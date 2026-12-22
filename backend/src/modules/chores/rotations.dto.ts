import { ApiProperty, ApiPropertyOptional, PartialType } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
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
} from 'class-validator';
import { chorePriority } from '../../database/schema/enums.js';
import { ChoreAssigneeDto } from './chores.dto.js';

export type RotationPriority = (typeof chorePriority.enumValues)[number];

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

  @ApiProperty({ minimum: 1, maximum: 7, description: '1 = Monday .. 7 = Sunday' })
  @IsInt()
  @Min(1)
  @Max(7)
  dueWeekday!: number;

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
  @IsOptional()
  @IsBoolean()
  enabled?: boolean;
}

export class RosterQueryDto {
  @ApiPropertyOptional({ default: 4, minimum: 1, maximum: 12 })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(12)
  weeks = 4;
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

  @ApiProperty({ minimum: 1, maximum: 7 })
  dueWeekday!: number;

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
  @ApiProperty({ format: 'date', example: '2026-12-21' })
  periodStart!: string;

  @ApiProperty({ format: 'uuid' })
  rotationId!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: ChoreAssigneeDto, nullable: true })
  assignee!: ChoreAssigneeDto | null;

  @ApiProperty({ type: String, format: 'date-time' })
  dueAt!: Date;

  @ApiProperty()
  projected!: boolean;
}
