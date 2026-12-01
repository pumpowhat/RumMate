import { Inject, Injectable, UnauthorizedException } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { PassportStrategy } from '@nestjs/passport';
import { isUUID } from 'class-validator';
import { ExtractJwt, Strategy } from 'passport-jwt';
import type { AccessUser } from '../../common/guards/access.types.js';
import type { EnvironmentVariables } from '../../config/env.validation.js';

@Injectable()
export class JwtStrategy extends PassportStrategy(Strategy) {
  constructor(
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    super({
      jwtFromRequest: ExtractJwt.fromAuthHeaderAsBearerToken(),
      secretOrKey: config.get('JWT_ACCESS_SECRET', { infer: true }),
      algorithms: ['HS256'],
      ignoreExpiration: false,
    });
  }

  validate(payload: unknown): AccessUser {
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

    // TODO(F1/F25): Check the current account status through UsersService.
    return { sub: sub.toLowerCase(), role };
  }
}
