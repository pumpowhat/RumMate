import { Module } from '@nestjs/common';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { MembersModule } from '../members/members.module.js';
import { RecurringChargesController } from './recurring-charges.controller.js';
import { RecurringChargesJobsService } from './recurring-charges-jobs.service.js';
import { RecurringChargesService } from './recurring-charges.service.js';

@Module({
  imports: [ExpensesModule, MembersModule],
  controllers: [RecurringChargesController],
  providers: [RecurringChargesService, RecurringChargesJobsService],
})
export class RecurringChargesModule {}
