import {
  Body,
  Controller,
  Get,
  Inject,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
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
  RequirePermission,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  CreateRotationDto,
  RosterEntryDto,
  RosterQueryDto,
  RotationDto,
  RotationListDto,
  UpdateRotationDto,
} from './rotations.dto.js';
import { RotationsService } from './rotations.service.js';

@ApiTags('Chores')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership and the required permission',
})
@Controller('rooms/:roomId/rotations')
@RoomScoped()
export class RotationsController {
  constructor(
    @Inject(RotationsService) private readonly rotations: RotationsService,
  ) {}

  @Get()
  @ApiOkResponse({ type: RotationListDto })
  list(@CurrentMember() member: RoomMembership) {
    return this.rotations.list(member);
  }

  @Get('roster')
  @ApiOkResponse({ type: [RosterEntryDto] })
  @ApiBadRequestResponse({ description: 'Invalid weeks query parameter' })
  roster(
    @CurrentMember() member: RoomMembership,
    @Query() query: RosterQueryDto,
  ) {
    return this.rotations.roster(member, query.weeks);
  }

  @Post()
  @RequirePermission(Permission.ChoreAssign)
  @ApiCreatedResponse({ type: RotationDto })
  @ApiBadRequestResponse({
    description: 'Invalid fields, empty or duplicate memberIds',
  })
  @ApiUnprocessableEntityResponse({
    description: 'All rotation members must be active in this room',
  })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() input: CreateRotationDto,
  ) {
    return this.rotations.create(member, input);
  }

  @Patch(':id')
  @RequirePermission(Permission.ChoreAssign)
  @ApiParam({ name: 'id', format: 'uuid' })
  @ApiOkResponse({ type: RotationDto })
  @ApiBadRequestResponse({
    description: 'Invalid fields, empty or duplicate memberIds',
  })
  @ApiNotFoundResponse()
  @ApiUnprocessableEntityResponse({
    description: 'All rotation members must be active in this room',
  })
  update(
    @CurrentMember() member: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() input: UpdateRotationDto,
  ) {
    return this.rotations.update(member, id, input);
  }
}
