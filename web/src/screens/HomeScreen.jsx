import React, { useState } from 'react';
import { MwTabs } from '../components/ui.jsx';
import CharactersScreen from './CharactersScreen.jsx';
import DiscoverScreen from './DiscoverScreen.jsx';

const TABS = [
  { id: 'characters', label: 'Characters' },
  { id: 'favorites', label: 'Favorites' },
  { id: 'discover', label: 'Discover' },
];

/** App-style Home: Characters, Favorites and Discover in one tabbed page. */
export default function HomeScreen({ app }) {
  const [sub, setSub] = useState('characters');
  return (
    <div className="home-screen">
      <div className="home-tabs-wrap"><MwTabs tabs={TABS} value={sub} onChange={(id) => setSub(id || 'characters')} /></div>
      {sub === 'characters' ? <CharactersScreen app={app} /> : null}
      {sub === 'favorites' ? <CharactersScreen app={app} favoritesOnly /> : null}
      {sub === 'discover' ? <DiscoverScreen app={app} /> : null}
    </div>
  );
}
