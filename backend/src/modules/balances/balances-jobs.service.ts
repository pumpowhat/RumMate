import { Inject, Injectable, Logger } from '@nestjs/common';
import { Cron } from '@nestjs/schedule';
import { currentLocalMonth } from '../stays/stay-days.js';
import { BalancesService } from './balances.service.js';

/** The month before `month` (`YYYY-MM`), as `YYYY-MM`. */
export function previousMonth(month: string): string {
  const [year, monthNumber] = month.split('-').map(Number);
  const date = new Date(Date.UTC(year, monthNumber - 2, 1));
  return date.toISOString().slice(0, 7);
}

/** The scheduled F16 jobs of README §5.3. */
@Injectable()
export class BalancesJobsService {
  private readonly logger = new Logger(BalancesJobsService.name);

  constructor(
    @Inject(BalancesService) private readonly balances: BalancesService,
  ) {}

  /** 00:30 on the 1st: records how each room stood when last month ended. */
  @Cron('0 30 0 1 * *', {
    name: 'monthly-reconciliation',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async snapshotLastMonth(now = new Date()): Promise<void> {
    const month = previousMonth(currentLocalMonth(now));
    try {
      const saved = await this.balances.snapshotPeriod(month);
      this.logger.log(`Saved ${saved} reconciliations for ${month}`);
    } catch (error) {
      this.logger.error(error);
    }
  }

  /** 03:00 daily: reports balances that no longer match their ledger. */
  @Cron('0 0 3 * * *', {
    name: 'balance-consistency-check',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async checkConsistency(): Promise<void> {
    try {
      const drift = await this.balances.findDrift();
      for (const row of drift) {
        this.logger.warn(
          `Balance of member ${row.memberId} in room ${row.roomId} is ${row.stored}, ledger says ${row.ledger}`,
        );
      }
    } catch (error) {
      this.logger.error(error);
    }
  }
}
