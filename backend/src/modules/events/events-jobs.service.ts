import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron } from '@nestjs/schedule';
import { EventsService } from './events.service.js';

/** Scheduled F10 reminder job. */
@Injectable()
export class EventsJobsService {
  private readonly logger = new Logger(EventsJobsService.name);

  constructor(@Inject(EventsService) private readonly events: EventsService) {}

  @Cron('0 */5 * * * *', {
    name: 'event-reminders',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async remindUpcomingEvents(): Promise<void> {
    const sent = await this.events.sendDueReminders();
    if (sent > 0) {
      this.logger.log(`Sent ${sent} event reminder(s)`);
    }
  }
}
