import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  HttpStatus,
  Inject,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import { CursorPageQueryDto } from '../../common/dto/cursor-page.dto.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  CreateInventoryItemDto,
  CreateStockMovementDto,
  InventoryItemDto,
  InventoryListResponseDto,
  RecordMovementResponseDto,
  StockMovementPageDto,
  UpdateInventoryItemDto,
} from './inventory.dto.js';
import { InventoryService } from './inventory.service.js';

@ApiTags('Inventory')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description:
    'Active room membership required (and inventory.manage for edits)',
})
@Controller('rooms/:roomId/inventory')
@RoomScoped()
export class InventoryController {
  constructor(
    @Inject(InventoryService) private readonly inventory: InventoryService,
  ) {}

  @Get()
  @ApiOkResponse({ type: InventoryListResponseDto })
  list(@CurrentMember() actor: RoomMembership) {
    return this.inventory.list(actor);
  }

  @Post()
  @RoomScoped(Permission.InventoryManage)
  @ApiCreatedResponse({ type: InventoryItemDto })
  @ApiBadRequestResponse({ description: 'Invalid inventory item fields' })
  create(
    @CurrentMember() actor: RoomMembership,
    @Body() dto: CreateInventoryItemDto,
  ) {
    return this.inventory.create(actor, dto);
  }

  @Patch(':id')
  @RoomScoped(Permission.InventoryManage)
  @ApiOkResponse({ type: InventoryItemDto })
  @ApiBadRequestResponse({
    description: 'Invalid update fields (quantity cannot be edited directly)',
  })
  @ApiNotFoundResponse()
  update(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateInventoryItemDto,
  ) {
    return this.inventory.update(actor, id, dto);
  }

  @Delete(':id')
  @RoomScoped(Permission.InventoryManage)
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.inventory.remove(actor, id);
  }

  @Get(':id/movements')
  @ApiOkResponse({ type: StockMovementPageDto })
  @ApiBadRequestResponse({ description: 'Invalid cursor or limit' })
  @ApiNotFoundResponse()
  listMovements(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Query() query: CursorPageQueryDto,
  ) {
    return this.inventory.listMovements(actor, id, query);
  }

  @Post(':id/movements')
  @ApiCreatedResponse({ type: RecordMovementResponseDto })
  @ApiBadRequestResponse({
    description: 'Invalid stock movement delta or note',
  })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Not enough stock available' })
  recordMovement(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: CreateStockMovementDto,
  ) {
    return this.inventory.recordMovement(actor, id, dto);
  }
}
