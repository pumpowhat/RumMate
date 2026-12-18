import { Module } from '@nestjs/common';
import { ExpensesModule } from '../expenses/expenses.module.js';
import { FilesModule } from '../files/files.module.js';
import { MembersModule } from '../members/members.module.js';
import { GeminiMeterReader } from './gemini-meter-reader.js';
import { MeterOcrThrottlerGuard } from './meter-ocr-throttler.guard.js';
import { METER_READER } from './meter-reader.js';
import { UtilitiesController } from './utilities.controller.js';
import { UtilitiesService } from './utilities.service.js';

@Module({
  imports: [ExpensesModule, FilesModule, MembersModule],
  controllers: [UtilitiesController],
  providers: [
    UtilitiesService,
    MeterOcrThrottlerGuard,
    { provide: METER_READER, useClass: GeminiMeterReader },
  ],
})
export class UtilitiesModule {}
