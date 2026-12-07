import {
  ForbiddenException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
  StreamableFile,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { InjectDrizzle } from '@nestjs/drizzle';
import { eq } from 'drizzle-orm';
import {
  createHash,
  createHmac,
  hkdfSync,
  randomUUID,
  timingSafeEqual,
} from 'node:crypto';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { EnvironmentVariables } from '../../config/env.validation.js';
import type { Database } from '../../database/database.types.js';
import { files } from '../../database/schema/files.js';
import { StorageService } from './storage.service.js';

const linkLifetimeMs = 5 * 60 * 1000;

@Injectable()
export class FilesService {
  private readonly logger = new Logger(FilesService.name);
  private readonly signingKey: Buffer;

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StorageService) private readonly storage: StorageService,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly membership: RoomMembershipReader,
    @Inject(ConfigService) config: ConfigService<EnvironmentVariables, true>,
  ) {
    this.signingKey = fileUrlKey(
      config.get('FILE_URL_SECRET', { infer: true }),
      config.get('JWT_ACCESS_SECRET', { infer: true }),
    );
  }

  async upload(
    userId: string,
    roomId: string | undefined,
    mimeType: string,
    buffer: Buffer,
  ) {
    if (roomId) await this.requireMember(userId, roomId);

    const id = randomUUID();
    const sizeBytes = buffer.length;
    await this.storage.write(id, buffer);
    try {
      await this.db.insert(files).values({
        id,
        roomId,
        uploaderUserId: userId,
        storageKey: id,
        mimeType,
        sizeBytes,
        sha256: createHash('sha256').update(buffer).digest('hex'),
      });
    } catch (error) {
      await this.storage
        .remove(id)
        .catch((cleanupError: unknown) => this.logger.error(cleanupError));
      throw error;
    }
    return { id, mimeType, sizeBytes };
  }

  async url(userId: string, id: string) {
    const file = await this.findFile(id);
    if (file.roomId) {
      await this.requireMember(userId, file.roomId);
    } else if (file.uploaderUserId !== userId) {
      throw new ForbiddenException('File access denied');
    }

    const expires = Date.now() + linkLifetimeMs;
    const signature = this.sign(id, expires).toString('hex');
    return {
      url: `/api/v1/files/${id}/content?expires=${expires}&signature=${signature}`,
      expiresAt: new Date(expires),
    };
  }

  async download(id: string, expires: unknown, signature: unknown) {
    const expiration = typeof expires === 'string' ? Number(expires) : NaN;
    if (
      !Number.isSafeInteger(expiration) ||
      expiration <= Date.now() ||
      typeof signature !== 'string' ||
      !/^[0-9a-f]{64}$/.test(signature) ||
      !timingSafeEqual(this.sign(id, expiration), Buffer.from(signature, 'hex'))
    ) {
      throw new ForbiddenException('Invalid or expired file link');
    }

    const file = await this.findFile(id);
    return new StreamableFile(await this.storage.read(file.storageKey), {
      type: file.mimeType,
      length: file.sizeBytes,
    });
  }

  private sign(id: string, expires: number) {
    return createHmac('sha256', this.signingKey)
      .update(`rummate:file-download:v1:${id}:${expires}`)
      .digest();
  }

  private async findFile(id: string) {
    const [file] = await this.db.select().from(files).where(eq(files.id, id));
    if (!file) throw new NotFoundException('File not found');
    return file;
  }

  private async requireMember(userId: string, roomId: string) {
    if (!(await this.membership.findActiveMember(roomId, userId))) {
      throw new ForbiddenException('Active room membership is required');
    }
  }
}

/**
 * The key for file links: FILE_URL_SECRET when set, otherwise a separate key
 * derived from the access-token secret with HKDF, so a file link signature
 * can never be confused with or help forge an access token.
 */
export function fileUrlKey(
  fileUrlSecret: string | undefined,
  accessSecret: string,
): Buffer {
  if (fileUrlSecret) return Buffer.from(fileUrlSecret);
  return Buffer.from(
    hkdfSync('sha256', accessSecret, '', 'rummate:file-url-key:v1', 32),
  );
}
