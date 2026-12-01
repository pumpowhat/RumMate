import {
  Inject,
  Injectable,
  type CanActivate,
  type ExecutionContext,
} from '@nestjs/common';
import { isUUID } from 'class-validator';
import type { AccessRequest } from './access.types.js';
import {
  ROOM_MEMBERSHIP_READER,
  type RoomMembershipReader,
} from './room-membership-reader.js';

@Injectable()
export class RoomMemberGuard implements CanActivate {
  constructor(
    @Inject(ROOM_MEMBERSHIP_READER)
    private readonly membershipReader: RoomMembershipReader,
  ) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    const request = context.switchToHttp().getRequest<AccessRequest>();
    const roomParam = request.params.roomId;
    if (typeof roomParam !== 'string' || !isUUID(roomParam) || !request.user) {
      return false;
    }

    const roomId = roomParam.toLowerCase();
    const userId = request.user.sub;
    const member = await this.membershipReader.findActiveMember(roomId, userId);
    if (
      member?.status !== 'ACTIVE' ||
      member.roomId !== roomId ||
      member.userId !== userId
    ) {
      return false;
    }
    request.roomMember = member;
    return true;
  }
}
