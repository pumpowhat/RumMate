export const METER_READER = Symbol('METER_READER');

export interface MeterReaderInput {
  bytes: Buffer;
  mimeType: string;
}

export interface MeterReader {
  read(input: MeterReaderInput): Promise<string>;
}
