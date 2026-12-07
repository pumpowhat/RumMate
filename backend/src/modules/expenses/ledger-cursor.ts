import { BadRequestException } from '@nestjs/common';
import { isISO8601, isUUID } from 'class-validator';
import { isLocalDate } from '../stays/stay-days.js';

/**
 * The expense ledger is ordered by `(spent_on DESC, created_at DESC, id DESC)`
 * to use `expenses_ledger_idx`, so its cursor adds `spentOn` to the
 * `createdAt|id` cursor of docs/api-conventions.md. Clients still pass
 * `nextCursor` back unchanged.
 */
export interface LedgerPosition {
  spentOn: string;
  createdAt: string;
  id: string;
}

const utcIsoDate = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?Z$/;

function isPosition({ spentOn, createdAt, id }: LedgerPosition): boolean {
  return (
    isLocalDate(spentOn) &&
    utcIsoDate.test(createdAt) &&
    isISO8601(createdAt, { strict: true }) &&
    isUUID(id)
  );
}

export function encodeLedgerCursor(position: LedgerPosition): string {
  if (!isPosition(position)) throw new TypeError('Invalid ledger position');
  const { spentOn, createdAt, id } = position;
  return Buffer.from(`${spentOn}|${createdAt}|${id}`).toString('base64url');
}

export function decodeLedgerCursor(cursor: string): LedgerPosition {
  const invalid = new BadRequestException({
    message: 'Invalid cursor',
    details: [
      { field: 'cursor', message: 'Use the nextCursor from a previous page' },
    ],
  });
  if (cursor.length > 128 || !/^[A-Za-z\d_-]+$/.test(cursor)) throw invalid;
  const bytes = Buffer.from(cursor, 'base64url');
  const [spentOn, createdAt, id, ...extra] = bytes.toString('utf8').split('|');
  const position = { spentOn, createdAt, id };
  if (
    !id ||
    extra.length ||
    bytes.toString('base64url') !== cursor ||
    !isPosition(position)
  ) {
    throw invalid;
  }
  return position;
}
