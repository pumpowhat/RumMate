import { Module } from '@nestjs/common';
import { ChatModule } from '../chat/chat.module.js';
import { MembersModule } from '../members/members.module.js';
import { ChoreSubmissionsService } from './chore-submissions.service.js';
import { ChoreSwapsController } from './chore-swaps.controller.js';
import { ChoreSwapsService } from './chore-swaps.service.js';
import { ChoresController } from './chores.controller.js';
import { ChoresService } from './chores.service.js';
import { RotationsController } from './rotations.controller.js';
import { RotationsJobsService } from './rotations-jobs.service.js';
import { RotationsService } from './rotations.service.js';

@Module({
  imports: [ChatModule, MembersModule],
  controllers: [ChoresController, ChoreSwapsController, RotationsController],
  providers: [
    ChoresService,
    ChoreSubmissionsService,
    ChoreSwapsService,
    RotationsService,
    RotationsJobsService,
  ],
})
export class ChoresModule {}
