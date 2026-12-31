import {
  createAccountCode,
  formatAccountCode,
  hashAccountCode,
  normalizeAccountCode,
} from './account-codes.js';

describe('account codes', () => {
  it('creates codes that are easy to copy by hand', () => {
    const codes = Array.from({ length: 200 }, createAccountCode);
    for (const code of codes) expect(code).toMatch(/^[A-HJKMNP-Z2-9]{8}$/);
    expect(new Set(codes).size).toBe(codes.length);
  });

  it('reads a code back the way people type it', () => {
    const code = createAccountCode();
    expect(normalizeAccountCode(formatAccountCode(code))).toBe(code);
    expect(normalizeAccountCode(' abcd - efgh ')).toBe('ABCDEFGH');
  });

  it('ties the stored hash to the purpose and the server secret', () => {
    const hash = hashAccountCode('secret', 'RESET_PASSWORD', 'ABCDEFGH');
    expect(hash).toMatch(/^[0-9a-f]{64}$/);
    expect(hash).toBe(hashAccountCode('secret', 'RESET_PASSWORD', 'ABCDEFGH'));
    expect(hash).not.toBe(
      hashAccountCode('secret', 'VERIFY_EMAIL', 'ABCDEFGH'),
    );
    expect(hash).not.toBe(
      hashAccountCode('other', 'RESET_PASSWORD', 'ABCDEFGH'),
    );
  });
});
