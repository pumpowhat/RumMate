import { ApiProperty, ApiPropertyOptional, PartialType } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsIn,
  IsISO8601,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  Matches,
  MaxLength,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import { chorePriority, choreStatus } from '../../database/schema/enums.js';

type ChorePriority = (typeof chorePriority.enumValues)[number];
type ChoreStatus = (typeof choreStatus.enumValues)[number];

export class ListChoresDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ format: 'uuid', description: 'Room membership ID' })
  @IsOptional()
  @IsUUID()
  assigneeId?: string;

  @ApiPropertyOptional({ enum: choreStatus.enumValues })
  @IsOptional()
  @IsIn(choreStatus.enumValues)
  status?: ChoreStatus;
}

export class CreateChoreDto {
  @ApiProperty({ maxLength: 120 })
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

  @ApiProperty({ format: 'date-time', example: '2026-12-14T20:00:00+07:00' })
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(/T\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?(?:Z|[+-]\d{2}:\d{2})$/)
  dueAt!: string;

  @ApiProperty({ enum: chorePriority.enumValues })
  @IsIn(chorePriority.enumValues)
  priority!: ChorePriority;

  @ApiPropertyOptional({ type: String, format: 'uuid', nullable: true })
  @IsOptional()
  @IsUUID()
  assigneeMemberId?: string | null;
}

export class UpdateChoreDto extends PartialType(CreateChoreDto, {
  skipNullProperties: false,
}) {}

export class ChoreAssigneeDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  name!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class ChoreDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: String, nullable: true })
  description!: string | null;

  @ApiProperty({ type: String, format: 'date-time' })
  dueAt!: Date;

  @ApiProperty({ enum: chorePriority.enumValues })
  priority!: ChorePriority;

  @ApiProperty({ enum: choreStatus.enumValues })
  status!: ChoreStatus;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  rotationId!: string | null;

  @ApiProperty({ type: ChoreAssigneeDto, nullable: true })
  assignee!: ChoreAssigneeDto | null;
}

export class ChorePageDto {
  @ApiProperty({ type: [ChoreDto] })
  items!: ChoreDto[];

  @ApiProperty({ type: String, nullable: true })
  nextCursor!: string | null;

  @ApiProperty({ format: 'uuid' })
  myMemberId!: string;

  @ApiProperty()
  canAssign!: boolean;
}
