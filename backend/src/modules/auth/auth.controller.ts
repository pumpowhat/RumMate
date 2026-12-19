import {
  Body,
  Controller,
  Get,
  HttpCode,
  HttpStatus,
  Inject,
  Patch,
  Post,
} from '@nestjs/common';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiNoContentResponse,
  ApiOkResponse,
  ApiServiceUnavailableResponse,
  ApiTags,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import {
  CurrentUser,
  Public,
} from '../../common/decorators/auth.decorators.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { UsersService } from '../users/users.service.js';
import { AuthService } from './auth.service.js';
import {
  GoogleLoginDto,
  LoginDto,
  MeDto,
  RefreshTokenDto,
  RegisterDto,
  TokenPairDto,
  UpdateMeDto,
} from './auth.dto.js';
import { SessionService } from './session.service.js';

@ApiTags('Auth')
@ApiBadRequestResponse({ description: 'Request validation failed' })
@Public()
@Controller('auth')
export class AuthController {
  constructor(
    @Inject(AuthService) private readonly auth: AuthService,
    @Inject(SessionService) private readonly sessions: SessionService,
  ) {}

  @Post('register')
  @ApiCreatedResponse({ type: TokenPairDto })
  @ApiConflictResponse({ description: 'Email is already registered' })
  register(@Body() body: RegisterDto) {
    return this.auth.register(body);
  }

  @Post('login')
  @HttpCode(HttpStatus.OK)
  @ApiOkResponse({ type: TokenPairDto })
  @ApiUnauthorizedResponse({ description: 'Invalid email or password' })
  @ApiForbiddenResponse({ description: 'Account is locked' })
  login(@Body() body: LoginDto) {
    return this.auth.login(body);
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
}

@ApiTags('Auth')
@Controller('me')
export class MeController {
  constructor(@Inject(UsersService) private readonly users: UsersService) {}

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
}
