import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';

export const MAX_STOCK_QUANTITY = 999_999_999.999;

const DECIMAL_PATTERN =
  /^([+-])?(?:(\d+)(?:\.(\d*))?|\.(\d+))(?:[eE]([+-]?\d+))?$/;

export function toMillis(value: number | string): bigint {
  let raw: string;
  if (typeof value === 'number') {
    if (!Number.isFinite(value)) {
      throw new RangeError('Stock value must be finite');
    }
    raw = Object.is(value, -0) ? '0' : String(value);
  } else {
    raw = value.trim();
  }

  const match = DECIMAL_PATTERN.exec(raw);
  if (!match) {
    throw new TypeError(`Invalid numeric stock value: ${raw}`);
  }

  const [, sign, intA, fracA, fracB, expStr] = match;
  const intPart = intA ?? '0';
  const fracPart = fracA ?? fracB ?? '';
  const digits = intPart + fracPart;
  const exp = expStr ? Number(expStr) : 0;
  if (!Number.isSafeInteger(exp)) {
    throw new RangeError(`Exponent out of range in stock value: ${raw}`);
  }

  const shift = exp + 3 - fracPart.length;
  let magnitude: bigint;
  if (shift >= 0) {
    magnitude = BigInt(digits + '0'.repeat(shift));
  } else {
    const cut = digits.length + shift;
    const wholeDigits = cut > 0 ? digits.slice(0, cut) : '0';
    magnitude = BigInt(wholeDigits);
    if (cut >= 0 && cut < digits.length && digits[cut] >= '5') {
      magnitude += 1n;
    }
  }

  return sign === '-' && magnitude !== 0n ? -magnitude : magnitude;
}

const MAX_STOCK_MILLIS = toMillis(MAX_STOCK_QUANTITY);

export function formatNumeric(millis: bigint): string {
  const sign = millis < 0n ? '-' : '';
  const abs = millis < 0n ? -millis : millis;
  const whole = abs / 1000n;
  const frac = (abs % 1000n).toString().padStart(3, '0');
  return `${sign}${whole}.${frac}`;
}

export function fromMillis(millis: bigint): number {
  return millis === 0n ? 0 : Number(formatNumeric(millis));
}

export function applyStockDelta(
  current: string | number,
  delta: number,
): { ok: true; next: number; nextNumeric: string } | { ok: false } {
  if (!Number.isFinite(delta)) {
    return { ok: false };
  }
  const nextMillis = toMillis(current) + toMillis(delta);
  if (nextMillis < 0n || nextMillis > MAX_STOCK_MILLIS) {
    return { ok: false };
  }
  return {
    ok: true,
    next: fromMillis(nextMillis),
    nextNumeric: formatNumeric(nextMillis),
  };
}

export function isLowStock(
  quantity: string | number,
  minQuantity: string | number,
): boolean {
  return toMillis(quantity) < toMillis(minQuantity);
}

export function computeFillRatio(
  quantity: number,
  capacity: number | null,
): number | null {
  if (capacity === null || capacity <= 0) {
    return null;
  }
  return Math.min(1, Math.max(0, quantity / capacity));
}

export function hasInventoryManagePermission(
  actor: Pick<RoomMembership, 'role' | 'permissions'>,
): boolean {
  return (
    actor.role === 'OWNER' ||
    actor.permissions.includes(Permission.InventoryManage)
  );
}

export function canDecideAssetLoan(
  actor: Pick<RoomMembership, 'id' | 'role' | 'permissions'>,
  asset: { ownerMemberId: string | null },
): boolean {
  if (asset.ownerMemberId !== null) {
    return asset.ownerMemberId === actor.id;
  }
  return hasInventoryManagePermission(actor);
}

export function canBorrowAsset(
  actorId: string,
  asset: { ownerMemberId: string | null },
): boolean {
  return asset.ownerMemberId === null || asset.ownerMemberId !== actorId;
}

function formatCompactQuantity(value: number): string {
  return formatNumeric(toMillis(value)).replace(/\.?0+$/, '');
}

export function formatLowStockBody(item: {
  name: string;
  quantity: number;
  minQuantity: number;
  capacity: number | null;
  unit: string;
}): string {
  const qty = formatCompactQuantity(item.quantity);
  const min = formatCompactQuantity(item.minQuantity);
  const stock =
    item.capacity !== null
      ? `${qty}/${formatCompactQuantity(item.capacity)}`
      : qty;
  return `${item.name} còn ${stock} ${item.unit} (tối thiểu ${min} ${item.unit}). Đã tự thêm vào danh sách Cần mua.`;
}
