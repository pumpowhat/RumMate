import { ApiProperty } from '@nestjs/swagger';

export class BalanceMemberDto {
  @ApiProperty({ format: 'uuid', description: 'Room membership ID' })
  memberId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class MemberBalanceDto extends BalanceMemberDto {
  @ApiProperty({
    description:
      'Whole VND. Positive: the room owes this member; negative: they owe the room',
    example: -120_000,
  })
  net!: number;

  @ApiProperty({
    description:
      'False for a member who has left or was removed but still has a balance',
  })
  active!: boolean;
}

export class BalancesDto {
  @ApiProperty({ format: 'uuid', description: 'The caller’s membership ID' })
  myMemberId!: string;

  @ApiProperty({ description: 'The caller’s net balance, whole VND' })
  myNet!: number;

  @ApiProperty({
    type: [MemberBalanceDto],
    description:
      'Active members in the order they joined, then former members whose balance is not zero',
  })
  items!: MemberBalanceDto[];
}

export class TransferDto {
  @ApiProperty({ type: BalanceMemberDto })
  from!: BalanceMemberDto;

  @ApiProperty({ type: BalanceMemberDto })
  to!: BalanceMemberDto;

  @ApiProperty({ description: 'Whole VND, greater than 0', example: 150_000 })
  amount!: number;
}

export class SettleUpDto {
  @ApiProperty({
    type: [TransferDto],
    description:
      'Fewest transfers that zero every balance (greedy, at most n − 1), largest first',
  })
  transfers!: TransferDto[];
}

export const BALANCE_ENTRY_KINDS = ['EXPENSE', 'PAYMENT'] as const;
export type BalanceEntryKind = (typeof BALANCE_ENTRY_KINDS)[number];

export class BalanceEntryDto {
  @ApiProperty({ enum: BALANCE_ENTRY_KINDS })
  kind!: BalanceEntryKind;

  @ApiProperty({ format: 'uuid', description: 'Expense or payment ID' })
  id!: string;

  @ApiProperty({
    description:
      'Expense title, or for a payment the other member’s display name',
  })
  title!: string;

  @ApiProperty({
    format: 'date',
    description: 'Expense date, or the local day the payment was confirmed',
  })
  date!: string;

  @ApiProperty({
    description:
      'How this entry moved the member’s balance, whole VND: what they paid minus their share, ' +
      '+amount for a payment they sent, −amount for one they received',
    example: 337_500,
  })
  effect!: number;

  @ApiProperty({
    description: 'The whole expense or payment amount, whole VND',
  })
  amount!: number;

  @ApiProperty({
    description: 'For an expense: whether this member paid it',
  })
  paidByMember!: boolean;
}

export class SettlementBalanceDto {
  @ApiProperty({ format: 'uuid' })
  memberId!: string;

  @ApiProperty()
  net!: number;
}

export class SettlementTransferDto {
  @ApiProperty({ format: 'uuid' })
  fromMemberId!: string;

  @ApiProperty({ format: 'uuid' })
  toMemberId!: string;

  @ApiProperty()
  amount!: number;
}

export class SettlementDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ enum: ['PERIOD', 'LEAVE'] })
  kind!: 'PERIOD' | 'LEAVE';

  @ApiProperty({ type: String, format: 'date', nullable: true })
  periodStart!: string | null;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  periodEnd!: string | null;

  @ApiProperty({ type: [SettlementBalanceDto] })
  balances!: SettlementBalanceDto[];

  @ApiProperty({ type: [SettlementTransferDto] })
  transfers!: SettlementTransferDto[];

  @ApiProperty()
  createdAt!: Date;
}
