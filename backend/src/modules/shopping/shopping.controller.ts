import {
  Body,
  Controller,
  Delete,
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
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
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
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { ExpenseDetailDto } from '../expenses/dto/expense.dto.js';
import {
  CreateShoppingExpenseDto,
  CreateShoppingItemDto,
  ListShoppingItemsQueryDto,
  MarkBoughtDto,
  ShoppingItemDto,
  ShoppingListResponseDto,
} from './shopping.dto.js';
import { ShoppingService } from './shopping.service.js';

@ApiTags('Shopping')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({ description: 'Active room membership is required' })
@Controller('rooms/:roomId/shopping-items')
@RoomScoped()
export class ShoppingController {
  constructor(
    @Inject(ShoppingService) private readonly shopping: ShoppingService,
  ) {}

  @Get()
  @ApiOkResponse({ type: ShoppingListResponseDto })
  @ApiBadRequestResponse({ description: 'Invalid status, cursor, or limit' })
  list(
    @CurrentMember() actor: RoomMembership,
    @Query() query: ListShoppingItemsQueryDto,
  ) {
    return this.shopping.list(actor, query);
  }

  @Post()
  @ApiCreatedResponse({ type: ShoppingItemDto })
  @ApiBadRequestResponse({ description: 'Invalid shopping item name' })
  create(
    @CurrentMember() actor: RoomMembership,
    @Body() dto: CreateShoppingItemDto,
  ) {
    return this.shopping.create(actor, dto);
  }

  @Delete(':id')
  @HttpCode(204)
  @ApiNoContentResponse()
  @ApiNotFoundResponse()
  @ApiForbiddenResponse({
    description: 'Only the adder or room owner may delete',
  })
  @ApiConflictResponse({ description: 'Cannot delete a bought item' })
  remove(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.shopping.remove(actor, id);
  }

  @Post(':id/claim')
  @HttpCode(200)
  @ApiOkResponse({ type: ShoppingItemDto })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Already claimed or bought' })
  claim(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.shopping.claim(actor, id);
  }

  @Delete(':id/claim')
  @HttpCode(200)
  @ApiOkResponse({ type: ShoppingItemDto })
  @ApiNotFoundResponse()
  @ApiForbiddenResponse({
    description: 'Only the claimer or room owner may unclaim',
  })
  @ApiConflictResponse({ description: 'Item has already been bought' })
  unclaim(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.shopping.unclaim(actor, id);
  }

  @Post(':id/bought')
  @HttpCode(200)
  @ApiOkResponse({ type: ShoppingItemDto })
  @ApiBadRequestResponse({ description: 'Invalid price' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({
    description: 'Item is claimed by another member or already bought',
  })
  markBought(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: MarkBoughtDto,
  ) {
    return this.shopping.markBought(actor, id, dto);
  }

  @Post(':id/expense')
  @RoomScoped(Permission.ExpenseCreate)
  @ApiCreatedResponse({ type: ExpenseDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid expense or split fields' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Expense already exists for this item' })
  @ApiUnprocessableEntityResponse({
    description: 'Item must be bought with a positive price',
  })
  createExpense(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: CreateShoppingExpenseDto,
  ) {
    return this.shopping.createExpense(actor, id, dto);
  }
}
