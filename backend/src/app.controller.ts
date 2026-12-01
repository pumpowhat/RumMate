import { Controller, Get } from '@nestjs/common';
import { AppService, type HealthStatus } from './app.service.js';

@Controller()
export class AppController {
  constructor(private readonly appService: AppService) {}

  /** Liveness and database check, used by Docker and the demo setup. */
  @Get('health')
  health(): Promise<HealthStatus> {
    return this.appService.checkHealth();
  }
}
