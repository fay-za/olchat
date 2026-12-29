// Optional MySQL integration test. Skipped unless MYSQL_TEST_* variables are set (see .env.example).
// Runs the real migrations and repository against a disposable database:  npm run test:integration
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import mysql from 'mysql2/promise';
import { loadConfig } from '../src/config.js';
import { runMigrations } from '../src/migrate.js';
import { MySqlRepository } from '../src/db/mysql.js';

const host = process.env.MYSQL_TEST_HOST;
const skip = !host ? 'MYSQL_TEST_HOST is not set' : false;

test('MySQL: migrations + repository round trip', { skip }, async () => {
  const cfg = loadConfig({
    ...process.env, REPO_MODE: 'mysql', MYSQL_HOST: host, MYSQL_PORT: process.env.MYSQL_TEST_PORT ?? '3306',
    MYSQL_USER: process.env.MYSQL_TEST_USER ?? 'olchat_test', MYSQL_PASSWORD: process.env.MYSQL_TEST_PASSWORD ?? '',
    MYSQL_DATABASE: process.env.MYSQL_TEST_DATABASE ?? 'olchat_test', MYSQL_SSL_CA: process.env.MYSQL_TEST_SSL_CA ?? '',
    MYSQL_REQUIRE_SSL: process.env.MYSQL_TEST_REQUIRE_SSL ?? 'false', MYSQL_SSL_REJECT_UNAUTHORIZED: 'false',
  });
  const admin = await mysql.createConnection({ host: cfg.db.host, port: cfg.db.port, user: cfg.db.user, password: cfg.db.password, multipleStatements: true });
  await admin.query(`DROP DATABASE IF EXISTS \`${cfg.db.database}\`; CREATE DATABASE \`${cfg.db.database}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;`);
  await admin.end();

  const ssl = cfg.db.requireSsl ? { rejectUnauthorized: cfg.db.rejectUnauthorized, ...(cfg.db.sslCaPath ? { ca: fs.readFileSync(cfg.db.sslCaPath, 'utf8') } : {}) } : undefined;
  const conn = await mysql.createConnection({ host: cfg.db.host, port: cfg.db.port, user: cfg.db.user, password: cfg.db.password, database: cfg.db.database, ssl, multipleStatements: true });
  const first = await runMigrations(conn, { log: () => {} });
  assert.ok(first.applied.length >= 1);
  const again = await runMigrations(conn, { log: () => {} });
  assert.equal(again.applied.length, 0);
  await conn.end();

  const pool = mysql.createPool({ host: cfg.db.host, port: cfg.db.port, user: cfg.db.user, password: cfg.db.password, database: cfg.db.database, ssl, charset: 'utf8mb4', timezone: 'Z' });
  const repo = new MySqlRepository(pool);
  const now = Date.now();
  await repo.createUser({ id: 'u1', username: 'alice', email: null, passwordHash: 'x', createdAt: now, updatedAt: now });
  const ch = await repo.createCharacter({ id: 'c1', ownerId: 'u1', name: 'Mira', tagline: 't', description: 'librarian dragon', personality: 'calm', scenarioText: '', greeting: '', exampleDialogue: '', avatarUrl: null, pronouns: 'none', category: 'Fantasy', language: 'en', visibility: 'public', tags: ['Fantasy', 'magic'], card: { _olchat: { voiceId: 'v' } }, remixOfId: null, creatorId: 'u1', creatorName: 'alice', createdAt: now, updatedAt: now });
  assert.deepEqual(ch.tags, ['fantasy', 'magic']);
  assert.equal(ch.card._olchat.voiceId, 'v');
  assert.equal((await repo.searchPublicCharacters({ q: 'dragon' })).total, 1);
  assert.equal((await repo.searchPublicCharacters({ q: 'dr' })).total, 1);
  assert.equal((await repo.searchPublicCharacters({ q: 'librarian dragon' })).total, 1);
  assert.equal((await repo.likeCharacter('u1', 'c1', now + 1)), 1);
  assert.equal((await repo.searchPublicCharacters({ sort: 'recommended', viewerId: 'u1' })).items[0].id, 'c1');
  await repo.addComment({ id: 'cm1', characterId: 'c1', userId: 'u1', body: 'hi', createdAt: now, updatedAt: now });
  assert.equal((await repo.listComments('c1')).items[0].username, 'alice');
  // owned data
  await repo.upsertChat('u1', { id: 'chat1', title: 'T', characterIds: ['c1'], createdAt: now, updatedAt: now + 5 });
  await repo.upsertMessage('u1', { id: 'm1', chatId: 'chat1', role: 'USER', characterId: null, sortIndex: 0, alternates: ['hi'], selectedAlternateIndex: 0, alternateMeta: [], createdAt: now, updatedAt: now + 6 });
  await repo.upsertScenario('u1', { id: 'sc1', title: 'S', description: '', characterId: null, orderMode: 'STRICT', milestones: [{ id: 'ms1', title: 'A', whatMustHappen: 'x', notes: '', pacingMinMessages: null, pacingMaxMessages: null, createdAt: now, updatedAt: now }], createdAt: now, updatedAt: now + 7 });
  await repo.upsertSummary('u1', { chatId: 'chat1', summaryText: 'sum', summarizedUpToMessageId: null, createdAt: now, updatedAt: now + 8 });
  await repo.upsertScenarioState('u1', { id: 'st1', chatId: 'chat1', scenarioId: 'sc1', progress: [{ milestoneId: 'ms1', status: 'COMPLETED' }], judgeCounter: 1, createdAt: now, updatedAt: now + 9 });
  await repo.setAppearance('u1', { appearance: { mode: 'dark' }, createdAt: now, updatedAt: now + 10 });
  await repo.addTombstone('u1', 'messages', 'm1', now + 11);
  // sync pull includes everything changed
  const pulled = await repo.syncPull('u1', now + 1);
  assert.equal(pulled.chats.length, 1);
  assert.equal(pulled.messages.length, 1);
  assert.equal(pulled.scenarios[0].milestones.length, 1);
  assert.equal(pulled.chatSummaries[0].summaryText, 'sum');
  assert.equal(pulled.chatScenarioStates[0].progress[0].status, 'COMPLETED');
  assert.deepEqual(pulled.appearance[0].appearance, { mode: 'dark' });
  assert.equal(pulled.tombstones[0].entityId, 'm1');
  // sync push LWW + conflict
  const pushed = await repo.syncPush('u1', { messages: [{ id: 'm1', chatId: 'chat1', role: 'USER', sortIndex: 0, alternates: ['stale'], updatedAt: now + 2 }] });
  assert.equal(pushed.conflicts.messages.length, 1);
  const ok = await repo.syncPush('u1', { messages: [{ id: 'm1', chatId: 'chat1', role: 'USER', sortIndex: 0, alternates: ['new'], updatedAt: now + 50 }] });
  assert.deepEqual(ok.applied.messages, ['m1']);
  assert.deepEqual((await repo.getMessage('m1', 'u1')).alternates, ['new']);
  await repo.close();
});
