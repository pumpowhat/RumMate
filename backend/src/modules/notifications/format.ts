/** VND as people read it in notifications, e.g. `150.000 ₫`. */
export function formatVnd(amount: number): string {
  return `${amount.toLocaleString('vi-VN')} ₫`;
}
