import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import {
  ArrayMaxSize,
  IsArray,
  IsIn,
  IsNotEmpty,
  IsOptional,
  IsString,
  IsUUID,
  MaxLength,
} from 'class-validator';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  notificationCategories,
  type NotificationCategory,
} from './notification-category.js';

export class RegisterDeviceDto {
  @ApiProperty({ description: 'FCM registration token of this installation' })
  @IsString()
  @IsNotEmpty()
  @MaxLength(4096)
  token: string;
}

export class ListNotificationsDto extends CursorPageQueryDto {
  @ApiPropertyOptional({ format: 'uuid', description: 'Only this room' })
  @IsOptional()
  @IsUUID()
  roomId?: string;
}

export class MarkReadDto {
  @ApiPropertyOptional({ type: [String], format: 'uuid' })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(200)
  @IsUUID('all', { each: true })
  ids?: string[];

  @ApiPropertyOptional({
    format: 'uuid',
    description:
      'Every unread notification of this room (with ids: only those in it)',
  })
  @IsOptional()
  @IsUUID()
  roomId?: string;

  @ApiPropertyOptional({ enum: notificationCategories })
  @IsOptional()
  @IsIn(notificationCategories)
  category?: NotificationCategory;
}

export class MarkReadResultDto {
  @ApiProperty({ type: 'integer' })
  updated: number;
}

export class NotificationDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty({ format: 'uuid', nullable: true, type: String })
  roomId: string | null;

  @ApiProperty({ example: 'expense.created' })
  type: string;

  @ApiProperty({ enum: notificationCategories })
  category: NotificationCategory;

  @ApiProperty()
  title: string;

  @ApiProperty()
  body: string;

  @ApiProperty({
    type: 'object',
    additionalProperties: { type: 'string' },
    description: 'Ids of the related item, e.g. expenseId',
  })
  data: Record<string, string>;

  @ApiProperty({ format: 'date-time', nullable: true, type: String })
  readAt: Date | null;

  @ApiProperty({ format: 'date-time', type: String })
  createdAt: Date;
}

export class BadgesDto {
  @ApiProperty({
    type: 'integer',
    description: 'Unread messages from others; 100 means more than 99',
  })
  chat: number;

  @ApiProperty({ type: 'integer' })
  expenses: number;

  @ApiProperty({ type: 'integer' })
  chores: number;

  @ApiProperty({ type: 'integer' })
  home: number;

  @ApiProperty({ type: 'integer' })
  room: number;
}
