import {
  createParamDecorator,
  SetMetadata,
  type ExecutionContext,
} from '@nestjs/common';
import type { AccessRequest, SystemRole } from '../guards/access.types.js';

export const IS_PUBLIC = Symbol('isPublic');
export const REQUIRED_ROLES = Symbol('requiredRoles');

export const Public = () => SetMetadata(IS_PUBLIC, true);
export const Roles = (...roles: SystemRole[]) =>
  SetMetadata(REQUIRED_ROLES, roles);

export const CurrentUser = createParamDecorator(
  (_data: unknown, context: ExecutionContext) =>
    context.switchToHttp().getRequest<AccessRequest>().user,
);
