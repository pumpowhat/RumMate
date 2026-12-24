import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron } from '@nestjs/schedule';
import { RecurringChargesService } from './recurring-charges.service.js';

/**
 * Scheduled F14 jobs (README §5.6). They run every hour, not once a day, so a
 * server that was off at midnight still bills on the right day; a run with
 * nothing to do changes nothing.
 */
@Injectable()
export class RecurringChargesJobsService {
  private readonly logger = new Logger(RecurringChargesJobsService.name);

  constructor(
    @Inject(RecurringChargesService)
    private readonly charges: RecurringChargesService,
  ) {}

  @Cron('0 5 * * * *', {
    name: 'recurring-charge-periods',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async runPeriods(): Promise<void> {
    const { posted, failed } = await this.charges.runPeriods();
    if (posted || failed)
      this.logger.log(`Posted ${posted} recurring periods (${failed} failed)`);
  }

  /** In the daytime only, so nobody is woken up. */
  @Cron('0 0 8-20 * * *', {
    name: 'recurring-charge-reminders',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async remind(): Promise<void> {
    await this.charges.remindUpcoming();
  }
}
