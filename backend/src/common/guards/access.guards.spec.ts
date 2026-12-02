import 'reflect-metadata';
import { UnauthorizedException, type ExecutionContext } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { Reflector } from '@nestjs/core';
import { ExecutionContextHost } from '@nestjs/core/helpers/execution-context-host.js';
import { JwtService } from '@nestjs/jwt';
import { IS_PUBLIC, REQUIRED_ROLES } from '../decorators/auth.decorators.js';
import { JwtStrategy } from '../../modules/auth/jwt.strategy.js';
import {
  Permission,
  type AccessRequest,
  type RoomMembership,
} from './access.types.js';
import { JwtAuthGuard } from './jwt-auth.guard.js';
import { PermissionGuard, REQUIRED_PERMISSION } from './permission.guard.js';
import { RolesGuard } from './roles.guard.js';
import { RoomMemberGuard } from './room-member.guard.js';

const userId = '11111111-1111-4111-8111-111111111111';
const roomId = '22222222-2222-4222-8222-222222222222';
const member: RoomMembership = {
  id: '33333333-3333-4333-8333-333333333333',
  userId,
  roomId,
  role: 'MEMBER',
  status: 'ACTIVE',
  permissions: [],
};

function contextFor(
  request: Partial<AccessRequest>,
  metadata?: { key: symbol; value: unknown },
): ExecutionContext {
  const handler = () => undefined;
  if (metadata) Reflect.defineMetadata(metadata.key, metadata.value, handler);
  const context = new ExecutionContextHost(
    [request, {}],
    class TestController {},
    handler,
  );
  context.setType('http');
  return context;
}

describe('JwtAuthGuard', () => {
  const secret = 'guard-unit-access-secret';
  const signer = new JwtService({ secret });
  const guard = new JwtAuthGuard(new Reflector());

  beforeAll(() => {
    new JwtStrategy(new ConfigService({ JWT_ACCESS_SECRET: secret }), {
      findById: vi.fn().mockResolvedValue({
        id: userId,
        systemRole: 'USER',
        status: 'ACTIVE',
      }),
    });
  });

  const claims = { sub: userId, role: 'USER' };

  it('allows a public handler without a token', () => {
    expect(
      guard.canActivate(contextFor({}, { key: IS_PUBLIC, value: true })),
    ).toBe(true);
  });

  it('rejects requests without a token', async () => {
    await expect(
      guard.canActivate(contextFor({ headers: {} })),
    ).rejects.toBeInstanceOf(UnauthorizedException);
  });

  it.each([
    [
      'a wrong signature',
      () => signer.sign(claims, { secret: 'wrong-secret', expiresIn: 60 }),
    ],
    ['an expired token', () => signer.sign(claims, { expiresIn: -1 })],
    ['a token with no expiration', () => signer.sign(claims)],
    [
      'an unknown role',
      () => signer.sign({ ...claims, role: 'OWNER' }, { expiresIn: 60 }),
    ],
  ])('rejects %s', async (_label, token) => {
    const request = { headers: { authorization: `Bearer ${token()}` } };
    await expect(guard.canActivate(contextFor(request))).rejects.toBeInstanceOf(
      UnauthorizedException,
    );
  });

  it('attaches the user from a valid token', async () => {
    const request: Partial<AccessRequest> = {
      headers: {
        authorization: `Bearer ${signer.sign(claims, { expiresIn: 60 })}`,
      },
    };
    await expect(guard.canActivate(contextFor(request))).resolves.toBe(true);
    expect(request.user).toEqual(claims);
  });
});

describe('RoomMemberGuard', () => {
  const findActiveMember = vi.fn();
  const guard = new RoomMemberGuard({ findActiveMember });
  const request = () => ({
    params: { roomId },
    user: { sub: userId, role: 'USER' as const },
  });

  it('denies a caller who is not a member', async () => {
    findActiveMember.mockResolvedValueOnce(null);
    await expect(guard.canActivate(contextFor(request()))).resolves.toBe(false);
  });

  it('denies an inactive membership even if a reader returns it', async () => {
    findActiveMember.mockResolvedValueOnce({ ...member, status: 'LEFT' });
    await expect(guard.canActivate(contextFor(request()))).resolves.toBe(false);
  });

  it('attaches the active membership for the requested room', async () => {
    findActiveMember.mockResolvedValueOnce(member);
    const roomRequest: Partial<AccessRequest> = request();
    await expect(guard.canActivate(contextFor(roomRequest))).resolves.toBe(
      true,
    );
    expect(findActiveMember).toHaveBeenLastCalledWith(roomId, userId);
    expect(roomRequest.roomMember).toEqual(member);
  });
});

describe('PermissionGuard', () => {
  const guard = new PermissionGuard(new Reflector());
  const allowed = (roomMember: RoomMembership, required: Permission) =>
    guard.canActivate(
      contextFor({ roomMember }, { key: REQUIRED_PERMISSION, value: required }),
    );

  it('denies a member without the permission', () => {
    expect(allowed(member, Permission.ChoreAssign)).toBe(false);
  });

  it('allows a member with a delegated permission', () => {
    expect(
      allowed(
        { ...member, permissions: [Permission.ChoreAssign] },
        Permission.ChoreAssign,
      ),
    ).toBe(true);
  });

  it('allows the owner to use owner-only permissions', () => {
    expect(allowed({ ...member, role: 'OWNER' }, Permission.RoomManage)).toBe(
      true,
    );
  });

  it('denies owner-only permissions to a member even if stored on their membership', () => {
    expect(
      allowed(
        { ...member, permissions: [Permission.RoomManage] },
        Permission.RoomManage,
      ),
    ).toBe(false);
  });
});

describe('RolesGuard', () => {
  const guard = new RolesGuard(new Reflector());
  const allowed = (role: 'USER' | 'ADMIN') =>
    guard.canActivate(
      contextFor(
        { user: { sub: userId, role } },
        { key: REQUIRED_ROLES, value: ['ADMIN'] },
      ),
    );

  it('denies a USER on an admin route', () =>
    expect(allowed('USER')).toBe(false));
  it('allows an ADMIN on an admin route', () =>
    expect(allowed('ADMIN')).toBe(true));
});
