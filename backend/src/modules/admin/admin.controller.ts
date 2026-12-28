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
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiOperation,
  ApiTags,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import { ApiCursorPage } from '../../common/decorators/api-cursor-page.decorator.js';
import { CurrentUser, Roles } from '../../common/decorators/auth.decorators.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { AdminUsersService } from './admin-users.service.js';
import {
  AdminStatsDto,
  AdminUserDto,
  ContentReportCreatedDto,
  ContentReportDto,
  CreateContentReportDto,
  ListContentReportsQueryDto,
  ListUsersQueryDto,
  LockUserDto,
  ResolveContentReportDto,
} from './admin.dto.js';
import { ContentReportsService } from './content-reports.service.js';

const uuid = new ParseUUIDPipe();

@ApiTags('Content reports')
@ApiBearerAuth()
@Controller('content-reports')
export class ContentReportsController {
  constructor(
    @Inject(ContentReportsService)
    private readonly reports: ContentReportsService,
  ) {}

  @Post()
  @ApiOperation({
    summary: 'Report a message, an announcement, a member or the room',
  })
  @ApiCreatedResponse({ type: ContentReportCreatedDto })
  @ApiBadRequestResponse({ description: 'Malformed body (field details)' })
  @ApiForbiddenResponse({ description: 'Active room membership is required' })
  @ApiNotFoundResponse({ description: 'The target is not in this room' })
  @ApiConflictResponse({ description: 'The caller already has an open report' })
  @ApiUnprocessableEntityResponse({ description: 'The caller’s own content' })
  create(
    @CurrentUser() user: AccessUser,
    @Body() body: CreateContentReportDto,
  ) {
    return this.reports.create(user, body);
  }
}

@ApiTags('Admin')
@ApiBearerAuth()
@ApiForbiddenResponse({ description: 'System administrators only' })
@Roles('ADMIN')
@Controller('admin')
export class AdminController {
  constructor(
    @Inject(AdminUsersService) private readonly accounts: AdminUsersService,
    @Inject(ContentReportsService)
    private readonly reports: ContentReportsService,
  ) {}

  @Get('stats')
  @ApiOperation({ summary: 'System-wide counts for the dashboard' })
  @ApiOkResponse({ type: AdminStatsDto })
  stats() {
    return this.accounts.stats();
  }

  @Get('users')
  @ApiOperation({ summary: 'Search accounts, newest first' })
  @ApiCursorPage(AdminUserDto)
  users(@Query() query: ListUsersQueryDto) {
    return this.accounts.list(query);
  }

  @Post('users/:userId/lock')
  @HttpCode(200)
  @ApiOperation({
    summary: 'Lock an account',
    description:
      'Ends its sessions and moves the rooms it owns to the longest-staying member. Locking a locked account changes nothing.',
  })
  @ApiOkResponse({ type: AdminUserDto })
  @ApiNotFoundResponse({ description: 'No such user' })
  @ApiConflictResponse({ description: 'Admin accounts cannot be locked' })
  lock(
    @CurrentUser() admin: AccessUser,
    @Param('userId', uuid) id: string,
    @Body() body: LockUserDto,
  ) {
    return this.accounts.lock(admin, id, body.reason);
  }

  @Post('users/:userId/unlock')
  @HttpCode(200)
  @ApiOperation({ summary: 'Let a locked account sign in again' })
  @ApiOkResponse({ type: AdminUserDto })
  @ApiNotFoundResponse({ description: 'No such user' })
  unlock(@CurrentUser() admin: AccessUser, @Param('userId', uuid) id: string) {
    return this.accounts.unlock(admin, id);
  }

  @Get('content-reports')
  @ApiOperation({ summary: 'List content reports, newest first' })
  @ApiCursorPage(ContentReportDto)
  contentReports(@Query() query: ListContentReportsQueryDto) {
    return this.reports.list(query);
  }

  @Post('content-reports/:reportId/resolve')
  @HttpCode(200)
  @ApiOperation({ summary: 'Close a report, with an optional action' })
  @ApiOkResponse({ type: ContentReportDto })
  @ApiNotFoundResponse({ description: 'No such report' })
  @ApiConflictResponse({
    description: 'Already closed, or the account cannot be locked',
  })
  @ApiUnprocessableEntityResponse({
    description: 'The action does not fit the outcome or the target',
  })
  resolve(
    @CurrentUser() admin: AccessUser,
    @Param('reportId', uuid) id: string,
    @Body() body: ResolveContentReportDto,
  ) {
    return this.reports.resolve(admin, id, body);
  }
}
