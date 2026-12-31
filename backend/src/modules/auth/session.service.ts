import { Inject, Injectable, UnauthorizedException } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { InjectDrizzle } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { and, eq, isNull, sql } from 'drizzle-orm';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { refreshTokens, users } from '../../database/schema/identity.js';
import { requireActiveUser } from '../users/users.service.js';
import type { TokenPairDto } from './auth.dto.js';

type UserIdentity = Pick<typeof users.$inferSelect, 'id' | 'systemRole'>;
type SessionToken = typeof refreshTokens.$inferSelect;
type RevocationReason = 'ROTATED' | 'REUSE' | 'LOGOUT' | 'PASSWORD_RESET';

const durationUnits = { s: 1000, m: 60_000, h: 3_600_000, d: 86_400_000 };

function hashToken(token: string): string {
  return createHash('sha256').update(token).digest('hex');
}

@Injectable()
export class SessionService {
  private readonly refreshTtlMs: number;

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(JwtService) private readonly jwt: JwtService,
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    const ttl = config.get('JWT_REFRESH_TTL', { infer: true });
    const unit = ttl.slice(-1) as keyof typeof durationUnits;
    this.refreshTtlMs = Number(ttl.slice(0, -1)) * durationUnits[unit];
  }

  async issue(
    tx: Transaction,
    user: UserIdentity,
    previous?: SessionToken,
  ): Promise<TokenPairDto> {
    const refreshToken = randomBytes(32).toString('base64url');
    const issuedAt = new Date();
    await tx.insert(refreshTokens).values({
      userId: user.id,
      tokenHash: hashToken(refreshToken),
      familyId: previous?.familyId ?? randomUUID(),
      replacedTokenId: previous?.id ?? null,
      issuedAt,
      expiresAt: new Date(issuedAt.getTime() + this.refreshTtlMs),
    });
    return {
      accessToken: await this.jwt.signAsync({
        sub: user.id,
        role: user.systemRole,
      }),
      refreshToken,
    };
  }

  async refresh(refreshToken: string): Promise<TokenPairDto> {
    const tokenHash = hashToken(refreshToken);
    const tokens = await this.db.transaction(async (tx) => {
      const owner = await this.lockTokenOwner(tx, tokenHash);
      if (!owner) return;
      const user = requireActiveUser(owner);
      const token = await this.findToken(tx, tokenHash);
      if (!token) return;

      // Check rotated predecessors even after their own expiration. Their
      // successor may still be usable because refresh extends the session.
      if (token.revokeReason === 'ROTATED') {
        await this.revokeFamily(tx, token, 'REUSE');
        return;
      }
      if (token.revokedAt || token.expiresAt.getTime() <= Date.now()) return;

      await tx
        .update(refreshTokens)
        .set(this.revocation('ROTATED'))
        .where(eq(refreshTokens.id, token.id));
      return this.issue(tx, user, token);
    });

    // Throw outside the transaction, after any reuse revocation has committed.
    if (!tokens) throw new UnauthorizedException('Invalid refresh token');
    return tokens;
  }

  async logout(refreshToken: string): Promise<void> {
    const tokenHash = hashToken(refreshToken);
    await this.db.transaction(async (tx) => {
      if (!(await this.lockTokenOwner(tx, tokenHash))) return;
      const token = await this.findToken(tx, tokenHash);
      if (token) await this.revokeFamily(tx, token, 'LOGOUT');
    });
  }

  /** Signs the user out everywhere. The caller holds the lock on the user. */
  async revokeAll(tx: Transaction, userId: string, reason: 'PASSWORD_RESET') {
    await tx
      .update(refreshTokens)
      .set(this.revocation(reason))
      .where(
        and(eq(refreshTokens.userId, userId), isNull(refreshTokens.revokedAt)),
      );
  }

  private async findToken(tx: Transaction, tokenHash: string) {
    const [token] = await tx
      .select()
      .from(refreshTokens)
      .where(eq(refreshTokens.tokenHash, tokenHash));
    return token;
  }

  private async lockTokenOwner(tx: Transaction, tokenHash: string) {
    const [owner] = await tx
      .select({
        id: users.id,
        systemRole: users.systemRole,
        status: users.status,
      })
      .from(refreshTokens)
      .innerJoin(users, eq(users.id, refreshTokens.userId))
      .where(eq(refreshTokens.tokenHash, tokenHash))
      .for('update', { of: users });
    return owner;
  }

  private revokeFamily(
    tx: Transaction,
    token: SessionToken,
    reason: 'REUSE' | 'LOGOUT',
  ) {
    return tx
      .update(refreshTokens)
      .set(this.revocation(reason))
      .where(
        and(
          eq(refreshTokens.userId, token.userId),
          eq(refreshTokens.familyId, token.familyId),
          isNull(refreshTokens.revokedAt),
        ),
      );
  }

  private revocation(revokeReason: RevocationReason) {
    return {
      revokeReason,
      revokedAt: sql`greatest(${refreshTokens.issuedAt}, clock_timestamp())`,
    };
  }
}
