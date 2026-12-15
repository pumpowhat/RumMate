import { describe, expect, it } from 'vitest';
import { parseReceiptJson } from './receipt-parser.js';

describe('parseReceiptJson', () => {
  const today = '2026-12-15';

  it('parses and normalizes a valid receipt payload', () => {
    const raw = JSON.stringify({
      total: 245000,
      date: '2026-12-14',
      time: '18:30',
      store: '  WinMart   Plus  ',
      category: 'food',
      confidence: { total: 0.95, date: 0.85, store: 0.5, category: 0.9 },
    });

    expect(parseReceiptJson(raw, today)).toEqual({
      total: 245000,
      date: '2026-12-14',
      time: '18:30',
      store: 'WinMart Plus',
      category: 'FOOD',
      confidence: { total: 0.95, date: 0.85, store: 0.5, category: 0.9 },
    });
  });

  it('rejects malformed JSON and non-object payloads with 422', () => {
    for (const bad of ['{bad json', '[]', '"text"', '123', 'null']) {
      expect(() => parseReceiptJson(bad, today)).toThrow(/Receipt not readable/);
      try {
        parseReceiptJson(bad, today);
      } catch (error) {
        expect(error).toMatchObject({ status: 422 });
      }
    }
  });

  it.each([undefined, null, 0, -500, 12.5, '245000', 1_000_000_000_001])(
    'rejects invalid total %j with 422',
    (total) => {
      const raw = JSON.stringify({ total, category: 'FOOD' });
      expect(() => parseReceiptJson(raw, today)).toThrow(/Receipt not readable/);
    },
  );

  it('maps unknown categories to OTHER', () => {
    const raw = JSON.stringify({ total: 50000, category: 'ENTERTAINMENT' });
    expect(parseReceiptJson(raw, today).category).toBe('OTHER');
  });

  it('clamps confidence values to [0, 1] and defaults missing ones to 0', () => {
    const raw = JSON.stringify({
      total: 50000,
      confidence: { total: 1.8, date: -0.4, store: 'high' },
    });
    expect(parseReceiptJson(raw, today).confidence).toEqual({
      total: 1,
      date: 0,
      store: 0,
      category: 0,
    });
  });

  it('drops future or invalid dates and clears time when date is missing', () => {
    const future = JSON.stringify({
      total: 50000,
      date: '2026-12-16',
      time: '10:00',
    });
    expect(parseReceiptJson(future, today)).toMatchObject({
      date: null,
      time: null,
    });

    const badCalendar = JSON.stringify({
      total: 50000,
      date: '2026-02-30',
      time: '10:00',
    });
    expect(parseReceiptJson(badCalendar, today)).toMatchObject({
      date: null,
      time: null,
    });

    const missingDate = JSON.stringify({
      total: 50000,
      date: null,
      time: '10:00',
    });
    expect(parseReceiptJson(missingDate, today)).toMatchObject({
      date: null,
      time: null,
    });
  });

  it('drops invalid times and turns blank store names into null', () => {
    const raw = JSON.stringify({
      total: 50000,
      date: '2026-12-15',
      time: '25:99',
      store: '   ',
    });
    expect(parseReceiptJson(raw, today)).toMatchObject({
      date: '2026-12-15',
      time: null,
      store: null,
    });
  });
});
