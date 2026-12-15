import { Module } from '@nestjs/common';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { MembersModule } from '../members/members.module.js';
import { UtilitiesController } from './utilities.controller.js';
import { UtilitiesService } from './utilities.service.js';

@Module({
  imports: [ExpensesModule, MembersModule],
  controllers: [UtilitiesController],
  providers: [UtilitiesService],
})
export class UtilitiesModule {}
