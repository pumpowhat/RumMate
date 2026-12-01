import { ServiceUnavailableException } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { Test, TestingModule } from '@nestjs/testing';
import { AppController } from './app.controller.js';
import { AppService, HEALTH_TIMEOUT_MS } from './app.service.js';

describe('AppController', () => {
  const db = { execute: vi.fn() };
  let appController: AppController;

  beforeEach(async () => {
    db.execute.mockReset();
    const app: TestingModule = await Test.createTestingModule({
      controllers: [AppController],
      providers: [AppService, { provide: getDrizzleToken(), useValue: db }],
    }).compile();

    appController = app.get(AppController);
  });

  it('reports ok when the database answers', async () => {
    db.execute.mockResolvedValue({ rows: [{ '?column?': 1 }] });
    await expect(appController.health()).resolves.toEqual({
      status: 'ok',
      database: 'up',
    });
  });

  it('returns 503 when the database does not answer in time', async () => {
    vi.useFakeTimers();
    try {
      db.execute.mockReturnValue(new Promise(() => {}));
      const result = expect(appController.health()).rejects.toBeInstanceOf(
        ServiceUnavailableException,
      );
      await vi.advanceTimersByTimeAsync(HEALTH_TIMEOUT_MS);
      await result;
    } finally {
      vi.useRealTimers();
    }
  });

  it('returns 503 when the database is unreachable', async () => {
    db.execute.mockRejectedValue(new Error('connect ECONNREFUSED'));
    await expect(appController.health()).rejects.toBeInstanceOf(
      ServiceUnavailableException,
    );
  });
});
