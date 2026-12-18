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
import { EXPENSE_CATEGORIES } from '../expenses/dto/expense.dto.js';
import type { ReceiptReader, ReceiptReaderInput } from './receipt-reader.js';

export const GEMINI_TIMEOUT_MS = 15_000;
export const DEFAULT_GEMINI_MODEL = 'gemini-3.5-flash-lite';
export const GENAI_CLIENT_FACTORY = Symbol('GENAI_CLIENT_FACTORY');

export type GenAiClientFactory = (apiKey: string) => Pick<GoogleGenAI, 'models'>;

const RECEIPT_PROMPT = [
  'Read this receipt image (likely Vietnamese or English) and return JSON matching the schema.',
  '- total: final total amount paid in whole VND (integer > 0, no separators; e.g. 245.000 đ -> 245000, 125k -> 125000). Return null if you cannot determine a clear total.',
  '- date: receipt purchase date in YYYY-MM-DD, or null if unreadable.',
  '- time: receipt purchase time in HH:MM (24-hour), or null if unreadable.',
  '- store: store or merchant name, or null if unreadable.',
  `- category: one of ${EXPENSE_CATEGORIES.join(', ')}.`,
  '- confidence: scores between 0 and 1 for total, date, store, and category.',
].join('\n');

const RECEIPT_RESPONSE_SCHEMA: Schema = {
  type: Type.OBJECT,
  properties: {
    total: {
      type: Type.INTEGER,
      nullable: true,
      description:
        'Final total paid in whole VND (integer > 0), or null if unreadable.',
    },
    date: {
      type: Type.STRING,
      nullable: true,
      description: 'Purchase date in YYYY-MM-DD format, or null if unreadable.',
    },
    time: {
      type: Type.STRING,
      nullable: true,
      description: 'Purchase time in HH:MM 24-hour format, or null if unreadable.',
    },
    store: {
      type: Type.STRING,
      nullable: true,
      description: 'Merchant or store name, or null if unreadable.',
    },
    category: {
      type: Type.STRING,
      nullable: true,
      enum: [...EXPENSE_CATEGORIES],
      description: 'Suggested expense category.',
    },
    confidence: {
      type: Type.OBJECT,
      properties: {
        total: { type: Type.NUMBER },
        date: { type: Type.NUMBER },
        store: { type: Type.NUMBER },
        category: { type: Type.NUMBER },
      },
      required: ['total', 'date', 'store', 'category'],
    },
  },
  required: ['total', 'date', 'time', 'store', 'category', 'confidence'],
};

@Injectable()
export class GeminiReceiptReader implements ReceiptReader {
  private readonly logger = new Logger(GeminiReceiptReader.name);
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

  async read(input: ReceiptReaderInput): Promise<string> {
    const apiKey = this.config.get('GEMINI_API_KEY', { infer: true })?.trim();
    if (!apiKey) {
      throw new UnprocessableEntityException('Receipt not readable');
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
          RECEIPT_PROMPT,
        ],
        config: {
          responseMimeType: 'application/json',
          responseSchema: RECEIPT_RESPONSE_SCHEMA,
          httpOptions: { timeout: GEMINI_TIMEOUT_MS },
          abortSignal: controller.signal,
        },
      });
      request.catch(() => undefined);

      const response = await Promise.race([request, abortPromise]);
      const text = response.text?.trim();
      if (!text) {
        throw new UnprocessableEntityException('Receipt not readable');
      }
      return text;
    } catch (error) {
      if (error instanceof UnprocessableEntityException) throw error;
      this.logger.warn(
        `Gemini receipt OCR failed: ${error instanceof Error ? error.message : String(error)}`,
      );
      throw new UnprocessableEntityException('Receipt not readable');
    } finally {
      clearTimeout(timer);
    }
  }
}
