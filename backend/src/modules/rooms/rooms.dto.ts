import { ApiProperty, ApiPropertyOptional, PartialType } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsInt,
  IsNotEmpty,
  IsOptional,
  IsString,
  Max,
  Min,
} from 'class-validator';

const MAX_POSTGRES_INTEGER = 2_147_483_647;

export class CreateRoomDto {
  @ApiProperty({ example: 'Room 302' })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @IsNotEmpty()
  name!: string;

  @ApiPropertyOptional({ type: String, nullable: true })
  @IsOptional()
  @IsString()
  address?: string | null;

  @ApiProperty({ minimum: 1, maximum: MAX_POSTGRES_INTEGER, example: 5 })
  @IsInt()
  @Min(1)
  @Max(MAX_POSTGRES_INTEGER)
  maxMembers!: number;
}

export class UpdateRoomDto extends PartialType(CreateRoomDto, {
  skipNullProperties: false,
}) {}
