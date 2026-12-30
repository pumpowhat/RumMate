import { describe, expect, it } from 'vitest';
import { Permission } from '../../common/guards/access.types.js';
import {
  MAX_STOCK_QUANTITY,
  applyStockDelta,
  canBorrowAsset,
  canDecideAssetLoan,
  computeFillRatio,
  formatLowStockBody,
  formatNumeric,
  fromMillis,
  hasInventoryManagePermission,
  isLowStock,
  toMillis,
} from './inventory.rules.js';

describe('inventory rules', () => {
  describe('milli-unit conversions and applyStockDelta', () => {
    it('exposes MAX_STOCK_QUANTITY matching numeric(15, 3)', () => {
      expect(MAX_STOCK_QUANTITY).toBe(999_999_999.999);
      expect(toMillis(MAX_STOCK_QUANTITY)).toBe(999_999_999_999n);
    });

    it('converts numbers and strings accurately to/from millis', () => {
      expect(toMillis('0.300')).toBe(300n);
      expect(toMillis(0.1)).toBe(100n);
      expect(toMillis(-0.201)).toBe(-201n);
      expect(fromMillis(3750n)).toBe(3.75);
      expect(fromMillis(0n)).toBe(0);
      expect(formatNumeric(0n)).toBe('0.000');
      expect(formatNumeric(3750n)).toBe('3.750');
    });

    it('avoids floating-point drift across sequential subtractions', () => {
      const step1 = applyStockDelta('0.300', -0.1);
      expect(step1).toEqual({ ok: true, next: 0.2, nextNumeric: '0.200' });
      if (!step1.ok) throw new Error('expected ok');

      const step2 = applyStockDelta(step1.nextNumeric, -0.2);
      expect(step2).toEqual({ ok: true, next: 0, nextNumeric: '0.000' });
    });

    it('rejects negative resulting stock and adds positive deltas cleanly', () => {
      expect(applyStockDelta('0.200', -0.201)).toEqual({ ok: false });
      expect(applyStockDelta('1.500', 2.25)).toEqual({
        ok: true,
        next: 3.75,
        nextNumeric: '3.750',
      });
      expect(applyStockDelta(MAX_STOCK_QUANTITY, 0.001)).toEqual({ ok: false });
    });
  });

  describe('isLowStock', () => {
    it('treats stock strictly below minQuantity as low stock', () => {
      expect(isLowStock(2, 3)).toBe(true);
      expect(isLowStock(3, 3)).toBe(false);
      expect(isLowStock(2.999, 3)).toBe(true);
      expect(isLowStock('2.999', '3.000')).toBe(true);
      expect(isLowStock(0, 0)).toBe(false);
    });
  });

  describe('computeFillRatio', () => {
    it('returns null when capacity is null and clamps ratios between 0 and 1', () => {
      expect(computeFillRatio(3, null)).toBeNull();
      expect(computeFillRatio(3, 6)).toBe(0.5);
      expect(computeFillRatio(12, 10)).toBe(1);
      expect(computeFillRatio(0, 10)).toBe(0);
    });
  });

  describe('permissions and loan rules', () => {
    const owner = { id: 'm-owner', role: 'OWNER' as const, permissions: [] };
    const manager = {
      id: 'm-manager',
      role: 'MEMBER' as const,
      permissions: [Permission.InventoryManage],
    };
    const member = {
      id: 'm-plain',
      role: 'MEMBER' as const,
      permissions: [],
    };
    const otherOwner = {
      id: 'm-other',
      role: 'MEMBER' as const,
      permissions: [],
    };

    it('checks inventory.manage permission', () => {
      expect(hasInventoryManagePermission(owner)).toBe(true);
      expect(hasInventoryManagePermission(manager)).toBe(true);
      expect(hasInventoryManagePermission(member)).toBe(false);
    });

    it('allows only personal owner to decide personal asset loans', () => {
      const personal = { ownerMemberId: otherOwner.id };
      expect(canDecideAssetLoan(otherOwner, personal)).toBe(true);
      expect(canDecideAssetLoan(owner, personal)).toBe(false);
      expect(canDecideAssetLoan(manager, personal)).toBe(false);
      expect(canDecideAssetLoan(member, personal)).toBe(false);
    });

    it('allows owner or inventory.manage to decide shared asset loans (including self-borrower)', () => {
      const shared = { ownerMemberId: null };
      expect(canDecideAssetLoan(owner, shared)).toBe(true);
      expect(canDecideAssetLoan(manager, shared)).toBe(true);
      expect(canDecideAssetLoan(member, shared)).toBe(false);
    });

    it('prevents borrowing own personal asset while allowing others and shared assets', () => {
      expect(canBorrowAsset(otherOwner.id, { ownerMemberId: otherOwner.id })).toBe(
        false,
      );
      expect(canBorrowAsset(member.id, { ownerMemberId: otherOwner.id })).toBe(
        true,
      );
      expect(canBorrowAsset(member.id, { ownerMemberId: null })).toBe(true);
      expect(canBorrowAsset(owner.id, { ownerMemberId: null })).toBe(true);
    });
  });

  describe('formatLowStockBody', () => {
    it('formats with capacity and trims trailing .000 decimals', () => {
      expect(
        formatLowStockBody({
          name: 'Giấy vệ sinh',
          quantity: 2,
          minQuantity: 3,
          capacity: 10,
          unit: 'cuộn',
        }),
      ).toBe(
        'Giấy vệ sinh còn 2/10 cuộn (tối thiểu 3 cuộn). Đã tự thêm vào danh sách Cần mua.',
      );
    });

    it('formats without capacity and keeps significant decimal digits', () => {
      expect(
        formatLowStockBody({
          name: 'Nước giặt',
          quantity: 1.5,
          minQuantity: 2.25,
          capacity: null,
          unit: 'lít',
        }),
      ).toBe(
        'Nước giặt còn 1.5 lít (tối thiểu 2.25 lít). Đã tự thêm vào danh sách Cần mua.',
      );
    });
  });
});
