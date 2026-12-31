import { plainToInstance, Transform } from 'class-transformer';
import {
  IsEnum,
  IsInt,
  IsOptional,
  IsString,
  IsUrl,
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

  @IsUrl(
    {
      protocols: ['postgres', 'postgresql'],
      require_protocol: true,
      require_tld: false,
    },
    { message: 'DATABASE_URL must be a postgres:// or postgresql:// URL' },
  )
  DATABASE_URL: string;

  @IsString()
  @Matches(/\S/, { message: 'JWT_ACCESS_SECRET must not be empty' })
  JWT_ACCESS_SECRET: string;

  @Matches(/^[1-9]\d*(?:s|m|h|d)$/, {
    message: 'JWT_ACCESS_TTL must be a positive duration such as 15m',
  })
  JWT_ACCESS_TTL: `${number}${'s' | 'm' | 'h' | 'd'}` = '15m';

  @Matches(/^[1-9]\d{0,5}(?:s|m|h|d)$/, {
    message: 'JWT_REFRESH_TTL must be a positive duration such as 30d',
  })
  JWT_REFRESH_TTL = '30d';

  @IsOptional()
  @Matches(/^\S*$/, { message: 'GOOGLE_CLIENT_ID must not contain whitespace' })
  GOOGLE_CLIENT_ID?: string;

  /** `smtps://user:password@host:465`. Empty turns account emails off. */
  @Transform(({ value }: { value: unknown }) =>
    value === '' ? undefined : value,
  )
  @IsOptional()
  @IsUrl(
    {
      protocols: ['smtp', 'smtps'],
      require_protocol: true,
      require_tld: false,
    },
    { message: 'SMTP_URL must be an smtp:// or smtps:// URL' },
  )
  SMTP_URL?: string;

  /** The sender of account emails; by default the SMTP user. */
  @Transform(({ value }: { value: unknown }) =>
    value === '' ? undefined : value,
  )
  @IsOptional()
  @IsString()
  MAIL_FROM?: string;

  @IsOptional()
  @IsString()
  GEMINI_API_KEY?: string;

  @IsOptional()
  @IsString()
  GEMINI_MODEL?: string;

  @IsInt()
  @Min(1)
  RECEIPT_SCAN_LIMIT_PER_MINUTE: number = 5;

  @IsInt()
  @Min(1)
  RECEIPT_SCAN_LIMIT_PER_HOUR: number = 30;

  @IsString()
  @Matches(/\S/, { message: 'FILE_STORAGE_DIR must not be empty' })
  FILE_STORAGE_DIR = './storage';

  /**
   * Signs file download links. When unset or empty, a key derived from
   * JWT_ACCESS_SECRET is used, so the two never share key material.
   */
  @Transform(({ value }: { value: unknown }) =>
    value === '' ? undefined : value,
  )
  @IsOptional()
  @IsString()
  @Matches(/\S/, { message: 'FILE_URL_SECRET must not be empty' })
  FILE_URL_SECRET?: string;

  /** Firebase service account JSON for FCM pushes. Empty or unreadable turns pushes off. */
  @IsOptional()
  @IsString()
  FIREBASE_CREDENTIALS_PATH?: string;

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
