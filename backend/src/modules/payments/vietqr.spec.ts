import {
  crc16,
  findBank,
  VIETQR_BANKS,
  vietQrMessage,
  vietQrPayload,
} from './vietqr.js';

/** Splits EMVCo text into its `id → value` fields. */
function fields(text: string): Map<string, string> {
  const out = new Map<string, string>();
  let i = 0;
  while (i < text.length) {
    const id = text.slice(i, i + 2);
    const length = Number(text.slice(i + 2, i + 4));
    out.set(id, text.slice(i + 4, i + 4 + length));
    i += 4 + length;
  }
  return out;
}

describe('VietQR', () => {
  it('computes CRC-16/CCITT-FALSE', () => {
    // The standard check value of the algorithm.
    expect(crc16('123456789')).toBe('29B1');
    expect(crc16('')).toBe('FFFF');
  });

  it('encodes a dynamic transfer with the bank, account, amount and message', () => {
    const payload = vietQrPayload({
      bankBin: '970436',
      accountNumber: '0123456789',
      amount: 150_000,
      message: 'RM Bình trả Lan',
    });
    const top = fields(payload);
    expect(top.get('00')).toBe('01');
    expect(top.get('01')).toBe('12');
    expect(top.get('53')).toBe('704');
    expect(top.get('54')).toBe('150000');
    expect(top.get('58')).toBe('VN');
    expect(fields(top.get('62')!).get('08')).toBe('RM Binh tra Lan');

    const merchant = fields(top.get('38')!);
    expect(merchant.get('00')).toBe('A000000727');
    expect(merchant.get('02')).toBe('QRIBFTTA');
    const beneficiary = fields(merchant.get('01')!);
    expect(beneficiary.get('00')).toBe('970436');
    expect(beneficiary.get('01')).toBe('0123456789');

    // Field 63 is the CRC of everything before it, including "6304".
    expect(payload.slice(-8, -4)).toBe('6304');
    expect(payload.slice(-4)).toBe(crc16(payload.slice(0, -4)));
  });

  it('makes a static QR without amount or message', () => {
    const top = fields(
      vietQrPayload({ bankBin: '970422', accountNumber: 'ABC1234' }),
    );
    expect(top.get('01')).toBe('11');
    expect(top.has('54')).toBe(false);
    expect(top.has('62')).toBe(false);
  });

  it('keeps transfer messages to 25 plain ASCII characters', () => {
    expect(vietQrMessage('Đỗ Thị Hằng - tiền điện #12')).toBe(
      'Do Thi Hang tien dien 12',
    );
    expect(vietQrMessage('x'.repeat(40))).toHaveLength(25);
    expect(vietQrMessage('  ✨  ')).toBe('');
  });

  it('lists each bank once with a 6-digit BIN', () => {
    const bins = VIETQR_BANKS.map((bank) => bank.bin);
    expect(new Set(bins).size).toBe(bins.length);
    expect(bins.every((bin) => /^\d{6}$/.test(bin))).toBe(true);
    expect(findBank('970436')?.name).toBe('Vietcombank');
    expect(findBank('000000')).toBeUndefined();
  });
});
