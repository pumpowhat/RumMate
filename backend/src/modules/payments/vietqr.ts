/**
 * VietQR payloads (NAPAS 247 interbank transfer, EMVCo merchant-presented QR).
 *
 * The server builds the payload itself and renders it with `qrcode`, so a
 * member's bank account is never sent to a third-party QR service. Any
 * Vietnamese banking app reads the QR and fills in the bank, the account, the
 * amount and the transfer message.
 */

/** NAPAS banks a member can receive money at: short name and 6-digit BIN. */
export const VIETQR_BANKS = [
  { bin: '970436', code: 'VCB', name: 'Vietcombank' },
  { bin: '970415', code: 'ICB', name: 'VietinBank' },
  { bin: '970418', code: 'BIDV', name: 'BIDV' },
  { bin: '970405', code: 'VBA', name: 'Agribank' },
  { bin: '970407', code: 'TCB', name: 'Techcombank' },
  { bin: '970422', code: 'MB', name: 'MB Bank' },
  { bin: '970416', code: 'ACB', name: 'ACB' },
  { bin: '970432', code: 'VPB', name: 'VPBank' },
  { bin: '970423', code: 'TPB', name: 'TPBank' },
  { bin: '970403', code: 'STB', name: 'Sacombank' },
  { bin: '970437', code: 'HDB', name: 'HDBank' },
  { bin: '970441', code: 'VIB', name: 'VIB' },
  { bin: '970443', code: 'SHB', name: 'SHB' },
  { bin: '970431', code: 'EIB', name: 'Eximbank' },
  { bin: '970426', code: 'MSB', name: 'MSB' },
  { bin: '970440', code: 'SEAB', name: 'SeABank' },
  { bin: '970448', code: 'OCB', name: 'OCB' },
  { bin: '970449', code: 'LPB', name: 'LPBank' },
  { bin: '970428', code: 'NAB', name: 'Nam A Bank' },
  { bin: '970409', code: 'BAB', name: 'Bac A Bank' },
  { bin: '970454', code: 'VCCB', name: 'BVBank' },
  { bin: '970412', code: 'PVCB', name: 'PVcomBank' },
  { bin: '970452', code: 'KLB', name: 'KienlongBank' },
  { bin: '546034', code: 'CAKE', name: 'CAKE by VPBank' },
] as const;

export type VietQrBank = (typeof VIETQR_BANKS)[number];

const BANK_BY_BIN = new Map<string, VietQrBank>(
  VIETQR_BANKS.map((bank) => [bank.bin, bank]),
);

export function findBank(bin: string): VietQrBank | undefined {
  return BANK_BY_BIN.get(bin);
}

/** NAPAS application ID and the "transfer to account" service code. */
const NAPAS_GUID = 'A000000727';
const SERVICE_TO_ACCOUNT = 'QRIBFTTA';
/** Longest transfer message banks accept in the QR. */
export const MAX_VIETQR_MESSAGE = 25;

export interface VietQrInput {
  bankBin: string;
  accountNumber: string;
  /** Whole VND; omitted for a QR the payer fills in. */
  amount?: number;
  message?: string;
}

/** One EMVCo field: 2-digit ID, 2-digit length, value. */
function field(id: string, value: string): string {
  if (value.length > 99) throw new Error(`VietQR field ${id} is too long`);
  return id + String(value.length).padStart(2, '0') + value;
}

/** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF), as EMVCo field 63 needs. */
export function crc16(text: string): string {
  let crc = 0xffff;
  for (const byte of Buffer.from(text, 'utf8')) {
    crc ^= byte << 8;
    for (let bit = 0; bit < 8; bit++) {
      crc = crc & 0x8000 ? ((crc << 1) ^ 0x1021) & 0xffff : (crc << 1) & 0xffff;
    }
  }
  return crc.toString(16).toUpperCase().padStart(4, '0');
}

/**
 * A transfer message banks accept: ASCII letters, digits and spaces only, at
 * most 25 characters. Vietnamese marks are dropped ("Bình" → "Binh").
 */
export function vietQrMessage(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .replace(/[^0-9A-Za-z ]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, MAX_VIETQR_MESSAGE)
    .trim();
}

/** The text encoded in the QR image. */
export function vietQrPayload({
  bankBin,
  accountNumber,
  amount,
  message,
}: VietQrInput): string {
  const beneficiary = field('00', bankBin) + field('01', accountNumber);
  const merchant =
    field('00', NAPAS_GUID) +
    field('01', beneficiary) +
    field('02', SERVICE_TO_ACCOUNT);
  const text = message ? vietQrMessage(message) : '';
  const body =
    field('00', '01') +
    // 12: dynamic QR (one transfer with a set amount); 11: static.
    field('01', amount ? '12' : '11') +
    field('38', merchant) +
    field('53', '704') +
    (amount ? field('54', String(amount)) : '') +
    field('58', 'VN') +
    (text ? field('62', field('08', text)) : '') +
    '6304';
  return body + crc16(body);
}
