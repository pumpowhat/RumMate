import { readFile } from 'node:fs/promises';
import { Inject, Injectable, Logger } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { cert, initializeApp, type App } from 'firebase-admin/app';
import { getMessaging } from 'firebase-admin/messaging';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import type { PushMessage, PushSender } from './push-sender.js';

const goneCodes = new Set([
  'messaging/registration-token-not-registered',
  'messaging/invalid-registration-token',
  'messaging/invalid-argument',
]);

/**
 * Sends data-only FCM messages, so the app always builds the notification
 * itself (channel, grouping, deep link). Without a readable service account
 * file it logs once and sends nothing, so local runs need no Firebase project.
 */
@Injectable()
export class FcmPushSender implements PushSender {
  private readonly logger = new Logger(FcmPushSender.name);
  private app?: Promise<App | null>;

  constructor(
    @Inject(ConfigService)
    private readonly config: ConfigService<EnvironmentVariables, true>,
  ) {}

  async send(messages: PushMessage[]): Promise<string[]> {
    const app = await (this.app ??= this.init());
    if (!app || !messages.length) return [];
    const gone: string[] = [];
    // FCM accepts at most 500 messages per batch.
    for (let start = 0; start < messages.length; start += 500) {
      const batch = messages.slice(start, start + 500);
      const result = await getMessaging(app).sendEach(
        batch.map(({ token, data }) => ({
          token,
          data,
          android: { priority: 'high' as const, ttl: 86_400_000 },
        })),
      );
      result.responses.forEach((response, index) => {
        if (response.success) return;
        const code = response.error?.code ?? '';
        if (goneCodes.has(code)) gone.push(batch[index].token);
        else this.logger.warn(`FCM send failed: ${code}`);
      });
    }
    return gone;
  }

  private async init(): Promise<App | null> {
    const path = this.config.get('FIREBASE_CREDENTIALS_PATH', { infer: true });
    if (!path) {
      this.logger.warn('FIREBASE_CREDENTIALS_PATH is empty; pushes are off');
      return null;
    }
    try {
      const account = JSON.parse(await readFile(path, 'utf8')) as object;
      return initializeApp({ credential: cert(account) }, 'roommate-push');
    } catch (error) {
      this.logger.warn(
        `Cannot load Firebase credentials from ${path}; pushes are off (${(error as Error).message})`,
      );
      return null;
    }
  }
}
