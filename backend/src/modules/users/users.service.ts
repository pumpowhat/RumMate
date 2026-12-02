import {
  ForbiddenException,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { eq } from 'drizzle-orm';
import type { Database } from '../../database/database.types.js';
import { users } from '../../database/schema/identity.js';

export function requireActiveUser<
  T extends Pick<typeof users.$inferSelect, 'status'>,
>(user: T | undefined): T {
  if (!user) throw new UnauthorizedException();
  if (user.status === 'LOCKED')
    throw new ForbiddenException('Account is locked');
  return user;
}

@Injectable()
export class UsersService {
  constructor(@InjectDrizzle() private readonly db: Database) {}

  async findById(id: string) {
    const [user] = await this.db
      .select({
        id: users.id,
        email: users.email,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        systemRole: users.systemRole,
        status: users.status,
      })
      .from(users)
      .where(eq(users.id, id));
    return user;
  }
}
