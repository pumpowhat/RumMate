export const RECEIPT_READER = Symbol('RECEIPT_READER');

export interface ReceiptReaderInput {
  bytes: Buffer;
  mimeType: string;
}

export interface ReceiptReader {
  read(input: ReceiptReaderInput): Promise<string>;
}
