import { BadRequestException } from '@nestjs/common';
import type { TariffTierInput } from './utilities.dto.js';

const SCALE = 1_000n;

export function milliUnits(value: number | string): bigint {
  const [whole, fraction = ''] = (
    typeof value === 'number' ? value.toFixed(3) : value
  ).split('.');
  return BigInt(whole) * SCALE + BigInt(fraction.padEnd(3, '0'));
}

export function asDecimal(milli: bigint): number {
  return Number(milli / SCALE) + Number(milli % SCALE) / Number(SCALE);
}

export function validateTiers(tiers: TariffTierInput[]): void {
  let boundary = 0n;
  for (const [index, tier] of tiers.entries()) {
    const lower = milliUnits(tier.lowerUsage);
    const upper = tier.upperUsage == null ? null : milliUnits(tier.upperUsage);
    if (
      lower !== boundary ||
      (upper === null
        ? index !== tiers.length - 1
        : upper <= lower || index === tiers.length - 1)
    ) {
      throw new BadRequestException(
        'Tiers must start at zero, be contiguous and end with an unlimited tier',
      );
    }
    if (upper !== null) boundary = upper;
  }
}

export function priceReading(
  startIndex: number | string,
  endIndex: number | string,
  bands: readonly TariffTierInput[],
) {
  const usage = milliUnits(endIndex) - milliUnits(startIndex);
  if (usage < 0n) {
    throw new BadRequestException('End index must be at least the start index');
  }

  let total = 0n;
  const breakdown = bands.flatMap((band, index) => {
    const lower = milliUnits(band.lowerUsage);
    if (usage <= lower) return [];
    const upper = band.upperUsage == null ? usage : milliUnits(band.upperUsage);
    const billed = (usage < upper ? usage : upper) - lower;
    const subtotal = billed * BigInt(band.unitPrice);
    total += subtotal;
    return [
      {
        tierNumber: index + 1,
        lowerUsage: band.lowerUsage,
        upperUsage: band.upperUsage ?? null,
        unitPrice: band.unitPrice,
        usage: asDecimal(billed),
        subtotal: asDecimal(subtotal),
      },
    ];
  });
  const amount = (total + SCALE / 2n) / SCALE;
  if (amount > BigInt(Number.MAX_SAFE_INTEGER)) {
    throw new BadRequestException('Utility amount is too large');
  }
  return { usage: asDecimal(usage), amount: Number(amount), breakdown };
}
