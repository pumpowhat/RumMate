import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiProperty,
  ApiTags,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import { CurrentUser } from '../../common/decorators/auth.decorators.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type {
  AccessUser,
  RoomMembership,
} from '../../common/guards/access.types.js';
import {
  ChatStateDto,
  ListMessagesDto,
  MessageDto,
  MessagePinDto,
  MessageReactionDto,
  ReactToMessageDto,
  ReadMessagesDto,
  ReadStateDto,
  SendMessageDto,
} from './chat.dto.js';
import { ChatService } from './chat.service.js';

class ReactionResultDto {
  @ApiProperty({ type: MessageReactionDto, nullable: true })
  reaction: MessageReactionDto | null;
}

class PinResultDto {
  @ApiProperty({ type: MessagePinDto, nullable: true })
  pin: MessagePinDto | null;
}

@ApiTags('Chat')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId/messages')
export class RoomMessagesController {
  constructor(@Inject(ChatService) private readonly chat: ChatService) {}

  @Get()
  @RoomScoped()
  @ApiOperation({ summary: 'List room messages, newest first' })
  @ApiOkResponse({ type: [MessageDto] })
  @ApiBadRequestResponse({ description: 'Invalid before or limit' })
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListMessagesDto,
  ) {
    return this.chat.list(member, query);
  }

  @Get('state')
  @RoomScoped()
  @ApiOperation({ summary: 'Get the pinned message and room read cursors' })
  @ApiOkResponse({ type: ChatStateDto })
  state(@CurrentMember() member: RoomMembership) {
    return this.chat.state(member);
  }

  @Post()
  @RoomScoped()
  @ApiCreatedResponse({ type: MessageDto })
  @ApiBadRequestResponse({
    description: 'Invalid message content or attachments',
  })
  @ApiUnprocessableEntityResponse({
    description: 'A reply, file or expense is unavailable in this room',
  })
  send(@CurrentMember() member: RoomMembership, @Body() dto: SendMessageDto) {
    return this.chat.send(member, dto);
  }

  @Post('read')
  @RoomScoped()
  @HttpCode(200)
  @ApiOkResponse({ type: ReadStateDto })
  @ApiUnprocessableEntityResponse({
    description: 'The read target is unavailable in this room',
  })
  read(@CurrentMember() member: RoomMembership, @Body() dto: ReadMessagesDto) {
    return this.chat.read(member, dto.lastReadMessageId);
  }
}

@ApiTags('Chat')
@ApiBearerAuth()
@ApiParam({ name: 'id', format: 'uuid' })
@Controller('messages/:id')
export class MessageActionsController {
  constructor(@Inject(ChatService) private readonly chat: ChatService) {}

  @Post('reactions')
  @HttpCode(200)
  @ApiOperation({
    summary: 'Set a reaction, or remove it when the same emoji is sent again',
  })
  @ApiOkResponse({ type: ReactionResultDto })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  react(
    @CurrentUser() user: AccessUser,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: ReactToMessageDto,
  ) {
    return this.chat.react(user.sub, id, dto.emoji.trim());
  }

  @Post('pin')
  @HttpCode(200)
  @ApiOperation({ summary: 'Pin or unpin a message as the room owner' })
  @ApiOkResponse({ type: PinResultDto })
  @ApiForbiddenResponse({ description: 'Only the room owner can pin messages' })
  pin(@CurrentUser() user: AccessUser, @Param('id', ParseUUIDPipe) id: string) {
    return this.chat.pin(user.sub, id);
  }
}
