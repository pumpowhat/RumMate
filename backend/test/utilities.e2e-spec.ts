import type { INestApplication } from '@nestjs/common';
import { getDrizzleToken } from '@nestjs/drizzle';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { and, eq, inArray } from 'drizzle-orm';
import request from 'supertest';
import type { App } from 'supertest/types.js';
import { configureApp } from '../src/app.setup.js';
import type { Database } from '../src/database/database.types.js';
import {
  expenseSplits,
  expenses,
  files,
  invites,
  memberBalances,
  meterReadings,
  roomMembers,
  rooms,
  users,
  utilityTariffs,
} from '../src/database/schema/index.js';
import { currentLocalMonth } from '../src/modules/stays/stay-days.js';
import {
  METER_READER,
  type MeterReader,
} from '../src/modules/utilities/meter-reader.js';

const png = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jvZkAAAAASUVORK5CYII=',
  'base64',
);

describe('Utilities (PostgreSQL e2e)', () => {
  let app: INestApplication<App>;
  let db: Database;
  let jwt: JwtService;
  let dir: string;
  let room: string;
  let otherRoom: string;
  let photo: string;
  let otherPhoto: string;
  let residentMember: string;
  const owner = randomUUID();
  const resident = randomUUID();
  const outsider = randomUUID();
  const ownerToken = () => jwt.sign({ sub: owner, role: 'USER' });
  const residentToken = () => jwt.sign({ sub: resident, role: 'USER' });
  const outsiderToken = () => jwt.sign({ sub: outsider, role: 'USER' });
  const readerMock = vi.fn<MeterReader['read']>();
  const fakeReader: MeterReader = {
    read: (input) => readerMock(input),
  };
  const http = () => request(app.getHttpServer());
  const route = (path: string, roomId = room) =>
    `/api/v1/rooms/${roomId}/${path}`;
  const post = (path: string, body: object, token = ownerToken()) =>
    http().post(route(path)).auth(token, { type: 'bearer' }).send(body);
  const putTariff = (kind: string, body: object, token = ownerToken()) =>
    http()
      .put(route(`tariffs/${kind}`))
      .auth(token, { type: 'bearer' })
      .send(body);
  const get = (path: string, token = ownerToken()) =>
    http().get(route(path)).auth(token, { type: 'bearer' });
  const reading = (periodStart: string, data: object = {}) => ({
    kind: 'ELECTRIC',
    periodStart,
    endIndex: 1418,
    photoFileId: photo,
    ...data,
  });
  const tiers = [
    { lowerUsage: 0, upperUsage: 100, unitPrice: 2_000 },
    { lowerUsage: 100, upperUsage: 200, unitPrice: 2_500 },
    { lowerUsage: 200, upperUsage: 300, unitPrice: 3_000 },
    { lowerUsage: 300, unitPrice: 3_500 },
  ];

  beforeAll(async () => {
    dir = await mkdtemp(join(tmpdir(), 'rummate-utilities-e2e-'));
    vi.stubEnv('FILE_STORAGE_DIR', dir);
    vi.stubEnv('JWT_ACCESS_SECRET', 'utilities-e2e-secret-only-123456789');
    const { AppModule } = await import('../src/app.module.js');
    const testing = await Test.createTestingModule({
      imports: [AppModule],
    })
      .overrideProvider(METER_READER)
      .useValue(fakeReader)
      .compile();
    app = testing.createNestApplication();
    configureApp(app);
    await app.init();
    db = app.get<Database>(getDrizzleToken());
    jwt = app.get(JwtService);
    await db.insert(users).values(
      [owner, resident, outsider].map((id, index) => ({
        id,
        displayName:
          index === 0 ? 'Owner' : index === 1 ? 'Resident' : 'Outsider',
        email: `${id}@example.com`,
        passwordHash: 'unused',
      })),
    );
    const createRoom = async (name: string) => {
      const response = await http()
        .post('/api/v1/rooms')
        .auth(ownerToken(), { type: 'bearer' })
        .send({ name, maxMembers: 6 })
        .expect(201);
      return (response.body as { id: string }).id;
    };
    room = await createRoom('Utility room');
    otherRoom = await createRoom('Another utility room');
    const [member] = await db
      .insert(roomMembers)
      .values({ roomId: room, userId: resident, permissions: [] })
      .returning({ id: roomMembers.id });
    residentMember = member.id;
    await db
      .insert(memberBalances)
      .values({ roomId: room, memberId: residentMember });
    const proofs = await db
      .insert(files)
      .values(
        [room, otherRoom].map((roomId) => ({
          roomId,
          uploaderUserId: owner,
          mimeType: 'image/jpeg',
          storageKey: randomUUID(),
          sizeBytes: 100,
          sha256: 'a'.repeat(64),
        })),
      )
      .returning({ id: files.id });
    [photo, otherPhoto] = proofs.map(({ id }) => id);
  });

  afterAll(async () => {
    try {
      if (!db) return;
      const roomIds = [room, otherRoom].filter(Boolean);
      await db.transaction(async (tx) => {
        if (roomIds.length > 0) {
          await tx
            .delete(meterReadings)
            .where(inArray(meterReadings.roomId, roomIds));
          await tx
            .delete(expenseSplits)
            .where(inArray(expenseSplits.roomId, roomIds));
          await tx.delete(expenses).where(inArray(expenses.roomId, roomIds));
          await tx
            .delete(utilityTariffs)
            .where(inArray(utilityTariffs.roomId, roomIds));
          await tx.delete(files).where(inArray(files.roomId, roomIds));
          await tx.delete(invites).where(inArray(invites.roomId, roomIds));
          await tx
            .delete(memberBalances)
            .where(inArray(memberBalances.roomId, roomIds));
          await tx
            .delete(roomMembers)
            .where(inArray(roomMembers.roomId, roomIds));
          await tx.delete(rooms).where(inArray(rooms.id, roomIds));
        }
        await tx
          .delete(users)
          .where(inArray(users.id, [owner, resident, outsider]));
      });
    } finally {
      await app?.close();
      await rm(dir, { recursive: true, force: true });
      vi.unstubAllEnvs();
    }
  });

  it('validates pricing modes and versions, and uses the tariff on the billing month’s first day', async () => {
    const input = { pricingMode: 'TIERED', effectiveFrom: '2025-01-01', tiers };
    await get('tariffs?kind=ELECTRIC')
      .expect(422)
      .expect(({ body }: { body: unknown }) => {
        expect(body).toMatchObject({ message: 'Tariff not set' });
      });
    await post('meter-readings/preview', {
      kind: 'ELECTRIC',
      periodStart: '2025-01-01',
      startIndex: 0,
      endIndex: 2,
    }).expect(422);
    await putTariff('ELECTRIC', input, residentToken()).expect(403);
    await putTariff('ELECTRIC', {
      ...input,
      tiers: [{ ...tiers[0] }, { lowerUsage: 101, unitPrice: 1 }],
    }).expect(400);
    await putTariff('ELECTRIC', {
      ...input,
      tiers: [{ ...tiers[0] }, { lowerUsage: 99, unitPrice: 1 }],
    }).expect(400);
    await putTariff('STEAM', input).expect(400);
    await putTariff('ELECTRIC', input).expect(200);
    await putTariff('ELECTRIC', input).expect(409);
    await putTariff('ELECTRIC', {
      pricingMode: 'FLAT',
      effectiveFrom: '2025-02-15',
      flatUnitPrice: 4200,
    }).expect(200);

    await get('tariffs?kind=ELECTRIC&periodStart=2025-02-01', residentToken())
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ pricingMode: 'TIERED', tiers }),
      );
    await get('tariffs?kind=ELECTRIC&periodStart=2025-03-01')
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({
          pricingMode: 'FLAT',
          flatUnitPrice: 4200,
        }),
      );
    await post('meter-readings/preview', {
      kind: 'ELECTRIC',
      periodStart: '2025-01-01',
      startIndex: 1000,
      endIndex: 1418,
    })
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ usage: 418, amount: 1_163_000 }),
      );
    await post('meter-readings/preview', {
      kind: 'ELECTRIC',
      startIndex: 1e-7,
      endIndex: 1,
    }).expect(400);
    await post('meter-readings/preview', {
      kind: 'ELECTRIC',
      startIndex: 2,
      endIndex: 1,
    }).expect(400);
  });

  it('records proof and history, infers the previous index and converts a reading into one F12 expense', async () => {
    await post('meter-readings', reading('2025-01-01')).expect(400);
    const first = reading('2025-01-01', { startIndex: 1000 });
    await post('meter-readings', { ...first, photoFileId: otherPhoto }).expect(
      422,
    );
    const created = await post('meter-readings', first, residentToken())
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({
          startIndex: 1000,
          endIndex: 1418,
          amount: 1_163_000,
          photoFileId: photo,
          expenseId: null,
          recordedByMemberId: residentMember,
        }),
      );
    const { id } = created.body as { id: string };
    await post('meter-readings', first)
      .expect(409)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ message: 'Reading already exists' }),
      );
    await post(
      'meter-readings',
      reading('2025-02-01', { endIndex: 1400 }),
    ).expect(400);
    const zero = await post('meter-readings', reading('2025-02-01'))
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ startIndex: 1418, usage: 0, amount: 0 }),
      );
    const { id: zeroId } = zero.body as { id: string };
    await post(`meter-readings/${zeroId}/expense`, {
      splitMode: 'EQUAL',
    }).expect(422);
    await post(
      `meter-readings/${id}/expense`,
      { splitMode: 'EQUAL' },
      residentToken(),
    ).expect(403);
    await post(`meter-readings/${id}/expense`, {
      splitMode: 'PERCENT',
      splits: [{ memberId: residentMember, weight: 10 }],
    }).expect(422);

    const results = await Promise.all([
      post(`meter-readings/${id}/expense`, { splitMode: 'EQUAL' }),
      post(`meter-readings/${id}/expense`, { splitMode: 'EQUAL' }),
    ]);
    expect(
      results.map((result) => result.status).sort((a, b) => a - b),
    ).toEqual([201, 409]);
    const [expense] = await db
      .select()
      .from(expenses)
      .where(and(eq(expenses.roomId, room), eq(expenses.sourceId, id)));
    expect(expense).toMatchObject({
      source: 'UTILITY',
      sourceId: id,
      category: 'UTILITIES',
      amount: 1_163_000,
      receiptFileId: photo,
    });
    const balances = await db
      .select()
      .from(memberBalances)
      .where(eq(memberBalances.roomId, room));
    expect(balances).toHaveLength(2);
    await get('meter-readings?kind=ELECTRIC', residentToken())
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({
          canManageTariffs: false,
          canCreateExpense: false,
          items: [
            { id: zeroId, expenseId: null },
            { id, expenseId: expense.id, amount: 1_163_000 },
          ],
        }),
      );
    await get('meter-readings?kind=WATER')
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ items: [] }),
      );
    await http()
      .get(route('meter-readings', otherRoom))
      .auth(residentToken(), { type: 'bearer' })
      .expect(403);
  });

  it('lets a wrong expense or reading be removed and entered again', async () => {
    const expensePath = (id: string) => route(`expenses/${id}`);
    const later = await post(
      'meter-readings',
      reading('2025-04-01', { endIndex: 1500 }),
    )
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ startIndex: 1418, amount: 344_400 }),
      );
    const { id } = later.body as { id: string };
    await post('meter-readings', reading('2025-03-01'))
      .expect(409)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({
          message: 'A later reading already exists',
        }),
      );
    const history = await get('meter-readings?kind=ELECTRIC').expect(200);
    const february = (
      history.body as { items: { id: string; periodStart: string }[] }
    ).items.find((item) => item.periodStart === '2025-02-01');
    await http()
      .delete(route(`meter-readings/${february?.id}`))
      .auth(ownerToken(), { type: 'bearer' })
      .expect(409);
    await http()
      .delete(route(`meter-readings/${id}`))
      .auth(residentToken(), { type: 'bearer' })
      .expect(403);

    const billed = await post(`meter-readings/${id}/expense`, {
      splitMode: 'EQUAL',
    }).expect(201);
    const expense = billed.body as {
      id: string;
      splits: { memberId: string }[];
    };
    await http()
      .delete(route(`meter-readings/${id}`))
      .auth(ownerToken(), { type: 'bearer' })
      .expect(409);

    // 82 kWh at the flat 4,200 VND from February. The amount comes from the
    // meter; the split can still change.
    const members = expense.splits.map(({ memberId }) => ({ memberId }));
    await http()
      .patch(expensePath(expense.id))
      .auth(ownerToken(), { type: 'bearer' })
      .send({ amount: 1, splitMode: 'EQUAL', members })
      .expect(422);
    await http()
      .patch(expensePath(expense.id))
      .auth(ownerToken(), { type: 'bearer' })
      .send({ amount: 344_400, splitMode: 'EQUAL', members: [members[0]] })
      .expect(200);

    // Deleting the expense frees the reading, which can be billed again.
    await http()
      .delete(expensePath(expense.id))
      .auth(ownerToken(), { type: 'bearer' })
      .expect(204);
    const freed = await get('meter-readings?kind=ELECTRIC').expect(200);
    expect(
      (freed.body as { items: { id: string }[] }).items.find(
        (item) => item.id === id,
      ),
    ).toMatchObject({ expenseId: null });
    const again = await post(`meter-readings/${id}/expense`, {
      splitMode: 'EQUAL',
    }).expect(201);
    const againId = (again.body as { id: string }).id;
    expect(againId).not.toBe(expense.id);

    // A reading is deleted once its expense is gone, then entered again.
    await http()
      .delete(expensePath(againId))
      .auth(ownerToken(), { type: 'bearer' })
      .expect(204);
    await http()
      .delete(route(`meter-readings/${id}`))
      .auth(ownerToken(), { type: 'bearer' })
      .expect(204);
    await post('meter-readings', reading('2025-03-01', { endIndex: 1450 }))
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ startIndex: 1418, amount: 134_400 }),
      );
  });

  it('uses the billing month for the default days split through F12', async () => {
    const periodStart = `${currentLocalMonth()}-01`;
    await putTariff('WATER', {
      pricingMode: 'FLAT',
      effectiveFrom: periodStart,
      flatUnitPrice: 18_000,
    }).expect(200);
    const saved = await post(
      'meter-readings',
      reading(periodStart, {
        kind: 'WATER',
        startIndex: 10,
        endIndex: 11.5,
      }),
    ).expect(201);
    const { id } = saved.body as { id: string };
    await post(`meter-readings/${id}/expense`, { splitMode: 'DAYS' })
      .expect(201)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({
          amount: 27_000,
          splitMode: 'DAYS',
          stayFrom: periodStart,
        }),
      );
  });

  it('scans a meter photo with OCR, returns warnings, and enforces room access and rate limits', async () => {
    const uploaded = await http()
      .post('/api/v1/files')
      .auth(ownerToken(), { type: 'bearer' })
      .field('roomId', room)
      .attach('file', png, 'meter.png')
      .expect(201);
    const uploadedPhotoId = (uploaded.body as { id: string }).id;

    readerMock.mockResolvedValueOnce(
      JSON.stringify({
        reading: 1512.5,
        rawText: '01512.5',
        detectedKind: 'ELECTRIC',
        confidence: 0.94,
      }),
    );
    await post('meter-readings/ocr', {
      kind: 'ELECTRIC',
      photoFileId: uploadedPhotoId,
      periodStart: '2025-05-01',
    })
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toEqual({
          reading: 1512.5,
          rawText: '01512.5',
          detectedKind: 'ELECTRIC',
          confidence: 0.94,
          warnings: [],
          previousEndIndex: 1450,
        }),
      );

    readerMock.mockResolvedValueOnce(
      JSON.stringify({
        reading: 1400,
        rawText: '1400',
        detectedKind: 'WATER',
        confidence: 0.9,
      }),
    );
    await post('meter-readings/ocr', {
      kind: 'ELECTRIC',
      photoFileId: uploadedPhotoId,
      periodStart: '2025-05-01',
    })
      .expect(200)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toEqual({
          reading: 1400,
          rawText: '1400',
          detectedKind: 'WATER',
          confidence: 0.9,
          warnings: ['KIND_MISMATCH', 'BELOW_PREVIOUS'],
          previousEndIndex: 1450,
        }),
      );

    readerMock.mockResolvedValueOnce(
      JSON.stringify({
        reading: null,
        rawText: null,
        detectedKind: 'UNKNOWN',
        confidence: 0.2,
      }),
    );
    await post('meter-readings/ocr', {
      kind: 'ELECTRIC',
      photoFileId: uploadedPhotoId,
      periodStart: '2025-05-01',
    })
      .expect(422)
      .expect(({ body }: { body: unknown }) =>
        expect(body).toMatchObject({ message: 'Meter not readable' }),
      );

    await post('meter-readings/ocr', {
      kind: 'ELECTRIC',
      photoFileId: otherPhoto,
      periodStart: '2025-05-01',
    }).expect(404);

    await post(
      'meter-readings/ocr',
      {
        kind: 'ELECTRIC',
        photoFileId: uploadedPhotoId,
        periodStart: '2025-05-01',
      },
      outsiderToken(),
    ).expect(403);

    await post('meter-readings/ocr', {
      kind: 'ELECTRIC',
      photoFileId: uploadedPhotoId,
      periodStart: '2025-05-02',
    }).expect(400);

    readerMock.mockResolvedValue(
      JSON.stringify({
        reading: 1500,
        rawText: '1500',
        detectedKind: 'ELECTRIC',
        confidence: 0.95,
      }),
    );
    for (let i = 0; i < 5; i += 1) {
      await post(
        'meter-readings/ocr',
        {
          kind: 'ELECTRIC',
          photoFileId: uploadedPhotoId,
          periodStart: '2025-05-01',
        },
        residentToken(),
      ).expect(200);
    }
    const limited = await post(
      'meter-readings/ocr',
      {
        kind: 'ELECTRIC',
        photoFileId: uploadedPhotoId,
        periodStart: '2025-05-01',
      },
      residentToken(),
    ).expect(429);
    expect(Number(limited.headers['retry-after'])).toBeGreaterThanOrEqual(1);
  });
});
