import { BadRequestException } from '@nestjs/common';
import { decodeLedgerCursor, encodeLedgerCursor } from './ledger-cursor.js';

describe('ledger cursor', () => {
  const position = {
    spentOn: '2026-12-01',
    createdAt: '2026-12-07T08:30:00.123Z',
    id: '0b5f3d4e-1c2a-4b6d-8e9f-0a1b2c3d4e5f',
  };

  it('round-trips a position as URL-safe Base64', () => {
    const cursor = encodeLedgerCursor(position);
    expect(cursor).toMatch(/^[A-Za-z\d_-]+$/);
    expect(decodeLedgerCursor(cursor)).toEqual(position);
  });

  it('refuses to encode an invalid position', () => {
    expect(() =>
      encodeLedgerCursor({ ...position, spentOn: '2026-02-30' }),
    ).toThrow(TypeError);
  });

  it.each([
    ['garbage', 'not a cursor!'],
    [
      'a createdAt|id cursor',
      Buffer.from(`${position.createdAt}|${position.id}`).toString('base64url'),
    ],
    [
      'an extra part',
      Buffer.from(
        `${position.spentOn}|${position.createdAt}|${position.id}|x`,
      ).toString('base64url'),
    ],
    [
      'a bad date',
      Buffer.from(`2026-13-01|${position.createdAt}|${position.id}`).toString(
        'base64url',
      ),
    ],
  ])('rejects %s with 400', (_, cursor) => {
    expect(() => decodeLedgerCursor(cursor)).toThrow(BadRequestException);
  });
});
