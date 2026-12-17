// Demo Login — the SDK's known-browser store on this application's SQLite.

import type { KnownBrowserStore } from 'ezkey-javascript-sdk';
import type { DemoLoginDb } from './db.ts';

export function sqliteKnownBrowserStore(db: DemoLoginDb): KnownBrowserStore {
  return {
    find: async (hash, username) => db.findKnownBrowser(hash, username),
    insert: async (hash, username, now) => db.insertKnownBrowser(hash, username, now),
    touch: async (hash, username, now) => db.touchKnownBrowser(hash, username, now),
    hasHash: async (hash) => db.hasKnownBrowserHash(hash),
    remove: async (hash, username) => db.removeKnownBrowser(hash, username),
    removeByHash: async (hash) => db.removeKnownBrowsersByHash(hash),
    removeAllForUsername: async (username) => db.removeKnownBrowsersForUsername(username),
  };
}
