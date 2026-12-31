import {
  ConflictException,
  HttpException,
  HttpStatus,
  Inject,
  Injectable,
  Logger,
  ServiceUnavailableException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { InjectDrizzle } from '@nestjs/drizzle';
import { Cron } from '@nestjs/schedule';
import { argon2id, hash } from 'argon2';
import { and, desc, eq, gt, isNull, lt, sql } from 'drizzle-orm';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  accountActionTokens,
  deviceTokens,
  users,
} from '../../database/schema/identity.js';
import { requireActiveUser } from '../users/users.service.js';
import {
  createAccountCode,
  formatAccountCode,
  hashAccountCode,
  type AccountAction,
} from './account-codes.js';
import type { AccountCodeDto, ResetPasswordDto } from './auth.dto.js';
import { MAILER, type Mail, type Mailer } from './mailer.js';
import { SessionService } from './session.service.js';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

const lifetime: Record<AccountAction, number> = {
  RESET_PASSWORD: 15 * MINUTE,
  VERIFY_EMAIL: 24 * HOUR,
};

/** Keeps anyone from filling a mailbox: a pause between codes and an hourly cap. */
const RESEND_AFTER = MINUTE;
const CODES_PER_HOUR = 5;

/**
 * Codes sent by email to reset a password or to prove that an address belongs
 * to the account (F1). They are typed into the app: mail clients drop links
 * with the app's own scheme, and the project has no website to link to.
 */
@Injectable()
export class AccountEmailsService {
  private readonly logger = new Logger(AccountEmailsService.name);
  private readonly secret: string;

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(SessionService) private readonly sessions: SessionService,
    @Inject(MAILER) private readonly mailer: Mailer,
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    this.secret = config.get('JWT_ACCESS_SECRET', { infer: true });
  }

  /**
   * Answers the same way, and just as fast, whether or not the email has an
   * account: the work goes on after the response.
   */
  requestPasswordReset(email: string): void {
    this.requireMailer();
    this.inBackground(async () => {
      const mail = await this.db.transaction(async (tx) => {
        const [user] = await tx
          .select()
          .from(users)
          .where(eq(users.email, email))
          .for('update');
        if (user?.status !== 'ACTIVE') return;
        const code = await this.issue(tx, user, 'RESET_PASSWORD');
        return code ? resetMail(user, code) : undefined;
      });
      if (mail) await this.mailer.send(mail);
    });
  }

  /** Sets a new password and signs out every device. */
  async resetPassword({ email, code, password }: ResetPasswordDto) {
    const passwordHash = await hash(password, { type: argon2id });
    await this.db.transaction(async (tx) => {
      const user = await this.consume(tx, 'RESET_PASSWORD', email, code);
      await tx
        .update(users)
        .set({
          passwordHash,
          // The code reached this mailbox, which is all verification asks for.
          emailVerifiedAt: user.emailVerifiedAt ?? new Date(),
        })
        .where(eq(users.id, user.id));
      await this.sessions.revokeAll(tx, user.id, 'PASSWORD_RESET');
      // Signing in registers the phone again.
      await tx.delete(deviceTokens).where(eq(deviceTokens.userId, user.id));
    });
  }

  /** Without SMTP nobody could enter a code, so none is asked for. */
  get enabled() {
    return this.mailer.enabled;
  }

  /** Welcomes a new account with its first code. Never fails the sign-up. */
  sendFirstVerification(userId: string): void {
    if (!this.mailer.enabled) return;
    this.inBackground(async () => {
      const mail = await this.prepareVerification(userId);
      if (mail) await this.mailer.send(mail);
    });
  }

  async resendVerification(userId: string): Promise<void> {
    if (!(await this.sendVerification(userId))) {
      throw new HttpException(
        'A code was sent recently. Try again later',
        HttpStatus.TOO_MANY_REQUESTS,
      );
    }
  }

  /** Sends a new code, or returns false if the account asked too often. */
  async sendVerification(userId: string): Promise<boolean> {
    this.requireMailer();
    const mail = await this.prepareVerification(userId);
    if (!mail) return false;
    try {
      await this.mailer.send(mail);
      return true;
    } catch (error) {
      this.logger.error(error);
      throw new ServiceUnavailableException('Email could not be sent');
    }
  }

  async verifyEmail({ email, code }: AccountCodeDto) {
    await this.db.transaction(async (tx) => {
      const user = await this.consume(tx, 'VERIFY_EMAIL', email, code);
      await tx
        .update(users)
        .set({ emailVerifiedAt: user.emailVerifiedAt ?? new Date() })
        .where(eq(users.id, user.id));
    });
  }

  @Cron('0 45 3 * * *', {
    name: 'delete-expired-account-codes',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async deleteExpired(now = new Date()): Promise<void> {
    await this.db
      .delete(accountActionTokens)
      .where(
        lt(accountActionTokens.expiresAt, new Date(now.getTime() - 24 * HOUR)),
      );
  }

  private prepareVerification(userId: string): Promise<Mail | undefined> {
    return this.db.transaction(async (tx) => {
      const [row] = await tx
        .select()
        .from(users)
        .where(eq(users.id, userId))
        .for('update');
      const user = requireActiveUser(row);
      if (user.emailVerifiedAt)
        throw new ConflictException('Email is already verified');
      const code = await this.issue(tx, user, 'VERIFY_EMAIL');
      return code ? verificationMail(user, code) : undefined;
    });
  }

  /**
   * Creates a code and invalidates the earlier ones. Returns nothing when the
   * account asked too often. The caller holds the lock on the user.
   */
  private async issue(
    tx: Transaction,
    user: { id: string; email: string },
    purpose: AccountAction,
  ) {
    const now = Date.now();
    const mine = and(
      eq(accountActionTokens.userId, user.id),
      eq(accountActionTokens.purpose, purpose),
    );
    const recent = await tx
      .select({ createdAt: accountActionTokens.createdAt })
      .from(accountActionTokens)
      .where(and(mine, gt(accountActionTokens.createdAt, new Date(now - HOUR))))
      .orderBy(desc(accountActionTokens.createdAt))
      .limit(CODES_PER_HOUR);
    const latest = recent[0]?.createdAt.getTime() ?? 0;
    if (recent.length >= CODES_PER_HOUR || latest > now - RESEND_AFTER) return;

    await tx
      .update(accountActionTokens)
      .set({ consumedAt: sql`clock_timestamp()` })
      .where(and(mine, isNull(accountActionTokens.consumedAt)));
    const code = createAccountCode();
    await tx.insert(accountActionTokens).values({
      userId: user.id,
      purpose,
      tokenHash: hashAccountCode(this.secret, purpose, code),
      emailAtIssue: user.email,
      createdAt: new Date(now),
      expiresAt: new Date(now + lifetime[purpose]),
    });
    return code;
  }

  /** Uses up a valid code and returns its locked user. */
  private async consume(
    tx: Transaction,
    purpose: AccountAction,
    email: string,
    code: string,
  ) {
    const [user] = await tx
      .select()
      .from(users)
      .where(eq(users.email, email))
      .for('update');
    if (user) {
      const [used] = await tx
        .update(accountActionTokens)
        .set({ consumedAt: sql`clock_timestamp()` })
        .where(
          and(
            eq(
              accountActionTokens.tokenHash,
              hashAccountCode(this.secret, purpose, code),
            ),
            eq(accountActionTokens.userId, user.id),
            eq(accountActionTokens.purpose, purpose),
            eq(accountActionTokens.emailAtIssue, user.email),
            isNull(accountActionTokens.consumedAt),
            gt(accountActionTokens.expiresAt, new Date()),
          ),
        )
        .returning({ id: accountActionTokens.id });
      if (used) return requireActiveUser(user);
    }
    throw new UnprocessableEntityException('Invalid or expired code');
  }

  private requireMailer() {
    if (!this.mailer.enabled)
      throw new ServiceUnavailableException('Email is not available');
  }

  private inBackground(work: () => Promise<void>) {
    work().catch((error: unknown) => this.logger.error(error));
  }
}

function resetMail(
  user: { email: string; displayName: string },
  code: string,
): Mail {
  return {
    to: user.email,
    subject: `${formatAccountCode(code)} là mã đặt lại mật khẩu RumMate`,
    text: `Chào ${user.displayName},

Mã đặt lại mật khẩu của bạn là: ${formatAccountCode(code)}

Nhập mã này trong ứng dụng RumMate trong vòng 15 phút. Sau khi đổi mật khẩu, bạn cần đăng nhập lại trên mọi thiết bị.

Nếu bạn không yêu cầu, hãy bỏ qua email này. Mật khẩu của bạn vẫn giữ nguyên. Đừng đưa mã cho bất kỳ ai.

RumMate`,
  };
}

function verificationMail(
  user: { email: string; displayName: string },
  code: string,
): Mail {
  return {
    to: user.email,
    subject: `${formatAccountCode(code)} là mã xác minh email RumMate`,
    text: `Chào ${user.displayName},

Mã xác minh email của bạn là: ${formatAccountCode(code)}

Nhập mã này trong ứng dụng RumMate trong vòng 24 giờ. Đừng đưa mã cho bất kỳ ai.

Nếu bạn không tạo tài khoản RumMate, hãy bỏ qua email này.

RumMate`,
  };
}
