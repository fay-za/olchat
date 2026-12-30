import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Avatar, Banner, Empty, MwButton, MwTextField, Modal, MdIcon } from '../components/ui.jsx';
import { useStoreVersion } from '../lib/react.js';
import { chatDisplayTitle, messageText, formatClock } from '../lib/util.js';
import { buildPrompt, buildChatHistory, aiPayload } from '../lib/prompt.js';
import { resolveAiSettings, aiConfigProblem } from '../lib/config.js';
import { syncSharedChat, sendSharedMessage } from '../lib/shared.js';
import { ChatSettingsModal } from './ChatModals.jsx';
import { speechSupported, speakText, stopSpeaking } from '../lib/speech.js';

export default function ChatScreen({ app, chatId }) {
  const version = useStoreVersion(app.store);
  const { store, client, me, aiState, prefs, notify, closeChat, openChat, goTab, syncSoon } = app;
  const chat = store.get('chats', chatId);
  const charsById = useMemo(() => store.charsById(), [store, version]);
  const messages = useMemo(() => (chat && !chat.deleted ? store.messagesFor(chatId) : []), [store, chatId, version]);
  const [input, setInput] = useState('');
  const [stream, setStream] = useState(null); // { targetMessageId, characterId, text }
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [speakerId, setSpeakerId] = useState('');
  const [sharedError, setSharedError] = useState('');
  const [replyError, setReplyError] = useState('');
  const [speakingId, setSpeakingId] = useState(null);
  const [editMsg, setEditMsg] = useState(null);
  const [editText, setEditText] = useState('');
  const streamRef = useRef({ controller: null, text: '' });
  const messagesEndRef = useRef(null);
  const inputRef = useRef(null);
  const pollingRef = useRef(false);
  const chatIdRef = useRef(chatId);
  chatIdRef.current = chatId;

  const chatCharacters = useMemo(
    () => (chat ? (chat.characterIds || []).map((id) => charsById[id]).filter((c) => c && !c.deleted) : []),
    [chat, charsById],
  );
  const activeSpeaker = chatCharacters.find((c) => c.id === speakerId) || chatCharacters[0] || null;
  const activeSpeakerId = activeSpeaker?.id || '';
  const sharedGroupId = chat?.sharedGroupId || null;

  // Reset per-chat UI state when switching chats.
  useEffect(() => () => { stopSpeaking(); }, []);

  useEffect(() => {
    setInput(''); setStream(null); setSharedError(''); setReplyError('');
    const c = store.get('chats', chatId);
    setSpeakerId(c?.characterIds?.[0] || '');
  }, [chatId, store]);

  // Keep the active speaker valid if the character list changes.
  useEffect(() => {
    if (speakerId && !chatCharacters.some((c) => c.id === speakerId)) setSpeakerId(chatCharacters[0]?.id || '');
  }, [chatCharacters, speakerId]);

  // Always ease down to the bottom while a reply is streamed or revealed, even if the user scrolled up.
  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ block: 'end', behavior: 'smooth' });
  }, [messages.length, stream?.text, stream?.characterId, replyError]);

  // Abort an in-flight generation when leaving the chat (the partial answer is still saved by generateReply).
  useEffect(() => () => { try { streamRef.current.controller?.abort(); } catch { /* ignore */ } }, []);

  // Shared group chats: flush the outbox + pull new messages every 4 s while the chat is open.
  useEffect(() => {
    if (!sharedGroupId) return undefined;
    let cancelled = false;
    const run = async () => {
      if (pollingRef.current) return;
      pollingRef.current = true;
      try {
        const current = store.get('chats', chatIdRef.current);
        if (!current || !current.sharedGroupId) return;
        await syncSharedChat(client, store, current);
        if (!cancelled) setSharedError('');
      } catch (e) {
        if (!cancelled) setSharedError(e?.status === 404
          ? 'You are no longer a member of this shared group.'
          : (e?.message || 'Shared chat sync failed — retrying…'));
      } finally { pollingRef.current = false; }
    };
    run();
    const timer = window.setInterval(run, 4000);
    const onOnline = () => run();
    window.addEventListener('online', onOnline);
    return () => { cancelled = true; window.clearInterval(timer); window.removeEventListener('online', onOnline); };
  }, [sharedGroupId, chatId, client, store]);

  const copyText = (text) => {
    if (navigator.clipboard?.writeText) navigator.clipboard.writeText(text).then(() => notify('Copied.', 'ok')).catch(() => notify('Copy failed.', 'error'));
  };

  const stopStream = () => { try { streamRef.current.controller?.abort(); } catch { /* ignore */ } };

  const generateReply = async ({ characterId, regenerateMessage = null } = {}) => {
    const currentChat = store.get('chats', chatId);
    if (!currentChat || currentChat.deleted || streamRef.current.controller) return;
    const charId = characterId || activeSpeaker?.id || currentChat.characterIds?.[0];
    const char = charId ? store.get('characters', charId) : null;
    if (!char || char.deleted) { notify('The character for this reply is no longer in your library.', 'error'); return; }
    const cfg = resolveAiSettings(aiState, char, currentChat);
    const problem = aiConfigProblem(cfg);
    if (problem) { setReplyError(problem); notify(problem, 'error'); return; }
    setReplyError('');

    const pinned = store.pinnedFor(currentChat.id).map((p) => p.text);
    const persona = currentChat.personaId ? store.get('personas', currentChat.personaId) : store.defaultPersona();
    const scenarioInstruction = store.scenarioInstructionFor(currentChat);
    const others = (currentChat.characterIds || []).map((id) => store.get('characters', id))
      .filter((c) => c && !c.deleted && c.id !== char.id);
    let historyMsgs = store.messagesFor(currentChat.id);
    if (regenerateMessage) historyMsgs = historyMsgs.filter((m) => m.id !== regenerateMessage.id);
    const history = buildChatHistory({
      chat: currentChat, messages: historyMsgs, charactersById: store.charsById(), targetCharacter: char, currentUser: me.username,
    });
    const hasUserTurn = history.some((m) => m.role === 'user');
    const prompt = buildPrompt({
      character: char, others, persona, pinned, summary: currentChat.summaryText || '',
      globalFormatRuleEnabled: prefs.formatRule, scenarioInstruction, history,
      userMessage: hasUserTurn ? null : 'Continue.',
    });

    setStream({ targetMessageId: regenerateMessage?.id || null, characterId: char.id, text: '' });
    const controller = new AbortController();
    streamRef.current = { controller, text: '' };
    let failure = null;
    let finalText = '';
    try {
      const res = await client.chatStream(aiPayload(cfg, prompt.messages), {
        signal: controller.signal,
        onDelta: (_d, full) => {
          streamRef.current.text = full;
          setStream((s) => (s ? { ...s, text: full } : s));
        },
      });
      finalText = res?.text || streamRef.current.text || '';
    } catch (e) {
      finalText = streamRef.current.text || e?.partial || '';
      if (e?.name !== 'AbortError') failure = e;
    }
    streamRef.current = { controller: null, text: '' };
    setStream(null);

    if (!finalText.trim()) {
      if (failure) {
        const msg = failure.message || 'The reply failed.';
        setReplyError(msg);
        notify(msg, 'error');
      }
      return;
    }

    let savedMsg = null;
    let isNewMessage = false;
    if (regenerateMessage) {
      const current = store.get('messages', regenerateMessage.id);
      if (current && !current.deleted) {
        const alts = [...(current.alternates || []), finalText];
        savedMsg = store.updateMessage(current.id, { alternates: alts, selectedAlternateIndex: alts.length - 1 });
      }
    }
    if (!savedMsg) {
      savedMsg = store.addMessage(currentChat.id, { role: 'CHARACTER', text: finalText, characterId: char.id });
      isNewMessage = true;
    }
    // Regenerated alternates only exist locally (shared group messages are immutable on the server).
    if (currentChat.sharedGroupId && savedMsg && isNewMessage) {
      const r = await sendSharedMessage(client, store, currentChat, store.get('messages', savedMsg.id) || savedMsg);
      if (!r.ok) setSharedError('Reply saved on this device — it will be posted to the group when the connection is back.');
    }
    if (failure) notify(`${failure.message || 'Reply interrupted.'} Partial answer kept.`, 'error');
    if (prefs.autoSpeak && finalText.trim()) speakMessageText(savedMsg?.id || null, finalText);
    syncSoon();
    inputRef.current?.focus();
  };

  const speakMessageText = (id, raw) => {
    if (!speechSupported()) { notify('This browser does not support speech synthesis.', 'error'); return; }
    if (id && speakingId === id) { stopSpeaking(); setSpeakingId(null); return; }
    stopSpeaking(); setSpeakingId(id || 'speaking');
    speakText(raw, prefs, {
      readActions: !!prefs.speechReadActions,
      onStart: () => setSpeakingId(id || 'speaking'),
      onEnd: () => setSpeakingId(null),
      onError: (e) => { setSpeakingId(null); notify(e || 'Speech failed.', 'error'); },
    });
  };

  const startEdit = (m) => { setEditMsg(m); setEditText(messageText(m)); };
  const saveEdit = () => {
    if (!editMsg) return;
    const alts = Array.isArray(editMsg.alternates) && editMsg.alternates.length ? [...editMsg.alternates] : [messageText(editMsg)];
    const idx = Math.min(Math.max(Number(editMsg.selectedAlternateIndex) || 0, 0), alts.length - 1);
    alts[idx] = editText;
    store.updateMessage(editMsg.id, { alternates: alts, selectedAlternateIndex: idx });
    setEditMsg(null); syncSoon();
  };
  const rewindTo = (m) => {
    const siblings = store.messagesFor(chatId);
    const pos = siblings.findIndex((x) => x.id === m.id);
    if (pos < 0 || pos >= siblings.length - 1) return;
    const later = siblings.slice(pos + 1);
    if (!window.confirm(`Remove ${later.length} message${later.length === 1 ? '' : 's'} after this one?`)) return;
    later.forEach((x) => store.deleteMessage(x.id));
    syncSoon();
    notify(`Removed ${later.length} later message${later.length === 1 ? '' : 's'}.`, 'ok');
  };
  const branchFrom = (m) => {
    const siblings = store.messagesFor(chatId);
    const pos = siblings.findIndex((x) => x.id === m.id);
    if (pos < 0) return;
    const kept = siblings.slice(0, pos + 1);
    const branch = store.createChat({ characterIds: chat.characterIds || [], title: `${chatDisplayTitle(chat, charsById)} (branch)`, personaId: chat.personaId || null, scenarioId: chat.scenarioId || null, withGreeting: false });
    kept.forEach((x) => store.addMessage(branch.id, {
      role: x.role, text: messageText(x), characterId: x.characterId || null, senderName: x.senderName || null,
      alternates: x.alternates, selectedAlternateIndex: x.selectedAlternateIndex || 0, createdAt: x.createdAt,
    }));
    syncSoon(); notify('Branched into a new chat.', 'ok'); openChat(branch.id);
  };

  const send = async () => {
    if (streamRef.current.controller || !chat || chat.deleted) return;
    stopSpeaking(); setSpeakingId(null);
    const text = input.trim();
    if (!text) return;
    if (!chatCharacters.length) { notify('This chat has no character to talk to — the character was deleted from your library.', 'error'); return; }
    setInput(''); setReplyError('');
    if (inputRef.current) inputRef.current.style.height = 'auto';
    const msg = store.addMessage(chatId, { role: 'USER', text });
    if (chat.sharedGroupId) {
      const r = await sendSharedMessage(client, store, chat, msg);
      if (!r.ok) setSharedError('Message queued — it will be sent when the group syncs.');
    }
    syncSoon();
    await generateReply({ characterId: activeSpeaker?.id });
  };

  const onInputKeyDown = (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); send(); }
  };

  const onInputChange = (e) => {
    setInput(e.target.value);
    const el = e.target;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  };

  const switchAlternate = (msg, delta) => {
    const total = (msg.alternates || []).length;
    if (total < 2) return;
    const next = Math.min(Math.max((msg.selectedAlternateIndex || 0) + delta, 0), total - 1);
    if (next === (msg.selectedAlternateIndex || 0)) return;
    store.updateMessage(msg.id, { selectedAlternateIndex: next });
    syncSoon();
  };

  const pinMessage = (msg) => {
    const saved = store.addPinned(chatId, messageText(msg), msg.id);
    if (saved) { notify('Pinned to memories.', 'ok'); syncSoon(); }
  };

  if (!chat || chat.deleted) {
    return (
      <div className="chat-page">
        <header className="chat-header">
          <button className="btn ghost icon" onClick={closeChat} aria-label="Back"><MdIcon name="arrow_back" size={20} /></button>
          <div className="chat-header-title"><div className="name">Chat not found</div></div>
        </header>
        <div className="content"><Empty title="This chat is not available"><button className="btn primary mt" onClick={closeChat}>Back to chats</button></Empty></div>
      </div>
    );
  }

  const title = chatDisplayTitle(chat, charsById);
  const names = chatCharacters.map((c) => c.name).join(', ');
  const subtitle = sharedGroupId ? `Shared group${names ? ` · ${names}` : ''}` : ((chat.characterIds || []).length > 1 ? `Group chat · ${names}` : (chatCharacters[0]?.tagline || names || 'Character'));
  const cfgProblem = activeSpeaker ? aiConfigProblem(resolveAiSettings(aiState, activeSpeaker, chat)) : null;
  const lastMsg = messages[messages.length - 1] || null;
  const firstChar = chatCharacters[0];
  const streaming = !!stream;

  return (
    <div className="chat-page">
      <header className="chat-header">
        <button className="btn ghost icon" onClick={closeChat} aria-label="Back"><MdIcon name="arrow_back" size={20} /></button>
        {firstChar ? <Avatar character={firstChar} size={36} /> : null}
        <div className="chat-header-title">
          <div className="name ellipsis">{title}</div>
          <div className="sub ellipsis">{subtitle}</div>
        </div>
        <button className="btn ghost icon" onClick={() => setSettingsOpen(true)} aria-label="Chat settings" title="Chat settings"><MdIcon name="more_vert" size={20} /></button>
      </header>

      <div className="messages">
        <div className="messages-inner">
          {!messages.length ? <Empty title="No messages yet">{chatCharacters.length ? 'Say hi to start the conversation.' : 'This chat has no characters.'}</Empty> : null}
          {messages.map((m) => {
            const text = messageText(m);
            if (m.role === 'SYSTEM_NOTE') {
              return <div className="msg system" key={m.id}><div className="bubble">{text}</div></div>;
            }
            if (m.role === 'USER') {
              const isFriend = !!(m.senderName && m.senderName !== me.username && (chat.sharedGroupId || m.sharedSeq));
              return (
                <div className={`msg ${isFriend ? 'friend' : 'user'}`} key={m.id}>
                  {isFriend ? <div className="msg-meta" style={{ marginTop: 0, marginBottom: 2 }}><span className="sender">{m.senderName}</span></div> : null}
                  <div className="bubble">{text}</div>
                  <div className="msg-meta">
                    <span>{formatClock(m.createdAt)}</span>
                    {m.synced === false ? <span className="badge warn">Sending…</span> : null}
                    {isFriend && m.sharedSeq ? <span>#{m.sharedSeq}</span> : null}
                    <span className="msg-actions">
                      {speechSupported() ? <button className="mini-btn mini-icon-btn" onClick={() => speakMessageText(m.id, text)}><MdIcon name={speakingId === m.id ? 'stop' : 'volume_up'} size={17} />{speakingId === m.id ? 'Stop' : 'Read'}</button> : null}
                      <button className="mini-btn" onClick={() => startEdit(m)}>Edit</button>
                      {!sharedGroupId ? <button className="mini-btn" onClick={() => rewindTo(m)}>Rewind</button> : null}
                      <button className="mini-btn" onClick={() => copyText(text)}>Copy</button>
                      <button className="mini-btn danger" onClick={() => { if (window.confirm('Delete this message from your account? In a shared group it stays visible to friends.')) { store.deleteMessage(m.id); syncSoon(); } }}>Delete</button>
                    </span>
                  </div>
                </div>
              );
            }
            // CHARACTER message
            const char = m.characterId ? charsById[m.characterId] : null;
            const speakerName = char?.name || m.senderName || 'Character';
            const alts = m.alternates || [];
            const idx = m.selectedAlternateIndex || 0;
            const showName = (chat.characterIds || []).length > 1 || !!sharedGroupId;
            const isLast = lastMsg && lastMsg.id === m.id;
            return (
              <div className="msg character" key={m.id}>
                <div className="row" style={{ alignItems: 'flex-end', gap: 6 }}>
                  {showName ? <Avatar character={char || { name: speakerName }} name={speakerName} size={26} /> : null}
                  <div>
                    {showName ? <div className="msg-meta" style={{ marginTop: 0, marginBottom: 2 }}><span className="sender">{speakerName}</span></div> : null}
                    <div className="bubble">{text}</div>
                  </div>
                </div>
                <div className="msg-meta">
                  <span>{formatClock(m.createdAt)}</span>
                  {m.synced === false ? <span className="badge warn">Sending…</span> : null}
                  <span className="msg-actions">
                    {alts.length > 1 ? (
                      <>
                        <button className="mini-btn" onClick={() => switchAlternate(m, -1)} disabled={idx <= 0} aria-label="Previous alternate"><MdIcon name="chevron_left" size={18} /></button>
                        <span>{idx + 1}/{alts.length}</span>
                        <button className="mini-btn" onClick={() => switchAlternate(m, 1)} disabled={idx >= alts.length - 1} aria-label="Next alternate"><MdIcon name="chevron_right" size={18} /></button>
                      </>
                    ) : null}
                    {isLast && !streaming ? (
                      <button className="mini-btn mini-icon-btn" onClick={() => generateReply({ characterId: m.characterId || activeSpeakerId, regenerateMessage: m })}><MdIcon name="refresh" size={17} />Regenerate</button>
                    ) : null}
                    {speechSupported() ? <button className="mini-btn mini-icon-btn" onClick={() => speakMessageText(m.id, text)}><MdIcon name={speakingId === m.id ? 'stop' : 'volume_up'} size={17} />{speakingId === m.id ? 'Stop' : 'Read'}</button> : null}
                    <button className="mini-btn" onClick={() => pinMessage(m)}>Pin</button>
                    <button className="mini-btn" onClick={() => startEdit(m)}>Edit</button>
                    {!sharedGroupId ? <button className="mini-btn" onClick={() => branchFrom(m)}>Branch</button> : null}
                    {!sharedGroupId ? <button className="mini-btn" onClick={() => rewindTo(m)}>Rewind</button> : null}
                    <button className="mini-btn" onClick={() => copyText(text)}>Copy</button>
                    <button className="mini-btn danger" onClick={() => { if (window.confirm('Delete this message?')) { store.deleteMessage(m.id); syncSoon(); } }}>Delete</button>
                  </span>
                </div>
              </div>
            );
          })}

          {stream ? (
            <div className="msg character">
              <div className="row" style={{ alignItems: 'flex-end', gap: 6 }}>
                <div>
                  <div className={`bubble${stream.text ? ' streaming-cursor' : ''}`}>{stream.text || '…'}</div>
                </div>
              </div>
              <div className="msg-meta">
                <span>Generating…</span>
                <button className="mini-btn" onClick={stopStream}>Stop</button>
              </div>
            </div>
          ) : null}

          {!stream && lastMsg && lastMsg.role === 'USER' ? (
            <div className="row" style={{ justifyContent: 'flex-start', marginTop: 2 }}>
              <MwButton variant="outlined" onClick={() => generateReply({ characterId: activeSpeakerId })} disabled={!chatCharacters.length}><MdIcon name="refresh" size={18} />Generate reply</MwButton>
            </div>
          ) : null}

          {replyError ? <div className="error-box">{replyError}</div> : null}
          <div ref={messagesEndRef} />
        </div>
      </div>

      <div className="composer">
        {chatCharacters.length > 1 ? (
          <div className="row wrap" style={{ maxWidth: 820, margin: '0 auto 8px', gap: 6 }}>
            <span className="tiny muted" style={{ alignSelf: 'center' }}>Reply as:</span>
            {chatCharacters.map((c) => (
              <button key={c.id} className={`chip${activeSpeakerId === c.id ? ' active' : ''}`} onClick={() => setSpeakerId(c.id)} disabled={streaming}>{c.name}</button>
            ))}
          </div>
        ) : null}
        {sharedError ? <div className="setup-banner" style={{ marginBottom: 8 }}>{sharedError}</div> : null}
        {cfgProblem && chatCharacters.length ? (
          <div className="setup-banner" style={{ marginBottom: 8 }}>
            <span>{cfgProblem}</span>
            <button className="btn small" onClick={() => { closeChat(); goTab('settings'); }}>AI settings</button>
          </div>
        ) : null}
        {!chatCharacters.length ? (
          <div className="setup-banner" style={{ marginBottom: 8 }}>
            The character for this chat is no longer in your library. You can still read the history or delete the chat from the chat menu.
          </div>
        ) : null}
        <div className="composer-inner">
          <textarea ref={inputRef} rows={1} value={input} onChange={onInputChange} onKeyDown={onInputKeyDown}
            placeholder={chatCharacters.length ? `Message ${activeSpeaker?.name || 'character'}…` : 'No character to reply'} disabled={!chatCharacters.length}
            aria-label="Message" />
          {streaming ? (
            <MwButton variant="outlined" danger className="send" onClick={stopStream}><MdIcon name="stop" size={18} />Stop</MwButton>
          ) : (
            <MwButton variant="filled" className="send" onClick={send} disabled={!input.trim() || !chatCharacters.length}><MdIcon name="send" size={18} />Send</MwButton>
          )}
        </div>
        <div className="composer-hint">
          <span>Enter to send · Shift+Enter for a new line</span>
          <span>{sharedGroupId ? 'Shared group · syncs every 4 s while open' : 'Your AI key is only sent with the request'}</span>
        </div>
      </div>

      {editMsg ? (
        <Modal title="Edit message" onClose={() => setEditMsg(null)}
          footer={<><MwButton variant="text" onClick={() => setEditMsg(null)}>Cancel</MwButton><MwButton variant="filled" onClick={saveEdit}>Save</MwButton></>}>
          <MwTextField label="Message text" value={editText} onChange={setEditText} multiline rows={6} autoFocus />
        </Modal>
      ) : null}
      {settingsOpen ? <ChatSettingsModal app={app} chat={chat} onClose={() => setSettingsOpen(false)} /> : null}
    </div>
  );
}
