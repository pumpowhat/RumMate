import {
  Body,
  Controller,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Post,
} from '@nestjs/common';
import {
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  ChoreSwapDto,
  ChoreSwapListDto,
  CreateChoreSwapDto,
  SwapOptionsDto,
} from './chore-swaps.dto.js';
import { ChoreSwapsService } from './chore-swaps.service.js';
import { ChoresService } from './chores.service.js';

@ApiTags('chore swaps')
@ApiUnauthorizedResponse()
@ApiForbiddenResponse()
@RoomScoped()
@Controller('rooms/:roomId/chore-swaps')
export class ChoreSwapsController {
  constructor(
    @Inject(ChoreSwapsService) private readonly swaps: ChoreSwapsService,
    @Inject(ChoresService) private readonly chores: ChoresService,
  ) {}

  @Get()
  @ApiOkResponse({ type: ChoreSwapListDto })
  list(@CurrentMember() member: RoomMembership) {
    return this.swaps.list(member);
  }

  @Get('options')
  @ApiOkResponse({ type: SwapOptionsDto })
  options(@CurrentMember() member: RoomMembership) {
    return this.chores.swapOptions(member);
  }

  @Post()
  @ApiCreatedResponse({ type: ChoreSwapDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Submitted, overdue or unassigned, or already in a request',
  })
  @ApiUnprocessableEntityResponse({
    description: 'Both chores are yours, or a member is away that day',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() input: CreateChoreSwapDto,
  ) {
    return this.swaps.create(member, input);
  }

  @Post(':id/approve')
  @HttpCode(200)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: ChoreSwapDto, description: 'Both chores moved' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Closed, expired, or a chore changed' })
  @ApiUnprocessableEntityResponse({
    description: 'A member is away that day',
  })
  approve(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.swaps.approve(member, id);
  }

  @Post(':id/reject')
  @HttpCode(200)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: ChoreSwapDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Already closed or expired' })
  reject(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.swaps.reject(member, id);
  }

  @Post(':id/cancel')
  @HttpCode(200)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: ChoreSwapDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Already closed or expired' })
  cancel(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.swaps.cancel(member, id);
  }
}
