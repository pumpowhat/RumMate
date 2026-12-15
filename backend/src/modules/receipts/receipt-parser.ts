import { UnprocessableEntityException } from '@nestjs/common';
import {
  EXPENSE_CATEGORIES,
  type ExpenseCategory,
} from '../expenses/dto/expense.dto.js';
import { MAX_EXPENSE_AMOUNT } from '../expenses/dto/preview-split.dto.js';
import { currentLocalDate, isLocalDate } from '../stays/stay-days.js';

export interface ReceiptConfidence {
  total: number;
  date: number;
  store: number;
  category: number;
}

export interface ParsedReceipt {
  total: number;
  date: string | null;
  time: string | null;
  store: string | null;
  category: ExpenseCategory;
  confidence: ReceiptConfidence;
}

const LOCAL_TIME_RE = /^([01]\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/;
const MAX_STORE_LENGTH = 120;
const VALID_CATEGORIES = new Set<string>(EXPENSE_CATEGORIES);

function unreadable(): UnprocessableEntityException {
  return new UnprocessableEntityException('Receipt not readable');
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function clampConfidence(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

function parseCategory(value: unknown): ExpenseCategory {
  if (typeof value !== 'string') return 'OTHER';
  const normalized = value.trim().toUpperCase();
  return VALID_CATEGORIES.has(normalized)
    ? (normalized as ExpenseCategory)
    : 'OTHER';
}

function parseDate(value: unknown, today: string): string | null {
  if (typeof value !== 'string') return null;
  const trimmed = value.trim();
  if (!isLocalDate(trimmed) || trimmed > today) return null;
  return trimmed;
}

function parseTime(value: unknown, date: string | null): string | null {
  if (date === null || typeof value !== 'string') return null;
  const trimmed = value.trim();
  return LOCAL_TIME_RE.test(trimmed) ? trimmed : null;
}

function parseStore(value: unknown): string | null {
  if (typeof value !== 'string') return null;
  const trimmed = value.trim().replace(/\s+/g, ' ');
  return trimmed ? trimmed.slice(0, MAX_STORE_LENGTH) : null;
}

/**
 * Validates and normalizes JSON returned by a ReceiptReader (README §7.5).
 * Missing or non-positive totals and malformed JSON fail with 422 so no draft
 * is stored and the client falls back to manual expense entry.
 */
export function parseReceiptJson(
  rawText: string,
  today = currentLocalDate(),
): ParsedReceipt {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rawText);
  } catch {
    throw unreadable();
  }
  if (!isPlainObject(parsed)) {
    throw unreadable();
  }

  const total = parsed.total;
  if (
    typeof total !== 'number' ||
    !Number.isSafeInteger(total) ||
    total <= 0 ||
    total > MAX_EXPENSE_AMOUNT
  ) {
    throw unreadable();
  }

  const date = parseDate(parsed.date, today);
  const time = parseTime(parsed.time, date);
  const store = parseStore(parsed.store);
  const category = parseCategory(parsed.category);

  const rawConfidence = isPlainObject(parsed.confidence)
    ? parsed.confidence
    : {};
  const confidence: ReceiptConfidence = {
    total: clampConfidence(rawConfidence.total),
    date: clampConfidence(rawConfidence.date),
    store: clampConfidence(rawConfidence.store),
    category: clampConfidence(rawConfidence.category),
  };

  return { total, date, time, store, category, confidence };
}
