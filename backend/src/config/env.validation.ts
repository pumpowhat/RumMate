import { plainToInstance } from 'class-transformer';
import {
  IsEnum,
  IsInt,
  IsOptional,
  IsString,
  Matches,
  Max,
  Min,
  validateSync,
} from 'class-validator';

export enum NodeEnv {
  Development = 'development',
  Test = 'test',
  Production = 'production',
}

/**
 * Environment variables the app needs at startup. Add a field here when a
 * module starts reading a new variable, so a missing value fails fast instead
 * of at the first request. See `.env.example` for the full list.
 */
export class EnvironmentVariables {
  @IsEnum(NodeEnv)
  NODE_ENV: NodeEnv = NodeEnv.Development;

  @IsInt()
  @Min(1)
  @Max(65535)
  PORT: number = 3000;

  @IsString()
  DATABASE_URL: string;

  @IsString()
  @Matches(/\S/, { message: 'JWT_ACCESS_SECRET must not be empty' })
  JWT_ACCESS_SECRET: string;

  @Matches(/^[1-9]\d*(?:s|m|h|d)$/, {
    message: 'JWT_ACCESS_TTL must be a positive duration such as 15m',
  })
  JWT_ACCESS_TTL: `${number}${'s' | 'm' | 'h' | 'd'}` = '15m';

  @IsOptional()
  @IsString()
  TZ?: string;
}

export function validateEnv(
  config: Record<string, unknown>,
): EnvironmentVariables {
  const validated = plainToInstance(EnvironmentVariables, config, {
    enableImplicitConversion: true,
  });
  const errors = validateSync(validated, { skipMissingProperties: false });
  if (errors.length > 0) {
    const details = errors
      .map(
        (e) =>
          `${e.property}: ${Object.values(e.constraints ?? {}).join(', ')}`,
      )
      .join('\n');
    throw new Error(`Invalid environment variables:\n${details}`);
  }
  return validated;
}
