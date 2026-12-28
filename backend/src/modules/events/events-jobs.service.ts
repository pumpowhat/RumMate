import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron, CronExpression } from '@nestjs/schedule';
import { EventsService } from './events.service.js';

/** Scheduled F10 reminder job. */
@Injectable()
export class EventsJobsService {
  private readonly logger = new Logger(EventsJobsService.name);

  constructor(@Inject(EventsService) private readonly events: EventsService) {}

  // Every minute: reminders can be set as little as 1 minute ahead.
  @Cron(CronExpression.EVERY_MINUTE, {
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
