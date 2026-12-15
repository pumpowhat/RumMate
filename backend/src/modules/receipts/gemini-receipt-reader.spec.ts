import 'reflect-metadata';
import { Logger } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import {
  DEFAULT_GEMINI_MODEL,
  GEMINI_TIMEOUT_MS,
  GeminiReceiptReader,
  type GenAiClientFactory,
} from './gemini-receipt-reader.js';

describe('GeminiReceiptReader', () => {
  const sample = { bytes: Buffer.from('fake-png'), mimeType: 'image/png' };

  afterEach(() => {
    vi.useRealTimers();
  });

  function makeReader(
    env: Partial<EnvironmentVariables>,
    factory: GenAiClientFactory,
  ) {
    return new GeminiReceiptReader(
      new ConfigService<EnvironmentVariables, true>(env),
      factory,
    );
  }

  it('throws 422 without calling Gemini when GEMINI_API_KEY is missing or blank', async () => {
    const generateContent = vi.fn();
    const factory: GenAiClientFactory = () => ({ models: { generateContent } as never });

    await expect(makeReader({}, factory).read(sample)).rejects.toMatchObject({
      status: 422,
      message: 'Receipt not readable',
    });
    await expect(
      makeReader({ GEMINI_API_KEY: '   ' }, factory).read(sample),
    ).rejects.toMatchObject({ status: 422 });
    expect(generateContent).not.toHaveBeenCalled();
  });

  it('sends base64 image with structured schema and returns JSON text', async () => {
    const payload = JSON.stringify({
      total: 120000,
      date: '2026-12-14',
      time: '09:15',
      store: 'Circle K',
      category: 'FOOD',
      confidence: { total: 0.9, date: 0.8, store: 0.85, category: 0.7 },
    });
    const generateContent = vi.fn(async () => ({ text: payload }));
    const factory = vi.fn<GenAiClientFactory>(() => ({
      models: { generateContent } as never,
    }));

    const reader = makeReader({ GEMINI_API_KEY: 'test-key' }, factory);
    await expect(reader.read(sample)).resolves.toBe(payload);

    expect(factory).toHaveBeenCalledWith('test-key');
    expect(generateContent).toHaveBeenCalledWith(
      expect.objectContaining({
        model: DEFAULT_GEMINI_MODEL,
        contents: [
          {
            inlineData: {
              data: sample.bytes.toString('base64'),
              mimeType: 'image/png',
            },
          },
          expect.any(String),
        ],
        config: expect.objectContaining({
          responseMimeType: 'application/json',
          responseSchema: expect.any(Object),
          httpOptions: { timeout: GEMINI_TIMEOUT_MS },
        }),
      }),
    );
  });

  it('uses GEMINI_MODEL when provided', async () => {
    const generateContent = vi.fn(async () => ({ text: '{"total":1000}' }));
    const reader = makeReader(
      { GEMINI_API_KEY: 'test-key', GEMINI_MODEL: 'gemini-2.5-flash-lite' },
      () => ({ models: { generateContent } as never }),
    );

    await expect(reader.read(sample)).resolves.toBe('{"total":1000}');
    expect(generateContent).toHaveBeenCalledWith(
      expect.objectContaining({ model: 'gemini-2.5-flash-lite' }),
    );
  });

  it('throws 422 when Gemini fails, returns empty text, or times out', async () => {
    const warn = vi
      .spyOn(Logger.prototype, 'warn')
      .mockImplementation(() => undefined);

    const failing = makeReader({ GEMINI_API_KEY: 'test-key' }, () => ({
      models: {
        generateContent: vi.fn(async () => {
          throw new Error('429 Resource exhausted');
        }),
      } as never,
    }));
    await expect(failing.read(sample)).rejects.toMatchObject({ status: 422 });

    const empty = makeReader({ GEMINI_API_KEY: 'test-key' }, () => ({
      models: {
        generateContent: vi.fn(async () => ({ text: '' })),
      } as never,
    }));
    await expect(empty.read(sample)).rejects.toMatchObject({ status: 422 });

    vi.useFakeTimers();
    const hanging = makeReader({ GEMINI_API_KEY: 'test-key' }, () => ({
      models: {
        generateContent: vi.fn(() => new Promise(() => undefined)),
      } as never,
    }));
    const pending = hanging.read(sample);
    const assertion = expect(pending).rejects.toMatchObject({ status: 422 });
    await vi.advanceTimersByTimeAsync(GEMINI_TIMEOUT_MS);
    await assertion;

    warn.mockRestore();
  });
});
