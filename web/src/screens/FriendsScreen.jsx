import React, { useEffect, useState } from 'react';
import { Avatar, Modal, Empty, ErrorBox, Banner, Loading } from '../components/ui.jsx';
import { formatRelative } from '../lib/util.js';
import { importGroupToLocal } from '../lib/shared.js';
import { useStoreVersion } from '../lib/react.js';

export default function FriendsScreen({ app }) {
  const { client, store, me, notify, openChat, syncSoon } = app;
  useStoreVersion(store);
  const [overview, setOverview] = useState(null);
  const [invites, setInvites] = useState([]);
  const [groups, setGroups] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [searchQ, setSearchQ] = useState('');
  const [searchResults, setSearchResults] = useState(null);
  const [searching, setSearching] = useState(false);
  const [busy, setBusy] = useState('');
  const [inviteGroup, setInviteGroup] = useState(null);

  const load = async () => {
    setLoading(true); setError('');
    try {
      const [ov, inv, gr] = await Promise.all([client.friendsOverview(), client.groupInvites(), client.groups()]);
      setOverview(ov || { friends: [], incoming: [], outgoing: [] });
      setInvites(inv?.items || []);
      setGroups(gr?.items || []);
    } catch (e) { setError(e.message || 'Could not load friends.'); }
    finally { setLoading(false); }
  };

  useEffect(() => { load(); }, [client]);

  const run = async (key, fn, okMsg) => {
    setBusy(key); setError(''); setNotice('');
    try {
      const res = await fn();
      if (okMsg) setNotice(typeof okMsg === 'function' ? okMsg(res) : okMsg);
      await load();
      return { ok: true, res };
    } catch (e) {
      setError(e.message || 'Something went wrong.');
      return { ok: false, error: e };
    } finally { setBusy(''); }
  };

  const search = async (e) => {
    e?.preventDefault?.();
    const q = searchQ.trim();
    if (q.length < 2) { setError('Type at least 2 characters of a username.'); return; }
    setSearching(true); setError(''); setSearchResults(null);
    try { const res = await client.searchUsers(q); setSearchResults(res?.items || []); }
    catch (err) { setError(err.message || 'Search failed.'); }
    finally { setSearching(false); }
  };

  const addByUsername = async () => {
    const q = searchQ.trim();
    if (!q) return;
    await run('add', () => client.sendFriendRequest(q), (res) => res?.status === 'accepted' ? `You and ${q} are now friends.` : `Friend request sent to ${q}.`);
    setSearchResults(null);
  };

  const respond = async (reqId, action) => {
    const key = `${action}:${reqId}`;
    const r = await run(key, () => (action === 'accept' ? client.acceptFriendRequest(reqId) : client.declineFriendRequest(reqId)),
      action === 'accept' ? 'Friend request accepted.' : 'Friend request declined.');
    if (r.ok && searchResults) search();
    return r.res;
  };

  const acceptInvite = async (inv) => {
    const r = await run(`ginv:${inv.id}`, () => client.acceptGroupInvite(inv.id), `You joined “${inv.groupName}”.`);
    const group = r.res;
    if (!r.ok || !group) return;
    try {
      const { chat, added } = importGroupToLocal(store, group);
      syncSoon();
      notify(added ? `Imported “${group.name}” with ${added} message${added === 1 ? '' : 's'}.` : `Imported “${group.name}”.`, 'ok');
      openChat(chat.id);
    } catch (e) { setError(e.message || 'Could not import the group.'); }
  };

  const openGroup = async (g) => {
    setBusy(`open:${g.id}`); setError('');
    try {
      const full = await client.getGroup(g.id);
      const { chat } = importGroupToLocal(store, full);
      syncSoon();
      openChat(chat.id);
    } catch (e) { setError(e.message || 'Could not open the shared group.'); }
    finally { setBusy(''); }
  };

  const leaveGroup = async (g) => {
    if (!window.confirm(g.ownerId === me.id
      ? `You own “${g.name}”. Leaving closes the group for everyone. Continue?`
      : `Leave “${g.name}”? You will stop receiving new messages from this group.`)) return;
    const r = await run(`leave:${g.id}`, () => client.leaveGroup(g.id), `You left “${g.name}”.`);
    if (!r.ok) return;
    const prev = store.get('chats', g.id);
    if (prev && prev.sharedGroupId) { store.updateChat(prev.id, { sharedGroupId: null }); syncSoon(); }
  };

  const friends = overview?.friends || [];
  const incoming = overview?.incoming || [];
  const outgoing = overview?.outgoing || [];
  const localInvitesBadge = invites.length;

  return (
    <div>
      <div className="row between wrap mb">
        <div>
          <h2>Friends</h2>
          <div className="small muted">Mutual friends, friend requests and shared group invitations</div>
        </div>
        <button className="btn small" onClick={load} disabled={loading}>Refresh</button>
      </div>
      <ErrorBox error={error} />
      {notice ? <Banner>{notice}</Banner> : null}
      {loading && !overview ? <Loading text="Loading friends…" /> : null}

      {invites.length ? (
        <>
          <div className="section-title">Group chat invitations{localInvitesBadge ? ` (${localInvitesBadge})` : ''}</div>
          {invites.map((inv) => (
            <div className="user-row" key={inv.id}>
              <Avatar name={inv.groupName} size={40} square />
              <div className="grow">
                <strong>{inv.groupName}</strong>
                <div className="tiny muted">{inv.inviterName || 'A friend'} invited you · {inv.memberCount} member{inv.memberCount === 1 ? '' : 's'} · {inv.characterNames?.join(', ')}</div>
              </div>
              <button className="btn small primary" onClick={() => acceptInvite(inv)} disabled={busy === `ginv:${inv.id}`}>{busy === `ginv:${inv.id}` ? 'Joining…' : 'Accept'}</button>
              <button className="btn small ghost" onClick={() => run(`gdec:${inv.id}`, () => client.declineGroupInvite(inv.id))} disabled={busy === `gdec:${inv.id}`}>Decline</button>
            </div>
          ))}
        </>
      ) : null}

      <div className="section-title">Find people</div>
      <form className="search-bar" onSubmit={search}>
        <input className="input" value={searchQ} onChange={(e) => setSearchQ(e.target.value)} placeholder="Search usernames (min 2 characters)…" autoCapitalize="none" />
        <button className="btn" type="submit" disabled={searching}>{searching ? 'Searching…' : 'Search'}</button>
      </form>
      {searchQ.trim() ? (
        <div className="mb">
          <button className="btn small" onClick={addByUsername} disabled={busy === 'add'}>
            {busy === 'add' ? 'Sending…' : `Send friend request to “${searchQ.trim()}”`}
          </button>
        </div>
      ) : null}
      {searchResults ? (
        !searchResults.length ? <div className="small muted mb">No accounts found on this server with that username.</div> : searchResults.map((u) => {
          const req = incoming.find((r) => r.fromUserId === u.id);
          const out = outgoing.find((r) => r.toUserId === u.id);
          return (
            <div className="user-row" key={u.id}>
              <Avatar name={u.username} size={36} />
              <div className="grow"><strong>{u.username}</strong></div>
              {u.isFriend ? <span className="badge ok">Friends</span>
                : req ? <button className="btn small primary" onClick={() => respond(req.id, 'accept')} disabled={busy === `accept:${req.id}`}>Accept request</button>
                : out ? <button className="btn small" onClick={() => respond(out.id, 'decline')} disabled={busy === `decline:${out.id}`}>Cancel request</button>
                : <button className="btn small primary" onClick={() => run(`req:${u.username}`, () => client.sendFriendRequest(u.username), `Friend request sent to ${u.username}.`)} disabled={busy === `req:${u.username}`}>Add friend</button>}
            </div>
          );
        })
      ) : null}

      <div className="section-title">Incoming requests{incoming.length ? ` (${incoming.length})` : ''}</div>
      {incoming.length ? incoming.map((r) => (
        <div className="user-row" key={r.id}>
          <Avatar name={r.fromUsername} size={36} />
          <div className="grow"><strong>{r.fromUsername}</strong><div className="tiny muted">sent {formatRelative(r.createdAt)}</div></div>
          <button className="btn small primary" onClick={() => respond(r.id, 'accept')} disabled={busy === `accept:${r.id}`}>Accept</button>
          <button className="btn small ghost" onClick={() => respond(r.id, 'decline')} disabled={busy === `decline:${r.id}`}>Decline</button>
        </div>
      )) : <div className="small muted mb">No pending incoming requests.</div>}

      {outgoing.length ? (
        <>
          <div className="section-title">Sent requests</div>
          {outgoing.map((r) => (
            <div className="user-row" key={r.id}>
              <Avatar name={r.toUsername} size={36} />
              <div className="grow"><strong>{r.toUsername}</strong><div className="tiny muted">waiting for a reply</div></div>
              <button className="btn small ghost" onClick={() => respond(r.id, 'decline')} disabled={busy === `decline:${r.id}`}>Cancel</button>
            </div>
          ))}
        </>
      ) : null}

      <div className="section-title">Your friends{friends.length ? ` (${friends.length})` : ''}</div>
      {friends.length ? friends.map((f) => (
        <div className="user-row" key={f.id}>
          <Avatar name={f.username} size={36} />
          <div className="grow"><strong>{f.username}</strong>{f.since ? <div className="tiny muted">friends since {formatRelative(f.since)}</div> : null}</div>
          <button className="btn small ghost" onClick={() => { if (window.confirm(`Remove ${f.username} from your friends?`)) run(`rm:${f.id}`, () => client.removeFriend(f.id), `${f.username} removed from friends.`); }} disabled={busy === `rm:${f.id}`}>Remove</button>
        </div>
      )) : <div className="small muted mb">No friends yet. Search for someone above to send a request.</div>}

      <div className="section-title">Shared group chats{groups.length ? ` (${groups.length})` : ''}</div>
      {groups.length ? groups.map((g) => {
        const local = store.get('chats', g.id);
        return (
          <div className="row-card" key={g.id} style={{ alignItems: 'flex-start' }}>
            <Avatar name={g.name} size={44} square />
            <div className="grow">
              <div className="row wrap" style={{ gap: 6 }}><strong>{g.name}</strong>{g.ownerId === me.id ? <span className="badge accent">Owner</span> : null}{local?.sharedGroupId ? <span className="badge ok">In your chats</span> : null}</div>
              <div className="tiny muted" style={{ marginTop: 2 }}>{(g.members || []).length} member{(g.members || []).length === 1 ? '' : 's'}{(g.members || []).length ? `: ${g.members.map((m) => m.username).join(', ')}` : ''}</div>
              <div className="tiny muted">Characters: {(g.characters || []).map((c) => c.name).join(', ') || 'none'}</div>
              <div className="row wrap" style={{ marginTop: 8, gap: 6 }}>
                <button className="btn small primary" onClick={() => openGroup(g)} disabled={busy === `open:${g.id}`}>{busy === `open:${g.id}` ? 'Opening…' : 'Open chat'}</button>
                <button className="btn small" onClick={() => setInviteGroup(g)}>Invite friends</button>
                <button className="btn small ghost" onClick={() => leaveGroup(g)} disabled={busy === `leave:${g.id}`}>Leave</button>
              </div>
            </div>
          </div>
        );
      }) : <div className="small muted mb">No shared groups yet. Create a group chat and share it from the chat's ⋮ menu.</div>}

      {inviteGroup ? <InviteToGroupModal app={app} group={inviteGroup} friends={friends} onClose={() => setInviteGroup(null)} /> : null}
    </div>
  );
}

function InviteToGroupModal({ app, group, friends, onClose }) {
  const { client, notify } = app;
  const [invited, setInvited] = useState({});
  const [busyId, setBusyId] = useState('');
  const [error, setError] = useState('');
  const memberIds = new Set((group.members || []).map((m) => m.id));

  const invite = async (f) => {
    setBusyId(f.id); setError('');
    try { await client.inviteToGroup(group.id, f.id); setInvited((s) => ({ ...s, [f.id]: true })); notify(`Invited ${f.username}.`, 'ok'); }
    catch (e) { setError(e.message || 'Invite failed.'); }
    finally { setBusyId(''); }
  };

  return (
    <Modal title={`Invite friends to ${group.name}`} onClose={onClose}>
      <ErrorBox error={error} />
      <div className="small muted mb">Only mutual friends can be invited. They accept under Friends → Group chat invitations.</div>
      {!friends?.length ? <Empty title="No friends yet">Add friends first in the Friends tab.</Empty> : friends.map((f) => {
        const isMember = memberIds.has(f.id);
        const isInvited = !!invited[f.id];
        return (
          <div className="user-row" key={f.id}>
            <Avatar name={f.username} size={36} />
            <div className="grow"><strong>{f.username}</strong></div>
            {isMember ? <span className="badge ok">Member</span> : isInvited ? <span className="badge accent">Invited</span> : (
              <button className="btn small primary" onClick={() => invite(f)} disabled={busyId === f.id}>{busyId === f.id ? 'Inviting…' : 'Invite'}</button>
            )}
          </div>
        );
      })}
    </Modal>
  );
}
