import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsBoolean,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  MaxLength,
} from 'class-validator';
import { leaveStatus } from '../../database/schema/enums.js';
import { LEAVE_BLOCKERS, type LeaveBlocker } from './leave.rules.js';

const LEAVE_STATUSES = leaveStatus.enumValues;
export type LeaveStatus = (typeof LEAVE_STATUSES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;

export class CreateLeaveRequestDto {
  @ApiPropertyOptional({
    format: 'uuid',
    description:
      'Room member who becomes the owner. Required from an owner who is not the last member, and not allowed from anyone else.',
  })
  @IsOptional()
  @IsUUID()
  successorMemberId?: string;

  @ApiPropertyOptional({ maxLength: 500 })
  @Transform(trim)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  note?: string;

  @ApiPropertyOptional({
    description:
      'Whether the landlord already gave the deposit back (F26). Only a reminder: it is stored with the request and never blocks it. Ignored when the caller has no paid deposit.',
  })
  @IsOptional()
  @IsBoolean()
  depositReturned?: boolean;
}

export class RejectLeaveRequestDto {
  @ApiProperty({ maxLength: 500, example: 'Bạn chưa trả chìa khóa phòng' })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(500)
  rejectReason!: string;
}

export class LeaveMemberDto {
  @ApiProperty({ format: 'uuid' }) memberId!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
}

export class LeaveRequestDto {
  @ApiProperty({ format: 'uuid' }) id!: string;
  @ApiProperty({ enum: LEAVE_STATUSES }) status!: LeaveStatus;
  @ApiProperty({ type: LeaveMemberDto }) member!: LeaveMemberDto;
  @ApiProperty({
    type: LeaveMemberDto,
    nullable: true,
    description:
      'Who becomes the owner when this is approved. Null unless the owner is leaving.',
  })
  successor!: LeaveMemberDto | null;
  @ApiProperty({
    type: LeaveMemberDto,
    nullable: true,
    description: 'Who has to review it now, or who did',
  })
  reviewer!: LeaveMemberDto | null;
  @ApiProperty({ type: String, nullable: true }) note!: string | null;
  @ApiProperty({
    description:
      'VND paid back from the shared fund. An estimate while pending: the approval recalculates it.',
  })
  fundRefund!: number;
  @ApiProperty({
    description: 'VND of deposit the member paid (F26), 0 when none',
  })
  paidDeposit!: number;
  @ApiProperty({
    type: Boolean,
    nullable: true,
    description:
      'Whether the member said the landlord gave the deposit back. Null when they did not answer.',
  })
  depositReturned!: boolean | null;
  @ApiProperty({ description: 'The last member is leaving' })
  willArchive!: boolean;
  @ApiProperty({
    enum: LEAVE_BLOCKERS,
    isArray: true,
    description: 'What still has to be sorted out before it can be approved',
  })
  blockers!: LeaveBlocker[];
  @ApiProperty() requestedAt!: Date;
  @ApiProperty({ type: Date, nullable: true }) resolvedAt!: Date | null;
  @ApiProperty({ type: String, nullable: true }) rejectReason!: string | null;
  @ApiProperty({ description: 'The caller may approve or reject it' })
  canReview!: boolean;
}

export class LeaveTransferDto {
  @ApiProperty({ type: LeaveMemberDto }) from!: LeaveMemberDto;
  @ApiProperty({ type: LeaveMemberDto }) to!: LeaveMemberDto;
  @ApiProperty({ description: 'VND' }) amount!: number;
}

export class LeaveLoanDto {
  @ApiProperty({ format: 'uuid' }) loanId!: string;
  @ApiProperty() assetName!: string;
  @ApiProperty({
    description: 'True when the caller holds it, false when they lent it out',
  })
  borrowed!: boolean;
  @ApiProperty({
    type: String,
    nullable: true,
    description: 'The other person; null for shared property',
  })
  otherName!: string | null;
}

export class SuccessorDto extends LeaveMemberDto {
  @ApiProperty() joinedAt!: Date;
  @ApiProperty({
    type: String,
    format: 'date',
    nullable: true,
    description: 'Last day of an approved absence that covers today',
  })
  awayUntil!: string | null;
}

export class LeavePreviewDto {
  @ApiProperty() isOwner!: boolean;
  @ApiProperty({ description: 'The caller is the last member' })
  willArchive!: boolean;
  @ApiProperty({
    description: 'The caller’s balance in VND, negative when they owe',
  })
  net!: number;
  @ApiProperty({
    description: 'The balance once every pending payment is confirmed',
  })
  expectedNet!: number;
  @ApiProperty({
    type: [LeaveTransferDto],
    description: 'Suggested transfers that involve the caller',
  })
  transfers!: LeaveTransferDto[];
  @ApiProperty() pendingPayments!: number;
  @ApiProperty() pendingContributions!: number;
  @ApiProperty({ type: [LeaveLoanDto] }) loans!: LeaveLoanDto[];
  @ApiProperty({
    type: [String],
    description: 'Assets the caller owns and takes along',
  })
  ownAssets!: string[];
  @ApiProperty({ description: 'Open chores that go to someone else' })
  openChores!: number;
  @ApiProperty({
    type: [String],
    description: 'Recurring charges the caller pays, which will be paused',
  })
  pausedCharges!: string[];
  @ApiProperty({
    description: 'The caller’s part of the shared fund in VND, if approved now',
  })
  fundRefund!: number;
  @ApiProperty({
    description:
      'VND of deposit the caller paid (F26), 0 when none. Ask whether the landlord gave it back.',
  })
  paidDeposit!: number;
  @ApiProperty({
    type: [SuccessorDto],
    description:
      'Who can become the owner, longest-staying first. Empty unless the caller is the owner.',
  })
  successors!: SuccessorDto[];
  @ApiProperty({
    enum: LEAVE_BLOCKERS,
    isArray: true,
    description: 'What still has to be sorted out before sending a request',
  })
  blockers!: LeaveBlocker[];
  @ApiProperty({
    type: LeaveRequestDto,
    nullable: true,
    description: 'The caller’s pending request, or their last rejected one',
  })
  request!: LeaveRequestDto | null;
}
