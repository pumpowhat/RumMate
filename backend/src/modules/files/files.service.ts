import {
  ForbiddenException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
  StreamableFile,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { eq } from 'drizzle-orm';
import { createHash, randomUUID } from 'node:crypto';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from '../../common/guards/room-membership-reader.js';
import type { Database } from '../../database/database.types.js';
import { files } from '../../database/schema/files.js';
import { FileUrlSigner, fileUrlKey } from './file-url-signer.js';
import { StorageService } from './storage.service.js';

export { fileUrlKey };

@Injectable()
export class FilesService {
  private readonly logger = new Logger(FilesService.name);

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(StorageService) private readonly storage: StorageService,
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly membership: RoomMembershipReader,
    @Inject(FileUrlSigner) private readonly signer: FileUrlSigner,
  ) {}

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

    return this.signer.signUrl(id);
  }

  async download(id: string, expires: unknown, signature: unknown) {
    if (!this.signer.verify(id, expires, signature)) {
      throw new ForbiddenException('Invalid or expired file link');
    }

    const file = await this.findFile(id);
    return new StreamableFile(await this.storage.read(file.storageKey), {
      type: file.mimeType,
      length: file.sizeBytes,
    });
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
