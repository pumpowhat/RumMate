import { Body, Controller, Inject, Patch } from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiForbiddenResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { MoveInResponseDto, UpdateMoveInDto } from './dto/stays.dto.js';
import { StaysService } from './stays.service.js';

@ApiTags('Stays')
@Controller('rooms/:roomId/members/me/move-in')
export class MoveInController {
  constructor(@Inject(StaysService) private readonly stays: StaysService) {}

  @Patch()
  @RoomScoped()
  @ApiParam({ name: 'roomId', format: 'uuid' })
  @ApiOperation({
    summary: 'Set your move-in date',
    description:
      'The first day you live in the room, used by the stay calendar and splits by days of stay. null falls back to the local join date. Expenses already split keep their day counts.',
  })
  @ApiOkResponse({ type: MoveInResponseDto })
  @ApiBadRequestResponse({ description: 'moveInOn is missing or not a date' })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  @ApiUnprocessableEntityResponse({
    description:
      'More than 366 days ahead, or after your first pending or approved absence',
  })
  update(
    @CurrentMember() member: RoomMembership,
    @Body() body: UpdateMoveInDto,
  ): Promise<MoveInResponseDto> {
    return this.stays.setMoveIn(member, body.moveInOn);
  }
}
