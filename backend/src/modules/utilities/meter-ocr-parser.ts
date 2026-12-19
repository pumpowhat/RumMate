import type { MeterOcrWarning, UtilityKind } from './utilities.dto.js';

export type DetectedMeterKind = UtilityKind | 'UNKNOWN';

export interface ParsedMeterReading {
  reading: number | null;
  rawText: string | null;
  detectedKind: DetectedMeterKind;
  confidence: number;
}

const MAX_METER_READING = 999_999_999_999.999;

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function clampConfidence(value: unknown): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

function parseDetectedKind(value: unknown): DetectedMeterKind {
  if (typeof value !== 'string') return 'UNKNOWN';
  const normalized = value.trim().toUpperCase();
  if (normalized === 'ELECTRIC' || normalized === 'WATER') {
    return normalized;
  }
  return 'UNKNOWN';
}

function parseReading(value: unknown): number | null {
  if (
    typeof value !== 'number' ||
    !Number.isFinite(value) ||
    value < 0 ||
    value > MAX_METER_READING
  ) {
    return null;
  }
  return Math.round(value * 1000) / 1000;
}

function parseRawText(value: unknown): string | null {
  if (typeof value !== 'string') return null;
  const trimmed = value.trim();
  return trimmed ? trimmed : null;
}

export function parseMeterJson(raw: string): ParsedMeterReading {
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return {
      reading: null,
      rawText: null,
      detectedKind: 'UNKNOWN',
      confidence: 0,
    };
  }
  if (!isPlainObject(parsed)) {
    return {
      reading: null,
      rawText: null,
      detectedKind: 'UNKNOWN',
      confidence: 0,
    };
  }

  return {
    reading: parseReading(parsed.reading),
    rawText: parseRawText(parsed.rawText),
    detectedKind: parseDetectedKind(parsed.detectedKind),
    confidence: clampConfidence(parsed.confidence),
  };
}

export function meterWarnings(input: {
  kind: UtilityKind;
  reading: number;
  detectedKind: DetectedMeterKind;
  confidence: number;
  previousEnd: number | null;
  recentUsages: number[];
}): MeterOcrWarning[] {
  const warnings: MeterOcrWarning[] = [];
  if (input.confidence < 0.7) {
    warnings.push('LOW_CONFIDENCE');
  }
  if (input.detectedKind !== 'UNKNOWN' && input.detectedKind !== input.kind) {
    warnings.push('KIND_MISMATCH');
  }
  if (input.previousEnd !== null && input.reading < input.previousEnd) {
    warnings.push('BELOW_PREVIOUS');
  }
  if (
    input.previousEnd !== null &&
    input.reading >= input.previousEnd &&
    input.recentUsages.length >= 2
  ) {
    const avg =
      input.recentUsages.reduce((sum, u) => sum + u, 0) /
      input.recentUsages.length;
    if (avg > 0 && input.reading - input.previousEnd > 2.5 * avg) {
      warnings.push('UNUSUAL_SPIKE');
    }
  }
  return warnings;
}
