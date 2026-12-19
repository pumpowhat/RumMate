import { Inject, Injectable, type ExecutionContext } from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import {
  InjectThrottlerOptions,
  InjectThrottlerStorage,
  ThrottlerGuard,
  type ThrottlerLimitDetail,
  type ThrottlerModuleOptions,
  type ThrottlerStorage,
} from '@nestjs/throttler';
import type { AccessRequest } from '../../common/guards/access.types.js';

export const RECEIPT_USER_THROTTLER = 'receipt_user';
export const RECEIPT_ROOM_THROTTLER = 'receipt_room';

@Injectable()
export class ReceiptScanThrottlerGuard extends ThrottlerGuard {
  protected readonly keyPrefix: string = 'receipt-scan';

  constructor(
    @InjectThrottlerOptions() options: ThrottlerModuleOptions,
    @InjectThrottlerStorage() storageService: ThrottlerStorage,
    @Inject(Reflector) reflector: Reflector,
  ) {
    super(options, storageService, reflector);
  }

  protected override generateKey(
    context: ExecutionContext,
    suffix: string,
    name: string,
  ): string {
    const req = context.switchToHttp().getRequest<AccessRequest>();
    if (name === RECEIPT_USER_THROTTLER) {
      const userId = req.user?.sub?.toLowerCase();
      if (userId) return `${this.keyPrefix}:user:${userId}`;
    }
    if (name === RECEIPT_ROOM_THROTTLER) {
      const paramRoomId =
        typeof req.params?.roomId === 'string' ? req.params.roomId : undefined;
      const roomId = (req.roomMember?.roomId ?? paramRoomId)?.toLowerCase();
      if (roomId) return `${this.keyPrefix}:room:${roomId}`;
    }
    return super.generateKey(context, suffix, name);
  }

  protected override async throwThrottlingException(
    context: ExecutionContext,
    throttlerLimitDetail: ThrottlerLimitDetail,
  ): Promise<void> {
    const { res } = this.getRequestResponse(context);
    const retryAfterSeconds = Math.max(
      1,
      Math.ceil(
        throttlerLimitDetail.timeToBlockExpire ||
          throttlerLimitDetail.timeToExpire ||
          throttlerLimitDetail.ttl / 1000,
      ),
    );
    this.setResponseHeader(res, 'Retry-After', String(retryAfterSeconds));
    await super.throwThrottlingException(context, throttlerLimitDetail);
  }
}
