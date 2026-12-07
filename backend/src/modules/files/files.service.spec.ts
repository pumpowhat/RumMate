import { fileUrlKey } from './files.service.js';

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
