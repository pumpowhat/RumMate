import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron } from '@nestjs/schedule';
import { currentLocalDate } from '../stays/stay-days.js';
import { RotationsService } from './rotations.service.js';

/** Scheduled F21 chore rotation generator (README §7.8). */
@Injectable()
export class RotationsJobsService {
  private readonly logger = new Logger(RotationsJobsService.name);

  constructor(
    @Inject(RotationsService) private readonly rotations: RotationsService,
  ) {}

  /** Every Monday at 00:10 Vietnam time: generate the week's rotated chores. */
  @Cron('0 10 0 * * 1', {
    name: 'weekly-chore-rotation',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async generateWeeklyChores(now = new Date()): Promise<void> {
    const today = currentLocalDate(now);
    const { created, failed } = await this.rotations.generateForWeek(today);
    this.logger.log(
      `Generated ${created} rotated chores for week of ${today} (${failed} failed)`,
    );
  }
}
