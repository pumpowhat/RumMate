import { Body, Controller, HttpCode, Inject, Post } from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBody,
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
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import {
  PreviewSplitDto,
  PreviewSplitResponseDto,
} from './dto/preview-split.dto.js';
import { ExpensesService } from './expenses.service.js';

@ApiTags('Expenses')
@Controller('rooms/:roomId/expenses')
export class ExpensesController {
  constructor(
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
  ) {}

  @Post('preview-split')
  @HttpCode(200)
  @RoomScoped(Permission.ExpenseCreate)
  @ApiParam({ name: 'roomId', format: 'uuid' })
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
