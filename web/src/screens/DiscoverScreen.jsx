import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Avatar, Modal, Empty, ErrorBox, Loading, Banner, MdIcon, MwButton } from '../components/ui.jsx';
import { formatRelative } from '../lib/util.js';
import { useStoreVersion } from '../lib/react.js';
import { resolveAiSettings, aiConfigProblem } from '../lib/config.js';
import { aiPayload } from '../lib/prompt.js';
import { currentLanguageCode } from '../lib/i18n.js';
import { characterLanguageName, characterTranslationPrompt, parseCharacterTranslation } from '../lib/characterTranslate.js';

const SORTS = [
  { id: 'new', label: 'New' }, { id: 'trending', label: 'Trending' }, { id: 'featured', label: 'Featured' }, { id: 'recommended', label: 'For you' },
];

export default function DiscoverScreen({ app }) {
  const version = useStoreVersion(app.store);
  const { store, client, me, notify, openChatWithCharacter, goTab } = app;
  const [feed, setFeed] = useState(null);
  const [query, setQuery] = useState('');
  const [submittedQuery, setSubmittedQuery] = useState('');
  const [sort, setSort] = useState('new');
  const [results, setResults] = useState([]);
  const [page, setPage] = useState(1);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [selected, setSelected] = useState(null);
  const [creatorId, setCreatorId] = useState(null);
  const [refreshTick, setRefreshTick] = useState(0);

  const loadFeed = async () => {
    setLoading(true); setError('');
    try { setFeed(await client.feed(10)); }
    catch (e) { setError(e.message || 'Could not load the feed.'); }
    finally { setLoading(false); }
  };

  useEffect(() => { loadFeed(); }, [client, refreshTick]);

  const runSearch = async (q, s, nextPage, append) => {
    setLoading(true); setError('');
    try {
      const res = await client.searchCharacters({ q, sort: s, page: nextPage, pageSize: 24 });
      setResults((cur) => (append ? [...cur, ...(res.items || [])] : (res.items || [])));
      setPage(nextPage); setHasMore(!!res.hasMore);
      if (!res.items?.length && !append) setSubmittedQuery(q);
    } catch (e) { setError(e.message || 'Search failed.'); }
    finally { setLoading(false); }
  };

  useEffect(() => {
    if (submittedQuery.trim()) runSearch(submittedQuery, sort, 1, false);
  }, [submittedQuery, sort, client]);

  const submitSearch = (e) => {
    e?.preventDefault?.();
    const q = query.trim();
    if (!q) { setSubmittedQuery(''); setResults([]); return; }
    if (q === submittedQuery && sort) runSearch(q, sort, 1, false);
    else setSubmittedQuery(q);
  };

  const clearSearch = () => { setQuery(''); setSubmittedQuery(''); setResults([]); setError(''); };

  // A published character linked to one of your local characters (own published copy: serverId on a LOCAL copy;
  // phone-imported copy: serverId on a SERVER copy; web-imported copy: sourceId) opens that local copy instead.
  const localForRemote = (remote) => store.list('characters').find((c) =>
    c.id === remote.id || c.card?.local?.sourceId === remote.id || c.card?.local?.serverId === remote.id);

  const openCharacter = (remote) => setSelected(remote);

  const card = (c) => {
    const inLib = !!localForRemote(c);
    return (
      <div className="char-card" key={c.id} onClick={() => openCharacter(c)}>
        <div className="row" style={{ alignItems: 'flex-start' }}>
          <Avatar character={c} size={52} square />
          <div className="grow">
            <strong className="ellipsis" style={{ display: 'block' }}>{c.name}</strong>
            <div className="tiny muted ellipsis">by {c.creatorName || 'unknown'}</div>
          </div>
          {inLib ? <span className="badge ok">In library</span> : null}
        </div>
        <div className="small muted clamp2" style={{ minHeight: 38 }}>{c.tagline || c.description || 'No description.'}</div>
        <div className="chips">{(c.tags || []).slice(0, 3).map((t) => <span className="badge" key={t}>{t}</span>)}</div>
      </div>
    );
  };

  const searching = !!submittedQuery.trim();

  return (
    <div>
      <div className="row between wrap mb">
        <div>
          <h2>Discover</h2>
          <div className="small muted">Public characters from the community. Your own published characters appear here too — opening one uses your local copy.</div>
        </div>
      </div>

      <form className="search-bar" onSubmit={submitSearch}>
        <input className="input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search public characters…" />
        {searching ? <button type="button" className="btn ghost" onClick={clearSearch}>Clear</button> : null}
        <button className="btn primary" type="submit">Search</button>
      </form>

      <ErrorBox error={error} />

      {searching ? (
        <>
          <div className="chips mb">
            {SORTS.map((s) => <button key={s.id} className={`chip${sort === s.id ? ' active' : ''}`} onClick={() => setSort(s.id)}>{s.label}</button>)}
          </div>
          {!results.length && !loading ? (
            <Empty title="No public characters found">
              Try a different search or sort.
            </Empty>
          ) : (
            <div className="grid-cards">{results.map(card)}</div>
          )}
          {loading ? <Loading /> : null}
          {hasMore && !loading ? (
            <div className="center mt"><button className="btn" onClick={() => runSearch(submittedQuery, sort, page + 1, true)}>Load more</button></div>
          ) : null}
        </>
      ) : loading && !feed ? (
        <Loading text="Loading the feed…" />
      ) : feed ? (
        <>
          {[['featured', 'Featured'], ['trending', 'Trending'], ['recommended', 'For you'], ['new', 'New']].map(([key, label]) => (
            (feed[key] || []).length ? (
              <div key={key}>
                <div className="section-title">{label}</div>
                <div className="scroller">{(feed[key] || []).map(card)}</div>
              </div>
            ) : null
          ))}
          {!['featured', 'trending', 'recommended', 'new'].some((k) => (feed[k] || []).length) ? (
            <Empty title="Nothing public yet">Be the first: publish one of your characters from the Characters tab.</Empty>
          ) : null}
          <div className="center mt">
            <button className="btn small ghost" onClick={() => setRefreshTick((t) => t + 1)}>Refresh feed</button>
          </div>
        </>
      ) : null}

      {selected ? (
        <CharacterDetailModal app={app} remote={selected} localForRemote={localForRemote}
          onClose={() => setSelected(null)}
          onOpenCreator={(id) => { setSelected(null); setCreatorId(id); }}
          onOpenChat={(local) => { setSelected(null); setCreatorId(null); openChatWithCharacter(local.id); }}
          onDeleted={(id) => {
            setResults((cur) => cur.filter((c) => c.id !== id));
            setFeed((cur) => (cur ? Object.fromEntries(Object.entries(cur).map(([k, v]) => [k, Array.isArray(v) ? v.filter((c) => c.id !== id) : v])) : cur));
            setSelected(null); setCreatorId(null);
          }}
          onNeedCharacters={() => { setSelected(null); goTab('characters'); }} />
      ) : null}
      {creatorId ? (
        <CreatorModal app={app} creatorId={creatorId} onClose={() => setCreatorId(null)}
          onOpenCharacter={(c) => { setCreatorId(null); setSelected(c); }} />
      ) : null}
    </div>
  );
}

function CharacterDetailModal({ app, remote, localForRemote, onClose, onOpenCreator, onOpenChat, onDeleted, onNeedCharacters }) {
  const { store, client, me, notify, aiState } = app;
  useStoreVersion(store);
  const [detail, setDetail] = useState(remote);
  const [comments, setComments] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [commentText, setCommentText] = useState('');
  const [posting, setPosting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [liking, setLiking] = useState(false);
  const [notice, setNotice] = useState('');
  const [translateOnCopy, setTranslateOnCopy] = useState(false);
  const [translating, setTranslating] = useState(false);
  const targetLang = currentLanguageCode();

  useEffect(() => {
    let alive = true;
    (async () => {
      setLoading(true); setError('');
      try {
        const [d, cm] = await Promise.all([
          client.get(`/characters/${remote.id}`).catch(() => remote),
          client.listComments(remote.id).catch(() => ({ items: [] })),
        ]);
        if (!alive) return;
        setDetail(d || remote);
        setComments(cm?.items || []);
      } catch (e) { if (alive) setError(e.message || 'Could not load the character.'); }
      finally { if (alive) setLoading(false); }
    })();
    return () => { alive = false; };
  }, [client, remote]);

  const existing = localForRemote(detail);
  const avatar = detail.card?.avatarData || detail.avatarUrl || null;

  const toggleLike = async () => {
    if (liking) return;
    setLiking(true);
    try {
      const res = detail.liked ? await client.unlikeCharacter(detail.id) : await client.likeCharacter(detail.id);
      setDetail((d) => ({ ...d, liked: !!res?.liked, likesCount: res?.likesCount ?? d.likesCount }));
    } catch (e) { notify(e.message || 'Could not update like.', 'error'); }
    finally { setLiking(false); }
  };

  const translatedDetail = async () => {
    if (!translateOnCopy || targetLang === 'en') return detail;
    const cfg = resolveAiSettings(aiState, null, null);
    const problem = aiConfigProblem(cfg);
    if (problem) throw new Error(problem);
    setTranslating(true);
    try {
      const res = await client.chatStream(aiPayload(cfg, characterTranslationPrompt(detail, targetLang), {
        maxTokens: Math.min(2400, Math.max(600, Number(cfg.maxTokens) || 1024)), temperature: 0.2,
      }), {});
      const text = res?.text || '';
      if (!text.trim()) throw new Error('The model returned an empty translation. Try again.');
      return parseCharacterTranslation(text, detail, targetLang);
    } catch (e) {
      throw new Error(e.message || 'Could not translate the character. Try again.');
    } finally { setTranslating(false); }
  };

  const importCopy = async () => {
    setBusy(true); setError('');
    try {
      const local = store.importRemoteCharacter(await translatedDetail());
      setNotice(existing ? `“${local.name}” is already in your library — using that local copy.`
        : translateOnCopy && targetLang !== 'en' ? `Translated and saved “${local.name}” to your library.` : `Saved “${local.name}” to your library.`);
    } catch (e) { setError(e.message || 'Could not import.'); }
    finally { setBusy(false); }
  };

  const startChat = async () => {
    setBusy(true); setError('');
    try {
      const local = existing || store.importRemoteCharacter(await translatedDetail());
      notify(existing ? `Opening your chat with ${local.name}.` : translateOnCopy && targetLang !== 'en' ? `Translated and imported “${local.name}” into your library.` : `Imported “${local.name}” into your library.`, 'ok');
      onOpenChat(local);
    } catch (e) { setError(e.message || 'Could not import.'); }
    finally { setBusy(false); }
  };

  const isStaff = !!(me && (me.isAdmin || me.isModerator || me.role === 'admin' || me.role === 'moderator'));
  const isOwnCharacter = !!(detail.creatorId && me && detail.creatorId === me.id);

  const deleteFromServer = async () => {
    if (!window.confirm(isOwnCharacter
      ? `Remove the public copy of “${detail.name}” from the server? Your local character stays in your library.`
      : `Delete “${detail.name}” from the public directory on the server? The author's copies on their devices are not touched.`)) return;
    setBusy(true); setError('');
    try {
      await client.adminDeleteCharacter(detail.id);
      if (existing) store.updateCharacter(existing.id, { serverId: null });
      if (isOwnCharacter && existing) notify(`Removed “${detail.name}” from the server. Your local character stays in your library.`, 'ok');
      else notify(`“${detail.name}” was removed from the server directory.`, 'ok');
      onDeleted?.(detail.id);
    } catch (e) { setError(e.message || 'Could not remove the character.'); }
    finally { setBusy(false); }
  };

  const postComment = async () => {
    const body = commentText.trim();
    if (!body || posting) return;
    setPosting(true); setError('');
    try {
      const saved = await client.addComment(detail.id, body);
      setComments((cur) => [saved, ...cur]); setCommentText('');
    } catch (e) { setError(e.message || 'Could not post the comment.'); }
    finally { setPosting(false); }
  };

  const deleteComment = async (id) => {
    if (!window.confirm('Delete this comment?')) return;
    try { await client.deleteComment(id); setComments((cur) => cur.filter((c) => c.id !== id)); }
    catch (e) { setError(e.message || 'Could not delete the comment.'); }
  };

  return (
    <Modal title={detail.name} onClose={onClose} wide>
      <ErrorBox error={error} />
      {notice ? <Banner>{notice}</Banner> : null}
      <div className="detail-hero">
        <Avatar name={detail.name} src={avatar} size={78} square />
        <div className="grow">
          <div className="row wrap" style={{ gap: 6 }}>
            <h2>{detail.name}</h2>
            {existing ? <span className="badge ok">In your library</span> : null}
            {detail.creatorId && detail.creatorId === me?.id ? <span className="badge accent">Your published character</span> : null}
          </div>
          {detail.tagline ? <div className="muted small">{detail.tagline}</div> : null}
          <div className="row wrap" style={{ gap: 6, marginTop: 6 }}>
            {detail.creatorId ? <button className="link-btn small" onClick={() => onOpenCreator(detail.creatorId)}>by {detail.creatorName || 'unknown'}</button> : <span className="tiny muted">by {detail.creatorName || 'unknown'}</span>}
            {detail.category ? <span className="badge">{detail.category}</span> : null}
            <span className="badge">{detail.language || 'en'}</span>
          </div>
        </div>
      </div>

      {detail.creatorId && detail.creatorId === me?.id ? (
        <div className="small muted mb">This is your published copy. Chat and Save to library use your local character, not a duplicate.</div>
      ) : null}
      {targetLang !== 'en' && !isOwnCharacter ? (
        <label className="row mb" style={{ gap: 8, alignItems: 'flex-start' }}>
          <input type="checkbox" checked={translateOnCopy} onChange={(e) => setTranslateOnCopy(e.target.checked)} disabled={busy || !!existing} />
          <span>
            <strong>Translate character when copying to my device</strong>
            <div className="tiny muted">
              Uses your default AI provider to translate the character into {characterLanguageName(targetLang)} before it is saved. Your library and the public character are not changed until you copy it.
            </div>
          </span>
        </label>
      ) : null}
      <div className="row wrap">
        <button className="btn primary" onClick={startChat} disabled={busy}>{translating ? 'Translating…' : busy ? 'Opening…' : 'Chat'}</button>
        <button className="btn" onClick={importCopy} disabled={!!existing || busy}>{existing ? 'Saved in library' : translating ? 'Translating…' : 'Save to library'}</button>
        <MwButton variant={detail.liked ? 'tonal' : 'outlined'} onClick={toggleLike} disabled={liking}><MdIcon name={detail.liked ? 'favorite' : 'favorite_border'} filled={detail.liked} size={18} />{detail.liked ? 'Liked' : 'Like'}{typeof detail.likesCount === 'number' ? ` ${detail.likesCount}` : ''}</MwButton>
        {isStaff ? (
          <button className="btn danger" onClick={deleteFromServer} disabled={busy}>
            {busy ? 'Removing…' : (isOwnCharacter ? 'Unpublish from server' : 'Remove from server (moderator)')}
          </button>
        ) : null}
      </div>
      {isStaff ? <div className="small muted mt">{isOwnCharacter ? 'This is your published character: removing it deletes the public copy on the server; your local character stays.' : 'Moderator tools: removing a character deletes its public copy on the server and hides it from Discover for everyone.'}</div> : null}

      {(detail.tags || []).length ? <div className="chips mt">{(detail.tags || []).map((t) => <span className="badge accent" key={t}>{t}</span>)}</div> : null}

      {detail.description ? <div className="detail-section"><h4>Description</h4><div className="pre-wrap small">{detail.description}</div></div> : null}
      {detail.personality ? <div className="detail-section"><h4>Personality</h4><div className="pre-wrap small">{detail.personality}</div></div> : null}
      {detail.scenarioText ? <div className="detail-section"><h4>Scenario</h4><div className="pre-wrap small">{detail.scenarioText}</div></div> : null}
      {detail.greeting ? <div className="detail-section"><h4>Greeting</h4><div className="prompt-note pre-wrap">{detail.greeting}</div></div> : null}
      {detail.exampleDialogue ? <div className="detail-section"><h4>Example dialogue</h4><div className="pre-wrap small muted">{detail.exampleDialogue}</div></div> : null}

      <div className="detail-section">
        <h4>Comments</h4>
        <div className="row" style={{ alignItems: 'flex-start' }}>
          <textarea className="input grow" rows={2} value={commentText} onChange={(e) => setCommentText(e.target.value)} placeholder="Write a comment…" maxLength={2000} />
          <button className="btn primary" onClick={postComment} disabled={posting || !commentText.trim()}>{posting ? 'Posting…' : 'Post'}</button>
        </div>
        <div className="mt">
          {loading ? <div className="small muted">Loading comments…</div> : null}
          {!loading && !comments.length ? <div className="small muted">No comments yet.</div> : null}
          {comments.map((c) => (
            <div className="prompt-note mt" key={c.id}>
              <div className="row between">
                <span className="small"><strong>{c.username || 'user'}</strong> <span className="tiny muted">{formatRelative(c.createdAt)}</span></span>
                {(c.userId === me?.id || isStaff) ? <button className="mini-btn danger" onClick={() => deleteComment(c.id)}>Delete</button> : null}
              </div>
              <div className="small pre-wrap mt">{c.body}</div>
            </div>
          ))}
        </div>
      </div>
    </Modal>
  );
}

function CreatorModal({ app, creatorId, onClose, onOpenCharacter }) {
  const { client, me, notify } = app;
  const [profile, setProfile] = useState(null);
  const [characters, setCharacters] = useState([]);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let alive = true;
    (async () => {
      setLoading(true); setError('');
      try {
        const [p, ch] = await Promise.all([client.creator(creatorId), client.creatorCharacters(creatorId)]);
        if (!alive) return;
        setProfile(p); setCharacters(ch?.items || []);
      } catch (e) { if (alive) setError(e.message || 'Could not load the creator.'); }
      finally { if (alive) setLoading(false); }
    })();
    return () => { alive = false; };
  }, [client, creatorId]);

  const toggleFollow = async () => {
    if (!profile || busy) return;
    setBusy(true);
    try {
      const res = profile.isFollowing ? await client.unfollow(profile.id) : await client.follow(profile.id);
      setProfile((p) => ({ ...p, isFollowing: res?.following ?? !p.isFollowing, followers: res?.followers ?? p.followers }));
    } catch (e) { notify(e.message || 'Could not update follow.', 'error'); }
    finally { setBusy(false); }
  };

  return (
    <Modal title={profile ? `@${profile.username}` : 'Creator'} onClose={onClose} wide>
      <ErrorBox error={error} />
      {loading ? <Loading /> : profile ? (
        <>
          <div className="row wrap">
            <div className="grow">
              <div className="small muted">Joined {formatRelative(profile.createdAt)} · {profile.publicCharacters} public characters · {profile.followers} followers · {profile.following} following</div>
              <div className="row wrap mt" style={{ gap: 6 }}>
                {profile.isMe ? <span className="badge accent">This is you</span> : null}
                {profile.isFriend ? <span className="badge ok">Friend</span> : null}
              </div>
            </div>
            {!profile.isMe ? (
              <button className={`btn${profile.isFollowing ? '' : ' primary'}`} onClick={toggleFollow} disabled={busy}>
                {profile.isFollowing ? 'Following' : 'Follow'}
              </button>
            ) : null}
          </div>
          <div className="section-title">Public characters</div>
          {!characters.length ? <Empty title="No public characters">Nothing published yet.</Empty> : (
            <div className="grid-cards">
              {characters.map((c) => (
                <div className="char-card" key={c.id} onClick={() => onOpenCharacter(c)}>
                  <div className="row" style={{ alignItems: 'flex-start' }}>
                    <Avatar character={c} size={46} square />
                    <div className="grow"><strong className="ellipsis" style={{ display: 'block' }}>{c.name}</strong><div className="tiny muted clamp2">{c.tagline || c.description}</div></div>
                  </div>
                </div>
              ))}
            </div>
          )}
          <div className="small muted mt">Signed in as {me?.username}.</div>
        </>
      ) : null}
    </Modal>
  );
}
