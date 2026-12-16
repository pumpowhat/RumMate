import { priceReading, validateTiers } from './utility-pricing.js';

const tiers = [
  { lowerUsage: 0, upperUsage: 100, unitPrice: 2_000 },
  { lowerUsage: 100, upperUsage: 200, unitPrice: 2_500 },
  { lowerUsage: 200, upperUsage: 300, unitPrice: 3_000 },
  { lowerUsage: 300, unitPrice: 3_500 },
];

describe('utility pricing', () => {
  it('applies the README’s 418 kWh example and only bills used bands', () => {
    expect(priceReading(1_000, 1_418, tiers)).toMatchObject({
      usage: 418,
      amount: 1_163_000,
      breakdown: [
        { usage: 100, subtotal: 200_000 },
        { usage: 100, subtotal: 250_000 },
        { usage: 100, subtotal: 300_000 },
        { usage: 118, subtotal: 413_000 },
      ],
    });
    expect(priceReading(100, 200, tiers).breakdown).toHaveLength(1);
  });

  it('rounds once, with halves up, and keeps decimal index differences exact', () => {
    const bands = [
      { lowerUsage: 0, upperUsage: 0.125, unitPrice: 2 },
      { lowerUsage: 0.125, unitPrice: 2 },
    ];
    expect(
      priceReading('999999999999.001', '999999999999.250', bands),
    ).toMatchObject({
      amount: 0,
      usage: 0.249,
    });
    expect(
      priceReading('999999999999.001', '999999999999.251', bands),
    ).toMatchObject({
      amount: 1,
      usage: 0.25,
      breakdown: [{ subtotal: 0.25 }, { subtotal: 0.25 }],
    });
    expect(priceReading(9, 9, tiers)).toEqual({
      usage: 0,
      amount: 0,
      breakdown: [],
    });
    expect(() => priceReading(9, 8, tiers)).toThrow('End index');
  });

  it('rejects gaps, overlaps, inverted bounds and a bounded last tier', () => {
    expect(() => validateTiers(tiers)).not.toThrow();
    for (const invalid of [
      [{ lowerUsage: 1, unitPrice: 1 }],
      [
        { lowerUsage: 0, upperUsage: 5, unitPrice: 1 },
        { lowerUsage: 4, unitPrice: 1 },
      ],
      [
        { lowerUsage: 0, upperUsage: 5, unitPrice: 1 },
        { lowerUsage: 6, unitPrice: 1 },
      ],
      [{ lowerUsage: 0, upperUsage: 5, unitPrice: 1 }],
      [
        { lowerUsage: 0, upperUsage: 0, unitPrice: 1 },
        { lowerUsage: 0, unitPrice: 1 },
      ],
    ]) {
      expect(() => validateTiers(invalid)).toThrow('Tiers must start at zero');
    }
  });
});
