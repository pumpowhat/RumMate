import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron } from '@nestjs/schedule';
import { RotationsService } from './rotations.service.js';

/** Scheduled F21 jobs (README §5.6). */
@Injectable()
export class RotationsJobsService {
  private readonly logger = new Logger(RotationsJobsService.name);

  constructor(
    @Inject(RotationsService) private readonly rotations: RotationsService,
  ) {}

  /** Keeps every rotation's upcoming turns created ahead of time. */
  @Cron('0 10 0 * * *', {
    name: 'chore-rotation-turns',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async createTurns(): Promise<void> {
    const { created, failed } = await this.rotations.createUpcomingTurns();
    this.logger.log(`Created ${created} rotation chores (${failed} failed)`);
  }

  /** Reminds members of the turns due before the next reminder. */
  @Cron('0 0 7 * * *', {
    name: 'chore-rotation-reminders',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async remind(): Promise<void> {
    await this.rotations.remindDueTurns();
  }
}
