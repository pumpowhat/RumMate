import { Module } from '@nestjs/common';
import { MembersModule } from '../members/members.module.js';
import { AbsencesController } from './absences.controller.js';
import { AbsencesService } from './absences.service.js';
import { MoveInController } from './move-in.controller.js';
import { StaysController } from './stays.controller.js';
import { StaysService } from './stays.service.js';

@Module({
  imports: [MembersModule],
  controllers: [AbsencesController, StaysController, MoveInController],
  providers: [StaysService, AbsencesService],
  // F12 splits by days of stay; F21 will skip absent members.
  exports: [StaysService],
})
export class StaysModule {}
