import 'reflect-metadata';
import { ConfigService } from '@nestjs/config';
import { JwtService } from '@nestjs/jwt';
import { gaxios, OAuth2Client } from 'google-auth-library';
import { generateKeyPairSync } from 'node:crypto';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import { GoogleTokenVerifier } from './google-token-verifier.js';

describe('GoogleTokenVerifier', () => {
  const audience = 'rummate-test.apps.googleusercontent.com';
  const { privateKey, publicKey } = generateKeyPairSync('rsa', {
    modulusLength: 2048,
  });
  const kid = 'test-key';
  const signer = new JwtService({
    privateKey,
    signOptions: {
      algorithm: 'RS256',
      issuer: 'https://accounts.google.com',
      keyid: kid,
    },
  });
  const fetchCertificates = vi.fn(async () =>
    Response.json({ [kid]: publicKey.export({ format: 'pem', type: 'spki' }) }),
  );
  const verifier = (clientId?: string) =>
    new GoogleTokenVerifier(
      new ConfigService<EnvironmentVariables, true>({
        GOOGLE_CLIENT_ID: clientId,
      }),
      new OAuth2Client({
        transporter: new gaxios.Gaxios({
          fetchImplementation: fetchCertificates,
        }),
      }),
    );
  const sign = (aud: string, expiresIn: number) =>
    signer.sign({ sub: 'google-test-user' }, { audience: aud, expiresIn });

  beforeEach(() => fetchCertificates.mockClear());

  it('returns the signed identity for the configured audience', async () => {
    await expect(
      verifier(audience).verify(sign(audience, 60)),
    ).resolves.toMatchObject({
      sub: 'google-test-user',
    });
  });

  it('rejects an ID token issued to a different app', async () => {
    await expect(
      verifier(audience).verify(sign('different-app', 60)),
    ).rejects.toMatchObject({
      status: 401,
    });
  });

  it('rejects an expired token even within the Google library clock tolerance', async () => {
    await expect(
      verifier(audience).verify(sign(audience, -1)),
    ).rejects.toMatchObject({
      status: 401,
    });
  });

  it('returns 503 without fetching certificates when no audience is configured', async () => {
    await expect(verifier().verify(sign(audience, 60))).rejects.toMatchObject({
      status: 503,
    });
    expect(fetchCertificates).not.toHaveBeenCalled();
  });
});
