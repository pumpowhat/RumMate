import { describe, expect, it, vi } from 'vitest';
import { ChatGateway } from './chat.gateway.js';

const roomId = '7f1c2a3e-1d2b-4c5d-8e9f-0a1b2c3d4e5f';

function setUp(query: () => Promise<{ userId: string }[]>) {
  const socket = {
    id: 's1',
    data: { userId: 'u1' },
    emit: vi.fn(),
    leave: vi.fn(),
  };
  const subscribers = new Set([socket.id]);
  const emit = vi.fn();
  const namespace = {
    adapter: { rooms: new Map([[`chat:${roomId}`, subscribers]]) },
    in: () => ({ fetchSockets: () => Promise.resolve([socket]) }),
    to: vi.fn(() => ({ emit })),
    use: vi.fn(),
  };
  const db = { select: () => ({ from: () => ({ where: query }) }) };
  const gateway = new ChatGateway(
    db as never,
    {} as never,
    {} as never,
    {} as never,
    { onNotification: vi.fn() } as never,
  );
  gateway.afterInit(namespace as never);
  const logger = vi
    .spyOn(
      (gateway as unknown as { logger: { error: () => void } }).logger,
      'error',
    )
    .mockImplementation(() => undefined);
  const flush = () => (gateway as unknown as { outbox: Promise<void> }).outbox;
  return { gateway, emit, socket, logger, flush, namespace, subscribers };
}

describe('ChatGateway.publish', () => {
  it('drops an event when the membership check fails and still sends the next one', async () => {
    const query = vi
      .fn<() => Promise<{ userId: string }[]>>()
      .mockRejectedValueOnce(new Error('connection lost'))
      .mockResolvedValueOnce([{ userId: 'u1' }]);
    const { gateway, emit, socket, logger, flush } = setUp(query);
    const read = { roomId, reader: { memberId: 'm1' } } as never;

    gateway.publish('message:read', read);
    await flush();
    expect(emit).not.toHaveBeenCalled();
    expect(logger).toHaveBeenCalledOnce();

    gateway.publish('message:read', read);
    await flush();
    expect(emit).toHaveBeenCalledExactlyOnceWith('message:read', read);
    expect(socket.leave).not.toHaveBeenCalled();
  });

  it('targets only checked sockets that are still subscribed', async () => {
    const { gateway, namespace, subscribers, flush } = setUp(() => {
      subscribers.add('joined-during-check');
      return Promise.resolve([{ userId: 'u1' }]);
    });
    const read = { roomId, reader: { memberId: 'm1' } } as never;
    gateway.publish('message:read', read);
    await flush();

    expect(namespace.to).toHaveBeenCalledExactlyOnceWith(['s1']);

    subscribers.delete('s1');
    gateway.publish('message:read', read);
    await flush();

    expect(namespace.to).toHaveBeenCalledOnce();
  });

  it('tells former members and removes them from the topic before sending', async () => {
    const { gateway, emit, socket, flush } = setUp(() => Promise.resolve([]));
    gateway.publish('message:read', {
      roomId,
      reader: { memberId: 'm1' },
    } as never);
    await flush();
    expect(socket.emit).toHaveBeenCalledWith('room:removed', { roomId });
    expect(socket.leave).toHaveBeenCalledWith(`chat:${roomId}`);
    expect(emit).not.toHaveBeenCalled();
  });
});
