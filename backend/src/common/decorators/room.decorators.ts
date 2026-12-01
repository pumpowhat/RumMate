import {
  applyDecorators,
  createParamDecorator,
  SetMetadata,
  UseGuards,
  type ExecutionContext,
} from '@nestjs/common';
import { ApiBearerAuth } from '@nestjs/swagger';
import type { AccessRequest, Permission } from '../guards/access.types.js';
import {
  PermissionGuard,
  REQUIRED_PERMISSION,
} from '../guards/permission.guard.js';
import { RoomMemberGuard } from '../guards/room-member.guard.js';

export const RequirePermission = (permission: Permission) =>
  SetMetadata(REQUIRED_PERMISSION, permission);

export const RoomScoped = (permission?: Permission) =>
  applyDecorators(
    UseGuards(RoomMemberGuard, PermissionGuard),
    ApiBearerAuth(),
    ...(permission === undefined ? [] : [RequirePermission(permission)]),
  );

export const CurrentMember = createParamDecorator(
  (_data: unknown, context: ExecutionContext) =>
    context.switchToHttp().getRequest<AccessRequest>().roomMember,
);
