import {
  Inject,
  Injectable,
  Logger,
  Optional,
  UnprocessableEntityException,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { GoogleGenAI, Type, type Schema } from '@google/genai';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import {
  DEFAULT_GEMINI_MODEL,
  GEMINI_TIMEOUT_MS,
  GENAI_CLIENT_FACTORY,
  type GenAiClientFactory,
} from '../receipts/gemini-receipt-reader.js';
import type { MeterReader, MeterReaderInput } from './meter-reader.js';

const METER_PROMPT = [
  'Read this Vietnamese electricity (kWh) or water (m³) utility meter image and return JSON matching the schema.',
  '- Mechanical electricity meter: the black digits are the integer part and a red last digit is the tenths (e.g. 01418 black + 5 red -> 1418.5).',
  '- Digital LCD meter: use the total kWh register and ignore serial numbers, dates, and times.',
  '- Water meter: the black digits are whole m³ and the red digits are decimals if readable.',
  '- Drop leading zeros and use at most 3 decimal places.',
  '- If blurry, glared, or not a meter, return reading: null. Never guess.',
  '- detectedKind: ELECTRIC, WATER, or UNKNOWN.',
  '- confidence: score between 0 and 1.',
].join('\n');

const METER_RESPONSE_SCHEMA: Schema = {
  type: Type.OBJECT,
  properties: {
    reading: {
      type: Type.NUMBER,
      nullable: true,
      description:
        'Meter reading as a nonnegative number with at most 3 decimals, or null if unreadable.',
    },
    rawText: {
      type: Type.STRING,
      nullable: true,
      description:
        'Exact digits visible on the meter display, or null if unreadable.',
    },
    detectedKind: {
      type: Type.STRING,
      enum: ['ELECTRIC', 'WATER', 'UNKNOWN'],
      description: 'Detected utility meter type.',
    },
    confidence: {
      type: Type.NUMBER,
      description: 'Confidence score between 0 and 1.',
    },
  },
  required: ['reading', 'rawText', 'detectedKind', 'confidence'],
};

@Injectable()
export class GeminiMeterReader implements MeterReader {
  private readonly logger = new Logger(GeminiMeterReader.name);
  private readonly createClient: GenAiClientFactory;

  constructor(
    @Inject(ConfigService)
    private readonly config: ConfigService<EnvironmentVariables, true>,
    @Optional()
    @Inject(GENAI_CLIENT_FACTORY)
    clientFactory?: GenAiClientFactory,
  ) {
    this.createClient =
      clientFactory ?? ((apiKey: string) => new GoogleGenAI({ apiKey }));
  }

  async read(input: MeterReaderInput): Promise<string> {
    const apiKey = this.config.get('GEMINI_API_KEY', { infer: true })?.trim();
    if (!apiKey) {
      throw new UnprocessableEntityException('Meter not readable');
    }

    const model =
      this.config.get('GEMINI_MODEL', { infer: true })?.trim() ||
      DEFAULT_GEMINI_MODEL;

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), GEMINI_TIMEOUT_MS);
    const abortPromise = new Promise<never>((_, reject) => {
      controller.signal.addEventListener(
        'abort',
        () => reject(new Error('Gemini request timed out')),
        { once: true },
      );
    });

    try {
      const client = this.createClient(apiKey);
      const request = client.models.generateContent({
        model,
        contents: [
          {
            inlineData: {
              data: input.bytes.toString('base64'),
              mimeType: input.mimeType,
            },
          },
          METER_PROMPT,
        ],
        config: {
          responseMimeType: 'application/json',
          responseSchema: METER_RESPONSE_SCHEMA,
          httpOptions: { timeout: GEMINI_TIMEOUT_MS },
          abortSignal: controller.signal,
        },
      });
      request.catch(() => undefined);

      const response = await Promise.race([request, abortPromise]);
      const text = response.text?.trim();
      if (!text) {
        throw new UnprocessableEntityException('Meter not readable');
      }
      return text;
    } catch (error) {
      if (error instanceof UnprocessableEntityException) throw error;
      this.logger.warn(
        `Gemini meter OCR failed: ${error instanceof Error ? error.message : String(error)}`,
      );
      throw new UnprocessableEntityException('Meter not readable');
    } finally {
      clearTimeout(timer);
    }
  }
}
