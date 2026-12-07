import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsIn,
  IsInt,
  IsNotEmpty,
  IsString,
  Max,
  Min,
  ValidateIf,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import { joinSource, requestStatus } from '../../database/schema/enums.js';

const MAX_POSTGRES_INTEGER = 2_147_483_647;
type JoinSource = (typeof joinSource.enumValues)[number];
type RequestStatus = (typeof requestStatus.enumValues)[number];

export class CreateInviteDto {
  @ApiPropertyOptional({
    type: 'integer',
    minimum: 1,
    maximum: MAX_POSTGRES_INTEGER,
    description:
      'Omit for unlimited uses. Every new join request uses one, even if it is later rejected or expires; a retry that returns the pending request does not.',
  })
  @ValidateIf((_dto, value: unknown) => value !== undefined)
  @IsInt()
  @Min(1)
  @Max(MAX_POSTGRES_INTEGER)
  maxUses?: number;
}

export class SubmitJoinRequestDto {
  @ApiProperty({ enum: joinSource.enumValues, enumName: 'JoinSource' })
  @IsIn(joinSource.enumValues)
  source!: JoinSource;
}

export class RejectJoinRequestDto {
  @ApiProperty({ example: 'This invitation was sent to someone else.' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @IsNotEmpty()
  reason!: string;
}

export class ListJoinRequestsQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: ['PENDING'], default: 'PENDING' })
  @ValidateIf((_dto, value: unknown) => value !== undefined)
  @IsIn(['PENDING'])
  status?: 'PENDING';
}

export class InviteResponseDto {
  @ApiProperty({ example: 'RUM-ABCD-EFGH-JKMN' })
  code!: string;

  @ApiProperty({ type: String, format: 'date-time' })
  expiresAt!: Date;

  @ApiProperty({
    type: 'integer',
    minimum: 1,
    nullable: true,
    description:
      'Null for unlimited. Counts every join request made with this code, rejected and expired ones included.',
  })
  maxUses!: number | null;

  @ApiProperty({ example: 'roommate://join?code=RUM-ABCD-EFGH-JKMN' })
  link!: string;
}

export class JoinRequestResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  roomId!: string;

  @ApiProperty({ format: 'uuid' })
  userId!: string;

  @ApiProperty({ enum: joinSource.enumValues, enumName: 'JoinSource' })
  source!: JoinSource;

  @ApiProperty({ enum: requestStatus.enumValues, enumName: 'RequestStatus' })
  status!: RequestStatus;

  @ApiProperty({ type: String, format: 'date-time' })
  requestedAt!: Date;

  @ApiProperty({ type: String, format: 'date-time' })
  expiresAt!: Date;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: Date | null;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  reviewedByMemberId!: string | null;

  @ApiProperty({ type: String, nullable: true })
  rejectReason!: string | null;
}

class ApplicantDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ format: 'email' })
  email!: string;
}

export class PendingJoinRequestDto extends JoinRequestResponseDto {
  @ApiProperty({ type: ApplicantDto })
  applicant!: ApplicantDto;
}
