import {
  BadRequestException,
  ForbiddenException,
  UnauthorizedException,
} from '@nestjs/common';
import type { Database } from '../../database/database.types.js';
import type { FileUrlSigner } from '../files/file-url-signer.js';
import { UsersService } from './users.service.js';

interface UserRow {
  id: string;
  email: string;
  displayName: string;
  avatarUrl: string | null;
  avatarFileId: string | null;
  systemRole: 'USER' | 'ADMIN';
  status: 'ACTIVE' | 'LOCKED';
}

interface FileRow {
  id: string;
  roomId: string | null;
  uploaderUserId: string;
  sizeBytes: number;
}

function makeSigner() {
  return {
    resolveAvatarUrl: vi.fn(
      (avatarFileId: string | null | undefined, avatarUrl: string | null | undefined) =>
        avatarFileId
          ? `/api/v1/files/${avatarFileId}/content?expires=9999999999999&signature=abc`
          : (avatarUrl ?? null),
    ),
  } as unknown as FileUrlSigner;
}

function makeDb(options: {
  user?: UserRow;
  file?: FileRow;
  updated?: UserRow;
}) {
  const selectResults: unknown[][] = [];
  if (options.user !== undefined) selectResults.push([options.user]);
  else selectResults.push([]);
  if ('file' in options) {
    selectResults.push(options.file ? [options.file] : []);
  }

  const setSpy = vi.fn();
  const tx = {
    select: vi.fn(() => {
      const next = selectResults.shift() ?? [];
      return {
        from: () => ({
          where: () => ({
            for: async () => next,
          }),
        }),
      };
    }),
    update: vi.fn(() => ({
      set: (patch: unknown) => {
        setSpy(patch);
        return {
          where: () => ({
            returning: async () => [
              options.updated ?? { ...options.user, ...(patch as object) },
            ],
          }),
        };
      },
    })),
  };

  const db = {
    select: vi.fn(() => ({
      from: () => ({
        where: async () => (options.user ? [options.user] : []),
      }),
    })),
    transaction: vi.fn(async (fn: (t: typeof tx) => Promise<unknown>) => fn(tx)),
  } as unknown as Database;

  return { db, tx, setSpy };
}

const baseUser: UserRow = {
  id: '00000000-0000-4000-8000-000000000001',
  email: 'nhat@example.com',
  displayName: 'Nhật',
  avatarUrl: 'https://lh3.googleusercontent.com/a/original',
  avatarFileId: null,
  systemRole: 'USER',
  status: 'ACTIVE',
};

const validFile: FileRow = {
  id: '00000000-0000-4000-8000-000000000099',
  roomId: null,
  uploaderUserId: baseUser.id,
  sizeBytes: 120_000,
};

describe('UsersService', () => {
  it('returns profile with resolved Google avatarUrl when avatarFileId is null', async () => {
    const { db } = makeDb({ user: baseUser });
    const signer = makeSigner();
    const service = new UsersService(db, signer);

    const profile = await service.getProfile(baseUser.id);
    expect(profile).toEqual({
      id: baseUser.id,
      email: baseUser.email,
      emailVerified: true,
      displayName: 'Nhật',
      avatarUrl: 'https://lh3.googleusercontent.com/a/original',
      systemRole: 'USER',
    });
  });

  it('trims displayName and preserves Google avatarUrl when only displayName changes', async () => {
    const { db, setSpy } = makeDb({ user: baseUser });
    const signer = makeSigner();
    const service = new UsersService(db, signer);

    const profile = await service.updateProfile(baseUser.id, {
      displayName: '  Hoàng Nhật  ',
    });

    expect(setSpy).toHaveBeenCalledWith({ displayName: 'Hoàng Nhật' });
    expect(profile.displayName).toBe('Hoàng Nhật');
    expect(profile.avatarUrl).toBe(
      'https://lh3.googleusercontent.com/a/original',
    );
  });

  it('updates avatarFileId and returns freshly signed URL when file is valid', async () => {
    const { db, setSpy } = makeDb({ user: baseUser, file: validFile });
    const signer = makeSigner();
    const service = new UsersService(db, signer);

    const profile = await service.updateProfile(baseUser.id, {
      displayName: 'Nhật Mới',
      avatarFileId: validFile.id,
    });

    expect(setSpy).toHaveBeenCalledWith({
      displayName: 'Nhật Mới',
      avatarFileId: validFile.id,
    });
    expect(profile.avatarUrl).toContain(`/api/v1/files/${validFile.id}/content`);
  });

  it('returns current profile without writing when patch is empty', async () => {
    const { db, tx } = makeDb({ user: baseUser });
    const service = new UsersService(db, makeSigner());

    const profile = await service.updateProfile(baseUser.id, {});
    expect(tx.update).not.toHaveBeenCalled();
    expect(profile.displayName).toBe('Nhật');
  });

  it('rejects blank or overly long displayName with 400', async () => {
    const { db } = makeDb({ user: baseUser });
    const service = new UsersService(db, makeSigner());

    await expect(
      service.updateProfile(baseUser.id, { displayName: '   ' }),
    ).rejects.toThrow(BadRequestException);
    await expect(
      service.updateProfile(baseUser.id, { displayName: 'a'.repeat(51) }),
    ).rejects.toThrow(BadRequestException);
  });

  it('rejects missing avatarFileId with 400', async () => {
    const { db } = makeDb({ user: baseUser, file: undefined });
    const service = new UsersService(db, makeSigner());

    await expect(
      service.updateProfile(baseUser.id, { avatarFileId: validFile.id }),
    ).rejects.toThrow(BadRequestException);
  });

  it('rejects avatarFileId uploaded by another user with 400', async () => {
    const { db } = makeDb({
      user: baseUser,
      file: {
        ...validFile,
        uploaderUserId: '00000000-0000-4000-8000-000000000002',
      },
    });
    const service = new UsersService(db, makeSigner());

    await expect(
      service.updateProfile(baseUser.id, { avatarFileId: validFile.id }),
    ).rejects.toThrow(BadRequestException);
  });

  it('rejects avatarFileId attached to a room with 400', async () => {
    const { db } = makeDb({
      user: baseUser,
      file: {
        ...validFile,
        roomId: '00000000-0000-4000-8000-000000000010',
      },
    });
    const service = new UsersService(db, makeSigner());

    await expect(
      service.updateProfile(baseUser.id, { avatarFileId: validFile.id }),
    ).rejects.toThrow(BadRequestException);
  });

  it('rejects avatarFileId larger than 5 MB with 400', async () => {
    const { db } = makeDb({
      user: baseUser,
      file: {
        ...validFile,
        sizeBytes: 5 * 1024 * 1024 + 1,
      },
    });
    const service = new UsersService(db, makeSigner());

    await expect(
      service.updateProfile(baseUser.id, { avatarFileId: validFile.id }),
    ).rejects.toThrow(BadRequestException);
  });

  it('rejects locked or missing users', async () => {
    const locked = new UsersService(
      makeDb({ user: { ...baseUser, status: 'LOCKED' } }).db,
      makeSigner(),
    );
    await expect(
      locked.updateProfile(baseUser.id, { displayName: 'New' }),
    ).rejects.toThrow(ForbiddenException);

    const missing = new UsersService(
      makeDb({ user: undefined }).db,
      makeSigner(),
    );
    await expect(
      missing.updateProfile(baseUser.id, { displayName: 'New' }),
    ).rejects.toThrow(UnauthorizedException);
  });
});
