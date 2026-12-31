import { Inject, Injectable } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { createTransport } from 'nodemailer';
import type { EnvironmentVariables } from '../../config/env.validation.js';

export interface Mail {
  to: string;
  subject: string;
  text: string;
}

/** Sends the account emails (F1). Tests replace it with a fake. */
export interface Mailer {
  /** False when the server has no SMTP account; nothing can be sent then. */
  readonly enabled: boolean;
  send(mail: Mail): Promise<void>;
}

export const MAILER = Symbol('MAILER');

const TIMEOUT_MS = 15_000;

@Injectable()
export class SmtpMailer implements Mailer {
  private readonly transport?: ReturnType<typeof createTransport>;
  private readonly from: string;

  constructor(
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    const url = config.get('SMTP_URL', { infer: true });
    this.from =
      config.get('MAIL_FROM', { infer: true }) ?? `RumMate <${sender(url)}>`;
    if (!url) return;
    this.transport = createTransport({
      url,
      connectionTimeout: TIMEOUT_MS,
      greetingTimeout: TIMEOUT_MS,
      socketTimeout: TIMEOUT_MS,
    });
  }

  get enabled() {
    return this.transport !== undefined;
  }

  async send(mail: Mail) {
    if (!this.transport) throw new Error('SMTP_URL is not set');
    await this.transport.sendMail({ from: this.from, ...mail });
  }
}

/** Providers such as Gmail only send from the account that signs in. */
function sender(url?: string) {
  const user = url ? decodeURIComponent(new URL(url).username) : '';
  return user.includes('@') ? user : 'no-reply@rummate.local';
}
