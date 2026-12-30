// Server API tests against the in-memory repository (no MySQL needed):  node --test test/
import test from 'node:test';
import assert from 'node:assert/strict';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { MemoryRepository } from '../src/db/memory.js';
import { runMigrations } from '../src/migrate.js';

const BASE = '/olchat-api';

async function makeApp(overrides = {}) {
  const config = loadConfig({
    REPO_MODE: 'mock', OLCHAT_BASE_PATH: BASE, JWT_ACCESS_SECRET: 'test-access', JWT_REFRESH_SECRET: 'test-refresh',
    REGISTRATION_INVITE_CODE: '', BCRYPT_ROUNDS: '4', ...overrides,
  });
  const repository = new MemoryRepository();
  const app = await buildApp({ config, repository });
  return { app, repository, config };
}

let seq = 0;
async function register(app, name = `user${++seq}`) {
  const res = await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: name, password: 'Password123' } });
  assert.equal(res.statusCode, 201, res.body);
  const body = res.json();
  return { ...body, headers: { authorization: `Bearer ${body.accessToken}` } };
}

function characterPayload(extra = {}) {
  return {
    name: 'Mira', tagline: 'Night librarian', description: 'Keeps forbidden books.', personality: 'Calm, teasing',
    scenarioText: 'A rainy library.', greeting: 'Hello, wanderer.', exampleDialogue: '', tags: ['Fantasy', 'romance', 'fantasy'],
    category: 'Fantasy', visibility: 'public', ...extra,
  };
}

test('health + swagger docs + unknown route + prefix', async () => {
  const { app } = await makeApp();
  const health = await app.inject({ method: 'GET', url: `${BASE}/health` });
  assert.equal(health.statusCode, 200);
  assert.equal(health.json().status, 'ok');
  assert.equal((await app.inject({ method: 'GET', url: '/health' })).statusCode, 404);
  const nf = await app.inject({ method: 'GET', url: `${BASE}/nope` });
  assert.equal(nf.statusCode, 404);
  assert.equal(nf.json().error.code, 'not_found');
  const docs = await app.inject({ method: 'GET', url: `${BASE}/docs/json` });
  assert.equal(docs.statusCode, 200);
  assert.ok(docs.json().paths['/auth/login']); // paths are relative to servers[0].url, which includes the prefix
  assert.ok(docs.json().servers[0].url.endsWith(BASE));
  await app.close();
});

test('register validation, duplicate names, login, me, refresh rotation and reuse detection', async () => {
  const { app } = await makeApp();
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'ab', password: 'Password123' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'validname', password: 'short' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'validname', password: 'allletters' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'validname', password: 'Password123', email: 'bad' } })).statusCode, 400);

  const a = await register(app, 'alice');
  assert.equal(a.user.username, 'alice');
  assert.equal(a.user.passwordHash, undefined);
  const dup = await app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'ALICE', password: 'Password123' } });
  assert.equal(dup.statusCode, 409);
  assert.equal(dup.json().error.code, 'username_taken');

  const badLogin = await app.inject({ method: 'POST', url: `${BASE}/auth/login`, payload: { username: 'alice', password: 'Wrong12345' } });
  assert.equal(badLogin.statusCode, 401);
  const login = await app.inject({ method: 'POST', url: `${BASE}/auth/login`, payload: { username: 'alice', password: 'Password123' } });
  assert.equal(login.statusCode, 200);

  // me requires a token
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me` })).statusCode, 401);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me`, headers: { authorization: 'Bearer nonsense' } })).statusCode, 401);
  const me = await app.inject({ method: 'GET', url: `${BASE}/me`, headers: a.headers });
  assert.equal(me.json().username, 'alice');

  // refresh rotates; reusing the old token revokes the whole family
  const r1 = await app.inject({ method: 'POST', url: `${BASE}/auth/refresh`, payload: { refreshToken: a.refreshToken } });
  assert.equal(r1.statusCode, 200);
  const t2 = r1.json();
  assert.notEqual(t2.refreshToken, a.refreshToken);
  const reuse = await app.inject({ method: 'POST', url: `${BASE}/auth/refresh`, payload: { refreshToken: a.refreshToken } });
  assert.equal(reuse.statusCode, 401);
  const afterReuse = await app.inject({ method: 'POST', url: `${BASE}/auth/refresh`, payload: { refreshToken: t2.refreshToken } });
  assert.equal(afterReuse.statusCode, 401, 'token family must be revoked after reuse');

  // logout revokes
  const b = await register(app, 'bob');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/logout`, payload: { refreshToken: b.refreshToken } })).statusCode, 204);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/refresh`, payload: { refreshToken: b.refreshToken } })).statusCode, 401);

  // patch email + change password revokes refresh tokens
  const patched = await app.inject({ method: 'PATCH', url: `${BASE}/me`, headers: a.headers, payload: { email: 'Alice@Example.com' } });
  assert.equal(patched.json().email, 'alice@example.com');
  const c = await register(app, 'carol');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/me/password`, headers: c.headers, payload: { currentPassword: 'nope', newPassword: 'Newpass123' } })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/me/password`, headers: c.headers, payload: { currentPassword: 'Password123', newPassword: 'Newpass123' } })).statusCode, 204);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/refresh`, payload: { refreshToken: c.refreshToken } })).statusCode, 401);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/login`, payload: { username: 'carol', password: 'Newpass123' } })).statusCode, 200);

  // account deletion removes everything and invalidates tokens
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/me`, headers: c.headers, payload: { password: 'wrong' } })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/me`, headers: c.headers, payload: { password: 'Newpass123' } })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me`, headers: c.headers })).statusCode, 401);
  await app.close();
});

test('registration controls: disabled, invite code, first user admin', async () => {
  const closed = await makeApp({ REGISTRATION_ENABLED: 'false' });
  assert.equal((await closed.app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'dave', password: 'Password123' } })).statusCode, 403);
  await closed.app.close();

  const invite = await makeApp({ REGISTRATION_INVITE_CODE: 'open-sesame', FIRST_USER_ADMIN: 'true' });
  assert.equal((await invite.app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'dave', password: 'Password123' } })).statusCode, 403);
  const first = await invite.app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'dave', password: 'Password123', inviteCode: 'open-sesame' } });
  assert.equal(first.statusCode, 201);
  assert.equal(first.json().user.isAdmin, true);
  const second = await invite.app.inject({ method: 'POST', url: `${BASE}/auth/register`, payload: { username: 'erin', password: 'Password123', inviteCode: 'open-sesame' } });
  assert.equal(second.json().user.isAdmin, false);
  await invite.app.close();
});

test('characters: ownership, visibility, validation, delete', async () => {
  const { app, repository } = await makeApp();
  const a = await register(app);
  const b = await register(app);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters`, payload: characterPayload() })).statusCode, 401);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ name: '' }) })).statusCode, 400);

  const created = await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload() });
  assert.equal(created.statusCode, 201);
  const ch = created.json();
  assert.equal(ch.creatorName, a.user.username);
  assert.deepEqual(ch.tags, ['fantasy', 'romance']);

  const priv = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ name: 'Secret', visibility: 'private' }) })).json();
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${priv.id}` })).statusCode, 404);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${priv.id}`, headers: a.headers })).statusCode, 200);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${priv.id}`, headers: b.headers })).statusCode, 404);

  // only owner edits or deletes
  assert.equal((await app.inject({ method: 'PUT', url: `${BASE}/characters/${ch.id}`, headers: b.headers, payload: characterPayload() })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/characters/${ch.id}`, headers: b.headers })).statusCode, 403);
  const edit = await app.inject({ method: 'PUT', url: `${BASE}/characters/${ch.id}`, headers: a.headers, payload: characterPayload({ tagline: 'Updated' }) });
  assert.equal(edit.json().tagline, 'Updated');
  assert.equal(edit.json().creatorName, a.user.username);

  // mine listing
  const mine = await app.inject({ method: 'GET', url: `${BASE}/characters?mine=1`, headers: a.headers });
  assert.equal(mine.json().total, 2);

  // delete hides from discovery and the owner's list
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/characters/${ch.id}`, headers: a.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${ch.id}` })).statusCode, 404);
  const search = await app.inject({ method: 'GET', url: `${BASE}/characters?q=mira` });
  assert.equal(search.json().total, 0);
  const tombstones = await repository.listTombstones(a.user.id, 0);
  assert.ok(tombstones.some((t) => t.entityType === 'characters' && t.entityId === ch.id));
  await app.close();
});

test('published characters are visible to everyone, including their author (clients open the local copy)', async () => {
  const { app } = await makeApp();
  const a = await register(app);
  const b = await register(app);
  const mine = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ name: 'Authors Own' }) })).json();
  const other = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: b.headers, payload: characterPayload({ name: 'Someone Else' }) })).json();
  // author: search, list, feed, similar and creator page all include their own published copy
  const aSearch = (await app.inject({ method: 'GET', url: `${BASE}/characters?q=Authors`, headers: a.headers })).json();
  assert.equal(aSearch.total, 1); assert.equal(aSearch.items[0].id, mine.id);
  const aAll = (await app.inject({ method: 'GET', url: `${BASE}/characters`, headers: a.headers })).json();
  assert.deepEqual(aAll.items.map((c) => c.name).sort(), ['Authors Own', 'Someone Else']);
  const aFeed = (await app.inject({ method: 'GET', url: `${BASE}/feed`, headers: a.headers })).json();
  for (const key of ['new', 'trending', 'featured', 'recommended']) assert.ok(aFeed[key].some((c) => c.id === mine.id), `author feed.${key} should include own public copy`);
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/characters/${other.id}/similar`, headers: a.headers })).json().some((c) => c.id === mine.id));
  const aCreator = (await app.inject({ method: 'GET', url: `${BASE}/users/${a.user.id}/characters`, headers: a.headers })).json();
  assert.equal(aCreator.total, 1); assert.equal(aCreator.items[0].id, mine.id);
  // the author can still manage it via ?mine=1 and it is in their personal sync
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?mine=1`, headers: a.headers })).json().total, 1);
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=0`, headers: a.headers })).json().characters.some((c) => c.id === mine.id));
  // other users and signed-out visitors see it normally too
  assert.deepEqual((await app.inject({ method: 'GET', url: `${BASE}/characters?q=Authors`, headers: b.headers })).json().items.map((c) => c.id), [mine.id]);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?q=Authors` })).json().total, 1);
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/feed`, headers: b.headers })).json().new.some((c) => c.id === mine.id));
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/characters/${other.id}/similar`, headers: b.headers })).json().some((c) => c.id === mine.id));
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/users/${a.user.id}/characters`, headers: b.headers })).json().total, 1);
  await app.close();
});

test('moderator account type: role flags, removing public characters/comments, no user disabling', async () => {
  const { app, repository } = await makeApp();
  const author = await register(app);
  const mod = await register(app);
  const user = await register(app);
  assert.equal(mod.user.isModerator, false); assert.equal(mod.user.role, 'user');
  await repository.updateUser(mod.user.id, { isModerator: true, updatedAt: Date.now() });
  const meMod = (await app.inject({ method: 'GET', url: `${BASE}/me`, headers: mod.headers })).json();
  assert.equal(meMod.isModerator, true); assert.equal(meMod.isAdmin, false); assert.equal(meMod.role, 'moderator');

  const pub = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: author.headers, payload: characterPayload({ name: 'Public One' }) })).json();
  const priv = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: author.headers, payload: characterPayload({ name: 'Private One', visibility: 'private' }) })).json();
  const c1 = (await app.inject({ method: 'POST', url: `${BASE}/characters/${pub.id}/comments`, headers: user.headers, payload: { body: 'hi' } })).json();
  const c2 = (await app.inject({ method: 'POST', url: `${BASE}/characters/${pub.id}/comments`, headers: user.headers, payload: { body: 'spam' } })).json();

  // a normal account cannot moderate
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/characters/${pub.id}`, headers: user.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/comments/${c1.id}`, headers: user.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/comments/${c1.id}`, headers: user.headers })).statusCode, 204); // own comment only

  // moderator can delete a public character and others' comments, but not private characters or disable users
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/comments/${c2.id}`, headers: mod.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/characters/${priv.id}`, headers: mod.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/admin/users/${user.user.id}/disable`, headers: mod.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/characters/${pub.id}`, headers: mod.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${pub.id}` })).statusCode, 404);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?q=Public%20One` })).json().total, 0);
  // owner's sync gets a tombstone for the removed public character
  const pull = (await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=0`, headers: author.headers })).json();
  assert.ok(pull.tombstones.some((t) => t.entityType === 'characters' && t.entityId === pub.id));
  assert.ok(pull.characters.some((c) => c.id === priv.id)); // private local-sync row untouched
  // admin role flag still reports 'admin' and can delete a private character
  await repository.updateUser(author.user.id, { isAdmin: true, updatedAt: Date.now() });
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me`, headers: author.headers })).json().role, 'admin');
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/characters/${priv.id}`, headers: author.headers })).statusCode, 204);
  await app.close();
});

test('published avatars: stored as data URL in card.avatarData, kept on edits and sync pushes', async () => {
  const { app } = await makeApp();
  const a = await register(app);
  const avatar = 'data:image/jpeg;base64,/9j/4AAQSkZJRg==';
  const created = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ avatarUrl: avatar }) })).json();
  assert.equal(created.card.avatarData, avatar);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${created.id}` })).json().card.avatarData, avatar, 'public reads expose the avatar');
  // editing without a new picture keeps the stored avatar
  const edited = (await app.inject({ method: 'PUT', url: `${BASE}/characters/${created.id}`, headers: a.headers, payload: characterPayload({ tagline: 'Edited' }) })).json();
  assert.equal(edited.tagline, 'Edited');
  assert.equal(edited.card.avatarData, avatar);
  // a new picture replaces it; an invalid data URL is ignored
  const next = 'data:image/jpeg;base64,AAAA';
  const replaced = (await app.inject({ method: 'PUT', url: `${BASE}/characters/${created.id}`, headers: a.headers, payload: characterPayload({ avatarUrl: next }) })).json();
  assert.equal(replaced.card.avatarData, next);
  const bogus = (await app.inject({ method: 'PUT', url: `${BASE}/characters/${created.id}`, headers: a.headers, payload: characterPayload({ avatarUrl: 'https://evil.example/x.png' }) })).json();
  assert.equal(bogus.card.avatarData, next, 'non data-URL values are never stored');
  // a sync push with a card without avatarData (tags only) must not wipe the published avatar
  await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: a.headers, payload: { characters: [{ id: created.id, name: 'Mira', description: 'd', personality: 'p', visibility: 'public', tags: ['newtag'], card: { tags: ['newtag'] }, updatedAt: Date.now() + 1000 }] } });
  const pulled = (await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=0`, headers: a.headers })).json();
  const row = pulled.characters.find((c) => c.id === created.id);
  assert.equal(row.card.avatarData, next);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${created.id}` })).json().card.avatarData, next);
  await app.close();
});

test('discovery: search, filters, sorting, paging, tags, categories, similar, feed', async () => {
  const { app } = await makeApp();
  const a = await register(app);
  const b = await register(app);
  for (let i = 0; i < 7; i++) {
    await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ name: `Hero ${i}`, category: i % 2 ? 'Sci-Fi' : 'Fantasy', tags: [i % 2 ? 'space' : 'magic', 'hero'], tagline: i === 3 ? 'unique dragon rider' : 'adventure' }) });
  }
  const all = (await app.inject({ method: 'GET', url: `${BASE}/characters?pageSize=3&page=1` })).json();
  assert.equal(all.items.length, 3);
  assert.equal(all.total, 7);
  assert.equal(all.hasMore, true);
  const page3 = (await app.inject({ method: 'GET', url: `${BASE}/characters?pageSize=3&page=3` })).json();
  assert.equal(page3.items.length, 1);
  assert.equal(page3.hasMore, false);

  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?q=dragon` })).json().total, 1);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?category=Sci-Fi` })).json().total, 3);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?tag=space` })).json().total, 3);
  // 2-char query falls back to LIKE
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters?q=he` })).json().total, 7);

  const tags = (await app.inject({ method: 'GET', url: `${BASE}/tags` })).json().items;
  assert.equal(tags.find((t) => t.name === 'hero').count, 7);
  const cats = (await app.inject({ method: 'GET', url: `${BASE}/categories` })).json().items;
  assert.equal(cats.find((c) => c.name === 'Fantasy').count, 4);

  // likes/comments drive trending/featured
  const list = (await app.inject({ method: 'GET', url: `${BASE}/characters?pageSize=50` })).json().items;
  const liked = list[0];
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters/${liked.id}/like`, headers: b.headers })).json().likesCount, 1);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters/${liked.id}/like`, headers: b.headers })).json().likesCount, 1, 'like is idempotent');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters/${liked.id}/comments`, headers: b.headers, payload: { body: 'Love it!' } })).statusCode, 201);
  const trending = (await app.inject({ method: 'GET', url: `${BASE}/characters?sort=trending` })).json().items;
  assert.equal(trending[0].id, liked.id);
  const asB = (await app.inject({ method: 'GET', url: `${BASE}/characters/${liked.id}`, headers: b.headers })).json();
  assert.equal(asB.liked, true);
  assert.equal(asB.likesCount, 1);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/characters/${liked.id}/like`, headers: b.headers })).json().liked, false);

  const comments = (await app.inject({ method: 'GET', url: `${BASE}/characters/${liked.id}/comments` })).json();
  assert.equal(comments.total, 1);
  assert.equal(comments.items[0].username, b.user.username);
  const cid = comments.items[0].id;
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/comments/${cid}`, headers: a.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/comments/${cid}`, headers: b.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${liked.id}/comments` })).json().total, 0);

  const similar = (await app.inject({ method: 'GET', url: `${BASE}/characters/${liked.id}/similar` })).json();
  assert.ok(similar.length >= 1 && similar.every((c) => c.id !== liked.id));

  const feed = (await app.inject({ method: 'GET', url: `${BASE}/feed` })).json();
  assert.ok(feed.featured.length === 7 && feed.trending.length === 7 && feed.new.length === 7 && feed.recommended.length === 7);

  // comments are rejected on private characters
  const priv = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload({ visibility: 'private' }) })).json();
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/characters/${priv.id}/comments`, headers: b.headers, payload: { body: 'hi' } })).statusCode, 404);
  await app.close();
});

test('creators: profile, follow/unfollow, creator characters, export, admin controls', async () => {
  const { app } = await makeApp({ FIRST_USER_ADMIN: 'true' });
  const admin = await register(app);
  const a = await register(app);
  const b = await register(app);
  assert.equal(admin.user.isAdmin, true);
  const ch = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload() })).json();
  await app.inject({ method: 'POST', url: `${BASE}/characters/${a.user.id}/comments`, headers: b.headers, payload: { body: 'x' } }).catch(() => {});
  await app.inject({ method: 'POST', url: `${BASE}/characters/${ch.id}/comments`, headers: b.headers, payload: { body: 'nice' } });
  await app.inject({ method: 'POST', url: `${BASE}/characters/${ch.id}/like`, headers: b.headers });

  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/users/${a.user.id}/follow`, headers: b.headers })).json().following, true);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/users/${b.user.id}/follow`, headers: b.headers })).statusCode, 400);
  const profile = (await app.inject({ method: 'GET', url: `${BASE}/users/${a.user.id}`, headers: b.headers })).json();
  assert.equal(profile.followers, 1);
  assert.equal(profile.isFollowing, true);
  assert.equal(profile.publicCharacters, 1);
  const mine = (await app.inject({ method: 'GET', url: `${BASE}/users/${a.user.id}/characters` })).json();
  assert.equal(mine.total, 1);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/users/${a.user.id}/follow`, headers: b.headers })).json().followers, 0);

  const exp = (await app.inject({ method: 'GET', url: `${BASE}/me/export`, headers: b.headers })).json();
  assert.equal(exp.format, 'olchat-account-export');
  assert.deepEqual(exp.likes, [ch.id]);
  assert.deepEqual(exp.following, []);

  // non-admin cannot use admin endpoints
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/admin/users/${b.user.id}/disable`, headers: a.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/admin/users/${b.user.id}/disable`, headers: admin.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me`, headers: b.headers })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/auth/login`, payload: { username: b.user.username, password: 'Password123' } })).statusCode, 403);
  await app.inject({ method: 'POST', url: `${BASE}/admin/users/${b.user.id}/disable`, headers: admin.headers, payload: { disabled: false } });
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/me`, headers: b.headers })).statusCode, 200);

  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/comments/${(await app.inject({ method: 'GET', url: `${BASE}/characters/${ch.id}/comments` })).json().items[0].id}`, headers: admin.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/admin/characters/${ch.id}`, headers: admin.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${ch.id}` })).statusCode, 404);
  await app.close();
});

test('owned data CRUD: personas, scenarios, chats, messages, pinned, summary, scenario state', async () => {
  const { app } = await makeApp();
  const a = await register(app);
  const b = await register(app);
  const h = a.headers;

  const persona = (await app.inject({ method: 'POST', url: `${BASE}/personas`, headers: h, payload: { name: 'Alex', description: 'Traveler' } })).json();
  assert.equal(persona.name, 'Alex');
  const personas = (await app.inject({ method: 'GET', url: `${BASE}/personas`, headers: h })).json().items;
  assert.equal(personas.length, 1);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/personas/${persona.id}`, headers: b.headers })).statusCode, 404);
  const persona2 = (await app.inject({ method: 'PUT', url: `${BASE}/personas/${persona.id}`, headers: h, payload: { name: 'Alex 2' } })).json();
  assert.equal(persona2.name, 'Alex 2');
  assert.equal(persona2.createdAt, persona.createdAt);

  const scenario = (await app.inject({ method: 'POST', url: `${BASE}/scenarios`, headers: h, payload: { title: 'Quest', description: 'Find the key', orderMode: 'FLEXIBLE', milestones: [{ title: 'Start', whatMustHappen: 'Meet' }, { title: 'End', whatMustHappen: 'Win', pacingMinMessages: 10 }] } })).json();
  assert.equal(scenario.milestones.length, 2);
  assert.equal(scenario.orderMode, 'FLEXIBLE');
  const msId = scenario.milestones[0].id;
  const scenario2 = (await app.inject({ method: 'PUT', url: `${BASE}/scenarios/${scenario.id}`, headers: h, payload: { title: 'Quest 2', milestones: [{ id: msId, title: 'Start!', whatMustHappen: 'Meet' }] } })).json();
  assert.equal(scenario2.title, 'Quest 2');
  assert.equal(scenario2.milestones.length, 1);
  assert.equal(scenario2.milestones[0].id, msId);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/scenarios/${scenario.id}`, headers: b.headers })).statusCode, 404);

  const chat = (await app.inject({ method: 'POST', url: `${BASE}/chats`, headers: h, payload: { title: 'Mira chat', characterIds: ['not-a-uuid'], model: 'gpt-x' } })).json();
  assert.deepEqual(chat.characterIds, []);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}`, headers: b.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'PUT', url: `${BASE}/chats/${chat.id}`, headers: b.headers, payload: {} })).statusCode, 404);

  const msg = (await app.inject({ method: 'POST', url: `${BASE}/chats/${chat.id}/messages`, headers: h, payload: { role: 'CHARACTER', sortIndex: 1, alternates: ['Hi', 'Hello'], selectedAlternateIndex: 1 } })).json();
  assert.equal(msg.selectedAlternateIndex, 1);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/chats/${chat.id}/messages`, headers: b.headers, payload: { role: 'USER', alternates: ['x'] } })).statusCode, 404);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}/messages`, headers: h })).json().items.length, 1);
  const msg2 = (await app.inject({ method: 'PUT', url: `${BASE}/messages/${msg.id}`, headers: h, payload: { role: 'CHARACTER', alternates: ['Edited'], updatedAt: msg.updatedAt + 5 } })).json();
  assert.deepEqual(msg2.alternates, ['Edited']);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/messages/${msg.id}`, headers: b.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/messages/${msg.id}`, headers: h })).statusCode, 204);

  const pinned = (await app.inject({ method: 'POST', url: `${BASE}/chats/${chat.id}/pinned`, headers: h, payload: { text: 'Likes tea' } })).json();
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}/pinned`, headers: h })).json().items.length, 1);
  assert.equal((await app.inject({ method: 'PUT', url: `${BASE}/pinned/${pinned.id}`, headers: h, payload: { text: 'Loves tea' } })).json().text, 'Loves tea');
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/pinned/${pinned.id}`, headers: h })).statusCode, 204);

  const summary = (await app.inject({ method: 'PUT', url: `${BASE}/chats/${chat.id}/summary`, headers: h, payload: { summaryText: 'They met.' } })).json();
  assert.equal(summary.summaryText, 'They met.');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}/summary`, headers: h })).json().summaryText, 'They met.');

  const state = (await app.inject({ method: 'PUT', url: `${BASE}/chats/${chat.id}/scenario-state`, headers: h, payload: { scenarioId: scenario.id, progress: [{ milestoneId: msId, status: 'COMPLETED' }], judgeCounter: 2 } })).json();
  assert.equal(state.judgeCounter, 2);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}/scenario-state`, headers: h })).json().progress[0].status, 'COMPLETED');
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/chats/${chat.id}/scenario-state`, headers: h })).statusCode, 204);
  assert.deepEqual((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}/scenario-state`, headers: h })).json().progress, []);

  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/chats/${chat.id}`, headers: h })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/chats/${chat.id}`, headers: h })).statusCode, 404);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/personas/${persona.id}`, headers: h })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/personas`, headers: h })).json().items.length, 0);
  await app.close();
});

test('sync: push/pull per user, LWW, conflicts, tombstones, isolation', async () => {
  const { app } = await makeApp();
  const a = await register(app);
  const b = await register(app);
  const h = a.headers;
  const t0 = Date.now() - 1000;
  const chatId = '11111111-1111-4111-8111-111111111111';

  const push = await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: h, payload: {
    chats: [{ id: chatId, title: 'Local chat', characterIds: [], createdAt: t0, updatedAt: t0 + 10, deleted: false }],
    messages: [
      { id: 'm1', chatId, role: 'USER', sortIndex: 0, alternates: ['hi'], selectedAlternateIndex: 0, alternateMeta: [], createdAt: t0, updatedAt: t0 + 11, deleted: false },
      { id: 'm-orphan', chatId: '22222222-2222-4222-8222-222222222222', role: 'USER', sortIndex: 0, alternates: ['x'], createdAt: t0, updatedAt: t0 + 11 },
    ],
    characters: [{ id: 'c1', name: 'Local Mira', description: 'd', personality: 'p', visibility: 'private', tags: ['a'], card: { _olchat: { voiceId: 'v1' } }, createdAt: t0, updatedAt: t0 + 5 }],
    chatSummaries: [{ chatId, summaryText: 'sum', createdAt: t0, updatedAt: t0 + 12 }],
    chatScenarioStates: [{ id: 's1', chatId, scenarioId: 'sc', progress: [], judgeCounter: 1, createdAt: t0, updatedAt: t0 + 13 }],
    pinnedMemories: [{ id: 'p1', chatId, text: 'pin', createdAt: t0, updatedAt: t0 + 14 }],
    personas: [{ id: 'pe1', name: 'Me', description: '', createdAt: t0, updatedAt: t0 + 15 }],
    scenarios: [{ id: 'sc', title: 'S', description: '', orderMode: 'STRICT', milestones: [], createdAt: t0, updatedAt: t0 + 16 }],
    appearance: [{ appearance: { mode: 'dark' }, updatedAt: t0 + 17 }],
  } });
  assert.equal(push.statusCode, 200, push.body);
  const pushed = push.json();
  assert.deepEqual(pushed.applied.messages, ['m1']);
  assert.equal(pushed.rejected.messages.length, 1);
  assert.equal(pushed.rejected.messages[0].id, 'm-orphan');
  assert.ok(pushed.conflicts.messages === undefined || pushed.conflicts.messages.length === 0);

  const pull = (await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=${t0}`, headers: h })).json();
  assert.equal(pull.chats.length, 1);
  assert.equal(pull.messages.length, 1);
  assert.equal(pull.characters[0].card._olchat.voiceId, 'v1');
  assert.equal(pull.characters[0].ownerId, a.user.id);
  assert.equal(pull.chatSummaries[0].summaryText, 'sum');
  assert.equal(pull.chatScenarioStates[0].judgeCounter, 1);
  assert.equal(pull.pinnedMemories[0].text, 'pin');
  assert.deepEqual(pull.appearance[0].appearance, { mode: 'dark' });
  assert.equal(pull.tombstones.length, 0);

  // another user sees none of it
  const other = (await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=${t0}`, headers: b.headers })).json();
  assert.equal(other.chats.length + other.messages.length + other.characters.length + other.personas.length, 0);

  // newer update wins; older update is a conflict and the server copy is returned
  const older = (await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: h, payload: { messages: [{ id: 'm1', chatId, role: 'USER', sortIndex: 0, alternates: ['stale'], updatedAt: t0 + 1 }] } })).json();
  assert.equal(older.conflicts.messages.length, 1);
  assert.equal(older.conflicts.messages[0].server.alternates[0], 'hi');
  const newer = (await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: h, payload: { messages: [{ id: 'm1', chatId, role: 'USER', sortIndex: 0, alternates: ['edited'], updatedAt: t0 + 50 }] } })).json();
  assert.deepEqual(newer.applied.messages, ['m1']);

  // deletion flags flow both ways, and explicit tombstones are recorded
  await app.inject({ method: 'DELETE', url: `${BASE}/messages/m1`, headers: h });
  await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: h, payload: { tombstones: [{ entityType: 'pinnedMemories', entityId: 'p1', updatedAt: t0 + 60 }] } });
  const after = (await app.inject({ method: 'GET', url: `${BASE}/sync/pull?since=${t0 + 40}`, headers: h })).json();
  assert.equal(after.messages.length, 1);
  assert.equal(after.messages[0].deleted, true);
  assert.ok(after.tombstones.some((t) => t.entityType === 'messages' && t.entityId === 'm1'));
  assert.ok(after.tombstones.some((t) => t.entityType === 'pinnedMemories' && t.entityId === 'p1'));
  assert.equal(after.chats.length, 0, 'unchanged rows are not re-sent');

  // a public character of another user cannot be overwritten through sync
  const publicCh = (await app.inject({ method: 'POST', url: `${BASE}/characters`, headers: a.headers, payload: characterPayload() })).json();
  const hijack = (await app.inject({ method: 'POST', url: `${BASE}/sync/push`, headers: b.headers, payload: { characters: [{ id: publicCh.id, name: 'Hijacked', description: '', personality: '', updatedAt: Date.now() + 100000 }] } })).json();
  assert.equal(hijack.conflicts.characters.length, 1);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/characters/${publicCh.id}` })).json().name, 'Mira');
  await app.close();
});

test('migrations: idempotent, checksum mismatch detected, SQL files present', async () => {
  const { listMigrationFiles, runMigrations } = await import('../src/migrate.js');
  const files = listMigrationFiles();
  assert.ok(files.length >= 1);
  assert.ok(files[0].sql.includes('CREATE TABLE IF NOT EXISTS users'));
  assert.ok(files[0].sql.includes('CREATE TABLE IF NOT EXISTS sync_tombstones'));
  // fake connection that records executed SQL
  const applied = [];
  const conn = {
    async query(sql, params) {
      if (sql.startsWith('SELECT version, checksum')) return [applied.map((v) => ({ version: v, checksum: files.find((f) => f.version === v).checksum }))];
      if (sql.startsWith('INSERT INTO schema_migrations')) { applied.push(params[0]); return [[]]; }
      return [[]];
    },
  };
  const first = await runMigrations(conn, { log: () => {} });
  assert.deepEqual(first.applied, files.map((f) => f.version));
  const second = await runMigrations(conn, { log: () => {} });
  assert.equal(second.applied.length, 0);
  assert.equal(second.skipped.length, files.length);
  // tamper detection
  applied[0] = { ...applied[0], checksum: 'deadbeef' };
  const conn2 = {
    async query(sql) { if (sql.startsWith('SELECT version, checksum')) return [[{ version: files[0].version, checksum: 'deadbeef' }]]; return [[]]; },
  };
  await assert.rejects(() => runMigrations(conn2, { log: () => {} }), /modified after it was applied/);
});

test('request errors: bad JSON, body too large, naive auth rate limit', async () => {
  const { app } = await makeApp({ AUTH_RATE_LIMIT_MAX: '3', BODY_LIMIT_BYTES: '512' });
  const bad = await app.inject({ method: 'POST', url: `${BASE}/auth/login`, headers: { 'content-type': 'application/json' }, payload: '{oops' });
  assert.equal(bad.statusCode, 400);
  assert.equal(bad.json().error.code, 'invalid_json');
  const big = await app.inject({ method: 'POST', url: `${BASE}/auth/login`, headers: { 'content-type': 'application/json' }, payload: JSON.stringify({ username: 'x', password: 'y'.repeat(2000) }) });
  assert.equal(big.statusCode, 413);
  assert.equal(big.json().error.code, 'payload_too_large');
  // auth endpoints are rate limited per IP (3 per minute)
  let last = 0;
  for (let i = 0; i < 4; i++) last = (await app.inject({ method: 'POST', url: `${BASE}/auth/login`, payload: { username: 'nobody', password: 'Password123' } })).statusCode;
  assert.equal(last, 429);
  await app.close();
});

test('friends: requests, mutual accept, auto-accept, decline/cancel, search and unfriend', async () => {
  const { app } = await makeApp();
  const a = await register(app, 'alice'); const b = await register(app, 'bob'); const c = await register(app, 'carol'); const d = await register(app, 'dave');
  // validation
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'alice' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'nobody' } })).statusCode, 404);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, payload: { username: 'bob' } })).statusCode, 401);
  assert.deepEqual((await app.inject({ method: 'GET', url: `${BASE}/users/search?q=a`, headers: a.headers })).json().items, [], 'search needs 2+ characters');

  // a asks b
  const req1 = await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'bob' } });
  assert.equal(req1.statusCode, 201); assert.equal(req1.json().status, 'pending');
  const rid = req1.json().request.id;
  const again = await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'bob' } });
  assert.equal(again.statusCode, 200); assert.equal(again.json().request.id, rid, 'repeating an outgoing request is idempotent');
  // only the recipient sees it as incoming and can accept
  const bFriends = (await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: b.headers })).json();
  assert.equal(bFriends.incoming.length, 1); assert.equal(bFriends.incoming[0].fromUsername, 'alice'); assert.equal(bFriends.friends.length, 0);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: a.headers })).json().outgoing[0].toUsername, 'bob');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${rid}/accept`, headers: a.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${rid}/accept`, headers: c.headers })).statusCode, 404);
  const accepted = await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${rid}/accept`, headers: b.headers });
  assert.equal(accepted.statusCode, 200); assert.equal(accepted.json().status, 'accepted'); assert.equal(accepted.json().friend.username, 'alice');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: a.headers })).json().friends[0].username, 'bob');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: b.headers })).json().friends[0].username, 'alice');
  // already friends -> 409; profile shows isFriend
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'bob' } })).statusCode, 409);
  const profile = (await app.inject({ method: 'GET', url: `${BASE}/users/${a.user.id}`, headers: b.headers })).json();
  assert.equal(profile.isFriend, true);

  // auto-accept: carol asks alice, then alice asks carol -> instantly friends
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: c.headers, payload: { username: 'alice' } })).statusCode, 201);
  const auto = await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'carol' } });
  assert.equal(auto.json().status, 'accepted'); assert.equal(auto.json().friend.username, 'carol');
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: c.headers })).json().friends.some((f) => f.username === 'alice'));

  // decline and cancel
  await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: d.headers, payload: { username: 'alice' } });
  const dReq = (await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: a.headers })).json().incoming.find((r) => r.fromUsername === 'dave');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${dReq.id}/decline`, headers: c.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${dReq.id}/decline`, headers: a.headers })).json().status, 'declined');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: a.headers })).json().incoming.length, 0);
  const cancelReq = await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: d.headers, payload: { username: 'bob' } });
  const cancel = await app.inject({ method: 'POST', url: `${BASE}/friends/requests/${cancelReq.json().request.id}/decline`, headers: d.headers });
  assert.equal(cancel.json().status, 'cancelled');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: b.headers })).json().incoming.length, 0);
  // a declined request can be sent again later
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: d.headers, payload: { username: 'alice' } })).statusCode, 201);

  // search flags
  const found = (await app.inject({ method: 'GET', url: `${BASE}/users/search?q=ali`, headers: b.headers })).json().items;
  assert.equal(found.length, 1); assert.equal(found[0].username, 'alice'); assert.equal(found[0].isFriend, true);
  const foundByD = (await app.inject({ method: 'GET', url: `${BASE}/users/search?q=ali`, headers: d.headers })).json().items[0];
  assert.equal(foundByD.isFriend, false); assert.equal(foundByD.hasOutgoingRequest, true);
  assert.ok((await app.inject({ method: 'GET', url: `${BASE}/users/search?q=car`, headers: a.headers })).json().items[0].isFriend);

  // unfriend removes both sides
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/friends/${b.user.id}`, headers: a.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: a.headers })).json().friends.some((f) => f.username === 'bob'), false);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/friends`, headers: b.headers })).json().friends.length, 0);
  await app.close();
});

test('shared groups: invite mutual friends, accept, messages polling, rename, leave', async () => {
  const { app } = await makeApp();
  const a = await register(app, 'alice'); const b = await register(app, 'bob'); const c = await register(app, 'carol');
  await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: b.headers, payload: { username: 'alice' } });
  await app.inject({ method: 'POST', url: `${BASE}/friends/requests`, headers: a.headers, payload: { username: 'bob' } }); // auto-accept
  const gid = '33333333-3333-4333-8333-333333333333'; const cid = '44444444-4444-4444-8444-444444444444';
  const created = await app.inject({ method: 'POST', url: `${BASE}/groups`, headers: a.headers, payload: { id: gid, name: 'Book club', characters: [{ id: cid, name: 'Mira', description: 'Librarian', personality: 'Calm', pronouns: 'she/her', greeting: 'Hi' }, { name: 'Orin', personality: 'Grumpy' }] } });
  assert.equal(created.statusCode, 201, created.body);
  const group = created.json();
  assert.equal(group.id, gid); assert.equal(group.name, 'Book club'); assert.equal(group.members.length, 1); assert.equal(group.members[0].role, 'owner');
  assert.equal(group.characters.length, 2); assert.equal(group.characters[0].id, cid); assert.equal(group.characters[1].name, 'Orin'); assert.deepEqual(group.messages, []);
  // idempotent for a member, forbidden for someone else
  const again = await app.inject({ method: 'POST', url: `${BASE}/groups`, headers: a.headers, payload: { id: gid, name: 'Other', characters: [{ name: 'X' }] } });
  assert.equal(again.statusCode, 200); assert.equal(again.json().name, 'Book club');
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups`, headers: c.headers, payload: { id: gid, characters: [{ name: 'X' }] } })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups`, headers: a.headers, payload: { characters: [] } })).statusCode, 400);

  // invites: only mutual friends can be invited
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: a.headers, payload: { userId: c.user.id } })).statusCode, 403);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: c.headers, payload: { userId: b.user.id } })).statusCode, 404);
  const inv = await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: a.headers, payload: { userId: b.user.id } });
  assert.equal(inv.statusCode, 201); assert.equal(inv.json().toUserId, b.user.id); assert.equal(inv.json().groupName, 'Book club');
  const invAgain = await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: a.headers, payload: { userId: b.user.id } });
  assert.equal(invAgain.statusCode, 200); assert.equal(invAgain.json().id, inv.json().id);
  const bInvites = (await app.inject({ method: 'GET', url: `${BASE}/groups/invites`, headers: b.headers })).json().items;
  assert.equal(bInvites.length, 1); assert.equal(bInvites[0].inviterName, 'alice'); assert.equal(bInvites[0].memberCount, 1);
  assert.deepEqual(bInvites[0].characterNames, ['Mira', 'Orin']);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/invites`, headers: c.headers })).json().items.length, 0);
  // non-members cannot peek or post
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: b.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}/messages`, headers: c.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/invites/${bInvites[0].id}/accept`, headers: c.headers })).statusCode, 404);

  // b accepts -> member; both see the group
  const joined = await app.inject({ method: 'POST', url: `${BASE}/groups/invites/${bInvites[0].id}/accept`, headers: b.headers });
  assert.equal(joined.statusCode, 200); assert.equal(joined.json().members.length, 2);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups`, headers: b.headers })).json().items.length, 1);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/invites`, headers: b.headers })).json().items.length, 0);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: a.headers, payload: { userId: b.user.id } })).statusCode, 409);

  // messages: idempotent id, roles, seq polling
  const m1 = '55555555-5555-4555-8555-555555555555';
  const post1 = await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: a.headers, payload: { id: m1, role: 'USER', text: 'Hi all!' } });
  assert.equal(post1.statusCode, 201); assert.equal(post1.json().seq, 1); assert.equal(post1.json().senderName, 'alice'); assert.equal(post1.json().senderId, a.user.id);
  const retry = await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: a.headers, payload: { id: m1, role: 'USER', text: 'duplicate' } });
  assert.equal(retry.json().seq, 1); assert.equal(retry.json().text, 'Hi all!');
  const post2 = await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: b.headers, payload: { role: 'CHARACTER', characterId: cid, text: '*waves* "Hello."' } });
  assert.equal(post2.statusCode, 201); assert.equal(post2.json().seq, 2); assert.equal(post2.json().role, 'CHARACTER'); assert.equal(post2.json().senderName, 'Mira'); assert.equal(post2.json().characterId, cid);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: b.headers, payload: { role: 'CHARACTER', characterId: '66666666-6666-4666-8666-666666666666', text: 'x' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: b.headers, payload: { role: 'USER', text: '' } })).statusCode, 400);
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/messages`, headers: c.headers, payload: { role: 'USER', text: 'let me in' } })).statusCode, 404);
  const since1 = (await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}/messages?since=1`, headers: a.headers })).json().items;
  assert.equal(since1.length, 1); assert.equal(since1[0].seq, 2);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}/messages?since=2`, headers: a.headers })).json().items.length, 0);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: a.headers })).json().messages.length, 2);

  // rename: owner only
  assert.equal((await app.inject({ method: 'PATCH', url: `${BASE}/groups/${gid}`, headers: b.headers, payload: { name: 'Hacked' } })).statusCode, 403);
  assert.equal((await app.inject({ method: 'PATCH', url: `${BASE}/groups/${gid}`, headers: a.headers, payload: { name: 'Book club 2' } })).json().name, 'Book club 2');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: b.headers })).json().name, 'Book club 2');

  // invites can be cancelled by the inviter; declined invites stop showing
  const inv2 = (await app.inject({ method: 'POST', url: `${BASE}/groups/${gid}/invites`, headers: a.headers, payload: { userId: b.user.id } })).json();
  assert.equal(inv2.status, undefined); // view shape
  // b is already a member, so invite was rejected above (409) — test cancel with a fresh group + friend instead
  const gid2 = '77777777-7777-4777-8777-777777777777';
  await app.inject({ method: 'POST', url: `${BASE}/groups`, headers: b.headers, payload: { id: gid2, characters: [{ name: 'Solo' }] } });
  const inv3 = (await app.inject({ method: 'POST', url: `${BASE}/groups/${gid2}/invites`, headers: b.headers, payload: { userId: a.user.id } })).json();
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/groups/invites/${inv3.id}`, headers: c.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/groups/invites/${inv3.id}`, headers: b.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/invites`, headers: a.headers })).json().items.length, 0);
  const inv4 = (await app.inject({ method: 'POST', url: `${BASE}/groups/${gid2}/invites`, headers: b.headers, payload: { userId: a.user.id } })).json();
  assert.equal((await app.inject({ method: 'POST', url: `${BASE}/groups/invites/${inv4.id}/decline`, headers: a.headers })).json().status, 'declined');
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/invites`, headers: a.headers })).json().items.length, 0);

  // leaving: a member leaves, the owner closing removes the group
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/groups/${gid}/members/me`, headers: b.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: b.headers })).statusCode, 404);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: a.headers })).json().members.length, 1);
  assert.equal((await app.inject({ method: 'DELETE', url: `${BASE}/groups/${gid}/members/me`, headers: a.headers })).statusCode, 204);
  assert.equal((await app.inject({ method: 'GET', url: `${BASE}/groups/${gid}`, headers: a.headers })).statusCode, 404);
  await app.close();
});
