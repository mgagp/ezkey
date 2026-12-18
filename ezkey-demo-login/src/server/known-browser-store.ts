// Demo Login — the SDK's known-browser store on this application's SQLite.

import type { KnownBrowserStore } from 'ezkey-javascript-sdk';
import type { DemoLoginDb } from './db.ts';

export function sqliteKnownBrowserStore(db: DemoLoginDb): KnownBrowserStore {
  return {
    generation: (username) => db.loginGeneration(username),
    find: (hash, username) => db.findKnownBrowser(hash, username),
    insert: (hash, username, now) => db.insertKnownBrowser(hash, username, now),
    touch: (hash, username, now) => db.touchKnownBrowser(hash, username, now),
    hasHash: (hash) => db.hasKnownBrowserHash(hash),
    remove: (hash, username) => db.removeKnownBrowser(hash, username),
    removeAllForUsername: (username) => db.removeKnownBrowsersForUsername(username),
  };
}
