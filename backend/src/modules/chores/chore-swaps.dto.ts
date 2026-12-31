import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import { IsOptional, IsString, IsUUID, MaxLength } from 'class-validator';
import { choreStatus, requestStatus } from '../../database/schema/enums.js';
import { ChoreAssigneeDto, ChoreDto } from './chores.dto.js';

type ChoreStatus = (typeof choreStatus.enumValues)[number];
type RequestStatus = (typeof requestStatus.enumValues)[number];

export class CreateChoreSwapDto {
  @ApiProperty({ format: 'uuid', description: 'A chore of the caller' })
  @IsUUID()
  offeredChoreId!: string;

  @ApiProperty({ format: 'uuid', description: 'A chore of another member' })
  @IsUUID()
  requestedChoreId!: string;

  @ApiPropertyOptional({ type: String, nullable: true, maxLength: 500 })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() || null : value,
  )
  @IsOptional()
  @IsString()
  @MaxLength(500)
  message?: string | null;
}

export class SwapChoreDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  title!: string;

  @ApiProperty({ type: String, format: 'date-time' })
  dueAt!: Date;

  @ApiProperty({ enum: choreStatus.enumValues })
  status!: ChoreStatus;
}

export class ChoreSwapDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ enum: requestStatus.enumValues })
  status!: RequestStatus;

  @ApiProperty({ type: String, nullable: true })
  message!: string | null;

  @ApiProperty({ type: ChoreAssigneeDto })
  requester!: ChoreAssigneeDto;

  @ApiProperty({ type: ChoreAssigneeDto })
  recipient!: ChoreAssigneeDto;

  @ApiProperty({ type: SwapChoreDto, description: 'The requester gives this' })
  offered!: SwapChoreDto;

  @ApiProperty({ type: SwapChoreDto, description: 'The requester takes this' })
  requested!: SwapChoreDto;

  @ApiProperty({ type: String, format: 'date-time' })
  requestedAt!: Date;

  @ApiProperty({ type: String, format: 'date-time' })
  expiresAt!: Date;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: Date | null;

  @ApiProperty({ description: 'The caller can approve or reject it' })
  canReview!: boolean;

  @ApiProperty({ description: 'The caller can withdraw it' })
  canCancel!: boolean;
}

export class ChoreSwapListDto {
  @ApiProperty({ type: [ChoreSwapDto] })
  items!: ChoreSwapDto[];

  @ApiProperty({ format: 'uuid' })
  myMemberId!: string;
}

export class SwapOptionsDto {
  @ApiProperty({ type: [ChoreDto], description: 'What the caller can offer' })
  mine!: ChoreDto[];

  @ApiProperty({ type: [ChoreDto], description: 'What the caller can ask for' })
  others!: ChoreDto[];
}
