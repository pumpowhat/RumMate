import {
  Body,
  Controller,
  Delete,
  Get,
  HttpCode,
  Inject,
  Param,
  ParseUUIDPipe,
  Patch,
  Post,
  Query,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBody,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiParam,
  ApiTags,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  CreateExpenseDto,
  ExpenseDetailDto,
  ExpenseSummaryDto,
  ListExpensesQueryDto,
  UpdateExpenseDto,
} from './dto/expense.dto.js';
import {
  PreviewSplitDto,
  PreviewSplitResponseDto,
} from './dto/preview-split.dto.js';
import { ExpensesService } from './expenses.service.js';

const UNPROCESSABLE =
  'Split rule broken (shares not adding up, bad weights, nobody present for DAYS), ' +
  'a payer or split member who is not active in the room, spentOn later than today, ' +
  'or a receipt file that was not uploaded to this room';

@ApiTags('Expenses')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'The caller lacks the required room access',
})
@Controller('rooms/:roomId/expenses')
export class ExpensesController {
  constructor(
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
  ) {}

  @Post()
  @RoomScoped(Permission.ExpenseCreate)
  @ApiOperation({
    summary: 'Record an expense and split it',
    description:
      'Requires expense.create. Saves the expense and its splits and updates the payer’s and ' +
      'split members’ balances in one transaction. The payer defaults to the caller and need ' +
      'not be in the split. The split follows the same rules as preview-split.',
  })
  @ApiCreatedResponse({ type: ExpenseDetailDto })
  @ApiBadRequestResponse({ description: 'Malformed body (field details)' })
  @ApiUnprocessableEntityResponse({ description: UNPROCESSABLE })
  create(
    @CurrentMember() member: RoomMembership,
    @Body() body: CreateExpenseDto,
  ): Promise<ExpenseDetailDto> {
    return this.expenses.create(member, body);
  }

  @Get()
  @RoomScoped()
  @ApiOperation({
    summary: 'List the room’s expenses, latest purchase first',
    description:
      'Ordered by spentOn, then recording time. myShare is the caller’s share of each expense.',
  })
  @ApiCursorPage(ExpenseSummaryDto)
  @ApiBadRequestResponse({ description: 'Invalid category, cursor or limit' })
  list(
    @CurrentMember() member: RoomMembership,
    @Query() query: ListExpensesQueryDto,
  ) {
    return this.expenses.list(member, query);
  }

  @Get(':expenseId')
  @RoomScoped()
  @ApiOperation({ summary: 'Get an expense with every member’s share' })
  @ApiParam({ name: 'expenseId', format: 'uuid' })
  @ApiOkResponse({ type: ExpenseDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid expense ID' })
  @ApiNotFoundResponse({ description: 'Expense not found in this room' })
  get(
    @CurrentMember() member: RoomMembership,
    @Param('expenseId', ParseUUIDPipe) expenseId: string,
  ): Promise<ExpenseDetailDto> {
    return this.expenses.get(member, expenseId);
  }

  @Patch(':expenseId')
  @RoomScoped(Permission.ExpenseCreate)
  @ApiOperation({
    summary: 'Edit an expense',
    description:
      'Only the member who recorded it or the owner. Send only the fields to change; ' +
      'amount, splitMode and members replace the split and go together. The old effect on ' +
      'balances is reversed and the new one applied in one transaction.',
  })
  @ApiParam({ name: 'expenseId', format: 'uuid' })
  @ApiOkResponse({ type: ExpenseDetailDto })
  @ApiBadRequestResponse({
    description: 'Malformed body, or only part of the split sent',
  })
  @ApiNotFoundResponse({ description: 'Expense not found in this room' })
  @ApiConflictResponse({
    description: 'The expense involves a member who has left the room',
  })
  @ApiUnprocessableEntityResponse({ description: UNPROCESSABLE })
  update(
    @CurrentMember() member: RoomMembership,
    @Param('expenseId', ParseUUIDPipe) expenseId: string,
    @Body() body: UpdateExpenseDto,
  ): Promise<ExpenseDetailDto> {
    return this.expenses.update(member, expenseId, body);
  }

  @Delete(':expenseId')
  @HttpCode(204)
  @RoomScoped(Permission.ExpenseCreate)
  @ApiOperation({
    summary: 'Delete an expense',
    description:
      'Only the member who recorded it or the owner. Hides the expense, keeps its splits ' +
      'for history and reverses its effect on balances.',
  })
  @ApiParam({ name: 'expenseId', format: 'uuid' })
  @ApiNoContentResponse()
  @ApiBadRequestResponse({ description: 'Invalid expense ID' })
  @ApiNotFoundResponse({ description: 'Expense not found in this room' })
  @ApiConflictResponse({
    description: 'The expense involves a member who has left the room',
  })
  remove(
    @CurrentMember() member: RoomMembership,
    @Param('expenseId', ParseUUIDPipe) expenseId: string,
  ): Promise<void> {
    return this.expenses.remove(member, expenseId);
  }

  @Post('preview-split')
  @HttpCode(200)
  @RoomScoped(Permission.ExpenseCreate)
  @ApiOperation({
    summary: 'Preview how an expense is split, without saving it',
    description:
      'EQUAL, PERCENT, FIXED or DAYS (README §7.2). Shares are whole VND and add up to the amount; ' +
      'leftover đồng go to the largest remainders. DAYS counts each member’s days present in ' +
      'stayFrom–stayTo (inclusive) minus approved absences.',
  })
  @ApiBody({
    type: PreviewSplitDto,
    examples: {
      days: {
        summary: 'Electricity by days of stay (README §7.2)',
        value: {
          amount: 900_000,
          splitMode: 'DAYS',
          stayFrom: '2026-11-01',
          stayTo: '2026-11-30',
          members: [
            { memberId: '00000000-0000-4000-8000-00000000000a' },
            { memberId: '00000000-0000-4000-8000-00000000000b' },
            { memberId: '00000000-0000-4000-8000-00000000000c' },
          ],
        },
      },
      percent: {
        summary: 'Percentages',
        value: {
          amount: 250_000,
          splitMode: 'PERCENT',
          members: [
            { memberId: '00000000-0000-4000-8000-00000000000a', weight: 50 },
            { memberId: '00000000-0000-4000-8000-00000000000b', weight: 30 },
            { memberId: '00000000-0000-4000-8000-00000000000c', weight: 20 },
          ],
        },
      },
    },
  })
  @ApiOkResponse({ type: PreviewSplitResponseDto })
  @ApiBadRequestResponse({ description: 'Malformed body (field details)' })
  @ApiUnprocessableEntityResponse({
    description:
      'Split rule broken: percentages not adding up to 100, fixed amounts not adding up, ' +
      'nobody present, or a member who is not active in the room',
  })
  previewSplit(
    @CurrentMember() member: RoomMembership,
    @Body() body: PreviewSplitDto,
  ): Promise<PreviewSplitResponseDto> {
    return this.expenses.previewSplit(member.roomId, body);
  }
}
