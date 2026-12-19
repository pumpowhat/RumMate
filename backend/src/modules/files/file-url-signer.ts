import { Inject, Injectable } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { createHmac, hkdfSync, timingSafeEqual } from 'node:crypto';
import type { EnvironmentVariables } from '../../config/env.validation.js';

export const FILE_LINK_LIFETIME_MS = 5 * 60 * 1000;
export const AVATAR_MAX_BYTES = 5 * 1024 * 1024;

@Injectable()
export class FileUrlSigner {
  private readonly signingKey: Buffer;

  constructor(
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    this.signingKey = fileUrlKey(
      config.get('FILE_URL_SECRET', { infer: true }),
      config.get('JWT_ACCESS_SECRET', { infer: true }),
    );
  }

  signUrl(id: string, now = Date.now()): { url: string; expiresAt: Date } {
    const expires = now + FILE_LINK_LIFETIME_MS;
    const signature = this.sign(id, expires).toString('hex');
    return {
      url: `/api/v1/files/${id}/content?expires=${expires}&signature=${signature}`,
      expiresAt: new Date(expires),
    };
  }

  verify(
    id: string,
    expires: unknown,
    signature: unknown,
    now = Date.now(),
  ): boolean {
    const expiration = typeof expires === 'string' ? Number(expires) : NaN;
    return (
      Number.isSafeInteger(expiration) &&
      expiration > now &&
      typeof signature === 'string' &&
      /^[0-9a-f]{64}$/.test(signature) &&
      timingSafeEqual(this.sign(id, expiration), Buffer.from(signature, 'hex'))
    );
  }

  /**
   * Returns a freshly signed download URL when the user has an uploaded avatar
   * file, otherwise preserves their external (e.g. Google) avatar URL.
   */
  resolveAvatarUrl(
    avatarFileId: string | null | undefined,
    avatarUrl: string | null | undefined,
  ): string | null {
    if (avatarFileId) return this.signUrl(avatarFileId).url;
    return avatarUrl ?? null;
  }

  private sign(id: string, expires: number): Buffer {
    return createHmac('sha256', this.signingKey)
      .update(`rummate:file-download:v1:${id}:${expires}`)
      .digest();
  }
}

/**
 * The key for file links: FILE_URL_SECRET when set, otherwise a separate key
 * derived from the access-token secret with HKDF, so a file link signature
 * can never be confused with or help forge an access token.
 */
export function fileUrlKey(
  fileUrlSecret: string | undefined,
  accessSecret: string,
): Buffer {
  if (fileUrlSecret) return Buffer.from(fileUrlSecret);
  return Buffer.from(
    hkdfSync('sha256', accessSecret, '', 'rummate:file-url-key:v1', 32),
  );
}
