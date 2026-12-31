import {
  ApiProperty,
  ApiPropertyOptional,
  PartialType,
  PickType,
} from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsInt,
  IsNotEmpty,
  IsOptional,
  IsString,
  Max,
  Min,
} from 'class-validator';
import { memberRole, roomStatus } from '../../database/schema/enums.js';
import {
  CreatedMembershipResponseDto,
  MemberProfileResponseDto,
} from '../members/members.dto.js';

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

export class RoomResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty()
  name!: string;

  @ApiProperty({ type: String, nullable: true })
  address!: string | null;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  photoFileId!: string | null;

  @ApiProperty({ type: 'integer', minimum: 1, maximum: MAX_POSTGRES_INTEGER })
  maxMembers!: number;

  @ApiProperty({ type: String, format: 'uuid', nullable: true })
  ownerMemberId!: string | null;

  @ApiProperty({ enum: ['EQUAL', 'DAYS'] })
  defaultSplitMode!: 'EQUAL' | 'DAYS';

  @ApiProperty({
    description: 'VND asked from each new member (F26), 0 for none',
  })
  defaultDeposit!: number;

  @ApiProperty({ enum: roomStatus.enumValues, enumName: 'RoomStatus' })
  status!: (typeof roomStatus.enumValues)[number];

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: Date;
}

export class CreatedRoomResponseDto extends RoomResponseDto {
  @ApiProperty({ type: CreatedMembershipResponseDto })
  membership!: CreatedMembershipResponseDto;
}

export class RoomDetailResponseDto extends RoomResponseDto {
  @ApiProperty({ type: MemberProfileResponseDto })
  owner!: MemberProfileResponseDto;

  @ApiProperty({ type: 'integer', minimum: 1 })
  memberCount!: number;
}

export class MyRoomResponseDto extends PickType(RoomResponseDto, [
  'id',
  'name',
  'maxMembers',
]) {
  @ApiProperty({ enum: memberRole.enumValues, enumName: 'RoomMemberRole' })
  role!: (typeof memberRole.enumValues)[number];

  @ApiProperty({ type: 'integer', minimum: 1 })
  memberCount!: number;
}
