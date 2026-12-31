import {
  Body,
  Controller,
  Get,
  HttpCode,
  HttpStatus,
  Inject,
  Patch,
  Post,
  Res,
} from '@nestjs/common';
import {
  ApiAcceptedResponse,
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiOkResponse,
  ApiServiceUnavailableResponse,
  ApiTags,
  ApiTooManyRequestsResponse,
  ApiUnauthorizedResponse,
  ApiUnprocessableEntityResponse,
} from '@nestjs/swagger';
import type { Response } from 'express';
import {
  CurrentUser,
  Public,
} from '../../common/decorators/auth.decorators.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { UsersService } from '../users/users.service.js';
import { AccountEmailsService } from './account-emails.service.js';
import { AuthService } from './auth.service.js';
import {
  AccountCodeDto,
  ForgotPasswordDto,
  GoogleLoginDto,
  LoginDto,
  MeDto,
  RefreshTokenDto,
  RegisterDto,
  ResetPasswordDto,
  TokenPairDto,
  UpdateMeDto,
  VerificationRequiredDto,
} from './auth.dto.js';
import { SessionService } from './session.service.js';

/** 202 tells the app to ask for the emailed code instead of signing in. */
function withStatus(
  result: TokenPairDto | VerificationRequiredDto,
  response: Response,
) {
  if ('emailVerificationRequired' in result)
    response.status(HttpStatus.ACCEPTED);
  return result;
}

@ApiTags('Auth')
@ApiBadRequestResponse({ description: 'Request validation failed' })
@Public()
@Controller('auth')
export class AuthController {
  constructor(
    @Inject(AuthService) private readonly auth: AuthService,
    @Inject(SessionService) private readonly sessions: SessionService,
    @Inject(AccountEmailsService) private readonly emails: AccountEmailsService,
  ) {}

  @Post('register')
  @ApiCreatedResponse({ type: TokenPairDto })
  @ApiAcceptedResponse({
    type: VerificationRequiredDto,
    description: 'Account created. Verify the email, then sign in',
  })
  @ApiConflictResponse({ description: 'Email is already registered' })
  async register(
    @Body() body: RegisterDto,
    @Res({ passthrough: true }) response: Response,
  ) {
    return withStatus(await this.auth.register(body), response);
  }

  @Post('login')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: TokenPairDto })
  @ApiUnauthorizedResponse({ description: 'Invalid email or password' })
  @ApiAcceptedResponse({
    type: VerificationRequiredDto,
    description: 'Right password, but verify the email first',
  })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  @ApiServiceUnavailableResponse({ description: 'The code could not be sent' })
  async login(
    @Body() body: LoginDto,
    @Res({ passthrough: true }) response: Response,
  ) {
    return withStatus(await this.auth.login(body), response);
  }

  @Post('google')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: TokenPairDto })
  @ApiUnauthorizedResponse({ description: 'Invalid Google identity' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  @ApiConflictResponse({ description: 'Email belongs to an existing account' })
  @ApiServiceUnavailableResponse({
    description: 'Google sign-in is unavailable',
  })
  google(@Body() body: GoogleLoginDto) {
    return this.auth.loginWithGoogle(body.idToken);
  }

  @Post('refresh')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: TokenPairDto })
  @ApiUnauthorizedResponse({ description: 'Invalid, expired or revoked token' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  refresh(@Body() body: RefreshTokenDto) {
    return this.sessions.refresh(body.refreshToken);
  }

  @Post('logout')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse({ description: 'Refresh session has ended' })
  logout(@Body() body: RefreshTokenDto) {
    return this.sessions.logout(body.refreshToken);
  }

  @Post('forgot-password')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse({
    description: 'A code is on its way if the email has an account',
  })
  @ApiServiceUnavailableResponse({ description: 'The server has no SMTP' })
  forgotPassword(@Body() body: ForgotPasswordDto) {
    this.emails.requestPasswordReset(body.email);
  }

  @Post('reset-password')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse({ description: 'Password set, all devices signed out' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  @ApiUnprocessableEntityResponse({ description: 'Invalid or expired code' })
  resetPassword(@Body() body: ResetPasswordDto) {
    return this.emails.resetPassword(body);
  }

  @Post('verify-email')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiNoContentResponse({ description: 'Email verified' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  @ApiUnprocessableEntityResponse({ description: 'Invalid or expired code' })
  verifyEmail(@Body() body: AccountCodeDto) {
    return this.emails.verifyEmail(body);
  }
}

@ApiTags('Auth')
@Controller('me')
export class MeController {
  constructor(
    @Inject(UsersService) private readonly users: UsersService,
    @Inject(AccountEmailsService) private readonly emails: AccountEmailsService,
  ) {}

  @Get()
  @ApiBearerAuth()
  @ApiOkResponse({ type: MeDto })
  @ApiUnauthorizedResponse({ description: 'Invalid access token' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  me(@CurrentUser() caller: AccessUser): Promise<MeDto> {
    return this.users.getProfile(caller.sub);
  }

  @Patch()
  @ApiBearerAuth()
  @ApiOkResponse({ type: MeDto })
  @ApiBadRequestResponse({ description: 'Invalid profile update payload' })
  @ApiUnauthorizedResponse({ description: 'Invalid access token' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  updateMe(
    @CurrentUser() caller: AccessUser,
    @Body() body: UpdateMeDto,
  ): Promise<MeDto> {
    return this.users.updateProfile(caller.sub, body);
  }

  @Post('email-verification')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiBearerAuth()
  @ApiNoContentResponse({ description: 'A new code was sent' })
  @ApiUnauthorizedResponse({ description: 'Invalid access token' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  @ApiConflictResponse({ description: 'Email is already verified' })
  @ApiTooManyRequestsResponse({
    description: 'One code a minute and five an hour',
  })
  @ApiServiceUnavailableResponse({ description: 'The email was not sent' })
  sendVerification(@CurrentUser() caller: AccessUser) {
    return this.emails.resendVerification(caller.sub);
  }
}
