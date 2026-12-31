import { createHmac, randomInt } from 'node:crypto';
import type { accountActionPurpose } from '../../database/schema/enums.js';

export type AccountAction = (typeof accountActionPurpose.enumValues)[number];

export const ACCOUNT_CODE_LENGTH = 8;

/** Without 0/O and 1/I/L, which people mix up when they copy a code by hand. */
const alphabet = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';

/** About 8.5e11 possible codes, too many to guess before one expires. */
export function createAccountCode(): string {
  return Array.from(
    { length: ACCOUNT_CODE_LENGTH },
    () => alphabet[randomInt(alphabet.length)],
  ).join('');
}

/** Accepts the code as people type it: lower case, with spaces or a dash. */
export function normalizeAccountCode(code: string): string {
  return code.replace(/[\s-]/g, '').toUpperCase();
}

/** `ABCD-EFGH`, easier to read in an email. */
export function formatAccountCode(code: string): string {
  return `${code.slice(0, 4)}-${code.slice(4)}`;
}

/**
 * What the database stores. A code is short enough to find from a plain hash,
 * so the hash is keyed with a server secret.
 */
export function hashAccountCode(
  secret: string,
  purpose: AccountAction,
  code: string,
): string {
  return createHmac('sha256', secret)
    .update(`account-action:${purpose}:${code}`)
    .digest('hex');
}
