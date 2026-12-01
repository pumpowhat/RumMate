import {
  Inject,
  Injectable,
  type CanActivate,
  type ExecutionContext,
} from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import {
  OWNER_ONLY_PERMISSIONS,
  type AccessRequest,
  type Permission,
} from './access.types.js';

export const REQUIRED_PERMISSION = Symbol('requiredPermission');

@Injectable()
export class PermissionGuard implements CanActivate {
  constructor(@Inject(Reflector) private readonly reflector: Reflector) {}

  canActivate(context: ExecutionContext): boolean {
    const member = context
      .switchToHttp()
      .getRequest<AccessRequest>().roomMember;
    if (member?.status !== 'ACTIVE') return false;

    const required = this.reflector.getAllAndOverride<Permission>(
      REQUIRED_PERMISSION,
      [context.getHandler(), context.getClass()],
    );
    if (required === undefined || member.role === 'OWNER') return true;

    return (
      !OWNER_ONLY_PERMISSIONS.has(required) &&
      member.permissions.includes(required)
    );
  }
}
