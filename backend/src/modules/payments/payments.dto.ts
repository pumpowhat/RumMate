import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform, Type } from 'class-transformer';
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
import {
  paymentRejectReason,
  paymentStatus,
} from '../../database/schema/enums.js';
import { MAX_EXPENSE_AMOUNT } from '../expenses/dto/preview-split.dto.js';
import { VIETQR_BANKS } from './vietqr.js';

export const PAYMENT_STATUSES = paymentStatus.enumValues;
export type PaymentStatus = (typeof PAYMENT_STATUSES)[number];
export const REJECT_REASONS = paymentRejectReason.enumValues;
export type RejectReason = (typeof REJECT_REASONS)[number];
export const PAYMENT_BOXES = ['inbox', 'sent', 'all'] as const;
export type PaymentBox = (typeof PAYMENT_BOXES)[number];

const trim = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() : value;
const trimToNull = ({ value }: { value: unknown }) =>
  typeof value === 'string' ? value.trim() || null : value;

export class CreatePaymentDto {
  @ApiProperty({ format: 'uuid', description: 'Receiving room member' })
  @IsUUID()
  toMemberId!: string;

  @ApiProperty({ description: 'Whole VND', example: 150_000 })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiProperty({
    format: 'uuid',
    description: 'Transfer screenshot uploaded to this room via POST /files',
  })
  @IsUUID()
  proofFileId!: string;

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'The expense this pays back; the receiver must be its payer',
  })
  @IsOptional()
  @IsUUID()
  expenseId?: string;

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'A rejected payment of the caller that this one resends',
  })
  @IsOptional()
  @IsUUID()
  resendOfPaymentId?: string;

  @ApiPropertyOptional({ type: String, maxLength: 500, nullable: true })
  @Transform(trimToNull)
  @IsOptional()
  @IsString()
  @MaxLength(500)
  note?: string | null;
}

export class RejectPaymentDto {
  @ApiProperty({ enum: REJECT_REASONS })
  @IsIn(REJECT_REASONS)
  reason!: RejectReason;

  @ApiPropertyOptional({
    type: String,
    maxLength: 500,
    nullable: true,
    description: 'Required when reason is OTHER',
  })
  @Transform(trimToNull)
  @ValidateIf(
    (dto: RejectPaymentDto, value) => dto.reason === 'OTHER' || value != null,
  )
  @IsString()
  @IsNotEmpty({ message: 'note is required when reason is OTHER' })
  @MaxLength(500)
  note?: string | null;
}

export class ListPaymentsDto extends CursorPageQueryDto {
  @ApiPropertyOptional({
    enum: PAYMENT_BOXES,
    default: 'all',
    description:
      'inbox: sent to me; sent: sent by me; all: every payment of the room',
  })
  @IsOptional()
  @IsIn(PAYMENT_BOXES)
  box: PaymentBox = 'all';

  @ApiPropertyOptional({ enum: PAYMENT_STATUSES })
  @IsOptional()
  @IsIn(PAYMENT_STATUSES)
  status?: PaymentStatus;
}

export class VietQrQueryDto {
  @ApiPropertyOptional({
    description: 'Whole VND; left out for a QR the payer fills in',
  })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount?: number;
}

export class BankAccountInputDto {
  @ApiProperty({
    example: '970436',
    description: 'NAPAS BIN from GET /banks',
  })
  @IsIn(VIETQR_BANKS.map((bank) => bank.bin), {
    message: 'bankBin must be a bank from GET /banks',
  })
  bankBin!: string;

  @ApiProperty({ example: '0123456789' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.replace(/\s+/g, '') : value,
  )
  @IsString()
  @Matches(/^[0-9A-Za-z]{4,19}$/, {
    message: 'accountNumber must be 4 to 19 letters or digits',
  })
  accountNumber!: string;

  @ApiProperty({ example: 'NGUYEN VAN AN', maxLength: 70 })
  @Transform(trim)
  @IsString()
  @IsNotEmpty()
  @MaxLength(70)
  accountName!: string;
}

export class BankDto {
  @ApiProperty({ example: '970436' })
  bin!: string;

  @ApiProperty({ example: 'VCB' })
  code!: string;

  @ApiProperty({ example: 'Vietcombank' })
  name!: string;
}

export class BankAccountDto {
  @ApiProperty()
  bankBin!: string;

  @ApiProperty()
  bankName!: string;

  @ApiProperty()
  accountNumber!: string;

  @ApiProperty()
  accountName!: string;
}

export class MyBankAccountDto {
  @ApiProperty({ type: BankAccountDto, nullable: true })
  account!: BankAccountDto | null;
}

export class PayeeBankAccountDto extends BankAccountDto {
  @ApiProperty({
    example: 'RM Binh',
    description: 'Transfer message the VietQR carries, to copy when typing',
  })
  transferMessage!: string;
}

export class PaymentMemberDto {
  @ApiProperty({ format: 'uuid' })
  memberId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class PaymentDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  roomId!: string;

  @ApiProperty({ type: PaymentMemberDto })
  from!: PaymentMemberDto;

  @ApiProperty({ type: PaymentMemberDto })
  to!: PaymentMemberDto;

  @ApiProperty({ type: 'integer' })
  amount!: number;

  @ApiProperty({ enum: PAYMENT_STATUSES })
  status!: PaymentStatus;

  @ApiProperty({ format: 'uuid' })
  proofFileId!: string;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  expenseId!: string | null;

  @ApiProperty({ type: String, nullable: true })
  note!: string | null;

  @ApiProperty({ enum: REJECT_REASONS, nullable: true })
  rejectReason!: RejectReason | null;

  @ApiProperty({ type: String, nullable: true })
  rejectNote!: string | null;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  resendOfPaymentId!: string | null;

  @ApiProperty({
    enum: ['SENT', 'RECEIVED', 'OTHER'],
    description: 'Whether I sent it, received it, or neither',
  })
  direction!: 'SENT' | 'RECEIVED' | 'OTHER';

  @ApiProperty({ description: 'I received it and it is still pending' })
  canRespond!: boolean;

  @ApiProperty({ description: 'I sent it and it is still pending' })
  canCancel!: boolean;

  @ApiProperty({
    description: 'I sent it, it was rejected and I have not resent it yet',
  })
  canResend!: boolean;

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: Date;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  resolvedAt!: Date | null;
}

export class PaymentPageDto {
  @ApiProperty({ type: [PaymentDto] })
  items!: PaymentDto[];

  @ApiProperty({ type: String, nullable: true })
  nextCursor!: string | null;

  @ApiProperty({ format: 'uuid' })
  myMemberId!: string;

  @ApiProperty({
    type: 'integer',
    description: 'Payments waiting for my confirmation',
  })
  pendingForMe!: number;
}
