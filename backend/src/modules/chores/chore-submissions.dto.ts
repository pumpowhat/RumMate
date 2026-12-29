import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  MaxLength,
} from 'class-validator';
import { choreStatus, requestStatus } from '../../database/schema/enums.js';
import { ChoreAssigneeDto, ChoreDto } from './chores.dto.js';

export const SUBMISSION_STATUSES = requestStatus.enumValues;
export type SubmissionStatus = (typeof SUBMISSION_STATUSES)[number];
export type ChoreStatusValue = (typeof choreStatus.enumValues)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

const trimToUndefined = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || undefined : value;

export class CreateChoreSubmissionDto {
  @ApiProperty({
    format: 'uuid',
    description: 'Image file ID uploaded to this room via POST /files',
  })
  @IsUUID()
  photoFileId!: string;

  @ApiPropertyOptional({ maxLength: 1000 })
  @Transform(trimToUndefined)
  @IsOptional()
  @IsString()
  @MaxLength(1000)
  note?: string;
}

export class RedoChoreSubmissionDto {
  @ApiProperty({
    maxLength: 1000,
    example: 'Góc ban công vẫn còn lá khô, quét kỹ lại giúp mình nhé',
  })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(1000)
  reviewNote!: string;
}

export class ChoreSubmissionDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ format: 'uuid' }) choreId!: string;
  @ApiProperty({ enum: SUBMISSION_STATUSES }) status!: SubmissionStatus;
  @ApiProperty({ enum: choreStatus.enumValues }) choreStatus!: ChoreStatusValue;
  @ApiProperty({ format: 'uuid' }) photoFileId!: string;
  @ApiProperty() photoUrl!: string;
  @ApiProperty({ type: String, nullable: true }) note!: string | null;
  @ApiProperty({ type: String, nullable: true }) reviewNote!: string | null;
  @ApiProperty({ format: 'date-time' }) submittedAt!: string;
  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: string | null;
  @ApiProperty({ type: ChoreAssigneeDto }) submitter!: ChoreAssigneeDto;
  @ApiProperty({ type: ChoreAssigneeDto, nullable: true })
  reviewer!: ChoreAssigneeDto | null;
}

export class ChoreDetailDto extends ChoreDto {
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
  @ApiProperty() canAssign!: boolean;
  @ApiProperty() canEdit!: boolean;
  @ApiProperty() canSubmit!: boolean;
  @ApiProperty() canReview!: boolean;
  @ApiProperty({ type: ChoreSubmissionDto, nullable: true })
  latestSubmission!: ChoreSubmissionDto | null;
}

export class ChoreMemberStatDto {
  @ApiProperty({ type: ChoreAssigneeDto }) member!: ChoreAssigneeDto;
  @ApiProperty() approved!: number;
  @ApiProperty() onTime!: number;
  @ApiProperty({
    type: Number,
    nullable: true,
    description: 'On-time ratio in [0, 1], or null when approved is 0',
  })
  rate!: number | null;
}

export class ChoreStatsDto {
  @ApiProperty({ example: 30 }) windowDays!: number;
  @ApiProperty({ type: [ChoreMemberStatDto] }) items!: ChoreMemberStatDto[];
}
