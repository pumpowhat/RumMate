import type { Request } from 'express';

export type SystemRole = 'USER' | 'ADMIN';

export interface AccessUser {
  sub: string;
  role: SystemRole;
}

export interface RoomMembership {
  id: string;
  roomId: string;
  userId: string;
  role: 'OWNER' | 'MEMBER';
  status: 'ACTIVE' | 'LEFT' | 'REMOVED';
  permissions: readonly string[];
}

export interface AccessRequest extends Request {
  user?: AccessUser;
  roomMember?: RoomMembership;
}

export enum Permission {
  ExpenseCreate = 'expense.create',
  PaymentApprove = 'payment.approve',
  FundManage = 'fund.manage',
  ChoreAssign = 'chore.assign',
  InventoryManage = 'inventory.manage',
  MemberApprove = 'member.approve',
  RoomManage = 'room.manage',
  MemberManage = 'member.manage',
}

export const OWNER_ONLY_PERMISSIONS: ReadonlySet<Permission> = new Set([
  Permission.RoomManage,
  Permission.MemberManage,
]);
