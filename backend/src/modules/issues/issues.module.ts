import { Module } from '@nestjs/common';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { MembersModule } from '../members/members.module.js';
import { IssuesController } from './issues.controller.js';
import { IssuesService } from './issues.service.js';

@Module({
  imports: [MembersModule, ExpensesModule],
  controllers: [IssuesController],
  providers: [IssuesService],
})
export class IssuesModule {}
