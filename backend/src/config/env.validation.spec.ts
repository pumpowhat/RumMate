import 'reflect-metadata';
import { NodeEnv, validateEnv } from './env.validation.js';

describe('validateEnv', () => {
  const required = {
    DATABASE_URL: 'postgresql://roommate:roommate@localhost:5432/roommate',
    JWT_ACCESS_SECRET: 'test-access-secret',
  };

  it('applies defaults and converts numbers', () => {
    const env = validateEnv({ ...required, PORT: '4000' });
    expect(env.PORT).toBe(4000);
    expect(env.NODE_ENV).toBe(NodeEnv.Development);
    expect(env.JWT_ACCESS_TTL).toBe('15m');
    expect(env.JWT_REFRESH_TTL).toBe('30d');
  });

  it('fails fast when DATABASE_URL is missing', () => {
    expect(() =>
      validateEnv({ JWT_ACCESS_SECRET: required.JWT_ACCESS_SECRET }),
    ).toThrow(/DATABASE_URL/);
  });

  it.each([
    'postgresql://roommate:roommate@db:5432/roommate',
    'postgres://user:p%40ss@127.0.0.1/roommate?sslmode=disable',
  ])('accepts the PostgreSQL URL %s', (url) => {
    expect(validateEnv({ ...required, DATABASE_URL: url }).DATABASE_URL).toBe(
      url,
    );
  });

  it.each(['', '   ', 'not-a-postgresql-url', 'mysql://root@localhost/app'])(
    'rejects the DATABASE_URL %j',
    (url) => {
      expect(() => validateEnv({ ...required, DATABASE_URL: url })).toThrow(
        /DATABASE_URL/,
      );
    },
  );

  it('rejects an invalid port', () => {
    expect(() => validateEnv({ ...required, PORT: '70000' })).toThrow(/PORT/);
  });

  it('requires an access signing secret', () => {
    expect(() => validateEnv({ DATABASE_URL: required.DATABASE_URL })).toThrow(
      /JWT_ACCESS_SECRET/,
    );
  });

  it('rejects a duration without a unit', () => {
    expect(() => validateEnv({ ...required, JWT_ACCESS_TTL: '15' })).toThrow(
      /JWT_ACCESS_TTL/,
    );
  });

  it('rejects an invalid refresh duration', () => {
    expect(() => validateEnv({ ...required, JWT_REFRESH_TTL: '0d' })).toThrow(
      /JWT_REFRESH_TTL/,
    );
  });

  it('allows an empty Google Client ID for local development', () => {
    expect(
      validateEnv({ ...required, GOOGLE_CLIENT_ID: '' }).GOOGLE_CLIENT_ID,
    ).toBe('');
  });

  it('starts without SMTP but rejects a URL that is not SMTP', () => {
    expect(validateEnv({ ...required }).SMTP_URL).toBeUndefined();
    const empty = validateEnv({ ...required, SMTP_URL: '', MAIL_FROM: '' });
    expect(empty.SMTP_URL).toBeUndefined();
    expect(empty.MAIL_FROM).toBeUndefined();
    for (const SMTP_URL of [
      'smtps://an%40gmail.com:abcdefghijklmnop@smtp.gmail.com:465',
      'smtp://localhost:1025',
    ])
      expect(validateEnv({ ...required, SMTP_URL }).SMTP_URL).toBe(SMTP_URL);
    expect(() =>
      validateEnv({ ...required, SMTP_URL: 'https://mail.example.com' }),
    ).toThrow(/SMTP_URL/);
  });

  it('allows omitted or empty Gemini config so the server starts without OCR', () => {
    const omitted = validateEnv({ ...required });
    expect(omitted.GEMINI_API_KEY).toBeUndefined();
    expect(omitted.GEMINI_MODEL).toBeUndefined();

    const empty = validateEnv({
      ...required,
      GEMINI_API_KEY: '',
      GEMINI_MODEL: '',
    });
    expect(empty.GEMINI_API_KEY).toBe('');
    expect(empty.GEMINI_MODEL).toBe('');
  });

  it('applies default receipt scan rate limits and validates positive integers', () => {
    const defaults = validateEnv({ ...required });
    expect(defaults.RECEIPT_SCAN_LIMIT_PER_MINUTE).toBe(5);
    expect(defaults.RECEIPT_SCAN_LIMIT_PER_HOUR).toBe(30);

    const custom = validateEnv({
      ...required,
      RECEIPT_SCAN_LIMIT_PER_MINUTE: '10',
      RECEIPT_SCAN_LIMIT_PER_HOUR: '60',
    });
    expect(custom.RECEIPT_SCAN_LIMIT_PER_MINUTE).toBe(10);
    expect(custom.RECEIPT_SCAN_LIMIT_PER_HOUR).toBe(60);

    for (const bad of ['0', '-2', '1.5', 'abc']) {
      expect(() =>
        validateEnv({ ...required, RECEIPT_SCAN_LIMIT_PER_MINUTE: bad }),
      ).toThrow(/RECEIPT_SCAN_LIMIT_PER_MINUTE/);
      expect(() =>
        validateEnv({ ...required, RECEIPT_SCAN_LIMIT_PER_HOUR: bad }),
      ).toThrow(/RECEIPT_SCAN_LIMIT_PER_HOUR/);
    }
  });

  it('allows omitted or empty FILE_URL_SECRET while rejecting whitespace-only values', () => {
    expect(validateEnv({ ...required }).FILE_URL_SECRET).toBeUndefined();
    expect(
      validateEnv({ ...required, FILE_URL_SECRET: '' }).FILE_URL_SECRET,
    ).toBeUndefined();
    expect(
      validateEnv({ ...required, FILE_URL_SECRET: 'custom-file-secret' })
        .FILE_URL_SECRET,
    ).toBe('custom-file-secret');
    expect(() => validateEnv({ ...required, FILE_URL_SECRET: '   ' })).toThrow(
      /FILE_URL_SECRET/,
    );
  });
});
