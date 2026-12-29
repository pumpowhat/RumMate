import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { createHash, randomUUID } from 'node:crypto';
import { access, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray, sql } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { io, type Socket } from 'socket.io-client';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import { FilesCleanupService } from '../src/modules/files/files-cleanup.service.js';
import {
  chatReadStates,
  expenses,
  expenseSplits,
  files,
  invites,
  messageAttachments,
  messageReactions,
  messages,
  polls,
  memberBalances,
  roomFunds,
  roomMembers,
  rooms,
  users,
} from '../src/database/schema/index.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);
const invalidImage = 'Only JPEG, PNG or WebP images up to 10 MB';
const filesPath = '/api/v1/files';

function nextEvent(socket: Socket, event: string) {
  return new Promise<unknown>((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new Error(`Missing ${event}`)),
      2_000,
    );
    socket.once(event, (payload: unknown) => {
      clearTimeout(timer);
      resolve(payload);
    });
  });
}

describe('Chat and image files (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let roomId: string;
  let otherRoomId: string;
  const owner = randomUUID();
  const member = randomUUID();
  const outsider = randomUUID();
  const people = [owner, member, outsider];
  const sockets: Socket[] = [];
  const http = () => request(app.getHttpServer());
  const token = (sub: string) => jwt.sign({ sub, role: 'USER' });
  const upload = (user: string, room?: string) => {
    const req = http().post(filesPath).auth(token(user), { type: 'bearer' });
    return room ? req.field('roomId', room) : req;
  };
  const link = (user: string, id: string) =>
    http().get(`${filesPath}/${id}/url`).auth(token(user), { type: 'bearer' });

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-files-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'files-e2e-only-secret');
    const { AppModule } = await import('../src/app.module.js');
    const module = await Test.createTestingModule({
      imports: [AppModule],
    }).compile();
    app = module.createNestApplication();
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    await db.insert(users).values(
      people.map((id) => ({
        id,
        email: `${id}@example.com`,
        displayName: 'Tester',
        passwordHash: 'unused',
      })),
    );
    const room = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name: 'Room files', maxMembers: 4 })
      .expect(201);
    roomId = (room.body as { id: string }).id;
    await db.insert(roomMembers).values({ roomId, userId: member });
    const otherRoom = await http()
      .post('/api/v1/rooms')
      .auth(token(owner), { type: 'bearer' })
      .send({ name: 'Other room', maxMembers: 4 })
      .expect(201);
    otherRoomId = (otherRoom.body as { id: string }).id;
  });

  afterAll(async () => {
    sockets.forEach((socket) => socket.disconnect());
    try {
      if (db)
        await db.transaction(async (tx) => {
          const roomIds = [roomId, otherRoomId].filter(Boolean);
          if (roomIds.length > 0) {
            await tx
              .delete(chatReadStates)
              .where(inArray(chatReadStates.roomId, roomIds));
            await tx
              .delete(messageReactions)
              .where(inArray(messageReactions.roomId, roomIds));
            await tx
              .delete(messageAttachments)
              .where(inArray(messageAttachments.roomId, roomIds));
            await tx.delete(messages).where(inArray(messages.roomId, roomIds));
            await tx.delete(polls).where(inArray(polls.roomId, roomIds));
            await tx
              .delete(expenseSplits)
              .where(inArray(expenseSplits.roomId, roomIds));
            await tx.delete(expenses).where(inArray(expenses.roomId, roomIds));
          }
          await tx.delete(files).where(inArray(files.uploaderUserId, people));
          if (roomIds.length > 0) {
            await tx
              .delete(roomFunds)
              .where(inArray(roomFunds.roomId, roomIds));
            await tx
              .delete(memberBalances)
              .where(inArray(memberBalances.roomId, roomIds));
            await tx.delete(invites).where(inArray(invites.roomId, roomIds));
            await tx
              .delete(roomMembers)
              .where(inArray(roomMembers.roomId, roomIds));
            await tx.delete(rooms).where(inArray(rooms.id, roomIds));
          }
          await tx.delete(users).where(inArray(users.id, people));
        });
    } finally {
      await app?.close();
      await rm(dir, { force: true, recursive: true });
      vi.unstubAllEnvs();
    }
  });

  async function createSocket(accessToken: string) {
    const socket = io(`${await app.getUrl()}/chat`, {
      auth: { token: accessToken },
      autoConnect: false,
      forceNew: true,
      reconnection: false,
      timeout: 2_000,
    });
    sockets.push(socket);
    return socket;
  }

  async function connect(userId: string) {
    const socket = await createSocket(token(userId));
    await new Promise<void>((resolve, reject) => {
      socket.once('connect', resolve).once('connect_error', reject).connect();
    });
    return socket;
  }

  const pollsPath = () => `/api/v1/rooms/${roomId}/polls`;
  const pollDraft = (overrides: object = {}) => ({
    question: 'Chọn lịch dọn phòng',
    options: ['Thứ bảy', 'Chủ nhật'],
    multiple: false,
    deadline: new Date(Date.now() + 300_000).toISOString(),
    ...overrides,
  });
  const createPoll = (overrides: object = {}) =>
    http()
      .post(pollsPath())
      .auth(token(owner), { type: 'bearer' })
      .send(pollDraft(overrides));

  it('lists polls with a cursor and creates a chat card visible by REST and socket', async () => {
    const socket = await connect(member);
    let pollId: string | undefined;
    try {
      expect(
        await socket.timeout(2_000).emitWithAck('room:join', { roomId }),
      ).toEqual({ ok: true });
      const first = await createPoll().expect(201);
      const event = nextEvent(socket, 'message:new');
      const second = await createPoll({
        question: 'Ngày họp phòng',
        postToChat: true,
      }).expect(201);
      const { id } = second.body as { id: string };
      pollId = id;
      const card = {
        type: 'POLL_CARD',
        poll: { id, question: 'Ngày họp phòng', voterCount: 0 },
      };
      expect(await event).toMatchObject(card);
      const chat = await http()
        .get(`/api/v1/rooms/${roomId}/messages`)
        .auth(token(member), { type: 'bearer' })
        .expect(200);
      expect(chat.body).toEqual(
        expect.arrayContaining([expect.objectContaining(card)]),
      );
      const page = await http()
        .get(pollsPath())
        .query({ limit: 1 })
        .auth(token(member), { type: 'bearer' })
        .expect(200);
      const { nextCursor } = page.body as { nextCursor: string };
      expect(page.body).toMatchObject({ items: [{ id }] });
      const next = await http()
        .get(pollsPath())
        .query({ limit: 1, cursor: nextCursor })
        .auth(token(member), { type: 'bearer' })
        .expect(200);
      expect(next.body).toMatchObject({
        items: [{ id: (first.body as { id: string }).id }],
      });
      await http()
        .get(pollsPath())
        .auth(token(outsider), { type: 'bearer' })
        .expect(403);
    } finally {
      socket.disconnect();
      if (pollId) await db.delete(messages).where(eq(messages.pollId, pollId));
    }
  });

  it('rolls back the poll if posting its card fails', async () => {
    const { ChatService } = await import('../src/modules/chat/chat.service.js');
    const chat = app.get(ChatService);
    const insert = vi
      .spyOn(chat, 'insertPollCard')
      .mockRejectedValueOnce(new Error('Card insertion failed'));
    const question = 'Rollback this poll';
    try {
      await createPoll({ question, postToChat: true }).expect(500);
      const rows = await db
        .select()
        .from(polls)
        .where(and(eq(polls.roomId, roomId), eq(polls.question, question)));
      expect(rows).toEqual([]);
    } finally {
      insert.mockRestore();
    }
  });

  it('validates poll deadlines and the number and contents of choices', async () => {
    await createPoll({ options: ['One'] }).expect(400);
    await createPoll({ options: ['One', '   '] }).expect(400);
    await createPoll({ deadline: '2000-01-01T00:00:00Z' }).expect(400);
  });

  it('replaces a single ballot atomically and rejects invalid ballots and unauthorized closing', async () => {
    const created = await createPoll().expect(201);
    const other = await createPoll().expect(201);
    const { id, options } = created.body as {
      id: string;
      options: { id: string }[];
    };
    const foreignOption = (other.body as { options: { id: string }[] })
      .options[0].id;
    const poll = `${pollsPath()}/${id}`;
    const vote = (optionIds: string[]) =>
      http()
        .put(`${poll}/votes`)
        .auth(token(member), { type: 'bearer' })
        .send({ optionIds });
    await vote(options.map((option) => option.id)).expect(400);
    await vote([foreignOption]).expect(422);
    await http()
      .post(`${poll}/close`)
      .auth(token(member), { type: 'bearer' })
      .expect(403);
    await Promise.all(options.map((option) => vote([option.id]).expect(200)));
    const detail = await http()
      .get(poll)
      .auth(token(member), { type: 'bearer' })
      .expect(200);
    const result = detail.body as {
      options: { votes: number }[];
      myOptionIds: string[];
    };
    expect(result.myOptionIds).toHaveLength(1);
    expect(
      result.options.reduce((total, choice) => total + choice.votes, 0),
    ).toBe(1);
    expect(detail.body).toMatchObject({ voterCount: 1, memberCount: 2 });
    await http()
      .post(`${poll}/close`)
      .auth(token(owner), { type: 'bearer' })
      .expect(200);
    await vote([options[0].id]).expect(409);
  });

  it('broadcasts changes for multiple choices, withdrawing and automatic closure', async () => {
    const created = await createPoll({ multiple: true }).expect(201);
    const { id, options } = created.body as {
      id: string;
      options: { id: string }[];
    };
    const poll = `${pollsPath()}/${id}`;
    const socket = await connect(owner);
    try {
      expect(
        await socket.timeout(2_000).emitWithAck('room:join', { roomId }),
      ).toEqual({ ok: true });
      const voteEvent = nextEvent(socket, 'poll:updated');
      await http()
        .put(`${poll}/votes`)
        .auth(token(member), { type: 'bearer' })
        .send({ optionIds: options.map((option) => option.id) })
        .expect(200);
      expect(await voteEvent).toMatchObject({
        pollId: id,
        voterCount: 1,
        status: 'OPEN',
      });

      const withdrawEvent = nextEvent(socket, 'poll:updated');
      await http()
        .delete(`${poll}/votes`)
        .auth(token(member), { type: 'bearer' })
        .expect(200);
      expect(await withdrawEvent).toMatchObject({ pollId: id, voterCount: 0 });

      const event = nextEvent(socket, 'poll:updated');
      await db
        .update(polls)
        .set({
          createdAt: sql`now() - interval '2 minutes'`,
          deadline: sql`now() - interval '1 minute'`,
        })
        .where(eq(polls.id, id));
      await http()
        .put(`${poll}/votes`)
        .auth(token(member), { type: 'bearer' })
        .send({ optionIds: [options[0].id] })
        .expect(409);
      const { PollsService } =
        await import('../src/modules/polls/polls.service.js');
      await app.get(PollsService).closeExpired();
      expect(await event).toMatchObject({ pollId: id, status: 'CLOSED' });
      const [stored] = await db.select().from(polls).where(eq(polls.id, id));
      expect(stored.closedAt).toBeInstanceOf(Date);
    } finally {
      socket.disconnect();
    }
  });

  it('stores a room image and serves bytes from a signed link issued to a member', async () => {
    const uploaded = await upload(owner, roomId)
      .attach('file', png, 'misnamed.txt')
      .expect(201);
    const file = uploaded.body as { id: string };
    expect(uploaded.body).toEqual({
      id: expect.any(String),
      mimeType: 'image/png',
      sizeBytes: png.length,
    });
    const [row] = await db.select().from(files).where(eq(files.id, file.id));
    expect(row).toMatchObject({
      roomId,
      uploaderUserId: owner,
      sha256: createHash('sha256').update(png).digest('hex'),
    });
    await link(outsider, file.id).expect(403);
    const granted = await link(member, file.id).expect(200);
    const signed = granted.body as { url: string; expiresAt: string };
    expect(Date.parse(signed.expiresAt)).toBeGreaterThan(Date.now());
    const served = await http()
      .get(signed.url)
      .expect('Content-Type', 'image/png')
      .expect('X-Content-Type-Options', 'nosniff')
      .expect(200);
    expect(served.body).toEqual(png);
    await http().get(`${signed.url}0`).expect(403);
    const now = vi
      .spyOn(Date, 'now')
      .mockReturnValue(Date.parse(signed.expiresAt));
    try {
      await http().get(signed.url).expect(403);
    } finally {
      now.mockRestore();
    }
  });

  it('rejects outsiders on upload and keeps personal files private', async () => {
    await upload(outsider, roomId).attach('file', png, 'photo.png').expect(403);
    const personal = await upload(owner)
      .attach('file', png, 'photo.png')
      .expect(201);
    const { id } = personal.body as { id: string };
    await link(member, id).expect(403);
    await link(owner, id).expect(200);
  });

  it('returns the same 400 for invalid content and oversized images', async () => {
    const wrong = await upload(owner)
      .attach('file', Buffer.from('plain text'), {
        filename: 'bad.png',
        contentType: 'image/png',
      })
      .expect(400);
    const big = Buffer.alloc(10 * 1024 * 1024 + 1);
    png.copy(big);
    const oversized = await upload(owner)
      .attach('file', big, 'large.png')
      .expect(400);
    expect(wrong.body).toMatchObject({ message: invalidImage });
    expect(oversized.body).toMatchObject({ message: invalidImage });
  });

  const chatPath = (id: string) => `/api/v1/rooms/${id}/messages`;
  const bearer = (user: string) => ({ Authorization: `Bearer ${token(user)}` });

  it('creates and pages text and image messages, newest first', async () => {
    const path = chatPath(roomId);
    await http().get(path).set(bearer(member)).expect(200, []);
    const text = await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'TEXT', content: '  Xin chào  ' })
      .expect(201);
    const textId = (text.body as { id: string }).id;
    expect(text.body).toMatchObject({
      content: 'Xin chào',
      attachments: [],
      replyTo: null,
      reactions: [],
      pin: null,
      isMine: true,
      sender: { userId: owner, displayName: 'Tester' },
    });
    const [first, second] = await Promise.all([
      upload(member, roomId).attach('file', png, 'first.png').expect(201),
      upload(member, roomId).attach('file', png, 'second.png').expect(201),
    ]);
    const fileIds = [second, first].map(
      ({ body }) => (body as { id: string }).id,
    );
    const image = await http()
      .post(path)
      .set(bearer(member))
      .send({ type: 'IMAGE', fileIds, replyToMessageId: textId })
      .expect(201);
    const imageId = (image.body as { id: string }).id;
    expect(image.body).toMatchObject({
      type: 'IMAGE',
      attachments: fileIds.map((fileId) => ({ fileId })),
      replyTo: { id: textId, type: 'TEXT', content: 'Xin chào' },
    });
    const firstPage = await http()
      .get(path)
      .query({ limit: 1 })
      .set(bearer(owner))
      .expect(200);
    expect(firstPage.body).toMatchObject([{ id: imageId, isMine: false }]);
    const secondPage = await http()
      .get(path)
      .query({ before: imageId })
      .set(bearer(owner))
      .expect(200);
    expect(secondPage.body).toMatchObject([{ id: textId, isMine: true }]);
    await http()
      .get(path)
      .query({ before: textId })
      .set(bearer(owner))
      .expect(200, []);
  });

  it('rejects invalid chat requests and references outside the room', async () => {
    const path = chatPath(roomId);
    const other = await http()
      .post(chatPath(otherRoomId))
      .set(bearer(owner))
      .send({ type: 'TEXT', content: 'Other room' })
      .expect(201);
    const replyToMessageId = (other.body as { id: string }).id;
    const uploadElsewhere = await upload(owner, otherRoomId)
      .attach('file', png, 'other.png')
      .expect(201);
    const foreignFileId = (uploadElsewhere.body as { id: string }).id;
    await http().get(path).set(bearer(outsider)).expect(403);
    await http()
      .post(path)
      .set(bearer(outsider))
      .send({ type: 'TEXT', content: 'Hello' })
      .expect(403);
    await http()
      .get(path)
      .query({ before: 'invalid' })
      .set(bearer(owner))
      .expect(400);
    await http()
      .get(path)
      .query({ before: replyToMessageId })
      .set(bearer(owner))
      .expect(400);
    await http().get(path).query({ limit: 51 }).set(bearer(owner)).expect(400);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'TEXT', content: '  	 ' })
      .expect(400);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'TEXT', content: 'a'.repeat(2001) })
      .expect(400);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'TEXT', content: 'a'.repeat(2000) })
      .expect(201);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'IMAGE', fileIds: [] })
      .expect(400);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({
        type: 'IMAGE',
        fileIds: Array.from({ length: 11 }, () => randomUUID()),
      })
      .expect(400);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'IMAGE', fileIds: [foreignFileId] })
      .expect(422);
    await http()
      .post(path)
      .set(bearer(owner))
      .send({ type: 'TEXT', content: 'Reply', replyToMessageId })
      .expect(422);
  });

  it('toggles reactions and owner pins and advances the read cursor atomically', async () => {
    const path = chatPath(roomId);
    const send = (content: string) =>
      http()
        .post(path)
        .set(bearer(owner))
        .send({ type: 'TEXT', content })
        .expect(201);
    const older = ((await send('Older')).body as { id: string }).id;
    const newer = ((await send('Newer')).body as { id: string }).id;
    await db
      .update(messages)
      .set({ createdAt: new Date() })
      .where(eq(messages.id, newer));
    const messagePath = `/api/v1/messages/${newer}`;
    const react = (user: string, emoji: string) =>
      http().post(`${messagePath}/reactions`).set(bearer(user)).send({ emoji });
    const pin = (user: string) =>
      http().post(`${messagePath}/pin`).set(bearer(user));
    await react(outsider, '👍').expect(403);
    await react(member, '👍').expect(200);
    await react(member, '❤️').expect(200);
    await pin(member).expect(403);
    await pin(owner).expect(200);
    const pinned = await http().get(path).set(bearer(owner)).expect(200);
    expect(
      (pinned.body as unknown[]).find(
        (row) => (row as { id: string }).id === newer,
      ),
    ).toMatchObject({
      pin: { pinnedAt: expect.any(String) },
      reactions: [{ emoji: '❤️' }],
    });
    await react(member, '❤️').expect(200);
    await pin(owner).expect(200);
    const unpinned = await http().get(path).set(bearer(owner)).expect(200);
    expect(
      (unpinned.body as unknown[]).find(
        (row) => (row as { id: string }).id === newer,
      ),
    ).toMatchObject({ pin: null, reactions: [] });
    const read = (lastReadMessageId: string) =>
      http()
        .post(`${path}/read`)
        .set(bearer(member))
        .send({ lastReadMessageId });
    await Promise.all([read(older).expect(200), read(newer).expect(200)]);
    await read(older).expect(200);
    const [state] = await db
      .select()
      .from(chatReadStates)
      .where(eq(chatReadStates.roomId, roomId));
    expect(state.lastReadMessageId).toBe(newer);
  });

  it('deletes unused uploads after a day and keeps attached or recent ones', async () => {
    const uploadPng = async () =>
      (
        (await upload(owner, roomId).attach('file', png, 'p.png').expect(201))
          .body as { id: string }
      ).id;
    const [unused, attached, recent] = [
      await uploadPng(),
      await uploadPng(),
      await uploadPng(),
    ];
    await http()
      .post(`/api/v1/rooms/${roomId}/messages`)
      .auth(token(owner), { type: 'bearer' })
      .send({ type: 'IMAGE', fileIds: [attached] })
      .expect(201);
    const dayAgo = new Date(Date.now() - 25 * 60 * 60 * 1000);
    await db
      .update(files)
      .set({ createdAt: dayAgo })
      .where(inArray(files.id, [unused, attached]));

    await app.get(FilesCleanupService).deleteUnused();

    const left = await db
      .select({ id: files.id })
      .from(files)
      .where(inArray(files.id, [unused, attached, recent]));
    expect(left.map((f) => f.id).sort()).toEqual([attached, recent].sort());
    await expect(access(join(dir, unused))).rejects.toThrow();
    await expect(access(join(dir, attached))).resolves.toBeUndefined();
    await link(member, attached).expect(200);
  });
  it('rejects socket connections with invalid or expired access tokens', async () => {
    const expired = jwt.sign({ sub: owner, role: 'USER' }, { expiresIn: -1 });
    for (const accessToken of ['invalid', expired]) {
      const socket = await createSocket(accessToken);
      const rejected = new Promise<Error>((resolve, reject) => {
        socket
          .once('connect_error', resolve)
          .once('connect', () =>
            reject(new Error('Unauthorized socket connected')),
          )
          .connect();
      });
      await expect(rejected).resolves.toMatchObject({
        message: 'Unauthorized',
      });
      expect(socket.connected).toBe(false);
    }
  });

  it('publishes committed chat changes to members of the joined room only', async () => {
    const [host, guest] = await Promise.all([connect(owner), connect(member)]);
    const other = await connect(owner);
    try {
      const join = (socket: Socket, id: string) =>
        socket.timeout(2_000).emitWithAck('room:join', { roomId: id });
      await expect(join(host, roomId)).resolves.toEqual({ ok: true });
      await expect(join(guest, roomId)).resolves.toEqual({ ok: true });
      await expect(join(guest, otherRoomId)).resolves.toEqual({
        error: 'Not a member of this room',
      });
      await expect(join(other, otherRoomId)).resolves.toEqual({ ok: true });
      const foreign = vi.fn();
      other.onAny(foreign);
      const missed = vi.fn();
      guest.on('message:new', missed);
      const foreignMessage = nextEvent(other, 'message:new');
      await http()
        .post(chatPath(otherRoomId))
        .set(bearer(owner))
        .send({ type: 'TEXT', content: 'Other room' })
        .expect(201);
      await foreignMessage;

      const guestMessage = nextEvent(guest, 'message:new');
      const hostMessage = nextEvent(host, 'message:new');
      const message = await http()
        .post(chatPath(roomId))
        .set(bearer(owner))
        .send({ type: 'TEXT', content: 'Live message' })
        .expect(201);
      const { id } = message.body as { id: string };
      await expect(guestMessage).resolves.toMatchObject({
        id,
        roomId,
        content: 'Live message',
      });
      await expect(hostMessage).resolves.toMatchObject({ id, roomId });

      const reaction = nextEvent(host, 'message:reaction');
      await http()
        .post(`/api/v1/messages/${id}/reactions`)
        .set(bearer(member))
        .send({ emoji: '👍' })
        .expect(200);
      await expect(reaction).resolves.toMatchObject({
        roomId,
        messageId: id,
        reaction: { emoji: '👍' },
      });
      const unreact = nextEvent(host, 'message:reaction');
      await http()
        .post(`/api/v1/messages/${id}/reactions`)
        .set(bearer(member))
        .send({ emoji: '👍' })
        .expect(200);
      await expect(unreact).resolves.toMatchObject({
        roomId,
        messageId: id,
        reaction: null,
      });

      const pin = nextEvent(guest, 'message:pin');
      await http()
        .post(`/api/v1/messages/${id}/pin`)
        .set(bearer(owner))
        .expect(200);
      await expect(pin).resolves.toMatchObject({
        roomId,
        messageId: id,
        pinnedMessage: { id },
        pin: { pinnedAt: expect.any(String) },
      });
      const read = nextEvent(host, 'message:read');
      await http()
        .post(`${chatPath(roomId)}/read`)
        .set(bearer(member))
        .send({ lastReadMessageId: id })
        .expect(200);
      await expect(read).resolves.toMatchObject({
        roomId,
        reader: { lastReadMessageId: id, displayName: 'Tester' },
      });
      await expect(
        http()
          .get(`${chatPath(roomId)}/state`)
          .set(bearer(owner))
          .expect(200),
      ).resolves.toMatchObject({
        body: {
          canPin: true,
          pinnedMessage: { id },
          readers: [expect.objectContaining({ lastReadMessageId: id })],
        },
      });
      expect(missed).toHaveBeenCalledTimes(1);
      expect(foreign.mock.calls.map(([event]) => event)).toEqual([
        'message:new',
      ]);
    } finally {
      [host, guest, other].forEach((socket) => socket.disconnect());
    }
  });

  it('sends and lists a same-room expense card and rejects unavailable expenses', async () => {
    async function expenseFor(room: string) {
      const [payer] = await db
        .select()
        .from(roomMembers)
        .where(eq(roomMembers.roomId, room));
      return db.transaction(async (tx) => {
        const [expense] = await tx
          .insert(expenses)
          .values({
            roomId: room,
            payerMemberId: payer.id,
            createdByMemberId: payer.id,
            title: 'Tiền điện',
            amount: 450_000,
            spentOn: '2026-12-08',
            splitMode: 'EQUAL',
          })
          .returning({ id: expenses.id });
        await tx.insert(expenseSplits).values({
          roomId: room,
          expenseId: expense.id,
          memberId: payer.id,
          share: 450_000,
        });
        return expense.id;
      });
    }
    const send = (expenseId?: string) =>
      http()
        .post(chatPath(roomId))
        .set(bearer(owner))
        .send({ type: 'EXPENSE_CARD', expenseId });
    const expenseId = await expenseFor(roomId);
    await send().expect(400);
    await send(randomUUID()).expect(422);
    await send(await expenseFor(otherRoomId)).expect(422);
    const { body } = await send(expenseId).expect(201);
    const expected = {
      type: 'EXPENSE_CARD',
      expense: {
        id: expenseId,
        title: 'Tiền điện',
        amount: 450_000,
        payerName: 'Tester',
      },
    };
    expect(body).toMatchObject(expected);
    const listed = await http()
      .get(chatPath(roomId))
      .set(bearer(member))
      .expect(200);
    expect(listed.body).toEqual(
      expect.arrayContaining([expect.objectContaining(expected)]),
    );

    // A deleted expense keeps the card but drops its details, in the list and the pin banner.
    await db
      .update(expenses)
      .set({ deletedAt: new Date() })
      .where(eq(expenses.id, expenseId));
    await http()
      .post(`/api/v1/messages/${body.id}/pin`)
      .set(bearer(owner))
      .expect(200);
    const afterDelete = await http()
      .get(chatPath(roomId))
      .set(bearer(member))
      .expect(200);
    const card = (afterDelete.body as { id: string }[]).find(
      ({ id }) => id === body.id,
    );
    expect(card).toMatchObject({ type: 'EXPENSE_CARD' });
    expect(card).not.toHaveProperty('expense');
    const state = await http()
      .get(`${chatPath(roomId)}/state`)
      .set(bearer(member))
      .expect(200);
    expect(state.body.pinnedMessage).toMatchObject({
      id: body.id,
      expenseTitle: null,
    });
  });

  it('stops sending room events to a socket that left the room or lost its membership', async () => {
    const [host, guest] = await Promise.all([connect(owner), connect(member)]);
    const join = (socket: Socket) =>
      socket.timeout(2_000).emitWithAck('room:join', { roomId });
    const post = (content: string) =>
      http()
        .post(chatPath(roomId))
        .set(bearer(owner))
        .send({ type: 'TEXT', content })
        .expect(201);
    try {
      await expect(join(host)).resolves.toEqual({ ok: true });
      await expect(join(guest)).resolves.toEqual({ ok: true });

      // room:leave unsubscribes this socket only.
      await expect(
        host.timeout(2_000).emitWithAck('room:leave', { roomId }),
      ).resolves.toEqual({ ok: true });
      const hostMissed = vi.fn();
      host.on('message:new', hostMissed);
      const guestGot = nextEvent(guest, 'message:new');
      await post('After host left');
      await guestGot;
      expect(hostMissed).not.toHaveBeenCalled();

      // A member who leaves is told once and stops getting events, though their socket stays connected.
      await expect(join(host)).resolves.toEqual({ ok: true });
      await db
        .update(roomMembers)
        .set({ status: 'LEFT', leftAt: new Date() })
        .where(
          and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, member)),
        );
      const guestMissed = vi.fn();
      guest.on('message:new', guestMissed);
      const guestTold = nextEvent(guest, 'room:removed');
      const hostGot = nextEvent(host, 'message:new');
      await post('After member left');
      await hostGot;
      await expect(guestTold).resolves.toEqual({ roomId });
      expect(guestMissed).not.toHaveBeenCalled();
      expect(guest.connected).toBe(true);
    } finally {
      await db
        .update(roomMembers)
        .set({ status: 'ACTIVE', leftAt: null })
        .where(
          and(eq(roomMembers.roomId, roomId), eq(roomMembers.userId, member)),
        );
      [host, guest].forEach((socket) => socket.disconnect());
    }
  });
});
