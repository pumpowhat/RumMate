import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { IsIn, IsOptional } from 'class-validator';
import {
  EXPENSE_CATEGORIES,
  type ExpenseCategory,
} from '../expenses/dto/expense.dto.js';
import { IsLocalDate } from '../stays/dto/stays.dto.js';
import { REPORT_PERIODS, type ReportPeriod } from './report-period.js';

export class ReportSummaryQueryDto {
  @ApiPropertyOptional({
    enum: REPORT_PERIODS,
    default: 'MONTH',
    description: 'Aggregation period; defaults to MONTH',
  })
  @IsOptional()
  @IsIn(REPORT_PERIODS)
  period?: ReportPeriod;

  @ApiPropertyOptional({
    format: 'date',
    example: '2026-12-29',
    description:
      'Any local date (Asia/Ho_Chi_Minh) inside the desired period; defaults to today',
  })
  @IsOptional()
  @IsLocalDate()
  date?: string;
}

export class ReportCategoryDto {
  @ApiProperty({ enum: EXPENSE_CATEGORIES })
  category!: ExpenseCategory;

  @ApiProperty({ type: 'integer', description: 'Whole VND', example: 5_020_000 })
  amount!: number;
}

export class ReportMemberDto {
  @ApiProperty({ format: 'uuid', description: 'Room membership ID' })
  memberId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;

  @ApiProperty({
    description:
      'False when the member has left or been removed from the room but still has expenses in this period',
  })
  active!: boolean;
}

export class ReportMemberSummaryDto {
  @ApiProperty({ type: ReportMemberDto })
  member!: ReportMemberDto;

  @ApiProperty({
    type: 'integer',
    description: 'Total paid up front by this member in the period (whole VND)',
    example: 2_350_000,
  })
  paid!: number;

  @ApiProperty({
    type: 'integer',
    description: 'Total split share owed by this member in the period (whole VND)',
    example: 1_930_000,
  })
  share!: number;
}

export class ReportTrendPointDto {
  @ApiProperty({ format: 'date', example: '2026-11-01' })
  from!: string;

  @ApiProperty({ format: 'date', example: '2026-11-30' })
  to!: string;

  @ApiProperty({ type: 'integer', description: 'Whole VND', example: 7_710_000 })
  total!: number;
}

export class ReportSummaryDto {
  @ApiProperty({ enum: REPORT_PERIODS })
  period!: ReportPeriod;

  @ApiProperty({ format: 'date', example: '2026-12-01' })
  from!: string;

  @ApiProperty({ format: 'date', example: '2026-12-31' })
  to!: string;

  @ApiProperty({ type: 'integer', description: 'Whole VND', example: 7_710_000 })
  total!: number;

  @ApiProperty({
    type: 'integer',
    description: 'Total of the immediately preceding period (whole VND)',
    example: 7_300_000,
  })
  previousTotal!: number;

  @ApiProperty({
    type: 'integer',
    nullable: true,
    description:
      'Rounded integer percentage delta vs previousTotal, or null when previousTotal is 0',
    example: 6,
  })
  changePercent!: number | null;

  @ApiProperty({
    type: [ReportCategoryDto],
    description: 'Categories with spending > 0 in the period, largest first',
  })
  byCategory!: ReportCategoryDto[];

  @ApiProperty({
    type: [ReportMemberSummaryDto],
    description:
      'Active members plus departed members with expenses in the period',
  })
  byMember!: ReportMemberSummaryDto[];

  @ApiProperty({
    type: [ReportTrendPointDto],
    description: '6 weeks, 6 months ending at the period, or 4 quarters of the year',
  })
  trend!: ReportTrendPointDto[];
}
