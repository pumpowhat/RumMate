import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsBoolean,
  IsInt,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  Max,
  MaxLength,
  Min,
} from 'class-validator';
import { MAX_EXPENSE_AMOUNT } from '../expenses/dto/preview-split.dto.js';

/** `CANCELLED` deposits belong to former members, who are not listed. */
export const DEPOSIT_STATUSES = ['UNPAID', 'PENDING', 'PAID'] as const;
export type DepositStatus = (typeof DEPOSIT_STATUSES)[number];

export class UpdateDepositSettingsDto {
  @ApiProperty({
    description:
      'Whole VND asked from each member who joins from now on; 0 asks for nothing',
    example: 1_500_000,
  })
  @IsInt()
  @Min(0)
  @Max(MAX_EXPENSE_AMOUNT)
  defaultAmount!: number;
}

export class SetMemberDepositDto {
  @ApiProperty({
    description: 'Whole VND; 0 means the member does not have to pay one',
    example: 1_500_000,
  })
  @IsInt()
  @Min(0)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiPropertyOptional({
    description:
      'The member already paid it, e.g. before the room used the app',
    default: false,
  })
  @IsOptional()
  @IsBoolean()
  paid?: boolean;
}

export class SubmitDepositDto {
  @ApiProperty({
    description:
      'The amount the member saw and transferred. A 409 means the owner changed it meanwhile.',
    example: 1_500_000,
  })
  @IsInt()
  @Min(1)
  @Max(MAX_EXPENSE_AMOUNT)
  amount!: number;

  @ApiProperty({
    format: 'uuid',
    description: 'Transfer screenshot from `POST /files` in this room',
  })
  @IsUUID()
  proofFileId!: string;
}

export class RejectDepositDto {
  @ApiProperty({ maxLength: 500, example: 'Mình chưa nhận được tiền' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @IsNotEmpty()
  @MaxLength(500)
  reason!: string;
}

export class MemberDepositDto {
  @ApiProperty({ format: 'uuid' }) memberId!: string;
  @ApiProperty() displayName!: string;
  @ApiProperty({ type: String, nullable: true }) avatarUrl!: string | null;
  @ApiProperty() isOwner!: boolean;
  @ApiProperty({ description: 'Whole VND, 0 when nothing is asked from them' })
  amount!: number;
  @ApiProperty({
    enum: DEPOSIT_STATUSES,
    nullable: true,
    description: 'Null when nothing is asked from them',
  })
  status!: DepositStatus | null;
  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  proofFileId!: string | null;
  @ApiProperty({
    type: String,
    nullable: true,
    description: 'Why the owner refused the last proof',
  })
  rejectReason!: string | null;
  @ApiProperty({ type: Date, nullable: true }) paidAt!: Date | null;
  @ApiProperty({ description: 'The caller may change the amount' })
  canEdit!: boolean;
  @ApiProperty({ description: 'The caller may confirm or reject the proof' })
  canReview!: boolean;
}

export class RoomDepositsDto {
  @ApiProperty({ description: 'Whole VND asked from each new member, or 0' })
  defaultAmount!: number;
  @ApiProperty({ format: 'uuid' }) myMemberId!: string;
  @ApiProperty({ description: 'The caller is the room owner' })
  canManage!: boolean;
  @ApiProperty({
    format: 'uuid',
    description: 'The owner, who receives the transfers',
  })
  ownerMemberId!: string;
  @ApiProperty({
    type: [MemberDepositDto],
    description: 'Every active member, the owner first',
  })
  members!: MemberDepositDto[];
}
