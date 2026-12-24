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
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import {
  CurrentMember,
  RoomScoped,
} from '../../common/decorators/room.decorators.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { ExpenseDetailDto } from '../expenses/dto/expense.dto.js';
import {
  CreateIssueDto,
  CreateIssueExpenseDto,
  CreateIssueUpdateDto,
  IssueDetailDto,
  IssueSummaryDto,
  ListIssuesQueryDto,
  UpdateIssueDto,
} from './issues.dto.js';
import { IssuesService } from './issues.service.js';

@ApiTags('Issues')
@ApiParam({ name: 'roomId', format: 'uuid' })
@ApiUnauthorizedResponse()
@ApiForbiddenResponse({
  description: 'Active room membership and issue permissions are required',
})
@Controller('rooms/:roomId/issues')
@RoomScoped()
export class IssuesController {
  constructor(
    @Inject(IssuesService) private readonly issues: IssuesService,
  ) {}

  @Get()
  @ApiCursorPage(IssueSummaryDto)
  @ApiBadRequestResponse({ description: 'Invalid status, cursor, or limit' })
  list(
    @CurrentMember() actor: RoomMembership,
    @Query() query: ListIssuesQueryDto,
  ) {
    return this.issues.list(actor, query);
  }

  @Get(':id')
  @ApiOkResponse({ type: IssueDetailDto })
  @ApiNotFoundResponse()
  get(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
  ) {
    return this.issues.get(actor, id);
  }

  @Post()
  @ApiCreatedResponse({ type: IssueDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid issue fields' })
  @ApiUnprocessableEntityResponse({
    description: 'Photos must be images uploaded to this room',
  })
  create(
    @CurrentMember() actor: RoomMembership,
    @Body() dto: CreateIssueDto,
  ) {
    return this.issues.create(actor, dto);
  }

  @Patch(':id')
  @ApiOkResponse({ type: IssueDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid issue update fields' })
  @ApiNotFoundResponse()
  @ApiUnprocessableEntityResponse({
    description: 'Assignee must be an active member of this room',
  })
  patch(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: UpdateIssueDto,
  ) {
    return this.issues.patch(actor, id, dto);
  }

  @Post(':id/updates')
  @ApiCreatedResponse({ type: IssueDetailDto })
  @ApiBadRequestResponse({
    description: 'Update must include a note, a status, or at least one photo',
  })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Cannot move issue status backwards' })
  @ApiUnprocessableEntityResponse({
    description: 'Photos must be images uploaded to this room',
  })
  addUpdate(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: CreateIssueUpdateDto,
  ) {
    return this.issues.addUpdate(actor, id, dto);
  }

  @Post(':id/expense')
  @ApiCreatedResponse({ type: ExpenseDetailDto })
  @ApiBadRequestResponse({ description: 'Invalid expense or split fields' })
  @ApiNotFoundResponse()
  @ApiConflictResponse({ description: 'Expense already exists for this issue' })
  @ApiUnprocessableEntityResponse({
    description: 'Payer or split members must be active in this room',
  })
  createExpense(
    @CurrentMember() actor: RoomMembership,
    @Param('id', ParseUUIDPipe) id: string,
    @Body() dto: CreateIssueExpenseDto,
  ) {
    return this.issues.createExpense(actor, id, dto);
  }
}
