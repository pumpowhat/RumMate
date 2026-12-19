import {
  BadRequestException,
  Body,
  Controller,
  FileTypeValidator,
  Get,
  Header,
  Inject,
  Injectable,
  Param,
  ParseUUIDPipe,
  PayloadTooLargeException,
  Post,
  Query,
  UploadedFile,
  UseInterceptors,
  type CallHandler,
  type ExecutionContext,
} from '@nestjs/common';
import { FileInterceptor } from '@nestjs/platform-express';
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiBody,
  ApiConsumes,
  ApiCreatedResponse,
  ApiForbiddenResponse,
  ApiOkResponse,
  ApiOperation,
  ApiProperty,
  ApiPropertyOptional,
  ApiQuery,
  ApiTags,
} from '@nestjs/swagger';
import { IsUUID, ValidateIf } from 'class-validator';
import {
  CurrentUser,
  Public,
} from '../../common/decorators/auth.decorators.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { AVATAR_MAX_BYTES } from './file-url-signer.js';
import { FilesService } from './files.service.js';

const maxBytes = 10 * 1024 * 1024;
const invalidImage = 'Only JPEG, PNG or WebP images up to 10 MB';
const imageType = new FileTypeValidator({
  fileType: /^image\/(jpeg|png|webp)$/,
  overrideMimeType: true,
});

@Injectable()
class ImageUploadInterceptor extends FileInterceptor('file', {
  limits: { fileSize: maxBytes + 1, fieldSize: 128, fields: 1, parts: 3 },
}) {
  override async intercept(context: ExecutionContext, next: CallHandler) {
    try {
      return await super.intercept(context, next);
    } catch (error) {
      if (error instanceof PayloadTooLargeException)
        throw new BadRequestException(invalidImage);
      throw error;
    }
  }
}

class UploadScopeDto {
  @ApiPropertyOptional({ format: 'uuid' })
  @ValidateIf((_object, value: unknown) => value !== undefined)
  @IsUUID()
  roomId?: string;
}

class ImageUploadDto extends UploadScopeDto {
  @ApiProperty({ type: 'string', format: 'binary' })
  file: unknown;
}

class ImageFileDto {
  @ApiProperty({ format: 'uuid' })
  id: string;

  @ApiProperty({ example: 'image/png' })
  mimeType: string;

  @ApiProperty({ type: 'integer' })
  sizeBytes: number;
}

class FileUrlDto {
  @ApiProperty({ description: 'Download URL relative to the API origin' })
  url: string;

  @ApiProperty({ format: 'date-time', type: String })
  expiresAt: Date;
}

@ApiTags('Files')
@Controller('files')
export class FilesController {
  constructor(@Inject(FilesService) private readonly files: FilesService) {}

  @Post()
  @ApiBearerAuth()
  @ApiConsumes('multipart/form-data')
  @ApiBody({ type: ImageUploadDto })
  @ApiCreatedResponse({ type: ImageFileDto })
  @ApiBadRequestResponse({ description: invalidImage })
  @ApiForbiddenResponse({
    description: 'Active room membership is required when roomId is supplied',
  })
  @UseInterceptors(ImageUploadInterceptor)
  async upload(
    @CurrentUser() user: AccessUser,
    @Body() scope: UploadScopeDto,
    @UploadedFile() file?: { buffer: Buffer; mimetype: string; size: number },
  ) {
    const byteLimit = scope.roomId ? maxBytes : AVATAR_MAX_BYTES;
    if (
      !file?.buffer.length ||
      file.size > byteLimit ||
      !(await imageType.isValid(file))
    ) {
      throw new BadRequestException(invalidImage);
    }
    return this.files.upload(
      user.sub,
      scope.roomId,
      file.mimetype,
      file.buffer,
    );
  }

  @Get(':id/url')
  @ApiBearerAuth()
  @ApiOkResponse({ type: FileUrlDto })
  @ApiForbiddenResponse({ description: 'The caller lacks access to this file' })
  @Header('Cache-Control', 'private, no-store')
  url(@CurrentUser() user: AccessUser, @Param('id', ParseUUIDPipe) id: string) {
    return this.files.url(user.sub, id);
  }

  @Get(':id/content')
  @Public()
  @ApiOperation({
    summary: 'Download an image using the URL returned by GET /files/{id}/url',
  })
  @ApiQuery({ name: 'expires', type: String })
  @ApiQuery({ name: 'signature', type: String })
  @ApiOkResponse({
    content: { 'image/*': { schema: { type: 'string', format: 'binary' } } },
  })
  @ApiForbiddenResponse({ description: 'Invalid or expired file link' })
  @Header('Cache-Control', 'private, no-store')
  @Header('X-Content-Type-Options', 'nosniff')
  download(
    @Param('id', ParseUUIDPipe) id: string,
    @Query('expires') expires: unknown,
    @Query('signature') signature: unknown,
  ) {
    return this.files.download(id, expires, signature);
  }
}
