import 'reflect-metadata';
import { NodeEnv, validateEnv } from './env.validation.js';

describe('validateEnv', () => {
  const DATABASE_URL = 'postgresql://roommate:roommate@localhost:5432/roommate';

  it('applies defaults and converts numbers', () => {
    const env = validateEnv({ DATABASE_URL, PORT: '4000' });
    expect(env.PORT).toBe(4000);
    expect(env.NODE_ENV).toBe(NodeEnv.Development);
  });

  it('fails fast when DATABASE_URL is missing', () => {
    expect(() => validateEnv({})).toThrow(/DATABASE_URL/);
  });

  it.each([
    'postgresql://roommate:roommate@db:5432/roommate',
    'postgres://user:p%40ss@127.0.0.1/roommate?sslmode=disable',
  ])('accepts the PostgreSQL URL %s', (url) => {
    expect(validateEnv({ DATABASE_URL: url }).DATABASE_URL).toBe(url);
  });

  it.each(['', '   ', 'not-a-postgresql-url', 'mysql://root@localhost/app'])(
    'rejects the DATABASE_URL %j',
    (url) => {
      expect(() => validateEnv({ DATABASE_URL: url })).toThrow(/DATABASE_URL/);
    },
  );

  it('rejects an invalid port', () => {
    expect(() => validateEnv({ DATABASE_URL, PORT: '70000' })).toThrow(/PORT/);
  });
});
