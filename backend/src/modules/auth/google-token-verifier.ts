import {
  Inject,
  Injectable,
  ServiceUnavailableException,
  UnauthorizedException,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { gaxios, OAuth2Client, type TokenPayload } from 'google-auth-library';
import type { EnvironmentVariables } from '../../config/env.validation.js';

export type GoogleIdentity = Pick<
  TokenPayload,
  'sub' | 'email' | 'email_verified' | 'hd' | 'name' | 'picture'
>;

@Injectable()
export class GoogleTokenVerifier {
  constructor(
    @Inject(ConfigService)
    private readonly config: ConfigService<EnvironmentVariables, true>,
    @Inject(OAuth2Client) private readonly google: OAuth2Client,
  ) {}

  async verify(idToken: string): Promise<GoogleIdentity> {
    const audience = this.config.get('GOOGLE_CLIENT_ID', { infer: true });
    if (!audience) throw new ServiceUnavailableException();

    let payload: TokenPayload | undefined;
    try {
      const ticket = await this.google.verifyIdToken({ idToken, audience });
      payload = ticket.getPayload();
    } catch (error) {
      // The library uses Gaxios for certificate downloads. Network failures
      // should be retryable and should not look like rejected credentials.
      if (error instanceof gaxios.GaxiosError) {
        throw new ServiceUnavailableException();
      }
      throw new UnauthorizedException('Invalid Google ID token');
    }
    if (
      !payload?.sub?.trim() ||
      payload.sub.includes('\0') ||
      !Number.isInteger(payload.exp) ||
      payload.exp <= Math.floor(Date.now() / 1000)
    ) {
      throw new UnauthorizedException('Invalid Google ID token');
    }
    return payload;
  }
}
