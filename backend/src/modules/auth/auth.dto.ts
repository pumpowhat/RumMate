import { applyDecorators } from '@nestjs/common';
import { ApiProperty, ApiPropertyOptional, PickType } from '@nestjs/swagger';
import { Transform } from 'class-transformer';
import {
  IsEmail,
  IsString,
  IsUUID,
  Matches,
  MaxLength,
  MinLength,
  NotContains,
  ValidateIf,
} from 'class-validator';
import { normalizeAccountCode } from './account-codes.js';

export function normalizeEmail(email: string): string {
  return email.trim().toLowerCase();
}

export class LoginDto {
  @ApiProperty({ type: String, format: 'email', maxLength: 254 })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? normalizeEmail(value) : value,
  )
  @IsEmail()
  @MaxLength(254)
  email!: string;

  @ApiProperty({
    type: String,
    format: 'password',
    writeOnly: true,
    maxLength: 1024,
  })
  @IsString()
  @MinLength(1)
  @MaxLength(1024)
  password!: string;
}

/** The rules for a password somebody chooses, at sign-up and on a reset. */
const NewPassword = () =>
  applyDecorators(
    ApiProperty({
      type: String,
      format: 'password',
      writeOnly: true,
      minLength: 8,
      maxLength: 1024,
    }),
    IsString(),
    MinLength(8),
    MaxLength(1024),
    Matches(/^(?=[\s\S]*\p{L})(?=[\s\S]*\p{Nd})/u, {
      message: 'password must contain at least one letter and one digit',
    }),
  );

export class RegisterDto extends LoginDto {
  @NewPassword()
  declare password: string;

  @ApiProperty({ type: String, minLength: 1, maxLength: 100 })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @MinLength(1)
  @MaxLength(100)
  @NotContains('\0', {
    message: 'displayName contains an invalid character',
  })
  displayName!: string;
}

export class ForgotPasswordDto extends PickType(LoginDto, ['email']) {}

export class AccountCodeDto extends ForgotPasswordDto {
  @ApiProperty({
    type: String,
    example: 'ABCD-EFGH',
    description: 'From the email. Case, spaces and dashes do not matter',
  })
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? normalizeAccountCode(value) : value,
  )
  @IsString()
  @MinLength(1)
  @MaxLength(32)
  code!: string;
}

export class ResetPasswordDto extends AccountCodeDto {
  @NewPassword()
  password!: string;
}

export class GoogleLoginDto {
  @ApiProperty({ type: String, writeOnly: true, maxLength: 8192 })
  @IsString()
  @MinLength(1)
  @MaxLength(8192)
  idToken!: string;
}

export class RefreshTokenDto {
  @ApiProperty({ type: String, writeOnly: true, maxLength: 256 })
  @IsString()
  @MinLength(1)
  @MaxLength(256)
  refreshToken!: string;
}

export class TokenPairDto {
  @ApiProperty({ type: String })
  accessToken!: string;

  @ApiProperty({ type: String })
  refreshToken!: string;
}

export class VerificationRequiredDto {
  @ApiProperty({ enum: [true] })
  emailVerificationRequired!: true;

  @ApiProperty({
    description: 'False if a code was sent recently; that one still works',
  })
  codeSent!: boolean;
}

export class MeDto {
  @ApiProperty({ type: String, format: 'uuid' })
  id!: string;

  @ApiProperty({ type: String, format: 'email' })
  email!: string;

  @ApiProperty({ description: 'The user has entered a code sent to email' })
  emailVerified!: boolean;

  @ApiProperty({ type: String })
  displayName!: string;

  @ApiProperty({ type: String, nullable: true })
  avatarUrl!: string | null;

  @ApiProperty({ enum: ['USER', 'ADMIN'] })
  systemRole!: 'USER' | 'ADMIN';
}

export class UpdateMeDto {
  @ApiPropertyOptional({ type: String, minLength: 1, maxLength: 50 })
  @ValidateIf((_object, value: unknown) => value !== undefined)
  @Transform(({ value }: { value: unknown }) =>
    typeof value === 'string' ? value.trim() : value,
  )
  @IsString()
  @MinLength(1)
  @MaxLength(50)
  @NotContains('\0', {
    message: 'displayName contains an invalid character',
  })
  displayName?: string;

  @ApiPropertyOptional({ type: String, format: 'uuid' })
  @ValidateIf((_object, value: unknown) => value !== undefined)
  @IsUUID()
  avatarFileId?: string;
}
