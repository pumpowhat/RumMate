import type { RoomMembership } from './access.types.js';

export const ROOM_MEMBERSHIP_READER = Symbol('roomMembershipReader');

export interface RoomMembershipReader {
  findActiveMember(
    roomId: string,
    userId: string,
  ): Promise<RoomMembership | null>;
}
