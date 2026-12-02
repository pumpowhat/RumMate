import { ApiProperty } from '@nestjs/swagger';
import { memberRole, memberStatus } from '../../database/schema/enums.js';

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
