import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { BalancesJobsService } from './balances-jobs.service.js';
import { BalancesController } from './balances.controller.js';
import { BalancesService } from './balances.service.js';

@Module({
  imports: [MembersModule],
  controllers: [BalancesController],
  providers: [BalancesService, BalancesJobsService],
  // F6 (leave) and F17 (payments) reuse the balances and the suggestion.
  exports: [BalancesService],
})
export class BalancesModule {}
