import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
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
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import { fundTxnKind, paymentStatus } from '../../database/schema/enums.js';
import { MAX_EXPENSE_AMOUNT } from '../expenses/dto/preview-split.dto.js';
import {
  CONTRIBUTION_STATUSES,
  type ContributionStatus,
} from './fund.rules.js';

export const FUND_TXN_KINDS = fundTxnKind.enumValues;
export type FundTxnKind = (typeof FUND_TXN_KINDS)[number];
export const FUND_TXN_STATUSES = paymentStatus.enumValues;
export type FundTxnStatus = (typeof FUND_TXN_STATUSES)[number];
/** Refunds are only written by a leave approval (F6). */
export const RECORDABLE_KINDS = ['CONTRIBUTE', 'SPEND'] as const;

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;
const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

export class FundQueryDto {
  @ApiPropertyOptional({
    example: '2026-12',
    description: 'Defaults to the current month in Asia/Ho_Chi_Minh',
  })
  @IsOptional()
  @Matches(MONTH, { message: 'month must look like 2026-12' })
  month?: string;
}

export class UpdateFundDto {
  @ApiProperty({
    description: 'Whole VND per member per month; 0 means no target',
    example: 100_000,
  })
  @IsInt()
  @Min(0)
  @Max(MAX_EXPENSE_AMOUNT)
  monthlyContribution!: number;
}

export class CreateFundTransactionDto {
  @ApiProperty({ enum: RECORDABLE_KINDS })
  @IsIn(RECORDABLE_KINDS)
  kind!: (typeof RECORDABLE_KINDS)[number];

  @ApiProperty({ description: 'Whole VND', example: 100_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiPropertyOptional({
    format: 'uuid',
    description:
      'Who contributed or spent the money. Defaults to the caller; someone else needs `fund.manage`.',
  })
  @IsOptional()
  @IsUUID()
  memberId?: string;

  @ApiPropertyOptional({
    example: '2026-12',
    description:
      'CONTRIBUTE only: the month it counts toward, by default the current one',
  })
  @ValidateIf(
    (dto: CreateFundTransactionDto, value) =>
      dto.kind === 'CONTRIBUTE' && value != null,
  )
  @Matches(MONTH, { message: 'periodMonth must look like 2026-12' })
  periodMonth?: string;

  @ApiPropertyOptional({
    type: String,
    maxLength: 500,
    nullable: true,
    description: 'Required for SPEND',
  })
  @Transform(trimToNull)
  @ValidateIf(
    (dto: CreateFundTransactionDto, value) =>
      dto.kind === 'SPEND' || value != null,
  )
  @IsString()
  @IsNotEmpty({ message: 'reason is required when spending' })
  @MaxLength(500)
  reason?: string | null;

  @ApiPropertyOptional({
    format: 'uuid',
    description:
      'Room file from POST /files: the receipt (required for SPEND) or a transfer screenshot',
  })
  @ValidateIf(
    (dto: CreateFundTransactionDto, value) =>
      dto.kind === 'SPEND' || value != null,
  )
  @IsUUID()
  fileId?: string;
}

export class ListFundTransactionsDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ enum: FUND_TXN_KINDS })
  @IsOptional()
  @IsIn(FUND_TXN_KINDS)
  kind?: FundTxnKind;

  @ApiPropertyOptional({ enum: FUND_TXN_STATUSES })
  @IsOptional()
  @IsIn(FUND_TXN_STATUSES)
  status?: FundTxnStatus;
}

export class FundMemberDto {
  @ApiProperty({ format: 'uuid' })
  memberId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class FundContributorDto extends FundMemberDto {
  @ApiProperty({ description: 'Holds `fund.manage` (the owner always does)' })
  managesFund!: boolean;

  @ApiProperty({
    type: 'integer',
    description: 'Confirmed contributions of the month',
  })
  contributed!: number;

  @ApiProperty({
    type: 'integer',
    description: 'Contributions of the month waiting for confirmation',
  })
  pending!: number;

  @ApiProperty({ enum: CONTRIBUTION_STATUSES })
  status!: ContributionStatus;
}

export class FundDto {
  @ApiProperty({ type: 'integer' })
  balance!: number;

  @ApiProperty({ type: 'integer', description: 'VND per member per month' })
  monthlyContribution!: number;

  @ApiProperty({ example: '2026-12' })
  month!: string;

  @ApiProperty({
    type: [FundContributorDto],
    description: 'Active members, owner first',
  })
  members!: FundContributorDto[];

  @ApiProperty({ format: 'uuid' })
  myMemberId!: string;

  @ApiProperty({
    type: 'integer',
    description: 'Contributions of any month waiting for confirmation',
  })
  pendingCount!: number;

  @ApiProperty({
    description: 'I can spend, record directly and set the target',
  })
  canManage!: boolean;

  @ApiProperty({ description: 'I can confirm contributions of others' })
  canApprove!: boolean;
}

export class FundTransactionDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ enum: FUND_TXN_KINDS })
  kind!: FundTxnKind;

  @ApiProperty({ enum: FUND_TXN_STATUSES })
  status!: FundTxnStatus;

  @ApiProperty({
    type: 'integer',
    description: 'Always positive; `kind` gives the direction',
  })
  amount!: number;

  @ApiProperty({
    type: String,
    nullable: true,
    example: '2026-12',
    description: 'CONTRIBUTE only',
  })
  periodMonth!: string | null;

  @ApiProperty({ type: String, nullable: true })
  reason!: string | null;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  fileId!: string | null;

  @ApiProperty({
    type: FundMemberDto,
    description: 'Contributor, spender or refund recipient',
  })
  member!: FundMemberDto;

  @ApiProperty({ type: FundMemberDto })
  recordedBy!: FundMemberDto;

  @ApiProperty({
    type: FundMemberDto,
    nullable: true,
    description: 'Who confirmed, rejected or cancelled it',
  })
  resolvedBy!: FundMemberDto | null;

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: Date;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: Date | null;

  @ApiProperty({ description: 'I can confirm or reject it' })
  canReview!: boolean;

  @ApiProperty({ description: 'It is mine and still pending' })
  canCancel!: boolean;
}
