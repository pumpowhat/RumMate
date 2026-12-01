import { BadRequestException } from '@nestjs/common';
import { decodeCursor, encodeCursor } from './cursor.js';

describe('list cursor', () => {
  const position = {
    createdAt: '2026-11-27T10:21:30.654321Z',
    id: '11111111-1111-4111-8111-111111111111',
  };

  it('round-trips the exact database timestamp and tie breaker', () => {
    const cursor = encodeCursor(position);
    expect(cursor).toMatch(/^[\w-]+$/);
    expect(decodeCursor(cursor)).toEqual(position);
  });

  it.each([
    '',
    '%%%%',
    'a',
    Buffer.from('2026-02-31T10:21:30Z|' + position.id).toString('base64url'),
    Buffer.from(position.createdAt + '|invalid-id').toString('base64url'),
    Buffer.from(position.createdAt + '|' + position.id + '|extra').toString(
      'base64url',
    ),
  ])('rejects a malformed cursor (%s)', (cursor) => {
    expect(() => decodeCursor(cursor)).toThrow(BadRequestException);
  });
});
