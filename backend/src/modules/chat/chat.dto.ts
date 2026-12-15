import { ApiProperty, ApiPropertyOptional } from '@nestjs/swagger';
import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  ArrayUnique,
  IsArray,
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
} from 'class-validator';
import { messageType, receiptStatus } from '../../database/schema/enums.js';

const sendableTypes = ['TEXT', 'IMAGE', 'EXPENSE_CARD'] as const;

export class ListMessagesDto {
  @ApiPropertyOptional({
    format: 'uuid',
    description: 'ID of the oldest message on the previous page',
  })
  @IsOptional()
  @IsUUID()
  before?: string;

  @ApiPropertyOptional({
    default: 20,
    minimum: 1,
    maximum: 50,
    type: 'integer',
  })
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(50)
  limit = 20;
}

export class SendMessageDto {
  @ApiProperty({ enum: sendableTypes })
  @IsIn(sendableTypes)
  type: (typeof sendableTypes)[number];

  @ApiPropertyOptional({ maxLength: 2000 })
  @IsOptional()
  @IsString()
  @MaxLength(2000)
  content?: string;

  @ApiPropertyOptional({
    type: 'array',
    items: { type: 'string', format: 'uuid' },
    maxItems: 10,
  })
  @IsOptional()
  @IsArray()
  @ArrayMaxSize(10)
  @IsUUID(undefined, { each: true })
  @ArrayUnique((id: unknown) => String(id).toLowerCase())
  fileIds?: string[];

  @ApiPropertyOptional({
    format: 'uuid',
    description: 'Required for EXPENSE_CARD',
  })
  @IsOptional()
  @IsUUID()
  expenseId?: string;

  @ApiPropertyOptional({ format: 'uuid' })
  @IsOptional()
  @IsUUID()
  replyToMessageId?: string;
}

export class ReactToMessageDto {
  @ApiProperty({ example: '👍' })
  @IsString()
  @Matches(/\S/)
  @MaxLength(32)
  emoji: string;
}

export class ReadMessagesDto {
  @ApiProperty({ format: 'uuid' })
  @IsNotEmpty()
  @IsUUID()
  lastReadMessageId: string;
}

class SenderDto {
  @ApiProperty({ format: 'uuid' })
  memberId: string;

  @ApiProperty({ format: 'uuid' })
  userId: string;

  @ApiProperty()
  displayName: string;

  @ApiProperty({ nullable: true, type: String })
  avatarUrl: string | null;
}

class AttachmentDto {
  @ApiProperty({ format: 'uuid' })
  fileId: string;
}

class ReplyDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty({ enum: messageType.enumValues })
  type: (typeof messageType.enumValues)[number];

  @ApiProperty({ nullable: true, type: String })
  content: string | null;
}

export class MessageReactionDto {
  @ApiProperty({ format: 'uuid' })
  memberId: string;

  @ApiProperty()
  emoji: string;
}

export class MessagePinDto {
  @ApiProperty({ format: 'uuid' })
  pinnedByMemberId: string;

  @ApiProperty({ format: 'date-time', type: String })
  pinnedAt: Date;
}

class MessageExpenseDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty()
  title: string;

  @ApiProperty({ type: 'integer' })
  amount: number;

  @ApiProperty()
  payerName: string;
}

class MessagePollDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty()
  question: string;

  @ApiProperty()
  voterCount: number;
}

class MessageReceiptDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty({ enum: receiptStatus.enumValues })
  status: (typeof receiptStatus.enumValues)[number];

  @ApiProperty({ type: 'integer' })
  total: number;

  @ApiProperty({ nullable: true, type: String })
  store: string | null;

  @ApiProperty({ format: 'uuid' })
  fileId: string;

  @ApiProperty({ format: 'uuid' })
  senderMemberId: string;
}

export class MessageDto extends ReplyDto {
  @ApiProperty({ format: 'uuid' })
  roomId: string;

  @ApiProperty({ type: SenderDto, nullable: true })
  sender: SenderDto | null;

  @ApiProperty()
  isMine: boolean;

  @ApiProperty({ format: 'date-time', type: String })
  createdAt: Date;

  @ApiProperty({ type: [AttachmentDto] })
  attachments: AttachmentDto[];

  @ApiProperty({ type: ReplyDto, nullable: true })
  replyTo: ReplyDto | null;

  @ApiProperty({ type: [MessageReactionDto] })
  reactions: MessageReactionDto[];

  @ApiProperty({ type: MessagePinDto, nullable: true })
  pin: MessagePinDto | null;

  @ApiPropertyOptional({ type: MessageExpenseDto })
  expense?: MessageExpenseDto;

  @ApiPropertyOptional({ type: MessagePollDto })
  poll?: MessagePollDto;

  @ApiPropertyOptional({ type: MessageReceiptDto })
  receipt?: MessageReceiptDto;
}

export class ReadStateDto {
  @ApiProperty({ format: 'uuid' })
  lastReadMessageId: string;

  @ApiProperty({ format: 'date-time', type: String })
  updatedAt: Date;
}

export class ChatReaderDto extends ReadStateDto {
  @ApiProperty({ format: 'uuid' })
  memberId: string;

  @ApiProperty()
  displayName: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl: string | null;
}

export class PinnedMessageDto extends ReplyDto {
  @ApiProperty({ type: String, nullable: true })
  expenseTitle: string | null;
}

export class ChatStateDto {
  @ApiProperty({ format: 'uuid' })
  memberId: string;

  @ApiProperty()
  canPin: boolean;

  @ApiProperty({ type: PinnedMessageDto, nullable: true })
  pinnedMessage: PinnedMessageDto | null;

  @ApiProperty({ type: [ChatReaderDto] })
  readers: ChatReaderDto[];
}
