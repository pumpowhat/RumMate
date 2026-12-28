import { Inject, Injectable, UnauthorizedException } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { PassportStrategy } from '@nestjs/passport';
import { isUUID } from 'class-validator';
import { ExtractJwt, Strategy } from 'passport-jwt';
import type { AccessUser } from '../../common/guards/access.types.js';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import { UsersService } from '../users/users.service.js';

@Injectable()
export class JwtStrategy extends PassportStrategy(Strategy) {
  constructor(
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
    @Inject(UsersService)
    private readonly users: Pick<UsersService, 'findById'>,
  ) {
    super({
      jwtFromRequest: ExtractJwt.fromAuthHeaderAsBearerToken(),
      secretOrKey: config.get('JWT_ACCESS_SECRET', { infer: true }),
      algorithms: ['HS256'],
      ignoreExpiration: false,
    });
  }

  async validate(payload: unknown): Promise<AccessUser> {
    if (typeof payload !== 'object' || payload === null) {
      throw new UnauthorizedException();
    }
    const { sub, role, exp } = payload as Record<string, unknown>;
    if (
      typeof sub !== 'string' ||
      !isUUID(sub) ||
      (role !== 'USER' && role !== 'ADMIN') ||
      typeof exp !== 'number' ||
      !Number.isInteger(exp)
    ) {
      throw new UnauthorizedException();
    }

    const user = await this.users.findById(sub.toLowerCase());
    // 401, not 403: the app then tries to refresh, is refused and signs out.
    if (user?.status !== 'ACTIVE') throw new UnauthorizedException();
    return { sub: user.id, role: user.systemRole };
  }
}
