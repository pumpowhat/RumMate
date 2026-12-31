import {
  BadRequestException,
  ForbiddenException,
  Inject,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { eq } from 'drizzle-orm';
import type { Database } from '../../database/database.types.js';
import { files } from '../../database/schema/files.js';
import { users } from '../../database/schema/identity.js';
import type { MeDto, UpdateMeDto } from '../auth/auth.dto.js';
import { AVATAR_MAX_BYTES, FileUrlSigner } from '../files/file-url-signer.js';

export const DISPLAY_NAME_MAX_LENGTH = 50;

export function requireActiveUser<
  T extends Pick<typeof users.$inferSelect, 'status'>,
>(user: T | undefined): T {
  if (!user) throw new UnauthorizedException();
  if (user.status === 'LOCKED')
    throw new ForbiddenException('Account is locked');
  return user;
}

const profileColumns = {
  id: users.id,
  email: users.email,
  emailVerifiedAt: users.emailVerifiedAt,
  displayName: users.displayName,
  avatarUrl: users.avatarUrl,
  avatarFileId: users.avatarFileId,
  systemRole: users.systemRole,
  status: users.status,
};

@Injectable()
export class UsersService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async findById(id: string) {
    const [user] = await this.db
      .select(profileColumns)
      .from(users)
      .where(eq(users.id, id));
    return user;
  }

  async getProfile(id: string): Promise<MeDto> {
    const user = requireActiveUser(await this.findById(id));
    return this.toMeDto(user);
  }

  async updateProfile(userId: string, dto: UpdateMeDto): Promise<MeDto> {
    const trimmedName =
      dto.displayName !== undefined ? dto.displayName.trim() : undefined;
    if (
      trimmedName !== undefined &&
      (trimmedName.length < 1 ||
        trimmedName.length > DISPLAY_NAME_MAX_LENGTH ||
        trimmedName.includes('\0'))
    ) {
      throw new BadRequestException(
        `displayName must be 1 to ${DISPLAY_NAME_MAX_LENGTH} characters`,
      );
    }

    return this.db.transaction(async (tx) => {
      const [existing] = await tx
        .select(profileColumns)
        .from(users)
        .where(eq(users.id, userId))
        .for('update');
      const active = requireActiveUser(existing);

      const patch: Partial<{ displayName: string; avatarFileId: string }> = {};
      if (trimmedName !== undefined) {
        patch.displayName = trimmedName;
      }

      if (dto.avatarFileId !== undefined) {
        const [file] = await tx
          .select({
            id: files.id,
            roomId: files.roomId,
            uploaderUserId: files.uploaderUserId,
            sizeBytes: files.sizeBytes,
          })
          .from(files)
          .where(eq(files.id, dto.avatarFileId))
          .for('key share');

        if (
          !file ||
          file.uploaderUserId !== userId ||
          file.roomId !== null ||
          file.sizeBytes > AVATAR_MAX_BYTES
        ) {
          throw new BadRequestException('Invalid avatar file');
        }
        patch.avatarFileId = file.id;
      }

      if (Object.keys(patch).length === 0) {
        return this.toMeDto(active);
      }

      const [updated] = await tx
        .update(users)
        .set(patch)
        .where(eq(users.id, userId))
        .returning(profileColumns);
      return this.toMeDto(updated);
    });
  }

  private toMeDto(user: {
    id: string;
    email: string;
    emailVerifiedAt: Date | null;
    displayName: string;
    avatarUrl: string | null;
    avatarFileId: string | null;
    systemRole: 'USER' | 'ADMIN';
  }): MeDto {
    return {
      id: user.id,
      email: user.email,
      emailVerified: user.emailVerifiedAt !== null,
      displayName: user.displayName,
      avatarUrl: this.fileUrls.resolveAvatarUrl(
        user.avatarFileId,
        user.avatarUrl,
      ),
      systemRole: user.systemRole,
    };
  }
}
