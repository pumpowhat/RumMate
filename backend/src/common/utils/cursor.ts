import { BadRequestException } from '@nestjs/common';
import { isISO8601, isUUID } from 'class-validator';

export interface CursorPosition {
  createdAt: string;
  id: string;
}

const utcIsoDate = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?Z$/;

export function isCursorTimestamp(value: string): boolean {
  return utcIsoDate.test(value) && isISO8601(value, { strict: true });
}

function isPosition(createdAt: string, id: string): boolean {
  return isCursorTimestamp(createdAt) && isUUID(id);
}

export function invalidCursor(): BadRequestException {
  return new BadRequestException({
    message: 'Invalid cursor',
    details: [
      { field: 'cursor', message: 'Use the nextCursor from a previous page' },
    ],
  });
}

export function encodeCursor({ createdAt, id }: CursorPosition): string {
  if (!isPosition(createdAt, id))
    throw new TypeError('Invalid cursor position');
  return Buffer.from(`${createdAt}|${id}`).toString('base64url');
}

export function decodeCursor(cursor: string): CursorPosition {
  if (cursor.length > 128 || !/^[A-Za-z\d_-]+$/.test(cursor))
    throw invalidCursor();
  const bytes = Buffer.from(cursor, 'base64url');
  const [createdAt, id, ...extra] = bytes.toString('utf8').split('|');
  if (
    !id ||
    extra.length ||
    bytes.toString('base64url') !== cursor ||
    !isPosition(createdAt, id)
  ) {
    throw invalidCursor();
  }
  return { createdAt, id };
}
