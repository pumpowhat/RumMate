import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import {
  ArrayMaxSize,
  ArrayMinSize,
  ArrayUnique,
  IsArray,
  IsBoolean,
  IsISO8601,
  IsOptional,
  IsString,
  IsUUID,
  Matches,
  MaxLength,
} from 'class-validator';

export class CreatePollDto {
  @ApiProperty({ maxLength: 200 })
  @IsString()
  @Matches(/\S/)
  @MaxLength(200)
  question: string;

  @ApiProperty({ type: [String], minItems: 2, maxItems: 10 })
  @IsArray()
  @ArrayMinSize(2)
  @ArrayMaxSize(10)
  @IsString({ each: true })
  @Matches(/\S/, { each: true })
  @MaxLength(120, { each: true })
  options: string[];

  @ApiProperty()
  @IsBoolean()
  multiple: boolean;

  @ApiProperty({ format: 'date-time' })
  @IsISO8601({ strict: true, strictSeparator: true })
  @Matches(/T.*(?:Z|[+-]\d{2}:\d{2})$/)
  deadline: string;

  @ApiPropertyOptional()
  @IsOptional()
  @IsBoolean()
  postToChat?: boolean;
}

export class VoteDto {
  @ApiProperty({ type: [String], minItems: 1, maxItems: 10 })
  @IsArray()
  @ArrayMinSize(1)
  @ArrayMaxSize(10)
  @IsUUID(undefined, { each: true })
  @ArrayUnique((id: unknown) => String(id).toLowerCase())
  optionIds: string[];
}

export class PollSummaryDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty()
  question: string;

  @ApiProperty({ format: 'date-time', type: String })
  deadline: Date;

  @ApiProperty({ enum: ['OPEN', 'CLOSED'] })
  status: 'OPEN' | 'CLOSED';
}

class PollOptionDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty()
  label: string;

  @ApiProperty()
  votes: number;
}

export class PollDetailDto extends PollSummaryDto {
  @ApiProperty()
  multiple: boolean;

  @ApiProperty({ type: [PollOptionDto] })
  options: PollOptionDto[];

  @ApiProperty({ type: [String] })
  myOptionIds: string[];

  @ApiProperty()
  voterCount: number;

  @ApiProperty()
  memberCount: number;

  @ApiProperty()
  canClose: boolean;
}
