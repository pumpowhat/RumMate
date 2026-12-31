import { Module, ValidationPipe } from '@nestjs/common';
import { ConfigModule } from '@nestjs/config';
import { APP_FILTER, APP_PIPE } from '@nestjs/core';
import { ScheduleModule } from '@nestjs/schedule';
import { AppController } from './app.controller.js';
import { AppService } from './app.service.js';
import { HttpExceptionFilter } from './common/filters/http-exception.filter.js';
import { validationException } from './common/pipes/validation-errors.js';
import { validateEnv } from './config/env.validation.js';
import { DatabaseModule } from './database/database.module.js';
import { AdminModule } from './modules/admin/admin.module.js';
import { AnnouncementsModule } from './modules/announcements/announcements.module.js';
import { AuthModule } from './modules/auth/auth.module.js';
import { BalancesModule } from './modules/balances/balances.module.js';
import { ChatModule } from './modules/chat/chat.module.js';
import { ChoresModule } from './modules/chores/chores.module.js';
import { DepositsModule } from './modules/deposits/deposits.module.js';
import { EventsModule } from './modules/events/events.module.js';
import { ExpensesModule } from './modules/expenses/expenses.module.js';
import { FileSigningModule } from './modules/files/file-signing.module.js';
import { FilesModule } from './modules/files/files.module.js';
import { LeaveModule } from './modules/leave/leave.module.js';
import { NotificationsModule } from './modules/notifications/notifications.module.js';
import { FundModule } from './modules/fund/fund.module.js';
import { InventoryModule } from './modules/inventory/inventory.module.js';
import { InvitesModule } from './modules/invites/invites.module.js';
import { IssuesModule } from './modules/issues/issues.module.js';
import { PaymentsModule } from './modules/payments/payments.module.js';
import { PollsModule } from './modules/polls/polls.module.js';
import { ReceiptsModule } from './modules/receipts/receipts.module.js';
import { RecurringChargesModule } from './modules/recurring-charges/recurring-charges.module.js';
import { ReportsModule } from './modules/reports/reports.module.js';
import { RoomsModule } from './modules/rooms/rooms.module.js';
import { ShoppingModule } from './modules/shopping/shopping.module.js';
import { StaysModule } from './modules/stays/stays.module.js';
import { UtilitiesModule } from './modules/utilities/utilities.module.js';

@Module({
  imports: [
    ConfigModule.forRoot({
      isGlobal: true,
      cache: true,
      validate: validateEnv,
    }),
    ScheduleModule.forRoot(),
    DatabaseModule,
    FileSigningModule,
    NotificationsModule,
    AuthModule,
    RoomsModule,
    InvitesModule,
    StaysModule,
    ExpensesModule,
    BalancesModule,
    FilesModule,
    ChatModule,
    ChoresModule,
    AnnouncementsModule,
    EventsModule,
    IssuesModule,
    LeaveModule,
    PollsModule,
    PaymentsModule,
    ReceiptsModule,
    UtilitiesModule,
    RecurringChargesModule,
    ReportsModule,
    ShoppingModule,
    InventoryModule,
    FundModule,
    DepositsModule,
    AdminModule,
  ],
  controllers: [AppController],
  providers: [
    AppService,
    { provide: APP_FILTER, useClass: HttpExceptionFilter },
    {
      // Registered here rather than in main.ts so e2e tests get it too.
      provide: APP_PIPE,
      useValue: new ValidationPipe({
        whitelist: true,
        forbidNonWhitelisted: true,
        transform: true,
        exceptionFactory: validationException,
      }),
    },
  ],
})
export class AppModule {}
