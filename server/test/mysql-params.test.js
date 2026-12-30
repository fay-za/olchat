// Static-ish safety net for the hand-written SQL in mysql.js: runs every repository method against a fake pool
// that checks each query's placeholder count against its parameter array and returns empty result sets.
// It does not execute SQL; the optional integration test covers real MySQL.
import test from 'node:test';
import assert from 'node:assert/strict';
import { MySqlRepository } from '../src/db/mysql.js';

function fakePool() {
  const calls = [];
  return {
    calls,
    async query(sql, params = []) {
      // Count '?' placeholders outside single-quoted strings.
      const withoutStrings = sql.replace(/'(?:[^'\\]|\\.|'')*'/g, "''");
      const holes = (withoutStrings.match(/\?/g) || []).length;
      calls.push({ sql, params });
      assert.equal(holes, params.length, `placeholder/param mismatch (${holes} vs ${params.length}) in: ${sql.slice(0, 140)}`);
      // One neutral row so aggregate SELECTs (COUNT(*) AS c/total, MAX(...), ...) can be read without throwing.
      if (/^\s*SELECT/i.test(sql)) return [[{ c: 0, total: 0, likes_count: 0, deleted: 0, name: 'x', id: 'x' }]];
      return [{ affectedRows: 1, insertId: 1 }];
    },
    async end() {},
  };
}

test('every MySqlRepository query has matching placeholders and parameters', async () => {
  const pool = fakePool();
  const repo = new MySqlRepository(pool);
  const now = Date.now();
  const uid = '11111111-1111-4111-8111-111111111111';
  const cid = '22222222-2222-4222-8222-222222222222';
  const row = {
    id: cid, ownerId: uid, name: 'Mira', tagline: 't', description: 'd', personality: 'p', scenarioText: 's', greeting: 'g', exampleDialogue: 'e',
    avatarUrl: null, pronouns: 'she/her', category: 'Fantasy', language: 'en', visibility: 'public', tags: ['fantasy', 'magic'], card: { _olchat: {} },
    remixOfId: null, creatorId: uid, creatorName: 'alice', createdAt: now, updatedAt: now, deleted: false,
  };

  // characters
  await repo.createCharacter(row);
  await repo.updateCharacter(cid, row);
  await repo.softDeleteCharacter(cid, now);
  await repo.getCharacter(cid);
  await repo.listOwnerCharacters(uid); await repo.listOwnerCharacters(uid, { includeDeleted: true });
  await repo.countPublicCharactersByOwner(uid);
  await repo.searchPublicCharacters();
  await repo.searchPublicCharacters({ q: 'dragon', sort: 'trending', limit: 10, offset: 0 });
  await repo.searchPublicCharacters({ q: 'dr', category: 'Fantasy', tag: 'magic', sort: 'featured', viewerId: uid });
  await repo.searchPublicCharacters({ sort: 'recommended', viewerId: uid });
  await repo.searchPublicCharacters({ sort: 'recommended' });
  await repo.listTags(); await repo.listCategories();
  await repo.likeCharacter(uid, cid, now); await repo.unlikeCharacter(uid, cid, now); await repo.isLiked(uid, cid);
  await repo.listLikesByUser(uid, 0);
  await repo.addComment({ id: 'cm1', characterId: cid, userId: uid, body: 'hi', createdAt: now, updatedAt: now });
  await repo.getComment('cm1'); await repo.listComments(cid, 20, 0); await repo.softDeleteComment('cm1', now);
  await repo.similarCharacters(cid, 10); await repo.similarCharacters(cid, 10, uid);

  // friends / follows
  await repo.follow(uid, 'u2', now); await repo.unfollow(uid, 'u2', now); await repo.isFollowing(uid, 'u2');
  await repo.followerCount(uid); await repo.followingCount(uid); await repo.listFollowingIds(uid);
  await repo.searchUsers(uid, 'bo', 20);
  await repo.areFriends(uid, 'u2'); await repo.createFriendship(uid, 'u2', now); await repo.deleteFriendship(uid, 'u2'); await repo.listFriends(uid);
  await repo.getFriendRequest('r1'); await repo.getFriendRequestBetween(uid, 'u2');
  await repo.createFriendRequest({ id: 'r1', fromUserId: uid, toUserId: 'u2', createdAt: now, updatedAt: now });
  await repo.updateFriendRequest('r1', { status: 'ACCEPTED', fromUserId: uid, toUserId: 'u2', updatedAt: now });
  await repo.deleteFriendRequest('r1'); await repo.listFriendRequests(uid);

  // users + tokens
  await repo.countUsers(); await repo.createUser({ id: uid, username: 'alice', email: null, passwordHash: 'x', createdAt: now, updatedAt: now });
  await repo.getUserById(uid); await repo.getUserByUsername('alice'); await repo.getUserByEmail('a@b.c'); await repo.updateUser(uid, { email: 'a@b.c', isAdmin: true, isModerator: true, disabled: false, updatedAt: now });
  await repo.deleteUser(uid);
  await repo.saveRefreshToken({ id: 't1', userId: uid, tokenHash: 'h', expiresAt: now, createdAt: now });
  await repo.getRefreshTokenByHash('h'); await repo.revokeRefreshToken('t1', null, now); await repo.revokeAllRefreshTokens(uid, now);

  // owned data
  await repo.listPersonas(uid); await repo.listPersonas(uid, 5); await repo.getPersona('p1', uid);
  await repo.upsertPersona(uid, { id: 'p1', name: 'Me', description: '', createdAt: now, updatedAt: now });
  await repo.softDeletePersona('p1', uid, now);
  await repo.listScenarios(uid); await repo.listScenarios(uid, 5); await repo.getScenario('s1', uid);
  await repo.upsertScenario(uid, { id: 's1', title: 'S', description: '', orderMode: 'STRICT', milestones: [{ id: 'm1', title: 'A', whatMustHappen: 'x', notes: '', createdAt: now, updatedAt: now }], createdAt: now, updatedAt: now });
  await repo.upsertScenario(uid, { id: 's1', title: 'S', deleted: true, updatedAt: now });
  await repo.softDeleteScenario('s1', uid, now);
  await repo.listChats(uid); await repo.listChats(uid, 5); await repo.getChat(cid, uid);
  await repo.upsertChat(uid, { id: cid, title: 'T', characterIds: [], summaryText: '', createdAt: now, updatedAt: now });
  await repo.softDeleteChat(cid, uid, now);
  await repo.listMessages(uid); await repo.listMessages(uid, cid, 0); await repo.listMessages(uid, null, 5); await repo.getMessage('m1', uid);
  await repo.upsertMessage(uid, { id: 'm1', chatId: cid, role: 'USER', sortIndex: 1, alternates: ['hi'], selectedAlternateIndex: 0, alternateMeta: [], createdAt: now, updatedAt: now });
  await repo.softDeleteMessage('m1', uid, now);
  await repo.listPinned(uid); await repo.listPinned(uid, cid, 0); await repo.listPinned(uid, null, 5);
  await repo.upsertPinned(uid, { id: 'pin1', chatId: cid, text: 't', createdAt: now, updatedAt: now }); await repo.softDeletePinned('pin1', uid, now);
  await repo.listSummaries(uid); await repo.listSummaries(uid, 5);
  await repo.upsertSummary(uid, { chatId: cid, summaryText: 's', createdAt: now, updatedAt: now }); await repo.softDeleteSummary(cid, uid, now);
  await repo.listScenarioStates(uid); await repo.listScenarioStates(uid, 5); await repo.getScenarioStateByChat(cid, uid);
  await repo.upsertScenarioState(uid, { id: 'st1', chatId: cid, scenarioId: 's1', progress: [], judgeCounter: 0, createdAt: now, updatedAt: now });
  await repo.softDeleteScenarioState('st1', uid, now);
  await repo.getAppearance(uid); await repo.setAppearance(uid, { appearance: { mode: 'dark' }, createdAt: now, updatedAt: now });

  // sync
  await repo.addTombstone(uid, 'characters', cid, now);
  assert.equal(pool.calls[pool.calls.length - 1].params[0].length, 36, 'tombstone id must fit CHAR(36)');
  await repo.listTombstones(uid, 5);
  await repo.syncPull(uid, 0); await repo.syncPull(uid, 5);
  const t = now + 1;
  await repo.syncPush(uid, {
    characters: [{ id: cid, name: 'Mira', description: 'd', personality: 'p', visibility: 'public', tags: ['a'], card: { tags: ['a'] }, createdAt: now, updatedAt: t }],
    personas: [{ id: 'p1', name: 'Me', description: '', createdAt: now, updatedAt: t }],
    scenarios: [{ id: 's1', title: 'S', description: '', orderMode: 'STRICT', milestones: [{ id: 'm1', title: 'A', whatMustHappen: 'x' }], createdAt: now, updatedAt: t }],
    chats: [{ id: cid, title: 'T', characterIds: [], createdAt: now, updatedAt: t }],
    messages: [{ id: 'm1', chatId: cid, role: 'USER', sortIndex: 0, alternates: ['x'], createdAt: now, updatedAt: t }],
    pinnedMemories: [{ id: 'pin1', chatId: cid, text: 't', createdAt: now, updatedAt: t }],
    chatSummaries: [{ chatId: cid, summaryText: 's', createdAt: now, updatedAt: t }],
    chatScenarioStates: [{ id: 'st1', chatId: cid, scenarioId: 's1', progress: [], judgeCounter: 0, createdAt: now, updatedAt: t }],
    likes: [{ characterId: cid, deleted: false, createdAt: now, updatedAt: t }],
    appearance: [{ appearance: { mode: 'dark' }, updatedAt: t }],
    tombstones: [{ entityType: 'messages', entityId: 'm1', updatedAt: t }],
  });

  // shared groups
  await repo.createGroup({ id: cid, name: 'G', ownerId: uid, characters: [{ id: 'c1', name: 'Mira', description: 'd', personality: 'p', pronouns: 'she/her', greeting: 'hi' }], now });
  await repo.getGroupRow(cid); await repo.getGroup(cid); await repo.isGroupMember(cid, uid); await repo.groupRole(cid, uid); await repo.listUserGroups(uid);
  await repo.addGroupMember(cid, 'u2', now); await repo.removeGroupMember(cid, 'u2', now); await repo.touchGroup(cid, now); await repo.renameGroup(cid, 'G2', now); await repo.deleteGroup(cid, now);
  await repo.createGroupInvite({ id: 'i1', groupId: cid, inviterId: uid, inviteeId: 'u2', createdAt: now });
  await repo.getGroupInvite('i1'); await repo.getGroupInviteBetween(cid, 'u2');
  await repo.updateGroupInvite('i1', { status: 'DECLINED', inviterId: uid, createdAt: now, updatedAt: now });
  await repo.listIncomingGroupInvites('u2'); await repo.deleteGroupInvite('i1');
  await repo.addGroupMessage({ id: 'gm1', groupId: cid, senderId: uid, senderName: 'alice', role: 'USER', characterId: null, text: 'hi', createdAt: now });
  await repo.getGroupMessage('gm1'); await repo.listGroupMessages(cid, 0, 500);
  await repo.close();
  assert.ok(pool.calls.length > 100, `expected many queries, ran ${pool.calls.length}`);
});
