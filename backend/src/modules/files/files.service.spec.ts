import type { ConfigService } from '@nestjs/config';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import { FileUrlSigner } from './file-url-signer.js';
import { fileUrlKey } from './files.service.js';

function makeConfig(fileSecret?: string) {
  return {
    get: (key: keyof EnvironmentVariables) =>
      key === 'FILE_URL_SECRET' ? fileSecret : 'access-secret',
  } as unknown as ConfigService<EnvironmentVariables, true>;
}

describe('fileUrlKey', () => {
  it('uses FILE_URL_SECRET when it is set', () => {
    expect(fileUrlKey('file-secret', 'access-secret')).toEqual(
      Buffer.from('file-secret'),
    );
  });

  it('derives a 32-byte key that differs from the access-token secret', () => {
    const key = fileUrlKey(undefined, 'access-secret');
    expect(key).toHaveLength(32);
    expect(key.equals(Buffer.from('access-secret'))).toBe(false);
    expect(fileUrlKey('', 'access-secret')).toEqual(key);
    expect(fileUrlKey(undefined, 'other-secret').equals(key)).toBe(false);
  });
});

describe('FileUrlSigner', () => {
  const fileId = '00000000-0000-4000-8000-000000000042';

  it('signs and verifies download URLs until expiration', () => {
    const signer = new FileUrlSigner(makeConfig('file-secret'));
    const now = 1_700_000_000_000;
    const { url } = signer.signUrl(fileId, now);
    const parsed = new URL(url, 'http://localhost');
    const expires = parsed.searchParams.get('expires');
    const signature = parsed.searchParams.get('signature');

    expect(signer.verify(fileId, expires, signature, now + 1_000)).toBe(true);
    expect(signer.verify(fileId, expires, signature, Number(expires))).toBe(
      false,
    );
    expect(signer.verify('other-id', expires, signature, now + 1_000)).toBe(
      false,
    );
  });

  it('prefers signed avatarFileId URL over external avatarUrl', () => {
    const signer = new FileUrlSigner(makeConfig('file-secret'));
    const googleUrl = 'https://lh3.googleusercontent.com/a/photo';

    expect(signer.resolveAvatarUrl(null, googleUrl)).toBe(googleUrl);
    expect(signer.resolveAvatarUrl(null, null)).toBeNull();
    expect(signer.resolveAvatarUrl(fileId, googleUrl)).toMatch(
      new RegExp(
        `^/api/v1/files/${fileId}/content\\?expires=\\d+&signature=[0-9a-f]{64}$`,
      ),
    );
  });
});
