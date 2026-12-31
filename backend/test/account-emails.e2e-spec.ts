import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { and, eq, like } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  accountActionTokens,
  deviceTokens,
  refreshTokens,
  users,
} from '../src/database/schema/identity.js';
import { AccountEmailsService } from '../src/modules/auth/account-emails.service.js';
import type { MeDto, TokenPairDto } from '../src/modules/auth/auth.dto.js';
import { MAILER, type Mail } from '../src/modules/auth/mailer.js';

const MINUTE = 60_000;

describe('Account emails (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  const prefix = `account-emails-e2e-${randomUUID()}`;
  const password = 'old-password-1';
  const newPassword = 'new-password-2';
  const outbox: Mail[] = [];
  const mailer = {
    enabled: true,
    send: vi.fn((mail: Mail) => {
      outbox.push(mail);
      return Promise.resolve();
    }),
  };

  const auth = (path: string, body: object) =>
    request(app.getHttpServer()).post(`/api/v1/auth/${path}`).send(body);
  const resend = (accessToken: string) =>
    request(app.getHttpServer())
      .post('/api/v1/me/email-verification')
      .auth(accessToken, { type: 'bearer' });
  const me = async (accessToken: string) => {
    const { body } = await request(app.getHttpServer())
      .get('/api/v1/me')
      .auth(accessToken, { type: 'bearer' })
      .expect(200);
    return body as MeDto;
  };

  /** The code in the newest email to this address, once it arrives. */
  async function mailedCode(email: string, count: number) {
    const mails = await vi.waitFor(() => {
      const found = outbox.filter((mail) => mail.to === email);
      expect(found).toHaveLength(count);
      return found;
    });
    return /[A-Z0-9]{4}-[A-Z0-9]{4}/.exec(mails.at(-1)!.text)![0];
  }

  const register = (email: string) =>
    auth('register', { email, password, displayName: 'Nhật' });

  /** An account that signed up with email and has not entered its code. */
  async function signUpWithCode(name: string) {
    const email = `${prefix}-${name}@example.com`;
    await register(email).expect(202, {
      emailVerificationRequired: true,
      codeSent: true,
    });
    const [{ id }] = await db
      .select({ id: users.id })
      .from(users)
      .where(eq(users.email, email));
    return { email, id, code: await mailedCode(email, 1) };
  }

  /** A signed-in account from before sign-up asked for a code. */
  async function signUp(name: string) {
    const email = `${prefix}-${name}@example.com`;
    mailer.enabled = false;
    const { body } = await register(email).expect(201);
    mailer.enabled = true;
    const session = body as TokenPairDto;
    const { id } = await me(session.accessToken);
    await resend(session.accessToken).expect(204);
    const code = await mailedCode(email, 1);
    return { email, session, code, id };
  }

  /** Moves the account's codes into the past, as if time went by. */
  const age = async (userId: string, ms: number) => {
    const rows = await db
      .select()
      .from(accountActionTokens)
      .where(eq(accountActionTokens.userId, userId));
    for (const row of rows)
      await db
        .update(accountActionTokens)
        .set({
          createdAt: new Date(row.createdAt.getTime() - ms),
          expiresAt: new Date(row.expiresAt.getTime() - ms),
        })
        .where(eq(accountActionTokens.id, row.id));
  };

  beforeAll(async () => {
    vi.stubEnv('JWT_ACCESS_SECRET', 'account-emails-e2e-only-signing-key');
    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({ imports: [AppModule] })
      .overrideProvider(MAILER)
      .useValue(mailer)
      .compile();
    app = module.createNestApplication();
    configureApp(app);
    db = app.get<Database>(getDrizzleToken());
    await app.init();
  });

  afterEach(() => {
    mailer.enabled = true;
  });

  afterAll(async () => {
    try {
      await db?.delete(users).where(like(users.email, `${prefix}-%`));
    } finally {
      await app?.close();
      vi.unstubAllEnvs();
    }
  });

  it('lets a new account in only after its emailed code', async () => {
    const { email, id, code } = await signUpWithCode('new');
    const login = (secret = password) =>
      auth('login', { email, password: secret });
    const sessions = () =>
      db.select().from(refreshTokens).where(eq(refreshTokens.userId, id));

    // The first code still works, so signing in at once sends no other.
    await login().expect(202, {
      emailVerificationRequired: true,
      codeSent: false,
    });
    await login('wrong-password-1').expect(401);
    await register(email).expect(409);

    await age(id, 2 * MINUTE);
    await login().expect(202, {
      emailVerificationRequired: true,
      codeSent: true,
    });
    const next = await mailedCode(email, 2);
    expect(await sessions()).toHaveLength(0);

    await auth('verify-email', { email, code }).expect(422);
    await auth('verify-email', { email, code: next }).expect(204);
    const { body } = await login().expect(200);
    expect((await me((body as TokenPairDto).accessToken)).emailVerified).toBe(
      true,
    );
  });

  it('lets the owner of the mailbox take over an unverified sign-up', async () => {
    const { email } = await signUpWithCode('taken');
    await auth('forgot-password', { email }).expect(204);
    const code = await mailedCode(email, 2);
    await auth('reset-password', { email, code, password: newPassword }).expect(
      204,
    );
    await auth('login', { email, password }).expect(401);
    await auth('login', { email, password: newPassword }).expect(200);
  });

  it('locks nobody out when the server stops sending email', async () => {
    const { email, id } = await signUpWithCode('smtp-off');
    await age(id, 2 * MINUTE);
    mailer.send.mockRejectedValueOnce(new Error('SMTP is down (test)'));
    await auth('login', { email, password }).expect(503);
    mailer.enabled = false;
    await auth('login', { email, password }).expect(200);
  });

  it('verifies an older account from its profile', async () => {
    const { email, session, code } = await signUp('verify');
    expect((await me(session.accessToken)).emailVerified).toBe(false);

    await auth('verify-email', { email, code: 'AAAA-AAAA' }).expect(422);
    // People type codes in lower case and without the dash.
    const typed = code.replace('-', ' ').toLowerCase();
    await auth('verify-email', { email, code: typed }).expect(204);
    expect((await me(session.accessToken)).emailVerified).toBe(true);

    await auth('verify-email', { email, code }).expect(422);
    await resend(session.accessToken).expect(409);
  });

  it('resets the password and signs out every device', async () => {
    const { email, session, id } = await signUp('reset');
    await db
      .insert(deviceTokens)
      .values({ userId: id, fcmToken: randomUUID() });
    await auth('forgot-password', { email: email.toUpperCase() }).expect(204);
    const code = await mailedCode(email, 2);

    await auth('reset-password', { email, code, password: 'short' }).expect(
      400,
    );
    await auth('reset-password', { email, code, password: newPassword }).expect(
      204,
    );

    await auth('login', { email, password }).expect(401);
    await auth('login', { email, password: newPassword }).expect(200);
    await auth('refresh', { refreshToken: session.refreshToken }).expect(401);
    const [old] = await db
      .select({ reason: refreshTokens.revokeReason })
      .from(refreshTokens)
      .where(
        and(
          eq(refreshTokens.userId, id),
          eq(refreshTokens.revokeReason, 'PASSWORD_RESET'),
        ),
      );
    expect(old).toBeDefined();
    expect(
      await db.select().from(deviceTokens).where(eq(deviceTokens.userId, id)),
    ).toEqual([]);
    // Reading the code proves the mailbox is theirs.
    expect((await me(session.accessToken)).emailVerified).toBe(true);
    await auth('reset-password', { email, code, password }).expect(422);
  });

  it('accepts a code only for its own purpose, account and time', async () => {
    const an = await signUp('an');
    const binh = await signUp('binh');
    await auth('forgot-password', { email: an.email }).expect(204);
    const code = await mailedCode(an.email, 2);

    const reset = (body: object) =>
      auth('reset-password', { password: newPassword, ...body });
    await reset({ email: binh.email, code }).expect(422);
    await reset({ email: an.email, code: an.code }).expect(422);
    await auth('verify-email', { email: an.email, code }).expect(422);
    await age(an.id, 16 * MINUTE);
    await reset({ email: an.email, code }).expect(422);
    await auth('login', { email: an.email, password }).expect(200);
  });

  it('keeps only the latest code and limits how many are sent', async () => {
    const { email, id } = await signUp('limit');
    await auth('forgot-password', { email }).expect(204);
    const first = await mailedCode(email, 2);
    // Too soon: accepted, so nothing is revealed, but nothing is sent.
    await auth('forgot-password', { email }).expect(204);

    await age(id, 2 * MINUTE);
    await auth('forgot-password', { email }).expect(204);
    const second = await mailedCode(email, 3);
    await auth('reset-password', {
      email,
      code: first,
      password: newPassword,
    }).expect(422);

    for (let sent = 4; sent <= 6; sent += 1) {
      await age(id, 2 * MINUTE);
      await auth('forgot-password', { email }).expect(204);
      await mailedCode(email, sent);
    }
    await age(id, 2 * MINUTE);
    await auth('forgot-password', { email }).expect(204);
    await new Promise((resolve) => setTimeout(resolve, 200));
    expect(outbox.filter((mail) => mail.to === email)).toHaveLength(6);
    expect(second).not.toBe(first);
  });

  it('answers the same for unknown and locked accounts, and sends nothing', async () => {
    const unknown = `${prefix}-nobody@example.com`;
    const locked = await signUp('locked');
    await db
      .update(users)
      .set({ status: 'LOCKED' })
      .where(eq(users.id, locked.id));
    await auth('forgot-password', { email: unknown }).expect(204);
    await auth('forgot-password', { email: locked.email }).expect(204);
    await new Promise((resolve) => setTimeout(resolve, 200));
    expect(outbox.filter((mail) => mail.to === unknown)).toHaveLength(0);
    expect(outbox.filter((mail) => mail.to === locked.email)).toHaveLength(1);
    await auth('reset-password', {
      email: unknown,
      code: 'ABCD-EFGH',
      password: newPassword,
    }).expect(422);
  });

  it('uses a code once when two requests arrive together', async () => {
    const { email } = await signUp('race');
    await auth('forgot-password', { email }).expect(204);
    const code = await mailedCode(email, 2);
    const results = await Promise.all(
      ['first-password-1', 'second-password-2'].map((next) =>
        auth('reset-password', { email, code, password: next }),
      ),
    );
    expect(
      results.map((result) => result.status).sort((a, b) => a - b),
    ).toEqual([204, 422]);
  });

  it('sends a new verification code at most once a minute', async () => {
    const { email, session, id, code } = await signUp('resend');
    await resend(session.accessToken).expect(429);
    await age(id, 2 * MINUTE);
    await resend(session.accessToken).expect(204);
    const next = await mailedCode(email, 2);
    await auth('verify-email', { email, code }).expect(422);

    await age(id, 2 * MINUTE);
    mailer.send.mockRejectedValueOnce(new Error('SMTP is down (test)'));
    await resend(session.accessToken).expect(503);
    // The failed one replaced it.
    await auth('verify-email', { email, code: next }).expect(422);
  });

  it('says so when the server cannot send email, but still signs people up', async () => {
    mailer.enabled = false;
    const email = `${prefix}-nosmtp@example.com`;
    const { body } = await register(email).expect(201);
    await auth('forgot-password', { email }).expect(503);
    await resend((body as TokenPairDto).accessToken).expect(503);
    expect(outbox.filter((mail) => mail.to === email)).toHaveLength(0);
  });

  it('deletes codes a day after they expire', async () => {
    const { id } = await signUp('cleanup');
    const codes = () =>
      db
        .select()
        .from(accountActionTokens)
        .where(eq(accountActionTokens.userId, id));
    const service = app.get(AccountEmailsService);
    await service.deleteExpired();
    expect(await codes()).toHaveLength(1);
    await age(id, 49 * 60 * MINUTE);
    await service.deleteExpired();
    expect(await codes()).toHaveLength(0);
  });
});
