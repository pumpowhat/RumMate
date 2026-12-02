import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { StaysModule } from '../stays/stays.module.js';
import { ExpensesController } from './expenses.controller.js';
import { ExpensesService } from './expenses.service.js';
import { SplitService } from './split.service.js';

@Module({
  imports: [MembersModule, StaysModule],
  controllers: [ExpensesController],
  providers: [ExpensesService, SplitService],
  // F13, F14, F15 and F23 reuse the split when they create expenses.
  exports: [SplitService],
})
export class ExpensesModule {}
