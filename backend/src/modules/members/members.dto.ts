import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import {
  ArrayUnique,
  IsArray,
  IsIn,
  IsOptional,
  IsUUID,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  memberRole,
  memberStatus,
  PERMISSIONS,
  type Permission,
} from '../../database/schema/enums.js';

export class MemberProfileResponseDto {
  @ApiProperty({ format: 'uuid', description: 'Room membership ID' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  userId!: string;

  @ApiProperty()
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;
}

export class RoomMemberResponseDto extends MemberProfileResponseDto {
  @ApiProperty({ enum: memberRole.enumValues, enumName: 'RoomMemberRole' })
  role!: (typeof memberRole.enumValues)[number];

  @ApiProperty({ type: [String], example: ['expense.create'] })
  permissions!: string[];

  @ApiProperty({ type: String, format: 'date-time' })
  joinedAt!: Date;
}

export class CreatedMembershipResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  roomId!: string;

  @ApiProperty({ format: 'uuid' })
  userId!: string;

  @ApiProperty({ enum: memberRole.enumValues, enumName: 'RoomMemberRole' })
  role!: (typeof memberRole.enumValues)[number];

  @ApiProperty({ enum: memberStatus.enumValues, enumName: 'RoomMemberStatus' })
  status!: (typeof memberStatus.enumValues)[number];

  @ApiProperty({
    type: [String],
    example: ['expense.create', 'member.approve'],
  })
  permissions!: string[];

  @ApiProperty({ type: String, format: 'date-time' })
  joinedAt!: Date;

  @ApiProperty({ type: String, format: 'date', nullable: true })
  moveInOn!: string | null;

  @ApiProperty({ type: String, format: 'date-time', nullable: true })
  leftAt!: Date | null;
}

export class UpdateMemberPermissionsDto {
  @ApiProperty({
    enum: [...PERMISSIONS],
    isArray: true,
    uniqueItems: true,
    example: ['expense.create', 'inventory.manage'],
  })
  @IsArray()
  @ArrayUnique()
  @IsIn([...PERMISSIONS], { each: true })
  permissions!: Permission[];
}

export class TransferOwnerDto {
  @ApiProperty({ format: 'uuid', description: 'Successor room membership ID' })
  @IsUUID()
  memberId!: string;
}

export class TransferOwnerResponseDto {
  @ApiProperty({ format: 'uuid' })
  ownerMemberId!: string;
}

export class PermissionLogsQueryDto extends CursorPageQueryDto {
  @ApiPropertyOptional({
    format: 'uuid',
    description: 'Filter by membership ID',
  })
  @IsOptional()
  @IsUUID()
  memberId?: string;
}

export class PermissionLogResponseDto {
  @ApiProperty({ format: 'uuid' })
  id!: string;

  @ApiProperty({ format: 'uuid' })
  memberId!: string;

  @ApiProperty({ format: 'uuid' })
  changedByMemberId!: string;

  @ApiProperty()
  changedByDisplayName!: string;

  @ApiProperty({ enum: [...PERMISSIONS], isArray: true })
  before!: string[];

  @ApiProperty({ enum: [...PERMISSIONS], isArray: true })
  after!: string[];

  @ApiProperty({ type: String, format: 'date-time' })
  createdAt!: Date;
}
