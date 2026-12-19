import { describe, expect, it } from 'vitest';
import { meterWarnings, parseMeterJson } from './meter-ocr-parser.js';

describe('parseMeterJson', () => {
  it('parses integers, decimals with rounding, and numbers from leading-zero raw text', () => {
    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 1418,
          rawText: '01418',
          detectedKind: 'ELECTRIC',
          confidence: 0.95,
        }),
      ),
    ).toEqual({
      reading: 1418,
      rawText: '01418',
      detectedKind: 'ELECTRIC',
      confidence: 0.95,
    });

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 1418.5678,
          rawText: '  01418.568 ',
          detectedKind: 'water',
          confidence: 0.88,
        }),
      ),
    ).toEqual({
      reading: 1418.568,
      rawText: '01418.568',
      detectedKind: 'WATER',
      confidence: 0.88,
    });
  });

  it('returns null reading for negative, huge, NaN, or missing numbers', () => {
    expect(
      parseMeterJson(
        JSON.stringify({
          reading: -5,
          rawText: '-5',
          detectedKind: 'ELECTRIC',
          confidence: 0.9,
        }),
      ).reading,
    ).toBeNull();

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 1_000_000_000_000,
          rawText: '1000000000000',
          detectedKind: 'ELECTRIC',
          confidence: 0.9,
        }),
      ).reading,
    ).toBeNull();

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: '1418',
          rawText: '1418',
          detectedKind: 'ELECTRIC',
          confidence: 0.9,
        }),
      ).reading,
    ).toBeNull();
  });

  it('handles invalid JSON, non-objects, unknown kind, and clamps confidence', () => {
    expect(parseMeterJson('{not-json')).toEqual({
      reading: null,
      rawText: null,
      detectedKind: 'UNKNOWN',
      confidence: 0,
    });

    expect(parseMeterJson('[]')).toEqual({
      reading: null,
      rawText: null,
      detectedKind: 'UNKNOWN',
      confidence: 0,
    });

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 100,
          rawText: '   ',
          detectedKind: 'GAS',
          confidence: 1.8,
        }),
      ),
    ).toEqual({
      reading: 100,
      rawText: null,
      detectedKind: 'UNKNOWN',
      confidence: 1,
    });

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 100,
          rawText: null,
          detectedKind: 'ELECTRIC',
          confidence: -0.5,
        }),
      ).confidence,
    ).toBe(0);

    expect(
      parseMeterJson(
        JSON.stringify({
          reading: 100,
          rawText: null,
          detectedKind: 'ELECTRIC',
          confidence: 'high',
        }),
      ).confidence,
    ).toBe(0);
  });
});

describe('meterWarnings', () => {
  it('emits warnings in order for low confidence, kind mismatch, below previous, and unusual spike', () => {
    expect(
      meterWarnings({
        kind: 'ELECTRIC',
        reading: 950,
        detectedKind: 'WATER',
        confidence: 0.65,
        previousEnd: 1000,
        recentUsages: [100, 120],
      }),
    ).toEqual(['LOW_CONFIDENCE', 'KIND_MISMATCH', 'BELOW_PREVIOUS']);

    expect(
      meterWarnings({
        kind: 'ELECTRIC',
        reading: 1300,
        detectedKind: 'ELECTRIC',
        confidence: 0.9,
        previousEnd: 1000,
        recentUsages: [100, 100],
      }),
    ).toEqual(['UNUSUAL_SPIKE']);
  });

  it('does not emit spike warning when fewer than 2 history rows or detectedKind is UNKNOWN', () => {
    expect(
      meterWarnings({
        kind: 'WATER',
        reading: 500,
        detectedKind: 'UNKNOWN',
        confidence: 0.7,
        previousEnd: 100,
        recentUsages: [50],
      }),
    ).toEqual([]);
  });
});
