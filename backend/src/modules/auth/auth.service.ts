import {
  ConflictException,
  Inject,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { argon2id, hash, verify } from 'argon2';
import { isEmail } from 'class-validator';
import { eq } from 'drizzle-orm';
import { DrizzleQueryError } from 'drizzle-orm/errors';
import { DatabaseError } from 'pg';
import type { Database, Transaction } from '../../database/database.types.js';
import { users } from '../../database/schema/identity.js';
import { requireActiveUser } from '../users/users.service.js';
import { AccountEmailsService } from './account-emails.service.js';
import {
  normalizeEmail,
  type LoginDto,
  type RegisterDto,
  type TokenPairDto,
  type VerificationRequiredDto,
} from './auth.dto.js';
import {
  GoogleTokenVerifier,
  type GoogleIdentity,
} from './google-token-verifier.js';
import { SessionService } from './session.service.js';

// An Argon2id hash of a discarded random value. Always do comparable
// password work when the email is unknown or the account is Google-only.
const dummyPasswordHash =
  '$argon2id$v=19$m=65536,t=3,p=4$2Z1HTPgB+zvOLghYV0N8Gw$kUJ1DnZrqOSHO3Ax6TpMuq6YHxwokdiVmEbGtsxCIRI';

@Injectable()
export class AuthService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(SessionService) private readonly sessions: SessionService,
    @Inject(GoogleTokenVerifier) private readonly google: GoogleTokenVerifier,
    @Inject(AccountEmailsService) private readonly emails: AccountEmailsService,
  ) {}

  /** Signs in at once only when the server cannot email a code. */
  async register({
    email,
    password,
    displayName,
  }: RegisterDto): Promise<TokenPairDto | VerificationRequiredDto> {
    const emailVerificationRequired = this.emails.enabled;
    const passwordHash = await hash(password, { type: argon2id });
    const { userId, tokens } = await this.db.transaction(async (tx) => {
      const [user] = await tx
        .insert(users)
        .values({ email, displayName, passwordHash, emailVerificationRequired })
        .onConflictDoNothing({ target: users.email })
        .returning({ id: users.id, systemRole: users.systemRole });
      if (!user) throw new ConflictException('Email is already registered');
      return {
        userId: user.id,
        tokens: emailVerificationRequired
          ? undefined
          : await this.sessions.issue(tx, user),
      };
    });
    this.emails.sendFirstVerification(userId);
    return tokens ?? { emailVerificationRequired: true, codeSent: true };
  }

  /** An account that never entered its sign-up code gets a new one instead. */
  async login({
    email,
    password,
  }: LoginDto): Promise<TokenPairDto | VerificationRequiredDto> {
    const [candidate] = await this.db
      .select({ id: users.id, passwordHash: users.passwordHash })
      .from(users)
      .where(eq(users.email, email));
    const valid = await verify(
      candidate?.passwordHash ?? dummyPasswordHash,
      password,
    );
    if (!candidate?.passwordHash || !valid) {
      throw new UnauthorizedException('Invalid email or password');
    }

    const tokens = await this.db.transaction(async (tx) => {
      const [user] = await tx
        .select()
        .from(users)
        .where(eq(users.id, candidate.id))
        .for('update');
      if (
        !user ||
        user.passwordHash !== candidate.passwordHash ||
        user.email !== email
      ) {
        throw new UnauthorizedException('Invalid email or password');
      }
      requireActiveUser(user);
      const needsCode =
        user.emailVerificationRequired &&
        !user.emailVerifiedAt &&
        this.emails.enabled;
      return needsCode ? undefined : this.sessions.issue(tx, user);
    });
    return (
      tokens ?? {
        emailVerificationRequired: true,
        codeSent: await this.emails.sendVerification(candidate.id),
      }
    );
  }

  async loginWithGoogle(idToken: string) {
    const identity = await this.google.verify(idToken);
    try {
      return await this.db.transaction(async (tx) =>
        this.sessions.issue(
          tx,
          requireActiveUser(await this.resolveGoogleUser(tx, identity)),
        ),
      );
    } catch (error) {
      // A competing request can link this subject to another email while we
      // hold the email row lock. Resolve the verified subject after rollback.
      if (
        !(error instanceof DrizzleQueryError) ||
        !(error.cause instanceof DatabaseError) ||
        error.cause.constraint !== 'users_google_sub_key'
      ) {
        throw error;
      }
      return this.db.transaction(async (tx) =>
        this.sessions.issue(
          tx,
          requireActiveUser(await this.findGoogleUser(tx, identity.sub)),
        ),
      );
    }
  }

  private async resolveGoogleUser(tx: Transaction, identity: GoogleIdentity) {
    const { sub, email_verified: emailVerified, hd: hostedDomain } = identity;
    const linked = await this.findGoogleUser(tx, sub);
    if (linked) return linked;

    const email = normalizeEmail(identity.email ?? '');
    if (email.length > 254 || !isEmail(email)) {
      throw new UnauthorizedException('Google account has no usable email');
    }
    const emailIsAuthoritative =
      emailVerified === true &&
      (email.endsWith('@gmail.com') || Boolean(hostedDomain));

    if (emailVerified === true) {
      const name = identity.name?.replaceAll('\0', '').trim();
      const displayName = Array.from(
        name || email.slice(0, email.lastIndexOf('@')),
      )
        .slice(0, 100)
        .join('');
      const picture = identity.picture;
      const avatarUrl =
        picture?.startsWith('https://') && !picture.includes('\0')
          ? picture
          : null;
      const [created] = await tx
        .insert(users)
        .values({
          googleSub: sub,
          email,
          displayName,
          avatarUrl,
          emailVerifiedAt: emailIsAuthoritative ? new Date() : null,
        })
        .onConflictDoNothing()
        .returning();
      if (created) return created;

      const concurrentlyLinked = await this.findGoogleUser(tx, sub);
      if (concurrentlyLinked) return concurrentlyLinked;
    }

    const [existing] = await tx
      .select()
      .from(users)
      .where(eq(users.email, email))
      .for('update');
    if (!existing)
      throw new UnauthorizedException('Google account has no verified email');
    if (existing.googleSub === sub) return existing;
    if (
      existing.googleSub ||
      !existing.emailVerifiedAt ||
      !emailIsAuthoritative
    ) {
      throw new ConflictException(
        'Email is already registered. Use your existing sign-in method',
      );
    }

    requireActiveUser(existing);
    await tx
      .update(users)
      .set({ googleSub: sub })
      .where(eq(users.id, existing.id));
    return existing;
  }

  private async findGoogleUser(tx: Transaction, googleSub: string) {
    const [user] = await tx
      .select()
      .from(users)
      .where(eq(users.googleSub, googleSub))
      .for('update');
    return user;
  }
}
